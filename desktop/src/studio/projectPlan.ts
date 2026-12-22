import type { Project } from '../data.ts';
import { previewGeometry } from '../building.ts';
import { bearings, flip } from './blocks.ts';
import { finishScene } from './finishScene.ts';
import { customScene } from './custom.ts';
import type { StudioBlock, StudioPlan } from './types.ts';

/** Polling produces fresh receipts even if only the crew, inventories or progress changed. */
export function sameProjectModel(a: Project, b: Project) {
  const previous=a.finishes??[], next=b.finishes??[];
  if(previous.length!==next.length || previous.length && (a.x!==b.x || a.y!==b.y || a.z!==b.z))return false;
  if(!previous.every((p,i)=>{
    const q=next[i]!;
    return p.x===q.x && p.y===q.y && p.z===q.z && p.item===q.item && p.facing===q.facing && p.role===q.role;
  }))return false;
  return a.name === b.name && a.custom===b.custom && a.site?.facing === b.site?.facing
    && a.decor?.facade===b.decor?.facade && a.decor?.garden===b.decor?.garden && a.decor?.skyline===b.decor?.skyline
    && a.blocks.length === b.blocks.length && a.blocks.every((p, i) => {
    const q = b.blocks[i]!;
    return p.x === q.x && p.y === q.y && p.z === q.z && p.item === q.item && p.role === q.role && p.state===q.state;
  });
}

/** Use the server's placements, including site rotation.
 * The server records a door as one placement. Its upper half is implicit in Java. */
export function projectScene(project: Project, roof = true, observed = false): { plan: StudioPlan; front: number } | null {
  if (!project.blocks.length) return null;
  if(project.custom) {
    const cells=project.blocks.map(p=>({...p,state:p.state??p.item}));
    return {plan:customScene(project.name,cells,roof),front:0};
  }
  const { pieces, width, depth, front:side } = previewGeometry(project, [], 0);
  const x0 = Math.min(...pieces.map(p => p.x)), z0 = Math.min(...pieces.map(p => p.z));
  const y0 = Math.min(...pieces.map(p => p.y));
  const turns = bearings.indexOf(side), front = turns * Math.PI / 2;
  const blocks: StudioBlock[] = [];
  const visible: StudioBlock[] = [];
  const occupied=new Set(pieces.map(p=>[p.x,p.y,p.z].join(',')));
  for (const p of pieces) {
    const item = p.item;
    const {x,y,z}=p;
    const add=(block:StudioBlock)=>{
      blocks.push(block);
      if(roof || !p.overhead)visible.push({...block,x:block.x-x0,z:block.z-z0,y:block.y-y0+2});
    };
    const role = p.role === 'roof' || p.role === 'foundation' ? p.role
      : p.role === 'post' || p.role === 'wall' ? 'wall' : 'detail';
    // A state supplied by the project takes priority over the legacy roof,
    // door and railing guesses used for older item-only receipts.
    const explicit=p.state?.replace(/^minecraft:/,'');
    if (explicit?.startsWith(item+'[')) {
      add({x,y,z,role,state:explicit});
      if (item.endsWith('_door') && explicit.includes('half=lower') && !occupied.has([x,y+1,z].join(',')))
        add({x,y:y+1,z,role,state:explicit.replace('half=lower','half=upper')});
      continue;
    }
    let state = item;
    if (item.endsWith('_door')) {
      const base = item + '[facing=' + flip[side] + ',half=';
      add({ x, y: y + 1, z, state: base + 'upper]', role });
      state = base + 'lower]';
    } else if (item.endsWith('_stairs')) state += '[facing=' + p.step + ',half=bottom]';
    else if (item.endsWith('_slab')) state += '[type=bottom]';
    else if (item === 'ladder') state += '[facing=' + flip[side] + ']';
    else if (p.links) {
      const links = p.links;
      const wall = item.endsWith('_wall');
      state += '[' + bearings.map(dir => dir + '=' + (wall ? links[dir] ? 'low' : 'none' : links[dir])).join(',') + ']';
    }
    add({ x, y, z, role, state });
  }
  const staged=finishScene(project,blocks,turns,width,depth,roof,observed);
  if(staged)return {plan:staged,front};
  const height = Math.max(...visible.map(p => p.y + 1));
  if (!visible.length || Math.max(width, depth, height) > 120) return null;
  return { plan: { name: project.name, width, depth, height, blocks:visible }, front };
}
