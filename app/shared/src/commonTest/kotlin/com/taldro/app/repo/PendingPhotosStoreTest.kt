package com.taldro.app.repo

import com.taldro.app.fake.EXPORTED_AT
import com.taldro.app.fake.SOURCE_INVENTORY
import com.taldro.app.platform.ImportResume
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PendingPhotosStoreTest {
    private val record = PendingPhotos("owner", "inv-new", SOURCE_INVENTORY, EXPORTED_AT, mapOf("arc-a" to "itm-a"))

    /** MUST-RUN (A3). One record per device, and it is one person's. */
    @Test
    fun aRecordIsOnlyReadBackForThePersonWhoWroteIt() =
        runTest {
            val store = PendingPhotosStore(ImportResume.InMemory())
            store.write(record)
            assertEquals(record, store.read("owner"))
            assertNull(store.read("someone-else"))
        }

    @Test
    fun clearingForSomeoneElseLeavesTheOwnersRecordWhereItIs() =
        runTest {
            val store = PendingPhotosStore(ImportResume.InMemory())
            store.write(record)
            store.clear("someone-else")
            assertEquals(record, store.read("owner"))
            store.clear("owner")
            assertNull(store.read("owner"))
        }

    @Test
    fun aRecordThatIsNotOneIsIgnoredRatherThanTrusted() =
        runTest {
            assertNull(PendingPhotosStore(ImportResume.InMemory("not json")).read("owner"))
        }
}
