import { z } from 'zod';
import { drawingOrder, doorways, enclosed, MasterPlan, planIssues, planLimits, sectionBrief, type PlanSection } from '../../../controller/src/masterplan.ts';
import type { DrawingOptions, ReviewedDrawing } from '../../../controller/src/house-drawing.ts';
import type { MapSurface } from '../data.ts';
import { finishRequest, readDrawing, reviewed, siteFields, type AccessList } from './drawing.ts';
import { gridPlan } from './grid.ts';
import { limits } from './model.ts';
import { DrawingReceipt, requestLimits, type Drawing } from './receipt.ts';
import type { SectionTag, StudioPlan } from './types.ts';

export { doorways, enclosed };
export type { MasterPlan, PlanSection };
export type BaseSize={width:number;depth:number};
/** One part of a base. The accepted drawing stays until a better one arrives, and the last one can be taken back. */
export type SectionWork={drawing?:Drawing;previous?:Drawing;error?:string;note?:string};
export type Design={plan:MasterPlan;work:Readonly<Record<string,SectionWork>>};
export type BaseBook={brief:string;size:BaseSize;design?:Design;
  /** The Studio shows the base instead of a single building. */
  open?:boolean;
  /** The design before the last new master plan, so that asking again loses nothing. */
  before?:Design};
export const initialBase:BaseBook={brief:'',size:{width:128,depth:128}};
/** Words of the owner for one section. */
export const noteLimit=500;

const side=z.int().min(planLimits.minSide).max(planLimits.maxSide);
export const BaseSize=z.strictObject({width:side,depth:side});
export function parseBaseSize(width:string,depth:string) {
  return [width,depth].every(v=>/^\d{2,3}$/.test(v))?BaseSize.safeParse({width:+width,depth:+depth}).data:undefined;
}

export const sectionTitle=(id:string)=>(id[0]!.toUpperCase()+id.slice(1)).replaceAll('_',' ');
export const ordered=(plan:MasterPlan)=>drawingOrder(plan);

/** The rules a section is checked by: its kind, and the doorways it shares with its neighbours. */
function rules(plan:MasterPlan,section:PlanSection):DrawingOptions {
  return {limits:'section',open:!enclosed(section.kind),doorways:doorways(plan,section.id).map(d=>[d.x,d.y,d.z,d.X,d.Y,d.Z])};
}
export const reviewSection=(plan:MasterPlan,section:PlanSection,drawing:Drawing)=>reviewed(drawing,rules(plan,section));

/** Why a drawing cannot stand in its section, or undefined. */
function misfit(section:PlanSection,drawing:Drawing,review:ReviewedDrawing) {
  if(drawing.width!==section.width||drawing.depth!==section.depth)
    return 'This part needs '+section.width+' × '+section.depth+' blocks, the drawing has '+drawing.width+' × '+drawing.depth;
  if(review.issues.length) return review.issues.slice(0,3).map(issue=>issue.text).join('. ');
  if(review.height>section.height) return 'This part may be '+section.height+' layers high, the drawing has '+review.height;
  return undefined;
}

export function readPlan(text:string,size:BaseSize):MasterPlan {
  if(!text.startsWith('Astra ')||text.length>requestLimits.receipt) throw Error('Astra did not return a master plan.');
  let value:unknown;
  try { value=JSON.parse(text.slice(6)); } catch { throw Error('Astra’s answer was cut off. Try again.'); }
  const parsed=MasterPlan.safeParse(value);
  if(!parsed.success) throw Error('Astra’s answer is not a complete master plan. Try again.');
  const plan=parsed.data;
  if(plan.width!==size.width||plan.depth!==size.depth) throw Error('Astra planned '+plan.width+' × '+plan.depth+' instead of '+size.width+' × '+size.depth+' blocks. Try again.');
  const issues=planIssues(plan);
  if(issues.length) throw Error('This plan does not work: '+issues.slice(0,3).map(i=>i.text).join('. ')+'.');
  return plan;
}

/** Tells plans apart, so that a drawing can only arrive in the plan it was asked for. */
export function planKey(plan:MasterPlan) {
  let hash=0x811c9dc5;
  for(const c of JSON.stringify(plan)) hash=Math.imul(hash^c.codePointAt(0)!,0x01000193);
  return (hash>>>0).toString(16).padStart(8,'0');
}

