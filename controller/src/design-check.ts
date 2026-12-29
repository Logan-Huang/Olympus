import { z } from 'zod';
import { DrawingAction, designLimits, type Action, type Offer } from './contracts.js';
import { housePrompt, planFormat, planPrompt, studioPrompt } from './architect.js';
import { drawingBlocks, drawingLimits, reviewDrawing, type Box, type Drawing, type DrawingOptions, type ReviewedDrawing } from './house-drawing.js';
import { enclosed, MasterPlan, planIssues } from './masterplan.js';
import { gradeDrawing } from './drawing-grade.js';
import { DesignRefused, maxDesignMs } from './queue.js';
import type { ReasoningInput } from './reasoning.js';
import type { StudioOrder } from './studio-order.js';

type DesignInput = Pick<ReasoningInput, 'house' | 'order'>;
/** `advice` is worth one more request but no reason to refuse the design. `score` compares two sound answers. */
export type Verdict = { action: Action; advice: string[]; score: number };
/** Below this grade, or with this many hints, a Studio design is worth one request for something better. */
const plain = { score: 70, hints: 3 };

/** How long one design may take with its repairs. The server waits five seconds longer. */
export const designTime = { house: maxDesignMs, studio: maxDesignMs } as const;
export const designBudget = (input: DesignInput) => input.house ? designTime.house : designTime.studio;

const drawingFormat = z.toJSONSchema(z.strictObject({ action: DrawingAction }), { target: 'draft-7' });
export const designFormat = (input: DesignInput) => input.order?.kind === 'plan' ? planFormat : drawingFormat;
export function designSystem({ order }: DesignInput) {
  return !order ? housePrompt(drawingLimits.house) : order.kind === 'plan' ? planPrompt(order) : studioPrompt(order, drawingLimits.studio);
}

/** What did not have the required shape. Field names come from the schema, never from the answer. */
function shapeReasons(error: z.ZodError) {
  const reasons = error.issues.slice(0, 8).map(issue => {
    const [first, index, field] = issue.path.slice(1);
    if (issue.code === 'unrecognized_keys') return 'A field that does not belong to the format';
    if (first === 'strokes' && typeof index === 'number') return `Stroke ${index + 1} is not written in the drawing language`;
    if (first === 'strokes') return `Use 1 to ${designLimits.strokes} strokes and fewer than ${designLimits.answer} characters`;
    if (first === 'sections' && typeof index === 'number') return `Section ${index + 1}: ${typeof field === 'string' ? field : 'its shape'} is missing or outside the allowed form`;
    return typeof first === 'string' ? `${first} is missing or outside the allowed form` : 'The answer is not one design object';
  });
  return [...new Set(reasons)];
}

/** Bounded, printable and still the model's own design. Only ever shown to the model again. */
function quote(value: unknown) {
  const text = JSON.stringify(value);
  return text && text.length <= designLimits.answer ? text.replace(/[^\x20-\x7e]/gu, '') : undefined;
}

function overdrawn(bill: Readonly<Record<string, number>>, limit: (item: string) => number) {
  const reasons: string[] = [];
  for (const [item, count] of Object.entries(bill)) {
    const most = limit(item);
    if (count > most && reasons.length < 8) reasons.push(`${count} ${item} used, at most ${most} available`);
  }
  return reasons;
}

const itemOf = (block: string) => drawingBlocks.get(block)?.item ?? block;

function limits(offer: Offer) {
  const most = new Map<string, number>();
  for (const line of offer) for (const block of line.blocks) {
    const item = itemOf(block);
    most.set(item, Math.max(most.get(item) ?? 0, line.limit ?? Infinity));
  }
  return most;
}

/** What the design must fit: the shipped limits, the offered blocks and, for a section, its doorways and kind. */
function drawingOptions({ house, order }: DesignInput): DrawingOptions {
  if (house) return { limits: 'house', allowed: house.offer ? house.offer.flatMap(line => line.blocks) : house.materials };
  const section = order?.section;
  return { limits: section ? 'section' : 'studio', ...(order?.offer && { allowed: order.offer.flatMap(line => line.blocks) }),
    ...(section && { open: !enclosed(section.section.kind), doorways: section.doorways.map(text => text.split(' ').slice(2).map(Number) as unknown as Box) }) };
}

