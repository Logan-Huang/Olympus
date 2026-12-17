import { z } from 'zod';

export const IdSchema = z.uuid().regex(/^[0-9a-f-]+$/);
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
export const Wood = z.enum(['oak', 'spruce', 'birch', 'jungle', 'acacia', 'dark_oak', 'mangrove', 'cherry',
  'pale_oak', 'poplar', 'crimson', 'warped', 'bamboo']);
export const Design = z.strictObject({
  type: z.literal('design'), style: Style, wood: Wood, width: z.literal([5, 7, 15]),
  depth: z.literal([5, 6, 7, 9]), turns: z.literal([-1, 0, 1, 2, 3]),
}).refine(d => {
  if (d.style === 'lodge') return d.width === 15 && d.depth === 9;
  if (d.style === 'watchtower') return d.width === 7 && d.depth === 7;
  return d.width !== 15 && d.depth !== 9;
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
export const ActionSchema = z.discriminatedUnion('type', [...Gameplay.options, Design]);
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
    .max(10).refine(entries => new Set(entries.map(row => row.alias.toLowerCase())).size === entries.length).optional(),
  health: z.number().min(0).max(20),
  food: z.int().min(0).max(20),
  inventory: z.record(Item, z.int().min(0).max(4096))
    .refine(items => Object.keys(items).length <= 64).default({}),
  visiblePlayers: z.array(Player).max(64).default([]),
  recipes: z.array(Item).max(128).default([]),
  placements: z.array(Placement).max(64).default([]),
  allowedActions: z.array(ActionKindSchema).max(6).default(['wait']),
});
export type Observation = z.input<typeof ObservationSchema>;
export type ValidatedObservation = z.output<typeof ObservationSchema>;

export const CommandSchema = z.strictObject({
  requestId: IdSchema,
  ownerId: IdSchema,
  ownerName: Player.optional(),
  instruction: z.string().min(1).max(512).refine(text =>
    plainText(text) && text.trim() !== '' && !text.normalize('NFKC').trimStart().startsWith('/')),
  observation: ObservationSchema,
});
export type OwnerCommand = z.input<typeof CommandSchema>;

export const ProposalSchema = z.strictObject({
  ...Reference,
  action: ActionSchema,
  source: z.enum(['deterministic', 'ollama', 'api', 'chatgpt', 'fallback']),
});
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

export const ExperienceSchema = z.strictObject({
  ...Scope, eventId: IdSchema,
  status: z.enum(['succeeded', 'failed', 'cancelled', 'died']),
  skill: z.string().regex(/^[a-z][a-z_]{0,39}$/u),
  detail: z.string().min(1).max(320).refine(plainText),
  dimension: z.string().max(128).regex(/^[a-z0-9_.-]+:[a-z0-9_./-]+$/u),
  x: z.int(), y: z.int(), z: z.int(),
  team: z.array(IdSchema).max(10),
}).refine(event => !event.team.includes(event.agentId) && new Set(event.team).size === event.team.length);
export type Experience = z.input<typeof ExperienceSchema>;
