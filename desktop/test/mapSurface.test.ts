import assert from 'node:assert/strict';
import { test } from 'node:test';
import { snapshot } from '../src/data.ts';
import { row, surfaceAt, surfaceIndex, surfacePixels } from '../src/mapSurface.ts';

const frame = {
  version: 1, timestamp: 1, online: false, stopped: true, world: 'map', dimension: 'minecraft:overworld',
  day: 0, time: 0, tps: 0, mspt: 0, heapMiB: 0, maxHeapMiB: 0, controller: 'off', humans: [], agents: [],
  protectedAreas: [], terrain: [{ x: -1, y: 10, z: -1, block: 'stone' }], events: [],
};
const colors: number[] = Array(64).fill(0x123456);
function tile(x: number, z: number, color = 1, y = 65) {
  const raw = Buffer.alloc(512);
  for (let i = 0; i < 256; i++) raw.writeUInt16BE((color << 9) | (65 + y), i * 2);
  return { x, z, pixels: raw.toString('base64').replace('=', '') };
}

test('surface coordinates handle negative chunks and leave direct sightings and legacy frames alone', () => {
  assert.equal(snapshot(frame).surface, undefined);
  const entry = tile(-1, -1, 64, 90);
  const pixels = Buffer.from(entry.pixels, 'base64');
  pixels.writeUInt16BE(1, 0);
  pixels.writeUInt16BE(65 << 9 | 384, 32);
  entry.pixels = pixels.toString('base64').replace('=', '');
  const result = snapshot({ ...frame, surface: { colors, tiles: [entry, tile(0, -1, 12)] } });
  assert.deepEqual(result.terrain, frame.terrain);
  const index = surfaceIndex(result.surface);
  assert.equal(surfaceAt(index, { x: -16, z: -16 })?.y, -64);
  assert.deepEqual(surfaceAt(index, { x: -16, z: -15 }), { x: -16, z: -15, y: 319, block: 'log' });
  assert.deepEqual(surfaceAt(index, { x: -1, z: -1 }), { x: -1, z: -1, y: 90, block: 'leaves' });
  assert.equal(surfaceAt(index, { x: 0, z: -1 })?.block, 'water');
  assert.equal(surfaceAt(index, { x: 0, z: 0 }), undefined);
});

test('whole chunks fill all 256 pixels, even across texture rows and distant journeys', () => {
  const tiles = Array.from({ length: row + 1 }, (_, i) => tile(i === row ? -1_000_000 : i, 0));
  const index = surfaceIndex({ colors, tiles });
  const { raster, width, height } = surfacePixels(index, colors);
  assert.equal(width, row * 16);
  assert.equal(height, 32);
  assert.equal(raster.filter((value, i) => i % 4 === 3 && value === 255).length, tiles.length * 256);
  assert.equal(raster[width * 16 * 4 + 3], 255);
  assert.equal(raster[(width * 16 + 16) * 4 + 3], 0);
});

test('shade crosses the seam between adjacent chunks instead of drawing a border', () => {
  const render = (y: number) => surfacePixels(surfaceIndex({
    colors, tiles: [tile(0, 0), tile(0, -1, 1, y)],
  }), colors).raster;
  assert.ok(render(66)[0]! < render(65)[0]!);
  assert.equal(render(66)[64 * row]!, render(65)[64 * row]!);
});

test('reject incomplete map tiles, invalid palette, duplicate coordinates and excessive history', () => {
  const t = tile(0, 0);
  for (const surface of [
    { colors, tiles: [t, t] }, { colors, tiles: [{ ...t, x: 1_875_000 }] },
    { colors, tiles: [{ ...t, pixels: t.pixels.slice(1) }] },
    { colors, tiles: [{ ...t, pixels: '!' + t.pixels.slice(1) }] },
    { colors: colors.slice(1), tiles: [t] },
    { colors, tiles: Array.from({ length: 1281 }, (_, x) => ({ ...t, x })) },
  ]) assert.throws(() => snapshot({ ...frame, surface }), /surface/);
});
