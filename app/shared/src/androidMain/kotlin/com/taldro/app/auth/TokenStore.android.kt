package com.taldro.app.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.taldro.app.platform.PlatformContext
import kotlinx.coroutines.flow.first
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEY_ALIAS = "taldro_token"
private const val KEYSTORE = "AndroidKeyStore"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

private val BASE_URL = stringPreferencesKey("base_url")
private val TOKEN = stringPreferencesKey("token")
private val USER_ID = stringPreferencesKey("user_id")
private val ACTIVE_INVENTORY_ID = stringPreferencesKey("active_inventory_id")

/** The one process-wide DataStore, file `taldro_session.preferences_pb` (spec 6.2). */
val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "taldro_session")

/** The token envelope. Separated from the Keystore so `TokenStoreTest` can run it over a plain JCE key (12.2). */
interface TokenCipher {
    fun encrypt(plain: String): String

    /** null when the blob cannot be opened (the key was lost in a device restore). */
    fun decrypt(envelope: String): String?
}

/** `base64(iv ‖ ciphertext)`, AES/GCM/NoPadding, a fresh 12-byte IV per write (the provider draws it on init). */
class AesGcmTokenCipher(
    private val key: () -> SecretKey,
) : TokenCipher {
    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val body = cipher.doFinal(plain.encodeToByteArray())
        return Base64.encodeToString(cipher.iv + body, Base64.NO_WRAP)
    }

    override fun decrypt(envelope: String): String? =
        runCatching {
            val bytes = Base64.decode(envelope, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        }.getOrNull()
}

/** The 256-bit AES key in AndroidKeyStore under alias `taldro_token`, created on first use. */
internal fun keystoreKey(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
        KeyGenParameterSpec
            .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build(),
    )
    return generator.generateKey()
}

class AndroidTokenStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
) : TokenStore {
    override suspend fun read(): StoredSession? {
        val prefs = dataStore.data.first()
        val baseUrl = prefs[BASE_URL] ?: return null
        val envelope = prefs[TOKEN] ?: return null
        val userId = prefs[USER_ID] ?: return null
        val token =
            cipher.decrypt(envelope) ?: run {
                // The key is gone: the record can never be opened again, so it goes with it.
                clear()
                return null
            }
        return StoredSession(baseUrl, token, userId, prefs[ACTIVE_INVENTORY_ID])
    }

    override suspend fun write(session: StoredSession) {
        val envelope = cipher.encrypt(session.token)
        dataStore.edit { prefs ->
            prefs[BASE_URL] = session.baseUrl
            prefs[TOKEN] = envelope
            prefs[USER_ID] = session.userId
            val active = session.activeInventoryId
            if (active == null) prefs.remove(ACTIVE_INVENTORY_ID) else prefs[ACTIVE_INVENTORY_ID] = active
        }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }
}

actual fun tokenStore(): TokenStore =
    AndroidTokenStore(PlatformContext.context.sessionDataStore, AesGcmTokenCipher(::keystoreKey))
