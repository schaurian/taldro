import { useMemo } from 'react'

import { qrSvgPath } from '@/lib/qrcode'

/**
 * The white `<rect>` is not decoration: a QR rendered transparent over a dark-mode background is
 * inverted, and most readers refuse an inverted code. The colours are hard-coded rather than
 * tokenised for exactly that reason — this is the one element that must not follow the theme.
 */
export function QrCode({ text, label }: { text: string; label: string }) {
  const qr = useMemo(() => {
    try {
      return qrSvgPath(text)
    } catch {
      return null
    }
  }, [text])
  if (qr === null) return null
  return (
    <svg
      className="qr"
      viewBox={`0 0 ${qr.size} ${qr.size}`}
      role="img"
      aria-label={label}
      // shape-rendering keeps the modules crisp at any size; without it a scaled QR blurs and
      // a phone camera struggles with it.
      shapeRendering="crispEdges"
    >
      <rect width="100%" height="100%" fill="#fff" />
      <path d={qr.d} fill="#000" />
    </svg>
  )
}
