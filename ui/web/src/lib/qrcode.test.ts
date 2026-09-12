import { describe, expect, it } from 'vitest'

import { qrSvgPath } from './qrcode'

/**
 * libqrencode's symbol for the invite URL below, which is an independent second implementation
 * of the same standard. Captured once with
 *
 *     qrencode -t ASCII -l L -8 -m 0 -o - 'https://ui.taldro.com/invite/kx7f2p9q'
 *
 * and re-checkable with that command at any time. Comparing against it pins the encoding, the
 * Reed-Solomon codewords, the block interleaving, the function patterns, the format information
 * and the chosen mask all at once -- which is the assertion that matters, because a code that
 * renders is not necessarily a code that scans and only a second implementation can tell you.
 */
const LIBQRENCODE = [
  '#######.##....#.#####.#######',
  '#.....#.......#.##....#.....#',
  '#.###.#.#..####.#.#.#.#.###.#',
  '#.###.#.##.#....##.#..#.###.#',
  '#.###.#.####.###...##.#.###.#',
  '#.....#..#..#.#.#####.#.....#',
  '#######.#.#.#.#.#.#.#.#######',
  '.........#.#.##..#...........',
  '####..#.#....##..##..#..###.#',
  '#.##.#.###......#..######...#',
  '##....##......#...#....#..##.',
  '.....#.##..######...####....#',
  '#.#.###.##.#...###.#...#.##..',
  '#...#..#####.#.#...#..#...###',
  '....#.#..#..#.#.#..###..#.###',
  '###....##...##..#..#.#.#...#.',
  '..#.#.##.#.#......#.##.###.#.',
  '...###.##.#.##.#..#.#....###.',
  '#..#..###.###..##......##.#..',
  '..#..#.####.#..###.#...##.#..',
  '.#.####.#..###...##.#######..',
  '........###.###...#.#...#####',
  '#######....###...####.#.##.#.',
  '#.....#..#......#.###...##.##',
  '#.###.#.....#.#.###.#####.#..',
  '#.###.#.##.##.###..#.#.###..#',
  '#.###.#.#..#.#...##.##.#..#.#',
  '#.....#.####..#.....##.###.#.',
  '#######.#...#.##..###.#..#.#.',
]

/**
 * Two more libqrencode symbols, at the two versions where the encoder changes shape. The golden
 * above is version 3 -- one block, an 8-bit character count, no version information -- so on its
 * own it pins one symbol out of the ten this encoder claims. These two pin the rest of the code
 * paths:
 *
 *   - version 7 (45x45) is where version information appears: an 18-bit BCH word written twice,
 *     transposed between the two copies, beside the top-right and bottom-left finders. It is
 *     also the first version whose data is split into blocks and interleaved (two of 78).
 *   - version 10 (57x57) is where the character count indicator grows to 16 bits, and where the
 *     blocks fall into two groups of unequal length ([68, 68, 69, 69]) -- the shape an interleave
 *     gets wrong by one codeword. 271 bytes is also exactly the level-L capacity, so this is the
 *     boundary the "too long" test stops one byte past.
 *
 * Captured, and re-checkable, with the same command as the golden above:
 *
 *     qrencode -t ASCII -l L -8 -m 0 -o - '<the payload below, copied verbatim>'
 *
 * The payloads are far longer than any invite link this app builds -- an invite URL fits inside
 * version 3 -- but length is the only thing that reaches those versions, and an encoder that is
 * wrong at version 10 makes `qrSvgPath`'s "versions 1 to 10" a lie rather than a limit.
 */
const PAYLOAD_V7 =
  'https://ui.taldro.com/invite/abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopq'

