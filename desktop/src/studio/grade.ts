import type { Snapshot } from '../data.ts';
import { slopeDirection } from './mountain.ts';
import { stairs } from './blocks.ts';
import type { StudioPlan } from './types.ts';

type Footprint=Pick<StudioPlan,'width'|'depth'|'height'>;
type Survey = Pick<Snapshot,'terrain'|'protectedAreas'|'dimension'|'buildings'|'project'|'storage'>;
export type Grade = {
  x:number; z:number; low:number; high:number; observed:number; width:number; depth:number;
  surface:Int16Array; known:Uint8Array;
};
const ground=/^(?:grass_block|dirt|coarse_dirt|rooted_dirt|podzol|moss_block|mud|mycelium|sand|red_sand|gravel|clay|stone|granite|diorite|andesite|terracotta|snow_block|sandstone|tuff)$/;
const obstruction=/(?:lava|water|_planks|_stairs|_fence|_door|_slab|chest|barrel|furnace|crafting_table|_bricks|_bed|obsidian)$/;
export function survey(data:Survey, cx:number, cz:number, plan:Footprint, mountain=false): Grade {
  if(![cx,cz].every(n=>Number.isInteger(n)&&Math.abs(n)<29999900)) throw Error('Enter whole Overworld coordinates.');
  if(data.dimension!=='minecraft:overworld') throw Error('Open an Overworld survey.');
  const {width,depth}=plan;
  const x=cx-Math.floor(width/2),z=cz-Math.floor(depth/2);
  const inside=(a:number,b:number,w=1,d=1)=>a<x+width&&a+w>x&&b<z+depth&&b+d>z-(mountain?0:8);
  if(data.protectedAreas.some(a=>a.dimension===data.dimension&&inside(a.minX,a.minZ,a.maxX-a.minX+1,a.maxZ-a.minZ+1))
    || data.buildings?.some(b=>inside(b.x,b.z,b.width,b.depth))
    || data.storage?.some(b=>b.dimension===data.dimension&&inside(b.x,b.z))
    || (data.project?.x!=null && data.project.z!=null && inside(data.project.x,data.project.z,16,16)))
    throw Error('Move the center away from the recorded project, storage or protected area.');
  const surface=new Int16Array(width*depth),known=new Uint8Array(surface.length);
  const queue:number[]=[];
  let low=320,high=-65;
  for(const cell of data.terrain) {
    if(!inside(cell.x,cell.z)||![cell.x,cell.y,cell.z].every(Number.isInteger)) continue;
    const block=cell.block.replace(/^minecraft:/,'');
    if(obstruction.test(block)||mountain&&/(?:_log|_wood|_leaves|_stem|_hyphae)$/.test(block)) throw Error('Move the footprint away from observed fluids, trees and construction.');
    if(cell.z<z||!ground.test(block)||cell.y< -64 || cell.y>319) continue;
    const i=cell.x-x+(cell.z-z)*width;
    if(known[i]) throw Error('Duplicate terrain observation.');
    surface[i]=cell.y;
    known[i]=1;
    low=Math.min(low,cell.y); high=Math.max(high,cell.y);
    queue.push(i);
  }
  const observed=queue.length;
  if(observed<48) throw Error('Explore more of this area first. At least 48 ground observations are needed.');
  if(!mountain&&(high-low>6 || high+plan.height>319)) throw Error('The grade exceeds six blocks or the roof would exceed the world limit.');
  // Multi-source flood, deterministic tie order. Never treat a propagated elevation as a sighting.
  const seen=known.slice();
  queue.sort((a,b)=>a-b);
  for(const i of queue) for(const n of [i-1,i+1,i-width,i+width]) {
    if(n<0||n>=surface.length||seen[n]||Math.abs(i%width-n%width)>1) continue;
    seen[n]=1;
    surface[n]=surface[i]!;
    queue.push(n);
  }
  const result={x,z,low,high,observed,width,depth,surface,known};
  if(mountain) slopeDirection(result);
  return result;
}

/** The first occupied cell in each column starts one above its observed or estimated surface.
 * Set the garden on the level platform. The front flight extends into the apron to the north. */
export function raised(plan:StudioPlan,grade:Grade):StudioPlan {
  const {width,depth,low,high,surface}=grade;
  if(width!==plan.width||depth!==plan.depth) throw Error('Footprint changed.');
  const rise=high-low, center=Math.floor(width/2);
  const entry=Math.max(...surface.slice(center-3,center+4))-low;
  const apron=rise+2-entry;
  const blocks=plan.blocks.map(b=>({...b,y:b.y+rise,z:b.z+apron,
    // A pond over a rising hillside needs a stable lining even when an editor omits terrain.
    state:b.y===0 && b.state==='gravel'?'clay':b.y===0 && (b.x===0||b.x===width-1||b.z===0||b.z===depth-1)?'stone_bricks':b.state}));
  for(let z=0;z<depth;z++) for(let x=0;x<width;x++) {
    const border=x===0||x===width-1||z===0||z===depth-1;
    const post=(x===0||x===width-1?z:x)%5===0;
    for(let y=surface[z*width+x]!-low;y<rise;y++) {
      const stone=post?'chiseled_stone_bricks':(x*5+z+3*y)%7<2?'mossy_stone_bricks':'stone_bricks';
      blocks.push({x,y,z:z+apron,state:border?stone:'stone',role:'foundation'});
    }
  }
  for(let offset=-3;offset<=3;offset++) for(let z=0;z<apron;z++) {
    const x=center+offset,side=Math.abs(offset)===3;
    for(let y=surface[x]!-low;y<=entry+z;y++)
      blocks.push({x,y,z,state:y<entry+z||side?'stone_bricks':stairs('stone_brick','south'),role:'foundation'});
    if(side) blocks.push({x,y:entry+z+1,z,state:'stone_brick_slab',role:'detail'});
  }
  return {...plan,blocks,height:plan.height+rise,depth:depth+apron};
}

/** A small bounded search around the selected player. Prefer evidence over a flatter guess. */
export function suggest(data:Survey, x:number, z:number, plan:Footprint, mountain=false) {
  let best:Grade|undefined;
  for(let i=-32;i<=32;i+=8) for(let j=-32;j<=32;j+=8) {
    try {
      const grade=survey(data,x+i,z+j,plan,mountain);
      if(!best||grade.observed>best.observed) best=grade;
    } catch(error) {
      if(!(error instanceof Error)) throw error;
    }
  }
  return best?{x:best.x+Math.floor(plan.width/2),z:best.z+Math.floor(plan.depth/2)}:{x,z};
}
