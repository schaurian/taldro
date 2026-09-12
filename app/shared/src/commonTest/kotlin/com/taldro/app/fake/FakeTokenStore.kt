package com.taldro.app.fake

import com.taldro.app.auth.StoredSession
import com.taldro.app.auth.TokenStore

/**
 * In-memory TokenStore recording every write() and clear() (as null) in order;
 * `failReads` simulates a lost Keystore key (spec 6.2).
 */
class FakeTokenStore(
    initial: StoredSession? = null,
) : TokenStore {
    var stored: StoredSession? = initial
    private val log = mutableListOf<StoredSession?>()
    val writes: List<StoredSession?> get() = log
    var failReads: Boolean = false

    override suspend fun read(): StoredSession? = if (failReads) null else stored

    override suspend fun write(session: StoredSession) {
        stored = session
        log += session
    }

    override suspend fun clear() {
        stored = null
        log += null
    }
}
