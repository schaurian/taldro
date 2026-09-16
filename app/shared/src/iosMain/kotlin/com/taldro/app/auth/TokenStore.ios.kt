package com.taldro.app.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults

@Serializable
private data class StoredSessionRecord(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val activeInventoryId: String? = null,
    val installId: String? = null,
)

/**
 * The session in one generic-password Keychain item (spec 6.2). Android encrypts the token with a
 * Keystore key and keeps the rest in DataStore; iOS hands the whole record to the Keychain, which is
 * the same guarantee by a shorter route.
 *
 * [installId] is what makes a reinstall behave like Android's lost Keystore key. The Keychain outlives
 * app deletion on iOS; `NSUserDefaults` does not. So every write stamps a UUID into both, and a read whose
 * two stamps disagree deletes the item and answers null — a restored backup, a Maestro `clearState: true`
 * and a plain reinstall all take that branch, and none of them comes up holding a token whose container
 * is gone.
 */
class KeychainTokenStore(
    private val keychain: Keychain,
    private val installId: () -> String?,
    private val setInstallId: (String) -> Unit,
) : TokenStore {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(): StoredSession? {
        val raw = keychain.read(ACCOUNT) ?: return null
        val record = runCatching { json.decodeFromString<StoredSessionRecord>(raw) }.getOrNull()
        val current = installId()
        if (record == null || current == null || record.installId != current) {
            keychain.delete(ACCOUNT)
            return null
        }
        return StoredSession(record.baseUrl, record.token, record.userId, record.activeInventoryId)
    }

    override suspend fun write(session: StoredSession) {
        val id = installId() ?: NSUUID().UUIDString().also(setInstallId)
        keychain.write(
            ACCOUNT,
            json.encodeToString(
                StoredSessionRecord(
                    baseUrl = session.baseUrl,
                    token = session.token,
                    userId = session.userId,
                    activeInventoryId = session.activeInventoryId,
                    installId = id,
                ),
            ),
        )
    }

    override suspend fun clear() = keychain.delete(ACCOUNT)

    companion object {
        const val ACCOUNT = "session"
        const val INSTALL_ID_KEY = "keychain_install_id"
    }
}

actual fun tokenStore(): TokenStore =
    KeychainTokenStore(
        keychain = SystemKeychain,
        installId = { NSUserDefaults.standardUserDefaults.stringForKey(KeychainTokenStore.INSTALL_ID_KEY) },
        setInstallId = { NSUserDefaults.standardUserDefaults.setObject(it, KeychainTokenStore.INSTALL_ID_KEY) },
    )
