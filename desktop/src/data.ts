import { z } from 'zod';

const text = z.string().max(512).refine(value => !/[\p{Cc}\p{Cf}]/u.test(value));
const key = z.string().regex(/^(?:[a-z0-9._-]{1,64}:)?[a-z0-9_./-]{1,96}$/);
const alias = z.string().regex(/^[a-zA-Z0-9_]{1,13}$/);
const coordinate = z.number().min(-30_000_000).max(30_000_000);
const point = { x: coordinate, y: coordinate, z: coordinate };
const optionalPoint = { x: coordinate.optional(), y: coordinate.optional(), z: coordinate.optional() };
const epoch = z.int().min(0).max(8_640_000_000_000_000);
const stack = z.object({ item: key, count: z.int().min(1).max(9999), slot: z.int().min(0).max(35) });
const inventory = z.array(stack).max(36).refine(items => new Set(items.map(item => item.slot)).size === items.length);
export const ModeSchema = z.enum(['manual', 'assisted', 'autonomous', 'civilization']);
export const PrioritySchema = z.enum(['balanced', 'wood', 'stone', 'tools']);
export const InferenceProfile = z.enum(['eco', 'balanced', 'maximum']);
export const ServerProfile = z.enum(['auto', ...InferenceProfile.options]);
// Mirrors the single local model shortcut in controller/src/ollama.ts.
export const LocalModel = z.string().max(128).regex(/^(?:[\w-]+\/)?[\w.-]+(?::[\w.-]+)?$/u)
  .refine(name => !/(?:^|[-:])(?:cloud|local)$/iu.test(name));
export const AgentSlots = z.enum(['Atlas', 'Athena', 'Apollo', 'Hephaestus', 'Hades', 'Demeter', 'Artemis', 'Ares', 'Hermes', 'Poseidon',
  'Iris', 'Daedalus', 'Persephone', 'Orion', 'Hestia',
  'bot16', 'bot17', 'bot18', 'bot19', 'bot20', 'bot21', 'bot22', 'bot23', 'bot24', 'bot25']);
export function slotLabel(slot:string) {
  const index = AgentSlots.options.findIndex(key => key === slot);
  return index < 0 ? slot : 'bot' + (index + 1);
}
export const LaunchSchema = z.strictObject({
  model: LocalModel.nullable(), models: z.partialRecord(AgentSlots, LocalModel.nullable()).optional(),
  targetMspt: z.int().min(10).max(50).optional(),
  profile: InferenceProfile, performance: ServerProfile,
  // Local categories for eligible public chat (ADR 0023). Absent means on.
  chatTriage: z.boolean().optional(), triageModel: LocalModel.nullable().optional(),
});
export function modelFor(launch: { model: string | null; models?: Partial<Record<string, string | null>> }, slot: string) {
  return launch.models && Object.hasOwn(launch.models, slot) ? launch.models[slot] ?? null : launch.model;
}
export const MaintenanceSchema = z.strictObject({ backupOnStop: z.boolean(), background: z.boolean(),
  keepAutomatic: z.union([z.literal(0), z.int().min(3).max(100)]).optional(),
});
export const RulesSchema = z.strictObject({
  revision: z.string().regex(/^[A-Za-z0-9_-]{43}$/),
  viewDistance: z.int().min(2).max(32), simulationDistance: z.int().min(2).max(32),
  maxPlayers: z.int().min(1).max(100),
  seed: z.string().max(20).refine(value => !value || /^-?\d{1,19}$/.test(value) &&
    BigInt(value) >= -(2n**63n) && BigInt(value) < 2n**63n).nullable(),
});
export const BlueprintFile = z.string().regex(/^[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}\.(?:json|nbt|schem|litematic)$/)
  .refine(filename => !/^(?:con|prn|aux|nul|com[0-9]|lpt[0-9])\./i.test(filename));
export const Woods = z.enum(['oak', 'spruce', 'birch', 'jungle', 'acacia', 'dark_oak', 'mangrove',
  'cherry', 'pale_oak', 'poplar', 'crimson', 'warped', 'bamboo']);
