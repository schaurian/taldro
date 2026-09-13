/// <reference lib="webworker" />
import { targetSize } from './downscale'

interface Request {
  id: string
  file: Blob
  quality: number
  maxLongSide: number
}

self.addEventListener('message', (e: MessageEvent<Request>) => {
  const { id, file, quality, maxLongSide } = e.data
  void run(file, quality, maxLongSide).then(
    (result) => {
      // The Blob is structured-cloneable; there is nothing to transfer and nothing to revoke.
      self.postMessage({ id, ok: true, result })
    },
    (error: unknown) => {
      self.postMessage({
        id,
        ok: false,
        error: error instanceof Error ? error.message : 'The source image cannot be decoded.',
      })
    },
  )
})

async function run(file: Blob, quality: number, maxLongSide: number) {
  const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
  const { width, height } = targetSize(bitmap.width, bitmap.height, maxLongSide)
  const canvas = new OffscreenCanvas(width, height)
  const ctx = canvas.getContext('2d')
  if (ctx === null) throw new Error('The source image cannot be decoded.')
  ctx.drawImage(bitmap, 0, 0, width, height)
  bitmap.close()
  const blob = await canvas.convertToBlob({ type: 'image/jpeg', quality })
  return { blob, width, height }
}
