import { z } from 'zod';
import { Woods, type MapSurface, type Profile } from '../data.ts';
import { pending, type Note } from '../inboxData.ts';
import { surfaceAt, surfaceIndex } from '../mapSurface.ts';
import { Palette } from './brief.ts';
import { conceptCode, parseConceptCode, type Concept } from './concept.ts';
import { depthOf, studioStyles, tierName, type Span } from './survival.ts';
import type { StudioBrief } from './types.ts';

type StudioSession = {
  host: {plan?: {model:string; slots:string[]} | null} | null;
  agents: Profile[];
  canSend: boolean;
  data: {controller?:string; stopped:boolean} | null;
  inbox: {ready:boolean; notes:Note[]};
  memory: {providers?:Record<string,{requestsRemaining?:number|undefined}>|undefined} | null;
};

// The launch grants a slot permission to design. A Minecraft login is only needed to play.
export function studioDesigners(m:StudioSession, preferred:string|undefined) {
  const plan=m.host?.plan;
  const granted=plan?.model==='gpt-6.3-astra';
  const assigned=m.agents.filter(a=>granted && plan.slots.includes(a.slot) && a.state!=='stopped');
  const designer=assigned.find(a=>a.slot===preferred)??assigned[0];
  const reason=!granted?'Start the server with a GPT-6.3 Astra grant to use Astra.'
    :m.data?.stopped?'Resume Olympus to use Astra.'
    :!m.canSend?'Waiting for a live connection to the managed server.'
    :m.data?.controller!=='ready'?'Waiting for the Olympus controller.'
    :!m.inbox.ready?'Connecting to the Studio inbox.'
    :!designer?'No unpaused designer is assigned to Astra.'
    :m.memory?.providers?.chatgpt_1?.requestsRemaining===0?'This launch has used all its Astra requests.'
    :m.inbox.notes.some(n=>pending(n)&&(n.purpose==='design'||n.alias===designer.alias))?'Waiting for the previous request to finish.'
    :'';
  return {assigned,designer,reason,granted};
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
  return { near, observed:seen.length, rows:Array.from({length:13},(_,i)=>cells.slice(i*13,i*13+13).join('')) };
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
  const suffix=' · Current settings '+preferences+(rows?' · Map '+rows.join(' '):'')
    +(concept?' · Concept'+(concept.unlike?' unlike '+conceptCode(concept.unlike):''):'');
  const words=text.trim().replace(/\s+/gu,' ')||'Adapt this design to the site.';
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
