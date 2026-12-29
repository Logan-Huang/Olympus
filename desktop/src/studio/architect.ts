import { z } from 'zod';
import { Woods, type MapSurface, type Profile } from '../data.ts';
import { pending, type Note } from '../inboxData.ts';
import { surfaceAt, surfaceIndex } from '../mapSurface.ts';
import { Palette } from './brief.ts';
import { conceptCode, parseConceptCode, type Concept } from './concept.ts';
import { depthOf, studioStyles, tierName, type Span } from './survival.ts';
import type { PlotFit, StudioBrief } from './types.ts';

type StudioSession = {
  host: {plan?: {model:string; slots:string[]} | null} | null;
  profile?: {id:string} | undefined;
  agents: Profile[];
  canSend: boolean;
  data: {controller?:string; stopped:boolean} | null;
  inbox: {ready:boolean; notes:Note[]};
  memory: {providers?:Record<string,{requestsRemaining?:number|undefined}>|undefined} | null;
};

// The launch grants a slot permission to design. A Minecraft login is only needed to play.
export function studioDesigners(m:StudioSession, preferred:string|undefined) {
  const plan=m.host?.plan;
  // A running grant owns the vault exclusively. Never open a second session to bypass its limits.
  const standalone = m.host && !plan ? m.profile?.id : undefined;
  const granted=plan?.model==='gpt-6.3-astra';
  const assigned=m.agents.filter(a=>granted && plan.slots.includes(a.slot) && a.state!=='stopped');
  // Two parts of a base may be drawn at the same time, each by another designer.
  const free=assigned.filter(a=>!m.inbox.notes.some(n=>pending(n)&&n.alias===a.alias));
  const designer=free.find(a=>a.slot===preferred)??free[0]??assigned.find(a=>a.slot===preferred)??assigned[0];
  const reason=standalone?'':!granted?(plan?'The active ChatGPT grant does not include Astra.':
    'Choose a connected profile in AI providers to grant Studio access to Astra.')
    :m.data?.stopped?'Resume Olympus to use Astra.'
    :!m.canSend?'Waiting for a live connection to the managed server.'
    :m.data?.controller!=='ready'?'Waiting for the Olympus controller.'
    :!m.inbox.ready?'Connecting to the Studio inbox.'
    :!designer?'No unpaused designer is assigned to Astra.'
    :m.memory?.providers?.chatgpt_1?.requestsRemaining===0?'This launch has used all its Astra requests.'
    :!free.length||m.inbox.notes.filter(n=>pending(n)&&n.purpose==='design').length>1?'Waiting for the previous request to finish.'
    :'';
  return {assigned,free,designer,reason,granted:granted||!!standalone,standalone};
}

// Send only a small, relative view of the map the owner has already seen.
// Sample from the few intersecting tiles. Unknown columns must stay unknown.
type Size = {width:number;depth:number};
// A saved schematic has no world coordinates. Use the same witnessed surface
// as a new Studio plot, and never treat an empty coordinate as zero.
export function projectCenter(surface:MapSurface|undefined, x:string, z:string) {
  if (![x,z].every(v=>/^-?\d{1,8}$/.test(v.trim()))) return;
  return surroundings(surface, Number(x), Number(z)).near;
}

export function surroundings(surface:MapSurface|undefined, x:number,z:number, size?:Size) {
  // Even spans have one extra column east/south of the lower midpoint.
  const offsets=(span=25)=>Array.from({length:13},(_,i)=>
    Math.round((i-6)*Math.max(12,i<6?Math.floor((span-1)/2):Math.floor(span/2))/6));
  const dx=offsets(size?.width), dz=offsets(size?.depth);
  const valid=[x,z].every(n=>Number.isInteger(n)&&Math.abs(n)<=29_999_900);
  const map=surfaceIndex(surface&&valid?{...surface,tiles:surface.tiles.filter(t=>
    t.x>=((x+dx[0]!)>>4)&&t.x<=((x+dx[12]!)>>4)&&t.z>=((z+dz[0]!)>>4)&&t.z<=((z+dz[12]!)>>4))}:undefined);
  const samples=Array.from({length:169},(_,i)=>surfaceAt(map,{x:x+dx[i%13]!,z:z+dz[Math.floor(i/13)]!}));
  const seen=samples.filter(p=>!!p);
  const low=Math.min(...seen.filter(p=>!['water','lava','leaves','log'].includes(p.block)).map(p=>p.y));
  const cells=samples.map(p=>!p?'?':p.block==='water'?'W':p.block==='lava'?'L':
    p.block==='leaves'||p.block==='log'?'T':Math.min(35,p.y-low).toString(36));
  const center=samples[84];
  const near:[number,number,number]|undefined=center&&center.y<319&&
    !['water','lava','leaves','log','ice'].includes(center.block)?[x,center.y+1,z]:undefined;
  const resources={sand:seen.filter(p=>p.block==='sand').length,
    rock:seen.filter(p=>p.block==='stone'||p.block==='deepslate').length,
    trees:seen.filter(p=>p.block==='leaves'||p.block==='log').length};
  const cover=new Map<string,number>();
  for(const {block} of seen)if(['snow','grass','sand','dirt','podzol','stone','deepslate'].includes(block))
    cover.set(block,(cover.get(block)??0)+1);
  const ground=[...cover].sort((a,b)=>b[1]-a[1])[0]?.[0];
  return { near, observed:seen.length, ground, resources, rows:Array.from({length:13},(_,i)=>cells.slice(i*13,i*13+13).join('')) };
}