const side = z.int().min(3).max(16);
export const ShelterSchema = z.strictObject({
  width: side, depth: side, wood: Woods, turns: z.int().min(0).max(3),
}).refine(plan => plan.width !== 3 || plan.depth !== 3);
export const studioStyles = ['hearth', 'hearthwest', 'tide', 'tidewest', 'briar', 'briarwest'] as const;
export const Styles = z.enum([...studioStyles, 'lodge', 'medieval', 'nordic', 'rustic', 'japanese', 'modern', 'greek', 'gothic', 'fantasy', 'watchtower']);
export const WorkKind = z.enum(['road', 'garden', 'bridge', 'wall', 'bench', 'lamps', 'workshop', 'porch', 'balcony']);
export type Work = z.infer<typeof WorkKind>;
export const Bearing = z.enum(['north', 'east', 'south', 'west']);
const horizontal = z.int().gt(-30_000_000).lt(30_000_000);
export const WorkPlan = z.strictObject({
  kind: WorkKind, direction: Bearing, agent: alias, length: z.int().min(1).max(12),
  x: horizontal, y: z.int().min(-64).max(319), z: horizontal,
}).refine(w => (w.kind !== 'workshop' || w.length === 3)
  && (!['porch','balcony'].includes(w.kind) || w.length === 5 || w.length === 7));
export type SiteOrder = z.infer<typeof WorkPlan>;
export const Expansion = z.int().min(0).max(5);
export const HouseSchema = z.strictObject({
  style: Styles, width: z.int(), depth: z.int(),
  wood: Woods, turns: z.int().min(-1).max(3),
}).refine(p => studioStyles.some(s=>s===p.style) ? (p.width===15 && p.depth===9 || [7,11].includes(p.width) && p.depth===7
    || p.turns===0 && p.width>=7 && p.width<=64 && p.depth>=7 && p.depth<=64)
  : p.style === 'lodge' ? p.width === 15 && p.depth === 9
  : p.style === 'watchtower' ? p.width === 7 && p.depth === 7
  : p.width === 11 ? p.depth === 7 : (p.width === 5 || p.width === 7) && p.depth >= 5 && p.depth <= 7);
export const LocalModels = z.array(LocalModel).max(256);

export function matchModel(models: string[] | null, name: string) {
  return models?.find(model => model === name || model === name + ':latest');
}
const agent = z.object({
  alias, slot: alias, id: z.uuid(), online: z.boolean(), state: text, combat: z.boolean(),
  canRegroup: z.boolean().optional(),
  health: z.number().min(0).max(1024).optional(), food: z.int().min(0).max(20).optional(),
  dimension: key.optional(), ...optionalPoint,
  goal: z.object({
    objective: text, steps: z.array(text).min(1).max(24),
    current: z.int().nonnegative(), progress: text, waiting: text,
  }).refine(value => value.current <= value.steps.length).optional(),
  mode: ModeSchema.optional(),
  priority: PrioritySchema.optional(),
  home: z.object({ dimension: key, ...point }).optional(),
  inventory: inventory.optional(), equipment: z.record(key, key).optional(),
});
const event = z.object({ timestamp: epoch, agent: text, detail: text, status: text });
const earthwork = z.object({
  cuts: z.int().min(0).max(360), fills: z.int().min(0).max(180),
  supports: z.int().min(0).max(12), cost: z.int().min(0).max(1848),
}).refine(e => e.cuts + e.fills <= 360);
export const SiteDecision = z.object({
  width: z.int().min(3).max(16), depth: z.int().min(4).max(16), entrance: z.int().min(1).max(14),
  facing: z.enum(['north', 'east', 'south', 'west']), district: z.boolean(),
  shift: z.int().min(0).max(64), compared: z.int().positive().max(100_000), feasible: z.int().positive().max(100_000),
  choice: earthwork, alternative: earthwork.nullish(),
  planned: z.int().positive().max(768).optional(), overlap: z.int().min(0).max(230).optional(),
  tiles: z.array(z.object({ x: z.int().min(-1).max(16), z: z.int().min(-3).max(15),
    action: z.enum(['cut', 'fill', 'timber']), height: z.int().min(1).max(3).optional() })).max(180),
}).refine(s => s.feasible <= s.compared && s.entrance < s.width - 1 &&
  (s.planned == null ? s.overlap == null && s.choice.cuts + s.choice.fills <= 8
    : s.overlap != null && s.overlap * 10 <= s.planned * 3 && s.overlap <= s.choice.cuts) &&
  s.tiles.every(t => ((t.height ?? 1) === 1 || t.action === 'cut') && t.z < s.depth && (t.z >= 0 || t.action !== 'timber') &&
    ((t.x >= 0 && t.x < s.width) || (t.z === -3 && Math.abs(t.x - s.entrance) === 2))) &&
  new Set(s.tiles.map(t => t.x + ',' + t.z)).size === s.tiles.length &&
  s.tiles.reduce((sum, t) => sum + (t.action === 'cut' ? t.height ?? 1 : 0), 0) === s.choice.cuts &&
  s.tiles.filter(t => t.action === 'fill').length === s.choice.fills &&
  s.tiles.filter(t => t.action === 'timber').length === s.choice.supports);
