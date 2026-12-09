import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'

import { MAX_PROPERTIES, PROPERTIES_FULL, PropertiesEditor } from '@/components/PropertiesEditor'

import { render } from '../../test/render'

const NO_ERRORS = new Map<string, string>()

/**
 * The editor is controlled, so a test drives it the way a form does: hold the object above it and
 * feed every change straight back. `onChange` is spied on as well, because "refused locally"
 * means the callback is never reached -- not that the value happened to come back unchanged.
 */
function Host({
  initial,
  onChange,
  errors = NO_ERRORS,
}: {
  initial: Record<string, string>
  onChange: (p: Record<string, string>) => void
  errors?: Map<string, string>
}) {
  const [properties, setProperties] = useState(initial)
  return (
    <PropertiesEditor
      properties={properties}
      errors={errors}
      onChange={(p) => {
        onChange(p)
        setProperties(p)
      }}
    />
  )
}

/** The rendered key inputs, in DOM order. */
function keys(): string[] {
  return screen.getAllByLabelText<HTMLInputElement>('Property name').map((el) => el.value)
}

describe('PropertiesEditor', () => {
  it('renames a key in place rather than moving the row to the end', async () => {
    // Rebuilt in order, so the row does not jump out from under the cursor mid-rename.
    //
    // TWO characters, deliberately: with the row keyed by the property name, the first committed
    // character changed the key, React unmounted the row, and every character after it was typed
    // into a node that was no longer in the document -- so this ended at `alphaX` and the input
    // had lost focus. One character is exactly the input that cannot see that.
    const onChange = vi.fn()
    render(<Host initial={{ alpha: '1', beta: '2' }} onChange={onChange} />)

    const key = screen.getAllByLabelText<HTMLInputElement>('Property name')[0]!
    await userEvent.type(key, 'XY')

    expect(keys()).toEqual(['alphaXY', 'beta'])
    expect(onChange).toHaveBeenLastCalledWith({ alphaXY: '1', beta: '2' })
    // The same DOM node throughout, still holding the caret: a rename is one continuous edit.
    expect(key).toHaveFocus()
    expect(key.value).toBe('alphaXY')
  })

  it('refuses a rename onto a key that already exists, without asking the server', async () => {
    // The API answers a duplicate key with a 422; refusing it here means the user never sees one,
    // and -- more to the point -- never loses the value the collision would have overwritten.
    const onChange = vi.fn()
    render(<Host initial={{ a: '1', ab: '2' }} onChange={onChange} />)

    await userEvent.type(screen.getAllByLabelText('Property name')[0]!, 'b')

    expect(keys()).toEqual(['a', 'ab'])
    expect(onChange).not.toHaveBeenCalled()
  })

  it('refuses a blank key', async () => {
    const onChange = vi.fn()
    render(<Host initial={{ a: '1' }} onChange={onChange} />)

    await userEvent.clear(screen.getByLabelText('Property name'))

    expect(keys()).toEqual(['a'])
    expect(onChange).not.toHaveBeenCalled()
  })

  it('edits a value without touching its key', async () => {
    const onChange = vi.fn()
    render(<Host initial={{ colour: 'blue' }} onChange={onChange} />)

    await userEvent.type(screen.getByLabelText('Value of colour'), 'r')

    expect(onChange).toHaveBeenLastCalledWith({ colour: 'bluer' })
    expect(keys()).toEqual(['colour'])
  })

  it('drops the key when its row is removed', async () => {
    const onChange = vi.fn()
    render(<Host initial={{ alpha: '1', beta: '2' }} onChange={onChange} />)

    // An inline destructive control carries `Trash2`, never the red alone (spec section 3).
    // Mutation (P2): put the bare `×` back -> no svg and this fails.
    const remove = screen.getByRole('button', { name: 'Remove property alpha' })
    expect(remove.querySelector('svg')).not.toBeNull()
    expect(remove).not.toHaveTextContent('×')
    await userEvent.click(remove)

    expect(onChange).toHaveBeenLastCalledWith({ beta: '2' })
    expect(keys()).toEqual(['beta'])
  })

  it('adds a row, and will not add a blank or duplicate name', async () => {
    const onChange = vi.fn()
    render(<Host initial={{ alpha: '1' }} onChange={onChange} />)

    const add = screen.getByRole('button', { name: 'Add detail' })
    expect(add).toBeDisabled()

    await userEvent.type(screen.getByLabelText(/new property name/i), 'alpha')
    expect(add).toBeDisabled()

    await userEvent.type(screen.getByLabelText(/new property name/i), '2')
    await userEvent.type(screen.getByLabelText(/new property value/i), 'two')
    await userEvent.click(add)

    expect(onChange).toHaveBeenLastCalledWith({ alpha: '1', alpha2: 'two' })
    expect(keys()).toEqual(['alpha', 'alpha2'])
  })

  it('puts a per-key failure on that row and nowhere else', () => {
    // `properties.<key>` is what the API reports, and it is neither a valid HTML id nor something
    // a JSON textarea would have anywhere to put -- which is why this editor is rows.
    render(
      <Host
        initial={{ colour: 'blue', size: 'large' }}
        onChange={vi.fn()}
        errors={new Map([['properties.colour', 'value is too long']])}
      />,
    )

    expect(screen.getByLabelText('Value of colour')).toHaveAttribute('aria-invalid', 'true')
    // `"false"`, not absent: a Mantine input states its validity either way, which is the one
    // observable difference from the hand-wired `aria-invalid={… : undefined}` this replaced.
    // Both say the same thing to a screen reader; only the "no attribute at all" spelling is gone.
    expect(screen.getByLabelText('Value of size')).toHaveAttribute('aria-invalid', 'false')
    expect(screen.getByText('value is too long')).toBeInTheDocument()
  })

  it("keeps two mounted editors' ids apart", () => {
    // Every id here is derived from `useId`: a property key may be `serial number` or `size%`,
    // neither of which is a valid id, and two editors on one screen would otherwise collide on
    // both the row ids and the add-a-property ids -- which breaks every label in both.
    render(
      <>
        <Host initial={{ colour: 'blue' }} onChange={vi.fn()} />
        <Host initial={{ colour: 'red' }} onChange={vi.fn()} />
      </>,
    )
    const rows = screen.getAllByLabelText('Value of colour').map((el) => el.id)
    expect(new Set(rows).size).toBe(2)
    const adds = screen.getAllByLabelText(/new property name/i).map((el) => el.id)
    expect(new Set(adds).size).toBe(2)
  })
  /**
   * The mark lands on the row it belongs to and on no other, and it is the field's own
   * accessible description -- so it is announced with the value rather than floating beside it.
   * Mutation: spread `draftedMark` onto every row regardless of the key -> the `colour`
   * assertion fails on an accessible description of 'drafted'.
   */
  it('marks a drafted row and only that row', () => {
    render(
      <PropertiesEditor
        properties={{ brand: 'Bosch', colour: 'red' }}
        onChange={vi.fn()}
        errors={new Map()}
        drafted={new Set(['properties.brand'])}
      />,
    )
    expect(screen.getByLabelText('Value of brand')).toHaveAccessibleDescription('drafted')
    expect(screen.getByLabelText('Value of colour')).toHaveAccessibleDescription('')
  })
})

/**
 * Review r1, #9: "At most 100. Names are 1 to 64 characters; values may be empty and up to 4096."
 * stood under every form. The limit is said when it is reached, and the add is refused then.
 * Mutation: drop `full ||` from the Add detail button -> it is enabled at 100.
 */
describe('the property limit', () => {
  it('says nothing below 100, and refuses the 101st with the reason', async () => {
    const few = { colour: 'red' }
    const { unmount } = render(<Host initial={few} onChange={vi.fn()} />)
    expect(screen.queryByText(PROPERTIES_FULL)).toBeNull()
    expect(screen.queryByText(/1 to 64 characters/)).toBeNull()
    unmount()

    const hundred = Object.fromEntries(
      Array.from({ length: MAX_PROPERTIES }, (_, i) => [`k${i}`, 'v']),
    )
    render(<Host initial={hundred} onChange={vi.fn()} />)
    expect(screen.getByRole('alert')).toHaveTextContent(PROPERTIES_FULL)
    await userEvent.type(screen.getByLabelText('New property name'), 'one more')
    expect(screen.getByRole('button', { name: 'Add detail' })).toBeDisabled()
  })
})
