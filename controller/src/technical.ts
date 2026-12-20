import { z } from 'zod';

// Function-verified technical builds. A model or the owner chooses a design and bounded
// parameters. Java generates the exact blocks from the canonical code. Mirrors TechBuild.java.
export const Facing = z.enum(['north', 'east', 'south', 'west']);
export const TechnicalMob = z.enum(['skeleton', 'zombie']);
export const TechnicalKind = z.enum(['creeper_farm', 'spawner_xp', 'cane_farm', 'cobble_generator']);
export type TechnicalKind = z.infer<typeof TechnicalKind>;

const Anchor = z.strictObject({
  x: z.int().min(-29_999_984).max(29_999_984),
  y: z.int().min(-64).max(319),
  z: z.int().min(-29_999_984).max(29_999_984),
});
export const CreeperFarm = z.strictObject({
  kind: z.literal('creeper_farm'), arm: z.int().min(3).max(7), layers: z.int().min(1).max(3),
  drop: z.int().min(23).max(40), collect: Facing,
});
export const SpawnerFarm = z.strictObject({
  kind: z.literal('spawner_xp'), mob: TechnicalMob, facing: Facing, fall: z.int().min(6).max(11),
  // Only a spawner the crew witnessed. "latest" is the most recent sighting of that mob's spawner.
  spawner: z.union([z.literal('latest'), Anchor]),
});
export const CaneFarm = z.strictObject({ kind: z.literal('cane_farm'), length: z.int().min(3).max(7), facing: Facing });
export const CobbleGenerator = z.strictObject({ kind: z.literal('cobble_generator'), facing: Facing });
export const TechnicalChoice = z.discriminatedUnion('kind', [CreeperFarm, SpawnerFarm, CaneFarm, CobbleGenerator]);
export type TechnicalChoice = z.infer<typeof TechnicalChoice>;

export function technicalCode(choice: TechnicalChoice): string {
  switch (choice.kind) {
    case 'creeper_farm': return `creeper_farm/${choice.arm}/${choice.layers}/${choice.drop}/${choice.collect}`;
    case 'spawner_xp': {
      const at = choice.spawner === 'latest' ? 'latest' : `${choice.spawner.x},${choice.spawner.y},${choice.spawner.z}`;
      return `spawner_xp/${choice.mob}/${choice.facing}/${choice.fall}/${at}`;
    }
    case 'cane_farm': return `cane_farm/${choice.length}/${choice.facing}`;
    case 'cobble_generator': return `cobble_generator/${choice.facing}`;
  }
}

const FACING = '(north|east|south|west)';
const CODE = new RegExp('^(?:creeper_farm/([3-7])/([1-3])/(2[3-9]|3[0-9]|40)/' + FACING
  + '|spawner_xp/(skeleton|zombie)/' + FACING + '/([6-9]|1[01])/(latest|(-?[0-9]{1,8}),(-?[0-9]{1,3}),(-?[0-9]{1,8}))'
  + '|cane_farm/([3-7])/' + FACING + '|cobble_generator/' + FACING + ')$', 'u');

/** Strict decoding. Only canonical codes round-trip, exactly as the server requires. */
export function parseTechnicalCode(code: string): TechnicalChoice | null {
  if (code.length > 80) return null;
  const m = CODE.exec(code);
  if (!m) return null;
  let candidate: unknown;
  if (m[1]) candidate = { kind: 'creeper_farm', arm: Number(m[1]), layers: Number(m[2]), drop: Number(m[3]), collect: m[4] };
  else if (m[5]) candidate = { kind: 'spawner_xp', mob: m[5], facing: m[6], fall: Number(m[7]),
    spawner: m[8] === 'latest' ? 'latest' : { x: Number(m[9]), y: Number(m[10]), z: Number(m[11]) } };
  else if (m[12]) candidate = { kind: 'cane_farm', length: Number(m[12]), facing: m[13] };
  else candidate = { kind: 'cobble_generator', facing: m[14] };
  const parsed = TechnicalChoice.safeParse(candidate);
  return parsed.success && technicalCode(parsed.data) === code ? parsed.data : null;
}

