import {
  Anchor,
  Button,
  Group,
  NativeSelect,
  Paper,
  Stack,
  Switch,
  Text,
  TextInput,
  Title,
} from '@mantine/core'
import { useEffect, useState } from 'react'

import { roleSentence, useInventory } from '@/api/roles'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DangerZone } from '@/components/DangerZone'
import { ErrorBanner } from '@/components/ErrorBanner'
import { fieldError, useFieldErrors } from '@/components/FieldErrors'
import { useToast } from '@/components/Toasts'
import { COUNTER_EXHAUSTED, counterNumber } from '@/lib/itemNumber'
import { DemoLock } from '@/demo/DemoLock'
import { useDemo } from '@/demo/useDemo'
import {
  PURCHASE_DEFAULT_HINT,
  PURCHASE_DEFAULT_WARRANTY,
  PURCHASE_SAVE_DEFAULT,
  WARRANTY_TERMS,
  warrantyTerm,
} from '@/routes/receipts/receiptCopy'

import { useDeleteInventory, useRenameInventory, useUpdateInventory } from './useInventories'
import { TrashIcon } from './icons'

/**
 * The export, for every member and not only for an owner: a viewer already reads everything in the
 * inventory, so there is nothing here they could not fetch item by item -- this only saves them
 * doing it. Which is also why it sits ABOVE the owner gate below and is composed in both branches.
 *
 * A plain anchor, deliberately. The UI container proxies `/api/v1/**` and swaps the sealed session
 * cookie for the bearer, so a navigation to this URL is authenticated exactly as an `<img src>` is,
 * and the browser streams the archive straight to disk -- no fetch, no blob, no object URL, and no
 * ceiling on how large the file may be. `target="_blank"` is for the one answer that is not a
 * download: during the 60-second cooldown the API sends a JSON `rate_limited` document, and in the
 * same tab that would replace the page you were on.
 */
function ExportPanel({ inventoryId }: { inventoryId: string }) {
  const demo = useDemo() !== null
  const [left, startCooldown] = useExportCooldown(inventoryId)
  const cooling = left > 0
  return (
    <Paper withBorder radius="lg" p="md" bg="var(--card)">
      <Stack gap="sm">
        <Title order={2} fz="lg">
          Export
        </Title>
        <Text c="dimmed">
          Everything in this inventory as one zip file: items, photos, numbers, trash.
        </Text>
        <Group>
          {/* A demo exports nothing (spec D7). A link has no disabled state, so the demo gets a
              button that has one, in the same words. */}
          {demo ? (
            <DemoLock>
              <Button variant="default">Export inventory</Button>
            </DemoLock>
          ) : (
            // The same element whether cooling or not, so the focus a click left on it stays
            // there: an anchor swapped for a disabled button would drop it to the body.
            <Anchor
              href={`/api/v1/inventories/${inventoryId}/export`}
              target="_blank"
              rel="noopener noreferrer"
              {...(cooling ? { 'aria-disabled': true, c: 'dimmed' } : {})}
              onClick={(e) => {
                if (cooling) {
                  e.preventDefault()
                  return
                }
                startCooldown()
              }}
            >
              {cooling ? `Try again in ${left} s` : 'Export inventory'}
            </Anchor>
          )}
        </Group>
      </Stack>
    </Paper>
  )
}

/**
 * The API's `COOLDOWN_SECONDS` (`api/src/inventories/export/mod.rs`): one export per member per
 * inventory per minute (#201). A second click inside it opened a tab holding the raw JSON
 * `rate_limited` document (web audit 2026-12-25, #8), so the page counts the minute down itself.
 */
export const EXPORT_COOLDOWN_SECONDS = 60
const exportKey = (inv: string) => `taldro.exportAt.${inv}`

/**
 * Seconds left on this browser's last export of `inv`, and the call that starts the minute.
 *
 * Kept in `localStorage`, a per-viewer convenience only (the server's row is the rule), so a
 * reload inside the minute still counts down instead of offering a click that can only fail.
 * An export from another device is not seen here: that one still meets the server's answer.
 */
