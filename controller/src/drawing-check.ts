// Finishes a painted drawing and reviews it: orientation, holders, support, ways in, storeys and light.
// Every pass visits each cell a fixed number of times.
import {
  BED, BRACKET, CARPET, CEILING, CLIMB, DOOR, FACE, FALL, FLOOR, FRONT, GATE, HALF, HATCH, HINGED, HOLD, LADDER, LANTERN, LEAFY, LOW, OPAQUE,
  PASS, PLANT, POST, SIDE, TALL, TOP, TORCH, UNDER, UP, WALL, facings, grows, rows, soilFor, stepX, stepZ, type States,
} from './drawing-blocks.ts';
import type { AdviceCode, Box, Cell3, Issue, IssueCode, Limits, NoteCode, Remark } from './drawing-strokes.ts';

export type Storey = { readonly y: number; readonly floor: number; readonly reached: number };
export type CheckOptions = {
  readonly allowed?: ReadonlySet<string> | undefined;
  /** No rooms expected: a wall, road, bridge or garden. */
  readonly open?: boolean | undefined;
  /** Boxes that must stay free and join the inside. */
  readonly doorways?: readonly Box[] | undefined;
  /** Loose pieces up to this many blocks are taken out instead of refused. */
  readonly forgive?: number | undefined;
};

const maxIssues = 8, maxNotes = 24, maxAdvice = 8, maxDark = 4;
export const maxDoorways = 16;

export class Review {
  readonly issues: Issue[] = [];
  readonly notes: Remark<NoteCode>[] = [];
  readonly advice: Remark<AdviceCode>[] = [];
  /** Flat roofs and terraces where monsters appear, each with a cell for a torch. */
  readonly night: Remark<AdviceCode>[] = [];
  readonly storeys: Storey[] = [];
  blocks = 0;
  /** Layers in use. */
  height = 0;
  private readonly cells: Uint16Array;
  private readonly w: number;
  private readonly d: number;
  private readonly h: number;
  private readonly plane: number;
  private readonly states: States;
  private readonly limits: Limits;
  private readonly options: CheckOptions;
  private readonly faults = new Map<string, { code: IssueCode; text: string; count: number; at: number }>();
  private readonly flagged = new Set<number>();
  private readonly tally = new Map<string, { code: NoteCode; id: string; count: number; at: number }>();

  constructor(cells: Uint16Array, width: number, depth: number, states: States, limits: Limits, options: CheckOptions) {
    this.cells = cells;
    this.w = width;
    this.d = depth;
    this.plane = width * depth;
    this.h = cells.length / this.plane;
    this.states = states;
    this.limits = limits;
    this.options = options;
  }

  run() {
    this.settle();
    this.buried();
    this.count();
    if (!this.blocks) { this.issue('empty', 'the drawing holds no block'); return; }
    if (this.blocks > this.limits.blocks) {
      this.issue('budget', this.blocks + ' blocks, at most ' + this.limits.blocks);
      return;
    }
    this.gravity();
    this.floating();
    this.count();
    this.walk();
    this.lids();
    for (const { code, id, count, at } of this.tally.values()) {
      if (this.notes.length >= maxNotes) break;
      this.notes.push({ code, text: id + ' at ' + this.place(at) + ' ' + noteText[code] + (count > 1 ? ' (' + count + ' in all)' : ''),
        at: this.cell(at) });
    }
  }

  private cell(i: number): Cell3 {
    return { x: i % this.w, y: Math.floor(i / this.plane), z: Math.floor(i / this.w) % this.d };
  }
  private place(i: number) { const c = this.cell(i); return c.x + ' ' + c.y + ' ' + c.z; }
  private issue(code: IssueCode, text: string, at?: number) {
    if (this.issues.length < maxIssues) this.issues.push(at === undefined ? { code, text } : { code, text, at: this.cell(at) });
  }
  private advise(code: AdviceCode, text: string, at: number) {
    if (this.advice.length < maxAdvice) this.advice.push({ code, text, at: this.cell(at) });
  }
  private note(code: NoteCode, id: string, at: number) {
    const known = this.tally.get(code + id);
    if (known) known.count++;
    else this.tally.set(code + id, { code, id, count: 1, at });
  }

