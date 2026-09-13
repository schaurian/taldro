import { Outlet } from '@tanstack/react-router'

import { AppProviders } from '@/components/Providers'
import { ToastProvider } from '@/components/Toasts'

export function App() {
  return (
    <AppProviders>
      <ToastProvider>
        {/* The first focusable node on every page. Every route provides #main. */}
        <a className="skip" href="#main">
          Skip to content
        </a>
        <Outlet />
      </ToastProvider>
    </AppProviders>
  )
}
