import assert from 'node:assert/strict';
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import test from 'node:test';
import { crc32 } from 'node:zlib';
import {
  DrawingError, drawingIssues, drawingLimits, houseCells, reviewDrawing, strokePattern, type Box, type Drawing, type DrawingOptions, type ReviewedDrawing,
} from '../src/house-drawing.js';
import { States, rows } from '../src/drawing-blocks.js';
import { doorways, enclosed, type MasterPlan } from '../src/masterplan.js';

type Vector = {
  name: string; drawing: Drawing; options: DrawingOptions;
  /** Cells checked by hand. */
  at: Record<string, string>;
  expect?: ReturnType<typeof summary>;
};
const file = new URL('../../test/fixtures/drawing-vectors.json', import.meta.url);
const vectors = JSON.parse(readFileSync(file, 'utf8')) as Vector[];

function summary(r: ReviewedDrawing) {
  const bytes = new Uint8Array(r.cells.length * 2);
  r.cells.forEach((v, i) => { bytes[2 * i] = v & 255; bytes[2 * i + 1] = v >> 8; });
  return { legacy: r.legacy, height: r.height, blocks: r.blocks, issues: r.issues.map(i => i.code + ' ' + i.text), notes: r.notes.map(n => n.code + ' ' + n.text),
    advice: r.advice.map(a => a.code + ' ' + a.text), night: r.night.map(a => a.text), storeys: r.storeys.map(s => [s.y, s.floor, s.reached].join(' ')),
    bill: Object.entries(r.bill).sort(([a], [b]) => a < b ? -1 : 1).map(e => e.join(' ')).join(', '), palette: r.palette.join(' '), cells: crc32(bytes) };
}
const state = (r: ReviewedDrawing, x: number, y: number, z: number) => r.palette[r.cells[(y * r.depth + z) * r.width + x] ?? 0]!;

// Java runs the same file. After a wanted change write it anew with OLYMPUS_WRITE_VECTORS=1 and read the difference.
test('golden drawings give the same cells, corrections and refusals in both languages', () => {
  const results = vectors.map(v => {
    const review = reviewDrawing(v.drawing, v.options);
    known(review.palette, v.name);
    return summary(review);
  });
  if (process.env.OLYMPUS_WRITE_VECTORS) {
    writeFileSync(file, '[\n' + vectors.map((v, i) => JSON.stringify({ ...v, expect: results[i] })).join(',\n') + '\n]\n');
    return;
  }
  vectors.forEach((v, i) => assert.deepEqual(results[i], v.expect, v.name));
});

// A state the game does not know would be left out by the crew, or worse, stop the whole order.
function known(palette: readonly string[], name: string) {
  for (const text of palette) {
    const [, id, list] = /^([a-z0-9_]+)(?:\[(.+)\])?$/.exec(text)!;
    if (id === 'air' || id === 'structure_void') continue;
    for (const pair of list?.split(',') ?? []) {
      const [key, value] = pair.split('=') as [string, string];
      // The second half of a pair and the mark of a leaf placed by hand are not in the table.
      if (/^(?:half=(?:upper|lower)|part=(?:head|foot)|persistent=true)$/.test(pair)) continue;
      assert.ok(rows.get(id!)?.props[key]?.includes(value), name + ': ' + text);
    }
  }
}

// The finished example designs, whose strokes stay in their own files. Java reads these results too.
test('the example designs give the same cells in both languages', () => {
  const folder = new URL('../../src/examples/', import.meta.url), results = new URL('../../test/fixtures/example-results.json', import.meta.url);
  type Example = Partial<Drawing> & { plan?: MasterPlan; drawings?: Record<string, string[]> };
  const found: { file: string; section?: string; width: number; depth: number; options: DrawingOptions; expect: ReturnType<typeof summary> }[] = [];
  for (const file of readdirSync(folder).sort()) {
    const example = JSON.parse(readFileSync(new URL(file, folder), 'utf8')) as Example;
    const add = (width: number, depth: number, strokes: string[], options: DrawingOptions, section?: string) => {
      const review = reviewDrawing({ type: 'drawing', width, depth, strokes }, options);
      assert.deepEqual(review.issues, [], file + ' ' + section);
      known(review.palette, file + ' ' + section);
      found.push({ file, ...section && { section }, width, depth, options, expect: summary(review) });
    };
    if (example.plan) for (const s of example.plan.sections)
      add(s.width, s.depth, example.drawings![s.id]!, { limits: 'section', open: !enclosed(s.kind),
        doorways: doorways(example.plan, s.id).map((d): Box => [d.x, d.y, d.z, d.X, d.Y, d.Z]) }, s.id);
    else add(example.width!, example.depth!, example.strokes!, { limits: 'studio' });
  }
  if (process.env.OLYMPUS_WRITE_VECTORS) writeFileSync(results, '[\n' + found.map(f => JSON.stringify(f)).join(',\n') + '\n]\n');
  else assert.deepEqual(found, JSON.parse(readFileSync(results, 'utf8')));
});

