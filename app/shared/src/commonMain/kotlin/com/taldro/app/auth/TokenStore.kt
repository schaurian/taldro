package com.taldro.app.auth

/** Persistent storage for the session (spec 6.2). Android encrypts `token`; iOS gets a Keychain item later. */
interface TokenStore {
    suspend fun read(): StoredSession?

    suspend fun write(session: StoredSession)

    suspend fun clear()
}

expect fun tokenStore(): TokenStore
