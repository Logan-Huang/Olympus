import type { Bounds } from './areas.ts';
import type { Snapshot } from './data.ts';
import { modelSize } from './houseSize.ts';
import { activeSite } from './construction.ts';

type MapData = Pick<Snapshot, 'dimension'|'project'|'construction'>;

/** A project origin is the first block, never the center of a Studio selection.
 * Keep survey work in the index until the server decides its actual location. */
export function constructionSites(data:MapData|null) {
  if (data?.dimension !== 'minecraft:overworld') return [];
  const p=data.project;
  const builds=data.construction ?? (p && ['survey','grade','supply','build','waiting'].includes(p.status)
    ? [{...p,...modelSize(p)}] : []);
  return builds.filter(activeSite).map(({name,status,workers,completed,total,x,z,width,depth,...rest})=>{
    const bounds:Bounds|undefined=x!=null && z!=null && width>0 && depth>0
      ? {a:{x,z},b:{x:x+width-1,z:z+depth-1}} : undefined;
    const percent=total>0 ? Math.floor(completed*100/total)+'%' : undefined;
    const progress=total>0 ? completed.toLocaleString()+' / '+total.toLocaleString() : '';
    const sections=('sections' in rest&&rest.sections||[]).map(s=>({name:s.name,status:s.status,share:s.total?s.completed/s.total:0,
      bounds:{a:{x:s.x,z:s.z},b:{x:s.x+s.width-1,z:s.z+s.depth-1}} satisfies Bounds}));
    return {name,status,workers,bounds,percent,progress,sections};
  });
}
