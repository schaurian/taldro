/**
 * A QR encoder: byte mode, error correction level L, versions 1 to 10.
 *
 * Hand-written rather than a dependency because the payload is one short ASCII URL, and every
 * QR package on npm carries a canvas renderer and a decoder this app has no use for --
 * `zxing-wasm`, which task 11 uses for the camera, decodes and does not encode.
 *
 * Level L and versions 1 to 10 are chosen together: an invite link is
 * `https://<host>/invite/<code>`, which fits inside version 3, and version 10 still carries 271
 * bytes. Past that this throws rather than emitting a symbol a reader would accept and decode as
 * something else -- a QR that scans as garbage is worse than no QR, because the reader believes
 * it worked.
 *
 * The output is one SVG path. Runs of dark modules are merged along each row, so a version 3
 * symbol is a few hundred subpaths rather than a thousand.
 */

/** Four light modules on every side. A reader is entitled to them; without them it may not lock. */
const QUIET = 4

const MAX_VERSION = 10

/** The byte-mode character count indicator is 8 bits below version 10 and 16 bits from it. */
function countBits(version: number): number {
  return version < 10 ? 8 : 16
}

interface VersionSpec {
  /** Error correction codewords per block. */
  ec: number
  /** Data codewords in each block, in order. Level L only. */
  blocks: readonly number[]
  /** Row and column centres of the alignment patterns. */
  align: readonly number[]
}

/**
 * The level-L block structure and alignment centres for versions 1 to 10, from ISO/IEC 18004
 * tables 9 and E.1. Index 0 is version 1.
 */
const SPECS: readonly VersionSpec[] = [
  { ec: 7, blocks: [19], align: [] },
  { ec: 10, blocks: [34], align: [6, 18] },
  { ec: 15, blocks: [55], align: [6, 22] },
  { ec: 20, blocks: [80], align: [6, 26] },
  { ec: 26, blocks: [108], align: [6, 30] },
  { ec: 18, blocks: [68, 68], align: [6, 34] },
  { ec: 20, blocks: [78, 78], align: [6, 22, 38] },
  { ec: 24, blocks: [97, 97], align: [6, 24, 42] },
  { ec: 30, blocks: [116, 116], align: [6, 26, 46] },
  { ec: 18, blocks: [68, 68, 69, 69], align: [6, 28, 50] },
]

/**
 * `noUncheckedIndexedAccess` types every array read as possibly undefined. Every index below is
 * in range by construction, and zero is the identity for the xor and the lookups that consume
 * these, so the fallback is a type narrowing rather than a behaviour.
 */
function at(a: Uint8Array | readonly number[], i: number): number {
  return a[i] ?? 0
}

const { EXP, LOG } = buildTables()

/** GF(256) with the QR primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 and generator 2. */
function buildTables(): { EXP: Uint8Array; LOG: Uint8Array } {
  const exp = new Uint8Array(512)
  const log = new Uint8Array(256)
  let x = 1
  for (let i = 0; i < 255; i++) {
    exp[i] = x
    log[x] = i
    x <<= 1
    if ((x & 0x100) !== 0) x ^= 0x11d
  }
  // Doubled so a product of two logs never needs a modulo.
  for (let i = 255; i < 512; i++) exp[i] = at(exp, i - 255)
  return { EXP: exp, LOG: log }
}

function gfMul(a: number, b: number): number {
  if (a === 0 || b === 0) return 0
  return at(EXP, at(LOG, a) + at(LOG, b))
}

/** The Reed-Solomon generator polynomial of degree `n`, highest coefficient first. */
function generator(n: number): Uint8Array {
  let poly = new Uint8Array([1])
  for (let i = 0; i < n; i++) {
    const next = new Uint8Array(poly.length + 1)
    for (let j = 0; j < poly.length; j++) {
      const c = at(poly, j)
      next[j] = at(next, j) ^ c
      next[j + 1] = at(next, j + 1) ^ gfMul(c, at(EXP, i))
    }
    poly = next
  }
  return poly
}

