import type { MapSurface } from '../data.ts';
import { footprint } from '../houseSize.ts';
import { surfaceAt, surfaceIndex } from '../mapSurface.ts';
import type { StudioPlan } from './types.ts';

export type SiteOrigin={x:number;y:number;z:number};
type Size=Pick<StudioPlan,'width'|'depth'>;
export type GroundBlock=SiteOrigin & {state:string};

// A draft has a marked centre, a construction receipt has the NW floor cell.
// For even spans use the same lower centre as the survey and the server.
export function plotOrigin(size:Size,[x,y,z]:readonly [number,number,number]):SiteOrigin {
  return {...footprint({x,z},size).a,y};
}

// Retain a value key across live polls. Distant tile and inventory changes
// shouldn't tear down a WebGL context, reset an orbit or rebuild the mesh.
export function siteTiles(surface:MapSurface|undefined, origin:SiteOrigin|undefined, size:Size) {
  if(!surface||!origin||size.width>128||size.depth>128)return;
  const {x,y,z}=origin;
  const margin=20;
  const tiles=surface.tiles.filter(t=>t.x>=((x-margin)>>4)&&t.x<=((x+size.width+margin-1)>>4)
    && t.z>=((z-margin)>>4)&&t.z<=((z+size.depth+margin-1)>>4));
  if(!tiles.length)return;
  return JSON.stringify({x,y,z,margin,tiles});
}

const material:Record<string,string>={
  snow:'snow_block',grass:'grass_block',wood:'oak_planks',log:'oak_log',leaves:'oak_leaves',surface:'stone',
};

/** Render-only height field. A map gives the top colour and height per column.
 * No inferred walls, buried blocks or trees ever enter a bill or schematic. */