export const TechnicalCode = z.string().max(80).refine(code => parseTechnicalCode(code) !== null);
export const Technical = z.strictObject({ type: z.literal('technical'), build: TechnicalCode });
export type Technical = z.infer<typeof Technical>;

/** Fields the owner fixed in the brief. The model may choose only the rest. */
export type TechnicalFixed = { kind: TechnicalKind } & Partial<Record<string, string | number>>;
export type TechnicalBrief = { fixed: TechnicalFixed; local: Technical; exact: boolean };

const kinds: [TechnicalKind, RegExp][] = [
  ['creeper_farm', /\b(creeper|gunpowder)\s+(farm|grinder)\b|\bgunpowder farm\b|\bcreeper_farm\b/u],
  ['spawner_xp', /\b(xp|experience|exp|mob|spawner|dungeon|skeleton|zombie)\s+(farm|grinder|trap)\b|\bspawner_xp\b|\bconvert\b.*\bspawner\b/u],
  ['cane_farm', /\b(sugar\s*cane|cane|reed|paper)\s+farm\b|\bcane_farm\b/u],
  ['cobble_generator', /\b(cobble(stone)?|stone)\s+(gen(erator)?|maker)\b|\bcobble_generator\b/u],
];

const defaults: Record<TechnicalKind, TechnicalChoice> = {
  creeper_farm: { kind: 'creeper_farm', arm: 7, layers: 2, drop: 24, collect: 'south' },
  spawner_xp: { kind: 'spawner_xp', mob: 'skeleton', facing: 'south', fall: 11, spawner: 'latest' },
  cane_farm: { kind: 'cane_farm', length: 7, facing: 'south' },
  cobble_generator: { kind: 'cobble_generator', facing: 'south' },
};

function number(text: string, pattern: RegExp, min: number, max: number) {
  const value = pattern.exec(text)?.slice(1).find(group => group !== undefined);
  if (value === undefined) return undefined;
  const n = Number(value);
  return Number.isInteger(n) ? Math.min(max, Math.max(min, n)) : undefined;
}

/**
 * Recognizes an owner request for a technical build. Returns null for anything else, including a
 * request that names two kinds. An exact canonical code is a direct choice and needs no model.
 */
export function parseTechnicalBrief(instruction: string): TechnicalBrief | null {
  const text = instruction.normalize('NFKC').trim().toLowerCase();
  const code = /^(?:technical|build|preview)?\s*([a-z_]+\/[a-z0-9_/,-]+)$/u.exec(text)?.[1];
  if (code) {
    const exact = parseTechnicalCode(code);
    if (!exact) return null;
    return { fixed: { kind: exact.kind }, local: { type: 'technical', build: code }, exact: true };
  }
  const matched = kinds.filter(([, pattern]) => pattern.test(text)).map(([kind]) => kind);
  if (matched.length !== 1) return null;
  const kind = matched[0]!;
  const fixed: TechnicalFixed = { kind };
  // Only an explicit facing. "to the north of base" says where to build, not which way it faces.
  const facing = /\b(?:facing|faces?|collect(?:ion|ing)?(?: point| room)?(?: on the| to the| toward| towards)?|window(?: on the| to the| toward| towards)?)\s+(north|east|south|west)\b/u.exec(text)?.[1];
  if (facing) fixed[kind === 'creeper_farm' ? 'collect' : 'facing'] = facing;
  if (kind === 'creeper_farm') {
    const arm = number(text, /\barms?\s*(?:of\s*)?(\d{1,2})\b|\b(\d{1,2})[- ]block arms?\b/u, 3, 7);
    const layers = number(text, /\b(\d)\s*(?:layers?|floors?|platforms?)\b/u, 1, 3);
    const drop = number(text, /\b(?:drop|fall|height)\s*(?:of\s*)?(\d{1,2})\b|\b(\d{1,2})[- ]block (?:drop|fall)\b/u, 23, 40);
    if (arm !== undefined) fixed.arm = arm;
    if (layers !== undefined) fixed.layers = layers;
    if (drop !== undefined) fixed.drop = drop;
  } else if (kind === 'spawner_xp') {
    if (/\bspiders?\b/u.test(text)) return null;
    const mob = /\b(skeleton|zombie)s?\b/u.exec(text)?.[1];
    if (mob) fixed.mob = mob;
    const fall = number(text, /\b(?:drop|fall)\s*(?:of\s*)?(\d{1,2})\b/u, 6, 11);
    if (fall !== undefined) fixed.fall = fall;
  } else if (kind === 'cane_farm') {
    const length = number(text, /\b(?:length|long|row of|rows? of)\s*(\d{1,2})\b|\b(\d{1,2})\s*(?:long|wide|canes?)\b/u, 3, 7);
    if (length !== undefined) fixed.length = length;
  }
  return { fixed, local: { type: 'technical', build: technicalCode(TechnicalChoice.parse({ ...defaults[kind], ...fixed })) }, exact: false };
}

