import { Button, Group, Modal, Stack, Text } from '@mantine/core'
import { useCallback, useEffect, useRef, useState } from 'react'

import { hasFrame, makeQrReader } from '@/lib/qr'

import { StatusIcon } from './StatusIcon'

/**
 * How many decode attempts in a row may reject before the scanner stops and says so. A decoder
 * that works rejects on none of them -- "no code in this frame" is a `null`, not a throw -- so
 * this only has to be high enough to survive a frame arriving mid-teardown.
 */
const DECODER_ATTEMPTS = 3

/**
 * How long a granted camera may take to produce its FIRST frame before the scanner gives up on
 * it, releases it and says so.
 *
 * The decoder has a give-up rule and the camera had none, and the camera is the half with no
 * signal of its own: a frame check failing is indistinguishable from "no code in this frame", so
 * the loop below reschedules for ever. A track handed back for a device another application
 * already holds, a virtual camera with nothing behind it, and a `play()` that never starts (its
 * rejection is swallowed on purpose, because a rejected autoplay is recoverable) all look
 * identical from here: a black rectangle, the OS camera indicator lit, a `requestAnimationFrame`
 * loop at display refresh rate, and nothing said. Each of them is something the reader can act
 * on the moment they are told which one it is.
 *
 * Eight seconds, chosen from both ends. A camera that works delivers its first frame tens of
 * milliseconds after `play()` resolves, and the slowest honest case -- a cold sensor on a low-end
 * phone, or an iOS camera resuming after an interruption -- is low single-digit seconds, so this
 * is far enough clear that it can never cut a working camera off mid-warm-up; that would be much
 * worse than the silence it replaces. It is also about as long as anybody will hold a phone over
 * a label watching an unexplained black box before deciding the app is broken.
 *
 * The clock starts when `getUserMedia` RESOLVES, not when the dialog opens: a reader who has not
 * answered the permission prompt yet has not got a camera that failed, and they are allowed to
 * take as long as they like over it.
 */
