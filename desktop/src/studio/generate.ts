import { gardens } from './gardens.ts';
import { rooms } from './rooms.ts';
import { Kit } from './blocks.ts';
import { manor } from './architecture.ts';
import { towers } from './spires.ts';
import { themes, type StudioBrief, type StudioPlan } from './types.ts';

export function generate(brief:StudioBrief): StudioPlan {
  if (!Number.isInteger(brief.seed)||brief.seed<1||brief.seed>9999999||!themes.includes(brief.theme)||
      (brief.facade!==undefined&&!['rose','clock','timber'].includes(brief.facade))||
      (brief.skyline!==undefined&&!['grand','twin','country'].includes(brief.skyline))||
      !['left','right'].includes(brief.tower)||!['rose','lavender','meadow'].includes(brief.garden)) throw new Error('Invalid design choices');
  const kit=new Kit(brief);
  kit.line(0,0,0,52,0,42,'dirt','foundation');
  kit.line(0,1,0,52,1,42,'grass_block','site');
  manor(kit);
  towers(kit); rooms(kit); gardens(kit);
  return kit.finish();
}
