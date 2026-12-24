import { z } from 'zod';
import { Bearing, WorkPlan, type SiteOrder, type Snapshot } from './data.ts';
import { surfaceAt, surfaceIndex } from './mapSurface.ts';
import type { Point } from './mapMath.ts';
import { location } from './works.ts';
import { districtCells, ongoing } from './district.ts';
import { HouseSize, containsPlot, footprint } from './houseSize.ts';
import { constructionSites } from './mapSites.ts';

type BearingName = SiteOrder['direction'];
type Building = NonNullable<Snapshot['buildings']>[number];
const axis = z.int().min(-29_999_999).max(29_999_999);
const point = z.strictObject({x:axis,z:axis});
const title = z.string().trim().min(1).max(64).regex(/^[^\p{Cc}\p{Cf}]+$/u);
const corners = z.strictObject({a:point, b:point});
export type Bounds = z.infer<typeof corners>;
export const sideLimit = 256;
export const widthOf = ({a,b}:Bounds) => b.x-a.x+1;
export const depthOf = ({a,b}:Bounds) => b.z-a.z+1;
export const bounds = (a:Point,b:Point):Bounds => ({
  a:{x:Math.min(a.x,b.x),z:Math.min(a.z,b.z)}, b:{x:Math.max(a.x,b.x),z:Math.max(a.z,b.z)},
});
export function inside({a,b}:Bounds,p:Point) {
  return a.x<=p.x && a.z<=p.z && b.x>=p.x && b.z>=p.z;
}
const key = (p:Point) => p.x+'/'+p.z;
const distance = (a:Point,b:Point) => Math.abs(a.x-b.x)+Math.abs(a.z-b.z);
const trail = z.strictObject({
  name:title, kind:z.enum(['road','wall','bridge']), points:z.array(point).min(1).max(sideLimit*4),
  banks:z.tuple([point,point]).optional(),
  checked:z.array(z.int().nonnegative()).max(sideLimit*4)
}).refine(t=>new Set(t.points.map(key)).size===t.points.length &&
  t.points.every((p,i)=>!i || distance(p,t.points[i-1]!)===1) &&
  t.checked.every(i=>i<t.points.length) && new Set(t.checked).size===t.checked.length)
  .refine(t=>{
    if(t.kind!=='bridge') return !t.banks&&t.points.length>=2;
    if(!t.banks||t.points.length>12||(t.checked.length&&t.checked.length!==t.points.length)) return false;
    const [start,end]=t.banks;
    return (start.x===end.x||start.z===end.z)&&distance(start,end)===t.points.length+1&&
      t.points.every((p,i)=>key(p)===key(shift(start,heading(start,end),i+1)));
  });
export type Trail = z.infer<typeof trail>;
export function within(area:Bounds,t:Trail) {
  return t.points.every(p=>inside(area,p)) && (!t.banks||t.banks.every(p=>inside(area,p)));
}
export const Area = corners.extend({name:title,focus:point,plot:HouseSize.optional(), trails:z.array(trail).max(32)})
  .refine(s=>[widthOf(s),depthOf(s)].every(n=>n>0 && n<=sideLimit) && inside(s,s.focus) &&
    (!s.plot||containsPlot(s,footprint(s.focus,s.plot)))&&s.trails.every(t=>within(s,t)));
export type Area = z.infer<typeof Area>;
const catalog = z.array(Area).max(64);
export function areaKey(s:Pick<Snapshot,'worldId'|'dimension'>) {
  return s.worldId ? 'olympus/areas/1/'+s.worldId+'/'+s.dimension : null;
}
export function readAreas(value:string|null):Area[] {
  if (!value) return [];
  if (value.length>2_000_000) throw Error('Saved areas are too large to open.');
  return catalog.parse(JSON.parse(value));
}
export function openCatalog(id:string|null) {
  try {return {items:readAreas(id?localStorage.getItem(id):null),failed:false};}
  catch {return {items:[],failed:true};}
}
export function writeAreas(items:Area[]) {
  const text=JSON.stringify(catalog.parse(items));
  if (text.length>2_000_000) throw Error('Remove an unused route before saving more.');
  return text;
}

