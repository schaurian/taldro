import { describe, it } from 'vitest'

import { LegalLinks } from '@/components/LegalLinks'

import { expectLegalLinks } from '../../test/legal'
import { render } from '../../test/render'

describe('LegalLinks', () => {
  it('links the Impressum and the privacy policy on taldro.com, in a new tab', () => {
    render(<LegalLinks />)
    expectLegalLinks()
  })
})
