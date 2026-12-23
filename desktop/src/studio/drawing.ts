import { z } from 'zod';
import { buildingBlock, houseCells, strokePattern } from '../../../controller/src/house-drawing.ts';
import type { MapSurface, Profile } from '../data.ts';
import { containsPlot, dimensions, footprint, parseSize, suggestedSize, type StudioPlot } from '../houseSize.ts';
import { surroundings, terrainFit } from './architect.ts';
import type { StudioPlan } from './types.ts';

const receipt=z.strictObject({
  type:z.literal('drawing'), width:z.int().min(7).max(64),depth:z.int().min(7).max(64),
  strokes:z.array(z.string().regex(strokePattern)).min(4).max(96),
});

export type Supplies=ReadonlyMap<string,number>;

export function readDrawing(text:string,size:{width:number;depth:number},supplies?:Supplies):StudioPlan|undefined {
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
    return {name:'Astra House',...size,height,blocks:cells.map(({x,y,z,item})=>({
      x,y,z,state:'minecraft:'+item,role:y===0?'foundation':y>=height-1?'roof':'wall',
    }))};
  } catch { return; }
}

// Size and measured site only. No locally chosen style or generated geometry enters this request.
export function drawingRequest(prompt:string,plot:StudioPlot,surface?:MapSurface,crew:readonly Profile[]=[]) {
  const match=/\b(\d+)\s*(?:x|×|by)\s*(\d+)\b/i.exec(prompt);
  const size=match?parseSize({width:match[1]!,depth:match[2]!}):dimensions(plot.span??plot.anchor?.size??suggestedSize);
  if(!size) throw Error('Choose a width and depth between 7 and 64 blocks.');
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
    const {sand,rock,trees}=grid.resources;
    const woods=surface?.choices?.woods.filter(w=>buildingBlock.test(w+'_log')).slice(0,3)??[];
    const local:string[]=[];
    if(sand) local.push('sandstone');
    if(rock) local.push('cobblestone','furnace');
    if(rock&&sand) local.push('glass');
    if(trees&&woods.length) local.push('chest','crafting_table',...woods.flatMap(w=>[w+'_log',w+'_planks']));
    supplies=new Map(local.map(item=>[item,Infinity]));
    const stock=new Map<string,number>();
    for(const a of crew) {
      if(!a.online||a.dimension!=='minecraft:overworld'||a.x===undefined||a.z===undefined
        ||Math.hypot(a.x-Number(center.x),a.z-Number(center.z))>48) continue;
      for(const stack of a.inventory??[]) {
        const item=stack.item.replace(/^minecraft:/,'');
        if(buildingBlock.test(item)&&item!=='air'&&!supplies.has(item))
          stock.set(item,(stock.get(item)??0)+stack.count);
      }
    }
    evidence=' · Map '+grid.rows.join(' ')+' · Local samples sand '+sand+' rock '+rock+' trees '+trees+
      ' · Allowed '+local.join(' ');
    if(site.fit) {
      const {left,front,across,back}=site.fit;
      evidence+=' · Safe x '+left+'..'+(left+across-1)+' z '+front+'..'+(front+back-1);
    }
    for(const [item,count] of [...stock].sort((a,b)=>b[1]-a[1])) {
      const token=' '+item+'='+count;
      if(evidence.length+token.length+prompt.length+label.length+26>512) break;
      evidence+=token;
      supplies.set(item,count);
    }
    if(!supplies.size) throw Error('No building materials observed here yet. Explore the plot or bring supplies.');
  }
  const message='Studio draft '+label+' · '+prompt.trim().replace(/\s+/g,' ')+evidence+' · Drawing';
  if(message.length>512) throw Error('Shorten your brief by '+(message.length-512)+' characters to include the site.');
  return {message,size,fit:site?.fit,supplies};
}
