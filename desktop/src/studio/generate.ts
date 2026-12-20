import { gardens } from './gardens.ts';
import { rooms } from './rooms.ts';
import { Kit } from './blocks.ts';
import { manor } from './architecture.ts';
import { towers } from './spires.ts';
import { edition, timber, type Span } from './survival.ts';
import { themes, type StudioBrief, type StudioPlan } from './types.ts';

export function generate(brief:StudioBrief, survival?: Span, wood?:string): StudioPlan {
  if (!Number.isInteger(brief.seed)||brief.seed<1||brief.seed>9999999||!themes.includes(brief.theme)||
      (brief.facade!==undefined&&!['rose','clock','timber'].includes(brief.facade))||
      (brief.skyline!==undefined&&!['grand','twin','country'].includes(brief.skyline))||
      !['left','right'].includes(brief.tower)||!['rose','lavender','meadow'].includes(brief.garden)) throw new Error('Invalid design choices');
  return compose(brief,survival?edition(brief,survival,wood).plan:undefined,wood);
}

/** One complete design. The on-site version uses the crew's rotated-back frame,
 * so real wood substitutions, paid footings and missing lamps are preserved. */
export function compose(brief:StudioBrief, frame?:StudioPlan, wood=timber(brief)):StudioPlan {
  const kit=new Kit(frame?{...brief,tower:'right'}:brief);
  const home=frame?{width:frame.width,depth:frame.depth,wood}:undefined;
  if(frame) {
    for(const b of frame.blocks)kit.set(b.x,b.y+2,b.z+3,b.state,b.role);
  } else {
    kit.line(0,0,0,52,0,42,'dirt','foundation');
    kit.line(0,1,0,52,1,42,'grass_block','site');
  }
  manor(kit,home);
  towers(kit,home);
  rooms(kit,home);
  gardens(kit,home);
  return frame?kit.finish(frame.width,frame.depth+3,frame.name):kit.finish();
}
