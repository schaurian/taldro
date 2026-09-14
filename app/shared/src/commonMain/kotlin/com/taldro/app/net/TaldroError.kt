package com.taldro.app.net

/** One failing field of a 422 `validation_failed`; `field` is what `<screen>.fieldError.<field>` is keyed by. */
data class FieldError(
    val field: String,
    val message: String,
)

/**
 * Every error the app can see (spec 6.7). `code` is the API `code`, or `network` / `timeout` / `overflow` for the
 * client-side ones, and is what every `*.errorCode` node renders, so flows assert on codes and never on copy.
 */
sealed interface TaldroError {
    val status: Int?
    val message: String
    val requestId: String?
    val code: String

    data class Unauthorized(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "unauthorized"
    }

    data class InvalidCredentials(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "invalid_credentials"
    }

    data class Forbidden(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "forbidden"
    }

    data class NotFound(
        val resource: String?,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "not_found"
    }

    data class Timeout(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "timeout"
    }

    data class EmailTaken(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "email_taken"
    }

    data class TagTaken(
        val tag: String,
        val itemId: String,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "tag_taken"
    }

    data class Cycle(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "cycle"
    }

    data class LastOwner(
        val inventoryIds: List<String>,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "last_owner"
    }

    data class NotTrashed(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "not_trashed"
    }

    data class InviteExpired(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "invite_expired"
    }

    data class PayloadTooLarge(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "payload_too_large"
    }

    data class UnsupportedMedia(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "unsupported_media_type"
    }

    data class Validation(
        val fields: List<FieldError>,
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "validation_failed"
    }

    data class BadRequest(
        override val status: Int?,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String get() = "bad_request"
    }

    /** 500 `internal`, 503 `unavailable`, an unknown code and an unparsable body. */
    data class Server(
        override val status: Int,
        override val message: String,
        override val requestId: String?,
    ) : TaldroError {
        override val code: String
            get() =
                when (status) {
                    500 -> "internal"
                    503 -> "unavailable"
                    else -> "server"
                }
    }

    data class Network(
        val cause: Throwable,
    ) : TaldroError {
        override val status: Int? get() = null
        override val message: String get() = cause.message ?: "No connection"
        override val requestId: String? get() = null
        override val code: String get() = "network"
    }

    /**
     * Client only: the server (or a local pre-check) answered a write with a REFUSAL rather than an error —
     * the tag is taken, the box is inside the thing, the member may only look. It is not retryable and it is
     * not a fault; it is the answer, and the sheet has to be able to show it (`sheetBannerError`).
     */
    data class Refused(
        override val message: String,
    ) : TaldroError {
        override val status: Int? get() = null
        override val requestId: String? get() = null
        override val code: String get() = "refused"
    }

    /** Client only: the scan channel was full (spec 5.6). */
    data object Overflow : TaldroError {
        override val status: Int? get() = null
        override val message: String get() = "Too many scans at once"
        override val requestId: String? get() = null
        override val code: String get() = "overflow"
    }
}