const container = /^(?:chest|barrel|trapped_chest|(?:[a-z]+_)*copper_chest)(?:\[|$)/;
/** At most this many cells are cleared to put a drawing right. Each costs one stroke. */
const maxCleared = 64;

/**
 * Loose blocks and chests under the open sky, taken out with strokes of the same language. Every later check reads the
 * same drawing, so nothing depends on a rule that only stands here.
 */
function mended(drawing: Drawing, options: DrawingOptions, review: ReviewedDrawing, loose: number): Drawing | undefined {
  const spare = drawingLimits[options.limits ?? 'studio'].strokes - drawing.strokes.length;
  const { width, depth, height } = review, plane = width * depth;
  const swept = review.issues.length ? reviewDrawing(drawing, { ...options, forgive: loose }) : review;
  if (swept.issues.length || !plane) return undefined;
  const cleared: string[] = [];
  const outside = new Uint8Array(plane).fill(1);
  // From the top down, so that each column knows whether something covers it.
  for (let i = plane * height - 1; i >= 0; i--) {
    const before = review.cells[i] ?? 0, after = swept.cells[i] ?? 0, column = i % plane;
    if (before > 1 && (after < 2 || outside[column] && container.test(swept.palette[after] ?? ''))) {
      if (cleared.length >= Math.min(maxCleared, spare)) return undefined;
      const cell = `${i % width} ${Math.floor(i / plane)} ${Math.floor(i / width) % depth}`;
      cleared.push(`air ${cell} ${cell}`);
    } else if (after > 1) outside[column] = 0;
  }
  return cleared.length ? { ...drawing, strokes: [...drawing.strokes, ...cleared] } : drawing;
}

/** A torch in every dark room, where the review says that one can stand. A large room gets more in the next round. */
function lit(drawing: Drawing, options: DrawingOptions, review: ReviewedDrawing): Drawing {
  if (options.allowed && !options.allowed.includes('torch')) return drawing;
  const most = drawingLimits[options.limits ?? 'studio'].strokes;
  let best = drawing, seen = review;
  for (let round = 0; round < 3; round++) {
    const torches = seen.advice.flatMap(({ code, text }) => {
      const cell = code === 'dark' && /a torch can stand at (\d{1,3} \d{1,3} \d{1,3})$/.exec(text)?.[1];
      return cell ? [`torch ${cell} ${cell}`] : [];
    });
    if (!torches.length || best.strokes.length + torches.length > most) break;
    const next = { ...best, strokes: [...best.strokes, ...torches] };
    seen = reviewDrawing(next, options);
    if (seen.issues.length) break;
    best = next;
  }
  return best;
}

/** The only way an answer becomes a design. Throws `DesignRefused` with reasons that can be sent back and shown. */
export function reviewDesign(input: DesignInput, value: unknown): Verdict {
  const { house, order } = input;
  // Some answers leave out the outer object. The design inside it is judged by the same schema.
  const wrapped = value && typeof value === 'object' && !Array.isArray(value) && 'type' in value ? { action: value } : value;
  const inner = wrapped && typeof wrapped === 'object' && 'action' in wrapped ? wrapped.action : undefined;
  if (order?.kind === 'plan') return reviewPlan(order, wrapped, inner);
  const parsed = z.strictObject({ action: DrawingAction }).safeParse(wrapped);
  if (!parsed.success) throw new DesignRefused(shapeReasons(parsed.error), quote(inner));
  const drawing = parsed.data.action;
  if (order && (drawing.width !== order.width || drawing.depth !== order.depth))
    throw new DesignRefused([`The plot is ${order.width} by ${order.depth}, the drawing ${drawing.width} by ${drawing.depth}`], quote(drawing));
  const options = drawingOptions(input);
  const offer = house?.offer ?? order?.offer;
  const known = offer && limits(offer);
  const stock = (item: string) => known ? known.get(item) ?? 0 : !house || house.gatherable.includes(item) ? Infinity : house.stock[item] ?? 0;
  const judge = (candidate: Drawing) => {
    const review = reviewDrawing(candidate, options);
    const reasons = review.issues.map(issue => issue.text);
    if (!reasons.length) reasons.push(...overdrawn(review.bill, stock));
    const most = order?.section?.section.height;
    if (most && review.height > most) reasons.push(`The section may be ${most} layers high, the drawing has ${review.height}`);
    return { review, reasons };
  };
  const accept = (candidate: Drawing, review: ReviewedDrawing): Verdict => {
    const bright = lit(candidate, options, review);
    const again = bright === candidate ? undefined : judge(bright);
    return again && !again.reasons.length ? { action: bright, ...assess(input, again.review) } : { action: candidate, ...assess(input, review) };
  };
  const { review, reasons } = judge(drawing);
  if (drawing.title) {
    if (reasons.length) throw new DesignRefused(reasons.slice(0, 8), quote(drawing));
    return { action: drawing, ...assess(input, review) };
  }
  // A few loose blocks or a chest in the garden are no reason to ask again.
  const small = mended(drawing, options, review, 4);
  if (small) {
    const again = small === drawing ? { review, reasons } : judge(small);
    if (!again.reasons.length) return accept(small, again.review);
  }
  if (!reasons.length) return accept(drawing, review);
  const large = mended(drawing, options, review, maxCleared);
  throw new DesignRefused(reasons.slice(0, 8), quote(drawing), large && !judge(large).reasons.length ? large : undefined);
}

/** What a sound Studio design still lacks. */
function assess({ house, order }: DesignInput, review: ReviewedDrawing): Pick<Verdict, 'advice' | 'score'> {
  // The first sound house is taken as it is. The crew is waiting and every request is the owner's.
  if (house) return { advice: [], score: 0 };
  const reasons = review.advice.map(remark => remark.text);
  const kind = order?.section?.section.kind;
  let chests = 0;
  for (const [item, count] of Object.entries(review.bill)) if (container.test(item)) chests += count;
  const floor = review.storeys.reduce((sum, storey) => sum + storey.floor, 0);
  const wanted = kind === 'storage' ? 8 : (!kind || enclosed(kind)) && floor >= 12 ? floor >= 120 ? 4 : 2 : 0;
  if (chests < wanted) reasons.push(`Only ${chests} chests or barrels. Put at least ${wanted} indoors, with free space above and in front`);
  const { score, hints } = gradeDrawing(review, { open: !!kind && !enclosed(kind), joined: !!kind });
  const lacks = reasons.length;
  if (score < plain.score || hints.length >= plain.hints) reasons.push(...hints.map(hint => hint.text));
  // Crews light yards and flat roofs themselves, so these alone are not worth a request.
  if (reasons.length) reasons.push(...review.night.map(remark => remark.text));
  return { advice: reasons.slice(0, 8), score: score - 10 * lacks };
}

function reviewPlan(order: StudioOrder, wrapped: unknown, inner: unknown): Verdict {
  const parsed = z.strictObject({ action: MasterPlan }).safeParse(wrapped);
  if (!parsed.success) throw new DesignRefused(shapeReasons(parsed.error), quote(inner));
  const plan = parsed.data.action;
  const reasons = plan.width !== order.width || plan.depth !== order.depth
    ? [`The plot is ${order.width} by ${order.depth}, the plan ${plan.width} by ${plan.depth}`] : [];
  reasons.push(...planIssues(plan).map(issue => issue.text));
  if (order.offer) {
    const known = limits(order.offer);
    const missing = plan.palette.filter(block => !known.has(itemOf(block)));
    if (missing.length) reasons.push('Not offered: ' + missing.join(', ') + '. Choose the palette from the offer');
  }
  if (reasons.length) throw new DesignRefused(reasons.slice(0, 12), quote(plan));
  const stores = plan.sections.some(s => s.kind === 'storage' && enclosed(s.kind));
  return { action: plan, score: stores ? 1 : 0, advice: stores ? [] : ['There is no storage section. Add a roofed storage hall near the middle in phase 2'] };
}
