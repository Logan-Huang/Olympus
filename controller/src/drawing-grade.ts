// How good a sound drawing looks and lives, as a number and a few short hints. It never refuses anything: a plain modern
// house may score less and still be built. Every pass visits each cell a fixed number of times, at most 128 x 96 x 128.
import { DOOR, HALF, HOLD, LEAFY, OPAQUE, PASS, States, TOP, stepX, stepZ, type Props, type State } from './drawing-blocks.ts';
import type { ReviewedDrawing } from './house-drawing.ts';

/** What is judged, with its share of the hundred points. */
const weights = { form: 15, relief: 15, materials: 15, windows: 15, roof: 10, rooms: 10, light: 12, access: 8 } as const;
/** A garden, road, wall or square has no rooms, roof or windows to judge. */
const openParts: readonly Part[] = ['relief', 'materials', 'light'];
export type Part = keyof typeof weights;
export type Hint = { readonly part: Part; readonly text: string };
export type Grade = {
  /** 0 to 100. */
  readonly score: number;
  /** 0 to 1 for each judged part. */
  readonly parts: Readonly<Partial<Record<Part, number>>>;
  /** What would help most comes first. At most six. */
  readonly hints: readonly Hint[];
};
const maxHints = 6;

/** Glass, panes and grates: one looks through them, nobody walks through. */
const clear = /glass(?:_pane)?$|^(?:iron_bars|.*copper_(?:grate|bars))$/;
/** Blocks that make a room of a hollow space. */
const useful = /(?:^|_)(?:chest|barrel|crafting_table|furnace|smoker|table|bookshelf|shelf|loom|lectern|anvil|stonecutter|grindstone|composter|cauldron|brewing_stand|bed|pot|cake|jukebox|note_block|hay_block|campfire|banner|sign|bell|carpet|decorated_pot|hopper|beacon)$/;
const sides = ['north', 'east', 'south', 'west'] as const;
const part = (value: number) => Math.max(0, Math.min(1, value));
const percent = (value: number) => Math.round(100 * value) + '%';

/** One cell seen from a side: its number in the drawing, or -1. */
type View = { readonly side: number; readonly length: number; readonly cell: Int32Array; readonly deep: Int16Array };

class Look {
  readonly parts: Partial<Record<Part, number>> = {};
  readonly hints: { part: Part; text: string; loss: number }[] = [];
  private readonly w: number;
  private readonly d: number;
  private readonly h: number;
  private readonly plane: number;
  private readonly cells: Uint16Array;
  /** The state and its traits for each palette entry. */
  private readonly kind: readonly State[];
  private readonly trait: Uint16Array;
  /** Building blocks. Plants, leaves and carpets are not the building. */
  private readonly solid: Uint8Array;
  private readonly review: ReviewedDrawing;

