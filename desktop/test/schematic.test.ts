import assert from 'node:assert/strict'
import { resolveObjectURL } from 'node:buffer'
import test from 'node:test'
import { gunzipSync } from 'node:zlib'
import { BlueprintFile } from '../src/data.ts'
import { blueprintName, exportSchematic, schematicBytes } from '../src/studio/schematic.ts'
import type { StudioBlock, StudioPlan } from '../src/studio/types.ts'

function block(x: number, y: number, z: number, state: string): StudioBlock {
  return { x, y, z, state, role: 'detail' }
}

const plan: StudioPlan = {
  name: 'Foxglove Keep', width: 3, height: 2, depth: 2,
  blocks: [
    block(0, 0, 0, 'oak_log[axis=y]'), block(2, 0, 1, 'oak_fence[east=true]'),
    block(1, 1, 0, 'minecraft:spruce_stairs[facing=east,half=bottom]'),
  ],
}

// Test-only NBT decoder. The tag order within a compound is irrelevant to this reader.
type Tags = { [key: string]: number | string | Buffer | number[] | Tags }
function decode(bytes: Uint8Array) {
  assert.deepEqual([...bytes.slice(0, 3)], [31, 139, 8])
  const data = gunzipSync(bytes)
  let at = 0
  const byte = () => data.readUInt8(at++)
  function short() { const n = data.readUInt16BE(at); at += 2; return n }
  function int() { const n = data.readInt32BE(at); at += 4; return n }
  function text() {
    const count = short()
    const end = at + count
    let value = ''
    while (at < end) {
      const first = byte()
      let code = first
      if (first >= 224) code = ((first & 15) << 12) | ((byte() & 63) << 6) | (byte() & 63)
      else if (first >= 192) code = ((first & 31) << 6) | (byte() & 63)
      value += String.fromCharCode(code)
    }
    assert.equal(at, end)
    return value
  }
  function compound(): Tags {
    const tags: Tags = {}
    for (let type = byte(); type !== 0; type = byte()) {
      const key = text()
      assert.ok(!Object.hasOwn(tags, key))
      switch (type) {
        case 2: tags[key] = short(); break
        case 3: tags[key] = int(); break
        case 7: {
          const count = int()
          tags[key] = data.subarray(at, at + count)
          at += count
          break
        }
        case 8: tags[key] = text(); break
        case 9:
          assert.equal(byte(), 10)
          assert.equal(int(), 0)
          tags[key] = []
          break
        case 10: tags[key] = compound(); break
        case 11: tags[key] = Array.from({ length: int() }, int); break
        default: assert.fail('Unexpected NBT tag ' + type)
      }
    }
    return tags
  }
  assert.equal(byte(), 10)
  assert.equal(text(), '')
  const root = compound()
  assert.equal(at, data.length)
  assert.deepEqual(Object.keys(root), ['Schematic'])
  const schema = root.Schematic as Tags
  const blocks = schema.Blocks as Tags
  assert.deepEqual(blocks.BlockEntities, [])
  assert.deepEqual(schema.Entities, [])
  const ids: number[] = []
  let value = 0, shift = 0
  for (const part of blocks.Data as Buffer) {
    value += (part & 127) << shift
    if (part < 128) { ids.push(value); value = shift = 0 }
    else shift += 7
  }
  assert.equal(shift, 0)
  return { schema, ids, palette: blocks.Palette as Tags }
}

test('Sponge v3 uses an unnamed root, X then Z then Y, air and properly qualified states', async () => {
  const { schema, ids, palette } = decode(await schematicBytes({ ...plan, name: '庭の塔 🌸' }))
  assert.equal(schema.Version, 3)
  assert.equal(schema.DataVersion, 5136)
  assert.deepEqual([schema.Width, schema.Height, schema.Length], [3, 2, 2])
  assert.deepEqual(schema.Offset, [0, 0, 0])
  assert.deepEqual(schema.Metadata, { Name: '庭の塔 🌸' })
  assert.deepEqual(palette, {
    'minecraft:air': 0, 'minecraft:oak_log[axis=y]': 1, 'minecraft:oak_fence[east=true]': 2,
    'minecraft:spruce_stairs[facing=east,half=bottom]': 3,
  })
  assert.deepEqual(ids, [1, 0, 0, 0, 0, 2, 0, 3, 0, 0, 0, 0])
})

test('palette entries above 127 use multiple bytes, including after a repeated state', async () => {
  const blocks: StudioBlock[] = []
  for (const tree of ['oak', 'spruce', 'cherry', 'birch', 'mangrove']) {
    for (let d = 1; d <= 7; d++) for (const p of [true, false]) for (const w of [true, false]) {
      blocks.push(block(blocks.length, 0, 0, tree + '_leaves[distance=' + d + ',persistent=' + p + ',waterlogged=' + w + ']'))
    }
  }
  blocks.push(block(140, 0, 0, blocks[0]!.state), block(141, 0, 0, blocks[139]!.state))
  const { ids, palette } = decode(await schematicBytes({ name: 'Grove', width: 142, height: 1, depth: 1, blocks }))
  assert.equal(Object.keys(palette).length, 141)
  assert.deepEqual(ids, [...Array.from({ length: 140 }, (_, i) => i + 1), 1, 140])
})

