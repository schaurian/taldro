import { screen, within } from '@testing-library/react'
import { HttpResponse, http } from 'msw'
import type { ReactNode } from 'react'
import { describe, expect, it } from 'vitest'

import { InventoryContext, caps } from '@/api/roles'
import type { InventorySummary } from '@/api/types'
import { inventory, printer, printersView } from '../../../test/fixtures'
import { base } from '../../../test/handlers'
import { renderWithRouter } from '../../../test/renderWithRouter'
import { server } from '../../../test/server'

import * as copy from './printCopy'
import { PrintersPage } from './PrintersPage'

/**
 * The monochrome redesign (docs/design/monochrome.md) took the hue out of every status here, so
 * what told them apart has to be something else: a shape, a glyph and the words (sections 3, 5
 * and 6). These pin that the cue survived the colour.
 */
function mount(node: ReactNode, inv: InventorySummary = inventory) {
  return renderWithRouter(
    <InventoryContext.Provider value={{ inventory: inv, caps: caps(inv.role) }}>
      {node}
    </InventoryContext.Provider>,
  )
}

const agent = (online: boolean) => ({
  id: '55555555-5555-7555-8555-000000000002',
  name: 'keller-pi',
  version: '0.18.0',
  online,
  last_seen_at: '2026-09-28T10:00:00Z',
  queues: [],
})

function badge(card: HTMLElement, word: string) {
  return within(card).getByText(word).closest('.mantine-Badge-root') as HTMLElement
}

describe('printers without hue', () => {
  /** Mutation: render `PresenceDot online` unconditionally in `PrinterCard` -> fails. */
  it('online is a solid dot and offline a hollow ring, beside the word', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(
          printersView(
            [
              printer({ online: true }),
              printer({ id: '66666666-6666-7666-8666-000000000002', online: false }),
            ],
            [agent(false)],
          ),
        ),
      ),
    )
    await mount(<PrintersPage />)
    const on = await screen.findByTestId(`printers.printer.${printer().id}`)
    const off = screen.getByTestId('printers.printer.66666666-6666-7666-8666-000000000002')
    expect(badge(on, copy.ONLINE).querySelector('[data-icon="presence-online"]')).not.toBeNull()
    expect(badge(off, copy.OFFLINE).querySelector('[data-icon="presence-offline"]')).not.toBeNull()
    const ag = screen.getByTestId(`printers.agent.${agent(false).id}`)
    expect(badge(ag, copy.OFFLINE).querySelector('[data-icon="presence-offline"]')).not.toBeNull()
  })

  /** Mutation: drop the `CircleAlertIcon` from `ErrorText` -> fails. */
  it('a refusal line carries the alert glyph, not only the red', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(
          printersView(
            [
              printer({
                media: { width_mm: 12, length_mm: null, kind: 'continuous' },
                fits: false,
              }),
            ],
            [],
          ),
        ),
      ),
    )
    await mount(<PrintersPage />)
    const line = await screen.findByText(copy.TOO_SMALL)
    expect(line.parentElement?.querySelector('svg[data-icon="circle-alert"]')).not.toBeNull()
  })

  /**
   * Spec section 3: an inline delete is a ghost button in the one red with a trash glyph, never
   * the red alone; and the glyph stays out of the button's name.
   * Mutation: drop `leftSection={<TrashIcon />}` from Remove printer -> fails.
   */
  it('Remove printer is a ghost destructive button with a trash glyph', async () => {
    server.use(
      http.get(`${base}/inventories/:inv/printers`, () =>
        HttpResponse.json(printersView([printer()], [])),
      ),
    )
    await mount(<PrintersPage />)
    const remove = await screen.findByRole('button', { name: copy.REMOVE_PRINTER })
    expect(remove).toHaveAttribute('data-variant', 'subtle')
    expect(remove.querySelector('svg[data-icon="trash"]')).not.toBeNull()
  })
})

/** This lane's modules, as text: inventories, members, invites, printers and labels. */
const lane = import.meta.glob<string>(
  ['../{inventories,members,invites,printers,labels}/**/*.{ts,tsx}', '!../**/*.test.{ts,tsx}'],
  { query: '?raw', import: 'default', eager: true },
)

describe('the administration and printing screens read the spec tokens', () => {
  it('scans the lane', () => {
    expect(Object.keys(lane).length).toBeGreaterThan(20)
  })

  /** Mutation: put `bg="var(--taldro-surface)"` back on `OverviewPage`'s card -> fails. */
  it('no legacy `--taldro-*` colour alias is left', () => {
    const left = Object.entries(lane).filter(([, text]) => /--taldro-/.test(text))
    expect(left.map(([path]) => path)).toEqual([])
  })

  /**
   * Filled red is for a confirm dialog's button only (spec section 3); every other destructive
   * trigger here is the ghost variant with a glyph. A `color="danger"` button with no `variant`
   * is the filled one. A tag ends at the first `>` that is not part of `=>` or `/>`.
   * Mutation: drop `variant="subtle"` from the Delete-inventory trigger in `SettingsPage` -> fails.
   */
  it('no filled red button outside a confirm dialog', () => {
    const filled = Object.entries(lane).flatMap(([path, text]) =>
      [...text.matchAll(/<Button\b[\s\S]*?(?<![=/])>/g)]
        .map((m) => m[0])
        .filter((tag) => /color="danger"/.test(tag) && !/variant=/.test(tag))
        .map((tag) => `${path}: ${tag}`),
    )
    expect(filled).toEqual([])
  })

  /**
   * Every red button here carries a glyph (spec section 3: "never red alone").
   * Mutation: drop `leftSection={<TrashIcon />}` from Revoke in `InvitesPage` -> fails.
   */
  it('every red button carries a glyph', () => {
    const bare = Object.entries(lane).flatMap(([path, text]) =>
      [...text.matchAll(/<Button\b[\s\S]*?(?<![=/])>/g)]
        .map((m) => m[0])
        .filter((tag) => /color="danger"/.test(tag) && !/leftSection=/.test(tag))
        .map((tag) => `${path}: ${tag}`),
    )
    expect(bare).toEqual([])
  })

  /**
   * Every status box carries an icon as well as words (spec section 5).
   * Mutation: drop `icon={<InfoIcon />}` from the "no longer available" alert -> fails.
   */
  it('every Alert carries an icon', () => {
    const bare = Object.entries(lane).flatMap(([path, text]) =>
      [...text.matchAll(/<Alert\b[\s\S]*?(?<![=/])>/g)]
        .map((m) => m[0])
        .filter((tag) => !/icon=/.test(tag))
        .map((tag) => `${path}: ${tag}`),
    )
    expect(bare).toEqual([])
  })
})
