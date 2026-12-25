import { gzipSync } from 'node:zlib';
import { buildingBlock } from './house-drawing.js';
import { studioBlock, checkedCells, DrawingValidation, type DrawingIssue } from './schematic-cells.js';
import { encode, MAX_VOLUME, vanilla } from './sponge.js';
import type { HouseSurvey } from './contracts.js';

// A connected plan supplies text, not binary attachments. This is
// only a lossless palette and spatial data reader. No programs, expressions,
// commands, file paths, external references or local building templates.
export const maxSchematicChars=128_000;
export const fileInstructions = [
  'Deliver one complete Sponge v3 schematic in the following plain text representation. Olympus writes the binary NBT and gzip. No JSON, Markdown, explanation, scripts or base64.',
  'First line SCHEM width depth Original Name (integers then a short name using English letters, spaces, numbers and hyphens). Last line END. The file height comes from the highest occupied block.',
  'One record per line. Use a vanilla block ID or a palette letter followed by x y z for one cell, or x y z X Y Z for a rectangular run including both corners. Later records replace earlier cells. air clears. Only integer coordinates.',
  'Optional palette lines A=block_id or B=block_id[property=value,...] use single capital letters. Optional origin line @ x y z sets an absolute offset for ALL subsequent coordinates. Multiple triples on the same @ line repeat subsequent details at each offset. Each @ replaces all previous offsets. Default and reset is @ 0 0 0.',
  `Use offsets for repeated rooms, window bays, columns or towers. Design every part yourself. Stay compact. Hard limits are 4096 lines, 64 offsets per group and ${maxSchematicChars} characters. Check the final assembled cells, then end with END.`,
].join('\n');

function fail(issue:DrawingIssue):never { throw new DrawingValidation(issue, 'Invalid schematic data'); }

// Restrict authored states to properties we can represent in a preview.
// Server registry and survival checks remain authoritative for placement.
function supportedProperty(id:string, pair:string) {
  if (/^axis=[xyz]$/.test(pair)) return /_(?:log|wood|pillar|basalt|chain)$/.test(id)||id==='basalt'||id==='deepslate';
  if (/^type=(?:top|bottom)$/.test(pair)) return id.endsWith('_slab');
  if (/^half=(?:top|bottom)$/.test(pair)) return /_(?:stairs|trapdoor)$/.test(id);
  if (/^shape=(?:straight|(?:inner|outer)_(?:left|right))$/.test(pair)) return id.endsWith('_stairs');
  if (/^(?:half=(?:upper|lower)|hinge=(?:left|right))$/.test(pair)) return id.endsWith('_door');
  if (/^facing=(?:north|east|south|west|up|down)$/.test(pair)) {
    if (['piston','observer','lightning_rod','barrel'].includes(id)) return true;
    if (pair==='facing=up'||pair==='facing=down') return id==='hopper'&&pair==='facing=down';
    return /_(stairs|door|bed|trapdoor|fence_gate|button|furnace)$/.test(id)
      ||['chest','ender_chest','ladder','furnace','smoker','hopper','anvil','grindstone','stonecutter','lectern','carved_pumpkin'].includes(id);
  }
  if (/^part=(?:head|foot)$/.test(pair)) return id.endsWith('_bed');
  if (/^(north|south|west|east)=/.test(pair)) {
    const value=pair.split('=')[1]!;
    if(id==='redstone_wire') return ['none','side','up'].includes(value);
    if(id.endsWith('_wall')) return ['none','low','tall'].includes(value);
    return (id==='iron_bars'||id.endsWith('_pane')||id.endsWith('_fence')) && ['true','false'].includes(value);
  }
  if (id.endsWith('_wall')) return /^up=(true|false)$/.test(pair);
  if (id==='redstone_wire') return pair==='power=0';
  if (id==='water'||id==='lava') return pair==='level=0';
  if (id==='water_cauldron') return /^level=[1-3]$/.test(pair);
  if (id==='pointed_dripstone') return /^(vertical_direction=(up|down)|thickness=(tip|tip_merge|frustum|middle|base))$/.test(pair);
  if (id==='farmland') return /^moisture=[0-7]$/.test(pair);
  if (id==='bamboo') return /^(age=[01]|leaves=(none|small|large)|stage=[01])$/.test(pair);
  if (id==='sugar_cane') return /^age=([0-9]|1[0-5])$/.test(pair);
  if (id==='beetroots'||id==='nether_wart') return /^age=[0-3]$/.test(pair);
  if (['wheat','carrots','potatoes','melon_stem','pumpkin_stem'].includes(id)) return /^age=[0-7]$/.test(pair);
  if (/^hanging=(true|false)$/.test(pair)) return id==='lantern'||id==='soul_lantern';
  return (pair==='persistent=true'||pair==='waterlogged=true') && id.endsWith('_leaves');
}

