// The first step of a megabase: closed data that says what stands where. Pure, no provider, no game, no files.
// The desktop bundles this module. Protocol.java checks the same shape before it passes a plan on.
import { z } from 'zod';

export const planLimits = {
  minSide: 32, maxSide: 256, sections: 24, minSection: 3, maxSection: 48, maxHeight: 96,
  // Floor level of a section against the ground at the middle of the plot.
  lowest: -16, highest: 32, phases: 7, links: 8,
} as const;

/** Enclosed kinds need a covered room somebody can walk into. Open kinds only need their doorways clear. */
export const enclosedKinds = ['keep', 'hall', 'tower', 'house', 'storage', 'workshop', 'nether_hub'] as const;
export const openKinds = ['gate', 'wall', 'road', 'bridge', 'garden', 'farm', 'plaza'] as const;
export const sectionKinds = [...enclosedKinds, ...openKinds] as const;
export type SectionKind = typeof sectionKinds[number];
export const enclosed = (kind: SectionKind) => (enclosedKinds as readonly string[]).includes(kind);

const id = z.string().regex(/^[a-z][a-z0-9_]{0,23}$/);
// Words for people and for the next request. A closed alphabet keeps markup, paths and commands out of both.
const words = (max: number) => z.string().min(1).max(max).regex(/^[\p{L}\p{N}](?:[\p{L}\p{N} ,.;:'()&-]*[\p{L}\p{N}.)])?$/u);
const side = z.int().min(planLimits.minSide).max(planLimits.maxSide);
const span = z.int().min(planLimits.minSection).max(planLimits.maxSection);
const corner = z.int().min(0).max(planLimits.maxSide - planLimits.minSection);

export const PlanSection = z.strictObject({
  id, kind: z.enum(sectionKinds),
  // North-west floor corner, in blocks from the north-west corner of the plot.
  x: corner, y: z.int().min(planLimits.lowest).max(planLimits.highest), z: corner,
  width: span, depth: span, height: z.int().min(1).max(planLimits.maxHeight),
  // When the section opens: 1 site, 2 foundations and roads, 3 shells, 4 roofs, 5 interiors, 6 light, 7 grounds.
  phase: z.int().min(1).max(planLimits.phases),
  purpose: words(160),
  connects: z.array(id).max(planLimits.links).refine(list => new Set(list).size === list.length),
});
export type PlanSection = z.infer<typeof PlanSection>;

export const MasterPlan = z.strictObject({
  type: z.literal('masterplan'),
  name: words(40), style: words(200),
  width: side, depth: side,
  // The section where people arrive from outside.
  entrance: id,
  // Main wall, trim, roof and accents first. Every section draws mostly from these.
  palette: z.array(z.string().regex(/^[a-z][a-z0-9_]{0,63}$/)).min(3).max(12)
    .refine(list => new Set(list).size === list.length),
  sections: z.array(PlanSection).min(2).max(planLimits.sections),
});
export type MasterPlan = z.infer<typeof MasterPlan>;

export type PlanIssueCode = 'duplicate_section' | 'outside_plot' | 'overlap' | 'unknown_section' | 'not_touching'
  | 'level_gap' | 'unreachable' | 'no_entrance' | 'no_rooms' | 'blocked_entrance';
/** `text` is written here, from numbers and validated ids only. It is safe to show and to send back. */
export type PlanIssue = { code: PlanIssueCode; section?: string; text: string };

export type Side = 'north' | 'east' | 'south' | 'west';
/** The two high opening a section leaves for a neighbour, in the section's own cells. `y` is the lower air cell. */
export type Doorway = { to: string; side: Side; x: number; y: number; z: number; X: number; Y: number; Z: number };

const maxGap = 4;
const maxClimb = 12;
const opposite: Record<Side, Side> = { north: 'south', south: 'north', east: 'west', west: 'east' };

/** How two disjoint footprints face each other: the side of `a`, the free blocks between and the shared range. */
function facing(a: PlanSection, b: PlanSection) {
  const across = { from: Math.max(a.x, b.x), to: Math.min(a.x + a.width, b.x + b.width) - 1 };
  const along = { from: Math.max(a.z, b.z), to: Math.min(a.z + a.depth, b.z + b.depth) - 1 };
  if (across.from <= across.to && along.from > along.to) return {
    side: (b.z > a.z ? 'south' : 'north') as Side, gap: along.from - along.to - 1, ...across };
  if (along.from <= along.to && across.from > across.to) return {
    side: (b.x > a.x ? 'east' : 'west') as Side, gap: across.from - across.to - 1, ...along };
  return undefined;
}

function doorway(s: PlanSection, to: PlanSection, side: Side, from: number, end: number): Doorway {
  const across = side === 'north' || side === 'south';
  // Two wide where there is room. Both sections compute the same world cells.
  const middle = Math.floor((from + end) / 2) - (across ? s.x : s.z);
  const last = middle + (end - from >= 3 ? 1 : 0);
  const y = Math.max(s.y, to.y) - s.y + 1;
  const edge = side === 'north' || side === 'west' ? 0 : (across ? s.depth : s.width) - 1;
  return across ? { to: to.id, side, x: middle, y, z: edge, X: last, Y: y + 1, Z: edge }
    : { to: to.id, side, x: edge, y, z: middle, X: edge, Y: y + 1, Z: last };
}

/** Each connection once, whichever section named it. */
export function links(plan: MasterPlan): [PlanSection, PlanSection][] {
  const byId = new Map(plan.sections.map(s => [s.id, s]));
  const seen = new Set<string>();
  const result: [PlanSection, PlanSection][] = [];
  for (const a of plan.sections) for (const name of a.connects) {
    const b = byId.get(name);
    if (!b || b === a) continue;
    const key = a.id < b.id ? a.id + ' ' + b.id : b.id + ' ' + a.id;
    if (!seen.has(key)) { seen.add(key); result.push([a, b]); }
  }
  return result;
}

/** Openings of one section, agreed with its neighbours before either is drawn. */
export function doorways(plan: MasterPlan, section: string): Doorway[] {
  const result: Doorway[] = [];
  for (const [a, b] of links(plan)) {
    const face = facing(a, b);
    if (!face) continue;
    if (a.id === section) result.push(doorway(a, b, face.side, face.from, face.to));
    if (b.id === section) result.push(doorway(b, a, opposite[face.side], face.from, face.to));
  }
  return result;
}

/** Sides of a section that look at open ground along at least half of their length. */
export function openSides(plan: MasterPlan, s: PlanSection): Side[] {
  return (['north', 'east', 'south', 'west'] as const).filter(side => {
    const across = side === 'north' || side === 'south';
    const length = across ? s.width : s.depth;
    let free = 0;
    for (let i = 0; i < length; i++) {
      const x = across ? s.x + i : side === 'west' ? s.x - 1 : s.x + s.width;
      const z = across ? (side === 'north' ? s.z - 1 : s.z + s.depth) : s.z + i;
      if (!plan.sections.some(o => o !== s && x >= o.x && x < o.x + o.width && z >= o.z && z < o.z + o.depth)) free++;
    }
    return free * 2 >= length;
  });
}

/** Everything wrong with a parsed plan, most basic first and at most twelve reasons. Empty means it can be drawn. */
export function planIssues(plan: MasterPlan): PlanIssue[] {
  const issues: PlanIssue[] = [];
  const add = (code: PlanIssueCode, text: string, section?: string) => {
    if (issues.length < 12) issues.push({ code, text, ...(section && { section }) });
  };
  const byId = new Map<string, PlanSection>();
  for (const s of plan.sections) {
    if (byId.has(s.id)) add('duplicate_section', `Section ${s.id} appears twice`, s.id);
    byId.set(s.id, s);
    if (s.x + s.width > plan.width || s.z + s.depth > plan.depth) add('outside_plot',
      `Section ${s.id} ends at x ${s.x + s.width - 1} z ${s.z + s.depth - 1}, the plot at x ${plan.width - 1} z ${plan.depth - 1}`, s.id);
  }
  for (const [i, a] of plan.sections.entries()) for (const b of plan.sections.slice(i + 1)) {
    const x = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x);
    const z = Math.min(a.z + a.depth, b.z + b.depth) - Math.max(a.z, b.z);
    if (x > 0 && z > 0) add('overlap', `Sections ${a.id} and ${b.id} overlap by ${x} by ${z} blocks. Footprints may touch, never overlap`, b.id);
  }
  for (const s of plan.sections) for (const name of s.connects) if (name === s.id || !byId.has(name))
    add('unknown_section', `Section ${s.id} connects to ${name === s.id ? 'itself' : name + ', which does not exist'}`, s.id);
  if (!plan.sections.some(s => enclosed(s.kind))) add('no_rooms', 'No section has a room. Add a keep, hall, house or other building');
  const entrance = byId.get(plan.entrance);
  if (!entrance) add('no_entrance', `The entrance ${plan.entrance} is not a section`);
  else if (!openSides(plan, entrance).length)
    add('blocked_entrance', `The entrance ${entrance.id} is enclosed on every side. Put it on the outside of the base`, entrance.id);
  if (issues.length) return issues;
  const reach = new Map<string, string[]>(plan.sections.map(s => [s.id, []]));
  for (const [a, b] of links(plan)) {
    const face = facing(a, b);
    if (!face || face.gap > maxGap || face.to - face.from < 2) {
      add('not_touching', `Sections ${a.id} and ${b.id} connect but ${!face ? 'only meet at a corner or lie apart'
        : face.gap > maxGap ? `lie ${face.gap} blocks apart` : 'share fewer than 3 blocks'}. Let them share an edge of at least 3 blocks`, b.id);
      continue;
    }
    const climb = Math.abs(a.y - b.y);
    const low = a.y < b.y ? a : b;
    const most = face.gap ? 1 : maxClimb;
    if (climb > most || climb && low.height < climb + 3) {
      add('level_gap', `The floors of ${a.id} and ${b.id} differ by ${climb}. Use at most ${most} there and make ${low.id} at least ${Math.min(climb, most) + 3} high`, low.id);
      continue;
    }
    reach.get(a.id)!.push(b.id);
    reach.get(b.id)!.push(a.id);
  }
  const visited = new Set([plan.entrance]);
  for (const name of visited) for (const next of reach.get(name) ?? []) visited.add(next);
  for (const s of plan.sections) if (!visited.has(s.id))
    add('unreachable', `Nobody can walk from ${plan.entrance} to ${s.id}. Connect it to a section it touches`, s.id);
  return issues;
}

/** The order sections are drawn in: by phase, then outward from the entrance. */
export function drawingOrder(plan: MasterPlan): PlanSection[] {
  const rank = new Map([[plan.entrance, 0]]);
  const pairs = links(plan);
  for (const [name, depth] of rank) for (const [a, b] of pairs) {
    const next = a.id === name ? b.id : b.id === name ? a.id : undefined;
    if (next && !rank.has(next)) rank.set(next, depth + 1);
  }
  return plan.sections.toSorted((a, b) => a.phase - b.phase || (rank.get(a.id) ?? 99) - (rank.get(b.id) ?? 99)
    || (a.id < b.id ? -1 : 1));
}

const facts = z.string().max(160).regex(/^[a-z0-9_ .,=-]*$/);
/** What one drawing request needs to know about the whole. Built from an accepted plan, never by hand. */
export const SectionBrief = z.strictObject({
  base: MasterPlan.shape.name, style: MasterPlan.shape.style, palette: MasterPlan.shape.palette,
  section: PlanSection.omit({ connects: true }), entrance: z.boolean(),
  // Each opening is "side neighbour x y z X Y Z" in the cells of this section.
  doorways: z.array(z.string().regex(/^(?:north|east|south|west) [a-z][a-z0-9_]{0,23}(?: (?:0|[1-9]\d?)){6}$/)).max(planLimits.sections),
  open: z.array(z.enum(['north', 'east', 'south', 'west'])).max(4),
  // Neighbours on any side with their footprint relative to this section, top level and drawn edge if there is one.
  neighbours: z.array(z.strictObject({ id, kind: PlanSection.shape.kind, at: facts, edge: facts.optional() })).max(planLimits.sections),
});
export type SectionBrief = z.infer<typeof SectionBrief>;

type Cell = { x: number; y: number; z: number; item: string };

/** The wall a drawn neighbour already shows to this section: its common blocks and how high it stands. */
function edgeOf(cells: readonly Cell[], s: PlanSection, side: Side) {
  const counts = new Map<string, number>();
  let top = 0;
  for (const c of cells) {
    if (side === 'north' ? c.z !== 0 : side === 'south' ? c.z !== s.depth - 1 : side === 'west' ? c.x !== 0 : c.x !== s.width - 1) continue;
    counts.set(c.item, (counts.get(c.item) ?? 0) + 1);
    top = Math.max(top, c.y + 1);
  }
  const main = [...counts].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, 3).map(([item]) => item);
  return main.length ? `edge ${top} high in ${main.join(' ')}`.slice(0, 160) : undefined;
}

/** `drawn` holds the cells of sections already accepted, by id. */
export function sectionBrief(plan: MasterPlan, name: string, drawn?: ReadonlyMap<string, readonly Cell[]>): SectionBrief {
  const s = plan.sections.find(row => row.id === name);
  if (!s) throw Error('Unknown section');
  const { connects: _, ...section } = s;
  const neighbours = plan.sections.flatMap(o => {
    const face = o === s ? undefined : facing(s, o);
    if (!face || face.gap > 8) return [];
    const cells = drawn?.get(o.id);
    const edge = cells && edgeOf(cells, o, opposite[face.side]);
    const start = face.side === 'north' || face.side === 'south' ? s.x : s.z;
    return [{ id: o.id, kind: o.kind, at: `${face.side} gap ${face.gap} from ${face.from - start} to ${face.to - start
      } floor ${o.y - s.y} height ${o.height}`, ...(edge && { edge }) }];
  });
  return SectionBrief.parse({ base: plan.name, style: plan.style, palette: plan.palette, section,
    entrance: plan.entrance === name, open: openSides(plan, s), neighbours,
    doorways: doorways(plan, name).map(d => [d.side, d.to, d.x, d.y, d.z, d.X, d.Y, d.Z].join(' ')) });
}