  /** The neighbour in a heading, or -1 beyond the plot. */
  private beside(i: number, heading: number) {
    const x = i % this.w + stepX[heading]!, z = Math.floor(i / this.w) % this.d + stepZ[heading]!;
    return x < 0 || z < 0 || x >= this.w || z >= this.d ? -1 : i + stepX[heading]! + stepZ[heading]! * this.w;
  }
  private traits(i: number) { return i < 0 || i >= this.cells.length ? PASS : this.states.at(this.cells[i]!).traits; }
  /** Untouched cells of layer 0 are the ground of the site. So is everything below. */
  private ground(i: number) { return i < 0 || i < this.plane && this.cells[i] === 0; }
  /** What stands below: the traits of a block, or a sturdy floor for the ground. */
  private under(i: number) { return this.ground(i - this.plane) ? TOP | HOLD | UP | POST : this.traits(i - this.plane); }
  private filled(i: number) { return i >= 0 && i < this.cells.length && this.cells[i]! > 1; }
  private solid(i: number) { return this.filled(i) && !(this.traits(i) & PASS); }

  // ---- Finishing touches ----

  private settle() {
    const { cells, states, plane } = this;
    for (let i = 0; i < cells.length; i++) {
      const v = cells[i]!;
      if (v < 2) continue;
      const s = states.at(v);
      switch (s.needs) {
        case DOOR: this.door(i, v); break;
        case TALL: this.tall(i, v); break;
        case BED: this.bed(i, v); break;
        case TORCH: this.torch(i, v); break;
        case LADDER: case WALL: this.mounted(i, v); break;
        case BRACKET: this.bracket(i, v); break;
        case LANTERN: this.lantern(i, v); break;
        case CARPET: if (!(this.under(i) & HOLD)) this.drop(i, s.id); break;
        case FLOOR: if (!(this.under(i) & (UP | (s.row.shape === 'other' ? POST : 0)))) this.drop(i, s.id); break;
        case PLANT: this.plant(i, s.id); break;
        case CEILING: if (!(this.traits(i + plane) & UNDER)) this.drop(i, s.id); break;
        case FACE: this.face(i, v); break;
        case FRONT: this.front(i, v); break;
        case GATE: this.gate(i, v); break;
        case HINGED: this.hinged(i, v); break;
        default:
      }
    }
    for (const f of this.faults.values()) this.issue(f.code, f.text + (f.count > 1 ? ' (' + f.count + ' in all)' : ''), f.at);
  }
  private drop(i: number, id: string) { this.cells[i] = 1; this.note('dropped', id, i); }
  /** A door, bed or ladder that cannot stay where it was drawn. One reason for each kind and block. */
  private broken(code: 'half' | 'support', id: string, what: string, i: number) {
    this.flagged.add(i);
    const known = this.faults.get(code + id);
    if (known) known.count++;
    else this.faults.set(code + id, { code, text: id + ' ' + what + ' at ' + this.place(i), count: 1, at: i });
  }

  /** The heading of the first sturdy side, or -1. */
  private side(i: number, first = -1) {
    if (first >= 0) { const n = this.beside(i, first); if (n >= 0 && this.traits(n) & SIDE) return first; }
    for (let f = 0; f < 4; f++) { const n = this.beside(i, f); if (n >= 0 && this.traits(n) & SIDE) return f; }
    return -1;
  }

  private door(i: number, v: number) {
    const { cells, states, plane } = this, s = states.at(v), below = i - plane;
    if (states.value(v, 'half') !== 'lower') {
      if (!(this.filled(below) && states.at(cells[below]!).id === s.id && states.value(cells[below]!, 'half') === 'lower'))
        this.drop(i, s.id);
      return;
    }
    const above = i + plane;
    if (!this.filled(above) || states.at(cells[above]!).id !== s.id || states.value(cells[above]!, 'half') !== 'upper') {
      this.broken('half', s.id, 'without its upper half', i);
      return;
    }
    if (!(this.under(i) & UP)) this.broken('support', s.id, 'without a floor', i);
    let heading = states.heading(v), next = v;
    if (heading < 0) {
      const at = this.cell(i);
      // A door closes the gap between the two walls beside it and opens inwards from the nearer edge.
      const wall = (f: number) => { const n = this.beside(i, f); return n >= 0 && (this.solid(n) || states.at(cells[n]!).needs === DOOR) ? 1 : 0; };
      heading = wall(1) + wall(3) >= wall(0) + wall(2) ? 2 * at.z < this.d - 1 ? 2 : 0 : 2 * at.x < this.w - 1 ? 1 : 3;
      next = states.with(next, 'facing', facings[heading]!);
    }
    if (states.value(v, 'hinge') === undefined) {
      // Two doors side by side open away from each other.
      const twin = (f: number) => { const n = this.beside(i, f); return n >= 0 && states.at(cells[n]!).id === s.id; };
      const left = twin(heading + 3 & 3), right = twin(heading + 1 & 3);
      if (left !== right) next = states.with(next, 'hinge', left ? 'right' : 'left');
    }
    if (next !== v) { cells[i] = next; cells[above] = states.with(next, 'half', 'upper'); }
  }

