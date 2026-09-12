import { toApiError } from '@/api/errors'

/**
 * The form-level and page-level error surface. `request_id` is always shown: it is the only
 * string that ties a visible failure to `x-request-id` in the pod log.
 */
export function ErrorBanner({
  error,
  onRetry,
  className,
}: {
  error: unknown
  onRetry?: () => void
  className?: string
}) {
  if (error === null || error === undefined) return null
  const e = toApiError(error)
  const retryable = onRetry !== undefined
  return (
    <div className={className ?? 'banner'} role="alert">
      <p className="bannerMessage">{e.message}</p>
      {e.code === 'unavailable' && e.retryAfter !== null ? (
        <p className="bannerHint">Try again in {e.retryAfter}s.</p>
      ) : null}
      {retryable ? (
        <button type="button" onClick={onRetry}>
          Retry
        </button>
      ) : null}
      {e.requestId !== null ? (
        <p className="bannerId">
          <code>{e.requestId}</code>
        </p>
      ) : null}
    </div>
  )
}
