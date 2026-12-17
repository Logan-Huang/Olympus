export interface Point { x: number; z: number }
export interface View extends Point { zoom: number }
export function fit(points: Point[], width: number, height: number): View {
  if (!points.length) return { x: 0, z: 0, zoom: 9 };
  let xMin = Infinity, xMax = -Infinity, zMin = Infinity, zMax = -Infinity;
  for (const p of points) {
    xMin = Math.min(xMin, p.x); xMax = Math.max(xMax, p.x);
    zMin = Math.min(zMin, p.z); zMax = Math.max(zMax, p.z);
  }
  return { x: (xMin + xMax + 1) / 2, z: (zMin + zMax + 1) / 2,
    zoom: Math.min(24, Math.max(.125, Math.min((width - 100) / (xMax - xMin + 1), (height - 52) / (zMax - zMin + 1)))) };
}
export function zoomAt(view: View, factor: number, dx = 0, dz = 0): View {
  const zoom = Math.min(96, Math.max(.125, view.zoom * factor));
  const change = 1 / view.zoom - 1 / zoom;
  return { x: view.x + dx * change, z: view.z + dz * change, zoom };
}
export function colorOf(id: string): string {
  const name = id.replace(/^minecraft:/, '');
  if (/water|ice/.test(name)) return '#477994';
  if (/lava|magma/.test(name)) return '#b66138';
  if (/sand|terracotta/.test(name)) return '#cbad73';
  if (/snow/.test(name)) return '#bfcdcf';
  if (/log|planks|table|chest/.test(name)) return '#b08b59';
  if (/grass|moss|fern/.test(name)) return '#748e5d';
  if (/leaves|vine/.test(name)) return '#446d4c';
  if (/dirt|mud|podzol|root/.test(name)) return '#80644f';
  if (/ore/.test(name)) return '#b19987';
  if (/stone|gravel|andesite/.test(name)) return '#787c7c';
  return '#655f57';
}

interface Pin { x: number; y: number; alias: string }
interface Label { x: number; y: number; width: number }

export function labels(pins: Pin[], width: number, height: number): Label[] {
  const placed: Label[] = [];
  for (const pin of pins) {
    const w = Math.min(120, pin.alias.length * 7 + 18);
    let best = Infinity;
    let choice: Label = { x: pin.x, y: pin.y - 30, width: w };
    for (let ring = 1; ring <= 4; ring++) {
      for (const [sx, sy] of [[0,-1],[-1,0],[1,0],[0,1],[-1,-1],[1,-1],[-1,1],[1,1]] as const) {
        const x = Math.max(6 + w / 2, Math.min(width - 6 - w / 2, pin.x + sx * (w / 2 + 19 + (ring - 1) * 50)));
        const y = Math.max(17, Math.min(height - 17, pin.y + sy * 30 * ring));
        const clashes = placed.filter(label => Math.abs(x - label.x) < (w + label.width) / 2 + 5 && Math.abs(y - label.y) < 27).length;
        const coversPin = pins.some(dot => Math.abs(x - dot.x) < w / 2 + 8 && Math.abs(y - dot.y) < 21);
        const coversTool = x + w / 2 > width - 52 && (y < 72 || y > height - 124);
        const score = Math.hypot(x - pin.x, y - pin.y) + (ring - 1) * 18 + 2000 * clashes + (coversPin ? 800 : 0) + (coversTool ? 300 : 0);
        if (score < best) {
          best = score;
          choice = { x, y, width: w };
        }
      }
    }
    placed.push(choice);
  }
  return placed;
}
