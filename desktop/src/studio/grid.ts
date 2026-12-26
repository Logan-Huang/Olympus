import type { Grid, StudioBlock, StudioPlan } from './types.ts';

/** A plan around a grid. A quarter of a million block objects are only made if something needs them. */
export function gridPlan(name:string,{width,depth,height}:{width:number;depth:number;height:number},grid:Grid,
  base:Pick<StudioPlan,'sections'|'ground'|'earthwork'>={}):StudioPlan {
  let blocks:StudioBlock[]|undefined;
  return {name,width,depth,height,grid,...base,get blocks() { return blocks??=unpack(width,depth,grid); }};
}
function unpack(width:number,depth:number,{cells,palette}:Grid) {
  const plane=width*depth,blocks:StudioBlock[]=[];
  for(let i=0;i<cells.length;i++) if(cells[i]!>1)
    blocks.push({x:i%width,y:Math.floor(i/plane),z:Math.floor(i/width)%depth,state:palette[cells[i]!]!,role:'detail'});
  return blocks;
}
export const countBlocks=(plan:StudioPlan)=>plan.grid?.blocks??plan.blocks.length;

/** How often each state occurs, without spelling out the blocks. */
export function stateCounts(plan:StudioPlan) {
  const totals=new Map<string,number>();
  if(plan.grid) {
    const counts=new Float64Array(plan.grid.palette.length);
    for(const cell of plan.grid.cells) counts[cell]!++;
    for(let i=2;i<counts.length;i++) if(counts[i]) totals.set(plan.grid.palette[i]!,counts[i]!);
  } else for(const {state} of plan.blocks) totals.set(state,(totals.get(state)??0)+1);
  return totals;
}
