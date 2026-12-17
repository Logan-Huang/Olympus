import { Bearing, Woods, type Profile, type SiteOrder, type Work } from './data.ts';

export const materials = {
  shovel: 'Shovel', hoe: 'Hoe', wheat_seeds: 'Wheat seeds', planks: 'Planks',
  cobblestone: 'Cobblestone', stairs: 'Wooden stairs', log: 'Logs', torch: 'Torch',
  crafting_table: 'Crafting table', chest: 'Chest', fence: 'Wooden fences', ladder: 'Ladders', dirt: 'Dirt · temporary',
} as const;
type Supply = keyof typeof materials;
type Tile = Exclude<Supply, 'shovel'|'hoe'> | 'path' | 'lane' | 'bank';
export type Piece = { along: number; right: number; y: number; item: Tile };

const offsets = { north: [0,-1], east: [1,0], south: [0,1], west: [-1,0] } as const;
export function location(w: SiteOrder, along: number, right: number, up = 0) {
  const [dx,dz] = offsets[w.direction];
  return { x: w.x + dx*along - dz*right, z: w.z + dz*along + dx*right, y: w.y + up };
}

const choices = Woods.options;
function accepts(key: Supply, item: string) {
  const id = item.replace(/^minecraft:/, '');
  if (key === 'hoe' || key === 'shovel') return !id.includes(':') && id.endsWith('_' + key);
  if (key === 'log') return choices.some(wood => id === (wood === 'bamboo' ? 'bamboo_block' :
    wood === 'crimson' || wood === 'warped' ? wood + '_stem' : wood + '_log'));
  if (key === 'planks' || key === 'stairs' || key === 'fence') return choices.some(wood => id === wood + '_' + key);
  return id === key;
}

export const descriptions: Record<Work, string> = {
  road: 'Flatten uncovered dirt or grass. The shovel needs one use available per block.',
  garden: 'Till clear dirt or grass, then sow wheat. The hoe needs one use available per block. Water is separate.',
  bridge: 'Start at the first open gap. Match its exact length between two visible, level banks. Leave the span clear.',
  wall: 'Alternate three and two blocks of cobblestone, starting with three. Leave space overhead.',
  bench: 'Set a row of wooden stairs. The seats face the access lane, with the backs on the opposite side.',
  lamps: 'Place a two-log post and torch at the start and every fourth block after it. Keep three blocks of height clear.',
  workshop: 'Place a crafting table, a plank with a torch above and a chest in that order. Leave space to open the chest.',
  porch: 'Match the entrance width. End posts support a continuous canopy. Leave the central approach clear for the door.',
  balcony: 'Start at the back corner. The raised deck extends three rows toward the right. The builder removes the dirt support and climbs the central ladder.',
};

/** A local estimate matching the bounded server job. It never asserts the site is clear. */
export function sitePlan(order: SiteOrder, inventory?: Profile['inventory']) {
  const { kind, length: span } = order;
  const cells: Piece[] = [];
  const cost = new Map<Supply, number>();
  function place(item: Tile, along: number, y: number, right = 0) {
    cells.push({ item, along, right, y });
    if (item !== 'path' && item !== 'lane' && item !== 'bank') cost.set(item, (cost.get(item) ?? 0) + 1);
  }
  if (kind === 'road' || kind === 'garden') cost.set(kind === 'road' ? 'shovel' : 'hoe',1);
  if (kind === 'bridge') { place('bank', -1,-1); place('bank',span,-1); }
  for (let i = 0; i < span; i++) {
    const edge = Math.min(i, span - 1 - i);
    const middle = i === Math.floor(span/2);
    if (kind === 'balcony') { place('lane',i,-1,3); place('lane',i,-1,4); }
    else if (kind !== 'bridge') place('lane',i,-1,1);
    switch (kind) {
      case 'road': place('path',i,-1); break;
      case 'garden': place('wheat_seeds',i,-1); break;
      case 'bridge': place('planks',i,-1); break;
      case 'bench': place('stairs',i,0); break;
      case 'wall': for (let y=0;y<(i%2 ? 2 : 3);y++) place('cobblestone',i,y); break;
      case 'lamps':
        if (i%4===0) { place('log',i,0); place('log',i,1); place('torch',i,2); }
        break;
      case 'workshop':
        place(i === 0 ? 'crafting_table' : i === 1 ? 'planks' : 'chest',i,0);
        if (i === 1) place('torch',i,1);
        break;
      case 'porch':
        if (!edge) { place('log',i,0); place('log',i,1); }
        if (edge===1) { place('planks',i,0); place('torch',i,1); }
        place('planks',i,2);
        break;
      case 'balcony':
        for (const d of [0,1,2]) {
          if ((!edge && d!==1) || middle && d===2) place('log',i,0,d);
          if (!i && d===1) place('dirt',i,0,d);
          place('planks',i,1,d);
          if (d===0 || d===1 && !edge || d===2 && !middle) place('fence',i,2,d);
        }
        if (middle) { place('ladder',i,1,3); place('ladder',i,0,3); }
    }
  }
  const right = Bearing.options[(Bearing.options.indexOf(order.direction)+1)%4]!;
  const end = location(order,span-1,0);
  const entrance = kind === 'balcony' ? location(order,Math.floor(span/2),3) : undefined;
  const requirements = [...cost.entries()].map(([item, required]) => {
    const carried = inventory?.reduce((n, stack) => n + (accepts(item, stack.item) ? stack.count : 0),0);
    return { item, label:materials[item], required, carried };
  });
  return { cells, requirements, end, right, entrance };
}
