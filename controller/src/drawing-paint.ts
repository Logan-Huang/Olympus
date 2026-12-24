// Turns the operations of a drawing into cells. All work was counted before by the compiler.
import { BED, DOOR, TALL, stepX, stepZ, type States } from './drawing-blocks.ts';
import type { Op, Paint, Program } from './drawing-strokes.ts';

/** Quarter turns and mirror of a copy as a whole-number matrix, plus its place in the plot. */
type Frame = {
  readonly xx: number; readonly xz: number; readonly zx: number; readonly zz: number;
  readonly tx: number; readonly ty: number; readonly tz: number; readonly code: number;
};
const quarterX = [1, 0, -1, 0], quarterZ = [0, 1, 0, -1];

function frame(code: number, tx: number, ty: number, tz: number): Frame {
  const quarter = code & 3, flip = code > 3 ? -1 : 1;
  // One clockwise turn takes x z to -z x.
  const cos = quarterX[quarter]!, sin = quarterZ[quarter]!;
  return { xx: flip * cos, xz: flip * -sin || 0, zx: sin, zz: cos, tx, ty, tz, code };
}
/** The turn that does `inner` first and `outer` after it. */
export const joined = (outer: number, inner: number) =>
  ((inner > 3 ? -(outer & 3) : outer & 3) + (inner & 3) & 3) + ((outer ^ inner) & 4);

const moved = (f: Frame, x: number, y: number, z: number): Frame =>
  ({ ...f, tx: f.tx + f.xx * x + f.xz * z, ty: f.ty + y, tz: f.tz + f.zx * x + f.zz * z });

/** A fixed scatter over the plot, the same in every language with 32 bit whole numbers. */
export function scatter(x: number, y: number, z: number, count: number) {
  let h = Math.imul(x, 73856093) ^ Math.imul(y, 19349663) ^ Math.imul(z, 83492791);
  h = Math.imul(h ^ h >>> 13, 1540483477);
  return ((h ^ h >>> 15) >>> 0) % count;
}

/** Whether a cell counted in half steps from the middle lies in the ellipse w by d. */
const round = (a: number, b: number, w: number, d: number) => a * a * d * d + b * b * w * w <= w * w * d * d;

export class Painter {
  readonly cells: Uint16Array;
  /** Cells asked for and cells beyond the plot, for each stroke from 1. */
  readonly asked: Float64Array;
  readonly lost: Float64Array;
  private readonly plane: number;
  private f: Frame = frame(0, 0, 0, 0);
  private stroke = 0;
  readonly width: number;
  readonly depth: number;
  readonly height: number;
  private readonly states: States;
  private readonly varied = new Map<string, Paint>();
  private readonly paints = new Map<Paint, number>();

  constructor(width: number, depth: number, height: number, states: States, strokes: number) {
    this.width = width;
    this.depth = depth;
    this.height = height;
    this.states = states;
    this.plane = width * depth;
    this.cells = new Uint16Array(this.plane * height);
    this.asked = new Float64Array(strokes + 1);
    this.lost = new Float64Array(strokes + 1);
  }

  run(program: Program) {
    for (const op of program.ops) {
      this.stroke = op.stroke;
      if (op.word === 'mirror') this.mirror(op);
      else this.copies(op, frame(0, 0, 0, 0), 0);
    }
  }

  /** At most three rows deep, so the depth is bounded by the grammar. */
  private copies(op: Op, f: Frame, row: number) {
    const step = op.rows[row];
    if (!step) { this.once(op, f); return; }
    for (let i = 0; i <= step[0]; i++) this.copies(op, moved(f, i * step[1], i * step[2], i * step[3]), row + 1);
  }

  private once(op: Op, f: Frame) {
    if (!op.part) { this.f = f; this.shape(op); return; }
    // Turn the box of the part, then move its low corner to the place named.
    const turn = frame(op.code, 0, 0, 0), part = op.part;
    const x = op.box[0] - Math.min(0, turn.xx * (part.width - 1)) - Math.min(0, turn.xz * (part.depth - 1));
    const z = op.box[2] - Math.min(0, turn.zx * (part.width - 1)) - Math.min(0, turn.zz * (part.depth - 1));
    const at = moved(f, x, op.box[1], z);
    const inner = frame(joined(f.code, op.code), at.tx, at.ty, at.tz);
    // Parts only name earlier parts, at most four levels deep.
    for (const child of part.ops) this.copies(child, inner, 0);
  }