/** Feasibility of a general survival schematic, written by the server's off-thread analysis. */
const tier = z.enum(['buildable', 'supplied', 'unsupported', 'impossible']);
const tally = z.int().nonnegative().max(1 << 23);
const fingerprint = z.string().regex(/^[0-9a-f]{16}$/);
export const SchematicReport = z.object({
  name: text, format: z.enum(['schem', 'nbt', 'litematic']),
  width: z.int().min(1).max(512), height: z.int().min(1).max(384), length: z.int().min(1).max(512),
  blocks: tally, targets: tally, buildable: tally, supplied: tally, unsupported: tally, impossible: tally,
  temporary: tally, entities: tally, blockEntities: tally, regions: z.int().nonnegative().max(256),
  effortTicks: z.number().nonnegative().max(1e12), fingerprint, prefilled: tally.nullish(),
  materials: z.array(z.object({ item: key, count: z.int().positive(), tier: z.enum(['buildable', 'supplied']),
    source: z.string().max(32) })).max(512),
  skipped: z.array(z.object({ block: z.string().max(160), count: z.int().positive(), tier, reason: text })).max(512),
  notes: z.array(text).max(16),
  drawing: z.object({
    palette:z.array(z.string().max(192).regex(/^[a-z0-9_]+(?:\[[a-z0-9_=,\-]+\])?$/)).max(512),
    cells:z.array(z.int().nonnegative().max(2097151)).max(16384),
  }).nullish(),
}).refine(r => r.buildable + r.supplied === r.targets && r.targets <= r.blocks);
export type SchematicReport = z.infer<typeof SchematicReport>;
const project = z.object({
  custom:z.boolean().nullish(), schematic: SchematicReport.nullish(), paidSide:z.union([z.literal(1),z.literal(2)]).nullish(),
  room:z.object({planned:z.int().nonnegative(),installed:z.int().nonnegative()}).refine(r=>r.installed<=r.planned).nullish(),
  decor:z.object({facade:z.enum(['clock','rose','timber']),skyline:z.enum(['grand','twin','country']),
    garden:z.enum(['rose','meadow','lavender'])}).nullish(),
  targets:z.object({floor:z.int().nonnegative(),furniture:z.int().nonnegative(),garden:z.int().nonnegative(),trim:z.int().nonnegative()}).nullish(),
  finishes: z.array(z.object({...point, item:key, role:z.enum(['floor','furniture','path','hedge','flower','trim']),
    facing:z.enum(['north','east','south','west',''])})).max(256).nullish(),
  site: SiteDecision.nullish(),
  crewMaterials: z.array(z.record(key, z.int().min(1).max(768))).length(3).nullish(),
  name: text, status: text, workers: z.array(alias).max(AgentSlots.options.length), completed: z.int().nonnegative(),
  total: z.int().nonnegative(), materials: z.record(key, z.int().nonnegative()), ...optionalPoint,
  placedIndices: z.array(z.int().nonnegative()).max(32768).optional(), terrainRotation: z.boolean().optional(),
  blocks: z.array(z.object({ ...point, item: key, role: text, state:z.string().max(160).nullish() })).max(32768),
}).refine(p => {
  if (!p.custom && p.blocks.length>768) return false;
  if (p.custom && (p.blocks.length!==p.total || (p.placedIndices?.length??0)!==p.completed
      || new Set(p.blocks.map(b=>b.x+64*(b.z+64*b.y))).size!==p.total || !p.blocks.every(b=>b.state?.split('[')[0]===b.item
      && b.x>=0 && b.x<64 && b.z>=0 && b.z<64 && b.y>=0 && b.y<32))) return false;
  if (!p.crewMaterials) return true;
  const totals = new Map<string, number>();
  for (const kit of p.crewMaterials) for (const [item, count] of Object.entries(kit))
    totals.set(item, (totals.get(item) ?? 0) + count);
  return totals.size === Object.keys(p.materials).length &&
    Object.entries(p.materials).every(([item, count]) => totals.get(item) === count);
}).refine(p => p.completed <= p.total && (!p.placedIndices || p.placedIndices.every(i => i < p.blocks.length)
  && new Set(p.placedIndices).size === p.placedIndices.length));
