import { Kit, leaves, log, id, stairs } from './blocks.ts';

const moss=['moss_block','grass_block','grass_block','grass_block','grass_block','grass_block','podzol'];
const path=['gravel','cobblestone','dirt_path','coarse_dirt','coarse_dirt','andesite','stone_bricks'];
const broadleaf=['oak','oak','azalea','flowering_azalea'];
function tree(k:Kit,x:number,z:number,height:number,evergreen:boolean){
  const {get,set,noise}=k;
  const top=2+height;
  for(let h=2;h<=top;h++) set(x,h,z,log(evergreen?'spruce':'oak'),'site');
  if(evergreen) {
    // Continuous, tapering crown with a top shoot and staggered whorls of branches.
    k.line(x,top-1,z,x,top+2,z,leaves('spruce'),'site');
  }
  for(let y=evergreen?5:top-5;y<=top+2;y++){
    const taper=top+2-y;
    const span=evergreen? Math.min(4.1,taper*.24+(taper%3===0?.88:taper%3===2?.4:-.08))
      : Math.sqrt(Math.max(0,17-(y-top+1)**2));
    for(let dx=-4;dx<=4;dx++) for(let dz=-4;dz<=4;dz++){
      const i=x+dx,p=z+dz;
      if(i<0||i>=53||p<0||p>=43||get(i,y,p)) continue;
      const bump=noise(i,y,p);
      if(evergreen && taper<2) continue;
      if (Math.hypot(dx,dz) <= span + (bump-.48)*(evergreen?.82:1.48))
        set(i,y,p,leaves(evergreen?'spruce':k.style.leaf==='cherry'?'cherry':k.pick(broadleaf,i,y,p)),'site');
    }
  }
}

function planter(k:Kit,x:number,z:number,span:number) {
  const {get,set}=k;
  for(let i=-span;i<=span;i++){
    const p=x+i;
    if(!get(p,2,z)) {
      set(p,2,z,'grass_block','site');
      set(p,3,z,k.flower(p,3,z),'site');
    }
    if(!get(p,2,z-1)) set(p,2,z-1,Math.abs(i)===span?'mossy_stone_bricks':'stone_brick_slab','site');
  }
}

function arbor(k:Kit,x:number,z:number) {
  for(const side of [-1,1]){
    const sx=x+side*3;
    k.set(sx,2,z,'chiseled_stone_bricks','site');
    k.line(sx,3,z,sx,5,z,log('spruce'),'site');
    k.set(sx,6,z,stairs('dark_oak',side<0?'east':'west'),'site');
    k.set(x+2*side,5,z,log('dark_oak','z'),'site');
    k.set(x+2*side,4,z,'lantern[hanging=true]','site');
  }
  k.line(x-2,6,z,x+2,6,z,log('spruce','x'),'site');
  for(let i=-3;i<=3;i++) {
    k.set(x+i,7,z,leaves(k.pick(broadleaf,i,7,z)),'site');
    if(i!==0) k.set(x+i,6,z-1,leaves('flowering_azalea'),'site');
  }
}

function boxwood(k:Kit,x:number,z:number,r:number) {
  for(let i=x-r;i<=x+r;i++) for(let j=z-r;j<=z+r;j++) {
    if(i<0||i>52||j<0||j>42||!['grass_block','moss_block','podzol'].includes(k.get(i,1,j))) continue;
    const h=r+.75-Math.hypot(i-x,j-z)*.82+k.noise(i,1,j);
    for(let y=2;y<=h+1.25;y++) {
      if(k.get(i,y,j)) break;
      k.set(i,y,j,leaves(k.pick(broadleaf,i,y,j)),'site');
    }
  }
}

function approach(k:Kit) {
  const {set}=k;
  for(const side of [-1,1]){
    for(let offset=0;offset<10;offset++) {
      const i=26+side*(5+offset),z=4+Math.round(2*Math.sin(offset/4));
      if(side<0&&offset>=5) continue;
      const post=offset%4===0;
      set(i,2,z,post?'chiseled_stone_bricks':'stone_bricks','site');
      set(i,3,z,post?'stone_brick_wall':'mossy_stone_brick_slab','site');
      if(post) set(i,4,z,'lantern','site');
    }
    const x=26+side*4;
    k.line(x,2,4,x,3,4,'chiseled_stone_bricks','site');
    k.line(x,4,4,x,5,4,'dark_oak_fence','site');
    set(x,6,4,'lantern','site');
    planter(k,26+side*6,8,2);
    planter(k,26+side*11,37,3);
  }
  arbor(k,12,4);
}

