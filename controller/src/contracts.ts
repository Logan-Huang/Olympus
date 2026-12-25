import { z } from 'zod';
import { slots } from './profiles.js';
import { ConceptCode } from './concept.js';
import { strokePattern } from './house-drawing.js';
import { MasterPlan } from './masterplan.js';
import { Technical } from './technical.js';

/**
 * Byte and character bounds of one design on its way from the owner to the provider and back. Java has the same numbers.
 * The offer holds the whole block table: a world that has seen everything must not lose blocks its crew can make.
 */
export const designLimits = {
  request: 8000, frame: 98_304, answer: 48_000, strokes: 512, stroke: 200,
  offerLines: 128, offerBlocks: 1200, detail: 240,
} as const;

export const IdSchema = z.uuid().regex(/^[0-9a-f-]+$/);
export const consoleId = '00000000-0000-4000-8000-000000000001';
const Player = z.string().regex(/^(?:[a-zA-Z0-9_]{1,16}|AI\.[a-zA-Z0-9_]{1,13})$/);
const Item = z.string().max(64).regex(/^[a-z][a-z0-9_]*$/);
const Position = {
  x: z.int().min(-29_999_984).max(29_999_984),
  y: z.int().min(-64).max(319),
  z: z.int().min(-29_999_984).max(29_999_984),
};

function plainText(text: string) {
  return !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}§]/u.test(text);
}

export const ActionKindSchema = z.enum(['wait', 'follow', 'collect_logs', 'craft', 'place', 'speak', 'design']);
export type ActionKind = z.infer<typeof ActionKindSchema>;

const Placement = z.strictObject({ item: Item, ...Position });
const Speech = z.string().min(1).max(160).refine(text =>
  plainText(text) && text.trim() === text && !/[/\\]/u.test(text.normalize('NFKC')));

export const Style = z.enum(['medieval', 'nordic', 'rustic', 'japanese', 'modern', 'greek', 'gothic', 'fantasy',
  'watchtower', 'lodge']);
export const StudioStyle = z.enum(['hearth', 'hearthwest', 'tide', 'tidewest', 'briar', 'briarwest']);
export const HouseStyle = z.enum([...Style.options, ...StudioStyle.options]);
export const StudioDecor = z.strictObject({
  facade: z.enum(['clock','rose','timber']), skyline: z.enum(['grand','twin','country']),
  garden: z.enum(['rose','meadow','lavender']),
});
export const Wood = z.enum(['oak', 'spruce', 'birch', 'jungle', 'acacia', 'dark_oak', 'mangrove', 'cherry',
  'pale_oak', 'poplar', 'crimson', 'warped', 'bamboo']);
