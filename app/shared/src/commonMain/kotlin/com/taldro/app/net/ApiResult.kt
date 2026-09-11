package com.taldro.app.net

/** The result of one API call. `requestId` is the `x-request-id` header, shown with server errors (spec 6.7). */
sealed interface ApiResult<out T> {
    data class Ok<T>(
        val value: T,
        val requestId: String?,
    ) : ApiResult<T>

    data class Err(
        val error: TaldroError,
    ) : ApiResult<Nothing>
}

inline fun <T, R> ApiResult<T>.map(f: (T) -> R): ApiResult<R> =
    when (this) {
        is ApiResult.Ok -> ApiResult.Ok(f(value), requestId)
        is ApiResult.Err -> this
    }

inline fun <T> ApiResult<T>.onOk(f: (T) -> Unit): ApiResult<T> {
    if (this is ApiResult.Ok) f(value)
    return this
}

inline fun <T> ApiResult<T>.onErr(f: (TaldroError) -> Unit): ApiResult<T> {
    if (this is ApiResult.Err) f(error)
    return this
}
