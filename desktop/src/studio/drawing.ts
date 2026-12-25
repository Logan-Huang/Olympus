import { z } from 'zod';
import { buildingBlock, studioBlock, checkedCells, houseCells, strokePattern } from '../../../controller/src/house-drawing.ts';
import type { MapSurface, Profile } from '../data.ts';
import { surfaceAt, surfaceIndex } from '../mapSurface.ts';
import { containsPlot, dimensions, footprint, parseSize, suggestedSize, type StudioPlot } from '../houseSize.ts';
import { surroundings, terrainFit } from './architect.ts';
import type { StudioPlan } from './types.ts';

const receipt=z.strictObject({
  type:z.literal('drawing'), width:z.int().min(7).max(64),depth:z.int().min(7).max(64),
  strokes:z.array(z.string().regex(strokePattern)).min(4).max(96),
});

export type Supplies=ReadonlyMap<string,number>;

// The foundation grid can fall entirely inside a snowfield or clearing. Look
// for missing resources on the already mapped surface within walking distance.
// Only the material counts leave the desktop, never extra tiles or coordinates.
function nearbyResources(surface:MapSurface|undefined,x:number,z:number) {
  const radius=96;
  const tiles=surface?.tiles.filter(t=>t.x>=((x-radius)>>4)&&t.x<=((x+radius)>>4)
    && t.z>=((z-radius)>>4)&&t.z<=((z+radius)>>4))??[];
  const map=surfaceIndex(surface&&{...surface,tiles});
  let rock=0,trees=0,sand=0;
  for(const tile of tiles) for(let i=0;i<256;i++) {
    const a=tile.x*16+(i&15), b=tile.z*16+(i>>4);
    if((a-x)**2+(b-z)**2>radius**2) continue;
    const item=surfaceAt(map,{x:a,z:b})?.block;
    if(item==='stone') rock++;
    if(item==='sand') sand++;
    if(item==='log'||item==='leaves') trees++;
  }
  return {rock,trees,sand};
}

function drawingName(cells:readonly {item:string}[],plotName?:string) {
  const label=plotName?.trim();
  if(label && !/^(?:astra )?house$/i.test(label)) return label;
  const materials=new Map<string,number>();
  for(const {item} of cells) {
    if(!/(?:_log|_planks|stone|bricks|deepslate)$/.test(item)) continue;
    const material=item.replace(/_(?:log|planks)$/,'');
    materials.set(material,(materials.get(material)??0)+1);
  }
  const main=[...materials].sort((a,b)=>b[1]-a[1])[0]?.[0]??'Hearth';
  const place=main.replaceAll('_',' ').replace(/\b[a-z]/g,c=>c.toUpperCase());
  return place+' '+(cells.length>512?'Lodge':'Cottage');
}

export function readDrawing(text:string,size:{width:number;depth:number},supplies?:Supplies,plotName?:string):StudioPlan|undefined {
  if(!text.startsWith('Astra ')||text.length>4608) return;
  try {
    const d=receipt.parse(JSON.parse(text.slice(6)));
    if(d.width!==size.width||d.depth!==size.depth) return;
    const cells=houseCells(d);
    if (supplies) {
      const left=new Map(supplies);
      for(const {item} of cells) {
        const count=left.get(item)??0;
        if(count<1) return;
        left.set(item,count-1);
      }
    }
    const height=cells.reduce((top,c)=>Math.max(top,c.y+1),0);
    return {name:drawingName(cells,plotName),...size,height,blocks:cells.map(({x,y,z,item})=>({
      x,y,z,state:'minecraft:'+item,role:y===0?'foundation':y>=height-1?'roof':'wall',
    }))};
  } catch { return; }
}

// A saved pre-file revision may still contain the old drawing receipt. New
// requests carry a bounded gzip file, never model text or a filesystem path.
export async function readDesign(text:string,size:{width:number;depth:number},supplies?:Supplies,plotName?:string) {
  if (!text.startsWith('Schem ')) return readDrawing(text,size,supplies,plotName);
  if (text.length>30_006 || !text.startsWith('Schem H4sI')) return;
  const binary=atob(text.slice(6));
  if (btoa(binary)!==text.slice(6)) return;
  const bytes=Uint8Array.from(binary,ch=>ch.charCodeAt(0));
  const {readSchematic}=await import('./readSchematic.ts');
  const plan=await readSchematic(new File([bytes],'Astra.schem'));
  if(plan.width!==size.width||plan.depth!==size.depth) return;
  const left=new Map(supplies);
  const grid=new Map<number,string>();
  for(const block of plan.blocks) {
    const id=block.state.split('[')[0]!;
    if (supplies) {
      const count=left.get(id)??0;
      if(count<1) return;
      left.set(id,count-1);
    }
    grid.set(block.x+plan.width*(block.z+plan.depth*block.y),block.state);
    block.state='minecraft:'+block.state;
    block.role=block.y===0?'foundation':block.y===plan.height-1?'roof':'wall';
  }
  checkedCells(plan.width,plan.depth,plan.height,grid,50_000);
  return plan;
}

