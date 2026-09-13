import type { ImageInfo } from '@/api/types'

/**
 * The entire image-display pipeline.
 *
 * `ImageInfo.url` and `thumb_url` are already root-relative `/api/v1/...` paths, and the UI
 * container injects `Authorization` on every `/api/v1/**` request — so an authenticated photo is
 * a plain `<img src>`. No fetch, no Blob, no `URL.createObjectURL`, no revoke, no refcount, no
 * LRU, no `useEffect` cleanup and nothing to leak under `StrictMode`. The browser's own HTTP
 * cache handles it, the API's `ETag` plus `Cache-Control: private, max-age=31536000, immutable`
 * makes a revisit a 304, and the `?v=` buster on the URL makes a replaced photo a new URL.
 */
export function Photo({
  image,
  alt,
  size,
}: {
  image: ImageInfo | null
  alt: string
  size: 'thumb' | 'full'
}) {
  if (image === null) {
    // The box is reserved either way, so the grid does not shift as photos arrive. It carries
    // no alt text: an absent photo is not information a screen reader needs read out.
    return <div className={size === 'thumb' ? 'thumb' : 'hero'} aria-hidden="true" />
  }
  if (size === 'thumb') {
    return (
      <img
        className="thumb"
        src={image.thumb_url}
        alt={alt}
        loading="lazy"
        decoding="async"
        width={256}
        height={256}
      />
    )
  }
  return (
    <img
      className="hero"
      src={image.url}
      alt={alt}
      decoding="async"
      width={image.width}
      height={image.height}
    />
  )
}
