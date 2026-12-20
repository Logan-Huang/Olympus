import type { Cell, Project } from './data';
import { bearings, connects, steps, type Dir } from './studio/blocks.ts';

const tones: Record<string, string> = {
  oak: '#e8ba79', birch: '#f1dda7', spruce: '#ae7951', jungle: '#d59573',
  acacia: '#d9794c', dark_oak: '#a07250', mangrove: '#ad564a', cherry: '#ecb3bb',
  pale_oak: '#e5dbcd', poplar: '#d3c587', crimson: '#99465f', warped: '#429886', bamboo: '#d8c16b',
};
const dyes: Record<string,string> = {
  white:'#efebe4',orange:'#ec8534',magenta:'#c75fb9',light_blue:'#6ebce0',yellow:'#efd057',lime:'#90c645',
  pink:'#ea99ad',gray:'#797b7f',light_gray:'#bcb8b3',cyan:'#34a0a9',purple:'#9750ba',blue:'#485dba',
  brown:'#966346',green:'#758949',red:'#c64b38',black:'#393740',
};
export function woodTone(item: string) {
  const id = item.replace(/^minecraft:/, '').replace(/^stripped_/,'');
  const dye = id.replace(/_(?:stained_glass(?:_pane)?|concrete|terracotta)$/, '');
  if (dye !== id && Object.hasOwn(dyes, dye)) return dyes[dye]!;
  if (id.includes('glass')) return id === 'tinted_glass' ? '#766b8c' : '#9ed7e3';
  if (id.includes('deepslate') || id.includes('blackstone')) return '#696677';
  if (id.includes('nether_brick')) return '#803e48';
  if (id.includes('red_sandstone')) return '#d67a48';
  if (id.includes('sandstone')) return '#e2cea1';
  if (id.includes('mossy')) return '#878f77';
  if (id.includes('granite') || id.startsWith('brick') || id === 'terracotta') return '#bd7761';
  if (id.includes('diorite') || id.includes('quartz')) return '#e3ded6';
  if (id.includes('stone') || id.includes('andesite')) return '#a0a4a9';
  const species = id.replace(/_(planks|door|log|wood|stem|hyphae|block|fence|stairs|slab)$/, '');
  if (species === 'torch') return '#f3ab57';
  if (species === 'ladder') return '#d1a06a';
  return Object.hasOwn(tones, species) ? tones[species]! : '#e0b47a';
}

type Block = Project['blocks'][number];

function spin(b: Block, turns: number) {
  let { x, z } = b;
  for (let i = 0; i < turns; i++) [x, z] = [-z, x];
  return { ...b, item: b.item.replace(/^minecraft:/,''), role: b.role.toLowerCase(), x, z,
    u: (x - z) * 20, v: (x + z) * 10 - b.y * 22 };
}

export function previewGeometry(plan: Project, terrain: Cell[], turns: number) {
  const confirmed = new Set(plan.placedIndices ?? []);
  const parts = plan.blocks.map((b, i) => ({ ...spin(b, turns), verified: confirmed.has(i) }));
  const door = parts.find(p => p.role === 'door');
  const minX = Math.min(...parts.map(p => p.x)), maxX = Math.max(...parts.map(p => p.x));
  const minZ = Math.min(...parts.map(p => p.z)), maxZ = Math.max(...parts.map(p => p.z));
  const width = maxX - minX + 1, depth = maxZ - minZ + 1;
  const gallery = (Math.max(width,depth) === 11 && Math.min(width,depth) === 7
    || Math.max(width,depth) === 15 && Math.min(width,depth) === 9) && parts.some(p => p.role === 'post');
  // BuildLayout assigns the two slopes in the entrance's local frame. The
  // centre column belongs to the right worker even after a half turn.
  const edges = door ? [door.z-minZ, maxX-door.x, maxZ-door.z, door.x-minX] : [];
  const facing = door ? edges.indexOf(Math.min(...edges)) :
    ((plan.site ? bearings.indexOf(plan.site.facing) : 0) + turns) % 4;
  const front = bearings[facing]!;
  const ridgeX = facing % 2 === 0;
  const center = ridgeX ? door?.x ?? (minX+maxX)/2 : door?.z ?? (minZ+maxZ)/2;
  const occupied = new Map(parts.map(p => [[p.x,p.y,p.z].join('/'), p]));
  const step = (b: Block) => {
    const column = ((ridgeX ? b.x : b.z) - center) * (facing < 2 ? 1 : -1);
    return bearings[(facing+(column<0?1:3))%4]!;
  };
  const ground: (ReturnType<typeof spin> & { verified: boolean })[] = [];
  if (plan.x != null && plan.y != null && plan.z != null) {
    for (const cell of terrain) {
      const x = cell.x - plan.x, y = cell.y - plan.y, z = cell.z - plan.z;
      const slot = spin({ x, y, z, role: 'terrain', item: cell.block }, turns);
      if (slot.x < minX - 1 || slot.x > maxX + 1 || slot.z < minZ - 1 || slot.z > maxZ + 1) continue;
      // Clip obscuring foreground columns. Each tile comes from a real, visible surface.
      if (slot.y > 0 || slot.y < -3 || slot.y === 0 && slot.x >= minX && slot.x <= maxX && slot.z >= minZ && slot.z <= maxZ) continue;
      if (occupied.has([slot.x,slot.y,slot.z].join('/'))) continue;
      ground.push({ ...slot, verified: true });
    }
  }
  const pieces = [...parts, ...ground].map(b => {
    const adjacent = (dir:Dir) => {
      const [dx,dz] = steps[dir];
      const neighbor = occupied.get([b.x+dx,b.y,b.z+dz].join('/'));
      if (!neighbor) return false;
      return connects(b.item, dir, neighbor.item.endsWith('_stairs') ?
        neighbor.item+'[facing='+step(neighbor)+']' : neighbor.item);
    };
    const links = /(?:_fence|_wall|_pane|iron_bars)$/.test(b.item)
      ? { west: adjacent('west'), east: adjacent('east'), north: adjacent('north'), south: adjacent('south') } : undefined;
    return {
      ...b,
      overhead: b.role === 'roof' || gallery && b.y >= 2 && b.role !== 'terrain',
      step: step(b),
      alongX: ridgeX,
      near: front==='east' || front==='south',
      links,
      pane: b.item.endsWith('glass_pane') && links ? {
        across: links.west || links.east, along: links.north || links.south,
      } : undefined,
      rails: b.item.endsWith('_fence') ? links : undefined,
    };
  }).sort((a,b) => a.x + a.z - b.x - b.z || a.y - b.y);
  return { pieces, width, depth, front, hasGround: !!ground.length, layers: [...new Set(parts.map(b => b.y))].sort((a,b) => a-b) };
}

export function workGroups(plan: Project) {
  const verified = new Set(plan.placedIndices ?? []);
  const groups = [
    ['Footings', ['foundation']],
    ['Floor', ['floor']],
    ['Walls and entry', ['post', 'wall', 'door', 'window', 'light', 'detail']],
    ['Interior', ['furniture']],
    ['Eaves and roof', ['trim', 'roof']],
    ['Access and railings', ['ladder', 'railing']],
  ] as const;
  return groups.flatMap(([label, kinds]) => {
    const indexes = plan.blocks.flatMap((b, index) => kinds.some(role => role === b.role.toLowerCase()) ? [index] : []);
    return indexes.length ? [{ label, total: indexes.length,
      count: plan.placedIndices ? indexes.filter(index => verified.has(index)).length : undefined }] : [];
  });
}