const LIBQRENCODE_V7 = [
  '#######...#.#.#..#...###.#..######..#.#######',
  '#.....#.###.##....#######.###..###.#..#.....#',
  '#.###.#..#.....##..#.#..#...###.##.#..#.###.#',
  '#.###.#.#..#.#.##.###.####.....#.#.##.#.###.#',
  '#.###.#..#..#.#..#..######.#.###..###.#.###.#',
  '#.....#.#.##..#.#...#...####...#......#.....#',
  '#######.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#######',
  '.........#.##.##..###...#####.#.##.##........',
  '#####.###.#..#.##.#.#####....##...#..#.#.#.#.',
  '#####..##.##..#..#.....#.#.#####...###.##.###',
  '..#####.##...#.#..###..##.###..#.##..##.#.##.',
  '.###...#.#.#.#.###.....##...###.#..#..#.###..',
  '#.#...####.###.##.#.#.#...#..#.#...#.....#.#.',
  '#.##.#....###.#..#.#.#.#.#..###..#..##..#.###',
  '#####.#.#.##..###..###.####.#..#..##.##...##.',
  '...#....#.######.##..#.#.####.#.#.#.##.######',
  '...#..#..#...#.####...#.##.....#..#....#.#.##',
  '...#.#.###.##.#........#.#...##.....##....###',
  '.###..#..##..#..#########.###..#.###..######.',
  '##.##..##.#...#...#.....#..##...#..#..#.###..',
  '#.########..##.##.#########...##.#########.#.',
  '###.#...##.##.#..#..#...##.#######.##...#.#.#',
  '#####.#.##..###...###.#.###.#.....#.#.#.##.#.',
  '.#.##...##.##..#.##.#...#####.###.#.#...#.#.#',
  '#...#######.##.##########.#..#.#....######.##',
  '###......#..#.#....#..#..#.#.###.#.###....###',
  '#.##..#..#####.####..#.#..###...###.##.##..#.',
  '###....##...###..###...###.##...#..#.##..##..',
  '..#.#.##..#..#.##.####.......###..#.#..###..#',
  '.#.#....#####.#..#.#..#.##...##.##.###......#',
  '#.#..##.##.#.##...#....#.##.#.....#..#.....#.',
  '...#.....##..#.##...#.#########.#.###.#...##.',
  '##.#####.###.#.####.#..#.##...##..#...#.#..##',
  '#..#.#..#####.#....##.####..###.#...#.#...#.#',
  '....#.#...#.#.#..##.##.#.##....#.##......#.#.',
  '.####.......#........#####.##...####.##..##.#',
  '#..##.#.#.#..#..#.########.....#.#..######..#',
  '........#.###.##.#.##...##.#.###.#..#...##..#',
  '#######.###..###..###.#.###.#.....#.#.#.##.#.',
  '#.....#..#....####..#...#..##########...#.#..',
  '#.###.#.####.#.####.#####....###....#####..##',
  '#.###.#.#..##.#....###.###.####.#..#.##.####.',
  '#.###.#.#..#..##.##...#.###....####.#.....#.#',
  '#.....#.##.#.#...#.#####.#.##...###.##..###..',
  '#######.#.#..#..#.##.#.##.#..#.#....#.#.##.#.',
]

const PAYLOAD_V10 =
  'https://ui.taldro.com/invite/abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz'

