import type { StudioPlan } from './types.ts';
import type { GroundBlock } from './landscape.ts';
import { hash, texture, type Finish } from './textures.ts';
import { opaque, sculpt, type Surface, type V3 } from './sculpt.ts';
import { bearings, connects, steps, type Dir } from './blocks.ts';
import { localTile } from '../localTiles.ts';

type Axis=0|1|2;
type Lamp = {x:number;y:number;z:number;power:number;cold:boolean};
type Cell={id:string;props:Record<string,string>;solid:boolean; bounds?:[V3,V3][]};
const spec=(state:string):Cell=>{
  const [id='',data='']=state.replace(/^minecraft:/,'').replace(/\]$/,'').split('[');
  const props:Record<string,string>=Object.create(null);
  for(const token of data.split(',')){
    const [key,value]=token.split('=');
    if(key && value)props[key]=value;
  }
  if (props.facing && !['up','down',...bearings].includes(props.facing)) throw Error('Invalid block facing');
  const cell:Cell={id,props,solid:opaque(id)};
  // Cache the actual silhouette once per state. A step should shade its tread
  // and adjacent rail, without casting a cube of darkness over the empty half.
  if (/(?:_stairs|_slab|_wall|_fence|_gate|_door|_trapdoor|_bed|chest)$/.test(id)) {
    const bounds:[V3,V3][]=[];
    sculpt(id,props,{box:(lo,hi)=>{bounds.push([lo,hi]);},lamp:()=>{},cross:()=>{}});
    cell.bounds=bounds;
  }
  return cell;
};
const axis:Axis[]=[0,1,2];
const key=(x:number,y:number,z:number)=>x+1+(z+1)*128+(y+1)*16384;
const log=/(_log|_stem|bamboo_block)$/;
const board=/^(dark_oak|oak|pale_oak|poplar|spruce|birch|warped|crimson|acacia|jungle|mangrove|cherry|bamboo)_/;
function finish(id:string,normal:Axis,sign:number,props:Cell['props'],surface?:Surface):Finish {
  if(id==='barrel') {
    const vector=props.facing==='up'||!props.facing?[0,1,0]:props.facing==='down'?[0,-1,0]:undefined;
    const [dx,dz]=steps[props.facing as Dir]??steps.north;
    const end=(vector??[dx,0,dz])[normal];
    return !end?'side':end===sign?'top':'bottom';
  }
  if(id==='azalea'||id==='flowering_azalea'||id.endsWith('_azalea_bush'))return normal===1?'top':'foliage';
  if(surface?.finish)return surface.finish;
  if(id==='grass_block')return normal===1?sign>0?'ground':'bottom':'soil';
  if(id==='dirt_path'||id==='sandstone'||id==='red_sandstone'||id==='quartz_block'||id==='cactus')
    return normal===1?sign>0?'top':'bottom':'side';
  if(id==='bookshelf')return normal===1?'top':'face';
  if(id==='crafting_table'||id==='furnace'||id==='smoker'||id==='blast_furnace'){
    if(normal===1)return id==='smoker' && sign<0?'bottom':'top';
    const [dx,dz]=steps[props.facing as Dir]??steps.north;
    if(sign!==(normal===0?dx:dz))return 'side';
    return id!=='crafting_table' && props.lit==='true'?'lit':'face';
  }
  if(/_(wood|hyphae)$/.test(id))return 'bark';
  if(id!=='mushroom_stem'&&log.test(id))return 'xyz'[normal]===(props.axis??'y')?'end':'bark';
  if(board.test(id))return 'board';
  return 'face';
}

export const stride=14;
/** One indexed mesh, with glazing batched at the end for a translucent pass.
 * Hidden faces are discarded and occlusion is baked at the surviving corners. */
