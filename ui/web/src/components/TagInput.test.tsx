import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'

import { MAX_TAGS, TAGS_FULL, TagInput } from '@/components/TagInput'

import { render } from '../../test/render'

const NO_ERRORS = new Map<string, string>()

/**
 * Review r1, #9: "Up to 100 tags, each 1 to 128 characters." stood under every form. The input's
 * `maxLength` holds the length; the count is said when it is reached, and the add is refused then.
 * Mutation: drop `full ||` from the Add button -> it is enabled at 100 and the 101st is added.
 */
describe('the tag limit', () => {
  it('says nothing below 100', () => {
    render(<TagInput tags={['a']} onChange={vi.fn()} errors={NO_ERRORS} />)
    expect(screen.queryByText(TAGS_FULL)).toBeNull()
    expect(screen.queryByText(/1 to 128 characters/)).toBeNull()
  })

  it('refuses the 101st tag and says why', async () => {
    const onChange = vi.fn()
    const tags = Array.from({ length: MAX_TAGS }, (_, i) => `t${i}`)
    render(<TagInput tags={tags} onChange={onChange} errors={NO_ERRORS} />)
    expect(screen.getByRole('alert')).toHaveTextContent(TAGS_FULL)
    await userEvent.type(screen.getByLabelText('Tag'), 'one-more{Enter}')
    expect(screen.getByRole('button', { name: 'Add' })).toBeDisabled()
    expect(onChange).not.toHaveBeenCalled()
  })
})
