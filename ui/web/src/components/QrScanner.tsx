import { useEffect, useRef, useState } from 'react'

import { makeQrReader } from '@/lib/qr'

/**
 * How many decode attempts in a row may reject before the scanner stops and says so. A decoder
 * that works rejects on none of them -- "no code in this frame" is a `null`, not a throw -- so
 * this only has to be high enough to survive a frame arriving mid-teardown.
 */
const DECODER_ATTEMPTS = 3

/**
 * The camera never starts without a click, so the permission prompt is always the answer to a
 * deliberate action rather than an ambush on page load. Everything is torn down on close: an
 * abandoned `MediaStream` keeps the camera light on, which is alarming and looks like a bug.
 *
 * jsdom covers this as far as jsdom goes -- the camera untouched until `open`, every track
 * stopped on close, a decoder that never works saying so. The rest was settled against a build
 * of this branch in a real browser, with a camera device playing a real QR code: the camera
 * asked for on the press and never on load, the fallback decoder reading that code off a live
 * frame under the production CSP, every track ended on Cancel, and the frame loop waiting out a
 * camera warm-up without blaming the decoder for it. What nothing here reaches is a phone:
 * `facingMode: environment` picking the rear camera, and `playsInline` keeping iOS Safari from
 * playing the preview full screen instead of in the dialog.
 */
export function QrScanner({
  open,
  onRead,
  onClose,
}: {
  open: boolean
  onRead: (text: string) => void
  onClose: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const video = useRef<HTMLVideoElement>(null)
  const [error, setError] = useState<string | null>(null)

  /**
   * The latest `onRead`, so the camera effect below can depend on `open` ALONE.
   *
   * Every caller passes an inline arrow, which is a new function on every render of the screen
   * holding the scanner -- and a screen with a query on it re-renders while the dialog is up. An
   * effect listing `onRead` in its dependencies would therefore tear the stream down and ask for
   * the camera again on each of those renders: a flickering preview, a second permission prompt
   * on some browsers, and frames decoded against a stream that is already stopping.
   */
  const latestRead = useRef(onRead)
  useEffect(() => {
    latestRead.current = onRead
  }, [onRead])

  useEffect(() => {
    const el = dialog.current
    if (el === null) return
    if (open && !el.open) el.showModal()
    if (!open && el.open) el.close()
  }, [open])

  /**
   * Escape closes a modal dialog by itself and fires `cancel`. Without this the owner's `open`
   * stays true while the DOM says otherwise -- the dialog can never be opened again and, worse,
   * the camera effect below never tears down, so the light stays on over a dialog that is gone.
   * Same shape, and the same reason, as `ConfirmDialog`.
   */
  useEffect(() => {
    const el = dialog.current
    if (el === null) return
    const handler = (e: Event) => {
      e.preventDefault()
      onClose()
    }
    el.addEventListener('cancel', handler)
    return () => el.removeEventListener('cancel', handler)
  }, [onClose])

  // And Escape itself, because a close watcher is not everywhere: jsdom has none at all, and
  // neither does a browser old enough to want the dialog polyfill. `ConfirmDialog` does the
  // same, for the same reason, which is why `onClose` has to be idempotent.
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape') return
      e.preventDefault()
      onClose()
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [open, onClose])

  useEffect(() => {
    // Read once, here, rather than in the cleanup: a ref read at teardown is a ref that may
    // already point somewhere else, which is what `react-hooks/exhaustive-deps` warns about.
    // The element is mounted for the life of the dialog -- the message is rendered beside it
    // rather than instead of it -- so this is the same node the whole way through.
    const el = video.current
    if (!open || el === null) return
    let stream: MediaStream | null = null
    let raf = 0
    let cancelled = false
    let reader: Awaited<ReturnType<typeof makeQrReader>> | null = null

    // The same three lines whether the dialog closed or the decoder gave up. Stop every track,
    // not only the first: a device with two cameras hands back two, and the light stays on for
    // the one nobody stopped.
    const releaseCamera = () => {
      stream?.getTracks().forEach((t) => t.stop())
      stream = null
      el.srcObject = null
    }

    const start = async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: { facingMode: { ideal: 'environment' } },
          audio: false,
        })
      } catch {
        // A denied prompt and a Permissions-Policy refusal are the same NotAllowedError, so the
        // message names both possibilities rather than guessing. A browser with no
        // `mediaDevices` at all -- an insecure context, a desktop with no camera -- throws a
        // TypeError on the same line and lands here too, which is the right answer for it.
        setError(
          'The camera is not available. Allow camera access for this site, or type the tag instead.',
        )
        return
      }
      if (cancelled) {
        releaseCamera()
        return
      }
      // A refusal that was since granted: clear the message, or the reader is left looking at
      // the previous attempt's error over a camera that is now working.
      setError(null)
      el.srcObject = stream
      await el.play().catch(() => undefined)
      reader = await makeQrReader()
      if (cancelled) {
        reader.stop()
        return
      }

      /**
       * A decode that REJECTS is not a frame with no code in it, and `.catch(() => null)` made
       * the two indistinguishable. That matters because a decoder which cannot start rejects on
       * every frame for ever rather than once -- a wasm decoder on a page whose CSP will not
       * compile WebAssembly was exactly that. Left silent it is a live preview that decodes
       * nothing, says nothing, and burns a frame loop at 60 fps. Consecutive, so one unlucky
       * frame is not treated as a broken decoder; reset on the first frame that answers.
       *
       * The frames spent waiting for the camera's first one never reach this counter: `read()`
       * decodes nothing before the video reports a frame, which is what keeps Chrome's
       * "Invalid element or state" rejection from being counted as a dead decoder.
       */
      let failures = 0

      const tick = async () => {
        if (cancelled || reader === null) return
        let text: string | null
        try {
          text = await reader.read(el)
        } catch {
          if (cancelled) return
          failures += 1
          if (failures < DECODER_ATTEMPTS) {
            raf = requestAnimationFrame(() => void tick())
            return
          }
          // A decoder failure, said as one: "the camera is not available" would send the reader
          // to the site permissions they already granted. The camera goes with it -- there is
          // nothing left to decode its frames, and a light burning behind an error message is
          // the bug this component is most often blamed for.
          setError('The code reader could not start in this browser. Type the tag instead.')
          releaseCamera()
          return
        }
        if (cancelled) return
        failures = 0
        if (text !== null && text !== '') {
          latestRead.current(text)
          return
        }
        raf = requestAnimationFrame(() => void tick())
      }
      void tick()
    }

    void start()
    return () => {
      cancelled = true
      cancelAnimationFrame(raf)
      reader?.stop()
      releaseCamera()
    }
  }, [open])

  return (
    <dialog ref={dialog} aria-labelledby="scanTitle">
      <h2 id="scanTitle">Point the camera at a code</h2>
      {error === null ? null : (
        <p className="fieldError" role="alert">
          {error}
        </p>
      )}
      {/* Always mounted and hidden rather than swapped out for the message: the effect needs
          this element to exist to attach a stream to it, and a `{error ? <p/> : <video/>}` swap
          means the attempt after permission was granted finds no element and quietly does
          nothing. `playsInline` is required or iOS Safari opens the video full screen instead of
          playing it in the dialog; `muted` is required or autoplay is refused outright. */}
      <video
        ref={video}
        className="scanner"
        hidden={error !== null}
        playsInline
        muted
        aria-label="Camera preview"
      />
      <div className="dialogActions">
        <button type="button" onClick={onClose}>
          Cancel
        </button>
      </div>
    </dialog>
  )
}