export function mesh(plan:StudioPlan,ground?:GroundBlock[]) {
  if(plan.blocks.length>50000||plan.width>120||plan.depth>120||plan.height>120||!plan.blocks.length)throw Error('Plan exceeds studio bounds');
  const cells=new Map<number,Cell>(),cache=new Map<string,Cell>();
  const lamps:Lamp[]=[], lampsNear=new Map<number,Lamp[]>(), tiles=new Map<string,number>();
  const layers:Uint8ClampedArray[]=[];
  const fallback:string[]=[];
  const simplified=new Set<string>();
  const layer=(id:string,style:Finish)=>{
    const name=id+':'+style;
    let i=tiles.get(name);
    if(i===undefined) {
      if(layers.length>=256) throw Error('Material count exceeds studio limits');
      if(!localTile(id,style)) fallback.push(name);
      i=layers.length;layers.push(texture(id,style));tiles.set(name,i);
    }
    return i;
  };
  const geometry=ground?[...plan.blocks,...ground]:plan.blocks;
  for(let i=0;i<geometry.length;i++){
    const {x,y,z,state}=geometry[i]!;
    if(i<plan.blocks.length && (!Number.isInteger(x)||!Number.isInteger(y)||!Number.isInteger(z)||x<0||y<0||z<0||x>=plan.width||y>=plan.height||z>=plan.depth))throw Error('Placement exceeds plan bounds');
    let cell=cache.get(state);
    if(!cell) {
      cell=spec(state);cache.set(state,cell);
      if (/(?:_bed|_banner|_sign|chest|campfire|torch|lantern|_gate|chain|iron_bars|ladder|barrel|composter|lightning_rod|azalea|rail|flower_pot|^potted_.*)$/.test(cell.id))
        simplified.add(cell.id);
    }
    cells.set(key(x,y,z),cell);
  }
  const bin=(x:number,y:number,z:number)=>key(Math.floor(x/4),Math.floor(y/4),Math.floor(z/4));
  for(const {x,y,z} of plan.blocks) {
    const {id,props}=cells.get(key(x,y,z))!;
    if(!/lantern|torch|campfire|glowstone|shroomlight|glass/.test(id))continue;
    if(lamps.length>=2048)break;
    const lamp=(height:number,cold=false,power=1,dx=0,dz=0)=>{
      const light={x:x+.5+dx,y:y+height,z:z+.5+dz,cold,power};
      for(let i=-4;i<=4;i+=4) for(let j=-4;j<=4;j+=4) for(let k=-4;k<=4;k+=4){
        const index=bin(x+i,y+j,z+k);
        let list=lampsNear.get(index);
        if(!list){list=[];lampsNear.set(index,list);}
        if(list.length<36)list.push(light);
      }
      lamps.push(light);
    };
    sculpt(id,props,{lamp,box:()=>{},cross:()=>{}});
  }
  let count=0, quads=0;
  let vertices=new Float32Array(stride*4*Math.min(120000,Math.max(512,plan.blocks.length*5)));
  let indices=new Uint32Array(vertices.length/stride*1.5);
  const glazing:number[]=[];
  const reserve=(flip:boolean,glass=false)=>{
    if(count===vertices.length){
      if(quads>=320000)throw Error('Plan exceeds studio geometry limits');
      const next=new Float32Array(count*2),more=new Uint32Array(indices.length*2);
      next.set(vertices);more.set(indices);vertices=next;indices=more;
    }
    const v=quads*4,i=glass?glazing.length:quads*6-glazing.length;
    const batch=glass?glazing:indices;
    batch[i]=v;batch[i+1]=v+(flip?2:1);batch[i+2]=v+(flip?1:2);
    batch[i+3]=v;batch[i+4]=v+(flip?3:2);batch[i+5]=v+(flip?2:3);
    quads++;
  };
  const solid=(p:V3)=>{
    const x=Math.floor(p[0]),y=Math.floor(p[1]),z=Math.floor(p[2]);
    const cell=cells.get(key(x,y,z));
    if(!cell||cell.solid||!cell.bounds)return !!cell?.solid;
    const u=p[0]-x,v=p[1]-y,w=p[2]-z;
    for(const [lo,hi] of cell.bounds) {
      if(u>=lo[0]&&u<=hi[0]&&v>=lo[1]&&v<=hi[1]&&w>=lo[2]&&w<=hi[2])return true;
    }
    return false;
  };
  for(const {x,y,z} of geometry){
    const cell=cells.get(key(x,y,z))!;
    const origin:V3=[x,y,z], near=lampsNear.get(bin(x,y,z));
    const variation=.94+.12*hash(x,y,z);
    const vertex=(p:V3,n:V3,u:number,v:number,material:number,ao:number,emission=0,kind=0)=>{
      let warm=0,cold=0;
      if(near) for(const lamp of near) {
        const dx=lamp.x-p[0],dy=lamp.y-p[1],dz=lamp.z-p[2],d=dx*dx+dy*dy+dz*dz;
        if(d>=16)continue;
        const incidence=dx*n[0]+dy*n[1]+dz*n[2];
        if(incidence<-.05)continue;
        const bounce=lamp.power*(.53+.47*Math.min(1,incidence))*(1-d/16)**2/(.72+d);
        if(lamp.cold)cold+=bounce;else warm+=bounce;
      }
      vertices[count++]=p[0];vertices[count++]=p[1];vertices[count++]=p[2];
      vertices[count++]=n[0];vertices[count++]=n[1];vertices[count++]=n[2];
      vertices[count++]=u;vertices[count++]=v;vertices[count++]=material;vertices[count++]=ao;
      vertices[count++]=warm;vertices[count++]=cold;vertices[count++]=emission;vertices[count++]=kind;
    };
    const box=(lo:V3,hi:V3,surface?:Surface)=>{
      const id=surface?.id??cell.id;
      const rise=id.endsWith('_stairs') ? steps[cell.props.facing as Dir] ?? steps.north : undefined;
      for (const d of axis) for (const sign of [-1,1]) {
        const plane=(sign>0?hi:lo)[d], n:V3=[0,0,0];n[d]=sign;
        // Restrict the broad slab face to the exposed tread. Otherwise its
        // four vertices miss the riser's contact shadow halfway along it.
        const tread=rise && d===1 && plane===.5 && (!cell.props.shape||cell.props.shape==='straight');
        if(tread && (sign>0)===(cell.props.half==='top'))continue;
        if(plane===(sign>0?1:0)) {
          const other=cells.get(key(x+n[0],y+n[1],z+n[2]));
          if(other?.solid || (other?.id===id && (id==='water'||id.endsWith('glass'))))continue;
          if(!ground && y===0 && d===1 && sign<0)continue;
          if(!ground && y<2 && d!==1 && (x+n[0]<0||z+n[2]<0||x+n[0]===plan.width||z+n[2]===plan.depth))continue;
        }
        const s:Axis=d===0?2:0, t:Axis=d===1?2:1;
        const style=finish(id,d,sign,cell.props,surface);
        const material=layer(id,style);
        const kind=style==='foliage'||style==='vine'?1:id==='water'?2:style==='glass'?3:id==='gold_block'?4:0;
        reserve((d===2?1:-1)!==sign,kind===3);
        for(const corner of [0,1,3,2]) {
          const du=corner&1?1:-1,dv=corner&2?1:-1;
          const p:V3=[x,y,z];
          p[s]+=(du>0?hi:lo)[s];p[t]+=(dv>0?hi:lo)[t];p[d]+=plane;
          if(tread) {
            if(du===rise[0])p[0]-=du*.5;
            if(dv===rise[1])p[2]-=dv*.5;
          }
          const q:V3=[...p];
          q[d]+=sign*.025;q[s]+=du*.07;q[t]-=dv*.03;
          const side=solid(q)?1:0;
          q[t]+=dv*.1;const diagonal=solid(q)?1:0;
          q[s]-=du*.1;const top=solid(q)?1:0;
          const ambient=(1-.165*(side+top)-.115*diagonal)*variation;
          let u=p[s]-origin[s],v=p[t]-origin[t];
          if((style==='bark' && 'xyz'[s]===cell.props.axis) || (style==='board' && d===1 && rise?.[0]))[u,v]=[v,u];
          vertex(p,n,u,v,material,ambient,surface?.emission,kind);
        }
      }
    };
    const cross=(bottom:number,height:number,width:number,surface:Surface)=>{
      const material=layer(surface.id,surface.finish??'flower');
      for(const side of [-1,1])for(const back of [-1,1]) {
        reserve(back!==1);
        for(const corner of [0,1,3,2]){
          const u=corner&1,v=(corner>>1)&1,xx=(u-.5)*width*.84;
          vertex([x+.5+xx,y+bottom+height*v,z+.5+xx*side],[-side*.65*back,.4,.65*back],
            u,v,material,(.78+.25*v)*variation,surface.emission,1);
        }
      }
    };
    // Astra supplies item names. Vanilla derives connections after placement.
    // Reconstruct those neighbours per block without changing shared properties.
    let props=cell.props;
    if(cell.id==='glass_pane'||cell.id.endsWith('_fence')){
      props={...props};
      for(const dir of bearings) {
        const [dx,dz]=steps[dir];
        const neighbour=cells.get(key(x+dx,y,z+dz));
        if(neighbour && connects(cell.id,dir,neighbour.id))props[dir]='true';
      }
    }
    sculpt(cell.id,props,{box,cross,lamp:()=>{}});
  }
  const solidCount=quads*6-glazing.length;
  indices.set(glazing,solidCount);
  return {vertices:vertices.subarray(0,count),indices:indices.subarray(0,quads*6),solidCount,layers,lamps,
    palette:[...tiles.keys()],quads,assets:{total:layers.length,fallback,simplified:[...simplified].sort()}};
}