export function landscape(plan:StudioPlan,patch:string|undefined) {
  if(!patch)return;
  const {x:x0,y:y0,z:z0,tiles,margin}=JSON.parse(patch) as SiteOrigin & {tiles:MapSurface['tiles'];margin:number};
  const map=surfaceIndex({tiles,colors:[]});
  const key=(x:number,z:number)=>x+z*256;
  const bottom=new Map<number,number>();
  for(const b of plan.blocks) {
    const k=key(b.x,b.z);
    bottom.set(k,Math.min(bottom.get(k)??Infinity,b.y+2));
  }
  // A surveyed file already contains the bank. Stop each observed column
  // immediately below its first excavation or replacement, including
  // air-only cuts. Never raise the earth a second time for this view.
  const graded=!!plan.earthwork;
  const grid=plan.grid;
  if(graded&&grid){
    const plane=plan.width*plan.depth;
    for(let i=0;i<plane;i++)for(let k=i;k<grid.cells.length;k+=plane){
      if(!grid.cells[k])continue;
      bottom.set(key(i%plan.width,Math.floor(i/plan.width)),Math.floor(k/plane)+2);
      break;
    }
  }
  const columns=new Map<number,GroundBlock>();
  const turf=new Set<number>();
  const banks=new Set(['snow_block','grass_block','dirt','sand','podzol','stone']);
  let covered=0;
  for(let z=-margin;z<plan.depth+margin;z++)for(let x=-margin;x<plan.width+margin;x++){
    const p=surfaceAt(map,{x:x+x0,z:z+z0});
    if(!p)continue;
    const k=key(x,z);
    if(x>=0 && x<plan.width && z>=0 && z<plan.depth) covered++;
    // Custom scenes put the first paid layer at renderer Y=2. A later
    // survey may already show a roof or a scaffold above the paid floor.
    const y=graded?Math.min(p.y-y0+2-(p.plant?1:0),(bottom.get(k)??Infinity)-1):p.y-y0+2;
    if(!p.plant && y>=(bottom.get(k)??Infinity))continue;
    // Older surveys encode plants as map colour 7 at the top of the blade.
    if(p.plant&&!graded)turf.add(k);
    columns.set(k,{x,y,z,state:material[p.block]??p.block});
  }
  if(!covered||!columns.size)return;
  // Show the shallow footing a crew can build under the actual floor.
  // Keep the bank's contour outside it, including gaps, ice and open water.
  // This estimate never adds blocks to the paid drawing.
  for(const k of turf) {
    const p=columns.get(k)!;
    const neighbors=[k-1,k+1,k-256,k+256].flatMap(i=>{
      const b=columns.get(i);
      return b && !turf.has(i) && b.state==='grass_block'?[b.y]:[];
    }).sort((a,b)=>a-b);
    const ground=neighbors[Math.floor(neighbors.length/2)];
    p.y-=ground!==undefined && p.y-ground>=2 ? 2 : 1;
    if(p.y>=(bottom.get(k)??Infinity))columns.delete(k);
  }
  if(!columns.size)return;
  // Report the largest observed dry gap under a paid floor. Do not turn a
  // bluff into a made-up ramp or change the saved plot to hide the drop.
  let drop=0;
  if(!graded){
    for(const [k,p] of columns) {
      if(bottom.get(k)===2 && banks.has(p.state))drop=Math.max(drop,1-p.y);
    }
    // Follow the server's edge flood fill. Leave enclosed courtyards alone.
    const outside=new Set<number>(), edge:Array<[number,number]>=[];
    function visit(x:number,z:number) {
      if(x<0||z<0||x>=plan.width||z>=plan.depth)return;
      const k=key(x,z);
      if(outside.has(k)||(bottom.get(k)??Infinity)<=4)return;
      outside.add(k);
      edge.push([x,z]);
    }
    for(let x=0;x<plan.width;x++){visit(x,0);visit(x,plan.depth-1);}
    for(let z=0;z<plan.depth;z++){visit(0,z);visit(plan.width-1,z);}
    for(const [x,z] of edge){visit(x-1,z);visit(x+1,z);visit(x,z-1);visit(x,z+1);}
    function shoulder(x:number,z:number) {
      const width=Math.sin(.81*x+.43*z)+Math.cos(.29*x-.77*z)>.35?2:1;
      for(let dz=-width;dz<=width;dz++)for(let dx=-width;dx<=width;dx++){
        const k=key(x+dx,z+dz);
        if(Math.abs(dx)+Math.abs(dz)<=width && bottom.get(k)===2 && (columns.get(k)?.y??0)>=-2)return true;
      }
      return false;
    }
    for(const [k,p] of columns) {
      if(p.y>=1||p.y< -2||!banks.has(p.state))continue;
      if(bottom.get(k)===2){
        const soil=p.state==='grass_block'?'dirt':p.state;
        columns.set(k,{...p,y:1,state:soil});
      } else if(p.y>=-1 && outside.has(k) && shoulder(p.x,p.z)) {
        columns.set(k,{...p,y:p.y+1});
      }
    }
  }
  const blocks=[...columns.values()];
  // Close visible risers only. Limit pathological cliffs in fragmented maps.
  for(const [k,p] of columns) {
    const low=Math.min(...[k-1,k+1,k-256,k+256].map(i=>columns.get(i)?.y??p.y));
    for(let y=p.y-1;y>low && y>=p.y-10 && blocks.length<20000;y--){
      blocks.push({...p,y,state:p.state==='grass_block'?'dirt':p.state});
    }
  }
  return {blocks,covered,drop,area:plan.width*plan.depth,x:x0,y:y0,z:z0};
}

/** Only the renderer sees this padded copy. Rebase the survey (including negative
 * heights) into the worker's unsigned grid and keep the camera on the drawing. */
export function terrainView(plan:StudioPlan,ground:readonly GroundBlock[]) {
  const margin=20;
  const local=ground.filter(b=>b.y>=-30&&b.y<=48);
  const base=local.reduce((lo,p)=>Math.min(lo,p.y-2),0);
  const roof=local.reduce((hi,p)=>Math.max(hi,p.y-1),plan.height);
  if(!local.length||roof-base>192||plan.blocks.length+local.length>524_288)return;
  const blocks=plan.blocks.map(b=>({...b,x:b.x+margin,y:b.y-base,z:b.z+margin}));
  for(const b of local)blocks.push({...b,x:b.x+margin,y:b.y-2-base,z:b.z+margin,role:'detail'});
  const model:StudioPlan={name:plan.name,blocks,width:plan.width+2*margin,depth:plan.depth+2*margin,height:roof-base};
  return {model,focus:plan,margin,up:-base};
}
