import { useState } from 'react'

import type { TokenDto } from '@/api/types'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState } from '@/components/EmptyState'
import { ErrorBanner } from '@/components/ErrorBanner'
import { useToast } from '@/components/Toasts'
import { formatDateTime } from '@/lib/format'

import { useRevokeToken, useTokens } from './useAccount'

export function TokensPage({ onSignedOut }: { onSignedOut: () => void }) {
  const tokens = useTokens()
  const revoke = useRevokeToken()
  const toast = useToast()
  const [target, setTarget] = useState<TokenDto | null>(null)
  const stale = revoke.error?.code === 'not_found'

  // Current first, then most recently used. The one you are holding is the one you look for.
  const list = [...(tokens.data ?? [])].sort((a, b) => {
    if (a.current !== b.current) return a.current ? -1 : 1
    return (b.last_used_at ?? '').localeCompare(a.last_used_at ?? '')
  })

  return (
    <>
      <h1 tabIndex={-1}>Signed-in devices</h1>
      <p className="hint">
        Every sign-in creates a token that does not expire on its own. Revoking one signs that
        device out immediately.
      </p>

      {/* Only the list's own failure belongs here. A refused revoke stays in the dialog that
          asked for it, where the reader is looking, rather than appearing twice. */}
      <ErrorBanner error={tokens.error} onRetry={() => void tokens.refetch()} />
      {stale ? (
        // A live region: this paragraph appears on a page that is already mounted, in the same
        // moment the dialog closes and the row it named disappears, so a reader who is not
        // watching that corner of the page would otherwise get no explanation at all.
        <p className="hint" role="status">
          That device was already signed out. The list has been refreshed.
        </p>
      ) : null}

      {tokens.isSuccess && list.length === 0 ? (
        <EmptyState title="No devices" body="Nothing is signed in, which should be impossible." />
      ) : null}

      <ul className="sessionList" aria-label="Signed-in devices">
        {list.map((t) => (
          <li key={t.id}>
            <div>
              <strong>{t.name}</strong>
              {t.current ? <span className="sessionBadge">this browser</span> : null}
              <p className="muted">
                Added {formatDateTime(t.created_at)} · last used{' '}
                {formatDateTime(t.last_used_at, 'never')}
              </p>
            </div>
            <div className="sessionActions">
              <button
                type="button"
                className="danger"
                onClick={() => {
                  // A refusal from the last attempt would otherwise arm the next dialog with a
                  // banner about a device the reader is no longer asking about.
                  revoke.reset()
                  setTarget(t)
                }}
              >
                Revoke {t.name}
              </button>
            </div>
          </li>
        ))}
      </ul>

      <ConfirmDialog
        open={target !== null}
        title={target?.current === true ? 'Sign this browser out' : `Revoke ${target?.name ?? ''}`}
        body={
          target?.current === true
            ? // Revoking the current token is a sign-out with extra steps. Saying so beforehand
              // is the difference between a feature and a mystery.
              'This is the token this browser is using, so you will be signed out straight away and will have to sign in again.'
            : `${target?.name ?? 'That device'} is signed out immediately and has to sign in again to get back.`
        }
        {...(target?.current === true ? { confirmWord: target.name } : {})}
        confirmLabel={target?.current === true ? 'Sign out this browser' : 'Revoke'}
        destructive
        busy={revoke.isPending}
        error={stale ? null : revoke.error}
        onCancel={() => {
          setTarget(null)
          revoke.reset()
        }}
        onConfirm={() => {
          const t = target
          if (t === null) return
          revoke.mutate(t, {
            onSuccess: () => {
              setTarget(null)
              if (t.current) {
                // The cookie still holds a token the API no longer knows, so the next request
                // would be a 401 from a page that thinks it is signed in. Go now, deliberately --
                // and the hook has not asked for the list again, for that same reason.
                onSignedOut()
              } else {
                toast(`${t.name} signed out.`)
              }
            },
            onError: (e) => {
              // Already revoked elsewhere: the hook has asked for the list again and the row is
              // on its way out, so there is nothing left in this dialog to confirm. Every other
              // failure keeps the dialog open with its message, which is where the reader is.
              if (e.code === 'not_found') setTarget(null)
            },
          })
        }}
      />
    </>
  )
}