test('cells checked by hand', () => {
  for (const v of vectors) {
    const r = reviewDrawing(v.drawing, v.options);
    for (const [place, wanted] of Object.entries(v.at)) {
      const [x, y, z] = place.split(' ').map(Number) as [number, number, number];
      assert.equal(state(r, x, y, z), wanted, v.name + ' at ' + place);
    }
  }
});

test('four turns, two mirrors and their mixtures lead back to the same state', () => {
  const states = new States();
  for (const [id, row] of rows) {
    let combinations: [string, string][][] = [[]];
    for (const [key, values] of Object.entries(row.props)) combinations = combinations.flatMap(c => values.map(v => [...c, [key, v] as [string, string]]));
    for (const props of combinations) {
      const n = states.number(id, props);
      let turned = n;
      for (let i = 0; i < 4; i++) turned = states.turned(turned, 1);
      assert.equal(turned, n);
      assert.equal(states.turned(states.turned(n, 1), 2), states.turned(n, 3));
      for (const mirror of [4, 5, 6, 7]) assert.equal(states.turned(states.turned(n, mirror), mirror), n, id);
      for (const [key, value] of states.at(states.turned(n, 5)).props)
        if (row.props[key]) assert.ok(row.props[key].includes(value), id + ' ' + key + '=' + value);
    }
  }
});

test('a part turned four times or mirrored twice is the part itself', () => {
  const part = ['part p', 'oak_stairs[facing=east] 0 0 0 0 0 0', 'oak_log[axis=x] 1 0 0 1 0 0', 'oak_door[facing=south,hinge=left] 2 0 1 2 0 1',
    'frame oak_log 0 0 0 4 3 2', 'gable x o1 oak_stairs oak_slab bricks 1 4 1 4 8 2', 'end'];
  const draw = (...strokes: string[]) => summary(reviewDrawing({ type: 'drawing', width: 12, depth: 12, strokes: [...part, ...strokes] }, { limits: 'section', open: true }));
  const straight = draw('put p 1 0 1');
  const wrap = (turn: string, times: number) => {
    const strokes: string[] = [];
    let name = 'p';
    for (let i = 1; i < times; i++) { strokes.push('part q' + i, 'put ' + name + ' 0 0 0 ' + turn, 'end'); name = 'q' + i; }
    return draw(...strokes, 'put ' + name + ' 1 0 1 ' + turn);
  };
  assert.deepEqual(wrap('r90', 4), straight);
  assert.deepEqual(wrap('r180', 2), straight);
  assert.deepEqual(wrap('mx', 2), straight);
  assert.deepEqual(wrap('mz', 2), straight);
  assert.deepEqual(wrap('r90 mx', 2), straight);
});

test('random strokes never crash, leave the plot or pass a limit', () => {
  let seed = 7;
  const r = (n: number) => { seed = Math.imul(seed, 1103515245) + 12345 >>> 0; return (seed >>> 8) % n; };
  const words = ['stone', 'oak_stairs[facing=east]', 'oak_door', 'lantern', 'red_bed', 'gable', 'x', 'z', 'o2', 'hip', 'shed', 'north', 'oak_slab', 'oak_log', 'walls', 'cone',
    'part', 'a', 'b', 'end', 'put', 'repeat', 'mirror', 'mix', 'stone,bricks', 'checker', 'spiral', 'stairs_up', 'sphere', 'r90', 'mx', '-3', '0', '1', '2', '5', '9', '90', '255', '[', ']', '', '*', 'air'];
  for (let n = 0; n < 4000; n++) {
    const strokes = Array.from({ length: 4 + r(12) }, () => {
      if (r(3) === 0) return Array.from({ length: 1 + r(12) }, () => words[r(words.length)]!).join(' ');
      const at = Array.from({ length: 6 }, () => String(r(16) - 2)).join(' ');
      return [words[r(words.length)], words[r(words.length)], at].slice(r(2)).join(' ');
    });
    const review = reviewDrawing({ type: 'drawing', width: 7 + r(9), depth: 7 + r(9), strokes }, { limits: r(2) ? 'studio' : 'house' });
    assert.ok(review.cells.length <= review.width * review.depth * review.height);
    assert.ok(review.issues.length <= 8 && review.notes.length <= 48 && review.advice.length <= 8);
    for (const issue of review.issues) assert.match(issue.text, /^[\x20-\x7e]{1,200}$/);
  }
  for (const strange of [null, 5, {}, ['stone 0 0 0 1 1 1']]) {
    const strokes = [strange, 'stone 0 0 0 1 1 1', 'stone 0 0 0 1 1 1', 'stone 0 0 0 1 1 1'] as string[];
    assert.equal(reviewDrawing({ type: 'drawing', width: 7, depth: 7, strokes }).issues[0]!.code, 'syntax');
  }
});