  /** Write one cell in the coordinates of the current copy. */
  private set(x: number, y: number, z: number, paint: Paint, empty = false, free = false) {
    const f = this.f;
    const u = f.xx * x + f.xz * z + f.tx, v = y + f.ty, t = f.zx * x + f.zz * z + f.tz;
    if (!free) this.asked[this.stroke]!++;
    if (u < 0 || v < 0 || t < 0 || u >= this.width || t >= this.depth || v >= this.height) {
      if (!free) this.lost[this.stroke]!++;
      return;
    }
    const cell = v * this.plane + t * this.width + u;
    if (empty && this.cells[cell]! > 1) return;
    const picks = paint.picks;
    const pick = picks.length === 1 ? picks[0]!
      : picks[paint.checker ? (u + v + t) % picks.length : scatter(u, v, t, picks.length)]!;
    this.cells[cell] = pick < 2 ? pick : this.states.turned(pick, f.code);
  }

  private paint(paint: Paint, key: string, vary: (state: number) => number): Paint {
    let id = this.paints.get(paint);
    if (id === undefined) this.paints.set(paint, id = this.paints.size);
    const name = id + key;
    let known = this.varied.get(name);
    if (!known) this.varied.set(name, known = { picks: paint.picks.map(vary), checker: paint.checker });
    return known;
  }
  /** Fill in a property the block has and the drawing left open. */
  private given(paint: Paint, key: string, value: string) {
    return this.paint(paint, '?' + key + '=' + value, s =>
      s > 1 && Object.hasOwn(this.states.at(s).row.props, key) && this.states.value(s, key) === undefined
        ? this.states.with(s, key, value) : s);
  }
  private forced(paint: Paint, shape: string, props: readonly (readonly [string, string])[]) {
    return this.paint(paint, '!' + props.map(p => p.join('=')).join(), s => s > 1 && this.states.at(s).row.shape === shape
      ? props.reduce((state, [key, value]) => this.states.with(state, key, value), s) : s);
  }
  private stairs(paint: Paint, heading: number, top: boolean) {
    return this.forced(paint, 'stairs', [['facing', facingNames[heading]!], ['half', top ? 'top' : 'bottom']]);
  }
  private slab(paint: Paint, top: boolean) { return this.forced(paint, 'slab', [['type', top ? 'top' : 'bottom']]); }
  private kind(paint: Paint) { return this.states.at(paint.picks[0]!).row.shape; }

  private shape(op: Op) {
    const [x, y, z, X, Y, Z] = op.box, w = X - x + 1, h = Y - y + 1, d = Z - z + 1, paint = op.paint!;
    switch (op.word) {
      case '': this.solid(op); return;
      case 'walls': case 'hollow': case 'crenels':
        for (let j = y; j <= Y; j++) for (let k = z; k <= Z; k++) {
          const lid = op.word === 'hollow' && (j === y || j === Y), side = k === z || k === Z;
          for (let i = x; i <= X; i += lid || side || i === X ? 1 : X - x) {
            if (op.word === 'crenels' && (Math.min(i - x, X - i) % 2 || Math.min(k - z, Z - k) % 2)) continue;
            this.set(i, j, k, paint);
          }
        }
        return;
      case 'floor': case 'ceiling':
        for (let k = z; k <= Z; k++) for (let i = x; i <= X; i++) this.set(i, op.word === 'floor' ? y : Y, k, paint);
        return;
      case 'frame': this.frame(op); return;
      case 'line': this.line(op); return;
      case 'cylinder': case 'tube': case 'cone': case 'dome': case 'sphere': case 'ball': this.round(op, x, y, z, w, h, d); return;
      case 'arch': case 'vault': this.arch(op, x, y, z, w, h, d); return;
      case 'stairs_up': this.flight(op, w, h, d); return;
      case 'spiral': this.spiral(op, h); return;
      default: this.roof(op);
    }
  }