/** The `n` error correction codewords for one block. */
function remainderOf(data: readonly number[], n: number): number[] {
  const gen = generator(n)
  const res = new Uint8Array(n)
  for (const d of data) {
    const factor = d ^ at(res, 0)
    res.copyWithin(0, 1)
    res[n - 1] = 0
    if (factor !== 0) {
      for (let j = 0; j < n; j++) res[j] = at(res, j) ^ gfMul(at(gen, j + 1), factor)
    }
  }
  return Array.from(res)
}

function specOf(version: number): VersionSpec {
  const spec = SPECS[version - 1]
  if (spec === undefined) throw new Error(`no such QR version: ${version}`)
  return spec
}

function dataCodewords(version: number): number {
  const spec = specOf(version)
  return spec.blocks.reduce((a, b) => a + b, 0)
}

/** Payload bytes a version carries in byte mode at level L. */
function capacity(version: number): number {
  return Math.floor((dataCodewords(version) * 8 - 4 - countBits(version)) / 8)
}

function pickVersion(length: number): number {
  for (let v = 1; v <= MAX_VERSION; v++) if (length <= capacity(v)) return v
  throw new Error('payload too long for a QR code')
}

/** Mode indicator, length, payload, terminator and the alternating pad bytes. */
function encodeData(version: number, bytes: Uint8Array): number[] {
  const total = dataCodewords(version)
  const out: number[] = []
  let acc = 0
  let accBits = 0
  const push = (value: number, width: number): void => {
    for (let i = width - 1; i >= 0; i--) {
      acc = (acc << 1) | ((value >>> i) & 1)
      accBits += 1
      if (accBits === 8) {
        out.push(acc & 0xff)
        acc = 0
        accBits = 0
      }
    }
  }

  push(0b0100, 4)
  push(bytes.length, countBits(version))
  for (const b of bytes) push(b, 8)
  // The terminator is up to four zero bits, and only as many as still fit.
  push(0, Math.min(4, total * 8 - (out.length * 8 + accBits)))
  if (accBits > 0) push(0, 8 - accBits)
  for (let i = 0; out.length < total; i++) out.push(i % 2 === 0 ? 0xec : 0x11)
  return out
}

/** Data and error correction codewords, split into blocks and interleaved as the spec orders. */
function codewords(version: number, bytes: Uint8Array): number[] {
  const spec = specOf(version)
  const data = encodeData(version, bytes)
  const blocks: number[][] = []
  const checks: number[][] = []
  let offset = 0
  for (const size of spec.blocks) {
    const block = data.slice(offset, offset + size)
    offset += size
    blocks.push(block)
    checks.push(remainderOf(block, spec.ec))
  }
  const out: number[] = []
  const longest = Math.max(...spec.blocks)
  for (let i = 0; i < longest; i++) {
    for (const block of blocks) if (i < block.length) out.push(at(block, i))
  }
  for (let i = 0; i < spec.ec; i++) {
    for (const check of checks) out.push(at(check, i))
  }
  return out
}

interface Canvas {
  size: number
  /** 1 is dark. */
  modules: Uint8Array
  /** 1 is a function module: finder, timing, alignment, format, version or the dark module. */
  fixed: Uint8Array
}

function blank(version: number): Canvas {
  const size = version * 4 + 17
  return { size, modules: new Uint8Array(size * size), fixed: new Uint8Array(size * size) }
}

function setFixed(c: Canvas, row: number, col: number, dark: boolean): void {
  if (row < 0 || col < 0 || row >= c.size || col >= c.size) return
  c.modules[row * c.size + col] = dark ? 1 : 0
  c.fixed[row * c.size + col] = 1
}

/** The 7x7 finder and the light separator around it, clipped at the edges of the symbol. */
function drawFinder(c: Canvas, row0: number, col0: number): void {
  for (let r = -1; r <= 7; r++) {
    for (let d = -1; d <= 7; d++) {
      const ring = Math.max(Math.abs(r - 3), Math.abs(d - 3))
      setFixed(c, row0 + r, col0 + d, ring !== 2 && ring <= 3)
    }
  }
}

