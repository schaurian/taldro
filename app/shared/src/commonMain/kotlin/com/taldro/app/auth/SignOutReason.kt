package com.taldro.app.auth

/** Expired: a 401 from any call, or restore() rejected. UserRequested: Settings › Sign out, or revoking this token. */
enum class SignOutReason { Expired, UserRequested }
