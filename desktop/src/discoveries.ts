import type { DiscoveryView, Snapshot } from './data.ts';
import { eras, families, familyItems, type Family } from './families.ts';

type Find=DiscoveryView['families'][number];
export type Milestone=Family&{
  state:'found'|'clue'|'open';find?:Find|undefined;clue?:string|undefined;items:readonly string[];
};
export type DiscoveryPage={
  /** Why there is nothing to show, or nothing when there is. */
  missing?:'stopped'|'older'|undefined;
  milestones:Milestone[];found:number;total:number;blocks:number;allBlocks:number;next:Milestone[];recent:Milestone[];
};

/** Progress along the milestone table. Everything here comes from the server. Without its record nothing counts as found. */
export function discoveryPage(data:Snapshot|null):DiscoveryPage {
  const view=data?.discoveries;
  const finds=new Map(view?.families.map(f=>[f.id,f]));
  const clues=new Map(view?.progress?.map(p=>[p.id,p.note]));
  const milestones=families.map((family):Milestone=>{
    const find=finds.get(family.id)??(view&&family.start?{id:family.id,how:'start' as const}:undefined);
    const clue=find?undefined:clues.get(family.id);
    return {...family,find,clue,state:find?'found':clue?'clue':'open',items:familyItems(family.id)};
  });
  const found=milestones.filter(m=>m.state==='found');
  // First what the crew already has a trace of, then the nearest era.
  const next=milestones.filter(m=>m.state!=='found').sort((a,b)=>Number(b.state==='clue')-Number(a.state==='clue')||a.era-b.era);
  const recent=found.filter(m=>m.find?.at!=null).sort((a,b)=>b.find!.at!-a.find!.at!);
  const count=(list:Milestone[])=>list.reduce((n,m)=>n+m.items.length,0);
  return {missing:view?undefined:data?'older':'stopped',milestones,found:found.length,total:milestones.length,
    blocks:count(found),allBlocks:count(milestones),next,recent};
}

export const eraGroups=(rows:readonly Milestone[])=>eras.map((name,i)=>({name,era:i+1,rows:rows.filter(m=>m.era===i+1)}));

const plain=(id:string)=>id.replace(/^minecraft:/,'').replaceAll('_',' ');
const places:Record<string,string>={the_nether:'the Nether',the_end:'the End',fortress:'a Nether fortress',monument:'an ocean monument',
  end_city:'an End city',mushroom_fields:'a mushroom island'};
/** One sentence on how a family became known. The server names residents only, never a visitor. */
export function findText({find}:Milestone) {
  if(!find) return '';
  const what=find.via?plain(find.via):'it';
  const who=find.by??'Somebody';
  switch(find.how) {
    case 'start': return 'Known from the first day';
    case 'earlier': return 'Known from before this record began';
    case 'held': return who+' obtained '+what;
    case 'chest': return who+' found '+what+' in a chest';
    case 'place': return who+' reached '+(find.via?places[find.via.replace(/^minecraft:/,'')]??what:'the place');
    default: return who+' came across '+what;
  }
}