  private solid(op: Op) {
    const [x, y, z, X, Y, Z] = op.box, paint = op.paint!;
    const first = this.states.at(paint.picks[0]!);
    if (paint.picks.length === 1 && (first.needs === DOOR || first.needs === TALL)) {
      const low = this.forcedAll(paint, 'half', 'lower'), high = this.forcedAll(paint, 'half', 'upper');
      for (let k = z; k <= Z; k++) for (let i = x; i <= X; i++) { this.set(i, y, k, low); this.set(i, y + 1, k, high, false, true); }
      return;
    }
    if (paint.picks.length === 1 && first.needs === BED) {
      const given = this.states.heading(paint.picks[0]!);
      const heading = given >= 0 ? given : X - x === 1 && Z === z ? 1 : Z - z === 1 && X === x ? 2 : -1;
      const beds = heading < 0 ? paint : this.forced(paint, 'bed', [['facing', facingNames[heading]!]]);
      const foot = this.forcedAll(beds, 'part', 'foot'), head = this.forcedAll(beds, 'part', 'head');
      // Beds lie in pairs along their heading. The foot is behind.
      const dx = stepX[heading] ?? 0, dz = stepZ[heading] ?? 0;
      const w = X - x + 1, d = Z - z + 1;
      for (let j = y; j <= Y; j++) for (let k = 0; k < d; k++) for (let i = 0; i < w; i++) {
        const along = dx ? dx > 0 ? i : w - 1 - i : dz ? dz > 0 ? k : d - 1 - k : 0;
        const length = dx ? w : dz ? d : 1;
        if (along % 2 || along === length - 1 && length > 1) continue;
        this.set(x + i, j, z + k, foot);
        if (heading >= 0) this.set(x + i + dx, j, z + k + dz, head, false, length === 1);
      }
      return;
    }
    for (let j = y; j <= Y; j++) for (let k = z; k <= Z; k++) for (let i = x; i <= X; i++) this.set(i, j, k, paint);
  }
  private forcedAll(paint: Paint, key: string, value: string) {
    return this.paint(paint, '!' + key + '=' + value, s => this.states.with(s, key, value));
  }

  private frame(op: Op) {
    const [x, y, z, X, Y, Z] = op.box;
    const along = this.given(op.paint!, 'axis', 'x'), across = this.given(op.paint!, 'axis', 'z');
    const up = this.given(op.paint!, 'axis', 'y');
    for (const j of ends(y, Y)) {
      for (const k of ends(z, Z)) for (let i = x; i <= X; i++) this.set(i, j, k, along);
      for (const i of ends(x, X)) for (let k = z; k <= Z; k++) this.set(i, j, k, across);
    }
    // Posts last, so the corners stand upright.
    for (const k of ends(z, Z)) for (const i of ends(x, X)) for (let j = y; j <= Y; j++) this.set(i, j, k, up);
  }

  /** Steps along one axis at a time, always the one that lags behind most. */
  private line(op: Op) {
    const [x, y, z, X, Y, Z] = op.box;
    const w = Math.abs(X - x), h = Math.abs(Y - y), d = Math.abs(Z - z);
    const paint = this.given(op.paint!, 'axis', h >= w && h >= d ? 'y' : w >= d ? 'x' : 'z');
    let i = 0, j = 0, k = 0;
    this.set(x, y, z, paint);
    while (i < w || j < h || k < d) {
      // Compare (2i+1)/w, (2j+1)/h and (2k+1)/d without fractions. A finished axis never wins.
      const a = i < w ? (2 * i + 1) * (h || 1) * (d || 1) : Infinity;
      const b = j < h ? (2 * j + 1) * (w || 1) * (d || 1) : Infinity;
      const c = k < d ? (2 * k + 1) * (w || 1) * (h || 1) : Infinity;
      if (a <= b && a <= c) i++; else if (c <= b) k++; else j++;
      this.set(x + (X < x ? -i : i), y + (Y < y ? -j : j), z + (Z < z ? -k : k), paint);
    }
  }

  private round(op: Op, x: number, y: number, z: number, w: number, h: number, d: number) {
    const paint = op.paint!, word = op.word;
    // Half steps from the middle, so even and odd sizes are both symmetric.
    const inside = (a: number, b: number, t: number) => {
      if (t < 0 || t >= h) return false;
      if (word === 'cylinder' || word === 'tube') return round(a, b, w, d);
      if (word === 'cone') {
        return Math.abs(a) < 2 && Math.abs(b) < 2
          || (a * a * d * d + b * b * w * w) * h * h <= w * w * d * d * (h - t) * (h - t);
      }
      const tall = word === 'dome' ? 2 * h - 1 : h, c = word === 'dome' ? 2 * t : 2 * t - (h - 1);
      return (a * a * d * d + b * b * w * w) * tall * tall + c * c * w * w * d * d <= w * w * d * d * tall * tall;
    };
    const solid = (a: number, b: number, t: number) => inside(a, b, t) && inside(a - 2, b, t) && inside(a + 2, b, t)
      && inside(a, b - 2, t) && inside(a, b + 2, t);
    for (let t = 0; t < h; t++) for (let k = 0; k < d; k++) for (let i = 0; i < w; i++) {
      const a = 2 * i - (w - 1), b = 2 * k - (d - 1);
      if (!inside(a, b, t)) continue;
      // A shell keeps the cells beside the next layer too, so its layers share faces.
      if (word === 'tube' && solid(a, b, t)) continue;
      if ((word === 'cone' || word === 'dome') && solid(a, b, t + 1)) continue;
      if (word === 'sphere' && solid(a, b, t + 1) && solid(a, b, t - 1)) continue;
      this.set(x + i, y + t, z + k, this.inward(paint, a * d, b * w));
    }
  }
  /** Stairs without a heading rise towards the middle. */
  private inward(paint: Paint, a: number, b: number) {
    if (this.kind(paint) !== 'stairs' || !a && !b) return paint;
    return this.given(paint, 'facing', facingNames[Math.abs(a) >= Math.abs(b) ? a < 0 ? 1 : 3 : b < 0 ? 2 : 0]!);
  }

