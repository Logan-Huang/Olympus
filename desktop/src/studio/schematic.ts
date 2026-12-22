import { invoke, isTauri } from '@tauri-apps/api/core'
import type { StudioPlan } from './types.ts'

// world_version from the pinned Java 26.4 server's version.json. The registry check verifies this.
const DATA_VERSION = 5136
export const MAX_VOLUME = 1_048_576
export const MAX_PALETTE = 4096
const AIR = 'minecraft:air'

/** Big-endian Java NBT. Only the small set of tag types used by Sponge v3 is emitted. */
class Nbt {
  private buffer = new Uint8Array(1024)
  private offset = 0

  private reserve(count: number) {
    if (this.offset + count <= this.buffer.length) return
    const larger = new Uint8Array(Math.max(this.buffer.length * 2, this.offset + count))
    larger.set(this.buffer)
    this.buffer = larger
  }

  byte(n: number) { this.reserve(1); this.buffer[this.offset++] = n }
  short(n: number) { this.byte(n >>> 8); this.byte(n) }
  int(n: number) { this.short(n >>> 16); this.short(n) }

  // DataOutput.writeUTF encodes UTF-16 code units, including both halves of supplementary characters.
  text(value: string) {
    const size = this.offset
    this.short(0)
    for (let i = 0; i < value.length; i++) {
      const c = value.charCodeAt(i)
      if (c > 0 && c < 128) this.byte(c)
      else {
        if (c < 2048) this.byte(0xc0 | (c >>> 6))
        else { this.byte(0xe0 | (c >>> 12)); this.byte(0x80 | ((c >>> 6) & 63)) }
        this.byte(0x80 | (c & 63))
      }
    }
    const length = this.offset - size - 2
    if (length > 65535) throw new Error('NBT string is too long')
    this.buffer[size] = length >>> 8
    this.buffer[size + 1] = length
  }

  tag(type: number, name: string) { this.byte(type); this.text(name) }
  emptyList(name: string) { this.tag(9, name); this.byte(10); this.int(0) }
  data(bytes: Uint8Array) {
    this.tag(7, 'Data')
    this.int(bytes.length)
    this.reserve(bytes.length)
    this.buffer.set(bytes, this.offset)
    this.offset += bytes.length
  }
  finish() { return this.buffer.slice(0, this.offset) }
}

export function vanilla(state: string): string {
  if (typeof state !== 'string' || state.length > 256) throw new Error('Invalid block state')
  const match = /^(?:minecraft:)?([a-z0-9_]+)(?:\[([a-z0-9_]+=[a-z0-9_]+(?:,[a-z0-9_]+=[a-z0-9_]+)*)\])?$/.exec(state)
  if (!match) throw new Error('Invalid vanilla block state')
  if (match[2]) {
    const properties = match[2].split(',').map(pair => pair.slice(0, pair.indexOf('=')))
    if (new Set(properties).size !== properties.length) throw new Error('Duplicate block property')
  }
  return state.startsWith('minecraft:') ? state : 'minecraft:' + state
}

