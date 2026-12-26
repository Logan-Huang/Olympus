import type { MapSurface } from '../data.ts';
import { footprint, type HouseSize } from '../houseSize.ts';
import { surfaceAt, surfaceIndex } from '../mapSurface.ts';
import { gridPlan } from './grid.ts';
import type { StudioPlan } from './types.ts';

type Point={x:number;z:number};
type Site={plan:StudioPlan;near:[number,number,number];cut:number;fill:number;floor:number};
type Column={y:number;surface:string;distance:number;first:number;source:number};
const RADIUS=10, MAX_CHANGE=10;
const natural=new Map([['grass','grass_block'],['dirt','dirt'],['stone','stone'],['deepslate','cobbled_deepslate'],
  ['sand','sand'],['snow','snow_block'],['podzol','dirt']]);
const noRoom='This slope needs more room for terraces. Choose a wider dry area around the drawing or move the center.';

// The exact drawn footprint (including paths, stairs and gardens) is the
// break line. Empty margins are not a request for a rectangular platform.
export function gradeSite(source:StudioPlan,surface:MapSurface|undefined,center:Point,size:HouseSize):Site|{error:string}|undefined {
  const grid=source.grid;
  if(!grid||!surface||source.sections||source.earthwork||source.width>size.width||source.depth>size.depth
    ||!Number.isSafeInteger(center.x)||!Number.isSafeInteger(center.z))return;
  const width=Math.min(source.width+2*RADIUS,size.width),depth=Math.min(source.depth+2*RADIUS,size.depth);
  const {a,b}=footprint(center,{width,depth}),start=footprint(center,source).a;
  const map=surfaceIndex({...surface,tiles:surface.tiles.filter(t=>t.x>=a.x>>4&&t.x<=b.x>>4&&t.z>=a.z>>4&&t.z<=b.z>>4)});
  const plane=width*depth,original=source.width*source.depth;
  const cols:Column[]=[],queue:number[]=[],heights:number[]=[];
  let unsafe=false;
  for(let z=0;z<depth;z++)for(let x=0;x<width;x++) {
    const xx=a.x+x-start.x,zz=a.z+z-start.z;
    const index=xx>=0&&xx<source.width&&zz>=0&&zz<source.depth?xx+zz*source.width:-1;
    let first=Infinity;
    if(index>=0)for(let y=0;y<source.height;y++)if(grid.cells[index+original*y]!>1){first=y;break;}
    const p=surfaceAt(map,{x:a.x+x,z:a.z+z});
    const top=p&&natural.get(p.block);
    const y=p?p.y-(p.plant?1:0):0;
    if(first<=1){
      if(!top)unsafe=true;
      else {queue.push(cols.length);heights.push(y);}
    }
    cols.push({y,surface:top??'',distance:first<=1?0:Infinity,first,source:index});
  }
  if(!heights.length)return;
  if(cols.some(c=>Number.isFinite(c.first)&&!c.surface))unsafe=true;
  const low=Math.min(...heights),high=Math.max(...heights);
  const marked=surfaceAt(map,center);
  if(!marked||!natural.has(marked.block))return {error:'Choose a dry, surveyed center.'};
  if(high-low<=1&&Math.abs(marked.y-low)<=1)return;
  if(unsafe)return {error:'Survey the entire base on dry, open ground before grading. Trees, structures or water cover part of it.'};
  const neighbors=(i:number)=>[i>=width?i-width:-1,i<plane-width?i+width:-1,i%width?i-1:-1,i%width<width-1?i+1:-1];
  // Flood only through observed soil. Do not cross an inlet or a building.
  for(const i of queue){
    const d=cols[i]!.distance+1;
    if(d>RADIUS)continue;
    for(const k of neighbors(i)){
      const c=cols[k];
      if(c?.surface&&d<c.distance){c.distance=d;queue.push(k);}
    }
  }
  // Work inward from untouched edges. Propagating a pair of elevation
  // bounds prevents moving the same vertical wall to the plot boundary.
  const min=new Int16Array(plane),max=new Int16Array(plane);
  for(const i of queue){
    const c=cols[i]!;
    min[i]=c.y-MAX_CHANGE;max[i]=c.y+MAX_CHANGE;
    for(const k of neighbors(i)){
      const n=cols[k];
      if(n&&Number.isFinite(n.distance))continue;
      const edge=n?.surface?n.y:c.y;
      min[i]=Math.max(min[i]!,edge-2);max[i]=Math.min(max[i]!,edge+2);
    }
  }
  for(let pass=0;pass<RADIUS;pass++){
    let changed=false;
    for(const i of queue)for(const k of neighbors(i))if(Number.isFinite(cols[k]?.distance)){
      if(min[i]!<min[k]!-2){min[i]=min[k]!-2;changed=true;}
      if(max[i]!>max[k]!+2){max[i]=max[k]!+2;changed=true;}
    }
    if(!changed)break;
  }
  // Buy a little more digging on the uphill side to avoid high fills.
  // Prefer a level landing, then single steps, with a second riser only
  // where the available run requires it. Preserve existing contours.
  function grade(i:number,floor:number){
    const {distance:d,y,first}=cols[i]!;
    if(!d)return floor-1;
    const rise=Math.max(0,d-1);
    return Math.min(floor+first-1,max[i]!,Math.max(min[i]!,Math.max(floor-1-rise,Math.min(floor-1+rise,y))));
  }
  let best=Infinity,floor=0;
  for(let f=high-MAX_CHANGE+1;f<=low+MAX_CHANGE+1;f++){
    let cost=0;
    for(const i of queue){
      const c=cols[i]!,g=grade(i,f);
      if(g<min[i]!||g>max[i]!||Math.abs(g-f+1)>2*c.distance){cost=Infinity;break;}
      const delta=g-c.y;
      cost+=Math.abs(delta)*(delta>0?1.4:1)+.12*delta*delta+4*Math.max(0,Math.abs(g-f+1)-c.distance);
    }
    if(cost<best){floor=f;best=cost;}
  }
  if(!Number.isFinite(best))return {error:noRoom};
  let base=floor,top=floor+source.height;
  const level=cols.map((c,i)=>Number.isFinite(c.distance)?grade(i,floor):c.y);
  for(const i of queue){
    const c=cols[i]!,g=level[i]!;
    if(g>c.y)base=Math.min(base,c.y+1);
    if(g<c.y){top=Math.max(top,c.y+1);if(c.distance)base=Math.min(base,g);}
  }
  const height=top-base;
  if(base< -63||top>319||height>128||plane*height>1_048_576)return {error:'The graded site is too tall or large. Choose a smaller or gentler slope.'};
  const palette=[...grid.palette],cells=new Uint16Array(plane*height);
  const id=(s:string)=>{const found=palette.indexOf(s,2);return found>=2?found:palette.push(s)-1;};
  let cut=0,fill=0;
  for(const i of queue){
    const c=cols[i]!,g=level[i]!;
    const at=(y:number)=>i+plane*(y-base);
    // 0 = keep, 1 = excavate. Ordinary paid targets do all the filling.
    for(let y=c.y;y>g;y--){cells[at(y)]=1;cut++;}
    const soil=c.surface==='sand'?'sandstone':c.surface==='stone'||c.surface==='cobbled_deepslate'?'cobblestone':'dirt';
    for(let y=c.y+1;y<=g;y++){cells[at(y)]=id(y===g&&c.distance?c.surface:soil);fill++;}
    if(c.distance&&g<c.y)cells[at(g)]=id(c.surface);
  }
  for(let i=0;i<plane;i++){
    const c=cols[i]!;
    if(c.source<0)continue;
    for(let y=0;y<source.height;y++){
      const v=grid.cells[c.source+y*original]!;
      // Do not turn sky over the sloping garden into a second excavation.
      if(v>1||v===1&&floor+y>level[i]!&&Number.isFinite(c.distance))cells[i+(floor-base+y)*plane]=v;
    }
  }
  let blocks=0;
  for(const cell of cells)if(cell>1)blocks++;
  if(palette.length>4096||blocks>524_288)return {error:'This site exceeds the schematic limits. Choose a smaller plot.'};
  const plan=gridPlan('Site '+source.name.slice(0,123),{width,depth,height},{cells,palette,blocks},
    {earthwork:{cut,fill,floor:floor-base}});
  return {plan,near:[center.x,base,center.z],cut,fill,floor};
}

// Hold the map observations for the touched columns only. Distant tile
// refreshes and a plant growing over the same soil do not invalidate a site.
export function siteStamp(surface:MapSurface|undefined,plan:StudioPlan,center:Point) {
  const grid=plan.grid;
  if(!surface||!grid||!plan.earthwork)return;
  const {a,b}=footprint(center,plan);
  const map=surfaceIndex({...surface,tiles:surface.tiles.filter(t=>t.x>=a.x>>4&&t.x<=b.x>>4&&t.z>=a.z>>4&&t.z<=b.z>>4)});
  const plane=plan.width*plan.depth;
  const seen:string[]=[];
  for(let i=0;i<plane;i++)for(let k=i;k<grid.cells.length;k+=plane){
    if(!grid.cells[k])continue;
    const p=surfaceAt(map,{x:a.x+i%plan.width,z:a.z+Math.floor(i/plan.width)});
    seen.push(p?p.block+(p.y-(p.plant?1:0)):'?');
    break;
  }
  return seen.join(',');
}
