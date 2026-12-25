// Astra's drawings: the one entry for the controller and the desktop. Pure data, no provider, game or file access.
// The language is described in docs/ASTRA_DRAWING.md. Java's AstraDrawing follows the same rules and golden vectors.
import { States, itemOf } from './drawing-blocks.ts';
import { Review, maxDoorways, more, type CheckOptions, type Storey } from './drawing-check.ts';
import { Painter } from './drawing-paint.ts';
import {
  compile, strokePattern, type AdviceCode, type Box, type Cell3, type Issue, type IssueCode, type Limits, type NoteCode, type Remark,
} from './drawing-strokes.ts';

export { strokePattern };
export type { AdviceCode, Box, Cell3, Issue, IssueCode, Limits, NoteCode, Remark, Storey };
export { rows as drawingBlocks } from './drawing-blocks.ts';

export type Drawing = { title?: string | undefined; type: 'drawing'; width: number; depth: number; strokes: string[] };

export const drawingLimits = {
  /** A house the crew builds by itself. */
  house: { min: 5, max: 15, height: 14, blocks: 1024, minStrokes: 4, strokes: 128, writes: 65_536, placed: 4096 },
  /** A design from the Studio. */
  studio: { min: 7, max: 128, height: 96, blocks: 262_144, minStrokes: 4, strokes: 512, writes: 8_388_608, placed: 65_536 },
  /** One part of a megabase. */
  section: { min: 3, max: 128, height: 96, blocks: 262_144, minStrokes: 1, strokes: 512, writes: 8_388_608, placed: 65_536 },
} as const satisfies Record<string, Limits>;
export type LimitName = keyof typeof drawingLimits;

export type DrawingOptions = Omit<CheckOptions, 'allowed'> & {
  /** `house` when materials are given without a name, otherwise `studio`. */
  readonly limits?: LimitName | undefined;
  /** Item or block ids that may be used. Everything in blocks.json when left out. */
  readonly allowed?: readonly string[] | undefined;
};

export type ReviewedDrawing = {
  readonly width: number; readonly depth: number;
  /** Layers in use. */
  readonly height: number;
  readonly blocks: number;
  /** States without namespace. 0 is an untouched cell, 1 a cleared one. */
  readonly palette: readonly string[];
  /** Palette numbers, x fastest, then z, then y. Kept for a look at a refused drawing too, unless its strokes were not readable. */
  readonly cells: Uint16Array;
  /** Items the crew pays, by count. */
  readonly bill: Readonly<Record<string, number>>;
  readonly storeys: readonly Storey[];
  /** Reasons to refuse the drawing, at most eight. */
  readonly issues: readonly Issue[];
  /** What was put right without asking. */
  readonly notes: readonly Remark<NoteCode>[];
  /** Worth a repair, no reason to refuse. */
  readonly advice: readonly Remark<AdviceCode>[];
  /** Open places where monsters appear at night, at most four, `at` is a cell for a torch. */
  readonly night: readonly Remark<AdviceCode>[];
  /** Every stroke is version 1, so the version 1 rules applied. */
  readonly legacy: boolean;
};

export class DrawingError extends Error {
  readonly code: IssueCode;
  readonly text: string;
  readonly stroke: number | undefined;
  readonly at: Cell3 | undefined;
  /** All reasons, the first one is this error. */
  readonly issues: readonly Issue[];
  constructor(issue: Issue, issues: readonly Issue[] = [issue]) {
    super(issue.text);
    this.name = 'DrawingError';
    this.code = issue.code;
    this.text = issue.text;
    this.stroke = issue.stroke;
    this.at = issue.at;
    this.issues = issues;
  }
}

export function drawingDraft(instruction: string) {
  const match = /^Studio draft Custom ([1-9]\d{0,2})x([1-9]\d{0,2}) · (.+) · Drawing$/u.exec(instruction);
  if (!match || instruction.length > 512) return;
  const width = Number(match[1]), depth = Number(match[2]), { min, max } = drawingLimits.studio;
  if (width >= min && width <= max && depth >= min && depth <= max) return { width, depth };
  return undefined;
}

/** The blocks of version 1. */
export const buildingBlock = /^(?:air|sandstone|red_sandstone|cobblestone|cobbled_deepslate|stone|stone_bricks|glass|glass_pane|bricks|dirt|crafting_table|bookshelf|chest|furnace|obsidian|enchanting_table|(?:oak|birch|spruce|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar)_(?:log|planks|slab|fence))$/;
const firstPattern = /^([a-z][a-z_]{0,31})(?: (?:0|[1-9][0-9]?)){6}$/;
const firstLimits = { house: { max: 11, height: 9, blocks: 384, writes: 6000 }, studio: { max: 64, height: 32, blocks: 32_768, writes: 262_144 } };

const refused = (issues: Issue[], legacy = false): ReviewedDrawing => ({
  width: 0, depth: 0, height: 0, blocks: 0, palette: [], cells: new Uint16Array(0), bill: {}, storeys: [], issues, notes: [], advice: [], night: [], legacy,
});

