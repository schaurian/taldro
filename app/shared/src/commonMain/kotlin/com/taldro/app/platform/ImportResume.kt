package com.taldro.app.platform

/**
 * Where the app keeps the one record of an unfinished photo upload between two runs (import plan of
 * 2026-09-21, decided question 5): on Android a file of its own in the app's private storage --
 * never the session's DataStore, which a sign-out wipes, and never `SharedPreferences`, which would
 * load a Teams-sized id map on every start. Suspending, because it is disk I/O and the view model
 * calls it from the main dispatcher.
 */
interface ImportResume {
    suspend fun read(): String?

    suspend fun write(record: String)

    suspend fun clear()

    /** What tests get: nothing reaches disk. Both platforms persist the record (ImportResume.android.kt, .ios.kt). */
    class InMemory(
        private var stored: String? = null,
    ) : ImportResume {
        override suspend fun read(): String? = stored

        override suspend fun write(record: String) {
            stored = record
        }

        override suspend fun clear() {
            stored = null
        }
    }
}

expect fun importResume(): ImportResume