export const CAMERA_WARM_UP_MS = 8000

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
  /**
   * The `<video>`, and a flag saying whether it is on screen yet.
   *
   * Mantine's `Modal` renders through a `Portal`, and a portal creates its container in an
   * effect -- so on the render where `open` flips true the element does not exist, and a
   * `ref.current` read in the camera effect below is `null`. The effect would return early and
   * never run again, because `open` has not changed since: the camera would never start, in a
   * browser as much as in the suite.
   *
   * So the element lives in a ref (the camera effect MUTATES it -- `srcObject` -- and
   * `react-hooks/immutability` is right to refuse that on a `useState` value) and the flag is
   * the state, which is what puts the mount on the effect's dependency list.
   */
  const video = useRef<HTMLVideoElement | null>(null)
  const [mounted, setMounted] = useState(false)
  const attach = useCallback((el: HTMLVideoElement | null) => {
    video.current = el
    setMounted(el !== null)
  }, [])
  const [error, setError] = useState<string | null>(null)
  /**
   * Whether the camera has actually produced a frame yet, as opposed to having been granted.
   *
   * A viewfinder that is black because the camera is still warming up and one that is black
   * because another application holds the device look identical: `hasFrame()` failing is
   * indistinguishable from "no code in this frame". This says which of the two the reader is
   * looking at while it can still be either, and `CAMERA_WARM_UP_MS` is what decides, after a
   * bounded wait, that it was the second one.
   */
  const [live, setLive] = useState(false)

  /**
   * Both reset on every open/close transition, and adjusted DURING RENDER rather than in an
   * effect -- the shape `ListPage` and `DetailPage` already use, for the same two reasons:
   * React re-runs the body before committing anything, so neither value is ever painted stale,
   * and `react-hooks/set-state-in-effect` is right that the effect version is a wasted commit.
   *
   * `error` has to be one of them. Cleared only once the next `getUserMedia` resolved, a
   * declined prompt left "The camera is not available…" on screen -- correct until the reader
   * presses Scan again, at which point the dialog underneath the browser's live permission
   * prompt was insisting the camera had already been refused.
   */
  const [seenOpen, setSeenOpen] = useState(open)
  if (open !== seenOpen) {
    setSeenOpen(open)
    setError(null)
    setLive(false)
  }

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
    // The element is mounted for the life of the OPEN dialog -- the message is rendered beside
    // it rather than instead of it -- so this is the same node the whole way through, and the
    // cleanup below is releasing the stream it attached rather than whatever is there now.
    const el = video.current
    if (!open || el === null) return
    let stream: MediaStream | null = null
    let raf = 0
    let cancelled = false
    let reader: Awaited<ReturnType<typeof makeQrReader>> | null = null
    /** The warm-up bound, armed once the camera is granted and disarmed by its first frame. */
    let warmUp: ReturnType<typeof setTimeout> | undefined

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

      // Armed here rather than beside the frame loop, because the two `await`s below are part of
      // what it is bounding: a `play()` that never settles never reaches the loop at all, and
      // that is one of the three states this exists for.
      warmUp = setTimeout(() => {
        warmUp = undefined
        // `cancelled` first, so a tick or a `start()` still in flight stops rather than
        // reattaching to a stream that is about to be gone. Then the same teardown the
        // decoder's give-up rule runs.
        cancelled = true
        cancelAnimationFrame(raf)
        reader?.stop()
        // Named as the camera, not as permissions: this reader granted the camera, and sending
        // them to the site settings they already said yes to is the dead end the decoder message
        // exists to avoid too. The commonest cause by far is another application holding the
        // device, which is something they can actually go and fix.
        setError(
          'The camera did not start. Another app may still be using it — close that and try again, or type the tag instead.',
        )
        releaseCamera()
      }, CAMERA_WARM_UP_MS)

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
        // Asked before the decode and with the decoder's own predicate: a `read()` that answers
        // `null` means either "no code in this frame" or "no frame yet", and only the message
        // can tell them apart. The first frame is also what disarms the warm-up bound -- a
        // preview somebody is holding steady over a code must never be taken away underneath
        // them, however long they hold it there.
        if (warmUp !== undefined && hasFrame(el)) {
          clearTimeout(warmUp)
          warmUp = undefined
          setLive(true)
        }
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
      clearTimeout(warmUp)
      cancelAnimationFrame(raf)
      reader?.stop()
      releaseCamera()
    }
  }, [open, mounted])

  return (
    <Modal
      opened={open}
      onClose={onClose}
      title="Point the camera at a code"
      centered
      radius="lg"
      padding="lg"
      overlayProps={{ backgroundOpacity: 0.6, blur: 2 }}
      // Duration 0, as on the confirm dialogs: Mantine's transition mounts its children a frame
      // late, and this dialog's camera effect needs the `<video>` element to exist the moment
      // `open` turns true. The native `<dialog>` this replaces opened synchronously.
      transitionProps={{ duration: 0 }}
      closeButtonProps={{ 'aria-label': 'Close' }}
    >
      <Stack gap="md">
        {error === null ? null : (
          <Text size="sm" c="danger" role="alert">
            <StatusIcon name="circle-alert" />
            {error}
          </Text>
        )}
        {/* Not `role="status"`: the app allows exactly ONE polite live region, the toasts'
            (API design spec section 11), and this message is inside a dialog the reader has just
            deliberately opened and been focus-trapped into. It is there to be read, not
            announced over whatever else is being said. */}
        {error === null && !live ? <Text size="sm">Starting the camera…</Text> : null}
        {/* Always mounted and hidden rather than swapped out for the message: the effect needs
            this element to exist to attach a stream to it, and a `{error ? <p/> : <video/>}` swap
            means the attempt after permission was granted finds no element and quietly does
            nothing. `playsInline` is required or iOS Safari opens the video full screen instead of
            playing it in the dialog; `muted` is required or autoplay is refused outright. */}
        <video
          ref={attach}
          className="scanner"
          hidden={error !== null}
          playsInline
          muted
          aria-label="Camera preview"
        />
        <Group justify="flex-end">
          <Button type="button" variant="default" onClick={onClose}>
            Cancel
          </Button>
        </Group>
      </Stack>
    </Modal>
  )
}