  private tall(i: number, v: number) {
    const { cells, states, plane } = this, s = states.at(v), below = i - plane, above = i + plane;
    if (states.value(v, 'half') !== 'lower') {
      if (!(this.filled(below) && states.at(cells[below]!).id === s.id && states.value(cells[below]!, 'half') === 'lower'))
        this.drop(i, s.id);
      return;
    }
    if (!this.filled(above) || states.at(cells[above]!).id !== s.id || states.value(cells[above]!, 'half') !== 'upper')
      this.drop(i, s.id);
    else this.plant(i, s.id);
  }

  private plant(i: number, id: string) {
    if (i < this.plane) return;
    const below = i - this.plane;
    if (this.ground(below)) {
      const soil = soilFor(id), item = rows.get(soil)!.item;
      const known = this.options.allowed;
      if (known && !known.has(soil) && !known.has(item)) { this.drop(i, id); return; }
      this.cells[below] = this.states.number(soil, []);
      this.note('soil', soil, below);
      return;
    }
    if (!this.filled(below) || !grows(id, this.states.at(this.cells[below]!).id, (this.traits(below) & UP) !== 0)) this.drop(i, id);
  }

  private bed(i: number, v: number) {
    const { cells, states } = this, s = states.at(v);
    let heading = states.heading(v);
    if (states.value(v, 'part') !== 'foot') {
      const foot = heading < 0 ? -1 : this.beside(i, heading + 2 & 3);
      if (foot < 0 || states.at(cells[foot]!).id !== s.id || states.value(cells[foot]!, 'part') !== 'foot'
        || states.heading(cells[foot]!) !== heading) this.drop(i, s.id);
      return;
    }
    if (heading < 0) {
      // Room for the head, best with a wall behind it.
      let best = 0;
      for (let f = 0; f < 4; f++) {
        const head = this.beside(i, f);
        if (head < 0 || this.filled(head) || this.ground(head)) continue;
        const behind = this.beside(head, f), worth = behind >= 0 && this.solid(behind) ? 2 : 1;
        if (worth > best) { best = worth; heading = f; }
      }
      if (heading >= 0) {
        cells[i] = states.with(v, 'facing', facings[heading]!);
        cells[this.beside(i, heading)] = states.with(cells[i]!, 'part', 'head');
        return;
      }
    }
    const head = heading < 0 ? -1 : this.beside(i, heading);
    if (head < 0 || states.at(cells[head]!).id !== s.id || states.value(cells[head]!, 'part') !== 'head'
      || states.heading(cells[head]!) !== heading) this.broken('half', s.id, 'without room for its head', i);
  }

  private torch(i: number, v: number) {
    if (this.under(i) & POST) return;
    const id = this.states.at(v).id, wall = id.replace(/torch$/, 'wall_torch');
    const side = this.side(i);
    if (side < 0 || !rows.has(wall)) { this.drop(i, id); return; }
    this.cells[i] = this.states.number(wall, [['facing', facings[side + 2 & 3]!]]);
    this.note('mounted', id, i);
  }

  /** Ladders, wall torches, wall signs and banners lean on the block behind them. */
  private mounted(i: number, v: number) {
    const { cells, states } = this, s = states.at(v), given = states.heading(v);
    // An open ladder keeps to the wall of the piece below it.
    const below = i - this.plane;
    const lead = given >= 0 ? given + 2 & 3
      : s.needs === LADDER && this.filled(below) && states.at(cells[below]!).id === s.id ? states.heading(cells[below]!) + 2 & 3 : -1;
    const side = this.side(i, lead);
    if (side < 0) {
      if (s.needs === LADDER) this.broken('support', s.id, 'without a wall', i);
      else if (s.row.shape === 'torch' && this.under(i) & POST) {
        cells[i] = states.number(s.id.replace('wall_torch', 'torch'), []);
        this.note('turned', s.id, i);
      } else this.drop(i, s.id);
      return;
    }
    if (given === (side + 2 & 3)) return;
    cells[i] = states.with(v, 'facing', facings[side + 2 & 3]!);
    if (given >= 0) this.note('turned', s.id, i);
  }

