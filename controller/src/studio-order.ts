import { designLimits, Offer } from './contracts.js';
import { drawingBlocks } from './house-drawing.js';
import { planLimits, SectionBrief } from './masterplan.js';

/** One owner request from Design Studio, read back into closed fields. Pure text handling, no provider. */
export interface StudioOrder {
  kind: 'drawing' | 'section' | 'plan';
  width: number;
  depth: number;
  /** The owner's words. Design preferences only. */
  brief: string;
  section?: SectionBrief;
  map?: string[];
  samples?: string;
  safe?: string;
  offer?: Offer;
}

const separator = ' · ';
const ids = /^[a-z][a-z0-9_]{0,63}$/;
/** Every block of a family, for requests written without a live server. */
const families = new Map<string, string[]>();
for (const [id, { family }] of drawingBlocks) families.set(family, [...families.get(family) ?? [], id]);

/** Tokens are block ids, `family:name` for everything in a family, or `id=count` for a hard count. */
function readOffer(state: Offer[number]['state'], tokens: Iterable<string>): Offer | undefined {
  const free = new Map<string, string[]>();
  const lines: Offer = [];
  for (const token of tokens) {
    const [name = '', count] = token.split('=');
    if (count !== undefined) {
      if (!ids.test(name) || !/^\d{1,4}$/u.test(count)) return undefined;
      lines.push({ family: name, state: 'in_stock', blocks: [name], limit: Math.min(4096, Number(count)) });
    } else if (name.startsWith('family:')) {
      const family = name.slice(7);
      if (!ids.test(family)) return undefined;
      const blocks = families.get(family);
      if (blocks?.length) lines.push({ family, state, blocks: [...blocks] });
    } else if (ids.test(name)) free.set('local', [...free.get('local') ?? [], name]);
    else return undefined;
  }
  for (const [family, blocks] of free) lines.unshift({ family, state, blocks });
  return lines;
}

/**
 * `Studio draft Custom 48x40 · brief · Map … · Drawing`, the same with a section of a megabase, or
 * `Studio master plan 128x128 · brief · … · Plan`. Measured fields stand at the end, so they are read from there and
 * the owner's words can never replace them.
 */
export function studioOrder(instruction: string): StudioOrder | undefined {
  if (instruction.length > designLimits.request) return undefined;
  const parts = instruction.split(separator);
  const head = /^Studio (draft Custom|master plan) ([1-9]\d{0,2})x([1-9]\d{0,2})$/u.exec(parts.shift() ?? '');
  const last = parts.pop();
  if (!head || !parts.length) return undefined;
  const plan = head[1] === 'master plan';
  if (last !== (plan ? 'Plan' : 'Drawing')) return undefined;
  const order: StudioOrder = { kind: plan ? 'plan' : 'drawing', width: Number(head[2]), depth: Number(head[3]), brief: '' };
  const seen = new Set<string>();
  const offer: Offer = [];
  while (parts.length > 1) {
    const text = parts.at(-1)!;
    const field = /^(Map|Local samples|Allowed|Safe|Stock|Obtainable|Discovered)(?: |$)/u.exec(text)?.[1];
    if (!field || seen.has(field)) break;
    const rest = text.slice(field.length + 1);
    if (field === 'Map') {
      const rows = rest.split(' ');
      if (rows.length !== 13 || rows.some(row => !/^[0-9a-zWLT?]{13}$/u.test(row))) break;
      order.map = rows;
    } else if (field === 'Local samples') {
      if (!/^[a-z0-9 ]{1,80}$/u.test(rest)) break;
      order.samples = rest;
    } else if (field === 'Safe') {
      if (!/^x \d{1,3}\.\.\d{1,3} z \d{1,3}\.\.\d{1,3}$/u.test(rest)) break;
      order.safe = rest;
    } else {
      const state = field === 'Discovered' ? 'discovered' : field === 'Stock' ? 'in_stock' : 'obtainable';
      const lines = readOffer(state, new Set(rest.split(' ').filter(Boolean)));
      if (!lines) break;
      offer.unshift(...lines);
    }
    seen.add(field);
    parts.pop();
  }
  if (offer.length) {
    const checked = Offer.safeParse(offer);
    if (!checked.success) return undefined;
    order.offer = checked.data;
  }
  if (!plan && parts[0]!.startsWith('Section {')) {
    let raw: unknown;
    try { raw = JSON.parse(parts.shift()!.slice(8)); } catch { return undefined; }
    const section = SectionBrief.safeParse(raw);
    if (!section.success || section.data.section.width !== order.width || section.data.section.depth !== order.depth) return undefined;
    order.kind = 'section';
    order.section = section.data;
  }
  order.brief = parts.join(separator).trim();
  const [least, most] = plan ? [planLimits.minSide, planLimits.maxSide]
    : order.section ? [planLimits.minSection, planLimits.maxSection] : [7, 128];
  if (Math.min(order.width, order.depth) < least || Math.max(order.width, order.depth) > most
      || !order.brief && !order.section) return undefined;
  return order;
}
