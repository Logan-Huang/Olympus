import type { StudioPlan } from './types.ts';
import type { Finish } from './textures.ts';
import { opaque, sculpt, type Surface, type V3 } from './sculpt.ts';
import { bearings, steps, type Dir } from './blocks.ts';
import { pierced } from './catalog.ts';
import { localTile } from '../localTiles.ts';
import { limits, pack, type Model } from './model.ts';
import { settleModel } from './settle.ts';

type Axis=0|1|2;
type Sign=1|-1;
type Face={axis:Axis;sign:Sign;lo:V3;hi:V3;s:Axis;t:Axis;material:number;kind:number;emission:number;
  swap:boolean;rise:readonly [number,number]|undefined;code:number};
export type Lamp={x:number;y:number;z:number;power:number;cold:boolean};
type Shape={id:string;solid:boolean;cube:boolean;clear:boolean;bounds?:[V3,V3][];faces:Face[];
  crosses:{bottom:number;height:number;width:number;material:number;emission:number}[];
  lamps:{height:number;cold:boolean;power:number;dx:number;dz:number}[]};
export type Material={id:string;finish:Finish};
/** Opaque quads come first, glazing last, both in one interleaved buffer of `stride` bytes per vertex. */
export type Chunk={vertices:ArrayBuffer;quads:number;solid:number;lo:V3;hi:V3};
/** A view into the building. Cells on the hidden side of a plane are not drawn. */
export type Cut={top?:number|undefined;side?:{from:Dir;depth:number}|undefined};
export type Built={chunks:Chunk[];materials:Material[];lamps:Lamp[];quads:number;simplified:string[]};