export function reviewDrawing(d: Drawing, options: DrawingOptions = {}): ReviewedDrawing {
  const name = options.limits ?? (options.allowed ? 'house' : 'studio'), limits: Limits = drawingLimits[name];
  const { width, depth, strokes } = d;
  if (d.type !== 'drawing' || ![width, depth].every(n => Number.isInteger(n) && n >= limits.min && n <= limits.max))
    return refused([{ code: 'size', text: 'width and depth must be whole numbers from ' + limits.min + ' to ' + limits.max }]);
  if (!Array.isArray(strokes) || strokes.length < limits.minStrokes || strokes.length > limits.strokes)
    return refused([{ code: 'strokes', text: 'a drawing has ' + limits.minStrokes + ' to ' + limits.strokes + ' strokes' }]);
  const allowed = options.allowed ? new Set(options.allowed) : undefined;
  if (name !== 'section' && Math.max(width, depth) <= firstLimits[name].max && strokes.length <= 96
    && strokes.every(s => typeof s === 'string' && buildingBlock.test(firstPattern.exec(s)?.[1] ?? '')))
    return first(width, depth, strokes, name, allowed);

  const states = new States();
  const program = compile(strokes, width, depth, limits, states, allowed);
  if (program.issues.length) return refused(program.issues);
  const painter = new Painter(width, depth, limits.height, states, strokes.length);
  painter.run(program);
  const issues: Issue[] = [], notes: Remark<NoteCode>[] = [];
  for (const stroke of program.sorted.slice(0, 8)) notes.push({ code: 'sorted', text: 'stroke ' + stroke + ' had its corners swapped', stroke });
  for (let stroke = 1; stroke <= strokes.length; stroke++) {
    const lost = painter.lost[stroke]!, asked = painter.asked[stroke]!;
    if (!lost) continue;
    if (lost * 2 > asked) {
      if (issues.length < 8) issues.push({ code: 'outside', text: 'stroke ' + stroke + ' leaves the plot with ' + lost + ' of ' + asked + ' cells', stroke });
    } else if (notes.length < 24) notes.push({ code: 'clipped', text: 'stroke ' + stroke + ' cut off at the plot edge' + more(lost, 'cell'), stroke });
  }
  if (issues.length) return { ...refused(issues), notes };
  // Layers above the highest block hold nothing to review.
  let top = painter.cells.length - 1;
  while (top > 0 && painter.cells[top]! < 2) top--;
  const cells = painter.cells.subarray(0, (Math.floor(top / (width * depth)) + 1) * width * depth);
  const review = new Review(cells, width, depth, states, limits,
    { ...options, allowed, doorways: options.doorways?.slice(0, maxDoorways) });
  review.run();
  const result = { width, depth, height: review.height, blocks: review.blocks, storeys: review.storeys, notes: [...notes, ...review.notes],
    advice: review.advice, night: review.night, issues: review.issues, legacy: false };
  return finish(result, cells, states);
}

type Rest = Omit<ReviewedDrawing, 'cells' | 'palette' | 'bill'>;
function finish(rest: Rest, cells: Uint16Array, states: States): ReviewedDrawing {
  const used = cells.slice(0, rest.width * rest.depth * rest.height);
  const counts = new Float64Array(states.list.length);
  for (const v of used) counts[v]!++;
  const bill: Record<string, number> = {};
  const pay = (item: string, count: number) => { if (count) bill[item] = (bill[item] ?? 0) + count; };
  // Only the states that are left get a number, in the order in which they were first named.
  const palette = ['structure_void', 'air'], renumber = new Uint16Array(counts.length);
  renumber[1] = 1;
  for (let i = 2; i < counts.length; i++) if (counts[i]) {
    const s = states.at(i);
    pay(s.row.item, counts[i]! * states.units(i));
    if (s.id.startsWith('potted_')) pay('flower_pot', counts[i]!);
    renumber[i] = palette.length;
    palette.push(s.text);
  }
  for (let i = 0; i < used.length; i++) used[i] = renumber[used[i]!]!;
  return { ...rest, palette, cells: used, bill };
}

