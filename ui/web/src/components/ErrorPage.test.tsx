import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createElement } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { AppErrorBoundary } from '@/components/AppErrorBoundary'
import { ErrorPage } from '@/components/ErrorPage'
import { router } from '@/router'

function setLanguage(language: string) {
  vi.spyOn(navigator, 'language', 'get').mockReturnValue(language)
}

afterEach(() => {
  vi.restoreAllMocks()
})

// Rendered bare, with no providers, on purpose: that is the situation this page exists for.
describe('ErrorPage', () => {
  // Mutation: drop the "Copy details" button, or copy something other than `errorDetails` -> red.
  it('copies the version, the route and the scrubbed error to the clipboard', async () => {
    const writeText = vi.fn<(text: string) => Promise<void>>().mockResolvedValue(undefined)
    // After `userEvent.setup()`, which installs a clipboard stub of its own.
    const user = userEvent.setup()
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    window.history.pushState({}, '', '/inv/0192f6a4-7e1b-7c3d-9a8e-1f2e3d4c5b6a/items?q=ring')
    render(<ErrorPage error={new Error('no item "Grandma\'s ring"')} />)

    await user.click(screen.getByRole('button', { name: 'Copy details' }))

    expect(writeText).toHaveBeenCalledOnce()
    const text = writeText.mock.calls[0]![0]
    expect(text).toMatch(/^taldro dev\n/)
    expect(text).toContain('Route: /inv/<id>/items')
    expect(text).toContain('Error: Error: no item "…"')
    expect(text).not.toContain('Grandma')
    expect(text).not.toContain('q=ring')
    expect(await screen.findByText(/^Copied\./)).toBeInTheDocument()
  })

  it('says so when the browser will not copy', async () => {
    const user = userEvent.setup()
    Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true })
    render(<ErrorPage error={new Error('x')} />)
    await user.click(screen.getByRole('button', { name: 'Copy details' }))
    expect(await screen.findByText(/would not copy/)).toBeInTheDocument()
  })

  // Mutation: point the link anywhere but the feedback mailto -> red.
  it('offers a mail to us, prefilled, that the reader sends themselves', () => {
    render(<ErrorPage error={new Error('x')} />)
    const href = screen.getByRole('link', { name: 'Write to us' }).getAttribute('href') ?? ''
    expect(href).toMatch(/^mailto:taldro@schauer\.to\?subject=taldro%20feedback&body=/)
    expect(decodeURIComponent(href)).toContain('Version: dev')
  })

  // Mutation: make `copyFor` always answer English -> red.
  it('speaks German to a German browser', () => {
    setLanguage('de-DE')
    render(<ErrorPage error={new Error('x')} />)
    expect(screen.getByText('Etwas ist schiefgelaufen.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Details kopieren' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Schreib uns' })).toBeInTheDocument()
  })

  it('speaks English to every other browser', () => {
    setLanguage('fr-FR')
    render(<ErrorPage error={new Error('x')} />)
    expect(screen.getByText('Something went wrong.')).toBeInTheDocument()
  })
})

describe('the boundaries', () => {
  // Mutation: drop `defaultErrorComponent` from `router.tsx` -> TanStack's own bare error UI.
  it('every route fails into the error page', () => {
    const component = router.options.defaultErrorComponent
    expect(component).toBeDefined()
    render(createElement(component!, { error: new Error('boom'), reset: () => {} }))
    expect(screen.getByRole('button', { name: 'Copy details' })).toBeInTheDocument()
  })

  // Mutation: render `children` unconditionally in `AppErrorBoundary` -> the throw unmounts all.
  it('a throw above the routes ends on the error page, not on an empty root', () => {
    // React logs a caught render error; that is expected here and not the test's output.
    vi.spyOn(console, 'error').mockImplementation(() => {})
    function Thrower(): never {
      throw new Error('provider broke')
    }
    render(
      <AppErrorBoundary>
        <Thrower />
      </AppErrorBoundary>,
    )
    expect(screen.getByText('Something went wrong.')).toBeInTheDocument()
    expect(screen.getByText('provider broke')).toBeInTheDocument()
  })
})