function encode(plan: StudioPlan): Uint8Array<ArrayBuffer> {
  const { name, width, height, depth, blocks } = plan
  if (typeof name !== 'string' || !name.trim() || name.length > 128 || /[\p{Cc}\p{Cf}\p{Cs}]/u.test(name)) {
    throw new Error('Invalid schematic name')
  }
  const volume = width * height * depth
  if (![width, height, depth].every(n => Number.isInteger(n) && n >= 1 && n <= 256)
      || volume > MAX_VOLUME || !Array.isArray(blocks) || !blocks.length || blocks.length > volume) {
    throw new Error('Invalid schematic size')
  }
  const palette = new Map<string, number>([[AIR, 0]])
  const cells = new Uint16Array(volume)
  // Keep explicit air distinct from untouched cells while checking duplicates.
  for (const { x, y, z, state } of blocks) {
    if (!Number.isInteger(x) || !Number.isInteger(y) || !Number.isInteger(z)
        || x < 0 || x >= width || y < 0 || y >= height || z < 0 || z >= depth) {
      throw new Error('Block outside schematic')
    }
    const key = vanilla(state)
    let index = palette.get(key)
    if (index === undefined) {
      if (palette.size >= MAX_PALETTE) throw new Error('Too many schematic block states')
      index = palette.size
      palette.set(key, index)
    }
    const cell = x + width * (z + depth * y)
    if (cells[cell]) throw new Error('Duplicate schematic coordinate')
    cells[cell] = index + 1
  }
  if (palette.size === 1) throw new Error('Empty schematic')
  // Air is a request to clear. In a recessed verge, preserve untouched
  // columns up to the first overhang. Rooms and the portal stay explicit air.
  if (plan.preserveGround) {
    const stride = width * depth
    const yard = new Set(plan.clearGround?.map(({x,z}) => x + width * z))
    for (let column = 0; column < stride; column++) {
      if (cells[column] || yard.has(column)) continue
      const key = 'minecraft:structure_void'
      if (!palette.has(key)) {
        if (palette.size >= MAX_PALETTE) throw new Error('Too many schematic block states')
        palette.set(key, palette.size)
      }
      const skip = palette.get(key)! + 1
      for (let i = column; i < volume && !cells[i]; i += stride) cells[i] = skip
    }
  }
  // With at most 4096 entries a palette VarInt occupies one or two bytes.
  const data = new Uint8Array(volume * 2)
  let used = 0
  for (const cell of cells) {
    let index = cell ? cell - 1 : 0
    while (index >= 128) { data[used++] = (index & 127) | 128; index >>>= 7 }
    data[used++] = index
  }
  const nbt = new Nbt()
  nbt.tag(10, '')
  nbt.tag(10, 'Schematic')
  nbt.tag(3, 'Version'); nbt.int(3)
  nbt.tag(3, 'DataVersion'); nbt.int(DATA_VERSION)
  nbt.tag(2, 'Width'); nbt.short(width)
  nbt.tag(2, 'Height'); nbt.short(height)
  nbt.tag(2, 'Length'); nbt.short(depth)
  nbt.tag(11, 'Offset'); nbt.int(3); nbt.int(0); nbt.int(0); nbt.int(0)
  nbt.tag(10, 'Metadata')
  nbt.tag(8, 'Name'); nbt.text(name)
  nbt.byte(0)
  nbt.tag(10, 'Blocks')
  nbt.tag(10, 'Palette')
  for (const [state, index] of palette) { nbt.tag(3, state); nbt.int(index) }
  nbt.byte(0)
  nbt.data(data.subarray(0, used))
  nbt.emptyList('BlockEntities')
  nbt.byte(0)
  nbt.emptyList('Entities')
  nbt.byte(0)
  nbt.byte(0)
  return nbt.finish()
}

/** The blueprint library file for a Studio design: an ASCII name of at most 40 characters plus .schem. */
export function blueprintName(name: string): string {
  const tail = name.normalize('NFKD').replace(/\p{M}+/gu, '').replace(/[^a-zA-Z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '').slice(0, 33).replace(/-+$/, '')
  return 'Studio-' + (tail || 'design') + '.schem'
}

/** A complete, gzip-compressed .schem for browser downloads or offline Node 24 tools. */
export async function schematicBytes(plan: StudioPlan): Promise<Uint8Array<ArrayBuffer>> {
  const input = new Blob([encode(plan)]).stream()
  const gzip = input.pipeThrough(new CompressionStream('gzip'))
  return new Uint8Array(await new Response(gzip).arrayBuffer())
}

function base64(bytes: Uint8Array): string {
  let binary = ''
  for (let offset = 0; offset < bytes.length; offset += 8192) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + 8192))
  }
  return btoa(binary)
}

/** Called only by the explicit Studio save action. No path or server command crosses the bridge. */
export async function exportSchematic(plan: StudioPlan): Promise<string> {
  const name = plan.name.normalize('NFKD').replace(/\p{M}+/gu, '').replace(/[^a-zA-Z0-9]+/g, '-').slice(0, 72)
    .replace(/^-+|-+$/g, '') || 'Design'
  if (isTauri()) {
    // Native gzip also works on older WebKit installations without CompressionStream.
    return invoke<string>('save_schematic', { name, data: base64(encode(plan)) })
  }
  const bytes = await schematicBytes(plan)
  const url = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }))
  const link = document.createElement('a')
  link.href = url
  link.download = 'Olympus-' + name + '.schem'
  try {
    document.body.append(link)
    link.click()
    return link.download
  } finally {
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30_000)
  }
}
