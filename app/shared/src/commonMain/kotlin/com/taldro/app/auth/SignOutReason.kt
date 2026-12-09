package com.taldro.app.auth

/**
 * Expired: a 401 from any call, or restore() rejected. UserRequested: Settings › Sign out, or revoking this token.
 * AccountDeleted: the account itself is gone, so Sign in says that instead of "token was revoked".
 */
enum class SignOutReason { Expired, UserRequested, AccountDeleted }
