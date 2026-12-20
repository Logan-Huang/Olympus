import { Kit, type Dir, flip, steps, log, stairs, shutter, leaves } from './blocks.ts';

const frame = log('dark_oak'), lintel=log('stripped_spruce','x');
const lamp='lantern[hanging=true]';
const slab=(wood:string)=>wood+'_slab[type=top]';
const support='dark_oak_fence';
const face=(n:number,d:Dir)=>[n*steps[d][0],n*steps[d][1]] as const;

function windowBay(k:Kit,x:number,y:number,z:number,dir:Dir,tall=3,flower=true) {
  const [dx,dz]=face(1,dir);
  const sx=-dz, sz=dx;
  for(let h=0;h<tall;h++){
    k.set(x,y+h,z,h===1?'yellow_stained_glass':'orange_stained_glass','wall');
    k.set(x-dx,y+h,z-dz,h===1?'shroomlight':'honeycomb_block','interior');
    for(const s of [-1,1]) k.set(x+dx+s*sx,y+h,z+dz+s*sz,shutter(h===1?'dark_oak':'spruce',dir));
  }
  k.set(x+dx,y+tall,z+dz,stairs('dark_oak',flip[dir],true));
  k.set(x+dx,y-1,z+dz,slab('spruce'));
  if(flower) {
    k.set(x+dx,y-1,z+dz,'grass_block');
    k.set(x+dx*2,y-1,z+dz*2,shutter('spruce',dir));
    k.set(x+dx,y,z+dz,k.flower(x,y,z));
    for(const s of [-1,1]) k.set(x+dx+s*sx,y-1,z+dz+s*sz,leaves(s===1?'flowering_azalea':'oak'));
  }
}

function hall(k:Kit,x0:number,x1:number,z0:number,z1:number,top:number) {
  for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++){
    const edge=x===x0||x===x1||z===z0||z===z1;
    const corner=(x===x0||x===x1)&&(z===z0||z===z1);
    const upright=corner || ((z===z0||z===z1)?(x-x0)%4===0:(z-z0)%4===0);
    for(let y=2;y<=top;y++) {
      if(y<4) k.set(x,y,z,edge?k.stone(x,y,z):'spruce_planks','foundation');
      else if(edge) {
        const tie=y===8||y===top||y===top-1;
        const block=upright?frame:tie?log('dark_oak',x===x0||x===x1?'z':'x'):
          y<=5?k.stone(x,y,z):k.plaster(x,y,z);
        k.set(x,y,z,block,'wall');
      } else if(y===9||y===top) k.set(x,y,z,(x+z)%7===0?'oak_planks':'spruce_planks','interior');
      else k.set(x,y,z,'');
    }
  }
  for(const dir of ['north','east','south','west'] as const) {
    const side=dir==='north'||dir==='south';
    const length=side?x1-x0:z1-z0;
    for(let i=2;i<length-1;i+=4) {
      const x=side?x0+i:dir==='west'?x0:x1;
      const z=side?dir==='north'?z0:z1:z0+i;
      windowBay(k,x,5,z,dir,3,false);
      windowBay(k,x,10,z,dir,3,true);
    }
    for(let i=0;i<=length;i+=4) {
      const [dx,dz]=face(1,dir);
      const x=(side?x0+i:dir==='west'?x0:x1)+dx;
      const z=(side?dir==='north'?z0:z1:z0+i)+dz;
      k.set(x,3,z,'chiseled_stone_bricks');
      k.set(x,4,z,'stone_brick_wall');
      k.set(x,5,z,'stone_brick_wall');
      k.set(x,6,z,'polished_andesite_slab');
      k.set(x,8,z,log('spruce',side?'z':'x'));
      k.set(x,9,z,stairs('dark_oak',flip[dir],true));
      k.set(x,top-1,z,stairs('dark_oak',flip[dir],true));
    }
  }
}

