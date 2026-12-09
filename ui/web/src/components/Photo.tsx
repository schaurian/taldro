import type { ImageInfo } from '@/api/types'

export type PhotoKind = 'container' | 'item'

/** The kind of empty photo box an item gets: a box glyph for a container, a thing otherwise. */
export function photoKind(item: { child_count: number }): PhotoKind {
  return item.child_count > 0 ? 'container' : 'item'
}

/**
 * The two glyphs of the empty photo box, Material's `inventory_2` and `category` (Apache 2.0) --
 * the SAME paths the apps draw (`TaldroIcons.Box` / `TaldroIcons.Item`), so a photoless thing
 * looks the same on every platform.
 */
function PlaceholderGlyph({ kind }: { kind: PhotoKind }) {
  return (
    <svg data-icon={kind === 'container' ? 'box' : 'item'} viewBox="0 0 24 24" fill="currentColor">
      {kind === 'container' ? (
        <path d="M20 2H4c-1 0-2 .9-2 2v3.01c0 .72.43 1.34 1 1.69V20c0 1.1 1.1 2 2 2h14c.9 0 2-.9 2-2V8.7c.57-.35 1-.97 1-1.69V4c0-1.1-1-2-2-2zm-5 12H9v-2h6v2zm5-7H4V4h16v3z" />
      ) : (
        <>
          <path d="M12 2l-5.5 9h11z" />
          <path d="M17.5 13c-2.49 0-4.5 2.01-4.5 4.5s2.01 4.5 4.5 4.5 4.5-2.01 4.5-4.5-2.01-4.5-4.5-4.5z" />
          <path d="M3 13.5h8v8H3z" />
        </>
      )}
    </svg>
  )
}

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
  kind = 'item',
}: {
  image: ImageInfo | null
  alt: string
  size: 'thumb' | 'full'
  /** What the empty box draws: a box for a container (`child_count > 0`), a thing otherwise. */
  kind?: PhotoKind
}) {
  if (image === null) {
    // The box is reserved either way, so the grid does not shift as photos arrive. It carries
    // no alt text: an absent photo is not information a screen reader needs read out. It is a
    // kraft-tinted square with one small glyph, not a bare grey one: a grid of photoless items
    // used to read as a wall of grey boxes (design review r1, P1 #4).
    return (
      <div
        className={`${size === 'thumb' ? 'thumb' : 'hero'} photo-empty`}
        aria-hidden="true"
        data-placeholder={kind}
      >
        <PlaceholderGlyph kind={kind} />
      </div>
    )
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