  private arch(op: Op, x: number, y: number, z: number, w: number, h: number, d: number) {
    const span = op.dir ? w : d, length = op.dir ? d : w, tall = 2 * h - 1;
    const inside = (b: number, t: number) => t < h && b * b * tall * tall + 4 * t * t * span * span <= span * span * tall * tall;
    for (let t = 0; t < h; t++) for (let k = 0; k < span; k++) {
      const b = 2 * k - (span - 1);
      if (!inside(b, t)) continue;
      if (op.word === 'vault' && inside(b, t + 1) && inside(b - 2, t + 1) && inside(b + 2, t + 1)) continue;
      const paint = this.inward(op.paint!, op.dir ? b : 0, op.dir ? 0 : b);
      for (let i = 0; i < length; i++) this.set(op.dir ? x + k : x + i, y + t, op.dir ? z + i : z + k, paint);
    }
  }

  private flight(op: Op, w: number, h: number, d: number) {
    const [x, y, z, X, , Z] = op.box, dx = stepX[op.dir]!, dz = stepZ[op.dir]!;
    const steps = Math.min(h, dx ? w : d), across = dx ? d : w;
    const tread = this.stairs(op.paint!, op.dir, false), below = this.stairs(op.paint!, op.dir + 2 & 3, true);
    for (let s = 0; s < steps; s++) for (let a = 0; a < across; a++) {
      const i = dx ? dx > 0 ? x + s : X - s : x + a, k = dz ? dz > 0 ? z + s : Z - s : z + a;
      if (s) this.set(i, y + s - 1, k, below, true, true);
      this.set(i, y + s, k, tread);
      for (let up = 1; up <= 3; up++) this.set(i, y + s + up, k, clear, false, true);
    }
  }

  private spiral(op: Op, h: number) {
    const [x, y, z] = op.box, low = this.slab(op.paint!, false), high = this.slab(op.paint!, true);
    for (let t = 0; t < h; t++) {
      for (let s = 0; s < 8; s++) {
        const step = s - 2 * t & 7;
        this.set(x + ringX[s]!, y + t, z + ringZ[s]!, step === 0 ? low : step === 1 ? high : clear);
      }
      this.set(x + 1, y + t, z + 1, op.ridge!);
    }
  }

