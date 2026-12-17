import type { Cell, Project } from './data';

const tones: Record<string, string> = {
  oak: '#e8ba79', birch: '#f1dda7', spruce: '#ae7951', jungle: '#d59573',
  acacia: '#d9794c', dark_oak: '#a07250', mangrove: '#ad564a', cherry: '#ecb3bb',
  pale_oak: '#e5dbcd', poplar: '#d3c587', crimson: '#99465f', warped: '#429886', bamboo: '#d8c16b',
};
export function woodTone(item: string) {
  const species = item.replace(/^minecraft:/, '').replace(/_(planks|door|log|stem|block|fence|stairs|slab)$/, '');
  if (species === 'torch') return '#f3ab57';
  if (species === 'ladder') return '#d1a06a';
  return Object.hasOwn(tones, species) ? tones[species]! : '#e0b47a';
}

type Block = Project['blocks'][number];

function spin(b: Block, turns: number) {
  let { x, z } = b;
  for (let i = 0; i < turns; i++) [x, z] = [-z, x];
  return { ...b, role: b.role.toLowerCase(), x, z, u: (x - z) * 20, v: (x + z) * 10 - b.y * 22 };
}

export function previewGeometry(plan: Project, terrain: Cell[], turns: number) {
  const confirmed = new Set(plan.placedIndices ?? []);
  const parts = plan.blocks.map((b, i) => ({ ...spin(b, turns), verified: confirmed.has(i) }));
  const door = parts.find(p => p.role === 'door');
  const minX = Math.min(...parts.map(p => p.x)), maxX = Math.max(...parts.map(p => p.x));
  const minZ = Math.min(...parts.map(p => p.z)), maxZ = Math.max(...parts.map(p => p.z));
  const width = maxX - minX + 1, depth = maxZ - minZ + 1;
  const ridgeX = plan.name.toLowerCase() === 'forest lodge' ? width > depth
    : door ? (door.z === minZ || door.z === maxZ) : true;
  const occupied = new Map(parts.map(p => [[p.x,p.y,p.z].join('/'), p]));
  const step = (b: Block) => ridgeX ? b.x < (minX + maxX) / 2 ? 'east' : 'west'
    : b.z < (minZ + maxZ) / 2 ? 'south' : 'north';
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
    const adjacent = (dx:number, dz:number) => {
      const neighbor = occupied.get([b.x+dx,b.y,b.z+dz].join('/'));
      if (!neighbor || neighbor.item.endsWith('_slab') || ['door','light','ladder'].includes(neighbor.role)) return false;
      if (!neighbor.item.endsWith('_stairs')) return true;
      // A stair presents only one full-height vertical support face.
      return step(neighbor) === (dx === -1 ? 'east' : dx === 1 ? 'west' : dz === -1 ? 'south' : 'north');
    };
    return {
      ...b,
      step: step(b),
      alongX: ridgeX,
      near: door ? (ridgeX ? door.z > (minZ+maxZ)/2 : door.x > (minX+maxX)/2) : false,
      rails: b.item.endsWith('_fence') ? {
        west:adjacent(-1,0), east:adjacent(1,0), north:adjacent(0,-1), south:adjacent(0,1),
      } : undefined,
    };
  }).sort((a,b) => a.x + a.z - b.x - b.z || a.y - b.y);
  return { pieces, width, depth, hasGround: !!ground.length, layers: [...new Set(parts.map(b => b.y))].sort((a,b) => a-b) };
}

export function workGroups(plan: Project) {
  const verified = new Set(plan.placedIndices ?? []);
  const groups = [
    ['Footings', ['foundation']],
    ['Walls and entry', ['post', 'wall', 'door', 'window', 'light']],
    ['Eaves and roof', ['trim', 'roof']],
    ['Access and railings', ['ladder', 'railing']],
  ] as const;
  return groups.flatMap(([label, kinds]) => {
    const indexes = plan.blocks.flatMap((b, index) => kinds.some(role => role === b.role.toLowerCase()) ? [index] : []);
    return indexes.length ? [{ label, total: indexes.length,
      count: plan.placedIndices ? indexes.filter(index => verified.has(index)).length : undefined }] : [];
  });
}