function drawAlignment(c: Canvas, row: number, col: number): void {
  for (let r = -2; r <= 2; r++) {
    for (let d = -2; d <= 2; d++) {
      setFixed(c, row + r, col + d, Math.max(Math.abs(r), Math.abs(d)) !== 1)
    }
  }
}

/** BCH(15, 5) over the five format bits, xored with the spec's mask so 0 is never a valid word. */
function formatBits(mask: number): number {
  // 0b01 is error correction level L.
  const data = (0b01 << 3) | mask
  let rem = data
  for (let i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537)
  return ((data << 10) | rem) ^ 0x5412
}

/** BCH(18, 6) over the version number. Only versions 7 and up carry it. */
function versionBits(version: number): number {
  let rem = version
  for (let i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1f25)
  return (version << 12) | rem
}

function drawFormat(c: Canvas, mask: number): void {
  const bits = formatBits(mask)
  const bit = (i: number): boolean => ((bits >>> i) & 1) === 1
  // The copy around the top-left finder, which skips the timing module at row 6 and column 6.
  for (let i = 0; i <= 5; i++) setFixed(c, i, 8, bit(i))
  setFixed(c, 7, 8, bit(6))
  setFixed(c, 8, 8, bit(7))
  setFixed(c, 8, 7, bit(8))
  for (let i = 9; i < 15; i++) setFixed(c, 8, 14 - i, bit(i))
  // The second copy, split between the other two finders.
  for (let i = 0; i < 8; i++) setFixed(c, 8, c.size - 1 - i, bit(i))
  for (let i = 8; i < 15; i++) setFixed(c, c.size - 15 + i, 8, bit(i))
}

function drawFunctionPatterns(c: Canvas, version: number): void {
  drawFinder(c, 0, 0)
  drawFinder(c, 0, c.size - 7)
  drawFinder(c, c.size - 7, 0)

  for (let i = 8; i < c.size - 8; i++) {
    const dark = i % 2 === 0
    setFixed(c, 6, i, dark)
    setFixed(c, i, 6, dark)
  }

  const centres = specOf(version).align
  for (let i = 0; i < centres.length; i++) {
    for (let j = 0; j < centres.length; j++) {
      // The three that would sit on a finder are omitted.
      const onFinder =
        (i === 0 && j === 0) ||
        (i === 0 && j === centres.length - 1) ||
        (i === centres.length - 1 && j === 0)
      if (!onFinder) drawAlignment(c, at(centres, i), at(centres, j))
    }
  }

  if (version >= 7) {
    const bits = versionBits(version)
    for (let i = 0; i < 18; i++) {
      const dark = ((bits >>> i) & 1) === 1
      const a = c.size - 11 + (i % 3)
      const b = Math.floor(i / 3)
      setFixed(c, b, a, dark)
      setFixed(c, a, b, dark)
    }
  }

  // Reserve the format areas before the codewords are placed; the real bits go in per mask.
  drawFormat(c, 0)
  // The one module that is always dark.
  setFixed(c, c.size - 8, 8, true)
}

/** Two-module columns right to left, zig-zagging, skipping the vertical timing column. */
function drawCodewords(c: Canvas, data: readonly number[]): void {
  let bit = 0
  for (let right = c.size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5
    for (let vert = 0; vert < c.size; vert++) {
      for (let j = 0; j < 2; j++) {
        const col = right - j
        const upward = ((right + 1) & 2) === 0
        const row = upward ? c.size - 1 - vert : vert
        if (c.fixed[row * c.size + col] === 1) continue
        if (bit >= data.length * 8) continue
        c.modules[row * c.size + col] = (at(data, bit >>> 3) >>> (7 - (bit & 7))) & 1
        bit += 1
      }
    }
  }
}