const area = z.object({
  dimension: key, minX: coordinate, minY: coordinate, minZ: coordinate,
  maxX: coordinate, maxY: coordinate, maxZ: coordinate,
}).refine(a => a.minX <= a.maxX && a.minY <= a.maxY && a.minZ <= a.maxZ);
const cell = z.object({ ...point, block: key });
const chunkAxis = z.int().min(-1_875_000).max(1_874_999);
// 256 big-endian pairs, encoded without padding. Reject truncated chunks and duplicate coordinates.
const mapTile = z.object({ x: chunkAxis, z: chunkAxis,
  pixels: z.string().length(683).regex(/^[a-zA-Z0-9+/]{682}[AEIMQUYcgkosw048]$/) });
const surface = z.object({
  materials: z.array(key).max(4096).optional(),
  choices: z.object({panels:z.array(key).max(4096),tiles:z.array(key).max(4096),woods:z.array(Woods).max(13)}).optional(),
  colors: z.array(z.int().min(0).max(0xffffff)).length(64),
  tiles: z.array(mapTile).max(1280).refine(tiles =>
    new Set(tiles.map(t => t.x + '/' + t.z)).size === tiles.length),
});
export type MapSurface = z.infer<typeof surface>;
const blockPos = coordinate.int();
const districtProject = z.object({
  id:text.refine(value=>!!value.trim()), name:text, kind:text, detail:text.nullish(),
  status:z.enum(['queued','working','resupplying','blocked','complete','stopped']),
  x:blockPos, y:blockPos, z:blockPos, workers:z.array(alias).max(AgentSlots.options.length),
  completed:z.int().nonnegative(), total:z.int().nonnegative(),
  direction:Bearing.nullish(), length:z.int().min(0).max(768).nullish(),
}).refine(job=>job.completed<=job.total && new Set(job.workers).size===job.workers.length);
export type DistrictProject = z.infer<typeof districtProject>;
const building = z.object({ name: text, x: blockPos, y: blockPos, z: blockPos,
  doorX:blockPos.nullish(), doorZ:blockPos.nullish(),
  width: z.int().min(1).max(16), depth: z.int().min(1).max(16), workers: z.array(alias).max(AgentSlots.options.length), blocks: z.int().positive() });
const chest = z.object({
  dimension: key, x: blockPos, y: blockPos, z: blockPos, observedAt: epoch,
  items: z.record(key, z.int().positive()).refine(items => Object.keys(items).length <= 54),
  kind: z.enum(['chest', 'barrel']).optional(), crew: z.boolean().optional(),
  opened: z.boolean().optional(), fresh: z.boolean().optional(),
  available: z.record(key, z.int().min(1).max(27 * 99)).optional(),
  reserved: z.record(key, z.int().min(1).max(27 * 99)).optional(),
  // The building a crew box stands in, or that it stands in the open and will be emptied and picked up.
  // A label that cannot be read is left out and never hides the stock.
  home: z.string().max(128).refine(name => !/[\p{Cc}\p{Cf}]/u.test(name)).nullish().catch(undefined), tidy: z.boolean().nullish().catch(undefined),
}).refine(c => (!c.fresh || (c.opened && c.crew)) &&
  Object.keys(c.items).length + Object.keys(c.reserved ?? {}).length <= (c.opened === false ? 0 : c.kind ? 27 : 54) &&
  Object.entries(c.available ?? {}).every(([id, count]) => c.fresh && (c.items[id] ?? 0) >= count));
const storage = z.array(chest).max(128).refine(entries =>
  new Set(entries.map(c => [c.dimension, c.x, c.y, c.z].join(' '))).size === entries.length);
