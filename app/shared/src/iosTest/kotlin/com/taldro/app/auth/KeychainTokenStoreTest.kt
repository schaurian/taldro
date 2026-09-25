package com.taldro.app.auth

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.test.runTest
import platform.CoreFoundation.CFBooleanGetTypeID
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFGetTypeID
import platform.CoreFoundation.kCFBooleanTrue
import platform.Security.kSecReturnData
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class FakeKeychain : Keychain {
    val items = mutableMapOf<String, String>()

    override fun read(account: String): String? = items[account]

    override fun write(
        account: String,
        value: String,
    ) {
        items[account] = value
    }

    override fun delete(account: String) {
        items.remove(account)
    }
}

@OptIn(ExperimentalForeignApi::class)
class KeychainTokenStoreTest {
    private val session = StoredSession("https://api.example.com", "tal_secret", "u1", "inv1")

    private fun store(
        keychain: Keychain,
        ids: MutableList<String?>,
    ) = KeychainTokenStore(keychain, installId = { ids.last() }, setInstallId = { ids += it })

    @Test
    fun writeThenReadRoundTrips() =
        runTest {
            val ids = mutableListOf<String?>(null)
            val s = store(FakeKeychain(), ids)
            s.write(session)
            assertEquals(session, s.read())
        }

    @Test
    fun nullActiveInventoryRoundTrips() =
        runTest {
            val ids = mutableListOf<String?>(null)
            val s = store(FakeKeychain(), ids)
            s.write(session.copy(activeInventoryId = null))
            assertEquals(null, s.read()?.activeInventoryId)
        }

    @Test
    fun clearRemovesTheItem() =
        runTest {
            val keychain = FakeKeychain()
            val ids = mutableListOf<String?>(null)
            val s = store(keychain, ids)
            s.write(session)
            s.clear()
            // Asserted BEFORE read(): a clear() that blanks the record instead of deleting it would be
            // tidied up by read()'s own "undecodable, drop it" branch and this test would pass anyway.
            assertNull(
                keychain.items[KeychainTokenStore.ACCOUNT],
                "clear() must delete the Keychain item, not overwrite it",
            )
            assertNull(s.read())
        }

    /**
     * `clearState: true` wipes NSUserDefaults and leaves the Keychain item behind; a device restored from
     * a backup does the same. Without the install-id rule the app comes up signed in with a token whose
     * container is gone, and flow 01-login never sees signin.root.
     */
    @Test
    fun anItemFromAnotherInstallIsDropped() =
        runTest {
            val keychain = FakeKeychain()
            store(keychain, mutableListOf<String?>(null)).write(session)
            val afterReinstall = store(keychain, mutableListOf<String?>(null))
            assertNull(afterReinstall.read())
            assertNull(keychain.items[KeychainTokenStore.ACCOUNT])
        }

    /**
     * The real Keychain: the fake above proves the logic, this proves the four `SecItem` calls.
     *
     * It runs only where there *is* a Keychain. A Kotlin/Native test binary is a bare Mach-O
     * executable, not an app bundle, so it carries no keychain-access-group and every call answers
     * `errSecNotAvailable` (-25291) no matter how correct the code is — verified on w7. Inside the app
     * bundle the same calls work, and that path is covered by e2e flow `01-login` signing in and
     * `02` coming back to a signed-in app, which is exactly `KeychainTokenStore` round-tripping.
     */
    @Test
    fun systemKeychainRoundTrips() {
        if (SystemKeychain.lookupStatus(ACCOUNT_UNDER_TEST) == ERR_SEC_NOT_AVAILABLE) return
        SystemKeychain.delete(ACCOUNT_UNDER_TEST)
        assertNull(SystemKeychain.read(ACCOUNT_UNDER_TEST))
        SystemKeychain.write(ACCOUNT_UNDER_TEST, "value-1")
        assertEquals("value-1", SystemKeychain.read(ACCOUNT_UNDER_TEST))
        SystemKeychain.write(ACCOUNT_UNDER_TEST, "value-2")
        assertEquals("value-2", SystemKeychain.read(ACCOUNT_UNDER_TEST), "a second write must update, not fail")
        SystemKeychain.delete(ACCOUNT_UNDER_TEST)
        assertNull(SystemKeychain.read(ACCOUNT_UNDER_TEST))
    }

    /**
     * The read's `kSecReturnData` must be `kCFBooleanTrue` itself. Anything else -- which is what
     * `setObject(NSNumber(bool = true), ...)` put there -- makes `SecItemCopyMatching` answer `errSecParam`, and
     * every cold start of the app came up signed out. Needs no Keychain, so unlike the round trip above it runs
     * in this bare test binary.
     */
    @Test
    fun readAsksForTheDataWithTheCoreFoundationTrue() {
        SystemKeychain.withReadQuery(ACCOUNT_UNDER_TEST) { query ->
            val value = CFDictionaryGetValue(query, kSecReturnData)
            assertEquals(CFBooleanGetTypeID(), CFGetTypeID(value), "kSecReturnData must be a CFBoolean")
            assertEquals(kCFBooleanTrue?.rawValue, value?.rawValue, "kSecReturnData must be true")
        }
    }

    @AfterTest
    fun cleanUp() = SystemKeychain.delete(ACCOUNT_UNDER_TEST)

    private companion object {
        const val ACCOUNT_UNDER_TEST = "keychain-token-store-test"

        /** `errSecNotAvailable`: there is no Keychain for this process at all. */
        const val ERR_SEC_NOT_AVAILABLE = -25291
    }
}
