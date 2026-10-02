import { Modal } from '@mantine/core'
import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import { render } from '../test/render'

describe('a modal under the theme', () => {
  it('adds no second banner landmark beside the app shell’s', async () => {
    // Mantine draws a modal's title bar as `<header>`, which is a banner landmark; with the app
    // shell's own header that is two (axe `landmark-no-duplicate-banner`, the Move dialog).
    // Mutation: drop `ModalHeader` from `theme.components` -> a banner is found.
    render(
      <Modal opened onClose={() => {}} title="Move to…" transitionProps={{ duration: 0 }}>
        body
      </Modal>,
    )
    expect(await screen.findByRole('dialog', { name: 'Move to…' })).toBeInTheDocument()
    expect(screen.queryByRole('banner')).toBeNull()
  })
})
