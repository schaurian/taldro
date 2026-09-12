package com.taldro.app.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TokenStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "taldro_session.preferences_pb") }

    private val session =
        StoredSession(
            baseUrl = "https://staging.api.taldro.com",
            token = "tal_0123456789abcdefghijklmnopqrstuvwxyzABCDEFG",
            userId = "0191e6c0-0000-7000-8000-000000000001",
            activeInventoryId = "0191e6c0-0000-7000-8000-000000000002",
        )

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun roundTripKeepsEveryField() =
        runBlocking {
            val store =
                AndroidTokenStore(
                    dataStore(),
                    AesGcmTokenCipher(
                        ::aesKey.let {
                            val k = it();
                            { k }
                        },
                    ),
                )
            store.write(session)
            assertEquals(session, store.read())
            store.write(session.copy(activeInventoryId = null))
            assertEquals(session.copy(activeInventoryId = null), store.read())
        }

    @Test
    fun theTokenIsNotStoredInTheClearAndEveryWriteUsesAFreshIv() =
        runBlocking {
            val ds = dataStore()
            val key = aesKey()
            val store = AndroidTokenStore(ds, AesGcmTokenCipher { key })
            store.write(session)
            val first = ds.data.first()[stringPreferencesKey("token")]!!
            store.write(session)
            val second = ds.data.first()[stringPreferencesKey("token")]!!
            assertNotEquals(session.token, first)
            assertNotEquals(first, second)
            assertEquals(session.baseUrl, ds.data.first()[stringPreferencesKey("base_url")])
            assertEquals(session.userId, ds.data.first()[stringPreferencesKey("user_id")])
        }

    @Test
    fun clearLeavesNoSession() =
        runBlocking {
            val key = aesKey()
            val store = AndroidTokenStore(dataStore(), AesGcmTokenCipher { key })
            store.write(session)
            store.clear()
            assertNull(store.read())
        }

    @Test
    fun aDecryptFailureReadsAsNoSessionAndClearsTheRecord() =
        runBlocking {
            val ds = dataStore()
            val original = aesKey()
            AndroidTokenStore(ds, AesGcmTokenCipher { original }).write(session)
            // The key was lost (device restore): a different key cannot open the blob.
            val restored = AndroidTokenStore(ds, AesGcmTokenCipher { aesKey() })
            assertNull(restored.read())
            assertNull(AndroidTokenStore(ds, AesGcmTokenCipher { original }).read())
        }

    @Test
    fun aRecordWithoutATokenReadsAsNoSession() =
        runBlocking {
            val ds = dataStore()
            ds.edit { it[stringPreferencesKey("base_url")] = session.baseUrl }
            assertNull(AndroidTokenStore(ds, AesGcmTokenCipher { aesKey() }).read())
        }
}
