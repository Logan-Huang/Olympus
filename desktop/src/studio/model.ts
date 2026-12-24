import { countBlocks } from './grid.ts';
import type { StudioPlan } from './types.ts';

/** One dense grid per design. A cell holds 0 for empty or 1 + its palette index, so a worker
 * receives a few megabytes once instead of a quarter of a million small objects. */
export type Model={width:number;height:number;depth:number;lift:number;blocks:number;palette:string[];cells:Uint16Array<ArrayBuffer>};

/** What Studio can show. Drawings reach 128 × 128 × 96, merged megabases 256 × 256 × 128. */
export const limits={side:256,height:192,blocks:524_288,palette:4096,quads:3_000_000} as const;

export function fitsStudio(plan:StudioPlan) {
  const {width,height,depth}=plan,blocks=countBlocks(plan);
  return [width,depth].every(n=>Number.isInteger(n)&&n>0&&n<=limits.side)
    && Number.isInteger(height)&&height>0&&height<=limits.height&&blocks>0&&blocks<=limits.blocks;
}

/** `lift` raises a custom plan above the two terrain layers that the example scenes bring along. */
export function pack(plan:StudioPlan,lift=0):Model {
  const {width,height,depth}=plan;
  if(!fitsStudio(plan)) throw Error('Plan exceeds studio bounds');
  if(plan.grid) {
    const {palette,cells,blocks}=plan.grid;
    if(cells.length!==width*height*depth||palette.length-2>limits.palette) throw Error('Placement exceeds plan bounds');
    return {width,height,depth,lift,blocks,palette:palette.slice(2),cells:cells.map(v=>v>1?v-1:0)};
  }
  const {blocks}=plan;
  const cells=new Uint16Array(width*height*depth), known=new Map<string,number>(), palette:string[]=[];
  for(const {x,y,z,state} of blocks) {
    if(!Number.isInteger(x)||!Number.isInteger(y)||!Number.isInteger(z)||x<0||y<0||z<0||x>=width||y>=height||z>=depth)
      throw Error('Placement exceeds plan bounds');
    let index=known.get(state);
    if(index===undefined) {
      if(palette.length>=limits.palette) throw Error('Material count exceeds studio limits');
      palette.push(state);index=palette.length;known.set(state,index);
    }
    cells[x+width*(z+depth*y)]=index;
  }
  return {width,height,depth,lift,blocks:blocks.length,palette,cells};
}