// What the civilization knows, may obtain and holds. These parts only inform the owner, so one that cannot be read
// is left out and never hides the rest of the world.
const familyId = z.string().regex(/^[a-z][a-z0-9_]{0,31}$/);
const remark = z.string().max(160).refine(value => !/[\p{Cc}\p{Cf}]/u.test(value));
const discoveries = z.object({
  families: z.array(z.object({
    id: familyId, by: z.string().max(64).nullish(), at: epoch.nullish(), day: z.int().nonnegative().nullish(),
    via: key.nullish(), how: z.enum(['seen', 'held', 'chest', 'place', 'start', 'earlier']).nullish(),
  })).max(128),
  progress: z.array(z.object({ id: familyId, note: remark })).max(128).nullish(),
});
export type DiscoveryView = z.infer<typeof discoveries>;
const accessRow = z.object({ item: key, state: z.enum(['discovered', 'obtainable', 'in_stock']),
  stock: z.int().nonnegative(), reason: remark.nullish(), limited: z.boolean().nullish() });
export type AccessRow = z.infer<typeof accessRow>;
const supply = z.object({
  project: z.string().max(64),
  order: z.object({
    jobs: z.array(z.object({ step: z.int().nonnegative(), work: z.string().max(32), item: key,
      count: z.int().nonnegative(), ticks: z.number().nonnegative() })).max(512),
    gaps: z.array(z.object({ item: key, count: z.int().nonnegative(), reason: remark.nullish() })).max(512),
    more: z.int().nonnegative(), ticks: z.number().nonnegative(),
  }),
});
export type SupplyOrder = z.infer<typeof supply>;
// One part of a megabase as the server reports it.
const section = z.object({
  index: z.int().min(0).max(255), name: text, kind: z.string().max(24), phase: z.int().min(1).max(7),
  status: z.enum(['waiting', 'surveying', 'supplying', 'building', 'paused', 'blocked', 'complete']),
  detail: text.nullish(), completed: z.int().nonnegative(), total: z.int().nonnegative(),
  workers: z.array(alias).max(AgentSlots.options.length).nullish(),
  x: blockPos, y: blockPos.nullish(), z: blockPos, width: z.int().min(1).max(512), depth: z.int().min(1).max(512),
}).refine(row => row.completed <= row.total);
export type SiteSection = z.infer<typeof section>;
// Function-verified technical builds. Java generates every block from a closed code; this only displays it.
export const TechnicalKind = z.enum(['creeper_farm', 'spawner_xp', 'cane_farm', 'cobble_generator']);
const planAxis = z.int().min(0).max(63);
const technicalPreview = z.object({
  code: z.string().max(80).regex(/^[a-z_]+\/[a-z0-9_/,-]+$/u), title: text, kind: TechnicalKind,
  width: z.int().min(1).max(64), height: z.int().min(1).max(64), depth: z.int().min(1).max(64),
  blocks: z.array(z.object({ x: planAxis, y: planAxis, z: planAxis, item: key, role: text,
    state: z.string().max(160).nullish() })).max(12000),
  materials: z.record(key, z.int().nonnegative()).refine(items => Object.keys(items).length <= 64),
  marks: z.array(z.object({ kind: z.string().regex(/^[a-z]{1,16}$/u), x: planAxis, y: planAxis, z: planAxis })).max(16),
  notes: z.array(text).max(16), x: blockPos.nullish(), y: blockPos.nullish(), z: blockPos.nullish(),
  meet: text.nullish(), approved: z.boolean(), file: BlueprintFile.nullish(),
}).refine(p => p.blocks.every(b => b.x < p.width && b.y < p.height && b.z < p.depth && (!b.state || b.state.split('[')[0] === b.item))
  && p.code.startsWith(p.kind + '/'));