const axes:Axis[]=[0,1,2];
const signs:Sign[]=[-1,1];
const log=/(_log|_stem|bamboo_block)$/;
const board=/^(dark_oak|oak|pale_oak|poplar|spruce|birch|warped|crimson|acacia|jungle|mangrove|cherry|bamboo)_/;
function finish(id:string,normal:Axis,sign:number,props:Record<string,string>,surface?:Surface):Finish {
  if(id==='barrel') {
    const vector=props.facing==='up'||!props.facing?[0,1,0]:props.facing==='down'?[0,-1,0]:undefined;
    const [dx,dz]=steps[props.facing as Dir]??steps.north;
    const end=(vector??[dx,0,dz])[normal];
    return !end?'side':end===sign?'top':'bottom';
  }
  if(id==='azalea'||id==='flowering_azalea'||id.endsWith('_azalea_bush'))return normal===1?'top':'foliage';
  if(surface?.finish)return surface.finish;
  if(id==='grass_block'||/_nylium$|^mycelium$|^podzol$/.test(id))return normal===1?sign>0?'ground':'bottom':'soil';
  if(/^(?:dirt_path|farmland|quartz_block|cactus|melon|pumpkin|target|jukebox|dried_kelp_block|smithing_table|fletching_table|chiseled_quartz_block)$|^(?:chiseled_|cut_)?(?:red_)?sandstone$/.test(id))
    return normal===1?sign>0?'top':'bottom':'side';
  if(/^(?:carved_pumpkin|jack_o_lantern|loom|beehive|bee_nest|dispenser|dropper|chiseled_bookshelf)$/.test(id)) {
    if(normal===1)return sign>0?'top':'bottom';
    const [dx,dz]=steps[props.facing as Dir]??steps.north;
    return sign===(normal===0?dx:dz)?'front':'side';
  }
  // Pillars show their rings at both ends, whichever way they lie.
  if(/_pillar$|^(?:polished_)?basalt$|^bone_block$|^hay_block$|_froglight$|^deepslate$|^muddy_mangrove_roots$/.test(id))
    return 'xyz'[normal]===(props.axis??'y')?'end':'side';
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
const simplifiedModel=/(?:_bed|_banner|_sign|chest|campfire|torch|lantern|_gate|chain|_bars|ladder|barrel|composter|lightning_rod|azalea|rail|flower_pot|^potted_.*)$/;

/** Bytes per vertex. Positions are 16 bits wide in 1/128 blocks, offset by one block for knobs that stick out. */
export const stride=20;
export const unit=128;
const chunkSize=32;

/** A growing vertex buffer that is reused between chunks. */
class Batch {
  data=new ArrayBuffer(stride*4*4096);
  short=new Uint16Array(this.data);
  byte=new Uint8Array(this.data);
  sign=new Int8Array(this.data);
  count=0;
  corner(x:number,y:number,z:number,n:V3,u:number,v:number,material:number,kind:number,
    ao:number,warm:number,cold:number,emission:number) {
    if((this.count+1)*stride>this.data.byteLength) {
      const next=new ArrayBuffer(this.data.byteLength*2);
      new Uint8Array(next).set(this.byte);
      this.data=next;this.short=new Uint16Array(next);this.byte=new Uint8Array(next);this.sign=new Int8Array(next);
    }
    const b=this.count++*stride,h=b>>1,{short,byte,sign}=this;
    short[h]=Math.round((x+1)*unit);short[h+1]=Math.round((y+1)*unit);short[h+2]=Math.round((z+1)*unit);short[h+3]=material;
    sign[b+8]=n[0]*127;sign[b+9]=n[1]*127;sign[b+10]=n[2]*127;byte[b+11]=kind;
    short[h+6]=Math.round((u+1)*unit);short[h+7]=Math.round((v+1)*unit);
    byte[b+16]=Math.min(255,ao*200);byte[b+17]=Math.min(255,warm*64);byte[b+18]=Math.min(255,cold*64);
    byte[b+19]=Math.min(255,emission*100);
  }
}

/** The readable form of one vertex, for checks and for tools without a GPU. */
export function vertexAt(chunk:Chunk,index:number) {
  const short=new Uint16Array(chunk.vertices),byte=new Uint8Array(chunk.vertices),sign=new Int8Array(chunk.vertices);
  const b=index*stride,h=b>>1;
  return {position:[0,1,2].map(i=>short[h+i]!/unit-1) as V3,normal:[8,9,10].map(i=>sign[b+i]!/127) as V3,
    uv:[short[h+6]!/unit-1,short[h+7]!/unit-1] as [number,number],material:short[h+3]!,kind:byte[b+11]!,ao:byte[b+16]!/200,
    warm:byte[b+17]!/64,cold:byte[b+18]!/64,emission:byte[b+19]!/100};
}

/** The box that a cut leaves visible, in plan coordinates. */
export function kept(cut:Cut,{width,height,depth}:Pick<Model,'width'|'height'|'depth'>):[V3,V3] {
  const d=cut.side?.depth??0,from=cut.side?.from;
  return [[from==='west'?d:0,0,from==='north'?d:0],
    [from==='east'?width-d:width,cut.top??height,from==='south'?depth-d:depth]];
}
/** Whether a cell stays in view. `depth` counts the layers removed from the named side. */
export function shows(cut:Cut,{width,depth}:Pick<Model,'width'|'depth'>,x:number,y:number,z:number) {
  if(cut.top!==undefined&&y>=cut.top) return false;
  if(!cut.side) return true;
  const {from,depth:d}=cut.side;
  return from==='west'?x>=d:from==='east'?x<width-d:from==='north'?z>=d:z<depth-d;
}

/** Turns a grid into vertex buffers, one cube of 32 blocks at a time, so the work can pause in between. */
export class Mesher {
  readonly model:Model;
  readonly materials:Material[]=[];
  readonly simplified=new Set<string>();
  readonly lamps:Lamp[]=[];
  private readonly tiles=new Map<string,number>();
  private readonly codes:Face[]=[];
  private readonly shapes:Shape[]=[];
  private readonly near=new Map<number,Lamp[]>();
  private readonly solidBatch=new Batch();
  private readonly glassBatch=new Batch();
  /** One mask per direction. It holds the evenly lit cube faces that may still be joined. */
  private readonly masks=Array.from({length:6},()=>new Uint16Array(chunkSize**3));
  private readonly layers:number;
  private limit:Cut|undefined;
  private quads=0;
  /** 0 empty, 1 hides its neighbours, 2 anything smaller. One empty cell surrounds the grid. */
  private readonly dense:Uint8Array;
  private readonly strides:V3;

  constructor(model:Model,layers=256) {
    this.model=settleModel(model);this.layers=layers;
    for(const state of this.model.palette) this.shapes.push(this.shape(state));
    const {width,height,depth,cells}=this.model;
    this.strides=[1,(width+2)*(depth+2),width+2];
    this.dense=new Uint8Array((width+2)*(height+2)*(depth+2));
    for(let y=0,i=0;y<height;y++)for(let z=0;z<depth;z++)for(let x=0;x<width;x++,i++)
      if(cells[i]) this.dense[this.place(x,y,z)]=this.shapes[cells[i]!-1]!.solid?1:2;
    this.light();
  }
  private place(x:number,y:number,z:number) { return x+1+(z+1)*this.strides[2]+(y+1)*this.strides[1]; }

  private layer(id:string,style:Finish) {
    const name=id+':'+style;
    let i=this.tiles.get(name);
    if(i===undefined) {
      // Every graphics card offers 256 layers, most offer 2,048. Past the limit repeat a material of the same finish.
      if(this.materials.length>=this.layers) return Math.max(0,this.materials.findLastIndex(m=>m.finish===style));
      i=this.materials.length;this.materials.push({id,finish:style});this.tiles.set(name,i);
    }
    return i;
  }

  /** Every state is sculpted once. Cells only move the finished faces into place. */
  private shape(state:string):Shape {
    const [id='',data='']=state.replace(/^minecraft:/,'').replace(/\]$/,'').split('[');
    const props:Record<string,string>=Object.create(null);
    for(const token of data.split(',')){
      const [key,value]=token.split('=');
      if(key && value)props[key]=value;
    }
    if(props.facing && !['up','down',...bearings].includes(props.facing)) throw Error('Invalid block facing');
    if(simplifiedModel.test(id)) this.simplified.add(id);
    const shape:Shape={id,solid:opaque(id),cube:false,clear:id==='water'||pierced(id),faces:[],crosses:[],lamps:[]};
    const bounds:[V3,V3][]=[];
    const box=(lo:V3,hi:V3,surface?:Surface)=>{
      bounds.push([lo,hi]);
      const from=surface?.id??id;
      const rise=from.endsWith('_stairs')?steps[props.facing as Dir]??steps.north:undefined;
      for(const axis of axes)for(const sign of signs) {
        const plane=(sign>0?hi:lo)[axis];
        // Restrict the broad slab face to the exposed tread. Otherwise its
        // four vertices miss the riser's contact shadow halfway along it.
        const tread=rise && axis===1 && plane===.5 && (!props.shape||props.shape==='straight');
        if(tread && (sign>0)===(props.half==='top'))continue;
        const s:Axis=axis===0?2:0,t:Axis=axis===1?2:1;
        const style=finish(from,axis,sign,props,surface);
        const kind=style==='foliage'||style==='vine'?1:from==='water'?2:style==='glass'?3:from==='gold_block'?4:0;
        const swap=(style==='bark'||style==='side') && 'xyz'[s]===props.axis || style==='board' && axis===1 && !!rise?.[0];
        shape.faces.push({axis,sign,lo,hi,s,t,material:this.layer(from,style),kind,emission:surface?.emission??0,
          swap,rise:tread?rise:undefined,code:0});
      }
    };
    sculpt(id,props,{box,
      lamp:(height,cold=false,power=1,dx=0,dz=0)=>{shape.lamps.push({height,cold,power,dx,dz});},
      cross:(bottom,height,width,surface)=>{shape.crosses.push({bottom,height,width,
        material:this.layer(surface.id,surface.finish??'flower'),emission:surface.emission??0});}});
    const only=bounds.length===1&&!shape.crosses.length?bounds[0]:undefined;
    const full=!!only&&only[0].every(v=>v===0)&&only[1].every(v=>v===1);
    // A double slab fills its cell like any other block.
    if(full&&id.endsWith('_slab')) shape.solid=true;
    shape.cube=shape.solid&&full;
    // The actual silhouette. A step should shade its tread and adjacent rail,
    // without casting a cube of darkness over the empty half.
    if(!shape.solid&&/(?:_stairs|_slab|_wall|_fence|_gate|_door|_trapdoor|_bed|chest)$/.test(id)) shape.bounds=bounds;
    if(shape.cube) for(const face of shape.faces) {
      // Neighbouring cells with the same code may form one large quad.
      let code=this.codes.findIndex(f=>f.axis===face.axis&&f.sign===face.sign&&f.material===face.material
        &&f.kind===face.kind&&f.swap===face.swap&&f.emission===face.emission);
      if(code<0) code=this.codes.push(face)-1;
      face.code=code+1;
    }
    return shape;
  }

  private at(x:number,y:number,z:number):Shape|undefined {
    const {width,height,depth,cells}=this.model;
    if(x<0||y<0||z<0||x>=width||y>=height||z>=depth) return;
    if(this.limit&&!shows(this.limit,this.model,x,y,z)) return;
    const index=cells[x+width*(z+depth*y)]!;
    return index?this.shapes[index-1]:undefined;
  }
  /** Lamps are listed per cube of four blocks. The offsets keep the neighbours of the first cube apart. */
  private bin(x:number,y:number,z:number) { return (x>>2)+1+((z>>2)+1)*128+((y>>2)+1)*16384; }

  private light() {
    const {width,depth,cells,lift}=this.model;
    if(!this.shapes.some(s=>s.lamps.length)) return;
    // At most 8,192 lights. Later ones keep their bright faces and lose only the glow around them.
    for(let i=0;i<cells.length&&this.lamps.length<8192;i++) {
      const shape=cells[i]?this.shapes[cells[i]!-1]!:undefined;
      if(!shape?.lamps.length) continue;
      const x=i%width,z=Math.floor(i/width)%depth,y=Math.floor(i/(width*depth));
      for(const {height,cold,power,dx,dz} of shape.lamps) {
        const light={x:x+.5+dx,y:y+height+lift,z:z+.5+dz,cold,power};
        for(let a=-4;a<=4;a+=4)for(let b=-4;b<=4;b+=4)for(let c=-4;c<=4;c+=4){
          const key=this.bin(x+a,y+b,z+c);
          let list=this.near.get(key);
          if(!list){list=[];this.near.set(key,list);}
          if(list.length<36)list.push(light);
        }
        this.lamps.push(light);
      }
    }
  }

  private solid(px:number,py:number,pz:number) {
    const x=Math.floor(px),y=Math.floor(py),z=Math.floor(pz);
    const cell=this.at(x,y,z);
    if(!cell||cell.solid||!cell.bounds)return !!cell?.solid;
    const u=px-x,v=py-y,w=pz-z;
    for(const [lo,hi] of cell.bounds)
      if(u>=lo[0]&&u<=hi[0]&&v>=lo[1]&&v<=hi[1]&&w>=lo[2]&&w<=hi[2])return true;
    return false;
  }

  /** Lamp light at one point. `y` is in plan coordinates, lamps already carry the lift. */
  private glow(near:Lamp[]|undefined,x:number,y:number,z:number,n:V3) {
    this.warm=this.cold=0;
    if(!near) return;
    const Y=y+this.model.lift;
    for(const lamp of near) {
      const dx=lamp.x-x,dy=lamp.y-Y,dz=lamp.z-z,d=dx*dx+dy*dy+dz*dz;
      if(d>=16)continue;
      const incidence=dx*n[0]+dy*n[1]+dz*n[2];
      if(incidence<-.05)continue;
      const bounce=lamp.power*(.53+.47*Math.min(1,incidence))*(1-d/16)**2/(.72+d);
      if(lamp.cold)this.cold+=bounce;else this.warm+=bounce;
    }
  }
  private warm=0;
  private cold=0;
  private readonly lit=[0,0,0,0,0,0,0,0];

  private readonly p:V3=[0,0,0];
  private readonly q:V3=[0,0,0];
  private readonly shade=[0,0,0,0];
  private readonly normals:V3[]=axes.flatMap(a=>signs.map(s=>{const n:V3=[0,0,0];n[a]=s;return n;}));

  private corner(face:Face,x:number,y:number,z:number,du:number,dv:number) {
    const {p}=this,{axis:d,s,t,sign,lo,hi,rise}=face;
    p[0]=x;p[1]=y;p[2]=z;
    p[s]+=(du>0?hi:lo)[s];p[t]+=(dv>0?hi:lo)[t];p[d]+=(sign>0?hi:lo)[d];
    if(rise) {
      if(du===rise[0])p[0]-=du*.5;
      if(dv===rise[1])p[2]-=dv*.5;
    }
  }

  /** The contact shadow at the four corners. True if the whole face is evenly lit. */
  private occlusion(face:Face,x:number,y:number,z:number,cube:boolean) {
    const {p,q,shade}=this,{axis:d,s,t,sign}=face;
    if(cube&&!this.limit) {
      // Most outer faces look into open air. Eight empty cells around the one in front settle it at once.
      const {dense,strides}=this,at=this.place(x,y,z)+sign*strides[d],a=strides[s],b=strides[t];
      if(!(dense[at-a]!|dense[at+a]!|dense[at-b]!|dense[at+b]!|dense[at-a-b]!|dense[at-a+b]!|dense[at+a-b]!|dense[at+a+b]!)) {
        shade[0]=shade[1]=shade[2]=shade[3]=1;
        return true;
      }
    }
    let even=true;
    for(let corner=0;corner<4;corner++) {
      const du=corner&1?1:-1,dv=corner&2?1:-1;
      this.corner(face,x,y,z,du,dv);
      q[0]=p[0];q[1]=p[1];q[2]=p[2];
      q[d]+=sign*.025;q[s]+=du*.07;q[t]-=dv*.03;
      const side=this.solid(q[0],q[1],q[2])?1:0;
      q[t]+=dv*.1;const diagonal=this.solid(q[0],q[1],q[2])?1:0;
      q[s]-=du*.1;const top=this.solid(q[0],q[1],q[2])?1:0;
      shade[corner]=1-.165*(side+top)-.115*diagonal;
      if(shade[corner]!==1) even=false;
    }
    return even;
  }

  /** The corner to emit at place `i`. Reversed rings let all quads share one index pattern. */
  private ring(i:number,flip:boolean) {
    const slot=flip?(4-i)&3:i;
    return slot===2?3:slot===3?2:slot;
  }

  /** Lamp light at the four corners. True if none reaches the face. */
  private dark(face:Face,x:number,y:number,z:number,near:Lamp[]|undefined) {
    const {p,lit}=this,n=this.normals[face.axis*2+(face.sign>0?1:0)]!;
    let dark=true;
    for(let corner=0;corner<4;corner++) {
      if(near)this.corner(face,x,y,z,corner&1?1:-1,corner&2?1:-1);
      this.glow(near,p[0],p[1],p[2],n);
      lit[corner]=this.warm;lit[corner+4]=this.cold;
      if(this.warm+this.cold>.012) dark=false;
    }
    return dark;
  }

  private quad(face:Face,x:number,y:number,z:number) {
    const {p,shade,lit}=this,{axis:d,s,t,sign}=face;
    const batch=face.kind===3?this.glassBatch:this.solidBatch,n=this.normals[d*2+(sign>0?1:0)]!;
    for(let i=0;i<4;i++) {
      const corner=this.ring(i,(d===2?1:-1)!==sign);
      this.corner(face,x,y,z,corner&1?1:-1,corner&2?1:-1);
      const u=p[s]-(s===0?x:z),v=p[t]-(t===1?y:z);
      batch.corner(p[0],p[1]+this.model.lift,p[2],n,face.swap?v:u,face.swap?u:v,face.material,face.kind,
        shade[corner]!,lit[corner]!,lit[corner+4]!,face.emission);
    }
  }

  /** Emit one cell. With `only`, just the faces of that direction which a cut has laid open. */
  private cell(shape:Shape,x:number,y:number,z:number,only?:{axis:Axis;sign:Sign}) {
    const {width,depth,lift}=this.model,near=this.near.get(this.bin(x,y,z));
    for(const face of shape.faces) {
      const {axis:d,sign}=face;
      if(only&&(d!==only.axis||sign!==only.sign)) continue;
      const flush=(sign>0?face.hi:face.lo)[d]===(sign>0?1:0);
      if(only&&!flush) continue;
      if(flush) {
        const nx=x+(d===0?sign:0),ny=y+(d===1?sign:0),nz=z+(d===2?sign:0);
        // Buried faces are the common case, so look into the small table first.
        if(!this.limit&&this.dense[this.place(nx,ny,nz)]===1)continue;
        const other=this.limit||shape.clear?this.at(nx,ny,nz):undefined;
        if(other?.solid||shape.clear&&other?.id===shape.id)continue;
        if(y===0&&d===1&&sign<0)continue;
        if(y+lift<2&&d!==1&&(nx<0||nz<0||nx===width||nz===depth))continue;
      }
      const even=this.occlusion(face,x,y,z,shape.cube),dark=this.dark(face,x,y,z,near);
      if(!only&&face.code&&even&&dark) {
        const i=x%chunkSize+chunkSize*(z%chunkSize+chunkSize*(y%chunkSize));
        this.masks[d*2+(sign>0?1:0)]![i]=face.code;
      } else this.quad(face,x,y,z);
    }
    if(only) return;
    for(const {bottom,height,width:span,material,emission} of shape.crosses) for(const side of signs)for(const back of signs) {
      const n:V3=[-side*.65*back,.4,.65*back];
      for(let i=0;i<4;i++) {
        const corner=this.ring(i,back!==1),u=corner&1,v=(corner>>1)&1,xx=(u-.5)*span*.84;
        const px=x+.5+xx,py=y+bottom+height*v,pz=z+.5+xx*side;
        this.glow(near,px,py,pz,n);
        this.solidBatch.corner(px,py+lift,pz,n,u,v,material,1,.78+.25*v,this.warm,this.cold,emission);
      }
    }
  }

  /** Join evenly lit neighbours of one material into large quads. The texture repeats per block. */
  private merge(x0:number,y0:number,z0:number) {
    const N=chunkSize,step=[1,N*N,N] as const,origin=[x0,y0,z0] as const,{p}=this,seam=1/unit;
    for(const [slot,mask] of this.masks.entries()) {
      const d=(slot>>1) as Axis,s:Axis=d===0?2:0,t:Axis=d===1?2:1,sign:Sign=slot&1?1:-1;
      for(let k=0;k<N;k++)for(let j=0;j<N;j++)for(let i=0;i<N;) {
        const at=k*step[d]+j*step[t]+i*step[s],code=mask[at]!;
        if(!code){i++;continue;}
        let w=1,h=1;
        while(i+w<N&&mask[at+w*step[s]]===code)w++;
        grow:for(;j+h<N;h++)for(let a=0;a<w;a++)if(mask[at+a*step[s]+h*step[t]]!==code)break grow;
        for(let b=0;b<h;b++)for(let a=0;a<w;a++)mask[at+a*step[s]+b*step[t]]=0;
        const {material,kind,swap,emission}=this.codes[code-1]!;
        for(let c=0;c<4;c++) {
          const corner=this.ring(c,(d===2?1:-1)!==sign);
          // Overlap by one unit. Large quads next to small ones otherwise leave pinholes between their corners.
          const u=corner&1?w+seam:-seam,v=corner&2?h+seam:-seam;
          p[d]=origin[d]+k+(sign>0?1:0);p[s]=origin[s]+i+u;p[t]=origin[t]+j+v;
          this.solidBatch.corner(p[0],p[1]+this.model.lift,p[2],this.normals[slot]!,swap?v:u,swap?u:v,material,kind,1,0,0,emission);
        }
        i+=w;
      }
    }
  }

  private take(lo:V3,hi:V3):Chunk|undefined {
    const {solidBatch:a,glassBatch:b}=this,total=a.count+b.count;
    if(!total) return;
    const vertices=new ArrayBuffer(total*stride),bytes=new Uint8Array(vertices);
    bytes.set(a.byte.subarray(0,a.count*stride));
    bytes.set(b.byte.subarray(0,b.count*stride),a.count*stride);
    const chunk={vertices,quads:total/4,solid:a.count/4,lo,hi};
    a.count=b.count=0;
    return chunk;
  }

  get steps() {
    const {width,height,depth}=this.model;
    return Math.ceil(width/chunkSize)*Math.ceil(depth/chunkSize)*Math.ceil(height/chunkSize);
  }
  step(index:number):Chunk|undefined {
    const {width,height,depth,cells,lift}=this.model,N=chunkSize;
    const across=Math.ceil(width/N),back=Math.ceil(depth/N);
    const x0=index%across*N,z0=Math.floor(index/across)%back*N,y0=Math.floor(index/(across*back))*N;
    const x1=Math.min(width,x0+N),y1=Math.min(height,y0+N),z1=Math.min(depth,z0+N);
    for(let y=y0;y<y1;y++)for(let z=z0;z<z1;z++)for(let x=x0;x<x1;x++) {
      const id=cells[x+width*(z+depth*y)]!;
      if(id) this.cell(this.shapes[id-1]!,x,y,z);
    }
    this.merge(x0,y0,z0);
    const chunk=this.take([x0-.1,y0+lift-.1,z0-.1],[x1+.1,y1+lift+.1,z1+.1]);
    this.quads+=chunk?.quads??0;
    if(this.quads>limits.quads) throw Error('Plan exceeds studio geometry limits');
    return chunk;
  }

  /** The faces that a cut opens. The closed building leaves them out because a block covers them. */
  cap(cut:Cut):Chunk|undefined {
    const {width,height,depth,cells,lift}=this.model,size=[width,height,depth] as const;
    const open=(axis:Axis,layer:number,sign:Sign)=>{
      if(layer<0||layer>=size[axis]||layer+sign<0||layer+sign>=size[axis]) return;
      const s:Axis=axis===0?2:0,t:Axis=axis===1?2:1,at:V3=[0,0,0];
      at[axis]=layer;
      for(let j=0;j<size[t];j++)for(let i=0;i<size[s];i++) {
        at[s]=i;at[t]=j;
        const [x,y,z]=at,id=cells[x+width*(z+depth*y)]!;
        if(!id||!shows(cut,this.model,x,y,z)) continue;
        const shape=this.shapes[id-1]!;
        this.limit=undefined;
        const beyond=this.at(x+(axis===0?sign:0),y+(axis===1?sign:0),z+(axis===2?sign:0));
        this.limit=cut;
        if(beyond?.solid||shape.clear&&beyond?.id===shape.id) this.cell(shape,x,y,z,{axis,sign});
      }
    };
    try {
      if(cut.top!==undefined) open(1,cut.top-1,1);
      if(cut.side) {
        const {from,depth:d}=cut.side;
        if(from==='west') open(0,d,-1);
        else if(from==='east') open(0,width-1-d,1);
        else if(from==='north') open(2,d,-1);
        else open(2,depth-1-d,1);
      }
    } finally { this.limit=undefined; }
    return this.take([0,lift,0],[width,height+lift,depth]);
  }
}

/** All of it at once and without a worker, for tests and tools. */
export function mesh(plan:StudioPlan,lift=0):Built {
  const mesher=new Mesher(pack(plan,lift)),chunks:Chunk[]=[];
  for(let i=0;i<mesher.steps;i++) {
    const chunk=mesher.step(i);
    if(chunk) chunks.push(chunk);
  }
  return {chunks,materials:mesher.materials,lamps:mesher.lamps,quads:chunks.reduce((n,c)=>n+c.quads,0),
    simplified:[...mesher.simplified].sort()};
}
/** Which surfaces come from the installed client. Its tiles live in the window, not in the worker. */
export function assetsOf({materials,simplified}:Pick<Built,'materials'|'simplified'>) {
  return {total:materials.length,fallback:materials.filter(m=>!localTile(m.id,m.finish)).map(m=>m.id+':'+m.finish),simplified};
}
