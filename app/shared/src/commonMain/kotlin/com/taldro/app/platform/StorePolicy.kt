package com.taldro.app.platform

/**
 * What the store this build ships through lets the app offer around paid plans (hosted billing spec, "Android
 * and iOS": the apps show no price, no buy button, no link or instruction to buy).
 *
 * [planKeyEntry] is the one difference. App Store guideline 3.1.1 refuses an app that unlocks features with a
 * licence key bought outside the app, so on iOS the plan screen has no key form, no hint that points to buying
 * and no way to remove a key; a plan already attached to the account still works and shows its status, keys and
 * allowance. Google Play allows access to a subscription bought elsewhere as long as the app does not steer to
 * that purchase, so Android keeps the form.
 */
data class StorePolicy(
    val planKeyEntry: Boolean,
)

expect fun storePolicy(): StorePolicy