function masked(row: number, col: number, mask: number): boolean {
  switch (mask) {
    case 0:
      return (row + col) % 2 === 0
    case 1:
      return row % 2 === 0
    case 2:
      return col % 3 === 0
    case 3:
      return (row + col) % 3 === 0
    case 4:
      return (Math.floor(col / 3) + Math.floor(row / 2)) % 2 === 0
    case 5:
      return ((col * row) % 2) + ((col * row) % 3) === 0
    case 6:
      return (((col * row) % 2) + ((col * row) % 3)) % 2 === 0
    default:
      return (((col + row) % 2) + ((col * row) % 3)) % 2 === 0
  }
}

function applyMask(c: Canvas, mask: number): void {
  for (let row = 0; row < c.size; row++) {
    for (let col = 0; col < c.size; col++) {
      const i = row * c.size + col
      if (c.fixed[i] === 1) continue
      if (masked(row, col, mask)) c.modules[i] = at(c.modules, i) ^ 1
    }
  }
}

/** The four penalty rules of ISO/IEC 18004 section 8.8.2. Lower is better. */
function penalty(c: Canvas): number {
  const n = c.size
  const dark = (row: number, col: number): number => at(c.modules, row * n + col)
  let score = 0

  // N1: a run of five or more same-coloured modules in a row or a column.
  // N3: the 1:1:3:1:1 finder ratio with four light modules on one side of it, in either
  // orientation. Both are line scans, so they share one pass.
  for (let i = 0; i < n; i++) {
    for (const horizontal of [true, false]) {
      let run = 1
      let window = 0
      for (let j = 0; j < n; j++) {
        const v = horizontal ? dark(i, j) : dark(j, i)
        if (j > 0) {
          const prev = horizontal ? dark(i, j - 1) : dark(j - 1, i)
          if (v === prev) run += 1
          else {
            if (run >= 5) score += 3 + (run - 5)
            run = 1
          }
        }
        window = ((window << 1) | v) & 0x7ff
        if (j >= 10 && (window === 0b10111010000 || window === 0b00001011101)) score += 40
      }
      if (run >= 5) score += 3 + (run - 5)
    }
  }

  // N2: every 2x2 block of one colour.
  for (let row = 0; row < n - 1; row++) {
    for (let col = 0; col < n - 1; col++) {
      const v = dark(row, col)
      if (v === dark(row, col + 1) && v === dark(row + 1, col) && v === dark(row + 1, col + 1)) {
        score += 3
      }
    }
  }

  // N4: how far the proportion of dark modules is from half, in steps of five percent.
  let darkCount = 0
  for (const m of c.modules) darkCount += m
  const percent = (darkCount * 100) / (n * n)
  score += Math.floor(Math.abs(percent - 50) / 5) * 10
  return score
}

function pathOf(c: Canvas): string {
  let d = ''
  for (let row = 0; row < c.size; row++) {
    let run = 0
    for (let col = 0; col <= c.size; col++) {
      if (col < c.size && c.modules[row * c.size + col] === 1) {
        run += 1
        continue
      }
      if (run > 0) {
        d += `M${col - run + QUIET} ${row + QUIET}h${run}v1h-${run}z`
        run = 0
      }
    }
  }
  return d
}

/**
 * Encodes `text` and returns an SVG path and the side of the square that path is drawn on,
 * quiet zone included, in modules. Deterministic: the same text always produces the same path.
 *
 * Throws `payload too long for a QR code` when no version up to 10 can carry the payload.
 */
export function qrSvgPath(text: string): { d: string; size: number } {
  const bytes = new TextEncoder().encode(text)
  const version = pickVersion(bytes.length)
  const data = codewords(version, bytes)

  let best: Canvas | null = null
  let bestScore = Number.POSITIVE_INFINITY
  for (let mask = 0; mask < 8; mask++) {
    const c = blank(version)
    drawFunctionPatterns(c, version)
    drawCodewords(c, data)
    applyMask(c, mask)
    drawFormat(c, mask)
    const score = penalty(c)
    // Strictly less than, so the lowest-numbered mask wins a tie. That is what makes the
    // output deterministic rather than merely stable within one engine.
    if (score < bestScore) {
      bestScore = score
      best = c
    }
  }
  if (best === null) throw new Error('no QR mask could be evaluated')
  return { d: pathOf(best), size: best.size + QUIET * 2 }
}
