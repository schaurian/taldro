/** Decorative when paired with the taldro wordmark or a labelled control. */
export function BrandMark({ print = false }: { print?: boolean }) {
  return (
    <span className={`taldro-mark${print ? ' taldro-mark-print' : ''}`} aria-hidden="true">
      <img className="taldro-mark-light" src="/taldro-mark.svg" alt="" width="48" height="30" />
      <img className="taldro-mark-dark" src="/taldro-mark-dark.svg" alt="" width="48" height="30" />
    </span>
  )
}