test('reject malformed plans before allocating a volume or crossing the native bridge', async () => {
  for (const bad of [
    { width: -1 }, { depth: NaN }, { height: 1.1 }, { width: 256, height: 256, depth: 256 },
    { name: '' }, { name: '\u0000' }, { name: '\uD800' }, { name: 'n'.repeat(129) },
    { blocks: [] }, { blocks: [block(0, 0, 0, 'air')] },
    { blocks: [block(-1, 0, 0, 'stone')] }, { blocks: [block(0, 2, 0, 'stone')] },
    { blocks: [block(0, 0, 0.5, 'stone')] }, { blocks: [block(0, 0, 2, 'stone')] },
    { blocks: [block(0, 0, 0, 'air'), block(0, 0, 0, 'stone')] },
    ...['', '../file', 'other:stone', 'oak_log[axis=x,axis=z]', 'sign{foo:1}', 'stone[]', 'minecraft:bad id']
      .map(state => ({ blocks: [block(0, 0, 0, state)] })),
  ]) await assert.rejects(schematicBytes({ ...plan, ...bad }))
})

// The application runs in two different webviews. Keep their side effects local to each test.
function replace(key: string, value: unknown) {
  const old = Object.getOwnPropertyDescriptor(globalThis, key)
  Object.defineProperty(globalThis, key, { configurable: true, value })
  return () => {
    if (old) Object.defineProperty(globalThis, key, old)
    else Reflect.deleteProperty(globalThis, key)
  }
}

test('native export passes only a safe name and the same NBT bytes to the dedicated command', async t => {
  let received: Buffer | undefined
  t.after(replace('isTauri', true))
  t.after(replace('window', { __TAURI_INTERNALS__: {
    invoke(cmd: string, args: { name: string; data: string }) {
      assert.equal(cmd, 'save_schematic')
      assert.deepEqual(Object.keys(args).sort(), ['data', 'name'])
      assert.equal(args.name, 'Foxglove-Keep')
      received = Buffer.from(args.data, 'base64')
      return Promise.resolve('Downloads/Olympus-Foxglove-Keep.schem')
    },
  } }))
  const input = { ...plan, name: '../Foxglove / Keep' }
  assert.equal(await exportSchematic(input), 'Downloads/Olympus-Foxglove-Keep.schem')
  assert.deepEqual(received, gunzipSync(await schematicBytes(input)))
})

test('browser export downloads a gzip Blob with a .schem extension and releases its URL', async t => {
  let blob: ReturnType<typeof resolveObjectURL>
  let removed = false
  const link = {
    href: '', download: '',
    click() { blob = resolveObjectURL(this.href) },
    remove() { removed = true },
  }
  t.after(replace('document', {
    createElement(tag: string) { assert.equal(tag, 'a'); return link },
    body: { append(node: unknown) { assert.equal(node, link) } },
  }))
  t.after(replace('setTimeout', (fn: () => void) => fn()))
  assert.equal(await exportSchematic(plan), 'Olympus-Foxglove-Keep.schem')
  assert.equal(link.download, 'Olympus-Foxglove-Keep.schem')
  assert.ok(blob && removed)
  assert.equal(resolveObjectURL(link.href), undefined)
  assert.deepEqual(new Uint8Array(await blob.arrayBuffer()), await schematicBytes(plan))
})

test('Studio designs get blueprint library names the server and desktop both accept', () => {
  for (const name of ['Foxglove Keep', '../Foxglove / Keep', 'Château de Brûlé', '城', 'x'.repeat(200), '---', 'nul', 'Keep-'.repeat(12)]) {
    const file = blueprintName(name)
    assert.ok(BlueprintFile.safeParse(file).success, file)
    assert.match(file, /^Studio-[a-zA-Z0-9-]*[a-zA-Z0-9]\.schem$/)
  }
  assert.equal(blueprintName('Château de Brûlé'), 'Studio-Chateau-de-Brule.schem')
  assert.equal(blueprintName('../Foxglove / Keep'), 'Studio-Foxglove-Keep.schem')
  assert.equal(blueprintName('城'), 'Studio-design.schem')
})

test('a preserved verge leaves terrain under eaves intact but keeps indoor air explicit',async()=>{
  const yard=decode(await schematicBytes({...plan,preserveGround:true,clearGround:[{x:2,z:0}]}))
  assert.equal(yard.ids[2],0)
  assert.equal(yard.ids[8],0)
  assert.equal(yard.ids[1],yard.palette['minecraft:structure_void'])
  const {ids,palette}=decode(await schematicBytes({...plan,preserveGround:true}))
  const skip=palette['minecraft:structure_void']
  assert.equal(typeof skip,'number')
  for(let i=0;i<plan.width*plan.depth;i++){
    const floor=plan.blocks.some(b=>b.y===0&&b.x+plan.width*b.z===i)
    assert.equal(ids[i]===skip,!floor)
    if(!plan.blocks.some(b=>b.y===1&&b.x+plan.width*b.z===i))
      assert.equal(ids[i+6],floor?0:skip)
  }
})