// A steep bell curve, with a toothed stone verge, timber lining, and a raised cap.
function pitched(k:Kit,c:number,start:number,end:number,r:number,eave:number,across=false,steep=1) {
  const {style}=k;
  const height=(d:number)=>Math.floor(d*steep)+Math.max(0,d-(r-3));
  const peak=eave+height(r);
  for(let s=start-2;s<=end+2;s++) for(let u=-r;u<=r;u++) {
    const x=across?s:c+u,z=across?c+u:s;
    const d=r-Math.abs(u),y=eave+height(d);
    const verge=s===start-2||s===end+2;
    const outward=across ? (u>0?'north':'south') : (u>0?'west':'east');
    const low=eave+height(Math.max(0,d-1));
    const gable=s===start||s===end;
    if(gable&&d>=1) for(let h=eave;h<y;h++) {
      const timber=u===0||h===eave||h===eave+4||Math.abs(u)===3||h===y-1;
      k.set(x,h,z,timber?frame:k.plaster(x,h,z),'wall');
    }
    if(d>0||verge) {
      for(let h=low;h<y;h++) k.set(x,h,z,verge?style.edge:k.tile(x,h,z,d/r),'roof');
    }
    const eaves=d===0||verge;
    const accent=eaves||s===start-1&&d%3===0;
    const cap=u===0;
    const tile=k.tile(x,y,z,d/r);
    const trim=accent?style.trim:style.stair;
    k.set(x,y,z,cap?style.edge:d>0 && !accent && (s+d)%4===0 ? tile : stairs(trim,outward),'roof');
    if(verge && d>0) k.set(x,y+1,z,cap?'chiseled_stone_bricks':style.trim+'_slab','roof');
    if(verge && d>=1) k.set(x,low-1,z,stairs('dark_oak',outward,true),'roof');
    if(d===0) k.set(x,y-1,z,slab('dark_oak'),'roof');
    if(cap) {
      k.set(x,peak+1,z,style.trim+'_slab','roof');
      if(verge) {
        k.set(x,peak+1,z,'chiseled_stone_bricks','roof');
        k.set(x,peak+2,z,'gold_block','roof');
        k.set(x,peak+3,z,'lightning_rod','roof');
      }
    }
  }
}

function balcony(k:Kit,c:number,z:number,y:number,r:number) {
  const {line,set}=k;
  line(c-r,y,z-3,c+r,y,z-1,'spruce_planks');
  line(c-r,y,z-3,c+r,y,z-3,lintel);
  for(let x=c-r;x<=c+r;x++){
    const pillar=x===c-r||x===c+r||Math.abs(x-c)===2;
    set(x,y+1,z-3,pillar?frame:support);
    if(pillar) {
      set(x,y+2,z-3,x===c-r||x===c+r?'lantern':'spruce_slab');
      set(x,y-1,z-3,stairs('dark_oak','south',true));
      set(x,y-1,z-2,log('dark_oak','z'));
      set(x,y-1,z-1,log('dark_oak','z'));
      set(x,y-2,z-1,stairs('spruce','south',true));
    } else if(k.noise(x,y,z)>.33) {
      set(x,y,z-4,leaves('flowering_azalea'));
      if(k.noise(x,10,z)>.5) set(x,y-1,z-4,leaves('oak'));
    }
  }
  for (const x of [c-r,c+r]) line(x,y+1,z-2,x,y+1,z-1,support);
}

function facade(k:Kit,c:number,y:number,z:number) {
  const {set,line}=k;
  if(k.brief.facade==='timber') {
    // Three lancets under a tall truss. Step the outer tracery so the glazing is recessed.
    for(let u=-3;u<=3;u++){
      const h=5-Math.abs(u);
      for(let v=-3;v<=h;v++) {
        const window=u%2===0 && v>=-2 && v<=h-2;
        set(c+u,y+v,z,window?'shroomlight':k.plaster(c+u,y+v,z));
        set(c+u,y+v,z-1,window?(v%2===0?'orange_stained_glass':'yellow_stained_glass'):
          v===-3?lintel:frame);
      }
      set(c+u,y+h-1,z-2,stairs('spruce',u<0?'east':'west',true));
      set(c+u,y+h,z-2,frame);
    }
    for(const sign of [-1,1]) {
      line(c+sign,y-3,z-2,c+sign,y+1,z-2,log('stripped_spruce'));
      set(c+sign*3,y-3,z-2,leaves('flowering_azalea'));
      set(c+sign*3,y-4,z-2,leaves('oak'));
      set(c+sign*2,y-3,z-2,stairs('dark_oak','south'));
    }
    set(c,y+4,z-2,frame);
    set(c,y+3,z-2,lamp);
    return;
  }
  const rose=k.brief.facade==='rose';
  for(let u=-3;u<=3;u++) for(let v=-3;v<=3;v++){
    const d=Math.hypot(u,v);
    if(d>3.45) continue;
    const ring=d>2.7, axis=u*v===0;
    const frameColor=axis?'gold_block':'polished_blackstone_bricks';
    const hands=(u===0&&v>=0)||(u===1&&v===1)||(u===2&&v===1);
    const petal=d===0?'gold_block':axis?(d===1?'white_stained_glass':'light_blue_stained_glass'):
      d<1.9?'magenta_stained_glass':Math.abs(u)>Math.abs(v)?'purple_stained_glass':'red_stained_glass';
    set(c+u,y+v,z,ring?'dark_oak_planks':rose?'shroomlight':'smooth_quartz');
    set(c+u,y+v,z-1,ring?frameColor:rose?petal:hands?'black_concrete':'smooth_quartz');
    if(rose && ring && !axis) set(c+u,y+v,z-2,'polished_blackstone_brick_wall');
  }
  for(const s of [-1,1]) {
    set(c+3*s,y-2,z-1,'dark_oak_fence');
    set(c+3*s,y-3,z-1,lamp);
  }
}

