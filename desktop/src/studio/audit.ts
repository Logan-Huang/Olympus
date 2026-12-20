import { steps, type Dir } from './blocks.ts';
import type { StudioPlan } from './types.ts';

// Checks a composed design the way a player would meet it: can you walk in from the street,
// through every door, and reach a bed? Works on blocks alone. Layout facts make it stricter.
export type Opening = {x:number;y:number;z:number;axis:'x'|'z';label:string};
export type RoomFact = {label:string;kind:string;x0:number;z0:number;x1:number;z1:number;y:number;h:number;
  main:boolean;pieces:string[];features:string[];mask?:(x:number,z:number)=>boolean};
export type DesignFacts = {entrance:{x:number;z:number}[];openings:Opening[];rooms:RoomFact[];
  buildings:{x0:number;z0:number;x1:number;z1:number;label:string}[]};
export type RoomScore = {label:string;kind:string;area:number;furnished:number;density:number;types:number;
  floors:number;lights:number;features:string[];main:boolean};
export type Audit = {problems:string[];beds:number;reachableBeds:number;doors:number;doorways:number;blocked:string[];
  unreachable:string[];rooms:RoomScore[];exterior:{decor:number;lights:number;perimeter:number;doorLights:number;groundDoors:number}};

const name=(s:string)=>s.split('[')[0]!;
// No collision for walking. Doors and gates open; ladders climb.
const passing=/^(?:|[a-z_]*carpet|short_grass|tall_grass|fern|large_fern|[a-z_]*_tulip|poppy|dandelion|allium|azure_bluet|oxeye_daisy|cornflower|lily_of_the_valley|blue_orchid|pink_petals|wildflowers|torch|wall_torch|soul_torch|soul_wall_torch|[a-z_]*_banner|vine|ladder|[a-z_]*_pressure_plate|[a-z_]*_button|[a-z_]*_sapling|[a-z_]*_door|[a-z_]*_fence_gate|[a-z_]*_sign)$/;
// Collides, but nobody should be routed across its top.
const unstandable=/(?:_fence|_wall|_fence_gate|_pane|iron_bars|chain|lantern|water|lava|_bed|flower_pot|^potted_.*|campfire|_leaves|_trapdoor|chest|lightning_rod|azalea|composter|lily_pad)$/;
const light=/^(?:lantern|soul_lantern|torch|wall_torch|campfire|glowstone|shroomlight|sea_lantern|jack_o_lantern)$/;
/** Interior pieces and exterior details that read as decoration, not structure. */
export const decorative=/^(?:lantern|torch|wall_torch|campfire|[a-z_]*_carpet|[a-z_]*_bed|chest|barrel|bookshelf|crafting_table|furnace|smoker|cartography_table|composter|flower_pot|potted_[a-z_]+|[a-z_]*_banner|[a-z_]*_wall_banner|[a-z_]*_trapdoor|[a-z_]*_pressure_plate|moss_block|flowering_azalea|azalea|lily_pad|chain|iron_chain|vine)$/;

export function cellsOf(plan:StudioPlan) {
  const cells=new Map<number,string>();
  for(const b of plan.blocks) cells.set(b.x+128*(b.z+128*b.y),b.state);
  return cells;
}

