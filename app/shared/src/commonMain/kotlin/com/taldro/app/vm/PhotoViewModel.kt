package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.cache.ItemCache
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.compressForUpload
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * `pending` holds the bytes the user just captured or picked, before **Confirm**. Its equality is identity,
 * which is what a StateFlow of a new capture wants: two different shots are never equal.
 *
 * `errorCode` is what `photo.errorCode` renders. It is the API `code` of `error` for a failed write, and a
 * client-side code with no `error` when the camera or the picker refused — the global testTag rule wants a
 * code beside every `*.error` node, and a refusal has no envelope to take one from. The same pair carries
 * 6.7's in-flight 413 notice while the smaller re-send runs: the code `payload_too_large` with `error` still
 * null, because at that point nothing has failed.
 */
data class PhotoUiState(
    val itemId: String,
    val item: ItemDto? = null,
    val capturing: Boolean = true,
    val pending: ByteArray? = null,
    val busy: Boolean = false,
    val canEdit: Boolean = false,
    val error: TaldroError? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

sealed interface PhotoEvent {
    /** The write finished: `Photo` pops and `Item`'s ON_RESUME refresh renders the new image (spec 4.5). */
    data object Close : PhotoEvent
}

@Suppress("LongParameterList") // The route's two arguments, four collaborators and the compressor seam: seven.
class PhotoViewModel(
    private val itemId: String,
    capture: Boolean,
    private val items: ItemRepository,
    private val cache: ItemCache,
    private val active: ActiveInventory,
    private val haptics: Haptics,
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        compressForUpload(bytes, edge, quality)
    },
) : ViewModel() {
    private val mutable =
        MutableStateFlow(
            PhotoUiState(itemId = itemId, item = cache.get(itemId), capturing = capture, canEdit = canEdit()),
        )
    val state: StateFlow<PhotoUiState> = mutable.asStateFlow()

    private val mutableEvents = MutableSharedFlow<PhotoEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<PhotoEvent> = mutableEvents.asSharedFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            // `get` answers `ItemDetail` — the item's fields flattened plus `path`, which this screen does
            // not render; `toItem()` is task 6's field-by-field copy into the `ItemDto` the state holds.
            when (val result = items.get(itemId)) {
                is ApiResult.Ok ->
                    mutable.update {
                        it.copy(item = result.value.toItem(), canEdit = canEdit()).cleared()
                    }
                is ApiResult.Err -> mutable.update { it.failed(result.error) }
            }
        }
    }

    /**
     * Normalises the capture now rather than at **Use photo**, so that `pending` is exactly the JPEG that
     * will be sent. A CameraX capture carries its rotation in EXIF and leaves the pixels landscape;
     * `decodeToImageBitmap`, the common decoder the preview uses, ignores EXIF. Compressing only at Confirm
     * therefore previewed the shot sideways and uploaded it upright — the picture was never wrong, but the
     * one a person looks at before deciding was.
     */
    fun captured(bytes: ByteArray?) {
        if (bytes == null) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true).cleared() }
            val normalised = runCatching { compress(bytes, MAX_EDGE, QUALITY) }.getOrNull()
            if (normalised == null) {
                captureFailed(IllegalArgumentException("the capture could not be decoded"))
                return@launch
            }
            mutable.update { it.copy(pending = normalised, busy = false).cleared() }
        }
    }

    /**
     * The camera or the picker refused — no bytes, and not the user cancelling either (`captured(null)`).
     * [failure] is the platform exception the seam threw; the banner shows curated copy and the machine
     * half goes to `photo.errorCode`. Nothing was sent, so nothing is retried: the shutter stays put.
     */
    @Suppress("UnusedParameter") // The seam hands the failure over; the banner never shows its text.
    fun captureFailed(failure: Throwable) {
        haptics.play(Feedback.ERROR)
        mutable.update {
            it.copy(
                busy = false,
                error = null,
                errorCode = ERROR_CODE_CAPTURE,
                errorMessage = MESSAGE_CAPTURE_FAILED,
            )
        }
    }

    fun retake() = mutable.update { it.copy(pending = null).cleared() }

    fun replace() = mutable.update { it.copy(capturing = true, pending = null).cleared() }

    fun dismissError() = mutable.update { it.cleared() }

    /**
     * 6.5: JPEG at 2048 px / q85. 6.7: one 413 raises the banner "Photo is too big — retrying smaller" and
     * is re-sent once at 1536 px / q70; a second 413 is a failure, and there is never a third attempt. The
     * API's 413 is a body-size limit rather than a pixel one — its 8-megapixel budget sits well above a
     * 2048 px upload — so the retry earns its keep by being fewer bytes, not by being fewer pixels.
     */
    fun confirm() {
        val bytes = mutable.value.pending ?: return
        if (mutable.value.busy) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true).cleared() }
            // Already `MAX_EDGE` / `QUALITY`: `captured` normalised it so the preview and the upload are the
            // same bytes. Only the 413 retry compresses again, which is a re-encode of a JPEG on purpose.
            val first = items.setImage(itemId, bytes)
            val result =
                if (first is ApiResult.Err && first.error is TaldroError.PayloadTooLarge) {
                    // The banner goes up before the re-encode, so the second wait is explained while it happens.
                    mutable.update { it.retrying(first.error) }
                    items.setImage(itemId, compress(bytes, RETRY_MAX_EDGE, RETRY_QUALITY))
                } else {
                    first
                }
            finish(result, Feedback.ADDED)
        }
    }

    /** `removeImage` sends `{"image": null}` as an explicit null (6.1, 6.5). */
    fun delete() {
        if (mutable.value.busy) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true).cleared() }
            finish(items.removeImage(itemId), Feedback.NEUTRAL)
        }
    }

    private fun finish(
        result: ApiResult<ItemDto>,
        success: Feedback,
    ) {
        when (result) {
            is ApiResult.Ok -> {
                haptics.play(success)
                mutable.update {
                    // `cleared()` because a retried write leaves 6.7's in-flight banner up behind it.
                    it.copy(item = result.value, pending = null, capturing = false, busy = false).cleared()
                }
                mutableEvents.tryEmit(PhotoEvent.Close)
            }
            is ApiResult.Err -> {
                haptics.play(Feedback.ERROR)
                mutable.update { it.failed(result.error) }
            }
        }
    }

    private fun PhotoUiState.cleared() = copy(error = null, errorCode = null, errorMessage = null)

    /** 6.7: the first 413 is not a failure yet — `error` stays null and `busy` stays up while it is re-sent. */
    private fun PhotoUiState.retrying(failure: TaldroError) =
        copy(busy = true, error = null, errorCode = failure.code, errorMessage = MESSAGE_TOO_LARGE_RETRY)

    private fun PhotoUiState.failed(failure: TaldroError) =
        copy(busy = false, error = failure, errorCode = failure.code, errorMessage = messageFor(failure))

    private fun canEdit(): Boolean =
        active.current.value
            ?.role()
            ?.canEdit == true

    private fun messageFor(error: TaldroError): String =
        when (error) {
            is TaldroError.UnsupportedMedia -> MESSAGE_UNSUPPORTED
            is TaldroError.PayloadTooLarge -> MESSAGE_TOO_LARGE
            is TaldroError.Network -> MESSAGE_OFFLINE
            is TaldroError.Timeout -> MESSAGE_TIMEOUT
            else -> error.message
        }

    companion object {
        const val MAX_EDGE = 2048
        const val QUALITY = 85
        const val RETRY_MAX_EDGE = 1536
        const val RETRY_QUALITY = 70

        /** 6.7's 415 copy, verbatim. */
        const val MESSAGE_UNSUPPORTED = "That image format isn't supported"

        /** 6.7's 413 copy, verbatim: it is the in-flight banner, not a failure. */
        const val MESSAGE_TOO_LARGE_RETRY = "Photo is too big — retrying smaller"

        /** 6.7's second 413 copy, verbatim: the retry could not shrink it enough, and "retrying" would be a lie. */
        const val MESSAGE_TOO_LARGE = "That photo is too large, even shrunk"
        const val MESSAGE_OFFLINE = "No connection"
        const val MESSAGE_TIMEOUT = "The upload timed out"
        const val MESSAGE_CAPTURE_FAILED = "The camera could not take that photo"

        /** Client-side, like `network` and `timeout`: no envelope, so no API code (global testTag rule). */
        const val ERROR_CODE_CAPTURE = "capture_failed"
    }
}