function climbingPlants(k:Kit) {
  const {get,set,noise}=k;
  // Foliage grows down along masonry and posts, leaving the torches and glazing exposed.
  for(let x=3;x<50;x++){
    const length=Math.floor(2+noise(x,0,8)*5);
    for(let pass=0;pass<2;pass++) {
      if(noise(x,pass,31)<.59 || (x>=23&&x<=29)) continue;
      const top=pass===0?8:13;
      let z=1;
      while(z<29 && !get(x,top,z))z++;
      if(z===29)continue;
      for(let j=0;j<length&&top-j>1;j++) {
        const y=top-j;
        const base=get(x,y,z);
        if(get(x,y,z-1)||/lantern|glass|door/.test(base))break;
        if(j>1&&j+3>=length) {
          if(base && !/stairs|fence|slab|wall/.test(base)) set(x,y,z-1,'vine[south=true]','site');
          else break;
        } else {
          set(x,y,z-1,leaves(k.pick(broadleaf,x,y,z)),'site');
          if(j===0&&noise(x,j,z)>.77&&!get(x,y,z-2))set(x,y,z-2,leaves('oak'),'site');
        }
      }
    }
  }
}

export function gardens(k:Kit,home?:import('./rooms.ts').Home) {
  if(home) {
    const edge=home.width>>1;
    const wood=['bamboo','warped','crimson'].includes(home.wood)?'oak':home.wood;
    // The garden rests on the surveyed three-deep lawn. Include its threshold
    // in exports, keeping any paid foundation already under the porch.
    k.line(0,1,0,home.width-1,1,2,'grass_block','site');
    for(let x=0;x<home.width;x++)if(!k.get(x,1,3))k.set(x,1,3,'grass_block','site');
    k.line(edge,1,0,edge,1,2,'dirt_path','site');
    for(const side of [-1,1]) {
      const inner=edge===3?2:edge-2;
      for(const [dx,z] of [[inner,1],[edge,0]] as const) {
        const x=edge+dx*side;
        k.set(x,1,z,'grass_block','site');
        k.set(x,2,z,k.flower(x,2,z),'site');
      }
      for(const dx of edge>3?[edge,edge-1]:[edge])
        k.set(edge+dx*side,2,1,leaves(wood),'site');
    }
    return;
  }
  const {set,get,noise}=k;
  for(let x=0;x<53;x++) for(let z=0;z<43;z++) {
    const first=26+Math.sin(z*.48)*.9;
    const lane=Math.min(Math.abs(x-first)-(z<8?2.8:1.4),Math.abs(z-(3+Math.sin(x*.46)))-.55,
      Math.abs(x-(13+Math.cos(z*.64)))-.8,Math.abs(z-36+Math.cos(x*.55))-.92);
    const pool=Math.hypot((x-41)*.7,(z-5)*1.05)+noise(x,1,z)*.7;
    if(pool<3.65) {
      set(x,0,z,pool<2?'clay':'gravel','site');
      set(x,1,z,'water','site');
      if(noise(x,2,z)>.82)set(x,2,z,'lily_pad','site');
    } else if(pool<4.2) set(x,1,z,k.stone(x,1,z),'site');
    else if(lane<noise(x,0,z)*.8-.15&&x<35&&z<15 || lane<.12&&z>33)
      set(x,1,z,k.pick(path,x,1,z),'site');
    else set(x,1,z,k.pick(moss,x,1,z),'site');
  }
  approach(k);
  climbingPlants(k);
  for(const [x,z,r] of [[6,9,2],[10,8,1],[18,9,2],[33,10,2],[35,7,1],[45,12,2],[48,8,1],[44,24,2],
    [4,27,2],[31,34,1],[22,33,2],[6,35,2],[46,34,2],[19,3,1],[31,2,1],[8,3,1]] as const) boxwood(k,x,z,r);
  tree(k,4,32,18,true);
  tree(k,4,13,10,false);
  tree(k,47,30,19,true);
  tree(k,48,17,12,k.brief.theme==='hearth');
  tree(k,17,37,12,true);
  tree(k,36,38,11,false);
  for(let x=0;x<53;x++) for(let z=0;z<43;z++) {
    const base=id(get(x,1,z));
    const f=noise(x,2,z);
    if(!['grass_block','moss_block','podzol'].includes(base)||get(x,2,z)||f<.49)continue;
    if(f>.95&&!get(x,3,z)) {
      const name=k.brief.garden==='rose'?'rose_bush':k.brief.garden==='lavender'?'lilac':'peony';
      set(x,2,z,name+'[half=lower]','site');
      set(x,3,z,name+'[half=upper]','site');
    } else set(x,2,z,f>.78?k.flower(x,2,z):f>.68?'fern':'short_grass','site');
  }
}
