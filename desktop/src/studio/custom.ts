import { bearings, connects, steps } from './blocks.ts';
import { styleOf, timber } from './survival.ts';
import type { StudioBlock, StudioBrief, StudioPlan } from './types.ts';

type Cell = {x:number;y:number;z:number;state:string;role:string};
const key=(x:number,y:number,z:number)=>x+64*(z+64*y);

// Projects and the local .schem export derive connections and implicit halves identically.
export function customScene(name:string,cells:Cell[],roof=true):StudioPlan {
  const grid=new Map(cells.map(p=>[key(p.x,p.y,p.z),p.state]));
  let width=0,depth=0,height=0;
  const blocks:StudioBlock[]=[];
  for(const p of cells) {
    const {x,y,z}=p;
    if(!roof && p.role==='roof')continue;
    width=Math.max(width,x+1);depth=Math.max(depth,z+1);height=Math.max(height,y+1);
    const role=p.role==='floor'?'foundation':p.role==='furniture'?'interior':
      p.role==='roof'||p.role==='detail'?p.role:'wall';
    let state=p.state;
    if(state==='glass_pane'||state.endsWith('_fence')) {
      state+='['+bearings.map(dir=>{
        const [dx,dz]=steps[dir],nx=x+dx,nz=z+dz;
        return dir+'='+(nx>=0 && nx<64 && nz>=0 && nz<64 && connects(p.state,dir,grid.get(key(nx,y,nz))??''));
      }).join(',')+']';
    }
    blocks.push({x,y,z,role,state});
    if(state.includes('_door[') && state.includes('half=lower') && !grid.has(key(x,y+1,z))) {
      height=Math.max(height,y+2);
      blocks.push({x,y:y+1,z,role,state:state.replace('half=lower','half=upper')});
    }
    if(state.includes('_bed[') && state.includes('part=foot')) {
      const facing=bearings.find(dir=>state.includes('facing='+dir));
      if (!facing) continue;
      const [dx,dz]=steps[facing], hx=x+dx, hz=z+dz;
      if (hx<0 || hz<0 || hx>=64 || hz>=64 || grid.has(key(hx,y,hz))) continue;
      width=Math.max(width,hx+1);depth=Math.max(depth,hz+1);
      blocks.push({x:hx,y,z:hz,role,state:state.replace('part=foot','part=head')});
    }
  }
  return {name,width,depth,height,blocks};
}