const LIBQRENCODE_V10 = [
  '#######.#....#..#..##...#.#...##.######.#.#.#.##..#######',
  '#.....#..##.#.##...#.....#.#....###......#..#..#..#.....#',
  '#.###.#...##...#.###.#.##..#..###.#..###..######..#.###.#',
  '#.###.#.....#.##.###.##...###..##.###.########.#..#.###.#',
  '#.###.#....#.#.....##.#.#.#####..#...####.#....#..#.###.#',
  '#.....#...##....#.##.#.#.##...#.##.######..##.#...#.....#',
  '#######.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#.#######',
  '........###.#.#.#####.#...#...#....#..####.#.#...........',
  '##.##.#....#.#...##.#.#..#######..#.#...#.........#.....#',
  '#..#...#.##.##..##.##..##.##.###..#.###.#############..#.',
  '#.###.#.#.###..#.##.###.#.####.##.####...#.#.###...####.#',
  '...#.#...#..##..##.#.#...#.#.#..###...##.######..#....##.',
  '##.##.##..###.#...#...#.....###.#####.#.#...###...###...#',
  '#.#.#.....###....#..#.###..##.#.##.#..########.##.#.###..',
  '##.##.#.##..##.##.##..####...#.#.#..#.#.#..#.#...###..##.',
  '.#.##....###...###...#..###........#..##.###.#.#..#..##.#',
  '..#.#.###.###.#.####...........##..##..#.#.##.##.....#...',
  '.##..#...######.#....#..#.##..##.##.....#.#..##.##.###..#',
  '#.##.##.##...#.###..###.######..##..#..##...#..#.#.##.#.#',
  '....#..#..#..#..#..######.#.####.#...#.##.##..###...###..',
  '..##..#.#.#..#....#.#.#..##.##....###...#..#......#.#..#.',
  '.####..#..###.####.###.####..####.#..##..###.####.#.###..',
  '.###.##...#..##.#.#.#.#.###..#....####..#..#.##.#....#.##',
  '#..#.#...###.#.###...#.#.#...####.#..#.#....#..#..#..####',
  '..#..##.####..#...#...##.#..#..###.###..#...####.#..#....',
  '#####....###..#..#..#######.####......########.##.#..##..',
  '.########....###..#.#...#######.......####..##.######.##.',
  '#..##...#.....#..#..#.##.##...#..###.###.#.#..#.#...###.#',
  '.##.#.#.#.#####.#.##......#.#.###..##.#....##...#.#.#..##',
  '....#...##..#.#.#..#....###...##.###.#....#####.#...#.###',
  '..#######..##.....#..#.##.######.#.###..##...#.######.###',
  '...#.#..###.#.#...#.#...#...#..#...#.######....###..###..',
  '#..#..###.###.#...#.#.##.###......#.#.####...##..........',
  '..###...##.##.#.##..##.##..####.###...#..###.##.#...#.#..',
  '...#.##.....##..###.#..###.##.#####.##.##...#.#.###.#.###',
  '#...##.##.##...####...#.##.#.#..####..#..##.##....#.#.#.#',
  '##...##.#.####...##...##.###....##..##..#...####.###.#.##',
  '.###...####.##.#.#..######.#..###..#####.###.#.....#.####',
  '...##.#.#.#...##.##.###.#.##.####...#.##.#.#.#..#...##.#.',
  '..#.#..#####.#####.#..#...#.#..#..##.###..#....#......###',
  '...#.##.#...#.#.#.##...#.#.###..#.#.##...####..###.##...#',
  '#.##.#.....#..###..#.#..#..#####..#.##....###########.###',
  '#..#..###..#....#.##........#.#.#..#...##..#.#..#.#..####',
  '.##....#..#.##..#.####...###.....#.#..####.#.###.....##..',
  '##..###.#..###...##.#.##...#.###.#..#...###..##.####.#.#.',
  '#.####.##..##.#.##.##..##.###.#.#####.###.#..##..#.#####.',
  '#.#..##.#####..##.#..##..#....#..####....#.#.##.###.##..#',
  '#####...#.##....#.##.##..##..#..#.#..#.#.#.##.#...###.#.#',
  '......#####.#....##...#...#####.##.####.###.#.########..#',
  '........#........#.######.#...#..#.#####.###.#.##...#.##.',
  '#######...##..##..###.##.##.#.##.#.##.##.#.#....#.#.#....',
  '#.....#.....#..####..##.#.#...#..##...#..###.#.##...#####',
  '#.###.#.###...#.###....#.########.#.#.#..####..#######..#',
  '#.###.#.#.#...###..#.#..#.#..####.#....#..#..###.#.#.#...',
  '#.###.#...##.##.##.#.##..#..#.#.#...........##..#...#####',
  '#.....#.#.#.####..#..#.###.#.##..#.#.#.##.##..#.#.#...###',
  '#######.#.#.#.#..##.#.#........#.#####..###..#.#######...',
]

