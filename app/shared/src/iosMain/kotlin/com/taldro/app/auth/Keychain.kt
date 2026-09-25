package com.taldro.app.auth

import com.taldro.app.platform.decodeUtf8
import com.taldro.app.platform.toNSData
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSMutableDictionary
import platform.Foundation.NSString
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * The Keychain behind three calls, so [KeychainTokenStore] is testable over a map — the same seam
 * `TokenCipher` is on Android (`TokenStore.android.kt`).
 */
interface Keychain {
    fun read(account: String): String?

    fun write(
        account: String,
        value: String,
    )

    fun delete(account: String)
}

/**
 * The `kSec*` constants are `CFStringRef`s. They are toll-free bridged to `NSString`, but a raw
 * `CPointer` handed to `setObject` would be boxed as a Kotlin object rather than passed as the string,
 * so each one is bridged explicitly. `CFRetain` before `CFBridgingRelease` keeps the pair balanced:
 * the constants are immortal, and releasing one we never retained would over-release it.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun CFStringRef?.bridged(): NSString = CFBridgingRelease(CFRetain(this)) as NSString

/**
 * Retains the dictionary for exactly the duration of [block]. The obvious shorthand — retain, cast,
 * release, then call — hands `SecItem*` a pointer whose last owner has already let go of it.
 */
@OptIn(ExperimentalForeignApi::class)
private inline fun <R> NSMutableDictionary.useCF(block: (CFDictionaryRef?) -> R): R {
    val retained = CFBridgingRetain(this)
    try {
        @Suppress("UNCHECKED_CAST")
        return block(retained as CFDictionaryRef?)
    } finally {
        CFBridgingRelease(retained)
    }
}

/** Spec: one generic-password item per account under the service below, readable after first unlock only. */
@OptIn(ExperimentalForeignApi::class)
object SystemKeychain : Keychain {
    const val SERVICE = "com.taldro.app.session"

    override fun read(account: String): String? =
        memScoped {
            val out = alloc<CFTypeRefVar>()
            val status = withReadQuery(account) { SecItemCopyMatching(it, out.ptr) }
            if (status != errSecSuccess) return@memScoped null
            (CFBridgingRelease(out.value) as? NSData)?.decodeUtf8()
        }

    /**
     * The lookup [read] makes, handed to [block] for exactly as long as the call needs it.
     *
     * `kSecReturnData` is set through CoreFoundation, to `kCFBooleanTrue` itself, never through `setObject`.
     * Kotlin/Native turns `NSNumber(bool = true)` into a Kotlin `Boolean` and boxes it back into the dictionary
     * as a CFNumber, not a CFBoolean (type id 22, not 21: `readAsksForTheDataWithTheCoreFoundationTrue`), and
     * `SecItemCopyMatching` answers such a query with `errSecParam` (-50). Measured in the app on the
     * simulator: every read failed with -50, so [KeychainTokenStore.read] saw no session, every cold start came
     * up signed out, and e2e flow 02's restart landed on SignIn. `kCFBooleanTrue` through `CFBridgingRelease`
     * takes the same round trip, so it has to be set on the CF side of the toll-free bridge.
     */
    @OptIn(ExperimentalForeignApi::class)
    internal fun <R> withReadQuery(
        account: String,
        block: (CFDictionaryRef?) -> R,
    ): R =
        identity(account)
            .apply { setObject(kSecMatchLimitOne.bridged(), kSecMatchLimit.bridged()) }
            .useCF { query ->
                CFDictionarySetValue(query?.reinterpret(), kSecReturnData, kCFBooleanTrue)
                block(query)
            }

    override fun write(
        account: String,
        value: String,
    ) {
        val attributes =
            identity(account).apply {
                setObject(value.toNSData(), kSecValueData.bridged())
                setObject(
                    kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly.bridged(),
                    kSecAttrAccessible.bridged(),
                )
            }
        // SecItemAdd refuses an account that already exists; the update path is what makes a second
        // sign-in work at all, and the test's "a second write must update, not fail" is its guard.
        if (attributes.useCF { SecItemAdd(it, null) } == errSecDuplicateItem) {
            val update = NSMutableDictionary().apply { setObject(value.toNSData(), kSecValueData.bridged()) }
            identity(account).useCF { query -> update.useCF { SecItemUpdate(query, it) } }
        }
    }

    override fun delete(account: String) {
        identity(account).useCF { SecItemDelete(it) }
    }

    /**
     * The raw `OSStatus` of a lookup, so a caller can tell "no such item" from "no Keychain at all".
     * A bare Kotlin/Native test binary is not an app bundle and carries no keychain-access-group, so
     * every `SecItem*` call from one answers `errSecNotAvailable` (-25291) however correct it is.
     */
    internal fun lookupStatus(account: String): Int = identity(account).useCF { SecItemCopyMatching(it, null) }

    /** The three attributes that name one item; every call starts from these. */
    private fun identity(account: String): NSMutableDictionary =
        NSMutableDictionary().apply {
            setObject(kSecClassGenericPassword.bridged(), kSecClass.bridged())
            setObject(SERVICE, kSecAttrService.bridged())
            setObject(account, kSecAttrAccount.bridged())
        }
}
