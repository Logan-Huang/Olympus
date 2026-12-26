import type { MapSurface } from './data.ts';
import { colorOf, type Point } from './mapMath.ts';

interface Tile extends Point { raw: string; slot: number }
type Index = Map<string, Tile>;
const key = (x: number, z: number) => x + '/' + z;

// Vanilla map colours describe materials, never a block ID or the contents below.
const kinds: Record<number, string> = {
  1: 'grass', 2: 'sand', 4: 'lava', 5: 'ice', 7: 'grass', 8: 'snow', 10: 'dirt',
  11: 'stone', 12: 'water', 13: 'wood', 34: 'podzol', 59: 'deepslate', 64: 'leaves', 65: 'log',
};
const palette = (colors: number[]) => Array.from({ length: 66 }, (_, id) => {
  const kind = kinds[id];
  const color = kind && kind !== 'deepslate' ? parseInt(colorOf(kind === 'wood' ? 'log' : kind).slice(1), 16)
    : colors[id] || 0x889598;
  return [color >> 16, color >> 8 & 255, color & 255] as const;
});

export function surfaceIndex(surface?: MapSurface): Index {
  const tiles: Index = new Map();
  surface?.tiles.forEach(({ x, z, pixels }, slot) => {
    tiles.set(key(x, z), { x: x * 16, z: z * 16, raw: atob(pixels), slot });
  });
  return tiles;
}

function pixel(tile: Tile, index: number) {
  return tile.raw.charCodeAt(index * 2) << 8 | tile.raw.charCodeAt(index * 2 + 1);
}

export function surfaceAt(tiles: Index, { x, z }: Point) {
  const tile = tiles.get(key(x >> 4, z >> 4));
  if (!tile) return;
  const value = pixel(tile, (z & 15) * 16 + (x & 15));
  if (!(value & 511)) return;
  return { x, z, y: (value & 511) - 65, block: kinds[value >> 9] ?? 'surface', ...((value >> 9)===7&&{plant:true}) };
}

// Pack the chunks together in one texture regardless of their distance in the
// world. Never allocate an image spanning the entire area between explorers.
export const row = 32;
export function surfacePixels(tiles: Index, colors: number[]) {
  const width = row * 16, height = Math.ceil(tiles.size / row) * 16;
  const raster = new Uint8ClampedArray(width * height * 4);
  const rgb = palette(colors);
  for (const tile of tiles.values()) {
    const north = tiles.get(key(tile.x >> 4, (tile.z >> 4) - 1));
    const west = tiles.get(key((tile.x >> 4) - 1, tile.z >> 4));
    const start = (tile.slot % row + Math.floor(tile.slot / row) * width) * 16;
    for (let i = 0; i < 256; i++) {
      const value = pixel(tile, i), y = value & 511;
      if (!y) continue;
      const x = i & 15, z = i >> 4;
      const up = z ? pixel(tile, i - 16) : north ? pixel(north, i + 240) : y;
      const left = x ? pixel(tile, i - 1) : west ? pixel(west, i + 15) : y;
      const relief = (y - (up & 511)) * .12 + (y - (left & 511)) * .07;
      // Deterministic grain in world coordinates, independent of tile order.
      const seed = Math.imul(tile.x + x, 73856093) ^ Math.imul(tile.z + z, 19349663);
      const grain = (Math.imul(seed ^ (seed >>> 16), 0x45d9f3b) / 0x80000000) * .035;
      const light = 1 + Math.max(-.28, Math.min(.24, relief)) + grain;
      const color = rgb[value >> 9] ?? rgb[0]!;
      const offset = (start + z * width + x) * 4;
      raster[offset] = color[0] * light;
      raster[offset + 1] = color[1] * light;
      raster[offset + 2] = color[2] * light;
      raster[offset + 3] = 255;
    }
  }
  return { raster, width, height };
}

export function surfaceTexture(tiles: Index, colors: number[]) {
  if (!tiles.size) return;
  const source = document.createElement('canvas');
  const ctx = source.getContext('2d');
  if (!ctx) return;
  const { width, height, raster } = surfacePixels(tiles, colors);
  source.width = width;
  source.height = height;
  ctx.putImageData(new ImageData(raster, width, height), 0, 0);
  return source;
}