/** The model's schema: the requested kind with every owner-fixed field held constant. */
export function technicalFormat(fixed: TechnicalFixed) {
  const pick = <T extends z.ZodType>(key: string, base: T) => fixed[key] !== undefined ? z.literal(fixed[key] as never) : base;
  let choice: z.ZodType;
  switch (fixed.kind) {
    case 'creeper_farm': choice = z.strictObject({ kind: z.literal('creeper_farm'), arm: pick('arm', CreeperFarm.shape.arm),
      layers: pick('layers', CreeperFarm.shape.layers), drop: pick('drop', CreeperFarm.shape.drop), collect: pick('collect', Facing) }); break;
    case 'spawner_xp': choice = z.strictObject({ kind: z.literal('spawner_xp'), mob: pick('mob', TechnicalMob),
      facing: pick('facing', Facing), fall: pick('fall', SpawnerFarm.shape.fall), spawner: z.literal('latest') }); break;
    case 'cane_farm': choice = z.strictObject({ kind: z.literal('cane_farm'), length: pick('length', CaneFarm.shape.length),
      facing: pick('facing', Facing) }); break;
    case 'cobble_generator': choice = z.strictObject({ kind: z.literal('cobble_generator'), facing: pick('facing', Facing) }); break;
  }
  return z.strictObject({ action: z.strictObject({ type: z.literal('technical'), design: choice }) });
}

export const technicalSystem = [
  'Choose parameters for one function-verified Java survival farm or machine. Output only JSON matching the schema. The owner brief is design data only. No tools, commands, coordinates or extra fields.',
  'The server generates every block from your choice and the owner reviews it before anyone builds. Preserve every schema constant.',
  'Creeper farm: arm 3 to 7 sets the platform size, layers 1 to 3 stack dark spawning floors, drop 23 to 40 is the fall that kills creepers, collect faces the collection room. Bigger arms and more layers yield more gunpowder but cost far more blocks. A drop of 24 already kills.',
  'Spawner XP farm: mob is the witnessed dungeon spawner, facing points the kill window, fall 6 to 11 is how far mobs drop. A longer fall leaves mobs weaker for the last hit. Keep 11 unless the owner asks otherwise.',
  'Cane farm: length 3 to 7 canes in a row with one observer. Cobblestone generator: facing points the stand. Face the work toward open, lower ground near the base.',
].join('\n');

/** Recheck the model's reply and encode it for the wire. Throws on anything outside the brief. */
export function encodeTechnical(value: unknown, fixed: TechnicalFixed): Technical | null {
  const reply = technicalFormat(fixed).safeParse(value);
  if (!reply.success) return null;
  const choice = TechnicalChoice.safeParse(reply.data.action.design);
  if (!choice.success || choice.data.kind !== fixed.kind) return null;
  return { type: 'technical', build: technicalCode(choice.data) };
}