/** Version 1 to the letter: cuboids of plain blocks, everything solid, a way in at y=1 and four covered cells. */
function first(w: number, d: number, strokes: string[], name: 'house' | 'studio', allowed?: ReadonlySet<string>): ReviewedDrawing {
  const limits = firstLimits[name], plane = w * d, total = plane * limits.height;
  const states = new States(), cells = new Uint16Array(total);
  const issues: Issue[] = [], rest = { width: w, depth: d, height: 0, blocks: 0, storeys: [] as Storey[], notes: [], advice: [], night: [], issues, legacy: true };
  const done = () => finish(rest, cells, states);
  let work = 0;
  for (let n = 0; n < strokes.length; n++) {
    const stroke = n + 1, [item, ...numbers] = strokes[n]!.split(' ') as [string, ...string[]];
    const [x, y, z, u, v, t] = numbers.map(Number) as [number, number, number, number, number, number];
    if (item !== 'air' && allowed && !allowed.has(item)) issues.push({ code: 'material', text: 'stroke ' + stroke + ': ' + item + ' is not offered', stroke });
    else if (x > u || y > v || z > t || u >= w || t >= d || v >= limits.height)
      issues.push({ code: 'outside', text: 'stroke ' + stroke + ' leaves the plot', stroke });
    else work += (u - x + 1) * (v - y + 1) * (t - z + 1);
    if (work > limits.writes) issues.push({ code: 'work', text: 'the drawing writes more than ' + limits.writes + ' cells', stroke });
    if (issues.length) return refused(issues, true);
    const state = item === 'air' ? 1 : states.number(item, []);
    for (let j = y; j <= v; j++) for (let k = z; k <= t; k++) cells.fill(state, j * plane + k * w + x, j * plane + k * w + u + 1);
  }
  const place = (i: number) => i % w + ' ' + Math.floor(i / plane) + ' ' + Math.floor(i / w) % d;
  const refuse = (code: IssueCode, text: string, at: number) => {
    issues.push({ code, text, at: { x: at % w, y: Math.floor(at / plane), z: Math.floor(at / w) % d } });
  };
  const filled = (i: number) => i < total && cells[i]! > 1;
  let top = -1;
  for (let i = 0; i < total; i++) if (filled(i)) { rest.blocks++; top = i; }
  rest.height = Math.floor(top / plane) + 1;
  if (!rest.blocks || rest.blocks > limits.blocks) {
    issues.push(rest.blocks ? { code: 'budget', text: rest.blocks + ' blocks, at most ' + limits.blocks }
      : { code: 'empty', text: 'the drawing holds no block' });
    return done();
  }
  // Every mass must have a chain of clickable neighbours to the ground.
  const seen = new Uint8Array(total), queue = new Int32Array(Math.max(rest.blocks, plane));
  let head = 0, tail = 0;
  const visit = (i: number, solid: boolean) => { if (!seen[i] && filled(i) === solid) { seen[i] = 1; queue[tail++] = i; } };
  const around = (i: number, go: (next: number) => void) => {
    const x = i % w, z = Math.floor(i / w) % d;
    if (x > 0) go(i - 1);
    if (x < w - 1) go(i + 1);
    if (z > 0) go(i - w);
    if (z < d - 1) go(i + w);
  };
  for (let i = 0; i < plane; i++) visit(i, true);
  while (head < tail) {
    const i = queue[head++]!, go = (n: number) => { if (n >= 0 && n < total) visit(n, true); };
    around(i, go);
    go(i - plane);
    go(i + plane);
  }
  if (tail !== rest.blocks) {
    let i = 0;
    while (!filled(i) || seen[i]) i++;
    refuse('floating', 'floating at ' + place(i), i);
    return done();
  }
  seen.fill(0);
  head = tail = 0;
  const step = (i: number) => { if (!seen[i] && !filled(i + plane) && !filled(i + 2 * plane)) { seen[i] = 1; queue[tail++] = i; } };
  const edge = (i: number) => i < w || i >= plane - w || i % w === 0 || i % w === w - 1;
  for (let i = 0; i < plane; i++) if (edge(i)) step(i);
  let covered = 0;
  while (head < tail) {
    const i = queue[head++]!;
    around(i, step);
    if (!filled(i) || edge(i)) continue;
    for (let y = 3; y < limits.height; y++) if (filled(i + y * plane)) { covered++; break; }
  }
  if (covered < 4) issues.push({ code: 'interior', text: 'only ' + covered + ' covered floor cells within reach, at least 4 needed' });
  else rest.storeys.push({ y: 1, floor: covered, reached: covered });
  // Version 1 never told untouched from cleared.
  for (let i = 0; i < total; i++) if (!cells[i]) cells[i] = 1;
  return done();
}

/** The reasons to refuse a drawing, none when it is fine. */
export function drawingIssues(d: Drawing, options: DrawingOptions = {}): DrawingError[] {
  const { issues } = reviewDrawing(d, options);
  return issues.map(issue => new DrawingError(issue, issues));
}

export type DrawnCell = { x: number; y: number; z: number; item: string; state: string };

/** Every block of a drawing. Throws the first reason when it has to be refused. `item` is empty for a second half. */
export function houseCells(d: Drawing, options?: readonly string[] | DrawingOptions): DrawnCell[] {
  const review = reviewDrawing(d, isList(options) ? { allowed: options } : options ?? {});
  if (review.issues.length) throw new DrawingError(review.issues[0]!, review.issues);
  return drawnCells(review);
}
const isList = (options: readonly string[] | DrawingOptions | undefined): options is readonly string[] => Array.isArray(options);

export function drawnCells(review: ReviewedDrawing): DrawnCell[] {
  const items = review.palette.map(itemOf), result: DrawnCell[] = [];
  const { width, depth, cells, palette } = review, plane = width * depth;
  for (let i = 0; i < cells.length; i++) if (cells[i]! > 1)
    result.push({ x: i % width, y: Math.floor(i / plane), z: Math.floor(i / width) % depth, item: items[cells[i]!]!, state: palette[cells[i]!]! });
  return result;
}