function entry(k:Kit,x:number,z:number) {
  const {set,line}=k;
  // Wide stone stairs and two gallery columns flank three real doors.
  for(let i=0;i<2;i++) {
    line(x-3,2+i,z-5+i,x+3,2+i,z-5+i,stairs('stone_brick','south'));
    line(x-3,2+i,z-4+i,x+3,2+i,z,'stone_bricks','foundation');
  }
  for(const dx of [-1,0,1]) {
    line(x+dx,4,z-4,x+dx,7,z,'');
    line(x+dx,4,z+1,x+dx,7,z+1,'');
    set(x+dx,7,z,'yellow_stained_glass');
    set(x+dx,7,z+1,'shroomlight','interior');
    for(let h=0;h<2;h++) set(x+dx,4+h,z,'dark_oak_door[facing=south,half='+(h?'upper':'lower')+',hinge='+(dx>0?'right':'left')+']');
    set(x+dx,6,z,'dark_oak_planks');
  }
  for(const sign of [-1,1]) {
    const col=x+3*sign;
    for(let i=0;i<4;i++) set(x+4*sign,2+i%2,z-5+i,'stone_bricks');
    for(const p of [z-3,z-1]){
      line(col,3,p,col,4,p,'chiseled_stone_bricks');
      line(col,5,p,col,7,p,frame);
      set(col,8,p,'stripped_spruce_log');
    }
    set(x+2*sign,7,z-3,log('spruce','z'));
    set(x+2*sign,6,z-3,lamp);
    line(x+2*sign,4,z-1,x+2*sign,7,z-1,'stone_brick_wall');
    set(col,7,z-4,shutter('spruce','north'));
    for(let h=4;h<=9;h++) set(x+5*sign,h,z-1,h%3===1?'chiseled_stone_bricks':frame);
  }
  line(x-3,8,z-3,x+3,8,z-3,lintel);
  for(let u=-3;u<=3;u++) {
    const top=9+3-Math.abs(u);
    for(let p=z-4;p<=z-1;p++){
      set(x+u,top-1,p,u===0?frame:'spruce_planks','roof');
      set(x+u,top,p,u===0?'dark_oak_slab':stairs(p===z-4?'dark_oak':k.style.stair,u<0?'east':'west'),'roof');
    }
    for(let y=9;y<top-1;y++) set(x+u,y,z-3,k.plaster(x+u,y,z));
  }
  set(x,9,z-4,'gold_block');
  set(x,8,z-4,lamp);
}

function chimney(k:Kit,x:number,z:number,height:number) {
  const {line,set}=k;
  for(let i=x;i<=x+1;i++) for(let p=z;p<=z+1;p++){
    for(let y=10;y<=height;y++) set(i,y,p,y%5===0?'stone_bricks':k.pick(['bricks','bricks','granite','mud_bricks'],i,y,p),'wall');
    set(i,height+1,p,'polished_andesite');
    set(i,height+2,p,'polished_blackstone_bricks');
    set(i,height+3,p,'stone_brick_slab');
  }
  for(const edge of [x-1,x+2]) line(edge,height,z,edge,height,z+1,'stone_brick_slab');
}