  /** A wall hanging sign is held at its left or right end. */
  private bracket(i: number, v: number) {
    const held = (f: number) => [f + 1 & 3, f + 3 & 3].some(side => { const n = this.beside(i, side); return n >= 0 && this.traits(n) & SIDE; });
    const given = this.states.heading(v);
    if (given >= 0 && held(given)) return;
    const f = held(0) ? 0 : held(1) ? 1 : -1;
    if (f < 0) { this.drop(i, this.states.at(v).id); return; }
    this.cells[i] = this.states.with(v, 'facing', facings[f]!);
    if (given >= 0) this.note('turned', this.states.at(v).id, i);
  }

  private lantern(i: number, v: number) {
    const given = this.states.value(v, 'hanging'), id = this.states.at(v).id;
    const above = (this.traits(i + this.plane) & UNDER) !== 0, below = (this.under(i) & POST) !== 0;
    if (given === 'true' ? above : below) return;
    if (given === 'true' ? below : above) {
      this.cells[i] = this.states.with(v, 'hanging', given === 'true' ? 'false' : 'true');
      if (given !== undefined) this.note('hung', id, i);
    } else this.drop(i, id);
  }

  private face(i: number, v: number) {
    const { states } = this, id = states.at(v).id, given = states.value(v, 'face'), heading = states.heading(v);
    const side = this.side(i, heading < 0 ? -1 : heading + 2 & 3);
    const floor = (this.under(i) & UP) !== 0, ceiling = (this.traits(i + this.plane) & (UNDER | SIDE)) === (UNDER | SIDE);
    const order = given === 'floor' ? ['floor', 'wall', 'ceiling'] : given === 'ceiling' ? ['ceiling', 'wall', 'floor'] : ['wall', 'floor', 'ceiling'];
    const face = order.find(f => f === 'floor' ? floor : f === 'ceiling' ? ceiling : side >= 0);
    if (!face) { this.drop(i, id); return; }
    let next = states.with(v, 'face', face);
    if (face === 'wall') next = states.with(next, 'facing', facings[side + 2 & 3]!);
    this.cells[i] = next;
    if (given !== undefined && given !== face) this.note('turned', id, i);
  }

  /** Chests and furnaces look into the room, with a wall behind them where there is one. */
  private front(i: number, v: number) {
    if (this.states.value(v, 'facing') !== undefined) return;
    let best = 0, heading = -1;
    for (const f of [2, 3, 0, 1]) {
      const n = this.beside(i, f), back = this.beside(i, f + 2 & 3);
      if (n < 0 || this.solid(n) || this.ground(n)) continue;
      const worth = back >= 0 && this.solid(back) ? 2 : 1;
      if (worth > best) { best = worth; heading = f; }
    }
    if (heading >= 0) this.cells[i] = this.states.with(v, 'facing', facings[heading]!);
  }

  private gate(i: number, v: number) {
    if (this.states.heading(v) >= 0) return;
    const wall = (f: number) => { const n = this.beside(i, f); return n >= 0 && this.solid(n) ? 1 : 0; };
    this.cells[i] = this.states.with(v, 'facing', wall(0) + wall(2) > wall(1) + wall(3) ? 'east' : 'south');
  }

  private hinged(i: number, v: number) {
    if (this.states.heading(v) >= 0) return;
    for (let f = 0; f < 4; f++) {
      const n = this.beside(i, f);
      if (n < 0 || !(this.traits(n) & (SIDE | TOP | HALF))) continue;
      this.cells[i] = this.states.with(v, 'facing', facings[f + 2 & 3]!);
      return;
    }
  }

  /** Paths, fields and grass do not last below a block. They become what the game would make of them. */
  private buried() {
    const { cells, states, plane } = this;
    for (let i = 0; i + plane < cells.length; i++) {
      if (cells[i]! < 2 || cells[i + plane]! < 2) continue;
      const id = states.at(cells[i]!).id, above = this.traits(i + plane);
      const path = id === 'dirt_path' || id === 'farmland';
      if (!(path ? !(above & PASS) : spreading.test(id) && above & UNDER && above & (OPAQUE | HALF))) continue;
      const bare = id.endsWith('_nylium') ? 'netherrack' : 'dirt', known = this.options.allowed;
      if (!path && known && !known.has(bare)) continue;
      cells[i] = states.number(bare, []);
      this.note('buried', id, i);
    }
  }

