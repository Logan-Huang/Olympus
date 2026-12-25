// What a drawing may name, and how each block stands, holds, turns and lights. Pure data.
import table from './blocks.json' with { type: 'json' };

/** The first value of each property is the one the game takes when a drawing says nothing. */
export type Row = {
  item: string; family: string; shape: string; props: Readonly<Record<string, readonly string[]>>; light?: number; falls?: boolean;
};
export type Props = readonly (readonly [key: string, value: string])[];
export const rows: ReadonlyMap<string, Row> = new Map(Object.entries(table as unknown as Record<string, Row>));

export const facings: readonly string[] = ['north', 'east', 'south', 'west'];
/** Steps for north, east, south, west. */
export const stepX: readonly number[] = [0, 1, 0, -1];
export const stepZ: readonly number[] = [-1, 0, 1, 0];

/** A body fits, surface at half height, surface on top, climbable, lower half free, opens by hand. */
export const PASS = 1, HALF = 2, TOP = 4, CLIMB = 8, LOW = 16, HATCH = 32;
/** Carries others, sturdy top, posts on top, lanterns below, sturdy sides, falls, stops light, foliage. */
export const HOLD = 64, UP = 128, POST = 256, UNDER = 512, SIDE = 1024, FALL = 2048, OPAQUE = 4096, LEAFY = 8192;
const CUBE = TOP | HOLD | UP | POST | UNDER | SIDE | OPAQUE;

/** What a block asks of its neighbours. */
export const FREE = 0, DOOR = 1, BED = 2, TALL = 3, TORCH = 4, LADDER = 5, WALL = 6, LANTERN = 7, CARPET = 8, PLANT = 9,
  FLOOR = 10, FACE = 11, CEILING = 12, FRONT = 13, GATE = 14, HINGED = 15, BRACKET = 16;

const tallPlants = /^(?:sunflower|lilac|rose_bush|peony|pitcher_plant|tall_grass|large_fern|small_dripleaf)$/;
const clearCubes = /glass$|copper_grate$|^(?:ice|slime_block|honey_block|mangrove_roots)$/;
const fronts = /(?:^|_)(?:chest|furnace|barrel|smoker|loom|lectern|stonecutter|carved_pumpkin|jack_o_lantern|bookshelf|shelf)$/;
const sandPlants = /^(?:cactus|dead_bush|short_dry_grass|tall_dry_grass|bamboo)$/;
const netherPlants = /^(?:crimson|warped)_(?:fungus|roots)$|^nether_sprouts$/;
const earth = /^(?:grass_block|dirt|coarse_dirt|rooted_dirt|podzol|mycelium|mud|muddy_mangrove_roots|moss_block|pale_moss_block|farmland)$/;

/** Whether a plant grows on a block. */
export function grows(plant: string, below: string, sturdy: boolean) {
  if (/^(?:(?:red|brown)_mushroom|leaf_litter)$/.test(plant)) return sturdy;
  if (/^(?:wheat|carrots|potatoes|beetroots)$/.test(plant)) return below === 'farmland';
  if (plant === 'cactus_flower') return sturdy || below === 'cactus';
  if (plant === 'small_dripleaf') return /^(?:clay|moss_block|pale_moss_block)$/.test(below);
  if (netherPlants.test(plant) && /_nylium$|^soul_soil$/.test(below)) return true;
  if (sandPlants.test(plant) && /^(?:red_)?sand$/.test(below)) return true;
  return plant !== 'cactus' && earth.test(below);
}
/** What to lay under a plant on open ground. */
export const soilFor = (plant: string) => plant === 'cactus' ? 'sand' : plant === 'small_dripleaf' ? 'clay'
  : /^(?:wheat|carrots|potatoes|beetroots)$/.test(plant) ? 'farmland' : 'dirt';

/** Shape and properties as the few facts the review needs. */
function facts(id: string, row: Row, get: (key: string) => string | undefined): [traits: number, needs: number] {
  const iron = id.startsWith('iron_');
  switch (row.shape) {
    case 'cube': case 'column': return [clearCubes.test(id) ? CUBE & ~OPAQUE : CUBE, row.props.facing && fronts.test(id) ? FRONT : FREE];
    case 'leaves': return [TOP | HOLD | LEAFY, FREE];
    case 'stairs': return get('half') === 'top' ? [TOP | HOLD | UP | POST, FREE] : [HALF | HOLD | UNDER, FREE];
    case 'slab': return get('type') === 'double' ? [CUBE, FREE] : get('type') === 'top' ? [TOP | LOW | HOLD | UP | POST, FREE]
      : [HALF | HOLD | UNDER, FREE];
    case 'wall': case 'fence': case 'pane': case 'bars': return [HOLD | POST | UNDER, FREE];
    case 'chain': return [(get('axis') ?? 'y') === 'y' ? HOLD | POST | UNDER : HOLD, FREE];
    case 'gate': return [PASS, GATE];
    case 'door': return [iron ? 0 : PASS, DOOR];
    case 'trapdoor': return [get('open') === 'true' ? PASS | HOLD
      : (get('half') === 'top' ? TOP | LOW : HALF) | HOLD | (iron ? 0 : HATCH), HINGED];
    case 'lantern': return [0, LANTERN];
    case 'torch': return [PASS, id.includes('wall_') ? WALL : TORCH];
    case 'ladder': return [PASS | CLIMB, LADDER];
    case 'bed': return [HALF, BED];
    case 'carpet': return [PASS, CARPET];
    case 'plant': return [PASS, tallPlants.test(id) ? TALL : id === 'spore_blossom' || id === 'hanging_roots' ? CEILING
      : id === 'shelf_mushroom' ? WALL : PLANT];
    case 'pot': return [0, CARPET];
    default:
  }
  if (/_button$|^lever$/.test(id)) return [PASS, FACE];
  if (id.endsWith('_wall_hanging_sign')) return [PASS, BRACKET];
  if (/_wall_(?:sign|banner)$/.test(id)) return [PASS, WALL];
  if (id.endsWith('_hanging_sign')) return [PASS, CEILING];
  if (/(?:_sign|_banner|_pressure_plate)$|^(?:snow|amethyst_cluster)$/.test(id)) return [PASS, FLOOR];
  if (id.endsWith('candle')) return [0, FLOOR];
  if (/_rod$|^(?:brewing_stand|hopper|grindstone|decorated_pot|pointed_dripstone)$/.test(id)) return [HOLD, FREE];
  if (/campfire$|^daylight_detector$/.test(id)) return [HALF | HOLD, FREE];
  return [TOP | HOLD, row.props.facing && fronts.test(id) ? FRONT : FREE];
}

