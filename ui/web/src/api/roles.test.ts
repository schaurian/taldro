import { describe, expect, it } from 'vitest'

import { inventory } from '../../test/fixtures'
import { RANK, atLeast, caps, inventoryLine, inviteRoleWord, roleSentence, roleWord } from './roles'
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

describe('the role vocabulary (rows H1, S1, S14, S15, P3, V3, V5)', () => {
  it('never lets the wire enum reach a screen', () => {
    expect(ROLES.map(roleWord)).toEqual(['Can view', 'Can edit', 'Owner'])
  })

  it('says what you may do here', () => {
    expect(ROLES.map(roleSentence)).toEqual(['You can view', 'You can edit', 'You are the owner'])
  })

  it('says what an invite hands out', () => {
    expect(ROLES.map(inviteRoleWord)).toEqual(['can view', 'can edit', 'owner'])
  })
})

describe('inventoryLine (rows H1, S14)', () => {
  it('names the role in words and counts the items', () => {
    expect(inventoryLine(inventory)).toBe('Owner · 3 items')
  })

  it('counts one item in the singular', () => {
    // `{i.role} · {i.item_count} items` read "1 items" on the inventory card, which is the
    // defect `InventoriesScreen.kt::inventoryLine` records having fixed on the Android side.
    expect(inventoryLine({ ...inventory, role: 'editor', item_count: 1 })).toBe('Can edit · 1 item')
  })
})