  // ---- Structure ----

  private count() {
    let blocks = 0, top = -1;
    for (let i = 0; i < this.cells.length; i++) if (this.cells[i]! > 1) { blocks++; top = i; }
    this.blocks = blocks;
    this.height = Math.floor(top / this.plane) + 1;
  }

  private gravity() {
    let first = -1, count = 0;
    for (let i = this.plane; i < this.cells.length; i++) {
      if (!(this.traits(i) & FALL) || this.ground(i - this.plane)) continue;
      if (this.filled(i - this.plane) && this.states.at(this.cells[i - this.plane]!).row.shape !== 'plant') continue;
      if (first < 0) first = i;
      count++;
    }
    if (count) this.issue('gravity', this.states.at(this.cells[first]!).id + ' falls at ' + this.place(first) + more(count, 'block'), first);
  }

  private floating() {
    const { cells, plane, w, d } = this;
    const seen = new Uint8Array(cells.length);
    const queue = new Int32Array(this.blocks);
    let head = 0, tail = 0;
    const visit = (i: number) => { if (i >= 0 && i < cells.length && cells[i]! > 1 && !seen[i]) { seen[i] = 1; queue[tail++] = i; } };
    for (let i = 0; i < plane; i++) { visit(i); if (cells[i] === 0) visit(i + plane); }
    const spread = (i: number, all: boolean) => {
      const s = this.states.at(cells[i]!), x = i % w, z = Math.floor(i / w) % d;
      if (!all && !(s.traits & HOLD)) {
        // The other half of a door, bed or flower stands with the first one.
        if (s.needs === DOOR || s.needs === TALL) visit(i + (this.states.value(cells[i]!, 'half') === 'lower' ? plane : -plane));
        else if (s.needs === BED && s.props.length) visit(this.beside(i, this.states.heading(cells[i]!) + (this.states.value(cells[i]!, 'part') === 'foot' ? 0 : 2) & 3));
        return;
      }
      if (x > 0) visit(i - 1);
      if (x < w - 1) visit(i + 1);
      if (z > 0) visit(i - w);
      if (z < d - 1) visit(i + w);
      visit(i - plane);
      visit(i + plane);
    };
    while (head < tail) spread(queue[head++]!, false);
    if (tail === this.blocks) return;
    const forgive = this.options.forgive ?? 0;
    for (let i = 0; i < cells.length; i++) {
      if (cells[i]! < 2 || seen[i]) continue;
      const from = tail;
      visit(i);
      while (head < tail) spread(queue[head++]!, true);
      const size = tail - from;
      if (size <= forgive) {
        this.note('dropped', this.states.at(cells[i]!).id, i);
        for (let n = from; n < tail; n++) cells[queue[n]!] = 1;
      } else if (!queue.subarray(from, tail).some(n => this.flagged.has(n))) this.issue('floating', 'floating at ' + this.place(i) + more(size, 'block'), i);
    }
  }

  // ---- Ways in ----

  /** 0 cannot stand, 1 on a floor, 2 half a block up, 3 on a ladder. */
  private feet: Uint8Array = new Uint8Array(0);
  private kinds: Uint16Array = new Uint16Array(0);

  private fits(i: number) {
    if (i >= this.kinds.length) return true;
    const k = this.kinds[i]!;
    return (k & PASS) !== 0 || (k & HATCH) !== 0 && i >= this.plane && (this.kinds[i - this.plane]! & CLIMB) !== 0;
  }

  private stands(i: number) {
    const { kinds, plane } = this, k = kinds[i]!, up = i + plane;
    if (this.fits(i)) {
      if (!this.fits(up)) return 0;
      const below = i < plane ? TOP : kinds[i - plane]!;
      return below & TOP ? 1 : (k | below) & CLIMB ? 3 : 0;
    }
    if (!(k & HALF) || !this.fits(up)) return 0;
    return this.fits(up + plane) || (kinds[up + plane]! & LOW) !== 0 ? 2 : 0;
  }

