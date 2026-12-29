import { checkedCells } from '../../../controller/src/schematic-cells.ts';
import { drawingLimits, reviewDrawing, type Drawing, type DrawingOptions, type ReviewedDrawing } from '../../../controller/src/house-drawing.ts';
import type { MapSurface, Snapshot } from '../data.ts';
import { containsPlot, dimensions, footprint, parseSize, suggestedSize, type HouseSize, type StudioPlot } from '../houseSize.ts';
import { surroundings, terrainFit } from './architect.ts';
import { blockIds, blockInfo } from './catalog.ts';
import { families } from '../families.ts';
import { gridPlan } from './grid.ts';
import { DrawingReceipt, requestLimits } from './receipt.ts';
import type { PlotFit, StudioPlan } from './types.ts';

const reviews=new WeakMap<Drawing,Map<string,ReviewedDrawing>>();
/** The same check as in the controller. Drawings never change, so each is read once per set of rules. */
export function reviewed(drawing:Drawing,options:DrawingOptions={limits:'studio'}) {
  const key=JSON.stringify(options),known=reviews.get(drawing)??new Map<string,ReviewedDrawing>();
  let review=known.get(key);
  if(!review) {
    review=reviewDrawing(drawing,options);
    known.set(key,review);reviews.set(drawing,known);
  }
  return review;
}

const plans=new WeakMap<ReviewedDrawing,StudioPlan>();
export function planOf(review:ReviewedDrawing,name='Astra House'):StudioPlan {
  const known=plans.get(review);
  if(known?.name===name) return known;
  const {width,depth,height,palette,blocks}=review;
  const cells=review.cells.slice(),plane=width*depth;
  // Layer 0 lies in the ground: what the drawing does not touch there stays as it is. Above it, empty means clear.
  for(let i=plane;i<cells.length;i++) if(!cells[i]) cells[i]=1;
  const plan=gridPlan(name,{width,depth,height},{palette,cells,blocks});
  plans.set(review,plan);
  return plan;
}

/** Reads an answer that already passed the controller. Throws the plain reason when it still cannot be used. */
export function readDrawing(text:string,size:HouseSize|{width:number;depth:number},options:DrawingOptions={limits:'studio'}):{drawing:Drawing;review:ReviewedDrawing} {
  if(!text.startsWith('Astra ')||text.length>requestLimits.receipt) throw Error('Astra did not return a drawing.');
  let value:unknown;
  try { value=JSON.parse(text.slice(6)); } catch { throw Error('Astra’s answer was cut off. Try again.'); }
  const parsed=DrawingReceipt.safeParse(value);
  if(!parsed.success) throw Error('Astra’s answer is not a complete drawing. Try again.');
  const drawing=parsed.data;
  if(drawing.width!==size.width||drawing.depth!==size.depth)
    throw Error('Astra drew '+drawing.width+' × '+drawing.depth+' instead of '+size.width+' × '+size.depth+' blocks. Try again.');
  const review=reviewed(drawing,options);
  if(review.issues.length) throw Error('This drawing cannot be built: '+review.issues.slice(0,3).map(issue=>issue.text).join('. ')+'.');
  return {drawing,review};
}

/** The controller reads at most this many lines and blocks, see designLimits. Loose blocks share one line per state. */
const offerLimits={lines:128,blocks:1200} as const;

export type AccessList=NonNullable<Snapshot['access']>;
const byFamily=new Map(families.map(f=>[f.id,blockIds.filter(id=>blockInfo(id)!.family===f.id)]));

/**
 * The material offer in short form for a design without a running world controller: whole families where every member
 * shares a state, single blocks otherwise, and a count where the stock is all there will ever be.
 */
export function offerFields(access:AccessList,room:number) {
  const rows=new Map(access.map(row=>[row.item.replace(/^minecraft:/,''),row]));
  const lists={Stock:[] as string[],Obtainable:[] as string[],Discovered:[] as string[]};
  const stateOf=(id:string)=>{
    const row=rows.get(blockInfo(id)!.item);
    return !row?undefined:row.state==='in_stock'?row.limited?'Stock':'Obtainable':row.state==='obtainable'?'Obtainable':'Discovered';
  };
  for(const [family,ids] of byFamily) {
    const states=new Set(ids.map(stateOf));
    const [only]=states;
    if(states.size===1&&only&&only!=='Stock') {lists[only].push('family:'+family);continue;}
    for(const id of ids) {
      const state=stateOf(id);
      if(state==='Stock') {if(blockInfo(id)!.item===id) lists.Stock.push(id+'='+Math.min(4096,rows.get(id)!.stock));}
      else if(state) lists[state].push(id);
    }
  }
  // Counted lines are few in the controller's contract. The largest stock helps most.
  lists.Stock=lists.Stock.sort((a,b)=>+b.split('=')[1]!-+a.split('=')[1]!).slice(0,40);
  let text='',lines=2,blocks=0;
  // What the crew can build with goes first. What is only known fills the rest of the line.
  for(const key of ['Stock','Obtainable','Discovered'] as const) {
    let field=' · '+key;
    for(const token of lists[key]) {
      const own=token.includes(':')||token.includes('='),size=byFamily.get(token.slice(7))?.length??1;
      if(text.length+field.length+token.length+1>room||own&&lines>=offerLimits.lines||blocks+size>offerLimits.blocks) continue;
      if(own) lines++;
      blocks+=size;field+=' '+token;
    }
    if(field.length>key.length+3) text+=field;
  }
  return text;
}