  constructor(review: ReviewedDrawing) {
    this.review = review;
    this.w = review.width;
    this.d = review.depth;
    this.h = review.height;
    this.plane = this.w * this.d;
    this.cells = review.cells;
    const states = new States();
    this.kind = review.palette.map((text, i) => {
      if (i < 2) return states.at(i);
      const [, id = '', props = ''] = /^([^[]+)(?:\[(.*)\])?$/.exec(text) ?? [];
      return states.at(states.number(id, props ? props.split(',').map(p => p.split('=') as unknown as Props[number]) : []));
    });
    this.trait = Uint16Array.from(this.kind, state => state.traits);
    this.solid = Uint8Array.from(this.kind, ({ traits, row }, i) => i > 1 && (traits & HOLD && !(traits & LEAFY) || row.shape === 'door') ? 1 : 0);
  }

  run(open: boolean, joined: boolean) {
    const views = [0, 1, 2, 3].map(side => this.view(side));
    this.relief(views);
    this.materials(views);
    this.light();
    if (open) return;
    this.form();
    this.windows(views);
    this.roof(views);
    this.rooms();
    this.access(joined);
  }

  private at(i: number) { return this.kind[this.cells[i]!]!; }
  private traits(i: number) { return i < 0 || i >= this.cells.length ? PASS : this.trait[this.cells[i]!]!; }
  private body(i: number) { return this.solid[this.cells[i]!] === 1; }
  private place(i: number) { return `${i % this.w} ${Math.floor(i / this.plane)} ${Math.floor(i / this.w) % this.d}`; }
  /** Notes a part. A hint is worth giving when at least a third of its points are lost. */
  private note(name: Part, value: number, text: string | undefined) {
    const kept = part(value);
    this.parts[name] = kept;
    if (text && kept < 2 / 3) this.hints.push({ part: name, text, loss: weights[name] * (1 - kept) });
  }

  /** The first building block behind each point of one side, above the ground layer. */
  private view(side: number): View {
    const { w, d, h, plane } = this, along = side % 2 ? d : w, across = side % 2 ? w : d;
    const cell = new Int32Array(along * h).fill(-1), deep = new Int16Array(along * h).fill(-1);
    for (let y = 1; y < h; y++) for (let u = 0; u < along; u++) for (let n = 0; n < across; n++) {
      const back = side === 1 || side === 2 ? across - 1 - n : n;
      const i = y * plane + (side % 2 ? u * w + back : back * w + u);
      if (!this.body(i)) continue;
      cell[y * along + u] = i;
      deep[y * along + u] = n;
      break;
    }
    return { side, length: along, cell, deep };
  }

  /** Steps in the walls, and the largest stretch of one block without any. */
  private relief(views: readonly View[]) {
    let pairs = 0, steps = 0, worst = 0, text: string | undefined;
    for (const { side, length, cell, deep } of views) {
      const seen = cell.reduce((sum, i) => sum + (i >= 0 ? 1 : 0), 0);
      const run = new Int32Array(length);
      for (let y = 1; y < this.h; y++) for (let u = 0; u + 1 < length; u++) {
        const p = y * length + u;
        if (cell[p]! < 0 || cell[p + 1]! < 0) continue;
        pairs++;
        // Glass between posts breaks a wall up too, though less than a step does.
        if (deep[p] !== deep[p + 1]) steps++;
        else if (clear.test(this.at(cell[p]!).id) !== clear.test(this.at(cell[p + 1]!).id)) steps += .5;
      }
      // For every row the widest rectangle that ends there, by the height of equal blocks above each other.
      for (let y = 1; y < this.h; y++) {
        for (let u = 0; u < length; u++) {
          const p = y * length + u, i = cell[p]!, low = p - length;
          const same = i >= 0 && !clear.test(this.at(i).id) && (this.traits(i) & OPAQUE) !== 0;
          run[u] = !same ? 0 : cell[low]! >= 0 && deep[low] === deep[p] && this.at(cell[low]!).id === this.at(i).id ? run[u]! + 1 : 1;
        }
        const open: [from: number, high: number][] = [];
        for (let u = 0; u <= length; u++) {
          const p = y * length + u, i = u < length ? cell[p]! : -1;
          const joined = u > 0 && i >= 0 && cell[p - 1]! >= 0 && deep[p] === deep[p - 1] && this.at(cell[p - 1]!).id === this.at(i).id;
          const high = u < length ? run[u]! : 0;
          let from = u;
          while (open.length && (!joined || open.at(-1)![1] > high)) {
            const [start, tall] = open.pop()!, wide = u - start, area = wide * tall;
            // A large building may keep calm stretches. Five by eight is the least that counts.
            if (Math.min(wide, tall) >= 5 && area >= 40 && area > .12 * seen && area > worst) {
              worst = area;
              text = `A bare stretch of ${this.at(cell[y * length + start]!).id.replaceAll('_', ' ')} ${wide} wide and ${tall} high on the ${sides[side]} side. Break it with a window, posts or a band`;
            }
            if (joined) from = start;
          }
          if (high && (!open.length || open.at(-1)![1] < high)) open.push([from, high]);
        }
      }
    }
    const step = pairs ? part(steps / pairs / .07) : 1;
    if (step < .4) text = 'The walls are flat. Set posts, window frames, a plinth or an entrance one block forward';
    this.note('relief', step - (worst ? .35 + part((worst - 40) / 160) * .35 : 0), text);
  }

  /** What one sees from the four sides and from above. */
  private materials(views: readonly View[]) {
    const { h, plane } = this, seen = new Map<string, number>();
    let all = 0;
    const count = (i: number) => {
      // Stairs, slabs and walls count with their full block.
      const id = this.at(i).id.replace(/^waxed_/, '').replace(/_(?:stairs|slab|wall)$/, '').replace(/_(brick|tile)$/, '_$1s');
      seen.set(id, (seen.get(id) ?? 0) + 1);
      all++;
    };
    for (const { cell } of views) for (const i of cell) if (i >= 0) count(i);
    for (let c = 0; c < plane; c++) for (let y = h - 1; y >= 0; y--) if (this.body(y * plane + c)) { count(y * plane + c); break; }
    if (!all) { this.note('materials', 0, 'Nothing but plants. Add paths, borders or a small building'); return; }
    const ranked = [...seen].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1));
    const many = ranked.filter(([, n]) => n >= .025 * all).length, [top, most] = ranked[0]!, share = most / all;
    const name = top.replaceAll('_', ' ');
    this.note('materials', part((many - 1) / 3) * (1 - part((share - .55) / .35) * .7), many < 3
      ? `Only ${many === 1 ? 'one material shows' : 'two materials show'}, most of it ${name}. Give the foot, the walls, the posts and the roof their own blocks`
      : `${percent(share)} of what one sees is ${name}. Set the edges, the foot or the roof off with another block`);
  }

  /** Corners of the plan and different heights of the roof. */
  private form() {
    const { w, d, h, plane } = this, tops = new Int16Array(plane), levels = new Map<number, number>();
    let columns = 0;
    for (let c = 0; c < plane; c++) {
      let blocks = 0;
      for (let y = 1; y < h; y++) if (this.body(y * plane + c)) { blocks++; tops[c] = y; }
      if (blocks < 2) tops[c] = 0;
      else { columns++; levels.set(tops[c]!, (levels.get(tops[c]!) ?? 0) + 1); }
    }
    const built = (x: number, z: number) => x >= 0 && z >= 0 && x < w && z < d && tops[z * w + x]! > 0 ? 1 : 0;
    let corners = 0;
    for (let z = 0; z <= d; z++) for (let x = 0; x <= w; x++) {
      const sum = built(x, z) + built(x - 1, z) + built(x, z - 1) + built(x - 1, z - 1);
      if (sum === 1 || sum === 3) corners++;
    }
    let heights = 0;
    for (const n of levels.values()) if (n >= .03 * columns) heights++;
    this.note('form', part((corners - 4) / 8) * .5 + part((heights - 1) / 4) * .5,
      'The building is a plain box. Add a wing, a porch, a bay, a tower or a second height of roof');
  }

  private windows(views: readonly View[]) {
    const area = [0, 0, 0, 0], panes = [0, 0, 0, 0];
    views.forEach(({ cell }, v) => {
      for (const i of cell) if (i >= 0) {
        const { id, row } = this.at(i);
        if (clear.test(id)) panes[v]!++;
        else if (row.shape === 'cube' || row.shape === 'column') area[v]!++;
      }
    });
    const wall = area.reduce((a, b) => a + b), glass = panes.reduce((a, b) => a + b);
    const blind = sides.filter((_, v) => !panes[v] && area[v]! >= 24 && area[v]! * 6 >= wall);
    const share = glass / Math.max(1, wall + glass);
    this.note('windows', part(share / .05) * (1 - .15 * blind.length), !glass ? 'There is no window. Put glass panes in pairs or rows at eye height on every side'
      : blind.length ? `No window on the ${blind.join(' and the ')} side` : `Glass is ${percent(share)} of the walls. Add windows or make them larger`);
  }

  /** Eaves that stand out, or a flat roof with a raised edge, seen from each side. */
  private roof(views: readonly View[]) {
    let edge = 0, kept = 0;
    for (const { side, length, cell, deep } of views) for (let u = 0; u < length; u++) {
      const wall = this.h > 2 ? deep[2 * length + u]! : -1;
      // Nothing can stand out over the edge of the plot.
      if (wall < 1) continue;
      let top = 2, out = false;
      for (let y = 3; y < this.h; y++) {
        const p = y * length + u;
        if (cell[p]! < 0) continue;
        top = y;
        out ||= cell[p - length]! < 0 || deep[p]! < deep[p - length]!;
      }
      if (top < 3) continue;
      edge++;
      const last = top * length + u, behind = cell[last]! + (side % 2 ? side === 1 ? -1 : 1 : side ? -this.w : this.w);
      if (out || deep[last] === wall && !this.body(behind)) kept++;
    }
    this.note('roof', edge < 8 ? 1 : part(kept / edge / .4),
      'The roof ends flush with the walls. Let the eaves stand out one block, or give a flat roof a raised edge');
  }

  /** The layer of the highest building block in each column. */
  private covers() {
    const cover = new Int16Array(this.plane).fill(-1);
    for (let i = 0; i < this.cells.length; i++) if (this.body(i)) cover[i % this.plane] = Math.floor(i / this.plane);
    return cover;
  }

  /** Places to stand under a roof, one group for each floor and room. */
  private rooms() {
    const { w, d, h, plane } = this, total = this.cells.length;
    const cover = this.covers();
    const stand = (i: number) => i >= plane && i < total && (this.traits(i) & PASS) !== 0 && this.at(i).needs !== DOOR
      && (this.traits(i + plane) & PASS) !== 0 && (this.traits(i - plane) & TOP) !== 0;
    const seen = new Uint8Array(total), queue = new Int32Array(plane);
    let cells = 0, kept = 0, bare = 0, text: string | undefined;
    for (let start = plane; start < total; start++) {
      const y = Math.floor(start / plane), covered = (i: number) => cover[i % plane]! > y + 1;
      if (seen[start] || !stand(start) || !covered(start)) continue;
      let tail = 0, outside = 0, things = 0;
      const met = new Set<number>();
      seen[start] = 1;
      queue[tail++] = start;
      for (let head = 0; head < tail; head++) {
        const i = queue[head]!, x = i % w, z = Math.floor(i / w) % d;
        if (this.cells[i]! > 1 && useful.test(this.at(i).id)) things++;
        for (let f = 0; f < 4; f++) {
          const u = x + stepX[f]!, t = z + stepZ[f]!;
          if (u < 0 || t < 0 || u >= w || t >= d) { outside++; continue; }
          const n = i + stepX[f]! + stepZ[f]! * w;
          if (stand(n)) {
            if (!covered(n)) outside++;
            else if (!seen[n]) { seen[n] = 1; queue[tail++] = n; }
          } else if (!met.has(n)) {
            met.add(n);
            const { id, row, traits } = this.at(n);
            // A stair, slab or fence on the floor is a seat, a table or a rail.
            if (useful.test(id) || y + 1 < h && useful.test(this.at(n + plane).id)) things++;
            else if ((traits & HALF || row.shape === 'fence' || row.shape === 'wall') && this.traits(n + plane) & PASS) things += .5;
          }
        }
      }
      // Porches, passages and covered walks are open to the sky at many places.
      if (tail < 16 || outside > 8 || outside * 4 > tail) continue;
      const wanted = Math.min(12, Math.max(2, tail / 25)), full = part(things / wanted);
      cells += tail;
      kept += tail * full;
      if (full < .5 && tail > bare) {
        bare = tail;
        text = `The room at ${this.place(start)} (${tail} floor cells) is almost empty. Give it a purpose: beds, shelves, a table, barrels along the wall`;
      }
    }
    this.note('rooms', cells ? kept / cells : 1, text);
  }

  /** Where something could spawn at night: full floors and flat roofs of the building without block light. */
  private light() {
    const { w, d, plane } = this, total = this.cells.length, glow = new Uint8Array(total);
    const rings: number[][] = Array.from({ length: 16 }, () => []);
    let lights = 0;
    for (let i = 0; i < total; i++) {
      const light = this.cells[i]! > 1 ? this.at(i).light : 0;
      if (light < 5) continue;
      glow[i] = light;
      rings[light]!.push(i);
      // Lights side by side are one lamp.
      if (![1, w, plane].some(step => i >= step && this.at(i - step).light >= 5)) lights++;
    }
    for (let level = 15; level > 1; level--) for (const i of rings[level]!) {
      if (glow[i] !== level) continue;
      const x = i % w, z = Math.floor(i / w) % d;
      for (const n of [x > 0 ? i - 1 : -1, x < w - 1 ? i + 1 : -1, z > 0 ? i - w : -1, z < d - 1 ? i + w : -1, i - plane, i + plane]) {
        if (n < 0 || n >= total || this.traits(n) & OPAQUE || glow[n]! >= level - 1) continue;
        glow[n] = level - 1;
        rings[level - 1]!.push(n);
      }
    }
    let floor = 0, unlit = 0, largest = 0, at = 0;
    const seen = new Uint8Array(total), queue = new Int32Array(plane), cover = this.covers();
    for (let i = plane; i < total; i++) {
      if (!this.floor(i)) continue;
      floor++;
      if (glow[i] || seen[i]) continue;
      let tail = 0;
      seen[i] = 1;
      queue[tail++] = i;
      for (let head = 0; head < tail; head++) {
        const c = queue[head]!, x = c % w, z = Math.floor(c / w) % d;
        for (let f = 0; f < 4; f++) {
          const u = x + stepX[f]!, t = z + stepZ[f]!, n = c + stepX[f]! + stepZ[f]! * w;
          if (u >= 0 && t >= 0 && u < w && t < d && !seen[n] && !glow[n] && this.floor(n)) { seen[n] = 1; queue[tail++] = n; }
        }
      }
      // A narrow ledge of a spire or dome stays as it is. A lantern there would look odd.
      if (tail < 6 && cover[i % plane]! < Math.floor(i / plane)) continue;
      unlit += tail;
      if (tail > largest) { largest = tail; at = queue[tail >> 1]!; }
    }
    const share = floor ? 1 - unlit / floor : 1, clutter = lights > 8 ? part((lights * 25 / Math.max(1, floor) - 1) / 2) : 0;
    this.note('light', part((share - .5) / .45) - .4 * clutter, share < .95
      ? `${percent(1 - share)} of the floors and flat roofs lie in the dark, the largest patch around ${this.place(at)}. One lantern reaches 14 steps`
      : 'More lights than needed. One for every 8 to 12 steps, in pairs or in a line, looks calmer');
  }
  /** A whole block of the building with room for a body on it. */
  private floor(i: number) {
    const below = i - this.plane;
    return below >= 0 && this.cells[below]! > 1 && (this.traits(i) & PASS) !== 0 && (this.traits(i + this.plane) & PASS) !== 0
      && (this.traits(below) & (TOP | OPAQUE)) === (TOP | OPAQUE);
  }

  private access(joined: boolean) {
    const door = this.review.palette.some(text => /_(?:door|fence_gate)(?:\[|$)/.test(text));
    const lost = this.review.advice.filter(a => a.code === 'storey').length;
    // The review itself names storeys nobody can reach.
    this.note('access', (door || joined ? 1 : .5) - .35 * lost, door || joined ? undefined : 'There is no door, only an open way in');
  }
}

/**
 * Judges a drawing that passed its review. `open` as for the review: no rooms expected. `joined`: a part of a larger
 * place, whose ways to its neighbours stay without doors.
 */
export function gradeDrawing(review: ReviewedDrawing, { open = false, joined = false }: { open?: boolean; joined?: boolean } = {}): Grade {
  if (review.issues.length || !review.blocks) return { score: 0, parts: {}, hints: [] };
  const look = new Look(review);
  look.run(open, joined);
  const judged = open ? openParts : Object.keys(weights) as Part[];
  const full = judged.reduce((sum, name) => sum + weights[name], 0);
  const points = judged.reduce((sum, name) => sum + weights[name] * (look.parts[name] ?? 1), 0);
  return { score: Math.round(100 * points / full), parts: look.parts,
    hints: look.hints.sort((a, b) => b.loss - a.loss).slice(0, maxHints).map(({ part: name, text }) => ({ part: name, text })) };
}