  /** Visit every place a player can walk to from the queue and back. Returns the end of the queue. */
  private roam(queue: Int32Array, head: number, tail: number, label: number, labels: Int32Array) {
    const { feet, plane, w, d } = this, total = feet.length;
    while (head < tail) {
      const i = queue[head++]!, type = feet[i]!, x = i % w, z = Math.floor(i / w) % d;
      const over = i + plane, below = i - plane;
      if (this.kinds[i]! & CLIMB && over < total && feet[over] && !labels[over]) { labels[over] = label; queue[tail++] = over; }
      if (below >= 0 && this.kinds[below]! & CLIMB && feet[below] && !labels[below]) { labels[below] = label; queue[tail++] = below; }
      for (let f = 0; f < 4; f++) {
        const u = x + stepX[f]!, t = z + stepZ[f]!;
        if (u < 0 || t < 0 || u >= w || t >= d) continue;
        const side = i + stepX[f]! + stepZ[f]! * w;
        for (let step = -1; step <= 1; step++) {
          const n = side + step * plane;
          if (n < 0 || n >= total || !feet[n] || labels[n]) continue;
          // Half steps between the two standing heights. A full block up needs room for the jump.
          const rise = 2 * step + (feet[n] === 2 ? 1 : 0) - (type === 2 ? 1 : 0);
          if (rise > 2 || rise < -2) continue;
          if (rise === 2 && !this.fits(i + 2 * plane) || rise === -2 && !this.fits(n + 2 * plane)) continue;
          labels[n] = label;
          queue[tail++] = n;
        }
      }
    }
    return tail;
  }

  private walk() {
    const { cells, plane, w, d } = this, total = cells.length, open = this.options.open === true;
    this.kinds = new Uint16Array(total);
    const traits = Uint16Array.from(this.states.list, state => state.traits);
    for (let i = 0; i < total; i++) this.kinds[i] = i < plane && cells[i] === 0 ? TOP | OPAQUE : traits[cells[i]!]!;
    this.feet = new Uint8Array(total);
    for (let i = 0; i < total; i++) this.feet[i] = this.stands(i);
    const { feet, kinds } = this;
    const edge = (i: number) => { const x = i % w, z = Math.floor(i / w) % d; return x === 0 || z === 0 || x === w - 1 || z === d - 1; };
    // The highest block of each column that can be a roof. A tree is none.
    const roof = new Int32Array(plane).fill(-1);
    for (let i = 0; i < total; i++) if (cells[i]! > 1 && kinds[i]! & (TOP | HALF) && !(kinds[i]! & LEAFY)) roof[i % plane] = Math.floor(i / plane);
    // The crown of a tree is no floor.
    const covered = (i: number) => (feet[i] === 2 ? cells[i]! > 1 : feet[i] === 1 && i >= plane && cells[i - plane]! > 1 && !(kinds[i - plane]! & LEAFY))
      && !edge(i) && roof[i % plane]! > Math.floor(i / plane) + 1;

    const labels = new Int32Array(total), queue = new Int32Array(total);
    let tail = 0;
    for (let i = 0; i < Math.min(total, 3 * plane); i++) if (feet[i] && edge(i)) { labels[i] = 1; queue[tail++] = i; }
    const doorways = (this.options.doorways ?? []).map(box => this.doorway(box));
    for (const list of doorways) for (const i of list) if (!labels[i]) { labels[i] = 1; queue[tail++] = i; }
    tail = this.roam(queue, 0, tail, 1, labels);

    const floors = new Int32Array(this.h), reached = new Int32Array(this.h);
    let inside = 0, all = 0, shut = -1;
    for (let i = 0; i < total; i++) if (feet[i] && covered(i)) {
      const y = Math.floor(i / plane);
      floors[y]!++;
      all++;
      if (labels[i] === 1) { reached[y]!++; inside++; } else if (shut < 0) shut = i;
    }
    for (let y = 0; y < this.h; y++) if (floors[y]) this.storeys.push({ y, floor: floors[y]!, reached: reached[y]! });

    this.doors();
    if (!open && inside < 4) {
      if (all - inside >= 4) this.issue('entrance', 'no way in from outside to the floor at ' + this.place(shut) + more(all - inside, 'covered floor cell'), shut);
      else this.issue('interior', 'only ' + inside + ' covered floor cells within reach, at least 4 needed');
    }
    (this.options.doorways ?? []).forEach((box, n) => this.joined(box, doorways[n]!, open, covered));

    // Rooms nobody can reach. Roofs under a higher eave, beams and ledges are no rooms: most of the place is
    // covered, it fills half of its outline, somewhere the floor is three by three and its middle has a ceiling
    // within eight blocks, unlike the ledge in a dome.
    const ceiling = (i: number) => {
      for (let up = i + 2 * plane, n = 0; n < 7 && up < total; n++, up += plane)
        if (cells[up]! > 1 && kinds[up]! & (TOP | HALF) && !(kinds[up]! & LEAFY)) return true;
      return false;
    };
    const wide = (i: number, label: number) => {
      const x = i % w, z = Math.floor(i / w) % d;
      if (x + 2 >= w || z + 2 >= d) return false;
      for (let k = 0; k < 3; k++) for (let n = 0; n < 3; n++) if (labels[i + k * w + n] !== label || !covered(i + k * w + n)) return false;
      return true;
    };
    let label = 1;
    for (let i = 0; i < total; i++) {
      if (!feet[i] || labels[i] || !covered(i)) continue;
      const from = tail;
      labels[i] = ++label;
      queue[tail++] = i;
      tail = this.roam(queue, from, tail, label, labels);
      let count = 0, room = false, west = w, east = 0, north = d, south = 0;
      for (let n = from; n < tail; n++) {
        const c = queue[n]!;
        if (!covered(c)) continue;
        const x = c % w, z = Math.floor(c / w) % d;
        count++;
        room ||= wide(c, label);
        west = Math.min(west, x); east = Math.max(east, x); north = Math.min(north, z); south = Math.max(south, z);
      }
      const middle = (Math.floor(i / plane) * d + (north + south >> 1)) * w + (west + east >> 1);
      if (room && inside >= 4 && count >= 12 && ceiling(middle) && count * 4 >= (tail - from) * 3 && count * 2 >= (east - west + 1) * (south - north + 1))
        this.advise('storey', count + ' covered floor cells nobody can reach, first at ' + this.place(i), i);
    }
    this.dark(i => labels[i] === 1 && covered(i));
  }

