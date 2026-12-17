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
export const AgentSlots = z.enum(['Atlas', 'Athena', 'Apollo', 'Hephaestus', 'Hades', 'Demeter', 'Artemis', 'Ares', 'Hermes', 'Poseidon']);
export const LaunchSchema = z.strictObject({
  model: LocalModel.nullable(), models: z.partialRecord(AgentSlots, LocalModel.nullable()).optional(),
  targetMspt: z.int().min(10).max(50).optional(),
  profile: InferenceProfile, performance: ServerProfile,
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
export const Styles = z.enum(['lodge', 'medieval', 'nordic', 'rustic', 'japanese', 'modern', 'greek', 'gothic', 'fantasy', 'watchtower']);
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
}).refine(p => p.style === 'lodge' ? p.width === 15 && p.depth === 9
  : p.style === 'watchtower' ? p.width === 7 && p.depth === 7
  : (p.width === 5 || p.width === 7) && p.depth >= 5 && p.depth <= 7);
export const LocalModels = z.array(LocalModel).max(256);

export function matchModel(models: string[] | null, name: string) {
  return models?.find(model => model === name || model === name + ':latest');
}
const agent = z.object({
  alias, slot: alias, id: z.uuid(), online: z.boolean(), state: text, combat: z.boolean(),
  health: z.number().min(0).max(1024).optional(), food: z.int().min(0).max(20).optional(),
  dimension: key.optional(), ...optionalPoint,
  mode: ModeSchema.optional(),
  priority: PrioritySchema.optional(),
  home: z.object({ dimension: key, ...point }).optional(),
  inventory: inventory.optional(), equipment: z.record(key, key).optional(),
});
const event = z.object({ timestamp: epoch, agent: text, detail: text, status: text });
const project = z.object({
  name: text, status: text, workers: z.array(alias).max(10), completed: z.int().nonnegative(),
  total: z.int().nonnegative(), materials: z.record(key, z.int().nonnegative()), ...optionalPoint,
  placedIndices: z.array(z.int().nonnegative()).max(768).optional(), terrainRotation: z.boolean().optional(),
  blocks: z.array(z.object({ ...point, item: key, role: text })).max(768),
}).refine(p => p.completed <= p.total && (!p.placedIndices || p.placedIndices.every(i => i < p.blocks.length)
  && new Set(p.placedIndices).size === p.placedIndices.length));
const area = z.object({
  dimension: key, minX: coordinate, minY: coordinate, minZ: coordinate,
  maxX: coordinate, maxY: coordinate, maxZ: coordinate,
}).refine(a => a.minX <= a.maxX && a.minY <= a.maxY && a.minZ <= a.maxZ);
const cell = z.object({ ...point, block: key });
const blockPos = coordinate.int();
const building = z.object({ name: text, x: blockPos, y: blockPos, z: blockPos,
  width: z.int().min(1).max(16), depth: z.int().min(1).max(16), workers: z.array(alias).max(10), blocks: z.int().positive() });
const chest = z.object({
  dimension: key, x: blockPos, y: blockPos, z: blockPos, observedAt: epoch,
  items: z.record(key, z.int().positive()).refine(items => Object.keys(items).length <= 54),
});
const storage = z.array(chest).max(128).refine(entries =>
  new Set(entries.map(c => [c.dimension, c.x, c.y, c.z].join(' '))).size === entries.length);
export const SnapshotSchema = z.object({
  version: z.literal(1), timestamp: epoch, online: z.boolean(), stopped: z.boolean(),
  world: text, worldId: z.uuid().optional(), dimension: key, day: z.int().nonnegative(), time: z.int().min(0).max(23999),
  tps: z.number().nonnegative(), mspt: z.number().nonnegative(), heapMiB: z.number().nonnegative(),
  maxHeapMiB: z.number().nonnegative(), controller: z.enum(['off', 'connecting', 'ready']),
  profile: ServerProfile.optional(), effectiveProfile: InferenceProfile.optional(),
  activeTasks: z.int().nonnegative().optional(), loadedChunks: z.int().nonnegative().optional(),
  pathMillis: z.number().nonnegative().optional(),
  storage: storage.optional(),
  buildings: z.array(building).max(32).optional(), expansion: Expansion.optional(),
  humans: z.array(text).max(256), agents: z.array(agent).max(10), terrain: z.array(cell).max(8192),
  protectedAreas: z.array(area).max(256), events: z.array(event).max(60), project: project.nullish(),
}).refine(s => (['alias', 'slot', 'id'] as const).every(field =>
  new Set(s.agents.map(a => a[field].toLowerCase())).size === s.agents.length));
export type Snapshot = z.infer<typeof SnapshotSchema>;
export type Agent = z.infer<typeof agent>;
export type Profile = Pick<Agent, 'slot' | 'alias'> & Partial<Agent>;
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
  skills: z.array(skill).max(20), teammates: z.array(teammate).max(10),
  recent: z.array(z.object({ skill: text, status: text, detail: text, timestamp: epoch })).max(5),
});
const usage = z.object({
  model: text.optional(), requests: count, completed: count.optional(), inputTokens: count.optional(), outputTokens: count.optional(),
  requestsRemaining: count.optional(), cooldownMs: z.number().nonnegative().optional(),
  lastElapsedMs: z.number().nonnegative().optional(), lastModelMs: z.number().nonnegative().optional(),
});
const memory = z.object({
  version: z.literal(1), worldId: z.uuid(), timestamp: epoch,
  agents: z.record(z.uuid(), biography).refine(agents => Object.keys(agents).length <= 10),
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
  return !!project && ['survey', 'supply', 'build'].includes(project.status);
}
export function previewSignature(project: Project | null | undefined) {
  return project?.status === 'preview ready' ? JSON.stringify([project.name, project.blocks, project.terrainRotation]) : null;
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