/**
 * The module grid the path draws, as `#` and `.` rows with the quiet zone stripped. Parsing the
 * path back is deliberate: it exercises the run merging as well as the encoder, and a path this
 * regex cannot fully consume is a path no SVG renderer would draw the way we think it does.
 */
function matrix(text: string): string[] {
  const { d, size } = qrSvgPath(text)
  const n = size - 8
  const rows = Array.from({ length: n }, () => Array.from({ length: n }, () => '.'))
  let consumed = 0
  for (const m of d.matchAll(/M(\d+) (\d+)h(\d+)v1h-\3z/g)) {
    const x = Number(m[1]) - 4
    const y = Number(m[2]) - 4
    const run = Number(m[3])
    for (let i = 0; i < run; i++) rows[y]![x + i] = '#'
    consumed += m[0].length
  }
  expect(consumed).toBe(d.length)
  return rows.map((row) => row.join(''))
}

describe('qrSvgPath', () => {
  it('produces a square module grid with the standard quiet zone', () => {
    const { d, size } = qrSvgPath('https://ui.taldro.com/invite/abcdefgh')
    // Version 1 is 21 modules, and each version adds 4. Plus 4 modules of quiet zone each side.
    expect((size - 8 - 21) % 4).toBe(0)
    expect(d.length).toBeGreaterThan(0)
    expect(d.startsWith('M')).toBe(true)
  })

  it('grows the version with the payload rather than throwing', () => {
    const short = qrSvgPath('https://ui.taldro.com/invite/aaaaaaaa')
    const long = qrSvgPath(`https://ui.taldro.com/invite/${'a'.repeat(200)}`)
    expect(long.size).toBeGreaterThan(short.size)
  })

  it('refuses a payload no version can carry, rather than emitting a broken code', () => {
    // A QR that scans as garbage is worse than no QR: the reader believes it worked.
    expect(() => qrSvgPath('x'.repeat(3000))).toThrow(/too long/i)
    // Version 10 at level L carries 271 bytes, and the boundary is where an off-by-one hides.
    expect(() => qrSvgPath('x'.repeat(271))).not.toThrow()
    expect(() => qrSvgPath('x'.repeat(272))).toThrow(/too long/i)
  })

  it('is deterministic', () => {
    const a = qrSvgPath('https://ui.taldro.com/invite/abcdefgh')
    const b = qrSvgPath('https://ui.taldro.com/invite/abcdefgh')
    expect(a).toEqual(b)
  })

  it('matches libqrencode module for module on a real invite link', () => {
    expect(matrix('https://ui.taldro.com/invite/kx7f2p9q')).toEqual(LIBQRENCODE)
  })

  it('matches libqrencode at version 7, where version information and interleaving start', () => {
    expect(matrix(PAYLOAD_V7)).toEqual(LIBQRENCODE_V7)
  })

  it('matches libqrencode at version 10, with a 16-bit count and two unequal block groups', () => {
    expect(matrix(PAYLOAD_V10)).toEqual(LIBQRENCODE_V10)
  })

  it('places the three finder patterns and the always-dark module', () => {
    // The parts a reader locks on to before it decodes anything. Independent of the payload,
    // so this holds for every symbol the app ever draws.
    const rows = matrix('https://ui.taldro.com/invite/abcdefgh')
    const n = rows.length
    const finders: [number, number][] = [
      [0, 0],
      [0, n - 7],
      [n - 7, 0],
    ]
    for (const [r0, c0] of finders) {
      expect(rows[r0]!.slice(c0, c0 + 7)).toBe('#######')
      expect(rows[r0 + 6]!.slice(c0, c0 + 7)).toBe('#######')
      expect(rows[r0 + 1]!.slice(c0, c0 + 7)).toBe('#.....#')
    }
    expect(rows[n - 8]![8]).toBe('#')
  })
})