  private doorway(box: Box) {
    const found: number[] = [];
    for (let k = Math.max(0, box[2]); k <= Math.min(this.d - 1, box[5]); k++) for (let i = Math.max(0, box[0]); i <= Math.min(this.w - 1, box[3]); i++)
      for (let j = Math.max(0, box[1]); j <= Math.min(this.h - 1, box[4]); j++) {
        const cell = j * this.plane + k * this.w + i;
        if (this.feet[cell]) found.push(cell);
      }
    return found;
  }
  /** A passage is free, and leads further than itself. */
  private joined(box: Box, found: number[], open: boolean, covered: (i: number) => boolean) {
    const name = box.slice(0, 3).join(' ');
    let blocked = found.length === 0;
    for (let j = Math.max(0, box[1]); j <= Math.min(this.h - 1, box[4]); j++)
      for (let k = Math.max(0, box[2]); k <= Math.min(this.d - 1, box[5]); k++)
        for (let i = Math.max(0, box[0]); i <= Math.min(this.w - 1, box[3]); i++)
          if (!this.fits(j * this.plane + k * this.w + i)) blocked = true;
    if (blocked) { this.issue('doorway', 'the passage at ' + name + ' is not free'); return; }
    const labels = new Int32Array(this.feet.length), queue = new Int32Array(this.feet.length);
    let tail = 0;
    for (const i of found) { labels[i] = 1; queue[tail++] = i; }
    const own = tail;
    tail = this.roam(queue, 0, tail, 1, labels);
    let rooms = 0;
    for (let n = 0; n < tail; n++) if (covered(queue[n]!)) rooms++;
    if (tail === own || !open && rooms < 4) this.issue('doorway', 'the passage at ' + name + ' leads nowhere');
  }

  /** A door needs a place to stand before and behind it. */
  private doors() {
    const { cells, feet, plane } = this;
    for (let i = 0; i < cells.length; i++) {
      if (cells[i]! < 2 || this.states.at(cells[i]!).needs !== DOOR || this.states.value(cells[i]!, 'half') !== 'lower'
        || this.flagged.has(i)) continue;
      const heading = this.states.heading(cells[i]!);
      for (const f of [heading, heading + 2 & 3]) {
        const n = this.beside(i, f), y = Math.floor(i / plane);
        if (n < 0 ? y <= 2 : [-1, 0, 1].some(s => n + s * plane >= 0 && n + s * plane < cells.length && feet[n + s * plane])) continue;
        this.issue('door', 'the door at ' + this.place(i) + ' is blocked to the ' + facings[f], i);
        break;
      }
    }
  }

