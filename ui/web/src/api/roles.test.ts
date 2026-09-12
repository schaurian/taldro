import { describe, expect, it } from 'vitest'

import { RANK, atLeast, caps } from './roles'
import type { Role } from './types'

const ROLES: Role[] = ['viewer', 'editor', 'owner']

describe('atLeast', () => {
  it('is the ordering of API spec section 6', () => {
    expect(RANK.viewer).toBeLessThan(RANK.editor)
    expect(RANK.editor).toBeLessThan(RANK.owner)
  })

  it.each([
    ['viewer', 'viewer', true],
    ['viewer', 'editor', false],
    ['viewer', 'owner', false],
    ['editor', 'viewer', true],
    ['editor', 'editor', true],
    ['editor', 'owner', false],
    ['owner', 'viewer', true],
    ['owner', 'editor', true],
    ['owner', 'owner', true],
  ] as [Role, Role, boolean][])('%s is at least %s: %s', (role, min, expected) => {
    expect(atLeast(role, min)).toBe(expected)
  })
})

describe('caps', () => {
  it('gives every member read', () => {
    for (const r of ROLES) expect(caps(r).read).toBe(true)
  })

  it('gives write to editor and owner only', () => {
    expect(caps('viewer').write).toBe(false)
    expect(caps('editor').write).toBe(true)
    expect(caps('owner').write).toBe(true)
  })

  it('gives admin to owner only', () => {
    expect(caps('viewer').admin).toBe(false)
    expect(caps('editor').admin).toBe(false)
    expect(caps('owner').admin).toBe(true)
  })
})
