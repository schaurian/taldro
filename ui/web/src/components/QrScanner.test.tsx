import { act, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { QrScanner } from '@/components/QrScanner'
import type { VideoFrames } from '../../test/videoFrames'
import { videoFrames } from '../../test/videoFrames'

import { render } from '../../test/render'

/**
 * A camera, faked at the one seam that matters. `navigator.mediaDevices` is absent in jsdom --
 * which is also what an insecure context and a desktop with no webcam look like from inside the
 * component -- so it is defined here rather than spied on, and deleted again afterwards.
 *
 * Two tracks, because a device with two cameras hands back two and stopping only the first is
 * exactly the bug that leaves the camera light on.
 */
function fakeCamera() {
  const stopped: string[] = []
  const tracks = [
    { label: 'back', stop: () => stopped.push('back') },
    { label: 'front', stop: () => stopped.push('front') },
  ]
  const stream = { getTracks: () => tracks } as unknown as MediaStream
  const getUserMedia = vi.fn().mockResolvedValue(stream)
  installCamera(getUserMedia)
  return { stopped, getUserMedia }
}

function installCamera(getUserMedia: unknown) {
  Object.defineProperty(navigator, 'mediaDevices', {
    value: { getUserMedia },
    configurable: true,
    writable: true,
  })
}

/** A native `BarcodeDetector` whose every frame goes through `detect`. */
function installDetector(detect: unknown) {
  vi.stubGlobal(
    'BarcodeDetector',
    class {
      detect = detect
    },
  )
}

/** A native `BarcodeDetector` that finds `found` in every frame. */
function stubDetector(found: { rawValue: string }[]) {
  const detect = vi.fn().mockResolvedValue(found)
  installDetector(detect)
  return detect
}

/**
 * Wait for the frame loop to have had `n` more chances to run. rAF and not a timeout: a wall
 * clock in an assertion is a test that fails on a loaded machine, and a frame scheduled by the
 * component is queued before this one and therefore runs before it.
 */
async function nextFrames(n: number) {
  for (let i = 0; i < n; i += 1) {
    await act(async () => {
      await new Promise<void>((resolve) => {
        requestAnimationFrame(() => resolve())
      })
    })
  }
}

const noop = () => undefined

describe('QrScanner', () => {
  /**
   * jsdom's `<video>` never produces a frame, and `lib/qr.ts` decodes nothing from a video that
   * has not -- so a scanner test says the camera is running before it can expect a decode. The
   * one test below about the moments before the first frame turns it off again.
   */
  let frames: VideoFrames

  beforeEach(() => {
    // jsdom's `play()` is a "not implemented" stub that returns undefined rather than a promise,
    // and every browser this ships to returns one.
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    frames = videoFrames()
  })

  afterEach(() => {
    frames.restore()
    Reflect.deleteProperty(navigator, 'mediaDevices')
    vi.unstubAllGlobals()
  })

  it('does not touch the camera until it is open', async () => {
    const { getUserMedia } = fakeCamera()
    stubDetector([])
    render(<QrScanner open={false} onRead={noop} onClose={noop} />)
    await act(async () => {
      await Promise.resolve()
    })
    // The whole reason the scanner is behind a button: a permission prompt on page load is an
    // ambush, and a reader who declines it once has declined it for the site.
    expect(getUserMedia).not.toHaveBeenCalled()
  })

  it('asks for the rear camera when it opens', async () => {
    const { getUserMedia } = fakeCamera()
    stubDetector([])
    render(<QrScanner open onRead={noop} onClose={noop} />)
    await vi.waitFor(() => expect(getUserMedia).toHaveBeenCalledTimes(1))
    expect(getUserMedia).toHaveBeenCalledWith({
      video: { facingMode: { ideal: 'environment' } },
      audio: false,
    })
  })

  it('stops every track and clears the element when it closes', async () => {
    const { stopped, getUserMedia } = fakeCamera()
    stubDetector([])
    const { rerender } = render(<QrScanner open onRead={noop} onClose={noop} />)
    await vi.waitFor(() => expect(getUserMedia).toHaveBeenCalledTimes(1))
    // Held before the close, because the dialog is a Mantine `Modal` and a closed one unmounts
    // its children -- the node this assertion is about is no longer in the document afterwards.
    // That is the behaviour we want (a closed scanner leaving a hidden `<video>` on every item
    // screen would be worse), and it does not weaken the assertion: the question is whether the
    // element the stream was attached to was released, and this is that element.
    const video = screen.getByLabelText<HTMLVideoElement>('Camera preview')

    rerender(<QrScanner open={false} onRead={noop} onClose={noop} />)
    // Both of them: one device, two cameras, two tracks, and a light that stays on for the one
    // nobody stopped. This is the most visible bug this component can ship.
    await vi.waitFor(() => expect(stopped).toEqual(['back', 'front']))
    expect(video.srcObject).toBeNull()
  })

  it('hands the decoded text back exactly once', async () => {
    fakeCamera()
    stubDetector([{ rawValue: 'probe-tag' }])
    const onRead = vi.fn()
    render(<QrScanner open onRead={onRead} onClose={noop} />)
    await vi.waitFor(() => expect(onRead).toHaveBeenCalledWith('probe-tag'))
    // The frame loop stops on the first hit. Without that, every animation frame reports the
    // same code again and the screen it feeds runs the same lookup forty times a second.
    await act(async () => {
      await Promise.resolve()
    })
    expect(onRead).toHaveBeenCalledTimes(1)
  })

  it('does not restart the camera when the screen holding it re-renders', async () => {
    const { getUserMedia } = fakeCamera()
    stubDetector([])
    function Host() {
      const [n, setN] = useState(0)
      return (
        <>
          <button type="button" onClick={() => setN(n + 1)}>
            bump {n}
          </button>
          {/* An inline arrow, which is what every caller writes: a new function identity on
              every render of this screen. An effect that depended on it would tear the stream
              down and ask for the camera again on each of them. */}
          <QrScanner open onRead={() => undefined} onClose={() => undefined} />
        </>
      )
    }
    render(<Host />)
    await vi.waitFor(() => expect(getUserMedia).toHaveBeenCalledTimes(1))
    await userEvent.click(screen.getByRole('button', { name: /bump/ }))
    await act(async () => {
      await Promise.resolve()
    })
    expect(getUserMedia).toHaveBeenCalledTimes(1)
  })

  it('reports a refused camera rather than showing an empty dialog', async () => {
    installCamera(() => Promise.reject(new DOMException('denied', 'NotAllowedError')))
    render(<QrScanner open onRead={noop} onClose={noop} />)
    // A Permissions-Policy refusal and a denied prompt are the same NotAllowedError, so the
    // message names both rather than guessing which one happened.
    expect(await screen.findByRole('alert')).toHaveTextContent(/camera is not available/i)
    // And the way out is still there: a dialog with no camera and no Cancel is a trap.
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeInTheDocument()
  })

  it('gives up and names the decoder when every frame fails to decode', async () => {
    const { stopped } = fakeCamera()
    /**
     * A decoder that cannot start in this browser at all, so it rejects on the first frame and
     * on every frame after it -- the way a wasm decoder does on a page whose CSP will not
     * compile WebAssembly. A rejection used to be indistinguishable from "no code in view",
     * which made that a live preview decoding nothing, reporting nothing, for ever.
     */
    const detect = vi.fn().mockRejectedValue(new Error('cannot compile WebAssembly'))
    installDetector(detect)
    const onRead = vi.fn()
    render(<QrScanner open onRead={onRead} onClose={noop} />)

    expect(await screen.findByRole('alert')).toHaveTextContent(/code reader could not start/i)
    // A camera message here would send the reader to site permissions they already granted.
    expect(screen.getByRole('alert')).not.toHaveTextContent(/camera is not available/i)
    expect(detect).toHaveBeenCalledTimes(3)

    // The loop is stopped, not merely quiet: two more frames go by and nothing tries again.
    await nextFrames(2)
    expect(detect).toHaveBeenCalledTimes(3)
    // And the camera went with it -- a light burning behind an error message is the bug this
    // component gets blamed for.
    expect(stopped).toEqual(['back', 'front'])
    expect(onRead).not.toHaveBeenCalled()
  })

  it('does not blame the decoder for the frames before the camera produced one', async () => {
    const { stopped } = fakeCamera()
    frames.arriving(false)
    /**
     * Chrome's `BarcodeDetector.detect()` rejects with "Invalid element or state" for a video
     * still at HAVE_NOTHING or HAVE_METADATA, and `play()`'s promise resolving is not that
     * state: a phone camera takes tens of milliseconds to deliver its first frame, and three
     * animation frames is about fifty. So the give-up rule, read literally, declares a perfectly
     * healthy Chrome decoder dead and releases the camera before the preview has even appeared.
     */
    const detect = vi.fn<() => Promise<{ rawValue: string }[]>>(() =>
      Promise.reject(new Error('Invalid element or state.')),
    )
    installDetector(detect)
    const onRead = vi.fn()
    render(<QrScanner open onRead={onRead} onClose={noop} />)

    // More frames than the give-up rule allows, with the camera still warming up.
    await nextFrames(5)
    expect(screen.queryByRole('alert')).toBeNull()
    expect(stopped).toEqual([])

    // And when the first frame does arrive, the scan works.
    detect.mockResolvedValue([{ rawValue: 'probe-tag' }])
    frames.arriving(true)
    await vi.waitFor(() => expect(onRead).toHaveBeenCalledWith('probe-tag'))
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('keeps scanning after a single frame fails to decode', async () => {
    fakeCamera()
    const detect = vi
      .fn()
      .mockRejectedValueOnce(new Error('one bad frame'))
      .mockResolvedValue([{ rawValue: 'probe-tag' }])
    installDetector(detect)
    const onRead = vi.fn()
    render(<QrScanner open onRead={onRead} onClose={noop} />)

    // One unlucky frame is not a broken decoder: the message is for a decoder that never works,
    // and a scanner that quit on the first hiccup would be worse than the silence it replaced.
    await vi.waitFor(() => expect(onRead).toHaveBeenCalledWith('probe-tag'))
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('tells its owner when Escape closes the dialog', async () => {
    fakeCamera()
    stubDetector([])
    const onClose = vi.fn()
    render(<QrScanner open onRead={noop} onClose={onClose} />)
    // The platform closes a modal dialog on Escape by itself. Without this the owner's `open`
    // stays true, the dialog can never be opened again -- and the camera is never torn down.
    await userEvent.keyboard('{Escape}')
    await vi.waitFor(() => expect(onClose).toHaveBeenCalled())
  })
})
