// The closed grammar of a drawing. Text in, bounded operations out. Nothing is drawn here.
import { facings, rows, type Props, type States } from './drawing-blocks.ts';

export type Limits = {
  readonly min: number; readonly max: number; readonly height: number; readonly blocks: number;
  readonly minStrokes: number; readonly strokes: number; readonly writes: number; readonly placed: number;
};
export type Cell3 = { readonly x: number; readonly y: number; readonly z: number };
export type IssueCode = 'size' | 'strokes' | 'syntax' | 'block' | 'property' | 'material' | 'part' | 'outside' | 'work' | 'budget'
  | 'empty' | 'floating' | 'gravity' | 'support' | 'half' | 'door' | 'entrance' | 'interior' | 'doorway';
export type NoteCode = 'sorted' | 'clipped' | 'turned' | 'hung' | 'mounted' | 'dropped' | 'soil' | 'buried';
export type AdviceCode = 'dark' | 'storey' | 'chest';
export type Remark<Code extends string> = {
  readonly code: Code; readonly text: string; readonly stroke?: number; readonly at?: Cell3;
};
export type Issue = Remark<IssueCode>;

/** Weighted picks of state numbers. One pick is a plain block. */
export type Paint = { readonly picks: readonly number[]; readonly checker: boolean };
export type Box = readonly [x: number, y: number, z: number, X: number, Y: number, Z: number];
export type Op = {
  readonly stroke: number; readonly word: string;
  /** Heading 0..3, or 0 for x and 1 for z where a word takes an axis. */
  readonly dir: number; readonly over: number; readonly box: Box;
  readonly paint?: Paint | undefined; readonly ridge?: Paint | undefined; readonly wall?: Paint | undefined;
  readonly part?: Part | undefined;
  /** Quarter turns, plus 4 for a mirrored copy. */
  readonly code: number;
  /** Up to three nested rows of [more copies, dx, dy, dz]. */
  readonly rows: readonly (readonly [number, number, number, number])[];
  readonly work: number; readonly placed: number;
};
export type Part = {
  readonly name: string; readonly ops: Op[]; width: number; depth: number; work: number; placed: number; level: number;
};

export const strokeLength = 160;
/** The characters of a stroke. The grammar below decides what they mean. */
export const strokePattern = /^[a-z][a-z0-9_=,*[\] -]{0,159}$/;
export const maxParts = 32, maxLevel = 4;
const maxRows = 3;

const integer = /^(?:0|-?[1-9][0-9]{0,2})$/;
const blockForm = /^([a-z][a-z0-9_]{0,47})(?:\[([a-z0-9_]+=[a-z0-9_]+(?:,[a-z0-9_]+=[a-z0-9_]+)*)\])?$/;
const nameForm = /^[a-z][a-z0-9_]{0,15}$/;
const boxWords = new Set(['walls', 'hollow', 'frame', 'floor', 'ceiling', 'crenels', 'line', 'cylinder', 'tube', 'cone', 'dome',
  'sphere', 'ball', 'arch', 'vault', 'stairs_up', 'spiral']);
const roofWords = new Set(['gable', 'gambrel', 'shed', 'hip', 'pyramid']);

class Refused extends Error {
  readonly code: IssueCode;
  constructor(code: IssueCode, text: string) { super(text); this.code = code; }
}

export type Program = { readonly ops: readonly Op[]; readonly issues: Issue[]; readonly sorted: number[] };