function dormer(k:Kit,x:number,z:number,y:number) {
  const {set,line}=k;
  line(x-2,y,z,x+2,y+3,z,'spruce_planks','wall');
  for(const s of [-1,1]) line(x+s,y,z,x+s,y+3,z,frame,'wall');
  windowBay(k,x,y+1,z,'north',2,false);
  for(let dx=-2;dx<=2;dx++) {
    const h=y+5-Math.abs(dx);
    for(let p=0;p<5;p++){
      set(x+dx,h-1,z+p,'dark_oak_planks','roof');
      set(x+dx,h,z+p,dx===0?k.style.edge:stairs(k.style.stair,dx<0?'east':'west'),'roof');
    }
    set(x+dx,h,z-1,dx===0?'gold_block':stairs(k.style.trim,dx<0?'east':'west'),'roof');
  }
}

export function manor(k:Kit,home?:import('./rooms.ts').Home) {
  if(home) {
    const mid=home.width>>1;
    // Top slabs leave two and a half blocks above the approach. The two piers
    // shade the door and each gallery has its own projecting window hood.
    const lintel=k.get(mid,4,3);
    const lip=(lintel.endsWith('_planks')?lintel.slice(0,-7):home.wood)+'_slab[type=top]';
    for(const x of [mid-1,mid+1]) {
      if(!k.get(x,2,3)||!k.get(x,3,3)) continue;
      k.set(x,2,2,'cobblestone','detail');
      k.set(x,3,2,home.wood+'_fence','detail');
    }
    for(let x=0;x<home.width;x++) {
      const gap=Math.abs(x-mid);
      if(gap>1&&(gap===2||home.width===7)) continue;
      if(/(?:_planks|_log|_stem|_block|stone_bricks)$/.test(k.get(x,4,3)))
        k.set(x,4,2,lip,'detail');
    }
    return;
  }
  const {set,line}=k;
  const front=k.brief.theme==='briar'?12:11;
  const wing=k.brief.theme==='hearth'?10:13;
  const center=26;
  const rise=k.brief.theme==='briar'?1.24:1.04;
  hall(k,11,41,17,31,15);
  pitched(k,24,11,41,9,15,true,.87);
  hall(k,8,18,wing,25,13);
  pitched(k,13,wing,24,6,13,false,rise);
  if(k.brief.skyline==='country'){
    hall(k,34,44,12,26,14);
    pitched(k,39,12,26,6,14,false,rise);
    balcony(k,39,12,9,4);
    windowBay(k,39,16,12,'north',3,false);
    for(const x of [36,42]) windowBay(k,x,10,12,'north',3,true);
    chimney(k,42,21,23);
  }
  hall(k,21,31,front,23,15);
  pitched(k,center,front,23,6,15,false,rise);
  // Clear overlapping partitions to join the bays to the hall on both levels.
  for (const y of [4,10]) {
    if(k.brief.skyline==='country') line(36,y,14,40,y+2,23,'');
    line(23,y,16,29,y+3,24,'');
    line(11,y,18,22,y+2,22,'');
    line(19,y,19,40,y+3,28,'');
    line(10,y,wing+2,16,y+2,22,'');
    line(23,y,front+2,29,y+3,19,'');
  }
  for(const x of [11,15,22,30]) {
    const z=x<20?wing:front;
    windowBay(k,x,x<20?10:11,z,'north',x<20?2:3,true);
    windowBay(k,x,5,z,'north',3,true);
  }
  balcony(k,13,wing,8,4);
  windowBay(k,13,15,wing,'north',3,false);
  line(12,14,wing-1,14,14,wing-1,slab('spruce'));
  for(const x of [12,14]) line(x,14,wing,x,18,wing,frame);
  for(const x of [10,16,23,29]) {
    const z=x<20?wing:front;
    line(x,4,z,x,13,z,frame);
    set(x,8,z-1,log('spruce','z'));
    set(x,13,z-1,stairs('dark_oak','south',true));
  }
  for(const x of [19,33]) dormer(k,x,15,15);
  entry(k,center,front);
  facade(k,center,16,front-1);
  balcony(k,26,35,9,6);
  chimney(k,17,26,k.brief.theme==='hearth'?30:27);
  chimney(k,31,27,26);
}