/** Relative terrain around a plot, and the part of it that needs no cutting into steep ground. */
export function siteFields(surface:MapSurface|undefined,plot:Pick<StudioPlot,'center'|'anchor'>,size:{width:number;depth:number},whole=true):{text:string;fit?:PlotFit|undefined} {
  const {center,anchor}=plot;
  if(!center) return {text:''};
  if(!whole) {
    // A base follows the slope with its floors, so there is no single foundation to look for.
    const {rows,resources:{sand,rock,trees},observed}=surroundings(surface,+center.x,+center.z,size);
    return {text:observed?' · Map '+rows.join(' ')+' · Local samples sand '+sand+' rock '+rock+' trees '+trees:''};
  }
  const site=terrainFit(surface,center,size,true);
  if(!site) throw Error('Map this plot before asking Astra to design here.');
  const grid=surroundings(surface,+center.x,+center.z,size);
  if(!grid.near||anchor&&!containsPlot(anchor.area,footprint({x:+center.x,z:+center.z},size)))
    throw Error('Choose a dry center with space for this footprint.');
  const {sand,rock,trees}=grid.resources,fit=site.fit;
  return {fit,text:' · Map '+grid.rows.join(' ')+' · Local samples sand '+sand+' rock '+rock+' trees '+trees
    +(fit?' · Safe x '+fit.left+'..'+(fit.left+fit.across-1)+' z '+fit.front+'..'+(fit.front+fit.back-1):'')};
}

export function requestSize(prompt:string,plot:StudioPlot) {
  const match=/\b(\d+)\s*(?:x|×|by)\s*(\d+)\b/i.exec(prompt);
  const size=match?parseSize({width:match[1]!,depth:match[2]!}):dimensions(plot.span??plot.anchor?.size??suggestedSize);
  if(!size) throw Error('Choose a width and depth between 7 and '+drawingLimits.studio.max+' blocks.');
  return size;
}

/** One line for the controller, or the reason why it cannot be sent. */
export function finishRequest(head:string,prompt:string,fields:string,last:'Drawing'|'Plan',access?:AccessList|null) {
  const words=prompt.trim().replace(/\s+/g,' ');
  const start=head+(words?' · '+words:'')+fields,end=' · '+last;
  const left=requestLimits.message-start.length-end.length;
  if(left<0) throw Error('Shorten your brief by '+-left+' characters to include the site.');
  return start+(access?.length?offerFields(access,left):'')+end;
}

/**
 * Size and measured site only. No locally chosen style or generated geometry enters this request.
 * A running server adds the material offer itself. `access` is only given when the design runs without its controller.
 */
export function drawingRequest(prompt:string,plot:StudioPlot,surface?:MapSurface,access?:AccessList|null) {
  const size=requestSize(prompt,plot);
  const site=siteFields(surface,plot,size);
  return {message:finishRequest('Studio draft Custom '+size.width+'x'+size.depth,prompt,site.text,'Drawing',access),size,fit:site.fit};
}

export async function readDesign(text:string,size:{width:number;depth:number}) {
  if (!text.startsWith('Schem ')) return;
  if (text.length>30_006 || !text.startsWith('Schem H4sI')) return;
  const binary=atob(text.slice(6));
  if (btoa(binary)!==text.slice(6)) return;
  const bytes=Uint8Array.from(binary,ch=>ch.charCodeAt(0));
  const {readSchematic}=await import('./readSchematic.ts');
  const plan=await readSchematic(new File([bytes],'Astra.schem'));
  if(plan.width!==size.width||plan.depth!==size.depth) return;
  const grid=new Map<number,string>();
  for(const block of plan.blocks) {
    grid.set(block.x+plan.width*(block.z+plan.depth*block.y),block.state);
  }
  checkedCells(plan.width,plan.depth,plan.height,grid,50_000);
  return plan;
}