export type TechnicalPreview = z.infer<typeof technicalPreview>;
const technical = z.object({
  status: text, preview: technicalPreview.nullish(), kinds: z.array(TechnicalKind).max(8),
  spawners: z.array(z.object({
    dimension: key.default('minecraft:overworld'), x: blockPos, y: blockPos, z: blockPos,
    mob: key, witness: text, tick: z.int().nonnegative(),
  })).max(64),
});
export type TechnicalView = z.infer<typeof technical>;
export const SnapshotSchema = z.object({
  version: z.literal(1), timestamp: epoch, online: z.boolean(), stopped: z.boolean(),
  world: text, worldId: z.uuid().optional(), dimension: key, day: z.int().nonnegative(), time: z.int().min(0).max(23999),
  tps: z.number().nonnegative(), mspt: z.number().nonnegative(), heapMiB: z.number().nonnegative(),
  maxHeapMiB: z.number().nonnegative(), controller: z.enum(['off', 'connecting', 'ready']),
  profile: ServerProfile.optional(), effectiveProfile: InferenceProfile.optional(),
  activeTasks: z.int().nonnegative().optional(), loadedChunks: z.int().nonnegative().optional(),
  pathMillis: z.number().nonnegative().optional(),
  storage: storage.optional(), surface: surface.optional(),
  buildings: z.array(building).max(32).optional(), expansion: Expansion.optional(),
  humans: z.array(text).max(256), agents: z.array(agent).max(AgentSlots.options.length), terrain: z.array(cell).max(8192),
  protectedAreas: z.array(area).max(256), events: z.array(event).max(60), project: project.nullish(),
  construction: z.array(z.object({
    name:text, status:text, workers:z.array(alias).max(AgentSlots.options.length),
    completed:z.int().nonnegative(), total:z.int().nonnegative(), ...optionalPoint,
    width:z.int().min(1).max(4096), depth:z.int().min(1).max(4096),
    fingerprint:fingerprint.nullish(), prefilled:tally.nullish(), preview:project.nullish(),
    kind:z.string().max(24).nullish(), phase:z.int().min(1).max(7).nullish(),
    sections:z.array(section).max(256).nullish().catch(undefined),
    materials:z.array(z.object({item:key,needed:z.int().nonnegative(),stock:z.int().nonnegative()})).max(1024).nullish().catch(undefined),
    note:text.nullish(),
  }).refine(row=>row.completed<=row.total && (!row.preview || (
    row.preview.name===row.name && row.preview.status===row.status && !row.preview.status.startsWith('preview')
    && row.preview.x===row.x && row.preview.y===row.y && row.preview.z===row.z
    && (row.preview.schematic?.fingerprint??null)===(row.fingerprint??null)
    && row.preview.completed===row.completed && row.preview.total===row.total
  )))).max(64+AgentSlots.options.length).optional(),
  projects:z.array(districtProject).max(64).refine(rows=>new Set(rows.map(row=>row.id)).size===rows.length).optional(),
  technical: technical.nullish(),
  discoveries: discoveries.nullish().catch(undefined), access: z.array(accessRow).max(2048).nullish().catch(undefined),
  supply: supply.nullish().catch(undefined),
}).refine(s => (['alias', 'slot', 'id'] as const).every(field =>
  new Set(s.agents.map(a => a[field].toLowerCase())).size === s.agents.length));
export type Snapshot = z.infer<typeof SnapshotSchema>;
export type Agent = z.infer<typeof agent>;
export type Profile = Pick<Agent, 'slot' | 'alias'> & Partial<Agent>;
// The server rechecks the exact players, permission and footing after the owner reviews this suggestion.
export function suggestedCrew(profiles: Profile[], preferred?: string, kits?: Project['crewMaterials'], rally = false) {
  const idle = profiles.filter(a => a.online && (a.state === 'idle' || rally && a.canRegroup));
  const stock = (a: Profile) => (a.inventory ?? []).reduce((n, s) =>
    n + (s.item.endsWith('_log') ? 4 : s.item.endsWith('_planks') ? 1 : 0) * s.count, 0);
  idle.sort((a,b) => Number(b.alias === preferred) - Number(a.alias === preferred) || stock(b) - stock(a));
  const candidates = idle.filter(a => a.dimension === 'minecraft:overworld' && (a.health ?? 0) > 6);
  // Score finished parts once per player and role. Ingredients that need a recipe
  // remain a server-side check. Preserve the established stock order on ties.
  if (kits?.length === 3) {
    const matches = new Map(candidates.map(person => {
      const pack = new Map<string, number>();
      for (const stack of person.inventory ?? []) pack.set(stack.item, (pack.get(stack.item) ?? 0) + stack.count);
      return [person, kits.map(kit => Object.entries(kit).reduce((n, [item, count]) =>
        n + Math.min(count, pack.get(item) ?? 0), 0))] as const;
    }));
    let best: Profile[] | undefined, most = -1;
    for (const lead of candidates) {
      const near = candidates.filter(a => lead !== a && Math.hypot(
        a.x! - lead.x!, a.y! - lead.y!, a.z! - lead.z!) <= 24);
      for (const left of near) for (const right of near) {
        if (left === right || preferred && ![lead, left, right].some(a => a.alias === preferred)) continue;
        const score = matches.get(lead)![0]! + matches.get(left)![1]! + matches.get(right)![2]!;
        if (score > most) { most = score; best = [lead, left, right]; }
      }
    }
    if (best) return [...best, ...idle.filter(a => !best!.includes(a))].map(a => a.alias);
  }
  for (const leader of candidates) {
    const helpers = candidates.filter(a => a !== leader && Math.hypot(
      a.x! - leader.x!, a.y! - leader.y!, a.z! - leader.z!) <= 24);
    if (helpers.length < 2) continue;
    const crew = [leader, ...helpers.slice(0,2)];
    if (!preferred || crew.some(a => a.alias === preferred)) {
      return [...crew,...idle.filter(a => !crew.includes(a))].map(a => a.alias);
    }
  }
  if (rally) {
    // A distant miner can have the most stock while standing deep below the yard.
    // Keep the original 24-block team first. For a house, also consider surface rendezvous.
    let shortest = Infinity;
    let best: Profile[] = [];
    for (const lead of candidates) {
      const distance = (a: Profile) => Math.hypot(a.x! - lead.x!, a.y! - lead.y!, a.z! - lead.z!);
      const near = candidates.filter(a => a !== lead && Math.abs(a.y! - lead.y!) <= 16 && distance(a) <= 96);
      for (const left of near) for (const right of near) {
        const crew = [lead, left, right];
        if (left === right || preferred && !crew.some(a => a.alias === preferred)) continue;
        const length = distance(left) + distance(right);
        if (length < shortest) { best = crew; shortest = length; }
      }
    }
    if (best.length) return [...best, ...idle.filter(a => !best.includes(a))].map(a => a.alias);
  }
  return idle.map(a => a.alias);
}

