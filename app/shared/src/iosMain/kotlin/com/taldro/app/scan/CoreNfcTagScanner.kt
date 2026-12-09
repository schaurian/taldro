package com.taldro.app.scan

import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import com.taldro.app.platform.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import platform.CoreNFC.NFCFeliCaTagProtocol
import platform.CoreNFC.NFCISO15693TagProtocol
import platform.CoreNFC.NFCISO7816TagProtocol
import platform.CoreNFC.NFCMiFareTagProtocol
import platform.CoreNFC.NFCNDEFPayload
import platform.CoreNFC.NFCNDEFStatusNotSupported
import platform.CoreNFC.NFCNDEFTagProtocol
import platform.CoreNFC.NFCPollingISO14443
import platform.CoreNFC.NFCPollingISO15693
import platform.CoreNFC.NFCPollingISO18092
import platform.CoreNFC.NFCTagProtocol
import platform.CoreNFC.NFCTagReaderSession
import platform.CoreNFC.NFCTagReaderSessionDelegateProtocol
import platform.Foundation.NSError
import platform.darwin.NSObject

/**
 * CoreNFC is session-modal (spec 7.5): a reader session shows a system sheet, reads one tag and ends.
 * There is no ambient scanning on iOS, so [state] is [ScannerState.RequiresGesture] while idle and
 * [ScannerState.Reading] while a session is open, [arm] starts a session and [disarm] invalidates it.
 * `ArmScannerWhileResumed`'s app-scoped ON_RESUME arming must therefore not reach this scanner — a phone that
 * opened a system sheet every time the app came to the foreground would be unusable — and it does not, because
 * [ambient] is false and that gate arms an ambient scanner only.
 *
 * A tag's payload is its UID (API section 9), read from whichever protocol the tag conforms to, and
 * turned into lower-case hex by the shared [ScannedTag.nfc] — the same derivation the Android reader
 * uses, so a tag reads identically on both phones. A tag that also carries an NDEF Text or URI record
 * answers with that instead, through [NdefPayload]: a sticker written with #144's link form behaves
 * exactly like the printed QR of the same link, because both end up in `CodePayload.normalise`.
 */
class CoreNfcTagScanner(
    private val clock: AppClock = SystemClock,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    private val mutableState = MutableStateFlow(idleState())
    override val state: StateFlow<ScannerState> = mutableState.asStateFlow()

    /** CoreNFC has no background read at all: every session is a sheet the user asked for (7.5). */
    override val ambient: Boolean = false

    private var session: NFCTagReaderSession? = null

    /**
     * Idempotent (7.1): arming a session that is open is a no-op, and arming one that is Unavailable
     * cannot. Unlike Android there is no radio to leave on — every call opens a sheet the user sees.
     */
    override suspend fun arm() {
        if (!NFCTagReaderSession.readingAvailable) {
            mutableState.value = ScannerState.Unavailable
            return
        }
        if (session != null) return
        withContext(Dispatchers.Main) {
            val opened =
                NFCTagReaderSession(
                    pollingOption = NFCPollingISO14443 or NFCPollingISO15693 or NFCPollingISO18092,
                    delegate = delegate,
                    queue = null,
                )
            opened.alertMessage = ALERT
            opened.beginSession()
            session = opened
            mutableState.value = ScannerState.Reading
        }
    }

    override suspend fun disarm() {
        withContext(Dispatchers.Main) { endSession() }
    }

    private fun endSession() {
        session?.invalidateSession()
        session = null
        mutableState.value = idleState()
    }

    private fun idleState(): ScannerState =
        if (NFCTagReaderSession.readingAvailable) ScannerState.RequiresGesture else ScannerState.Unavailable

    private val delegate =
        object : NSObject(), NFCTagReaderSessionDelegateProtocol {
            override fun tagReaderSessionDidBecomeActive(session: NFCTagReaderSession) {
                mutableState.value = ScannerState.Reading
            }

            override fun tagReaderSession(
                session: NFCTagReaderSession,
                didInvalidateWithError: NSError,
            ) {
                // Every end of a session lands here, cancellation included; there is nothing to report,
                // because the sheet already told the user what happened.
                this@CoreNfcTagScanner.session = null
                mutableState.value = idleState()
            }

            override fun tagReaderSession(
                session: NFCTagReaderSession,
                didDetectTags: List<*>,
            ) {
                val tag = didDetectTags.firstOrNull() as? NFCTagProtocol ?: return
                session.connectToTag(tag) { error ->
                    if (error != null) {
                        session.invalidateSessionWithErrorMessage(UNREADABLE)
                    } else {
                        emitNdefOrUid(session, tag)
                    }
                }
            }
        }

    private fun emitNdefOrUid(
        session: NFCTagReaderSession,
        tag: NFCTagProtocol,
    ) {
        val ndef = tag as? NFCNDEFTagProtocol
        if (ndef == null) {
            emitUid(session, tag)
            return
        }
        ndef.queryNDEFStatusWithCompletionHandler { status, _, _ ->
            if (status == NFCNDEFStatusNotSupported) {
                emitUid(session, tag)
            } else {
                ndef.readNDEFWithCompletionHandler { message, _ ->
                    val payload =
                        message?.records?.firstNotNullOfOrNull { record ->
                            (record as? NFCNDEFPayload)?.let {
                                NdefPayload.of(
                                    typeNameFormat = it.typeNameFormat.toInt(),
                                    type = it.type.toByteArray(),
                                    payload = it.payload.toByteArray(),
                                )
                            }
                        }
                    if (payload != null) {
                        flow.tryEmit(ScannedTag(payload, ScanSource.NFC, clock.now()))
                        session.invalidateSession()
                    } else {
                        emitUid(session, tag)
                    }
                }
            }
        }
    }

    /** The UID, whichever protocol carries it. A tag with none emits nothing and the sheet says so. */
    private fun emitUid(
        session: NFCTagReaderSession,
        tag: NFCTagProtocol,
    ) {
        val uid =
            when (tag) {
                is NFCMiFareTagProtocol -> tag.identifier.toByteArray()
                is NFCISO15693TagProtocol -> tag.identifier.toByteArray()
                is NFCISO7816TagProtocol -> tag.identifier.toByteArray()
                is NFCFeliCaTagProtocol -> tag.currentIDm.toByteArray()
                else -> ByteArray(0)
            }
        if (uid.isEmpty()) {
            session.invalidateSessionWithErrorMessage(NO_ID)
            return
        }
        flow.tryEmit(ScannedTag.nfc(uid, clock.now()))
        session.invalidateSession()
    }

    private companion object {
        const val ALERT = "Hold the top of your iPhone near the tag"
        const val UNREADABLE = "Could not read that tag"
        const val NO_ID = "That tag has no readable id"
    }
}
