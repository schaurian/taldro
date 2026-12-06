import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { DRAFTED, draftedClear } from '@/ai/copy'
import { draftedChip } from '@/ai/DraftedChip'

import { render } from '../../test/render'

describe('draftedChip', () => {
  it('says nothing about a field the draft did not fill', () => {
    expect(draftedChip(new Set(['name']), 'description', 'Description', vi.fn())).toEqual({})
  })

  /**
   * The mark and its undo are ONE control, because they are one thought: "the model wrote this
   * and I do not want it". Before this they were a word in the `description` slot and a Remove
   * control somewhere else, and somebody who disagreed with a drafted value had to go and find
   * the second one.
   * Mutation: return `{ description: DRAFTED }` (the old `draftedMark`) -> the dismiss is gone
   * and the `getByRole('button')` assertion fails.
   */
  it('marks a drafted field and names what clearing it would clear', () => {
    const chip = draftedChip(new Set(['name']), 'name', 'Name', vi.fn())
    render(<div>{chip.description}</div>)
    expect(screen.getByText(DRAFTED)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: draftedClear('Name') })).toBeInTheDocument()
  })

  /**
   * Every chip is the same `--muted` grey now (monochrome spec §5), so the drafted mark is told
   * from a tag by its icon and its word, not by a hue.
   * Mutation: drop the chip's `Sparkles` -> `querySelector` returns null.
   */
  it('carries the drafted icon beside the word', () => {
    const chip = draftedChip(new Set(['name']), 'name', 'Name', vi.fn())
    render(<div>{chip.description}</div>)
    const root = screen.getByText(DRAFTED).closest('.mantine-Badge-root')
    expect(root?.querySelector('[data-icon="sparkles"]')).not.toBeNull()
  })

  /**
   * The dismiss names its FIELD. Four drafted chips on one form are four dismisses, and four
   * controls all called "Clear" are a list a screen reader cannot choose from.
   * Mutation: use a constant `aria-label="Clear"` -> both names below fail.
   */
  it('gives each field’s dismiss a name of its own', () => {
    const marks = new Set(['name', 'description'])
    const name = draftedChip(marks, 'name', 'Name', vi.fn())
    const description = draftedChip(marks, 'description', 'Description', vi.fn())
    render(
      <div>
        {name.description}
        {description.description}
      </div>,
    )
    expect(screen.getByRole('button', { name: 'Clear the drafted Name' })).toBeInTheDocument()
    expect(
      screen.getByRole('button', { name: 'Clear the drafted Description' }),
    ).toBeInTheDocument()
  })

  it('clears on one press', async () => {
    const onClear = vi.fn()
    const chip = draftedChip(new Set(['name']), 'name', 'Name', onClear)
    render(<div>{chip.description}</div>)
    await userEvent.click(screen.getByRole('button', { name: draftedClear('Name') }))
    expect(onClear).toHaveBeenCalledTimes(1)
  })
})
