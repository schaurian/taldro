package com.taldro.app.platform

/** iOS has no import yet (`FilePick.ios.kt` answers "cancelled"), so there is never a record to keep. */
actual fun importResume(): ImportResume = ImportResume.InMemory()
