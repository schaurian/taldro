import { createContext, useCallback, useContext, useMemo, useState } from 'react'
import type { ReactNode } from 'react'

interface Toast {
  id: number
  message: string
  tone: 'info' | 'error'
}

const Ctx = createContext<((message: string, tone?: 'info' | 'error') => void) | null>(null)

let nextId = 0

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([])

  const push = useCallback((message: string, tone: 'info' | 'error' = 'info') => {
    const id = nextId++
    setToasts((t) => [...t, { id, message, tone }])
    window.setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 6000)
  }, [])

  const value = useMemo(() => push, [push])

  return (
    <Ctx.Provider value={value}>
      {children}
      {/* Exactly one polite live region for the whole app. Two would interleave announcements. */}
      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((t) => (
          <p key={t.id} className={t.tone === 'error' ? 'toast toastError' : 'toast'}>
            {t.message}
          </p>
        ))}
      </div>
    </Ctx.Provider>
  )
}

export function useToast(): (message: string, tone?: 'info' | 'error') => void {
  const ctx = useContext(Ctx)
  if (ctx === null) throw new Error('useToast outside a ToastProvider')
  return ctx
}