export type State = {
  readonly id: string; readonly row: Row; readonly props: Props; readonly text: string;
  readonly traits: number; readonly needs: number; readonly light: number;
};

/** The item that places a written state. Empty for a second half and for empty cells. */
export function itemOf(state: string) {
  return /[[,](?:half=upper|part=head)[,\]]/.test(state) ? '' : rows.get(state.split('[', 1)[0]!)?.item ?? '';
}

const nothing: Row = { item: '', family: '', shape: 'other', props: {} };

/** Every block state of one drawing under a small number. 0 is an untouched cell, 1 a cleared one. */
export class States {
  readonly list: State[] = [];
  private readonly numbers = new Map<string, number>();
  private readonly turns: Int32Array[] = [];

  constructor() {
    for (const text of ['structure_void', 'air'])
      this.list.push({ id: text, row: nothing, props: [], text, traits: PASS, needs: FREE, light: 0 });
  }

  at(index: number) { return this.list[index]!; }

  number(id: string, props: Props): number {
    const row = rows.get(id)!;
    // A leaf placed by hand stays. The mark tells it from a wild one.
    if (row.shape === 'leaves' && !props.length) props = [['persistent', 'true']];
    const sorted = props.length < 2 ? props : [...props].sort(([a], [b]) => a < b ? -1 : 1);
    const text = sorted.length ? id + '[' + sorted.map(([k, v]) => k + '=' + v).join(',') + ']' : id;
    const known = this.numbers.get(text);
    if (known !== undefined) return known;
    const get = (key: string) => sorted.find(p => p[0] === key)?.[1];
    const [traits, needs] = facts(id, row, get);
    const light = get('lit') === 'false' ? 0 : row.light ?? 0;
    this.numbers.set(text, this.list.length);
    this.list.push({ id, row, props: sorted, text, traits: row.falls ? traits | FALL : traits, needs, light });
    return this.list.length - 1;
  }

  value(index: number, key: string) { return this.at(index).props.find(p => p[0] === key)?.[1]; }

  with(index: number, key: string, value: string) {
    const s = this.at(index);
    return this.number(s.id, [...s.props.filter(p => p[0] !== key), [key, value]]);
  }

  /** The heading of a state, 0..3 clockwise from north, or -1. */
  heading(index: number) { return facings.indexOf(this.value(index, 'facing') ?? ''); }

  /** The items one cell of this state costs. The second half of a pair costs nothing. */
  units(index: number) {
    if (index < 2) return 0;
    const get = (key: string) => this.value(index, key);
    if (get('half') === 'upper' || get('part') === 'head') return 0;
    if (get('type') === 'double') return 2;
    return Number(get('layers') ?? get('candles') ?? get('flower_amount') ?? get('segment_amount') ?? 1);
  }

  /** The same state after `code & 3` clockwise quarter turns and, with bit 2, a swap of east and west. */
  turned(index: number, code: number) {
    if (index < 2 || code === 0) return index;
    const known = this.turns[index] ??= new Int32Array(8);
    if (known[code]) return known[code]!;
    const s = this.at(index), quarter = code & 3, flip = code > 3;
    const props = s.props.map(([key, value]): readonly [string, string] => {
      if (key === 'facing') {
        const from = facings.indexOf(value);
        if (from < 0) return [key, value];
        const to = from + quarter & 3;
        return [key, facings[flip && to % 2 === 1 ? 4 - to : to]!];
      }
      if (key === 'axis' && value !== 'y' && quarter % 2 === 1) return [key, value === 'x' ? 'z' : 'x'];
      if (key === 'rotation') {
        const to = Number(value) + 4 * quarter & 15;
        return [key, String(flip ? 16 - to & 15 : to)];
      }
      return [key, flip && value === 'left' ? 'right' : flip && value === 'right' ? 'left' : value];
    });
    return known[code] = this.number(s.id, props);
  }
}