/** Read all strokes. Stops at eight issues, or as soon as the work would pass its limit. */
export function compile(strokes: readonly unknown[], width: number, depth: number, limits: Limits, states: States,
  allowed?: ReadonlySet<string>): Program {
  const ops: Op[] = [], issues: Issue[] = [], sorted: number[] = [];
  const parts = new Map<string, Part>();
  let open: Part | undefined, opened = 0;
  let last: Op | undefined;
  /** The stroke before was refused, so its repeats have no fault of their own. */
  let lost = false;
  let work = 0, placed = 0;
  // Unknown names in one drawing are reported once.
  const told = new Set<string>();

  const refuse = (code: IssueCode, text: string): never => { throw new Refused(code, text); };

  const block = (text: string): number => {
    const form = blockForm.exec(text) ?? refuse('syntax', 'cannot read the block');
    const id = form[1]!;
    if (id === 'air' || id === 'clear') return form[2] ? refuse('property', id + ' has no properties') : 1;
    const row = rows.get(id) ?? refuse('block', 'unknown block ' + id);
    if (allowed && !allowed.has(id) && !allowed.has(row.item)) refuse('material', id + ' is not offered');
    const props: [string, string][] = [];
    for (const pair of form[2]?.split(',') ?? []) {
      const [key, value] = pair.split('=') as [string, string];
      if (key.length > 24 || value.length > 16) refuse('syntax', 'cannot read the block');
      const values = Object.hasOwn(row.props, key) ? row.props[key]! : refuse('property', id + ' has no ' + key);
      if (!values.includes(value)) refuse('property', id + ' has no ' + key + '=' + value);
      if (props.some(p => p[0] === key)) refuse('property', id + ' names ' + key + ' twice');
      props.push([key, value]);
    }
    return states.number(id, props as Props);
  };

  /** Commas between brackets belong to the properties. */
  const list = (text: string) => {
    const result: string[] = [];
    let from = 0, inside = false;
    for (let i = 0; i < text.length; i++) {
      if (text[i] === '[') inside = true;
      else if (text[i] === ']') inside = false;
      else if (text[i] === ',' && !inside) { result.push(text.slice(from, i)); from = i + 1; }
    }
    result.push(text.slice(from));
    return result;
  };

  const paint = (words: string[]): Paint => {
    let mode = '';
    if (words[0] === 'mix' || words[0] === 'checker') mode = words.shift()!;
    const text = words.shift() ?? refuse('syntax', 'no block named');
    const entries = list(text);
    if (entries.length === 1 && !mode) return { picks: [block(entries[0]!)], checker: false };
    if (entries.length < 2 || entries.length > 6) refuse('syntax', 'a mix needs two to six blocks');
    const picks: number[] = [];
    for (const entry of entries) {
      const weight = /^(.*?)(?:\*([1-9]))?$/.exec(entry)!;
      const number = block(weight[1]!);
      for (let i = 0; i < Number(weight[2] ?? 1); i++) picks.push(number);
    }
    return { picks, checker: mode === 'checker' };
  };

  const numbers = (words: string[], count: number, low: number, high: number) => {
    if (words.length !== count) refuse('syntax', count + ' numbers expected at the end');
    return words.map(w => {
      const n = integer.test(w) ? Number(w) : NaN;
      return n >= low && n <= high ? n : refuse('syntax', 'whole numbers from ' + low + ' to ' + high + ' expected');
    });
  };
  const axis = (word: string | undefined) => word === 'x' ? 0 : word === 'z' ? 1 : refuse('syntax', 'x or z expected');
  const heading = (word: string | undefined) => {
    const at = facings.indexOf(word ?? '');
    return at < 0 ? refuse('syntax', 'north, east, south or west expected') : at;
  };

  /** Lower corner first. A line keeps its direction. */
  const box = (words: string[], word: string, stroke: number): Box => {
    const [x, y, z, u, v, t] = numbers(words, 6, -128, 255) as [number, number, number, number, number, number];
    if (word === 'line') return [x, y, z, u, v, t];
    if (x > u || y > v || z > t) sorted.push(stroke);
    return [Math.min(x, u), Math.min(y, v), Math.min(z, t), Math.max(x, u), Math.max(y, v), Math.max(z, t)];
  };

  const read = (text: string, stroke: number): Op | undefined => {
    const words = text.split(' ');
    const word = words[0]!;
    const plain = { stroke, word: '', dir: 0, over: 0, code: 0, rows: [], placed: 1 };
    if (roofWords.has(word)) {
      words.shift();
      const dir = word === 'gable' || word === 'gambrel' ? axis(words.shift()) : word === 'shed' ? heading(words.shift()) : 0;
      const over = /^o[1-3]$/.test(words[0] ?? '') ? Number(words.shift()!.slice(1)) : 0;
      const stairs = paint(words), ridge = paint(words);
      const wall = words.length > 6 ? paint(words) : undefined;
      if (wall && (word === 'hip' || word === 'pyramid')) refuse('syntax', word + ' takes two blocks');
      const b = box(words, word, stroke);
      if (word === 'gambrel' && ridge.picks.some(p => states.at(p).row.shape !== 'slab'))
        refuse('syntax', 'gambrel needs a slab as its second block');
      const w = b[3] - b[0] + 1 + 2 * over, d = b[5] - b[2] + 1 + 2 * over, h = b[4] - b[1] + 1 + over;
      return { ...plain, word: word === 'pyramid' ? 'hip' : word, dir, over, box: b, paint: stairs, ridge, wall,
        work: 3 * w * d + 2 * (w + d) * h };
    }
    if (word === 'put') {
      const part = parts.get(nameForm.test(words[1] ?? '') ? words[1]! : refuse('syntax', 'part name expected'))
        ?? refuse('part', 'there is no part ' + words[1]);
      const mz = words.at(-1) === 'mz' && !!words.pop(), mx = words.at(-1) === 'mx' && !!words.pop();
      const turn = /^r(?:0|90|180|270)$/.test(words.at(-1)!) ? Number(words.pop()!.slice(1)) / 90 : 0;
      const [x, y, z] = numbers(words.slice(2), 3, -128, 255) as [number, number, number];
      // Swapping north and south is half a turn and a swap of east and west. Both swaps are half a turn.
      const code = (mz ? turn + 2 & 3 : turn) + (mx !== mz ? 4 : 0);
      const w = code % 2 ? part.depth : part.width, d = code % 2 ? part.width : part.depth;
      return { ...plain, word: 'put', box: [x, y, z, x + w - 1, y, z + d - 1], part, code, work: part.work, placed: part.placed };
    }
    let dir = 0;
    if (boxWords.has(word)) {
      words.shift();
      if (word === 'arch' || word === 'vault') dir = axis(words.shift());
      else if (word === 'stairs_up') dir = heading(words.shift());
    }
    const shape = boxWords.has(word) ? word : '';
    const main = paint(words);
    const post = shape === 'spiral' ? paint(words) : undefined;
    const b = box(words, shape, stroke);
    const w = Math.abs(b[3] - b[0]) + 1, h = Math.abs(b[4] - b[1]) + 1, d = Math.abs(b[5] - b[2]) + 1;
    if (shape === 'spiral' && (w !== 3 || d !== 3)) refuse('syntax', 'spiral needs a box of 3 by 3');
    if (shape === 'spiral' && main.picks.some(p => states.at(p).row.shape !== 'slab'))
      refuse('syntax', 'spiral needs a slab as its first block');
    return { ...plain, word: shape, dir, box: b, paint: main, ridge: post, work: workOf(shape, w, h, d) };
  };

  for (let i = 0; i < strokes.length && issues.length < 8; i++) {
    const stroke = i + 1, text = strokes[i];
    try {
      if (typeof text !== 'string' || !strokePattern.test(text)) { refuse('syntax', 'not a stroke of the drawing language'); continue; }
      const words = text.split(' ');
      if (words[0] !== 'repeat') lost = false;
      if (words[0] === 'part') {
        const name = words[1] ?? '', before = open;
        // A refused part is opened all the same, so its own strokes and its end are not reported again.
        open = { name, ops: [], width: 0, depth: 0, work: 0, placed: 0, level: 1 };
        opened = stroke;
        last = undefined;
        if (before) parts.set(before.name, before);
        if (words.length !== 2 || !nameForm.test(name)) refuse('syntax', 'one part name expected');
        if (before) refuse('part', 'part ' + before.name + ' has no end');
        if (parts.has(name)) refuse('part', 'there are two parts ' + name);
        if (parts.size >= maxParts) refuse('part', 'more than ' + maxParts + ' parts');
        continue;
      }
      if (words[0] === 'end') {
        if (words.length !== 1) refuse('syntax', 'not a stroke of the drawing language');
        const part = open ?? refuse('part', 'end without a part');
        open = last = undefined;
        // A part with a faulty stroke is known all the same, so its uses are not reported again.
        parts.set(part.name, part);
        if (!part.ops.length && !issues.length) refuse('part', 'part ' + part.name + ' is empty');
        continue;
      }
      if (words[0] === 'repeat') {
        const [n, dx, dy, dz] = numbers(words.slice(1), 4, -127, 127) as [number, number, number, number];
        if (n < 1) refuse('syntax', 'at least one copy expected');
        if (lost) continue;
        const before = last ?? refuse('part', 'nothing to repeat');
        if (before.rows.length >= maxRows) refuse('part', 'more than three repeats in a row');
        const more: Op = { ...before, rows: [...before.rows, [n, dx, dy, dz]] };
        const target = open ? open.ops : ops;
        target[target.length - 1] = last = more;
        add(before, n);
        continue;
      }
      if (words[0] === 'mirror') {
        if (open) refuse('part', 'mirror cannot stand in a part');
        const dir = axis(words[1]), size = dir ? depth : width;
        const [from, to] = words.length === 2 ? [0, size - 1] : numbers(words.slice(2), 2, 0, size - 1) as [number, number];
        ops.push({ stroke, word: 'mirror', dir, over: 0, box: [from, 0, 0, to, 0, 0], code: 0, rows: [],
          work: Math.ceil(width * depth * limits.height / 2), placed: 0 });
        last = undefined;
        count(ops.at(-1)!.work, 0);
        continue;
      }
      const op = read(text, stroke)!;
      if (op.part && op.part.level >= maxLevel && open) refuse('part', 'parts nested more than ' + maxLevel + ' deep');
      (open ? open.ops : ops).push(last = op);
      add(op, 1);
    } catch (error) {
      if (!(error instanceof Refused)) throw error;
      if (error.code === 'work') { issues.push({ code: 'work', text: 'stroke ' + stroke + ': ' + error.message, stroke }); break; }
      if (error.code === 'syntax' || !told.has(error.message))
        issues.push({ code: error.code, text: 'stroke ' + stroke + ': ' + error.message, stroke });
      told.add(error.message);
      if (typeof text !== 'string' || !text.startsWith('repeat ')) {
        last = undefined;
        lost = true;
      }
    }
  }
  if (open && issues.length < 8 && issues.at(-1)?.code !== 'work') issues.push({ code: 'part', text: 'part ' + open.name + ' has no end', stroke: opened });
  return { ops, issues, sorted };

  /** Count an operation, or `copies` more rows of one already counted. */
  function add(op: Op, copies: number) {
    let times = copies;
    for (const row of op.rows) times *= row[0] + 1;
    if (!open) { count(op.work * times, op.placed * times); return; }
    open.work += op.work * times;
    open.placed += op.placed * times;
    if (open.work > limits.writes || open.placed > limits.placed) tooMuch(open.work, open.placed);
    if (op.part) open.level = Math.max(open.level, op.part.level + 1);
    // The box of a part runs from 0 0 0 to its largest coordinates, copies included.
    const grown = open.ops.at(-1)!;
    let x = Math.max(grown.box[0], grown.box[3]) + grown.over, z = Math.max(grown.box[2], grown.box[5]) + grown.over;
    for (const row of grown.rows) { x += Math.max(0, row[0] * row[1]); z += Math.max(0, row[0] * row[3]); }
    open.width = Math.max(open.width, x + 1, 1);
    open.depth = Math.max(open.depth, z + 1, 1);
  }
  function count(cells: number, copies: number) {
    work += cells;
    placed += copies;
    if (work > limits.writes || placed > limits.placed) tooMuch(work, placed);
  }
  function tooMuch(cells: number, copies: number) {
    refuse('work', cells > limits.writes ? 'the drawing writes ' + cells + ' cells, at most ' + limits.writes
      : 'the drawing places ' + copies + ' strokes, at most ' + limits.placed);
  }
}

/** An upper bound for the cells one stroke touches. Every painter loop stays inside it. */
function workOf(shape: string, w: number, h: number, d: number) {
  switch (shape) {
    case 'walls': case 'crenels': return 2 * (w + d) * h;
    case 'hollow': return 2 * (w * d + (w + d) * h);
    case 'frame': return 4 * (w + h + d);
    case 'floor': case 'ceiling': return w * d;
    case 'line': return w + h + d;
    case 'stairs_up': return 5 * w * d;
    default: return w * h * d;
  }
}