  /**
   * Every roof is a surface over its outline. `rise` tells how far a column lies from the eaves in
   * whole or half steps, `heading` which way it climbs. The rest is the same for all of them.
   */
  private roof(op: Op) {
    const o = op.over, x = op.box[0] - o, z = op.box[2] - o, y = op.box[1], Y = op.box[4];
    const w = op.box[3] - op.box[0] + 1 + 2 * o, d = op.box[5] - op.box[2] + 1 + 2 * o;
    const stairs = op.paint!, ridge = op.ridge!, half = this.kind(stairs) === 'slab';
    const alongX = op.dir === 0, span = alongX ? d : w;
    // A gambrel is steep on the outer half of each side and flat above.
    const knee = op.word === 'gambrel' ? Math.max(o + 1, Math.ceil(Math.ceil(span / 2) / 2)) : Infinity;
    const inset = (i: number, k: number) => {
      switch (op.word) {
        case 'shed': return op.dir === 1 ? i : op.dir === 3 ? w - 1 - i : op.dir === 2 ? k : d - 1 - k;
        case 'hip': return Math.min(i, w - 1 - i, k, d - 1 - k);
        default: return alongX ? Math.min(k, d - 1 - k) : Math.min(i, w - 1 - i);
      }
    };
    const heading = (i: number, k: number) => {
      if (op.word === 'shed') return op.dir;
      const side = Math.min(k, d - 1 - k), end = Math.min(i, w - 1 - i);
      if (op.word === 'hip' ? side <= end : alongX) return k <= d - 1 - k ? 2 : 0;
      return i <= w - 1 - i ? 1 : 3;
    };
    const middle = op.word === 'shed' ? -1 : op.word === 'hip' ? Math.min(w, d) % 2 ? (Math.min(w, d) - 1) / 2 : -1
      : span % 2 ? (span - 1) / 2 : -1;
    // Height in half blocks above y, even for a whole block or a lower slab.
    const rise = (n: number) => half ? n - o : n < knee ? 2 * (n - o) : 2 * (knee - o) + n - knee;
    const level = (n: number) => y + Math.floor(rise(n) / 2);
    const flat = this.slab(ridge, false);
    for (let k = 0; k < d; k++) for (let i = 0; i < w; i++) {
      const n = inset(i, k), at = level(n);
      if (at > Y) this.set(x + i, Y, z + k, flat);
      else if (n === middle && !half && n < knee) this.set(x + i, at, z + k, this.crest(flat, op, alongX, w, d));
      else if (half) this.set(x + i, at, z + k, this.slab(stairs, (rise(n) & 1) === 1));
      else if (n >= knee) this.set(x + i, at, z + k, this.slab(ridge, (rise(n) & 1) === 1));
      else this.set(x + i, at, z + k, this.stairs(stairs, heading(i, k), false));
    }
    if (op.wall) this.gables(op, x, z, w, d, (i, k) => Math.min(level(inset(i, k)) - 1, Y));
    // Each course that lies higher than the one before rests on a turned piece beside that one.
    for (let k = 0; k < d; k++) for (let i = 0; i < w; i++) {
      const n = inset(i, k), at = level(n);
      if (!n || at > Y || level(n - 1) === at) continue;
      const under = half ? this.slab(stairs, true) : n >= knee ? this.slab(ridge, true) : this.stairs(stairs, heading(i, k) + 2 & 3, true);
      this.set(x + i, at - 1, z + k, under, true, true);
    }
  }
  private crest(ridge: Paint, op: Op, alongX: boolean, w: number, d: number) {
    return this.given(ridge, 'axis', (op.word === 'hip' ? w >= d : alongX) ? 'x' : 'z');
  }

  private gables(op: Op, x: number, z: number, w: number, d: number, below: (i: number, k: number) => number) {
    const o = op.over, y = op.box[1], wall = op.wall!;
    const column = (i: number, k: number) => {
      const top = below(i, k);
      for (let j = y; j <= top; j++) this.set(x + i, j, z + k, wall, true);
    };
    const shed = op.word === 'shed';
    // The two planes across the ridge, for a shed also the high side.
    const endsX = shed ? op.dir % 2 === 0 : op.dir === 0;
    if (endsX) for (let k = o; k < d - o; k++) { column(o, k); if (w - 1 - o > o) column(w - 1 - o, k); }
    else for (let i = o; i < w - o; i++) { column(i, o); if (d - 1 - o > o) column(i, d - 1 - o); }
    if (!shed) return;
    if (endsX) for (let i = o; i < w - o; i++) column(i, op.dir === 0 ? o : d - 1 - o);
    else for (let k = o; k < d - o; k++) column(op.dir === 3 ? o : w - 1 - o, k);
  }

  private mirror(op: Op) {
    const from = Math.min(op.box[0], op.box[3]), to = Math.max(op.box[0], op.box[3]), code = op.dir ? 6 : 4;
    for (let v = 0; v < this.height; v++) for (let a = from, b = to; a < b; a++, b--) {
      for (let c = 0; c < (op.dir ? this.width : this.depth); c++) {
        const source = v * this.plane + (op.dir ? a * this.width + c : c * this.width + a);
        const target = v * this.plane + (op.dir ? b * this.width + c : c * this.width + b);
        this.cells[target] = this.states.turned(this.cells[source]!, code);
      }
    }
  }
}

const facingNames = ['north', 'east', 'south', 'west'];
const clear: Paint = { picks: [1], checker: false };
const ringX = [0, 1, 2, 2, 2, 1, 0, 0], ringZ = [0, 0, 0, 1, 2, 2, 2, 1];
const ends = (low: number, high: number) => low === high ? [low] : [low, high];