export type Ground = (p:Point)=>{ y:number; block:string; blocked?:boolean }|undefined;
export function observed(data:Snapshot):Ground {
  const tiles=surfaceIndex(data.surface);
  const sightings=new Map(data.terrain.map(c=>[key(c),c]));
  const zones=data.protectedAreas.filter(a=>a.dimension===data.dimension);
  const sites=constructionSites(data);
  const occupied=new Set<string>();
  for(const job of data.projects??[]) if(ongoing(job)) for(const cell of districtCells(job)) occupied.add(key(cell));
  for(const c of data.storage??[]) if(c.dimension===data.dimension) occupied.add(key(c));
  for(const b of data.buildings??[]) for(let x=b.x;x<b.x+b.width;x++)
    for(let z=b.z;z<b.z+b.depth;z++) occupied.add(key({x,z}));
  const plan=data.project;
  if(plan?.x!=null && plan.z!=null) for(const block of plan.blocks)
    occupied.add(key({x:plan.x+block.x,z:plan.z+block.z}));
  const memo=new Map<string,ReturnType<Ground>>();
  return (p)=>{
    const id=key(p);
    if(memo.has(id)) return memo.get(id);
    const top=surfaceAt(tiles,p), seen=sightings.get(id);
    // A nearby underground sighting cannot stand in for the height of a missing surface tile.
    const at=top && seen?.y===top.y ? seen : tiles.size ? top : seen;
    const cell=at && { y:at.y+1, block:at.block.replace(/^minecraft:/,''),
      blocked:occupied.has(id) || sites.some(site=>site.bounds&&inside(site.bounds,p))
        || zones.some(a=>a.minX<=p.x && p.x<=a.maxX && a.minZ<=p.z && p.z<=a.maxZ) };
    memo.set(id,cell);
    return cell;
  };
}
export function issue(g:ReturnType<Ground>,kind:Trail['kind']|'access') {
  if(!g) return 'Unsurveyed ground';
  if(g.blocked) return 'Structure, storage or protected land';
  if(g.y< -64 || g.y>(kind==='wall'?317:319) || /water|lava|ice|leaves|log|wood|magma|cactus|fire/.test(g.block))
    return 'Unsafe surface';
  if(kind==='road' && !['dirt','grass','grass_block','dirt_path'].includes(g.block))
    return 'Needs exposed soil';
  return '';
}

const vectors={north:[0,-1],east:[1,0],south:[0,1],west:[-1,0]} as const;
function shift(p:Point,d:BearingName,n=1):Point {
  const [dx,dz]=vectors[d]; return {x:p.x+dx*n,z:p.z+dz*n};
}
function heading(a:Point,b:Point):BearingName {
  return b.x>a.x?'east':b.x<a.x?'west':b.z>a.z?'south':'north';
}
function turn(d:BearingName,n:number):BearingName {
  return Bearing.options[(Bearing.options.indexOf(d)+n+4)%4]!;
}
function lane(ground:Ground,p:Point,d:BearingName,n:number) {
  const strip=ground(shift(p,turn(d,n)));
  return !!strip && !issue(strip,'access') && strip.y===ground(p)?.y;
}

// A deck is a single order irrespective of the changing depth of the gap below it.
// The two bank cells are approaches, never part of the paid plank count.
function deck([near,far]:[Point,Point],ground:Ground):Phase {
  const direction=heading(near,far), length=distance(near,far)-1;
  const a=ground(near),b=ground(far);
  const order={kind:'bridge' as const,...shift(near,direction),y:a?.y??0,direction,length};
  const indices=Array.from({length},(_,i)=>i);
  let reason=issue(a,'access')||issue(b,'access');
  if(!reason&&a?.y!==b?.y) reason='Both banks need the same elevation.';
  for(const i of indices) {
    if(reason) break;
    const g=ground(shift(near,direction,i+1));
    if(!g) reason='Explore the entire gap first.';
    else if(g.blocked||/lava|magma|fire|cactus/.test(g.block)) reason='The span crosses protected or unsafe terrain.';
    else if(g.y>=order.y) reason='Choose open space below the deck between both banks.';
  }
  return {order,indices,reason,checked:false};
}
export function footbridge(area:Bounds,near:Point,far:Point,ground:Ground,name:string):Trail {
  if(!inside(area,near)||!inside(area,far)) throw Error('Choose banks inside this area.');
  if(near.x!==far.x&&near.z!==far.z) throw Error('Align the banks north–south or east–west.');
  if(distance(near,far)<2||distance(near,far)>13) throw Error('Choose banks with a gap of 1–12 blocks.');
  const banks:[Point,Point]=[near,far], {order,reason,indices}=deck(banks,ground);
  if(reason) throw Error(reason);
  return {kind:'bridge',name,banks,points:indices.map(i=>shift(near,order.direction,i+1)),checked:[]};
}
export function crossings(area:Bounds,start:Point,ground:Ground) {
  const near=ground(start);
  if(!near||!inside(area,start)||issue(near,'access')) return [];
  return Bearing.options.flatMap(direction=>{
    for(let n=1;n<=13;n++) {
      const end=shift(start,direction,n);
      if(!inside(area,end)) break;
      const g=ground(end);
      if(!g||g.blocked||g.y>near.y) break;
      if(g.y<near.y) continue;
      if(n>1&&!deck([start,end],ground).reason) return [{direction,end,length:n-1}];
      break;
    }
    return [];
  });
}