// Size and measured site only. No locally chosen style or generated geometry enters this request.
export function drawingRequest(prompt:string,plot:StudioPlot,surface?:MapSurface,crew:readonly Profile[]=[]) {
  const match=/\b(\d+)\s*(?:x|×|by)\s*(\d+)\b/i.exec(prompt);
  const size=match?parseSize({width:match[1]!,depth:match[2]!}):dimensions(plot.span??plot.anchor?.size??suggestedSize);
  if(!size) throw Error('Choose a width and depth between 7 and 120 blocks.');
  const label='Custom '+size.width+'x'+size.depth;
  const center=plot.center;
  const site=terrainFit(surface,center,size);
  let evidence='';
  let supplies:Map<string,number>|undefined;
  if(center) {
    if(!site) throw Error('Map this plot before asking Astra to design here.');
    const grid=surroundings(surface,+center.x,+center.z,size);
    if(!grid.near||plot.anchor&&!containsPlot(plot.anchor.area,footprint({x:+center.x,z:+center.z},size)))
      throw Error('Choose a dry center with space for this footprint.');
    const nearby=nearbyResources(surface,+center.x,+center.z);
    const {sand,rock,trees}=grid.resources;
    const woods=surface?.choices?.woods.filter(w=>buildingBlock.test(w+'_log')).slice(0,3)??[];
    const local:string[]=[];
    const timber=(trees||nearby.trees)&&woods.length;
    if(sand||nearby.sand) local.push('sandstone');
    if(rock||nearby.rock) local.push('cobblestone','furnace');
    if((rock||nearby.rock)&&(sand||nearby.sand)) local.push('glass');
    if(nearby.rock&&timber) local.push('stone','stone_bricks');
    if(timber) local.push('chest','crafting_table',...woods.flatMap(w=>[w+'_log',w+'_planks']));
    supplies=new Map(local.map(item=>[item,Infinity]));
    const stock=new Map<string,number>();
    for(const a of crew) {
      if(!a.online||a.dimension!=='minecraft:overworld'||a.x===undefined||a.z===undefined
        ||Math.hypot(a.x-Number(center.x),a.z-Number(center.z))>48) continue;
      for(const stack of a.inventory??[]) {
        const item=stack.item.replace(/^minecraft:/,'');
        if(studioBlock(item)&&item!=='air'&&!supplies.has(item))
          stock.set(item,(stock.get(item)??0)+stack.count);
      }
    }
    evidence=' · Map '+grid.rows.join(' ')+' · Local samples sand '+sand+' rock '+rock+' trees '+trees+
      ((!rock&&nearby.rock||!trees&&nearby.trees||!sand&&nearby.sand)?
        ' · Nearby sand/rock/trees '+nearby.sand+'/'+nearby.rock+'/'+nearby.trees:'')+
      ' · Allowed '+local.join(' ');
    let bounds='';
    if(site.fit) {
      const {left,front,across,back}=site.fit;
      bounds=' · Safe x '+left+'..'+(left+across-1)+' z '+front+'..'+(front+back-1);
    }
    const room=512-bounds.length-prompt.length-label.length-26;
    // Preserve space for the owner's brief, bounds and finite stock.
    const trim=timber?woods.flatMap(w=>[w+'_slab',w+'_fence',w+'_stairs',w+'_door',w+'_trapdoor',w+'_fence_gate']):[];
    if(timber) trim.push('ladder','barrel');
    if(supplies.has('glass'))trim.unshift('glass_pane');
    for(const item of trim)stock.delete(item);
    for(const [item,count] of [...stock].sort((a,b)=>b[1]-a[1])) {
      const token=' '+item+'='+count;
      if(evidence.length+token.length>room) continue;
      evidence+=token;
      supplies.set(item,count);
    }
    for(const item of trim) {
      if(evidence.length+item.length+1>room)continue;
      supplies.set(item,Infinity);
      evidence+=' '+item;
    }
    // A surface colour is context, never a promise of a harvestable block.
    const cover=' · Ground '+grid.ground;
    if(grid.ground&&evidence.length+cover.length<=room)evidence=evidence.replace(' · Allowed ',cover+' · Allowed ');
    evidence+=bounds;
    if(!supplies.size) throw Error('No building materials observed here yet. Explore the plot or bring supplies.');
  }
  const message='Studio draft '+label+' · '+prompt.trim().replace(/\s+/g,' ')+evidence+' · Drawing';
  if(message.length>512) throw Error('Shorten your brief by '+(message.length-512)+' characters to include the site.');
  return {message,size,fit:site?.fit,supplies};
}
