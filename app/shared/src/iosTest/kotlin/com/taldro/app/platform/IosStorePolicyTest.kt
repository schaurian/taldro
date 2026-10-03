package com.taldro.app.platform

import kotlin.test.Test
import kotlin.test.assertFalse

/** App Store guideline 3.1.1: the iOS build offers no plan key entry (`StorePolicy`, `PlanStoreGateTest`). */
class IosStorePolicyTest {
    /** Mutation: the iOS actual returns `planKeyEntry = true` -> this fails. */
    @Test
    fun theIosBuildHasNoPlanKeyEntry() = assertFalse(storePolicy().planKeyEntry)
}