// Later additions can join an earlier bridge or the opening in a saved town wall.
export function approaches(area:Area) {
  return area.trails.flatMap(t=>{
    if(t.kind==='bridge'&&t.banks)
      return t.banks.map((access,i)=>({name:t.name+' · bank '+(i+1),access}));
    if(t.kind!=='wall') return [];
    const a=t.points[0]!,b=t.points.at(-1)!;
    if((a.x!==b.x&&a.z!==b.z)||distance(a,b)!==4) return [];
    return [{name:t.name+' · opening',access:{x:(a.x+b.x)/2,z:(a.z+b.z)/2}}];
  });
}
export function besideWalls(area:Area,ground:Ground):Ground {
  const barriers=new Set(area.trails.flatMap(t=>t.kind==='wall'?t.points.map(key):[]));
  return p=>{
    const cell=ground(p);
    return cell&&barriers.has(key(p))?{...cell,blocked:true}:cell;
  };
}
export function buildingAccess(b:Building,area:Bounds,ground:Ground):Point|undefined {
  const limits={a:{x:b.x,z:b.z},b:{x:b.x+b.width-1,z:b.z+b.depth-1}};
  const door=b.doorX!=null && b.doorZ!=null ? {x:b.doorX,z:b.doorZ} : undefined;
  if(door && inside(limits,door)) {
    const outward=Bearing.options.find(d=>!inside(limits,shift(door,d)));
    if(outward) {
      for(const n of [1,2,3,4]) {
        const p=shift(door,outward,n);
        if(inside(area,p) && !issue(ground(p),'road')) return p;
      }
    }
  }
  const x=b.x+Math.floor(b.width/2),z=b.z+Math.floor(b.depth/2);
  return [{x,z:b.z-1},{x:b.x+b.width,z},{x,z:b.z+b.depth},{x:b.x-1,z}]
    .find(p=>inside(area,p) && !issue(ground(p),'road'));
}

// Run once on a deliberate route request, never on the live map's refresh cadence.
// Breadth first keeps short connections. Prefer continuing straight at an equal distance.
export function connection(area:Bounds,start:Point,end:Point,ground:Ground):Point[] {
  if(!inside(area,start)||!inside(area,end)||!distance(start,end)) throw Error('Choose two different points in the area.');
  if(widthOf(area)>sideLimit || depthOf(area)>sideLimit) throw Error('Reduce the area first.');
  for(const p of [start,end]) {
    const reason=issue(ground(p),'road');
    if(reason) throw Error(reason+' at '+p.x+', '+p.z+'. Pick a nearby patch of soil.');
  }
  const queue=[start], parents=new Map<string,Point>([[key(start),start]]);
  for(let i=0;i<queue.length;i++) {
    const p=queue[i]!, prev=parents.get(key(p))!;
    if(!distance(p,end)) {
      const line=[p];
      while(distance(line.at(-1)!,start)) line.push(parents.get(key(line.at(-1)!))!);
      if(line.length>sideLimit*4) throw Error('Split this long connection into shorter paths.');
      return line.reverse();
    }
    const order=[...Bearing.options].sort((a,b)=>distance(shift(p,a),end)-distance(shift(p,b),end) ||
      Number(heading(prev,p)===b)-Number(heading(prev,p)===a));
    for(const d of order) {
      const q=shift(p,d), id=key(q);
      if(!inside(area,q)||parents.has(id)) continue;
      const g=ground(q);
      if(!g || issue(g,'road') || Math.abs(g.y-ground(p)!.y)>1) continue;
      // The server walks beside the row. Avoid a narrow gap if a longer usable lane exists.
      if(!lane(ground,p,d,1)&&!lane(ground,p,d,-1)) continue;
      if(!distance(q,end)&&!lane(ground,q,d,1)&&!lane(ground,q,d,-1)) continue;
      parents.set(id,p);queue.push(q);
    }
  }
  throw Error('No connected soil route with a level side lane. Explore the gap or pick closer points.');
}