test('a full studio plot is reviewed well under two seconds', () => {
  const strokes = ['hollow stone_bricks 0 0 0 127 95 127', 'floor oak_planks 1 8 1 126 8 126', 'repeat 9 0 8 0', 'oak_door 60 1 0 60 1 0', 'part tower', 'tube mix stone*3,andesite 0 0 0 20 80 20',
    'cylinder oak_planks 0 7 0 20 7 20', 'repeat 8 0 8 0', 'end', 'put tower 5 1 5', 'put tower 100 1 5 r90', 'put tower 5 1 100 r180', 'put tower 100 1 100 mx', 'torch 40 1 40 40 1 40', 'repeat 6 8 0 0',
    'repeat 6 0 0 8', 'repeat 10 0 8 0', 'mirror x', 'mirror z'];
  // Processor time, so that a busy machine does not count.
  const from = process.cpuUsage();
  const review = reviewDrawing({ type: 'drawing', width: 128, depth: 128, strokes }, { limits: 'studio' });
  const used = process.cpuUsage(from), time = (used.user + used.system) / 1000;
  assert.deepEqual(review.issues.map(i => i.text), []);
  assert.ok(review.blocks > 200_000 && review.blocks <= drawingLimits.studio.blocks, String(review.blocks));
  assert.ok(time < 2000, time + ' ms');
});

test('errors carry a code, a stroke or cell and all other reasons', () => {
  const drawing: Drawing = { type: 'drawing', width: 7, depth: 7, strokes: ['stone 0 0 0 6 3 6', 'air 1 1 1 5 2 5', 'oak_door 3 1 0 3 1 0', 'copper_bulb2 1 9 1 1 9 1', 'bogus 1 1 1 1 1 1'] };
  assert.throws(() => houseCells(drawing), error => error instanceof DrawingError && error.code === 'block' && error.stroke === 4
    && error.text === 'stroke 4: unknown block copper_bulb2' && error.issues.length === 2);
  drawing.strokes.splice(3, 2, 'bricks 1 6 1 1 6 1', 'torch 3 1 3 3 1 3');
  assert.deepEqual(drawingIssues(drawing).map(e => [e.code, e.text, e.at]), [['floating', 'floating at 1 6 1 (1 block)', { x: 1, y: 6, z: 1 }]]);
  const cells = houseCells({ ...drawing, strokes: drawing.strokes.filter(s => !s.startsWith('bricks')) }, { limits: 'studio' });
  assert.deepEqual(cells.filter(c => c.x === 3 && c.z === 0 && c.y > 0 && c.y < 3).map(c => [c.item, c.state]),
    [['oak_door', 'oak_door[facing=south,half=lower]'], ['', 'oak_door[facing=south,half=upper]']]);
});

test('the wire pattern admits every stroke of the language and nothing that could be more than data', () => {
  for (const v of vectors) for (const s of v.drawing.strokes) if (!v.name.includes('unknown')) assert.match(s, strokePattern);
  for (const bad of ['', '/give 0 0 0', 'stone\n0', 'stone 0 0 0 1 1 1"', 'Stone', '\\u0041', 'a'.repeat(161), 'stone;0', 'minecraft:stone 0 0 0 1 1 1'])
    assert.doesNotMatch(bad, strokePattern);
  const box: Box = [0, 0, 0, 1, 1, 1];
  assert.equal(box.length, 6);
});