export function auditPlan(plan:StudioPlan, facts?:Partial<DesignFacts>):Audit {
  const cells=cellsOf(plan);
  const roles=new Map<number,string>();
  for(const b of plan.blocks) roles.set(b.x+128*(b.z+128*b.y),b.role);
  const W=plan.width, D=plan.depth, H=plan.height+2;
  const key=(x:number,y:number,z:number)=>x+128*(z+128*y);
  const at=(x:number,y:number,z:number)=>x<0||z<0||x>=W||z>=D||y<0?'' : cells.get(key(x,y,z))??'';
  const pass=(x:number,y:number,z:number)=>passing.test(name(at(x,y,z)));
  const ladder=(x:number,y:number,z:number)=>name(at(x,y,z))==='ladder';
  const support=(x:number,y:number,z:number)=>{
    if(y<0) return x>=0&&z>=0&&x<W&&z<D;
    const s=at(x,y,z), n=name(s);
    return !passing.test(n)&&!unstandable.test(n);
  };
  const half=(x:number,y:number,z:number)=>{ const s=at(x,y,z); return /_stairs\[/.test(s)&&!s.includes('half=top')||/_slab\[/.test(s)&&s.includes('type=bottom'); };
  const occupiable=(x:number,y:number,z:number)=>x>=0&&z>=0&&x<W&&z<D&&y>=1&&y<H&&pass(x,y,z)&&pass(x,y+1,z)&&(support(x,y-1,z)||ladder(x,y,z));
  // Undirected moves only: level steps, half steps onto stairs or slabs, and ladders.
  const reach=new Set<number>(), queue:number[]=[];
  const visit=(x:number,y:number,z:number)=>{ const k=key(x,y,z); if(!reach.has(k)&&occupiable(x,y,z)) { reach.add(k); queue.push(k); } };
  const entrance=facts?.entrance??[];
  for(const e of entrance) visit(e.x,1,e.z);
  const problems:string[]=[];
  if(entrance.length&&!reach.size) problems.push('The plot entrance is blocked.');
  for(let i=0;i<queue.length;i++) {
    const k=queue[i]!, y=Math.floor(k/16384), z=Math.floor(k/128)%128, x=k%128;
    for(const [dx,dz] of [[1,0],[-1,0],[0,1],[0,-1]] as const) {
      const nx=x+dx, nz=z+dz;
      if(occupiable(nx,y,nz)) visit(nx,y,nz);
      if(occupiable(nx,y+1,nz)&&half(nx,y,nz)&&pass(x,y+2,z)) visit(nx,y+1,nz);
      if(occupiable(nx,y-1,nz)&&half(x,y-1,z)&&pass(nx,y+1,nz)) visit(nx,y-1,nz);
    }
    if((ladder(x,y,z)||ladder(x,y+1,z))&&pass(x,y+2,z)) visit(x,y+1,z);
    if(y>1&&(ladder(x,y-1,z)||ladder(x,y,z))) visit(x,y-1,z);
  }
  const reached=(x:number,y:number,z:number)=>reach.has(key(x,y,z));
  const clear=(x:number,y:number,z:number)=>{ const n=name(at(x,y,z)); return n===''||n.endsWith('carpet')||n.endsWith('_pressure_plate'); };
  const blocked:string[]=[], unreachable:string[]=[];
  // Every door: both sides clear at floor and head height, standing room on each side, reachable from the street.
  let doors=0;
  const sides=(x:number,y:number,z:number,axis:'x'|'z',label:string)=>{
    const [dx,dz]=axis==='z'?[0,1]:[1,0];
    for(const s of [1,-1]) {
      const sx=x+dx*s, sz=z+dz*s;
      const what=[y,y+1].filter(yy=>!clear(sx,yy,sz)).map(yy=>name(at(sx,yy,sz)));
      if(what.length||!support(sx,y-1,sz)) { blocked.push(label+' at '+sx+','+y+','+sz+' ('+(what.join(', ')||'no floor')+')'); return; }
    }
    if(entrance.length&&!(reached(x+dx,y,z+dz)&&reached(x-dx,y,z-dz))) unreachable.push(label);
  };
  for(const [k,s] of cells) {
    if(!/_door\[/.test(s)||!s.includes('half=lower')||name(s).endsWith('trapdoor')) continue;
    const y=Math.floor(k/16384), z=Math.floor(k/128)%128, x=k%128;
    const f=(/facing=(north|south|east|west)/.exec(s)?.[1]??'north') as Dir;
    doors++;
    sides(x,y,z,steps[f][0]?'x':'z','Door '+x+','+y+','+z);
  }
  for(const o of facts?.openings??[]) sides(o.x,o.y,o.z,o.axis,o.label);
  if(blocked.length) problems.push('Blocked: '+blocked.slice(0,3).join('; ')+(blocked.length>3?' and '+(blocked.length-3)+' more':'')+'.');
  if(unreachable.length) problems.push('No walkable path from the plot entrance to '+unreachable.slice(0,3).join(', ')+(unreachable.length>3?' and '+(unreachable.length-3)+' more':'')+'.');
  // A bed counts when both halves rest on a floor under a roof and someone can stand beside it.
  let beds=0, reachableBeds=0;
  for(const [k,s] of cells) {
    if(!s.includes('_bed[')||!s.includes('part=foot')) continue;
    const y=Math.floor(k/16384), z=Math.floor(k/128)%128, x=k%128;
    const f=(/facing=(north|south|east|west)/.exec(s)?.[1]??'north') as Dir;
    const hx=x+steps[f][0], hz=z+steps[f][1];
    if(at(hx,y,hz)!==s.replace('part=foot','part=head')) continue;
    const roofed=(cx:number,cz:number)=>{ for(let yy=y+1;yy<y+24;yy++) if(at(cx,yy,cz)&&!pass(cx,yy,cz)) return true; return false; };
    if(!support(x,y-1,z)&&!/_slab|_stairs/.test(at(x,y-1,z))||!roofed(x,z)||!roofed(hx,hz)) continue;
    beds++;
    const beside=[[x,z],[hx,hz]].flatMap(([cx,cz])=>[[1,0],[-1,0],[0,1],[0,-1]].map(([dx,dz])=>[cx!+dx!,cz!+dz!] as const))
      .filter(([cx,cz])=>!(cx===x&&cz===z)&&!(cx===hx&&cz===hz));
    if(beside.some(([cx,cz])=>entrance.length?reached(cx,y,cz):occupiable(cx,y,cz))) reachableBeds++;
  }
  if(!reachableBeds) problems.push(beds?'No bed has a reachable free cell beside it.':'The design has no bed.');
  // Furnishing per room, from layout facts when available.
  const rooms:RoomScore[]=[];
  for(const r of facts?.rooms??[]) {
    let furnished=0, lights=0, area=0;
    const types=new Set<string>(), floors=new Set<string>();
    for(let x=r.x0;x<=r.x1;x++) for(let z=r.z0;z<=r.z1;z++) {
      if(r.mask&&!r.mask(x,z)) continue;
      area++;
      const floor=name(at(x,r.y-1,z));
      if(floor&&floor!=='ladder'&&floor!=='water') floors.add(floor);
      let used=false;
      for(let y=r.y;y<r.y+r.h;y++) {
        const n=name(at(x,y,z)), role=roles.get(key(x,y,z));
        if(!n||role!=='interior') continue;
        types.add(n);
        if(light.test(n)) lights++;
        if(!n.endsWith('carpet')&&n!=='ladder') used=true;
      }
      if(used) furnished++;
    }
    for(const t of floors) types.add(t);
    area=Math.max(1,area);
    rooms.push({label:r.label,kind:r.kind,area,furnished,density:furnished/area,types:types.size,floors:floors.size,lights,features:r.features,main:r.main});
  }
  // Exterior decoration within three blocks of each building, and a light beside each ground door.
  let decor=0, lightsOut=0, perimeter=0;
  const near=new Set<number>();
  for(const b of facts?.buildings??[]) {
    perimeter+=2*(b.x1-b.x0+b.z1-b.z0+2);
    for(let x=b.x0-3;x<=b.x1+3;x++) for(let z=b.z0-3;z<=b.z1+3;z++) if(x>=0&&z>=0&&x<W&&z<D&&(x<b.x0||x>b.x1||z<b.z0||z>b.z1)) near.add(x+128*z);
  }
  for(const [k,s] of cells) {
    const y=Math.floor(k/16384), c=k%16384;
    if(y<1||!near.has(c)) continue;
    const role=roles.get(k), n=name(s);
    if(role==='interior'||!decorative.test(n)&&!/^(?:poppy|[a-z_]*_tulip|oxeye_daisy|dandelion|allium|cornflower|azure_bluet|blue_orchid)$/.test(n)) continue;
    decor++;
    if(light.test(n)) lightsOut++;
  }
  let doorLights=0, groundDoors=0;
  for(const [k,s] of cells) {
    if(!/_door\[/.test(s)||!s.includes('half=lower')||Math.floor(k/16384)!==1) continue;
    groundDoors++;
    const z=Math.floor(k/128)%128, x=k%128;
    let lit=false;
    for(let dx=-3;dx<=3&&!lit;dx++) for(let dz=-3;dz<=3&&!lit;dz++) for(let y=1;y<=5&&!lit;y++) if(light.test(name(at(x+dx,y,z+dz)))&&roles.get(key(x+dx,y,z+dz))!=='interior') lit=true;
    if(lit) doorLights++;
  }
  return {problems,beds,reachableBeds,doors,doorways:facts?.openings?.length??0,blocked,unreachable,rooms,
    exterior:{decor,lights:lightsOut,perimeter,doorLights,groundDoors}};
}