export const MaterialChoices = z.strictObject({
  panels: z.array(Item).max(4096), tiles: z.array(Item).max(4096), woods: z.array(Wood).max(Wood.options.length),
});
export type MaterialChoices = z.infer<typeof MaterialChoices>;
const groupId = z.int().min(0).max(31);
export const Design = z.strictObject({
  type: z.literal('design'), style: HouseStyle, wood: Wood, width: z.int().min(5).max(64),
  depth: z.int().min(5).max(64), turns: z.literal([-1, 0, 1, 2, 3]),
  roof: z.enum(['cobblestone', 'cobbled_deepslate']).optional(),
  plot: z.int().min(0).max(3).optional(),
  // Only a vote on a surveyed plot: put a Nether portal beside the finished house.
  portal: z.boolean().optional(),
  studio: StudioDecor.optional(),
  finish: z.strictObject({panel:Item, tile:Item}).optional(),
  concept: ConceptCode.optional(),
  district: z.array(groupId).min(1).max(12).refine(order => new Set(order).size === order.length).optional(),
}).refine(d => {
  const studio = StudioStyle.safeParse(d.style).success;
  if (d.portal !== undefined && d.plot === undefined) return false;
  if (d.district) return studio && d.width === 7 && d.depth === 7 && d.turns === -1
    && d.plot === undefined && !d.roof && !d.studio && !d.finish && !d.concept;
  if (d.concept && !d.studio) return false;
  if (d.studio && (!studio || d.plot !== undefined || d.roof !== undefined)) return false;
  if (d.finish && (!studio || (!d.studio && d.plot === undefined))) return false;
  if (d.plot !== undefined && d.roof !== undefined) return false;
  if (d.roof !== undefined && (d.width !== 11 || d.depth !== 7)) return false;
  if (studio && d.studio && d.turns===0 && d.width>=7 && d.depth>=7) return true;
  if (studio) return d.width === 15 ? d.depth === 9 : (d.width === 7 || d.width === 11) && d.depth === 7;
  if (d.style === 'lodge') return d.width === 15 && d.depth === 9;
  if (d.style === 'watchtower') return d.width === 7 && d.depth === 7;
  if (d.width === 11) return d.depth === 7;
  return (d.width===5 || d.width===7) && d.depth<=7;
});
export type Design = z.infer<typeof Design>;
const Speak = z.strictObject({ type: z.literal('speak'), text: Speech });
export const Gameplay = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('wait') }),
  z.strictObject({ type: z.literal('follow'), player: Player }),
  z.strictObject({ type: z.literal('collect_logs'), count: z.int().min(1).max(64) }),
  z.strictObject({ type: z.literal('craft'), recipe: Item, times: z.int().min(1).max(64) }),
  z.strictObject({ type: z.literal('place'), ...Placement.shape }),
  Speak,
]);
const drawingSide = z.int().min(3).max(128);
export const DrawingAction = z.strictObject({
  type:z.literal('drawing'), title:z.string().regex(/^[A-Za-z0-9][A-Za-z0-9 '-]{0,63}$/).optional(), width:drawingSide, depth:drawingSide,
  strokes:z.array(z.string().max(designLimits.stroke).regex(strokePattern)).min(1).max(designLimits.strokes)
    .refine(list => list.reduce((total, stroke) => total + stroke.length + 3, 0) <= designLimits.answer - 100),
});
/** A design that never became a drawing, with the reason in words written here. Never a model's text. */
export const Refusal = z.strictObject({
  type: z.literal('refused'), tries: z.int().min(0).max(3),
  code: z.enum(['drawing', 'limit', 'session', 'grant', 'timeout', 'unavailable']),
  detail: z.string().min(1).max(designLimits.detail).refine(plainText),
});
export type Refusal = z.infer<typeof Refusal>;
export const SchematicAction=z.strictObject({
  type:z.literal('schematic'),width:z.int().min(5).max(120),depth:z.int().min(5).max(120),
  file:z.string().min(28).max(30_000).base64(),
});
export const ActionSchema = z.discriminatedUnion('type',
  [...Gameplay.options, Design, Technical, DrawingAction, SchematicAction, MasterPlan, Refusal]);
export type Action = z.infer<typeof ActionSchema>;
export const PlanSchema = z.strictObject({ action: ActionSchema });
export const GameplayPlan = z.strictObject({ action: Gameplay });
export const DialoguePlan = z.strictObject({ action: Speak });
export const ArchitecturePlan = z.strictObject({ action: Design });

const Scope = { worldId: IdSchema, agentId: IdSchema };
const Reference = { ...Scope, requestId: IdSchema };
const Alias = z.string().regex(/^[a-zA-Z0-9_]{1,13}$/);
export const ObservationSchema = z.strictObject({
  ...Scope,
  alias: Alias,
  team: z.array(z.strictObject({ alias: Alias, task: z.string().regex(/^[a-z][a-z0-9_]{0,39}$/u) }))
    .max(slots.length).refine(entries => new Set(entries.map(row => row.alias.toLowerCase())).size === entries.length).optional(),
  health: z.number().min(0).max(20),
  food: z.int().min(0).max(20),
  // What the player itself can tell a friend. Optional, so an older server keeps working.
  scene: z.strictObject({
    dimension: z.enum(['overworld', 'nether', 'end']), night: z.boolean(),
    wearing: z.array(Item).max(6), doing: z.string().min(1).max(120).refine(plainText).optional(),
  }).optional(),
  inventory: z.record(Item, z.int().min(0).max(4096))
    .refine(items => Object.keys(items).length <= 64).default({}),
  visiblePlayers: z.array(Player).max(64).default([]),
  recipes: z.array(Item).max(128).default([]),
  placements: z.array(Placement).max(64).default([]),
  allowedActions: z.array(ActionKindSchema).max(6).default(['wait']),
});
export type Observation = z.input<typeof ObservationSchema>;
export type ValidatedObservation = z.output<typeof ObservationSchema>;

function ordinaryText(text: string) {
  return plainText(text) && text.trim() !== '' && !text.normalize('NFKC').trimStart().startsWith('/');
}
export const CommandSchema = z.strictObject({
  requestId: IdSchema,
  ownerId: IdSchema,
  ownerName: Player.optional(),
  instruction: z.string().min(1).max(512).refine(ordinaryText),
  observation: ObservationSchema,
});
export type OwnerCommand = z.input<typeof CommandSchema>;

// Relative, observed terrain only. Outer approach lanes can be unsampled.
const offset = z.int().min(-2).max(2);
const stock = z.int().min(0).max(4096);
const plot = z.strictObject({
  east: offset, up: z.int().min(-1).max(1), south: offset,
  rows: z.array(z.string().regex(/^[.?123FT]{5,15}$/u)).min(8).max(12),
  overlap: stock, blocks: z.int().min(1).max(4096), effort: stock,
}).refine(p => p.overlap * 10 <= 3 * p.blocks && Math.abs(p.east) + Math.abs(p.south) <= 2);
export const Site = z.strictObject({
  width: Design.shape.width, depth: Design.shape.depth, turns: z.literal([0, 1, 2, 3]), wood: Wood,
  styles: z.array(HouseStyle).min(1).max(6),
  stage: z.enum(['early', 'middle', 'late']), earth: stock, boards: stock, stone: stock,
  district: z.boolean(), plots: z.array(plot).min(1).max(4),
  resources: z.strictObject({
    columns: stock, sand: stock, redSand: stock, rock: stock, trees: stock, timber: Wood.optional(),
  }).refine(r => r.sand + r.redSand + r.rock + r.trees <= r.columns).optional(),
  shell: z.enum(['sandstone', 'red_sandstone']).optional(),
  surroundings: z.array(z.string().length(13).regex(/^[0-9a-zWLT?]{13}$/u)).length(13).optional(),
  // Present only when the crew could also put a Nether portal beside this house.
  portal: z.literal(true).optional(),
}).refine(s => s.styles.every(style => Design.safeParse({ type: 'design', width: s.width, depth: s.depth,
  wood: s.wood, turns: s.turns, style }).success) && s.plots.every(p =>
  p.rows.length === s.depth + 3 && p.rows.every((row, i) => row.length === s.width
    && (i === 0 || !row.includes('?')) && (i >= 3 || !row.includes('T')))));
export type Site = z.infer<typeof Site>;
/** What the crew knows, can get and holds, by family. A limit counts for each block of its line separately. */
export const Offer = z.array(z.strictObject({
  family: Item, state: z.enum(['discovered', 'obtainable', 'in_stock']),
  blocks: z.array(Item).min(1).max(designLimits.offerBlocks),
  note: z.string().min(1).max(96).regex(/^[\p{L}\p{N} ,.;:'()-]+$/u).optional(),
  limit: stock.optional(),
})).max(designLimits.offerLines).refine(lines =>
  lines.reduce((total, line) => total + line.blocks.length, 0) <= designLimits.offerBlocks);
export type Offer = z.infer<typeof Offer>;
const offered = z.array(Item).max(designLimits.offerBlocks);
export const HouseSurvey = z.strictObject({
  resources: Site.shape.resources.unwrap().refine(r=>r.columns>0), surroundings: Site.shape.surroundings.unwrap(),
  materials: offered.min(1), gatherable: offered,
  stock: z.record(Item, stock).refine(items => Object.keys(items).length <= designLimits.offerBlocks),
  homes:stock, portal:z.boolean(), offer: Offer.optional(),
});
export type HouseSurvey = z.infer<typeof HouseSurvey>;

// Only surveyed segments relative to the requested center. Group membership comes from Java.
const horizontal = z.int().min(-96).max(96);
const point = z.strictObject({ east: horizontal, up: z.int().min(-32).max(32), south: horizontal });
export const District = z.strictObject({
  stage: Site.shape.stage, wood: Wood, boards: stock, stone: stock,
  focus: z.enum(['town', 'wall', 'bridge', 'path', 'detail']),
  surroundings: Site.shape.surroundings,
  homes: z.array(point).max(32),
  candidates: z.array(point.extend({
    kind: z.enum(['road', 'wall', 'bridge', 'lamps', 'garden', 'bench', 'porch']),
    endEast: horizontal, endSouth: horizontal, effort: stock, group: groupId,
  })).min(1).max(64),
}).refine(d => d.focus === 'town' || d.focus === 'detail' || d.candidates.some(c => c.group === 0));
export type District = z.infer<typeof District>;

// A Studio request may use a granted slot without a player session. This shape
// is deliberately unavailable on the gameplay, dialogue and situation routes.
const StudioSlot = z.strictObject({ ...Scope, alias: Alias, studioOnly: z.literal(true) });
export type StudioSlot = z.output<typeof StudioSlot>;
export const ArchitectureCommand = CommandSchema.extend({
  // A design request also carries the map, the offers and, for a megabase, what the neighbours look like.
  instruction: z.string().min(1).max(designLimits.request).refine(ordinaryText), offer: Offer.optional(),
  observation: z.union([ObservationSchema, StudioSlot]),
  site: Site.optional(), palette: MaterialChoices.optional(), district: District.optional(), house: HouseSurvey.optional(),
  preview:z.literal(true).optional(),
  // Why the server could not use the design before this one. Written by its checks.
  problem: z.string().min(1).max(designLimits.detail).refine(plainText).optional(),
}).refine(c => (!c.district || (!c.site && !c.palette)) && (!(c.house || c.preview) || (!c.site && !c.district && !c.palette)) && (!c.problem || !!c.house));

export const ProposalSchema = z.strictObject({
  ...Reference,
  action: ActionSchema,
  source: z.enum(['deterministic', 'ollama', 'api', 'chatgpt', 'fallback']),
}).refine(p => p.source === 'chatgpt' ? p.action.type !== 'refused'
  : p.action.type !== 'schematic' && p.action.type !== 'drawing' && p.action.type !== 'masterplan' && (p.action.type !== 'design' || !p.action.district)
    && (p.action.type !== 'refused' || p.source === 'fallback'));
export type Proposal = z.infer<typeof ProposalSchema>;

export const OutcomeSchema = z.strictObject({
  ...Reference,
  status: z.enum(['succeeded', 'failed', 'cancelled']),
  detail: z.string().min(1).max(512).refine(plainText),
});
export type Outcome = z.infer<typeof OutcomeSchema>;

export const MemoryQuerySchema = z.strictObject({
  ...Scope,
  query: z.string().max(512).refine(plainText),
  limit: z.int().min(1).max(32).default(6),
});
export type MemoryQuery = z.input<typeof MemoryQuerySchema>;

export const MemoryInputSchema = z.strictObject({
  ...Scope,
  category: z.enum(['episodic', 'semantic', 'spatial', 'procedural', 'settlement']),
  source: z.string().min(1).max(120).refine(plainText),
  text: z.string().min(1).max(1024).refine(text => plainText(text) && text.trim() !== ''),
  confidence: z.number().min(0).max(1),
  importance: z.number().min(0).max(1),
});
export type MemoryInput = z.infer<typeof MemoryInputSchema>;

export const MemorySchema = MemoryInputSchema.extend({
  id: IdSchema,
  createdAt: z.int().nonnegative(),
  updatedAt: z.int().nonnegative(),
  occurrences: z.int().positive(),
  score: z.number(),
});
export type Memory = z.infer<typeof MemorySchema>;

export class CommandError extends Error {
  constructor(readonly code: 'unauthorized' | 'conflict') {
    super(code === 'unauthorized' ? 'Unauthorized owner' : 'Request ID reused with different input');
    this.name = 'CommandError';
  }
}

/** The server reported an ID again with different facts. The first report stands. */
export class ReportConflict extends Error {
  constructor(readonly kind: 'experience' | 'outcome') {
    super('Conflicting ' + kind);
    this.name = 'ReportConflict';
  }
}

export const ExperienceSchema = z.strictObject({
  ...Scope, eventId: IdSchema,
  status: z.enum(['succeeded', 'failed', 'cancelled', 'died']),
  skill: z.string().regex(/^[a-z][a-z_]{0,39}$/u),
  detail: z.string().min(1).max(320).refine(plainText),
  dimension: z.string().max(128).regex(/^[a-z0-9_.-]+:[a-z0-9_./-]+$/u),
  x: z.int(), y: z.int(), z: z.int(),
  team: z.array(IdSchema).max(slots.length),
}).refine(event => !event.team.includes(event.agentId) && new Set(event.team).size === event.team.length);
export type Experience = z.input<typeof ExperienceSchema>;
