import { Kit, bearings, steps, log, stairs, shutter } from './blocks.ts';

function spire(k:Kit,cx:number,cz:number,r:number,eave:number,flag:boolean) {
  const {style,set,line}=k;
  const wide=r>4;
  const tiers=wide ? [r+1,r,r-1,r-1,r-2,r-2,r-3,r-3,r-4,r-4,0] :
    r===4 ? [5,4,3,3,2,2,1,1,0] : [4,3,2,2,1,1,0];
  const end=eave+tiers.length;
  for(let h=0;h<tiers.length;h++){
    const span=tiers[h]!;
    const next=tiers[h+1]??0;
    for(let dx=-span;dx<=span;dx++) for(let dz=-span;dz<=span;dz++){
      const radius=Math.hypot(dx,dz);
      if(radius>span+.35) continue;
      const x=cx+dx,z=cz+dz,y=eave+h;
      const rib=dx===0||dz===0;
      const corner=Math.abs(dx)===Math.abs(dz);
      const edge=radius>next-.35;
      const cap=h===tiers.length-1;
      const block=cap?'gold_block':h===0?style.edge:rib&&edge?
        (span===1&&h%2===0?style.tile[2]:style.edge):
        corner&&h%3===1?'cut_copper':k.tile(x,y,z,h/tiers.length+.18);
      if(edge||h===0) set(x,y,z,block,'roof');
      if(h===0&&radius>span-.89) {
        set(x,y-1,z,style.trim+'_slab[type=top]','roof');
        if(rib) set(x,y+1,z,'gold_block','roof');
      }
    }
  }
  line(cx,end,cz,cx,end+(flag?4:1),cz,'dark_oak_fence','roof');
  set(cx,end+(flag?5:2),cz,'lightning_rod','roof');
  if(flag) for(let i=1;i<=7;i++) {
    const drift=i>=3&&i<=5?1:0;
    for(let j=0;j<(i>=6?2:3);j++){
      const stripe=(i===2&&j===1||i===3&&j===1);
      set(cx+i,end+4-j-drift,cz,stripe?'yellow_wool':style.flag+'_wool','roof');
    }
  }
}

function turret(k:Kit,cx:number,cz:number,r:number,eave:number,flag=false) {
  const {set,line}=k;
  const gallery=eave-5;
  // An octagonal masonry shell becomes a projecting timber lantern room at the top.
  for(let y=2;y<eave;y++) {
    const ledge=y===3||y===9||y===gallery||y===eave-1;
    const radius=r+(ledge?1:0);
    for(let dx=-radius;dx<=radius;dx++) for(let dz=-radius;dz<=radius;dz++){
      const dist=Math.hypot(dx,dz);
      if(dist>radius+.38) continue;
      const x=cx+dx,z=cz+dz;
      if(dist<r-.74) {
        if(y===3||y===9||y===gallery||y===eave-1) set(x,y,z,'spruce_planks','interior');
        else set(x,y,z,'');
        continue;
      }
      const corner=Math.abs(dx)===Math.abs(dz);
      const post=Math.abs(dx)===2||Math.abs(dz)===2;
      const timber=y>9&&y<gallery&&(corner||post);
      const material=ledge?(y===9||y===eave-1?'dark_oak_planks':'stone_bricks'):
        timber?log('dark_oak'):y>9?k.plaster(x,y,z):k.stone(x,y,z);
      set(x,y,z,material,'wall');
    }
  }
  for(const dir of bearings) {
    const [dx,dz]=steps[dir],sx=-dz,sz=dx;
    const x=cx+r*dx,z=cz+r*dz;
    for(const y of [5,11,gallery+1]) {
      const size=y===11?gallery-y-1:3;
      if(size<2) continue;
      for(let t=0;t<size;t++) {
        set(x,y+t,z,t%2===0?'yellow_stained_glass':'orange_stained_glass','wall');
        set(x-dx,y+t,z-dz,'shroomlight','interior');
        for(const n of [-1,1]) set(x+n*sx+dx,y+t,z+n*sz+dz,t===size-1?
          'chiseled_stone_bricks':t===0?'polished_andesite':'stone_brick_wall');
      }
      set(x+dx,y+size,z+dz,'chiseled_stone_bricks');
      set(x+dx,y-1,z+dz,'dark_oak_slab[type=top]');
    }
    for(let i=-2;i<=2;i++) {
      const bx=x+dx+i*sx,bz=z+dz+i*sz;
      set(bx,gallery,bz,'dark_oak_planks');
      set(bx,gallery+1,bz,Math.abs(i)===2?'stripped_spruce_log':'dark_oak_fence');
      if(Math.abs(i)===2) {
        set(bx,gallery-1,bz,stairs('dark_oak',dir,true));
        set(bx,gallery+2,bz,'lantern');
      }
    }
    if(r>=4) {
      set(x+dx,8,z+dz,shutter('spruce',dir));
      line(x+2*dx,2,z+2*dz,x+2*dx,3,z+2*dz,'chiseled_stone_bricks');
    }
  }
  for(const i of [-1,1]) for(const j of [-1,1]) {
    const corner=Math.round(r*.72);
    const x=cx+corner*i,z=cz+corner*j;
    line(x,3,z,x,8,z,log('dark_oak'));
    line(x,gallery+1,z,x,eave-1,z,log('dark_oak'));
    set(x,gallery,z,'chiseled_stone_bricks');
    set(x,gallery-1,z,'lantern[hanging=true]');
    if(r>=4) {
      set(x,eave,z,'polished_blackstone_bricks','roof');
      set(x,eave+1,z,'gold_block','roof');
      set(x,eave+2,z,'lightning_rod','roof');
    }
  }
  line(cx,4,cz,cx,gallery+1,cz,'');
  line(cx+1,4,cz,cx+1,gallery+1,cz,'stripped_spruce_log','interior');
  line(cx,4,cz,cx,gallery+1,cz,'ladder[facing=west]','interior');
  spire(k,cx,cz,r,eave,flag);
}

export function towers(k:Kit,home?:import('./rooms.ts').Home) {
  if(home) {
    // Greenery along the gallery sill frames the pair of gable windows.
    const mid=home.width>>1;
    const foliage=['crimson','warped','bamboo'].includes(home.wood)?'oak':home.wood;
    for (let x=1;x<home.width-1;x++) if(Math.abs(x-mid)>=3&&k.get(x,5,3))
      k.set(x,5,2,foliage+'_leaves[persistent=true]','detail');
    return;
  }
  const grand=k.brief.theme==='briar';
  const maritime=k.brief.theme==='tide';
  const height=(maritime?22:grand?23:20)+Math.floor(k.noise(13,1,8)*3);
  const {line}=k;
  if(k.brief.skyline==='country') {
    turret(k,11,29,3,17);
    for(const y of [4,10]) line(13,y,26,17,y+2,28,'');
    return;
  }
  turret(k,39,17,5,height,true);
  // Covered passages to the central hall on each floor.
  for(const y of [4,10]) line(36,y,19,38,y+2,24,'');
  if(k.brief.skyline==='twin') {
    turret(k,11,25,5,height,true);
    for(const y of [4,10]) line(13,y,23,18,y+2,25,'');
    return;
  }
  turret(k,11,29,4,grand?24:maritime?19:17);
  for(const y of [4,10]) line(13,y,26,17,y+2,28,'');
  if(grand || k.noise(21,9,4)>.48) {
    turret(k,7,20,3,15+Number(grand)*3);
    line(8,4,19,12,6,19,'');
  }
  if(maritime) {
    turret(k,38,30,3,18);
    line(35,4,28,38,6,29,'');
  }
}