// Counterclockwise perimeter puts the working lane outside. Keep a three-block gate open.
export function perimeter(area:Bounds,gate:BearingName):Point[] {
  const {a,b}=area;
  if(widthOf(area)<7||depthOf(area)<7||widthOf(area)>sideLimit||depthOf(area)>sideLimit)
    throw Error('A town wall needs an area at least 7 × 7 blocks.');
  const points:Point[]=[];
  for(let x=b.x;x>a.x;x--) points.push({x,z:a.z});
  for(let z=a.z;z<b.z;z++) points.push({x:a.x,z});
  for(let x=a.x;x<b.x;x++) points.push({x,z:b.z});
  for(let z=b.z;z>a.z;z--) points.push({x:b.x,z});
  const axis=gate==='north'||gate==='south'?'x':'z';
  const mid=Math.floor((a[axis]+b[axis])/2);
  const cut=points.findIndex(p=>p[axis]===mid&&!inside(area,shift(p,gate)));
  return [...points.slice(cut+2),...points.slice(0,cut-1)];
}

export type Phase={ indices:number[]; reason:string; checked:boolean; order:Omit<SiteOrder,'agent'> };
export function phases(t:Trail,ground:Ground):Phase[] {
  const lines:Phase[]=[], finished=new Set(t.checked);
  const {points,kind}=t;
  if(kind==='bridge') {
    if(!t.banks) return [];
    const phase=deck(t.banks,ground);
    phase.checked=finished.size===points.length;
    return [phase];
  }
  function bearing(i:number) {
    return i+1<points.length?heading(points[i]!,points[i+1]!):heading(points[i-1]!,points[i]!);
  }
  function cell(i:number) {
    const p=points[i]!, d=bearing(i), g=ground(p);
    const right=lane(ground,p,d,1),left=lane(ground,p,d,-1);
    const reason=issue(g,kind) || (!right && !left?'Needs a clear, level side lane':'');
    return {p,d,reverse:!right&&left,y:g?.y??0,reason,checked:finished.has(i)};
  }
  for(let i=0;i<points.length;) {
    const head=cell(i), indices=[i++];
    while(i<points.length && indices.length<12) {
      const c=cell(i);
      if(head.d!==c.d || head.y!==c.y || head.checked!==c.checked || head.reverse!==c.reverse || head.reason!==c.reason) break;
      indices.push(i++);
    }
    const origin=head.reverse?points[indices.at(-1)!]!:head.p;
    lines.push({indices,reason:head.reason,checked:head.checked,order:{kind,x:origin.x,z:origin.z,y:head.y,
      direction:head.reverse?turn(head.d,2):head.d,length:indices.length}});
  }
  return lines;
}
export function reviewed(t:Trail,phase:Phase):Trail {
  const checked=new Set(t.checked);
  for(const i of phase.indices) if(phase.checked) checked.delete(i); else checked.add(i);
  return {...t,checked:[...checked]};
}
export function phaseOrder(phase:Phase,agent:string) {
  if (phase.reason || phase.checked) return;
  const order=WorkPlan.safeParse({...phase.order,agent}).data;
  if(!order || !['road','wall','bridge'].includes(order.kind)) return;
  const end=location(order,order.length-1,0);
  return Math.abs(end.x)<30_000_000 && Math.abs(end.z)<30_000_000 ? order:undefined;
}