export function astraSchematic(text:string, fixed?:{width?:number|undefined;depth?:number|undefined}, house?:HouseSurvey, supplies?:Map<string,number>) {
  if (text.length>maxSchematicChars) fail('BUDGET');
  const lines=text.trim().split(/\r?\n/).map(line=>line.trim()).filter(Boolean);
  if (lines.length>4096) fail('BUDGET');
  const header=/^SCHEM +(\d{1,3}) +(\d{1,3}) +([A-Za-z0-9][A-Za-z0-9 '-]{0,63})$/.exec(lines.shift()??'');
  if (!header || lines.pop()!=='END') fail('FORMAT');
  const width=Number(header[1]),depth=Number(header[2]),name=header[3]!;
  if (house ? width<5||depth<5||width>11||depth>11 :
      width<7||depth<7||width>120||depth>120||width!==fixed?.width||depth!==fixed.depth) fail('SIZE');
  const height=house?9:Math.min(118,Math.floor(MAX_VOLUME/(width*depth)));
  const palette=new Map<string,string>();
  const grid=new Map<number,string>();
  const stateOf=(token:string)=>{
    const alias=palette.get(token);
    if (alias) return alias;
    let state:string;
    try { state=vanilla(token).slice(10); } catch { fail('FORMAT'); }
    const [id,properties]=state.split('[') as [string,string?];
    if (id==='air' && !properties) return id;
    if (house ? !house.materials.includes(id)||!buildingBlock.test(id)||properties :
        !studioBlock(id)||supplies&&!supplies.has(id)) fail('MATERIAL');
    if (properties && !properties.slice(0,-1).split(',').every(pair=>supportedProperty(id,pair))) fail('MATERIAL');
    return state;
  };
  let offsets=[0,0,0], writes=0;
  for (const line of lines) {
    const entry=/^([A-Z])\s*=\s*(\S+)$/.exec(line);
    if (entry) {
      if (palette.has(entry[1]!)) fail('FORMAT');
      palette.set(entry[1]!,stateOf(entry[2]!));
      continue;
    }
    const [symbol,...fields]=line.split(/[ \t]+/);
    if (!symbol || !fields.length || fields.length>192 || fields.length%3 || fields.some(s=>!/^\d{1,3}$/.test(s))) fail('FORMAT');
    const points=fields.map(Number);
    if (symbol==='@') { offsets=points; continue; }
    if (points.length!==3 && points.length!==6) fail('FORMAT');
    const state=stateOf(symbol);
    const [a,b,c,u=a,v=b,t=c]=points as [number,number,number,number?,number?,number?];
    for (let i=0;i<offsets.length;i+=3) {
      const x0=offsets[i]!+Math.min(a,u), x1=offsets[i]!+Math.max(a,u);
      const y0=offsets[i+1]!+Math.min(b,v), y1=offsets[i+1]!+Math.max(b,v);
      const z0=offsets[i+2]!+Math.min(c,t), z1=offsets[i+2]!+Math.max(c,t);
      if (x1>=width || y1>=height || z1>=depth) fail('BOUNDS');
      writes+=(x1-x0+1)*(y1-y0+1)*(z1-z0+1);
      if (writes>(house?6000:2_097_152)) fail('BUDGET');
      for(let y=y0;y<=y1;y++) for(let z=z0;z<=z1;z++) for(let x=x0;x<=x1;x++) {
        const cell=(y*depth+z)*width+x;
        if (state==='air') grid.delete(cell); else grid.set(cell,state);
      }
    }
  }
  const cells=checkedCells(width,depth,height,grid,house?384:50_000);
  const stock=house?new Map(Object.entries(house.stock)):new Map(supplies);
  const states=new Set<string>();
  let top=0;
  const blocks=cells.map(({x,y,z,item:state})=>{
    const id=state.split('[')[0]!;
    if (house ? !house.gatherable.includes(id) : supplies!==undefined) {
      const left=stock.get(id)??0;
      if (left<1) fail('STOCK');
      stock.set(id,left-1);
    }
    top=Math.max(top,y+1);
    states.add(state);
    return {x,y,z,state};
  });
  if (states.size>256) fail('BUDGET');
  // Write in Sponge order so re-export from Studio also preserves palette indices.
  blocks.sort((a,b)=>a.y-b.y||a.z-b.z||a.x-b.x);
  const bytes=encode({name,width,height:top,depth,blocks});
  const file=gzipSync(bytes,{level:9}).toString('base64');
  if (file.length>30_000) fail('BUDGET');
  return {type:'schematic' as const,width,depth,file};
}
