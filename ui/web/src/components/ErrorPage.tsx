import { useState } from 'react'

import { toApiError } from '@/api/errors'
import { copyToClipboard } from '@/lib/clipboard'
import { APP_VERSION, errorDetails, feedbackMailto, webPlatform } from '@/lib/feedback'

/**
 * What the reader sees when something failed that no screen handles: a route's loader or guard
 * rejected, or a component threw while rendering. It is the router's `defaultErrorComponent`
 * (every route's boundary) and `AppErrorBoundary`'s fallback (anything above the routes).
 *
 * Plain elements, never Mantine, for the reason `BootFallback.tsx` gives: this can render with no
 * `MantineProvider` above it at all -- the first match failing, or the provider tree itself having
 * thrown -- and a Mantine component there would throw again inside the error page.
 *
 * English or German by the browser's language. The rest of the web UI is English-only, but this
 * page is the one a reader reaches when the app has stopped working, and it is short enough to
 * say both properly.
 *
 * Nothing is sent anywhere. "Copy details" puts a scrubbed report on the reader's clipboard and
 * "Write to us" opens their own mail app; what reaches us is what they choose to send.
 */
export function ErrorPage({ error }: { error: unknown }) {
  const t = copyFor(navigator.language)
  const [copied, setCopied] = useState<'idle' | 'copied' | 'failed'>('idle')
  // `toApiError` never throws and always yields a message, including for a bare network failure.
  const { message } = toApiError(error)
  const details = errorDetails({
    version: APP_VERSION,
    platform: webPlatform(),
    route: window.location.pathname,
    error,
  })
  const copy = () => {
    copyToClipboard(details).then(
      () => setCopied('copied'),
      () => setCopied('failed'),
    )
  }
  return (
    <div className="boot" lang={t.lang}>
      <p className="bootMsg">{t.title}</p>
      <p className="bootDetail">{t.body}</p>
      <p className="bootDetail">{message}</p>
      <div className="bootActions">
        {/* A plain reload, not `router.invalidate()`: whatever failed may have happened before
            any provider mounted, so the cheapest correct recovery is the one that rebuilds it. */}
        <button type="button" onClick={() => window.location.reload()}>
          {t.retry}
        </button>
        <button type="button" onClick={copy}>
          {t.copy}
        </button>
        <a href={feedbackMailto(APP_VERSION, webPlatform())}>{t.write}</a>
      </div>
      {/* A plain paragraph, not a live region: `Toasts` owns the app's only one (API spec
          section 11), and there is no `Toasts` above a page that may have no providers at all. */}
      {copied === 'idle' ? null : (
        <p className="bootDetail">{copied === 'copied' ? t.copied : t.copyFailed}</p>
      )}
      <details className="bootReport">
        <summary>{t.show}</summary>
        <pre>{details}</pre>
      </details>
    </div>
  )
}

interface Copy {
  lang: string
  title: string
  body: string
  retry: string
  copy: string
  copied: string
  copyFailed: string
  write: string
  show: string
}

const EN: Copy = {
  lang: 'en',
  title: 'Something went wrong.',
  body: 'taldro hit an error it could not recover from. Reloading usually helps.',
  retry: 'Try again',
  copy: 'Copy details',
  copied: 'Copied. Paste them into a mail to us if you like.',
  copyFailed: 'This browser would not copy. The details are below.',
  write: 'Write to us',
  show: 'Show details',
}

const DE: Copy = {
  lang: 'de',
  title: 'Etwas ist schiefgelaufen.',
  body: 'taldro ist auf einen Fehler gestoßen. Neu laden hilft meistens.',
  retry: 'Erneut versuchen',
  copy: 'Details kopieren',
  copied: 'Kopiert. Füge sie gern in eine Mail an uns ein.',
  copyFailed: 'Der Browser hat das Kopieren verweigert. Die Details stehen unten.',
  write: 'Schreib uns',
  show: 'Details anzeigen',
}

/** German for a German browser, English for every other. */
export function copyFor(language: string | undefined): Copy {
  return language?.toLowerCase().startsWith('de') ? DE : EN
}