// Only surface pixels from the chosen plot inform the local foundation.
// Find the largest rectangle through the marked centre that avoids cliffs,
// deep drops and water. Keep the original dimensions as the map envelope.
export function terrainFit(surface:MapSurface|undefined, center:{x:string;z:string}|undefined, size:Size,terrace=false) {
  if(!surface||!center||![center.x,center.z].every(v=>/^-?\d{1,8}$/.test(v.trim()))) return;
  const x=Number(center.x),z=Number(center.z);
  const grid=surroundings(surface,x,z,size);
  if(!grid.observed) return;
  if(!grid.near) return {rows:grid.rows};
  const {width,depth}=size;
  const cx=(width-1)>>1, cz=(depth-1)>>1;
  const map=surfaceIndex({...surface,tiles:surface.tiles.filter(t=>
    t.x>=((x-cx)>>4)&&t.x<=((x-cx+width-1)>>4)&&t.z>=((z-cz)>>4)&&t.z<=((z-cz+depth-1)>>4))});
  const base=grid.near[1]-1;
  // Surveyed drawings budget cut and fill again against their actual footprint.
  const allowance=terrace?9:3;
  const bands=Array.from({length:depth},(_,j)=>{
    let left=0, right=width;
    for(let i=0;i<width;i++){
      const p=surfaceAt(map,{x:x+i-cx,z:z+j-cz});
      if(!p||p.block==='log'||p.block==='leaves') continue;
      if(!['water','ice','lava'].includes(p.block)&&Math.abs(p.y-base)<=allowance) continue;
      if(i<=cx) left=i+1;
      if(i>=cx) right=Math.min(right,i);
    }
    return {left,right};
  });
  let fit:PlotFit|undefined;
  for(let front=0;front<=cz;front++){
    let left=0,right=width;
    for(let end=front;end<depth;end++){
      left=Math.max(left,bands[end]!.left);
      right=Math.min(right,bands[end]!.right);
      const across=right-left,back=end-front+1;
      if(across<7||left>cx||right<=cx) break;
      if(back>=7&&end>=cz&&(!fit||across*back>fit.across*fit.back))
        fit={width,depth,left,front,across,back};
    }
  }
  if(!fit) throw Error('No 7 × 7 foundation fits here without cutting into steep ground or water. Move the plot center.');
  return {rows:grid.rows,...(fit.across*fit.back<width*depth&&{fit})};
}

/** `concept` asks a draft for a closed concept. `unlike` is the previous concept code, if any. */
export function designRequest(span:Span|Size, brief:StudioBrief, text:string, rows?:string[], draftOnly=false,wood?:string,
  concept?:{unlike?:Concept|undefined}) {
  const preferences=[brief.theme,brief.tower,brief.facade,brief.skyline,brief.garden,
    wood&&'timber '+wood,(wood||brief.finish)&&'panel '+(brief.finish?.panel??'mixed'),
    (wood||brief.finish)&&'tile '+(brief.finish?.tile??'mixed')].filter(Boolean).join(' ');
  const size=typeof span==='number'?tierName(span):'Custom '+span.width+'x'+span.depth;
  const prefix=(draftOnly?'Studio draft ':'Studio ')+size+' · ';
  if(concept&&!draftOnly) throw new Error('Only a draft can ask for a concept');
  const settings=' · Current settings '+preferences+(rows?' · Map '+rows.join(' '):'')+(concept?' · Concept':'');
  const contrast=concept?.unlike?' unlike '+conceptCode(concept.unlike):'';
  const words=text.trim().replace(/\s+/gu,' ')||'Adapt this design to the site.';
  const suffix=settings+(rows&&(prefix+words+settings+contrast).length>512?'':contrast);
  return { message:prefix+words+suffix, remaining:512-prefix.length-suffix.length-words.length };
}

// Parse only the exact, server-authored design receipt tied to the outbound nonce.
// This controls a local preview. It cannot start a build or submit another action.
export function studioReceipt(text:string, span:Span|Size, draftOnly=false) {
  const suffix=draftOnly?'. Draft only in Design studio.':'. Review the survival preview in Projects.';
  if (!text.endsWith(suffix)) return;
  const match=/^Studio · ([a-z]+) · (\d+) × (\d+) · ([a-z_]+) · ([a-z]+) · ([a-z]+) · ([a-z]+)(?: · ([a-z_]{1,64}) · ([a-z_]{1,64}))?(?: · concept ([a-z0-9_/+]{1,160}))?$/u.exec(text.slice(0,-suffix.length));
  const {width,depth}=typeof span==='number'?{width:span,depth:depthOf(span)}:span;
  if (!match||Number(match[2])!==width||Number(match[3])!==depth) return;
  const style=z.enum(studioStyles).safeParse(match[1]), wood=Woods.safeParse(match[4]);
  if (!style.success||!wood.success) return;
  const palette=Palette.safeParse({theme:style.data.replace(/west$/u,''),tower:style.data.endsWith('west')?'left':'right',
    facade:match[5],skyline:match[6],garden:match[7]});
  // A concept is only meaningful for drafts. An unreadable code rejects the whole receipt.
  const concept=match[10]===undefined?undefined:draftOnly?parseConceptCode(match[10]):undefined;
  if (match[10]!==undefined && (!concept || conceptCode(concept)!==match[10])) return;
  if (palette.success) return { ...palette.data, wood:wood.data,
    ...(match[8] && match[9] && {finish:{panel:match[8],tile:match[9]}}), ...(concept && {concept}) };
}