// Same paid cells as CustomHouse.java. Repeated trusses keep a long hall in scale,
// while independent X/Z dimensions preserve the exact boundary of a saved plot.
export function customHouse(brief:StudioBrief,w:number,d:number,wood:string=timber(brief)):StudioPlan {
  if(![w,d].every(n=>Number.isInteger(n)&&n>=7&&n<=64))throw new RangeError('Each side must be 7–64 blocks');
  const cells:Cell[]=[];
  const add=(x:number,y:number,z:number,state:string,role:string)=>cells.push({x,y,z,state,role});
  const west=brief.tower==='left', mid=w>>1, end=d-1;
  const board=wood+'_planks',log=wood+(['crimson','warped'].includes(wood)?'_stem':wood==='bamboo'?'_block':'_log');
  const panel=brief.finish?.panel && brief.finish.panel!=='mixed'?brief.finish.panel:'stone_bricks';
  const tile=brief.finish?.tile && brief.finish.tile!=='mixed'?brief.finish.tile:'cobblestone';
  const cut=tile==='quartz_block'?'quartz':tile==='purpur_block'?'purpur':tile.replace(/(brick|tile)s$/,'$1');
  const spacing=brief.theme==='tide'?5:brief.theme==='briar'?3:4;
  for(let z=0;z<d;z++)for(let x=0;x<w;x++) {
    const rim=Math.min(x,w-1-x,z,end-z);
    const portico=z===0 && Math.abs(x-mid)<=1;
    const inlay=w>=12&&z>1&&(Math.abs(x-mid)===1||x===mid&&z%6===0);
    add(x,0,z,inlay||rim===0&&!portico||rim===1&&z>1&&x!==mid&&d>9?panel:board,'floor');
    const edge=Math.min(x,w-1-x);
    if(z===0) {
      if(x===1) { /* step onto the ladder plinth */ }
      else if(Math.abs(x-mid)===2) {
        for(let y=1;y<=3;y++)add(x,y,z,y===1?panel:log,'detail');
      } else if(Math.abs(x-mid)>2) {
        add(x,1,z,edge===0?panel:wood+'_fence','detail');
        if(x===0)for(let y=2;y<=4;y++)add(x,y,z,'ladder[facing=north]','detail');
        else if(edge===0)add(x,2,z,'torch','detail');
      }
    } else if(z===1||z===end||edge===0) {
      const post=(z===1||z===end)?edge%spacing===0:Math.min(z-1,end-z)%spacing===0;
      for(let y=1;y<=3;y++) {
        if(z===1&&x===mid&&y<=2) {
          if(y===1)add(x,y,z,wood+'_door[facing=south,half=lower,hinge=left]','door');
        } else if(z===1&&x===mid)add(x,y,z,board,'wall');
        else add(x,y,z,post?log:y===1?panel:y===2||brief.theme==='tide'?'glass':board,'wall');
      }
    }
    if(x||z)add(x,4,z,rim===0?panel:board,'roof');
  }
  // The service wall, paired seats and lamps are paid placements, even in a narrow house.
  const side=(n:number)=>west?w-1-n:n;
  const furniture=(x:number,z:number,item:string,y=1)=>add(side(x),y,z,item,'furniture');
  furniture(1,end-1,'crafting_table'); furniture(2,end-1,'furnace');
  furniture(w-2,end-1,'chest'); furniture(w-3,end-1,'barrel');
  for(let z=2;z<end-2;z+=6) {
    for(const x of [1,w-2]) { furniture(x,z,board); furniture(x,z,'torch',2); }
    if(z+2<end-1) {
      furniture(1,z+1,wood+'_stairs[facing='+(west?'east':'west')+',half=bottom]');
      furniture(1,z+2,wood+'_stairs[facing='+(west?'east':'west')+',half=bottom]');
      furniture(w-2,z+1,'chest');
    }
    if(d>=10&&w>=9&&z+3<end-1) {
      furniture(2,z+3,'white_bed[facing='+(west?'east':'west')+',part=foot]');
      if(z+4<end-1) {
        furniture(1,z+4,board); furniture(2,z+4,log);
        furniture(1,z+4,wood+'_slab[type=bottom]',2);
        furniture(w-2,z+4,'barrel'); furniture(w-3,z+4,'crafting_table');
      }
    }
    for(let inset=4;inset<=Math.floor(w/2)-2;inset+=6) {
      for(const x of [inset,w-1-inset]) {
        if(Math.abs(side(x)-mid)<2)continue;
        furniture(x,z,log); furniture(x,z,'torch',2);
        if(z+2>=end-1)continue;
        const dining=Math.abs(side(x)-mid)>=3&&(x===inset||z%12===2);
        for(let dz=1;dz<=2;dz++) {
          furniture(x,z+dz,wood+'_slab[type=bottom]');
          if(dining) {
            furniture(x-1,z+dz,wood+'_stairs[facing='+(west?'east':'west')+',half=bottom]');
            furniture(x+1,z+dz,wood+'_stairs[facing='+(west?'west':'east')+',half=bottom]');
          }
        }
        if(!dining&&z+4<end-1) {
          furniture(x,z+3,'barrel'); furniture(x,z+4,log);
          furniture(x,z+4,wood+'_slab[type=bottom]',2);
        }
      }
    }
  }
  const count=Math.max(1,Math.floor((w+4)/9));
  for(let i=0;i<count;i++) {
    const a=Math.floor(i*w/count),b=Math.floor((i+1)*w/count)-1;
    for(let x=a;x<=b;x++) {
      const rise=Math.min(x-a,b-x), cap=rise===Math.floor((b-a)/2);
      for(let z=0;z<d;z++) {
        if(x===0&&z<=1)continue; // Ladder well and landing
        for(let h=0;h<rise;h++) {
          const gable=z===0||z===end;
          add(x,5+h,z,gable&&cap&&h===1&&brief.facade!=='timber'?'glass':
            gable&&(h===0||cap)?panel:board,'roof');
        }
        const top=rise===0||z===2||(x===1&&z===0)?tile:cut+(cap?'_slab[type=bottom]':'_stairs[facing='+(x-a<b-x?'east':'west')+',half=bottom]');
        add(x,5+rise,z,top,'roof');
      }
    }
  }
  const style=styleOf(brief);
  return customScene(style[0]!.toUpperCase()+style.slice(1)+' house',cells);
}