export function activityLabel(profile: Profile) {
  if (!profile.online) return 'Offline';
  if (profile.state !== 'idle' || !profile.goal) return humanize(profile.state ?? 'Online');
  const goal = profile.goal;
  if (goal.waiting) return 'Replanning · ' + goal.waiting;
  if (goal.current >= goal.steps.length) return 'Complete · ' + goal.objective;
  return 'Next · ' + goal.steps[goal.current];
}

export type WorldEvent = z.infer<typeof event>;
export type Project = z.infer<typeof project>;
export type Cell = z.infer<typeof cell>;
export type Chest = z.infer<typeof chest>;

const count = z.int().nonnegative();
const source = z.enum(['ollama', 'api', 'chatgpt', 'deterministic', 'fallback']);
const inference = z.object({
  model: text.nullable(), provider: text.nullable(),
  health: z.enum(['deterministic', 'unknown', 'warming', 'ready', 'unavailable', 'error']),
  pending: count, completed: count, failures: count, lastElapsedMs: z.number().nonnegative().optional(),
  lastQueueMs: z.number().nonnegative().optional(), lastSource: source.optional(),
});
export type Inference = z.infer<typeof inference>;
const record = { attempts: count, successes: count };
const skill = z.object({ skill: text, ...record }).refine(row => row.successes <= row.attempts);
const teammate = z.object({ teammate: z.uuid(), ...record, trust: z.number().min(0).max(1) })
  .refine(row => row.successes <= row.attempts);
const biography = z.object({
  inference: inference.optional(),
  specialty: text, traits: z.array(text).max(8), goals: z.array(text).max(5),
  mood: z.enum(['steady', 'shaken', 'encouraged', 'discouraged']),
  skills: z.array(skill).max(20), teammates: z.array(teammate).max(AgentSlots.options.length),
  recent: z.array(z.object({ skill: text, status: text, detail: text, timestamp: epoch })).max(5),
});
const usage = z.object({
  model: text.optional(), requests: count, completed: count.optional(), inputTokens: count.optional(), outputTokens: count.optional(),
  requestsRemaining: count.optional(), cooldownMs: z.number().nonnegative().optional(),
  lastElapsedMs: z.number().nonnegative().optional(), lastModelMs: z.number().nonnegative().optional(),
});
const memory = z.object({
  version: z.literal(1), worldId: z.uuid(), timestamp: epoch,
  agents: z.record(z.uuid(), biography).refine(agents => Object.keys(agents).length <= AgentSlots.options.length),
  queue: z.object({ active: count, waiting: count, attempts: count.optional(), retries: count.optional(), timeouts: count.optional(),
    concurrency: count.optional(), capacity: count.optional(), minIntervalMs: count.optional(), cooldownMs: count.optional(),
    deduplicated: count.optional(), consecutiveFailures: count.optional(), closed: z.boolean().optional() }),
  providers: z.record(text, usage).optional(),
});
export type Biography = z.infer<typeof biography>;