function useExportCooldown(inv: string): readonly [number, () => void] {
  const [at, setAt] = useState<number | null>(() => {
    try {
      const raw = window.localStorage.getItem(exportKey(inv))
      return raw === null ? null : Number(raw)
    } catch {
      return null
    }
  })
  const [now, setNow] = useState(() => Date.now())
  const left = at === null ? 0 : Math.ceil((at + EXPORT_COOLDOWN_SECONDS * 1000 - now) / 1000)
  const running = left > 0
  useEffect(() => {
    if (!running) return
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [running])
  const start = () => {
    const t = Date.now()
    setAt(t)
    setNow(t)
    try {
      window.localStorage.setItem(exportKey(inv), String(t))
    } catch {
      // Not remembered across a reload; the countdown on this page still runs.
    }
  }
  return [Math.min(Math.max(left, 0), EXPORT_COOLDOWN_SECONDS), start] as const
}

/** One name for the screen on every platform (review r1, #7): not "Home settings". */
export const SETTINGS_TITLE = 'Inventory settings'
export const DELETE_HEADING = 'Delete this inventory'

export function SettingsPage({ onDeleted }: { onDeleted: () => void }) {
  const { inventory, caps } = useInventory()
  const rename = useRenameInventory(inventory.id)
  const numbering = useUpdateInventory(inventory.id)
  const warranty = useUpdateInventory(inventory.id)
  /** Receipts (#377, D7): the term a purchase gets when its receipt states none. */
  const [months, setMonths] = useState(String(inventory.default_warranty_months ?? 24))
  const warrantyErrors = useFieldErrors(warranty.error)
  const del = useDeleteInventory()
  const toast = useToast()
  const [name, setName] = useState(inventory.name)
  const [confirming, setConfirming] = useState(false)
  const errors = useFieldErrors(rename.error)

  /**
   * The three numbering settings, seeded from the summary the way the name is.
   *
   * All three are `required: false` in the document for fixture reasons and the API always sends
   * them, so a missing one is a gap and never a state: each falls back to the API's own default,
   * `auto`, 0 and `false` (API spec section 9), so this block cannot paint a blank field or a
   * switch that disagrees with what the inventory actually does.
   */
  const numberingErrors = useFieldErrors(numbering.error)
  const [auto, setAuto] = useState((inventory.numbering ?? 'auto') === 'auto')
  const [next, setNext] = useState(String(inventory.next_number ?? 0))
  /**
   * The owner's own words -- "every id is only used once. So if something gets deleted, the
   * number is still taken. That can be changed though also in the settings" -- so the switch is
   * that sentence and the wire field is its negation. The default is ON, which is
   * `reuse_numbers: false`.
   */
  const [stayTaken, setStayTaken] = useState(!(inventory.reuse_numbers ?? false))

  const nextValue = Number.parseInt(next, 10)
  const nextOk = /^\d{1,7}$/.test(next.trim()) && nextValue >= 0 && nextValue <= COUNTER_EXHAUSTED
  const nextRendered = nextOk ? counterNumber(nextValue) : null

  /**
   * Each Save is enabled only once its own form differs from what is saved -- the apps' rule
   * (`SettingsScreen.kt`), and the web's buttons stood ready to save nothing (review r1, #19).
   */
  const savedMonths = String(inventory.default_warranty_months ?? 24)
  const nameChanged = name.trim() !== '' && name.trim() !== inventory.name
  const numberingChanged =
    auto !== ((inventory.numbering ?? 'auto') === 'auto') ||
    (nextOk && nextValue !== (inventory.next_number ?? 0)) ||
    stayTaken !== !(inventory.reuse_numbers ?? false)
  const warrantyChanged = months !== savedMonths

  if (!caps.admin) {
    return (
      <Stack gap="sm">
        <Title order={1} tabIndex={-1}>
          {SETTINGS_TITLE}
        </Title>
        <Text c="dimmed">{inventory.name}</Text>
        <Text>Only an owner can change or delete this inventory.</Text>
        {/* `SettingsScreen.kt:323-329`. The wire enum reached a screen here: the same person
            read "You are owner here." beside "You are the owner" one click away. */}
        <Text c="dimmed">{roleSentence(inventory.role)}</Text>
        <ExportPanel inventoryId={inventory.id} />
      </Stack>
    )
  }

  return (
    <Stack gap="lg">
      <Title order={1} tabIndex={-1}>
        {SETTINGS_TITLE}
      </Title>
      <Text c="dimmed" mt={-12}>
        {inventory.name}
      </Text>

      <ExportPanel inventoryId={inventory.id} />

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            rename.mutate(name, { onSuccess: (u) => toast(`Renamed to ${u.name}.`) })
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              Name
            </Title>
            <ErrorBanner error={errors.size === 0 ? rename.error : null} />
            <div>
              <TextInput
                id="invName"
                label="Inventory name"
                type="text"
                required
                maxLength={100}
                value={name}
                onChange={(e) => setName(e.target.value)}
                {...fieldError(errors, 'name')}
              />
            </div>
            <Group>
              <Button
                type="submit"
                disabled={rename.isPending || !nameChanged}
                loading={rename.isPending}
              >
                {rename.isPending ? 'Saving…' : 'Save name'}
              </Button>
            </Group>
          </Stack>
        </form>
      </Paper>

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            numbering.mutate(
              {
                // Required on every PATCH, numbering-only ones included, so the name the server
                // already holds goes back with the settings. Not the rename form's draft: that
                // is a different form with its own Save, and carrying half-typed text along
                // would rename the inventory from the numbering panel.
                name: inventory.name,
                numbering: auto ? 'auto' : 'off',
                next_number: nextValue,
                reuse_numbers: !stayTaken,
              },
              { onSuccess: () => toast('Numbering saved.') },
            )
          }}
        >
          <Stack gap="sm">
            <Title order={2} fz="lg">
              Numbering
            </Title>
            <ErrorBanner error={numberingErrors.size === 0 ? numbering.error : null} />

            <Switch
              id="numberingAuto"
              label="Number new items automatically"
              description="Every item added gets the next free number, 000-000 upwards."
              checked={auto}
              onChange={(e) => setAuto(e.currentTarget.checked)}
              {...fieldError(numberingErrors, 'numbering')}
            />

            <div>
              {/* A plain numeric input over the counter's integer, with the number it renders
                  spelled out underneath: `000-042` is what goes on the label, and 42 is what the
                  API stores. A masked six-digit control would hide that they are the same thing
                  and would have nothing to say at 1 000 000. */}
              <TextInput
                id="nextNumber"
                label="Next number"
                type="number"
                min={0}
                max={COUNTER_EXHAUSTED}
                w={200}
                // The "Next: 000-038" line under the box it explains, not between its label and
                // the box (review r1, #20).
                inputWrapperOrder={['label', 'input', 'description', 'error']}
                value={next}
                onChange={(e) => setNext(e.target.value)}
                {...(nextOk
                  ? {
                      description:
                        nextRendered === null
                          ? 'Every number up to 999-999 is used.'
                          : // `SettingsScreen.kt:317` -- the number itself, and the same three
                            // words the create screen's box uses, so the two agree on sight.
                            `Next: ${nextRendered}`,
                    }
                  : {})}
                {...(nextOk
                  ? fieldError(numberingErrors, 'next_number')
                  : {
                      error: 'A whole number from 0 to 1000000.',
                      'aria-invalid': 'true' as const,
                    })}
              />
            </div>

            <Switch
              id="reuseNumbers"
              label="Numbers of deleted items stay taken"
              description="Off, a number can be used again once its item is gone from the trash."
              checked={stayTaken}
              onChange={(e) => setStayTaken(e.currentTarget.checked)}
              {...fieldError(numberingErrors, 'reuse_numbers')}
            />

            <Group>
              <Button
                type="submit"
                disabled={numbering.isPending || !nextOk || !numberingChanged}
                loading={numbering.isPending}
              >
                {numbering.isPending ? 'Saving…' : 'Save numbering'}
              </Button>
            </Group>
          </Stack>
        </form>
      </Paper>

      <Paper withBorder radius="lg" p="md" bg="var(--card)">
        <form
          noValidate
          onSubmit={(e) => {
            e.preventDefault()
            warranty.mutate(
              { name: inventory.name, default_warranty_months: Number(months) },
              {
                onSuccess: () =>
                  toast(`${PURCHASE_DEFAULT_WARRANTY}: ${termLabel(Number(months))}.`),
              },
            )
          }}
        >
          <Stack gap="sm">
            <ErrorBanner error={warrantyErrors.size === 0 ? warranty.error : null} />
            <NativeSelect
              id="defaultWarranty"
              label={PURCHASE_DEFAULT_WARRANTY}
              description={PURCHASE_DEFAULT_HINT}
              value={months}
              onChange={(e) => setMonths(e.target.value)}
              data={terms(Number(inventory.default_warranty_months ?? 24)).map((n) => ({
                value: String(n),
                label: termLabel(n),
              }))}
              {...fieldError(warrantyErrors, 'default_warranty_months')}
            />
            <Group>
              <Button
                type="submit"
                disabled={warranty.isPending || !warrantyChanged}
                loading={warranty.isPending}
              >
                {PURCHASE_SAVE_DEFAULT}
              </Button>
            </Group>
          </Stack>
        </form>
      </Paper>

      {/* The Printers card only linked to Printers, which the nav already does (review r1, #20).
          The danger heading names what is in it. */}
      <DangerZone title={DELETE_HEADING}>
        <Text>
          Deleting removes every item, tag, photo and invite in this inventory, for every member. It
          cannot be undone and the trash does not hold it.
        </Text>
        <Group>
          <DemoLock>
            <Button
              type="button"
              variant="subtle"
              color="danger"
              leftSection={<TrashIcon />}
              onClick={() => setConfirming(true)}
              // The label is long and a Mantine button never wraps: on a phone it ran past the
              // card and the viewport. Let it wrap, and grow the button to hold the lines.
              h="auto"
              mih={44}
              py={8}
              styles={{ label: { whiteSpace: 'normal', textAlign: 'start' } }}
            >
              Delete this inventory and everything in it
            </Button>
          </DemoLock>
        </Group>
      </DangerZone>

      <ConfirmDialog
        open={confirming}
        title={`Delete ${inventory.name}`}
        body="Every item, tag, photo and invite goes with it, for every member. This cannot be undone."
        confirmWord={inventory.name}
        confirmLabel="Delete inventory"
        destructive
        busy={del.isPending}
        error={del.error}
        onCancel={() => setConfirming(false)}
        onConfirm={() =>
          del.mutate(inventory.id, {
            onSuccess: () => {
              setConfirming(false)
              toast(`Deleted ${inventory.name}.`)
              onDeleted()
            },
          })
        }
      />
    </Stack>
  )
}

const termLabel = warrantyTerm

/** The offered terms, plus the stored one if somebody set another through the API. */
function terms(current: number): number[] {
  const all: number[] = [...WARRANTY_TERMS]
  if (!all.includes(current)) all.push(current)
  return all.sort((a, b) => a - b)
}