  /**
   * Monsters appear without block light on any sturdy top with two free cells above it, in a room as well as
   * on a flat roof. The largest dark places come first, each with a cell where a torch can stand. Rooms are
   * advice for the design. Open places are listed apart, since the crew can light them when it is done.
   */
  private dark(indoors: (i: number) => boolean) {
    const { cells, kinds, plane, w, d } = this, total = cells.length;
    const glow = new Uint8Array(total);
    const rings: number[][] = Array.from({ length: 16 }, () => []);
    for (let i = 0; i < total; i++) {
      const light = cells[i]! > 1 ? this.states.at(cells[i]!).light : 0;
      if (light) { glow[i] = light; rings[light]!.push(i); }
    }
    // Brightest first, so every cell is lit once and for good.
    for (let level = 15; level > 1; level--) for (const i of rings[level]!) {
      if (glow[i] !== level) continue;
      const x = i % w, z = Math.floor(i / w) % d;
      const shine = (n: number) => {
        if (n < 0 || n >= total || kinds[n]! & OPAQUE || glow[n]! >= level - 1) return;
        glow[n] = level - 1;
        rings[level - 1]!.push(n);
      };
      if (x > 0) shine(i - 1);
      if (x < w - 1) shine(i + 1);
      if (z > 0) shine(i - w);
      if (z < d - 1) shine(i + w);
      shine(i - plane);
      shine(i + plane);
    }
    // Glass has a sturdy top too, but nothing appears on it.
    const risky = (i: number) => {
      const below = kinds[i - plane]!;
      return !glow[i] && cells[i - plane]! > 1 && (below & UP) !== 0 && ((below & OPAQUE) !== 0 || !(below & SIDE))
        && (cells[i]! < 2 || this.states.at(cells[i]!).row.shape === 'plant') && this.fits(i + plane);
    };
    const places: { size: number; room: boolean; first: number; torch: number }[] = [];
    const queue = new Int32Array(plane);
    for (let i = plane; i < total; i++) {
      if (!risky(i)) continue;
      let tail = 0, inside = 0, sx = 0, sz = 0;
      const take = (n: number) => { if (risky(n)) { glow[n] = 1; queue[tail++] = n; } };
      take(i);
      for (let head = 0; head < tail; head++) {
        const c = queue[head]!, x = c % w, z = Math.floor(c / w) % d;
        sx += x;
        sz += z;
        if (indoors(c)) inside++;
        if (x > 0) take(c - 1);
        if (x < w - 1) take(c + 1);
        if (z > 0) take(c - w);
        if (z < d - 1) take(c + w);
      }
      if (tail < 4) continue;
      // The cell nearest to the middle of the place.
      let torch = i, best = Infinity;
      for (let n = 0; n < tail; n++) {
        const c = queue[n]!, far = Math.abs(c % w * tail - sx) + Math.abs(Math.floor(c / w) % d * tail - sz);
        if (cells[c]! < 2 && (far < best || far === best && c < torch)) { best = far; torch = c; }
      }
      places.push({ size: tail, room: inside * 2 >= tail, first: i, torch });
    }
    places.sort((a, b) => b.size - a.size || a.first - b.first);
    for (const room of [true, false]) for (const p of places.filter(q => q.room === room).slice(0, maxDark)) {
      const text = 'no light ' + (room ? 'in the room' : 'on the open floor') + ' at ' + this.place(p.first) + more(p.size, 'dark cell')
        + ', a torch can stand at ' + this.place(p.torch);
      if (room) this.advise('dark', text, p.first);
      else this.night.push({ code: 'dark', text, at: this.cell(p.torch) });
    }
  }

  private lids() {
    for (let i = 0; i < this.cells.length; i++)
      if (this.cells[i]! > 1 && /(?:^|_)chest$/.test(this.states.at(this.cells[i]!).id) && this.traits(i + this.plane) & OPAQUE)
        this.advise('chest', 'the lid of the chest at ' + this.place(i) + ' cannot open', i);
  }
}

const spreading = /^(?:grass_block|mycelium|(?:crimson|warped)_nylium)$/;
const noteText: Readonly<Record<NoteCode, string>> = {
  sorted: '', clipped: '', turned: 'turned to its holder', hung: 'hung or set down where it is held', mounted: 'moved to the wall',
  dropped: 'taken out, nothing holds it', soil: 'laid under a plant',
  buried: 'turned to bare ground, a block lies on it',
};
export const more = (count: number, what: string) => ' (' + count + ' ' + what + (count === 1 ? ')' : 's)');