/** Ignore missing or stale biographies without discarding a valid server update. */
export function matchingMemory(value: unknown, current: Snapshot | null, now: number) {
  if (!current?.worldId || !fresh(current, now)) return null;
  const result = memory.safeParse(value);
  if (!result.success || result.data.worldId !== current.worldId) return null;
  const age = now - result.data.timestamp;
  return age >= 0 && age <= 10_000 ? result.data : null;
}

export function activeProject(project: Project | null | undefined) {
  return !!project && ['survey', 'grade', 'supply', 'build', 'waiting'].includes(project.status);
}
export function previewSignature(project: Project | null | undefined) {
  // A re-imported schematic keeps its file name, so its content fingerprint is part of the approval.
  return project?.status === 'preview ready' ? JSON.stringify([project.name, project.blocks, project.terrainRotation,
    ...(project.schematic ? [project.schematic.fingerprint] : [])]) : null;
}

export function snapshot(input: unknown): Snapshot {
  const decoded = SnapshotSchema.safeParse(input);
  if (!decoded.success) {
    const field = decoded.error.issues[0]?.path.join('.');
    throw new Error('Invalid Olympus snapshot' + (field ? ' at ' + field : '') + '. Choose a version 1 export.');
  }
  return decoded.data;
}

export function fresh(s: Snapshot | null, now: number) {
  return !!s && s.online && now - s.timestamp <= 12_000 && s.timestamp - now < 5_000;
}

/** Same-named worlds can have independent histories, map views and project approvals. */
export function worldScope(s: Snapshot | null) {
  return s ? JSON.stringify([s.worldId, s.world, s.dimension]) : '';
}

export function worldTime(ticks: number) {
  const minutes = (Math.floor(ticks * 60 / 1000) + 360) % 1440;
  return String(Math.floor(minutes / 60)).padStart(2, '0') + ':' + String(minutes % 60).padStart(2, '0');
}

export const humanize = (name: string) => name.replace(/^minecraft:/, '').replaceAll('_', ' ').replace(/^./, s => s.toUpperCase());
export const dateTime = (time: number) => new Date(time).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
export const timeOf = (time: number) => new Date(time).toLocaleTimeString('en-GB');
export const bytes = (value: number) => {
  if (value < 1024) return value + ' B';
  const unit = Math.min(4, Math.floor(Math.log2(value) / 10));
  return (value / 1024 ** unit).toFixed(1) + [' B', ' KiB', ' MiB', ' GiB', ' TiB'][unit];
};
export function position({ x, y, z }: { x?: number; y?: number; z?: number }) {
  return x != null && z != null && y != null ? [x, y, z].map(Math.floor).join('  ') : '—';
}

export interface Sample {
  time: number; tps?: number; mspt?: number; heap?: number; cpu?: number; memory?: number;
  pathMillis?: number; activeTasks?: number; loadedChunks?: number;
  gpu?: number; vram?: number;
}
export function appendSample(history: Sample[], sample: Sample): Sample[] {
  const last = history.at(-1);
  if (last && sample.time <= last.time) return history;
  return [...history.filter(row => row.time > sample.time - 15 * 60_000), sample].slice(-900);
}

interface Installation {
  phase: string;
  packaged: boolean;
  controllerBuilt: boolean;
  eulaAccepted: boolean;
  prerequisiteError: string | null;
}

export function lifecycle(host: Installation | null, blocked: boolean, fault = false) {
  const stopped = host?.phase === 'stopped' || host?.phase === 'failed';
  const needsSetup = stopped && (!host.controllerBuilt || !host.eulaAccepted || !!host.prerequisiteError);
  const editable = !blocked && !fault && stopped;
  return {
    stopped, needsSetup,
    canStart: editable && !needsSetup,
    canAccept: editable && host.packaged && !host.eulaAccepted,
    canConfigure: editable,
    canBackup: editable,
    // The native host verifies process ownership even when telemetry is missing or malformed.
    canHalt: !blocked && host?.phase === 'running',
    canStop: !blocked && (host?.phase === 'running' || host?.phase === 'starting'),
  };
}