export function withPlan(book:BaseBook,plan:MasterPlan):BaseBook {
  const drawn=book.design&&Object.values(book.design.work).some(w=>w.drawing);
  return {...book,design:{plan,work:{}},...(drawn&&{before:book.design!})};
}
export function takeBack(book:BaseBook):BaseBook {
  return book.before?{...book,design:book.before,...(book.design&&{before:book.design})}:book;
}
function change(book:BaseBook,key:string,id:string,edit:(work:SectionWork)=>SectionWork):BaseBook {
  const design=book.design;
  if(!design||planKey(design.plan)!==key||!design.plan.sections.some(s=>s.id===id)) return book;
  return {...book,design:{...design,work:{...design.work,[id]:edit(design.work[id]??{})}}};
}
/** Reads the answer for one section. Throws the plain reason when it does not fit the plan. */
export function readSection(plan:MasterPlan,id:string,text:string):Drawing {
  const section=plan.sections.find(s=>s.id===id)!;
  const {drawing,review}=readDrawing(text,section,rules(plan,section));
  const reason=misfit(section,drawing,review);
  if(reason) throw Error(reason+'.');
  return drawing;
}
export const withDrawing=(book:BaseBook,key:string,id:string,drawing:Drawing)=>change(book,key,id,({drawing:old,note})=>
  ({drawing,...(old&&{previous:old}),...(note&&{note})}));
export const withError=(book:BaseBook,key:string,id:string,error:string)=>change(book,key,id,work=>({...work,error:error.slice(0,400)}));
export const withNote=(book:BaseBook,key:string,id:string,note:string)=>change(book,key,id,({note:_,...work})=>
  ({...work,...(note&&{note:note.slice(0,noteLimit)})}));
export const swapBack=(book:BaseBook,key:string,id:string)=>change(book,key,id,({drawing,previous,note})=>
  ({...(previous&&{drawing:previous}),...(drawing&&{previous:drawing}),...(note&&{note})}));

export type SectionState='open'|'drawing'|'drawn'|'failed';
export function stateOf(work:SectionWork|undefined,busy:boolean):SectionState {
  return busy?'drawing':work?.error?'failed':work?.drawing?'drawn':'open';
}
/** The next section nobody has drawn or tried. Failed ones wait for the owner. */
export function nextSection({plan,work}:Design,busy:ReadonlySet<string>) {
  return drawingOrder(plan).find(s=>!busy.has(s.id)&&!work[s.id]?.drawing&&!work[s.id]?.error);
}

