import type {
  ErrorBody,
  InventorySummary,
  InviteDto,
  InvitePreview,
  MemberDto,
  Role,
  UserDto,
} from '@/api/types'

export const user: UserDto = {
  id: '11111111-1111-7111-8111-111111111111',
  email: 'seed@taldro.test',
  display_name: 'Seed Owner',
  created_at: '2026-01-01T00:00:00Z',
}

export const inventory: InventorySummary = {
  id: '22222222-2222-7222-8222-222222222222',
  name: 'Kitchen',
  role: 'owner',
  item_count: 3,
  created_at: '2026-01-01T00:00:00Z',
  updated_at: '2026-01-02T00:00:00Z',
}

export function envelope(code: string, message: string, details: unknown = null): ErrorBody {
  return { error: { code, message, details, request_id: 'req-test' } } as ErrorBody
}

// --- task 03 ---

export const invitePreview: InvitePreview = { inventory_name: 'Garage', role: 'editor' }
export const INVITE_CODE = 'kx7f2p9q'

// --- task 09 ---

export function member(n: number, role: Role): MemberDto {
  return {
    user_id: `55555555-5555-7555-8555-${String(n).padStart(12, '0')}`,
    email: `person${n}@taldro.test`,
    display_name: `Person ${n}`,
    role,
    joined_at: '2026-01-05T00:00:00Z',
  }
}

export function invite(n: number, over: Partial<InviteDto> = {}): InviteDto {
  return {
    id: `66666666-6666-7666-8666-${String(n).padStart(12, '0')}`,
    code: `code${n}`,
    role: 'editor',
    uses: 0,
    max_uses: 1,
    expires_at: '2026-12-31T00:00:00Z',
    created_at: '2026-01-05T00:00:00Z',
    ...over,
  }
}