type Cell={x:number;y:number;z:number;item:string};
/** Only the outer walls matter to a neighbour. */
function edges({plan,work}:Design) {
  const drawn=new Map<string,Cell[]>();
  for(const section of plan.sections) {
    const drawing=work[section.id]?.drawing;
    if(!drawing) continue;
    const {width,depth,cells,palette}=reviewSection(plan,section,drawing),plane=width*depth,rows:Cell[]=[];
    for(let i=0;i<cells.length;i++) {
      if(cells[i]!<2) continue;
      const x=i%width,z=Math.floor(i/width)%depth;
      if(x&&z&&x!==width-1&&z!==depth-1) continue;
      rows.push({x,y:Math.floor(i/plane),z,item:palette[cells[i]!]!.replace(/\[.*/,'')});
    }
    drawn.set(section.id,rows);
  }
  return drawn;
}

/** Where the base stands. Its middle is the reference for every floor level of the plan. */
export type BaseSite={center:{x:number;z:number};surface:MapSurface|undefined};
export function baseRequest(brief:string,size:BaseSize,site?:BaseSite,access?:AccessList|null) {
  const map=site?siteFields(site.surface,{center:{x:String(site.center.x),z:String(site.center.z)}},size,false).text:'';
  return finishRequest('Studio master plan '+size.width+'x'+size.depth,brief,map,'Plan',access);
}
export function sectionRequest(design:Design,id:string,site?:BaseSite,access?:AccessList|null) {
  const {plan,work}=design,section=plan.sections.find(s=>s.id===id)!;
  const brief='Section '+JSON.stringify(sectionBrief(plan,id,edges(design)));
  let map='';
  if(site) {
    // North-west corner of the plot, as the server lays a file around its middle.
    const x=site.center.x-Math.floor((plan.width-1)/2)+section.x+Math.floor((section.width-1)/2);
    const z=site.center.z-Math.floor((plan.depth-1)/2)+section.z+Math.floor((section.depth-1)/2);
    map=siteFields(site.surface,{center:{x:String(x),z:String(z)}},section,false).text;
  }
  const note=work[id]?.note;
  return finishRequest('Studio draft Custom '+section.width+'x'+section.depth+' · '+brief,note??'',map,'Drawing',access);
}

/** How deep the lowest floor of a plan lies under the ground at its middle. */
export const cellar=(plan:MasterPlan)=>Math.max(0,...plan.sections.map(s=>-s.y));

/**
 * Every accepted drawing at its place in one dense grid. Cells outside all sections stay untouched, a section clears its
 * own room. The file and the preview come from the same grid.
 */
export function mergeBase(design:Design):StudioPlan|undefined {
  const {plan,work}=design,ground=cellar(plan);
  const parts=plan.sections.flatMap(section=>{
    const drawing=work[section.id]?.drawing;
    return drawing?[{section,review:reviewSection(plan,section,drawing)}]:[];
  });
  if(!parts.length) return;
  const {width,depth}=plan,plane=width*depth;
  const height=Math.max(ground+1,...parts.map(({section,review})=>ground+section.y+review.height));
  if(height>limits.height) throw Error('This base is '+height+' blocks high. The preview shows up to '+limits.height+'.');
  const cells=new Uint16Array(plane*height),palette=['structure_void','air'],known=new Map<string,number>();
  let blocks=0;
  const sections:SectionTag[]=[];
  for(const {section,review} of parts) {
    const own=review.palette.map((state,i)=>{
      if(i<2) return i;
      let index=known.get(state);
      if(index===undefined) known.set(state,index=palette.push(state)-1);
      return index;
    });
    const floor=ground+section.y;
    for(let i=0,n=review.width*review.depth;i<review.cells.length;i++) {
      const y=Math.floor(i/n),z=Math.floor(i/review.width)%review.depth,x=i%review.width;
      // The lowest layer of a part lies in the ground. What its drawing leaves out there stays as it is.
      const cell=own[review.cells[i]!]!||(y?1:0);
      cells[(floor+y)*plane+(section.z+z)*width+section.x+x]=cell;
      if(cell>1) blocks++;
    }
    sections.push({name:sectionTitle(section.id),kind:section.kind,phase:section.phase,
      x:section.x,y:floor,z:section.z,width:review.width,height:review.height,depth:review.depth});
  }
  return gridPlan(plan.name,{width,depth,height},{palette,cells,blocks},{sections,ground});
}

/** The base as it looks from outside, without what lies under the ground. */
export function aboveGround(plan:StudioPlan):StudioPlan {
  const {grid,ground=0,width,depth,height,name}=plan;
  if(!grid||!ground) return plan;
  const cells=grid.cells.subarray(ground*width*depth);
  return gridPlan(name,{width,depth,height:height-ground},{palette:grid.palette,cells,blocks:cells.reduce((n,c)=>n+Number(c>1),0)});
}

export type Tally={drawn:number;failed:number;total:number;blocks:number};
export function tally({plan,work}:Design):Tally {
  let drawn=0,failed=0,blocks=0;
  for(const section of plan.sections) {
    const row=work[section.id];
    if(row?.error) failed++;
    if(row?.drawing) {drawn++;blocks+=reviewSection(plan,section,row.drawing).blocks;}
  }
  return {drawn,failed,total:plan.sections.length,blocks};
}

const savedWork=z.object({drawing:DrawingReceipt.optional(),previous:DrawingReceipt.optional(),
  error:z.string().max(400).optional(),note:z.string().max(noteLimit).optional()});
const savedDesign=z.object({plan:MasterPlan,work:z.record(z.string().max(24),savedWork)});
const savedBase=z.object({version:z.literal(1),open:z.boolean().optional(),brief:z.string().max(requestLimits.brief),size:BaseSize,
  design:savedDesign.optional().catch(undefined),before:savedDesign.optional().catch(undefined)});
export const baseRecord=(book:BaseBook)=>({version:1,...book});
/** Drawings that no longer pass today's checks are dropped, the plan and all other parts stay. */
function sound(raw:z.infer<typeof savedDesign>|undefined):Design|undefined {
  if(!raw||planIssues(raw.plan).length) return;
  const work:Record<string,SectionWork>={};
  for(const section of raw.plan.sections) {
    const row=raw.work[section.id];
    if(!row) continue;
    const good=(d:Drawing|undefined)=>d&&!misfit(section,d,reviewSection(raw.plan,section,d))?d:undefined;
    const drawing=good(row.drawing),previous=good(row.previous);
    work[section.id]={...(drawing&&{drawing}),...(previous&&{previous}),...(row.error&&{error:row.error}),...(row.note&&{note:row.note})};
  }
  return {plan:raw.plan,work};
}
export function restoreBase(value:unknown):BaseBook|undefined {
  const parsed=savedBase.safeParse(value);
  if(!parsed.success) return;
  const {brief,size,open}=parsed.data,design=sound(parsed.data.design),before=sound(parsed.data.before);
  return {brief,size,...(open&&{open}),...(design&&{design}),...(before&&{before})};
}
