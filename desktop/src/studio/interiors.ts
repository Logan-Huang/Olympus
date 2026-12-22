import { bearings, steps, type Dir, type Role } from './blocks.ts';
import type { FloorPattern, InteriorPalette, Random, RoomKit } from './concept.ts';
import type { Amenities, StudioBrief } from './types.ts';

// Rooms are furnished from a closed set of multi-block kits. Each piece declares its cells, the
// cells someone must be able to stand in to use it, and whether it needs a solid wall behind it.
// A piece is placed only if every door, ladder and use cell in the room stays connected.
export type Surface = {
  get(x:number,y:number,z:number):string;
  role(x:number,y:number,z:number):Role|undefined;
  set(x:number,y:number,z:number,state:string,role:Role):boolean;
  inside(x:number,y:number,z:number):boolean;
};
export type RoomKind = RoomKit|'hall'|'studio';
export type Room = {label:string;kind:RoomKind;x0:number;z0:number;x1:number;z1:number;y:number;h:number;
  ground:boolean;main:boolean;accent:number;mask?:(x:number,z:number)=>boolean};
export type Placed = {pieces:string[];features:string[];bed:boolean};

type Mats = {field:string;alt:string;edge:string;tile:string;grout:string;rug:[string,string];seat:string;arm:string;
  table:string;bed:string;banner:string;plants:readonly string[];stone:string;wood:string;stool:string};
const accents=['orange','cyan','magenta','yellow','pink','red'] as const;
const accentSeat:Record<typeof accents[number],string>={orange:'acacia',cyan:'warped',magenta:'crimson',yellow:'bamboo',pink:'cherry',red:'mangrove'};
const themeRug:Record<StudioBrief['theme'],[string,string]>={hearth:['red','orange'],tide:['cyan','light_gray'],briar:['magenta','purple']};
const themeBed:Record<StudioBrief['theme'],string>={hearth:'red',tide:'light_blue',briar:'magenta'};

/** Survival-obtainable materials for one room. Modern rooms each take their own accent colour. */
export function interiorMaterials(palette:InteriorPalette, theme:StudioBrief['theme'], wood:string, dark:string, accent:number):Mats {
  const a=accents[accent%accents.length]!;
  switch(palette) {
    case 'cottage': return {field:'birch_planks',alt:'oak_planks',edge:'stripped_oak_wood',tile:'white_terracotta',grout:'pink_terracotta',
      rug:accent%2?['lime','white']:['pink','white'],seat:'cherry',arm:'birch',table:'birch',bed:accent%2?'lime':'pink',banner:'pink',
      plants:['potted_pink_tulip','potted_allium','potted_flowering_azalea_bush','potted_lily_of_the_valley','potted_oxeye_daisy'],
      stone:'bricks',wood:'oak',stool:'birch'};
    case 'coastal': return {field:'smooth_quartz',alt:'light_blue_terracotta',edge:'prismarine_bricks',tile:'white_concrete',grout:'light_blue_concrete',
      rug:accent%2?['cyan','white']:['light_blue','white'],seat:'warped',arm:'birch',table:'birch',bed:'light_blue',banner:'cyan',
      plants:['potted_fern','potted_blue_orchid','potted_cornflower','potted_bamboo'],stone:'polished_diorite',wood:'birch',stool:'birch'};
    case 'modern': return {field:'white_concrete',alt:'light_gray_concrete',edge:a+'_concrete',tile:'white_concrete',grout:a+'_concrete',
      rug:[a,'white'],seat:accentSeat[a],arm:'pale_oak',table:'quartz',bed:a,banner:a,
      plants:['potted_bamboo','potted_fern','potted_cactus','potted_flowering_azalea_bush'],stone:'polished_andesite',wood:'pale_oak',stool:'pale_oak'};
    case 'royal': return {field:'dark_oak_planks',alt:'polished_blackstone_bricks',edge:'polished_blackstone',tile:'polished_diorite',grout:'polished_deepslate',
      rug:accent%2?['purple','yellow']:['red','yellow'],seat:'crimson',arm:'dark_oak',table:'dark_oak',bed:accent%2?'purple':'red',banner:accent%2?'purple':'red',
      plants:['potted_red_tulip','potted_allium','potted_crimson_fungus','potted_fern'],stone:'polished_blackstone_bricks',wood:'dark_oak',stool:'dark_oak'};
    default: return {field:wood+'_planks',alt:dark+'_planks',edge:'stripped_'+dark+(dark==='crimson'||dark==='warped'?'_hyphae':dark==='bamboo'?'_block':'_wood'),
      tile:'terracotta',grout:'mud_bricks',rug:themeRug[theme],seat:dark,arm:dark,table:dark,bed:themeBed[theme],banner:themeRug[theme][0],
      plants:['potted_fern','potted_red_tulip','potted_oak_sapling','potted_azalea_bush'],stone:'bricks',wood:dark,stool:dark};
  }
}

/** The slab of a full block: bricks give brick slabs, planks give wood slabs. */
export const slabOf=(id:string)=>id.replace(/_planks$/,'').replace(/bricks$/,'brick').replace(/tiles$/,'tile')+'_slab';

/** Every pattern uses at least two materials, with a contrasting strip along the walls. `ring` counts cells in from the wall. */
export function floorAt(pattern:FloorPattern, m:Mats, r:Room, x:number, z:number, ring:number) {
  const i=x-r.x0, j=z-r.z0, W=r.x1-r.x0+1, D=r.z1-r.z0+1;
  if(ring===0) return m.edge;
  const across=W>=D?j:i;
  switch(pattern) {
    case 'checker': return (i+j)%2?m.alt:m.field;
    case 'border': return ring===1?m.alt:(i+j)%4===0&&ring>2?m.alt:m.field;
    case 'tiles': return i%3===0||j%3===0?m.grout:m.tile;
    case 'stripes': return across%2?m.alt:m.field;
    default: return (W>=D?i:j)%4===0?m.alt:m.field;
  }
}

type Cell = [dx:number,dy:number,dz:number,state:string];
type Piece = {id:string;cells:Cell[];reach?:[number,number][];wall?:boolean;solid?:boolean;feature?:string;ground?:boolean;
  rug?:[number,number,number,number];bed?:boolean;water?:[number,number][];group?:string;sill?:boolean};
type Spot = {cells:[number,number,number,string][];reach:[number,number][];water:[number,number][];rug:[number,number][];inward?:[number,number]};
// Frames turn a piece drawn against a north wall to any wall. Tokens: @N toward the wall, @S into the room.
const frames:Record<Dir,{along:[number,number];inward:[number,number]}>={
  north:{along:[1,0],inward:[0,1]},south:{along:[-1,0],inward:[0,-1]},west:{along:[0,-1],inward:[1,0]},east:{along:[0,1],inward:[-1,0]}};
/** Whether a hanging lantern can hang from this block: it needs a solid centre on the block's underside. */
export function hangable(s:string) {
  return !!s&&!/^(?:[a-z_]*lantern|[a-z_]*_carpet|ladder|vine|[a-z_]*torch|flower_pot|potted_[a-z_]+|[a-z_]*_leaves|water|lava)(?:\[|$)/.test(s)
    &&!/_slab\[type=top|_stairs\[[^\]]*half=top|_trapdoor|_pane|iron_bars|_fence_gate|_door\[|_bed\[|_banner|_button|_pressure_plate|_sign/.test(s)
    &&!/^(?:poppy|[a-z_]*_tulip|oxeye_daisy|dandelion|allium|cornflower|azure_bluet|blue_orchid|short_grass|fern|azalea|flowering_azalea|lily_pad)$/.test(s);
}
const dirOf=(dx:number,dz:number):Dir=>dz<0?'north':dz>0?'south':dx>0?'east':'west';
const glassy=/glass|_pane|_door|iron_bars|ladder|_trapdoor|^$/;

function pieces(kind:string, m:Mats, r:Random, room:Room, plants:()=>string):Piece[] {
  const W=room.x1-room.x0+1, D=room.z1-room.z0+1, long=Math.max(W,D), tall=room.h>=3;
  const seat=(f:string)=>m.seat+'_stairs[facing='+f+',half=bottom]';
  const arm=(f:string)=>m.arm+'_trapdoor[facing='+f+',half=bottom,open=true]';
  const top=m.table+'_slab[type=top]';
  const bed=(f:string,p:'head'|'foot')=>m.bed+'_bed[facing='+f+',part='+p+']';
  const lamp=(dx:number,dz:number):Cell[]=>[[dx,0,dz,m.wood+'_fence'],[dx,1,dz,'lantern']];
  const out:Piece[]=[];
  const add=(p:Piece)=>{ if(p.cells.length||p.water?.length) out.push(p); };
  const sofa=(n:number,l:boolean)=>{
    const cells:Cell[]=[];
    for(let i=0;i<n;i++) cells.push([i,0,0,seat('@N')]);
    cells.push([n,0,0,arm('@E')]);
    if(l) { cells.push([-1,0,0,seat('@N')],[-1,0,1,seat('@W')],[-1,0,2,seat('@W')],[-1,0,3,arm('@S')]); }
    else cells.push([-1,0,0,arm('@W')]);
    const t=Math.min(2,n);
    for(let i=0;i<t;i++) cells.push([i+(l?0:Math.floor((n-t)/2)),0,2,top]);
    cells.push([l?0:Math.floor((n-t)/2),1,2,plants()]);
    add({id:l?'corner sofa':'sofa',group:'sofa',cells,wall:true,reach:Array.from({length:n},(_,i)=>[i,1] as [number,number]),feature:'sofa',
      rug:[l?0:-1,1,n,3]});
  };
  const bookwall=(n:number)=>{
    const cells:Cell[]=[];
    for(let i=0;i<n;i++) { cells.push([i,0,0,'bookshelf']); if(tall) cells.push([i,1,0,'bookshelf']); }
    add({id:'book wall',cells,wall:true,solid:true,reach:Array.from({length:n},(_,i)=>[i,1] as [number,number]),feature:n>=3||tall&&n>=2?'bookwall':undefined,
      group:'book wall '+n});
  };
  const fireplace=()=>add({id:'fireplace',wall:true,solid:true,feature:'fireplace',reach:[[0,1]],rug:[-1,1,1,2],
    cells:[[-1,0,0,m.stone],[0,0,0,'campfire[facing=@S]'],[1,0,0,m.stone],[-1,1,0,m.stone],[0,1,0,m.stone],[1,1,0,m.stone],
      ...(tall?[[-1,2,0,slabOf(m.stone)+'[type=bottom]'] as Cell,[1,2,0,slabOf(m.stone)+'[type=bottom]'] as Cell]:[])]});
  const planter=(w:number,d:number)=>{
    const cells:Cell[]=[];
    const flora=['flowering_azalea','fern','azalea','poppy','allium','oxeye_daisy','cornflower'];
    for(let i=0;i<w;i++) for(let j=0;j<d;j++) { cells.push([i,0,j,'moss_block']); cells.push([i,1,j,flora[(i*3+j*5+room.accent)%flora.length]!]); }
    add({id:'planter',cells,feature:w*d>1?'planter':undefined,group:w*d>1?'planter':undefined,reach:[[-1,0],[w,0],[0,-1],[0,d]]});
  };
  const boxes=(n:number)=>{
    const cells:Cell[]=[];
    const flora=['flowering_azalea','fern','poppy','allium','oxeye_daisy','cornflower','azalea'];
    for(let i=0;i<n;i++) cells.push([i,0,0,'moss_block'],[i,1,0,flora[(i*2+room.accent)%flora.length]!]);
    add({id:'planter box',cells,wall:true,sill:true,feature:n>=2?'planter':undefined,group:'planter box',reach:[[0,1],[n-1,1]]});
  };
  const pool=(w:number,d:number)=>{
    const water:[number,number][]=[]; const cells:Cell[]=[];
    for(let i=0;i<w;i++) for(let j=0;j<d;j++) { water.push([i,j]); if((i+j)%2===0) cells.push([i,0,j,'lily_pad']); }
    add({id:'pool',cells,water,ground:true,feature:'pool',group:'pool',reach:[[-1,0],[w,0],[0,-1],[0,d]]});
  };
  const table=(n:number,ends:boolean)=>{
    const cells:Cell[]=[];
    for(let i=0;i<n;i++) {
      cells.push([i,0,0,top],[i,0,-1,seat('@N')],[i,0,1,seat('@S')]);
      cells.push([i,1,0,i===Math.floor(n/2)&&n>=3?plants():'heavy_weighted_pressure_plate']);
    }
    if(ends) cells.push([-1,0,0,seat('@W')],[n,0,0,seat('@E')]);
    add({id:n>=3?'long table':'table',group:'table',cells,feature:n>=3?'longtable':undefined,
      reach:[[-1,-1],[-1,1],[n,-1],[n,1],[0,-2],[0,2],[n-1,-2],[n-1,2]]});
  };
  const counter=(n:number)=>{
    const run=['furnace[facing=@S]','barrel[facing=up]','crafting_table','smoker[facing=@S]','barrel[facing=up]','composter'];
    const cells:Cell[]=[];
    for(let i=0;i<n;i++) {
      cells.push([i,0,0,run[i%run.length]!]);
      if(tall&&i%2===0) cells.push([i,2,0,m.arm+'_trapdoor[facing=@S,half=top,open=false]']);
    }
    cells.push([n-1,1,0,plants()]);
    add({id:'counter',cells,wall:true,solid:tall,reach:Array.from({length:n},(_,i)=>[i,1] as [number,number])});
  };
  const bar=(n:number)=>{
    const cells:Cell[]=[];
    for(let i=0;i<n;i++) {
      cells.push([i,0,0,'barrel[facing=up]'],[i,1,0,i%2?'lantern':plants()],[i,0,2,top]);
      if(i%2===0) cells.push([i,0,3,m.stool+'_fence'],[i,1,3,m.rug[0]+'_carpet']);
    }
    add({id:'bar',group:'bar',cells,wall:true,feature:'bar',reach:[[n,1],[1,3]]});
  };
  const bedroom=(double:boolean)=>{
    if(double) add({id:'double bed',group:'bed',bed:true,wall:true,feature:'bedsuite',rug:[-1,2,2,3],reach:[[-1,1],[2,1],[0,2],[1,2]],
      cells:[[0,0,0,bed('@N','head')],[0,0,1,bed('@N','foot')],[1,0,0,bed('@N','head')],[1,0,1,bed('@N','foot')],
        [-1,0,0,'barrel[facing=up]'],[-1,1,0,'lantern'],[2,0,0,top],[2,1,0,plants()]]});
    add({id:'bed',group:'bed',bed:true,wall:true,reach:[[-1,1],[1,1],[0,2]],rug:[-1,2,1,2],
      cells:[[0,0,0,bed('@N','head')],[0,0,1,bed('@N','foot')],[1,0,0,'barrel[facing=up]'],[1,1,0,'lantern']]});
    add({id:'bed',group:'bed',bed:true,wall:true,reach:[[-1,1],[1,1],[0,2],[-1,0],[1,0]],cells:[[0,0,0,bed('@N','head')],[0,0,1,bed('@N','foot')]]});
    add({id:'bed',group:'bed',bed:true,reach:[[-1,0],[2,0],[0,1],[1,1],[0,-1],[1,-1]],cells:[[0,0,0,bed('@E','foot')],[1,0,0,bed('@E','head')]]});
  };
  const desk=()=>add({id:'desk',wall:true,reach:[[-1,1],[1,1],[0,2]],cells:[[0,0,0,top],[0,1,0,'lantern'],[0,0,1,seat('@S')]]});
  const dresser=()=>add({id:'dresser',wall:true,reach:[[0,1],[1,1]],cells:[[0,0,0,'barrel[facing=@S]'],[1,0,0,'chest[facing=@S]'],[0,1,0,plants()]]});
  const storage=()=>add({id:'storage',wall:true,reach:[[0,1],[1,1]],cells:[[0,0,0,'chest[facing=@S]'],[1,0,0,'barrel[facing=up]'],[1,1,0,'lantern']]});
  const workbench=()=>add({id:'workbench',wall:true,solid:tall,feature:'workbench',reach:[[0,1],[1,1],[2,1]],
    cells:[[0,0,0,'crafting_table'],[1,0,0,'cartography_table'],[2,0,0,'chest[facing=@S]'],
      ...(tall?[[0,2,0,m.arm+'_trapdoor[facing=@S,half=top,open=false]'] as Cell,[2,2,0,m.arm+'_trapdoor[facing=@S,half=top,open=false]'] as Cell]:[]),
      [1,1,0,'lantern']]});
  const plant=()=>add({id:'plant',wall:true,cells:[[0,0,0,plants()]]});
  const corner=()=>add({id:'floor lamp',wall:true,cells:lamp(0,0)});
  const banner=()=>add({id:'banner',wall:true,solid:true,cells:[[0,room.h-1,0,m.banner+'_wall_banner[facing=@S]']]});
  const bench=()=>add({id:'bench',wall:true,reach:[[0,1],[1,1]],cells:[[0,0,0,seat('@N')],[1,0,0,seat('@N')],[-1,0,0,arm('@W')],[2,0,0,arm('@E')]]});
  const big=W*D>=30, wide=Math.min(W,D)>=5;
  switch(kind) {
    case 'bedroom': bedroom(Math.min(W,D)>=4); dresser(); if(big) desk(); boxes(2); corner(); plant(); banner(); if(big) storage(); break;
    case 'studio': bedroom(false); counter(Math.min(3,long-2)); boxes(2); if(wide) table(2,false); else desk(); sofa(1,false); plant(); corner(); banner(); break;
    case 'lounge':
      if(wide&&long>=7) sofa(Math.min(3,long-4),true); sofa(Math.min(3,Math.max(1,long-3)),false);
      if(room.ground&&r.chance(.4)) pool(2,Math.min(2,Math.max(1,Math.min(W,D)-4)));
      planter(2,Math.min(2,Math.max(1,Math.min(W,D)-4))); planter(1,1); fireplace(); bookwall(2); corner(); plant(); plant(); banner(); storage(); break;
    case 'dining': table(Math.max(2,Math.min(6,long-4)),long>=8); table(2,false); counter(Math.min(3,long-2)); fireplace(); plant(); plant(); corner(); banner(); break;
    case 'kitchen': counter(Math.min(5,long-2)); fireplace(); table(2,false); boxes(3); storage(); plant(); corner(); banner(); break;
    case 'library': bookwall(Math.min(5,long-2)); bookwall(Math.min(3,long-3)); desk(); sofa(1,false); corner(); plant(); banner(); planter(1,1); break;
    case 'bar': bar(Math.min(4,long-3)); sofa(2,false); table(2,false); boxes(2); corner(); plant(); banner(); break;
    case 'workshop': workbench(); counter(Math.min(4,long-2)); storage(); boxes(2); storage(); corner(); plant(); banner(); break;
    case 'garden': if(room.ground) pool(Math.min(3,W-3),Math.min(2,D-3)); planter(Math.min(3,W-3),Math.min(2,D-3)); planter(2,1); planter(1,1);
      bench(); plant(); plant(); corner(); plant(); break;
    case 'feature': boxes(3); boxes(2); fireplace(); planter(2,1); bookwall(2); sofa(1,false); break;
    default: bench(); storage(); fireplace(); boxes(2); planter(1,1); plant(); plant(); corner(); banner(); banner(); break;
  }
  return out;
}

/** Furnishes one room in place. Returns the pieces and feature pieces it placed. */
export function furnishRoom(g:Surface, room:Room, palette:InteriorPalette, pattern:FloorPattern, theme:StudioBrief['theme'],
  wood:string, dark:string, r:Random, requireBed=false, requested?:Amenities):Placed {
  const m=interiorMaterials(palette,theme,wood,dark,room.accent);
  const {x0,z0,x1,z1,y}=room;
  const key=(x:number,z:number)=>x+64*z;
  const inRoom=(x:number,z:number)=>x>=x0&&x<=x1&&z>=z0&&z<=z1&&(!room.mask||room.mask(x,z));
  const pass=(s:string)=>s===''||s.endsWith('_carpet')||/^(?:[a-z_]*_door|ladder|[a-z_]*_pressure_plate)(?:\[|$)/.test(s);
  // Patterned floor under every open cell of the room, with a contrasting strip one cell in from the walls.
  const rings=new Map<number,number>();
  {
    const q:number[]=[];
    for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) if(inRoom(x,z)&&bearings.some(d=>!inRoom(x+steps[d][0],z+steps[d][1]))) { rings.set(key(x,z),0); q.push(key(x,z)); }
    for(let i=0;i<q.length;i++) {
      const k=q[i]!, x=k%64, z=Math.floor(k/64), n=rings.get(k)!+1;
      for(const d of bearings) { const nx=x+steps[d][0], nz=z+steps[d][1], nk=key(nx,nz); if(inRoom(nx,nz)&&!rings.has(nk)) { rings.set(nk,n); q.push(nk); } }
    }
  }
  for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) {
    if(!inRoom(x,z)) continue;
    const below=g.get(x,y-1,z), here=g.get(x,y,z);
    if(g.role(x,y-1,z)!=='foundation'||!below||/ladder|water|_stairs|_slab|_trapdoor/.test(below)||g.role(x,y,z)==='wall'&&here) continue;
    g.set(x,y-1,z,floorAt(pattern,m,room,x,z,rings.get(key(x,z))??0),'foundation');
  }
  // Entries: room cells beside a door, an opening or a ladder. Each keeps a two-cell landing.
  const entries:[number,number][]=[];
  const reserved=new Set<number>();
  const keepAir=new Set<number>();
  for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) {
    if(!inRoom(x,z)) continue;
    const here=g.get(x,y,z);
    if(here.startsWith('ladder')) { entries.push([x,z]); reserved.add(key(x,z)); continue; }
    for(const d of bearings) {
      const ox=x+steps[d][0], oz=z+steps[d][1];
      if(inRoom(ox,oz)) continue;
      const a=g.get(ox,y,oz), b=g.get(ox,y+1,oz);
      if(!(pass(a)&&pass(b))||!g.get(ox,y-1,oz)&&!a.startsWith('ladder')) continue;
      entries.push([x,z]); reserved.add(key(x,z));
      const ix=x-steps[d][0], iz=z-steps[d][1];
      if(inRoom(ix,iz)) reserved.add(key(ix,iz));
    }
  }
  const free=(x:number,z:number,taken:Set<number>)=>inRoom(x,z)&&!taken.has(key(x,z))&&pass(g.get(x,y,z))&&pass(g.get(x,y+1,z))&&!!g.get(x,y-1,z)&&g.get(x,y-1,z)!=='water';
  const used=new Set<number>(), needs:[number,number][][]=[];
  const flood=(from:number, taken:Set<number>, within?:Set<number>)=>{
    const seen=new Set([from]), q=[from];
    for(let i=0;i<q.length;i++) {
      const k=q[i]!, x=k%64, z=Math.floor(k/64);
      for(const d of bearings) {
        const nx=x+steps[d][0], nz=z+steps[d][1], nk=key(nx,nz);
        if(!seen.has(nk)&&(!within||within.has(nk))&&free(nx,nz,taken)) { seen.add(nk); q.push(nk); }
      }
    }
    return seen;
  };
  // Open floor splits into areas before anything is placed. A piece may not split any area further,
  // so every door, ladder, opening and use cell stays joined to the rest of its floor.
  const areas:Set<number>[]=[];
  {
    const done=new Set<number>(), none=new Set<number>();
    for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) {
      const k=key(x,z);
      if(done.has(k)||!free(x,z,none)) continue;
      const a=flood(k,none);
      for(const c of a) done.add(c);
      areas.push(a);
    }
  }
  const connected=(taken:Set<number>, extra:[number,number][][])=>{
    for(const a of areas) {
      const left=[...a].filter(k=>free(k%64,Math.floor(k/64),taken));
      if(!left.length) { if(entries.some(([x,z])=>a.has(key(x,z)))) return false; continue; }
      const start=left.find(k=>entries.some(([x,z])=>key(x,z)===k))??left[0]!;
      if(flood(start,taken,a).size!==left.length) return false;
    }
    return [...needs,...extra].every(group=>group.some(([x,z])=>free(x,z,taken)));
  };
  const placedPieces:string[]=[], features:string[]=[];
  let bed=false, rugs=0;
  const groups=new Set<string>();
  const place=(p:Piece)=>{
    if(p.group&&groups.has(p.group)||p.ground&&!room.ground) return false;
    const spots:Spot[]=[];
    const frame=(side:Dir, ox:number, oz:number)=>{
      const {along,inward}=frames[side];
      const at=(dx:number,dz:number):[number,number]=>[ox+dx*along[0]+dz*inward[0],oz+dx*along[1]+dz*inward[1]];
      const face=(s:string)=>s.replace(/@([NSEW])/g,(_,t:string)=>t==='N'?dirOf(-inward[0],-inward[1]):t==='S'?dirOf(inward[0],inward[1])
        :t==='E'?dirOf(along[0],along[1]):dirOf(-along[0],-along[1]));
      const cells=p.cells.map(([dx,dy,dz,s])=>{ const [x,z]=at(dx,dz); return [x,y+dy,z,face(s)] as [number,number,number,string]; });
      const rugCells:[number,number][]=[];
      if(p.rug) for(let a=p.rug[0];a<=p.rug[2];a++) for(let b=p.rug[1];b<=p.rug[3];b++) rugCells.push(at(a,b));
      spots.push({cells,reach:(p.reach??[]).map(([a,b])=>at(a,b)),water:(p.water??[]).map(([a,b])=>at(a,b)),rug:rugCells,
        ...(p.wall?{inward}:{})});
    };
    if(p.wall) {
      // Any room cell with a wall on that side can anchor the piece.
      for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) for(const side of bearings) {
        const {inward}=frames[side];
        if(inRoom(x,z)&&!inRoom(x-inward[0],z-inward[1])) frame(side,x,z);
      }
      // Spread pieces around the room: shuffle wall positions with the room's own seed.
      for(let i=spots.length-1;i>0;i--) { const j=r.int(0,i); [spots[i],spots[j]]=[spots[j]!,spots[i]!]; }
    } else {
      for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) for(const side of ['north','west'] as const) frame(side,x,z);
      // Centre pieces prefer the middle of the room.
      const cx=(x0+x1)/2, cz=(z0+z1)/2;
      const d=(s:Spot)=>Math.abs(s.cells.reduce((t,c)=>t+c[0],0)/Math.max(1,s.cells.length)-cx)+Math.abs(s.cells.reduce((t,c)=>t+c[2],0)/Math.max(1,s.cells.length)-cz)+r.next()*.5;
      const scored=spots.map(s=>[d(s),s] as const).sort((a,b)=>a[0]-b[0]);
      spots.splice(0,spots.length,...scored.map(([,s])=>s));
    }
    let checks=0;
    for(const spot of spots) {
      const taken=new Set(used);
      let ok=true;
      for(const [x,yy,z,state] of spot.cells) {
        if(!inRoom(x,z)||g.get(x,yy,z)!==''||yy>=y+room.h) { ok=false; break; }
        if(reserved.has(key(x,z))) { ok=false; break; }
        if(yy===y&&!g.get(x,y-1,z)) { ok=false; break; }
        if(state&&yy<=y+1&&!state.includes('_banner')) taken.add(key(x,z));
      }
      if(!ok) continue;
      for(const [x,z] of spot.water) if(!inRoom(x,z)||reserved.has(key(x,z))||g.get(x,y,z)!==''||g.role(x,y-1,z)!=='foundation'||y-1!==0) ok=false;
      if(!ok) continue;
      for(const [x,z] of spot.water) taken.add(key(x,z));
      // Against a wall: the wall must be real, and tall pieces may not cover a window or door.
      if(spot.inward) for(const [x,yy,z] of spot.cells) {
        const bx=x-spot.inward[0], bz=z-spot.inward[1];
        if(inRoom(bx,bz)) continue;
        const behind=g.get(bx,yy,bz);
        if(yy===y&&(pass(behind)||/_door|ladder/.test(behind))) { ok=false; break; }
        if((yy>y&&!p.sill||p.solid)&&glassy.test(behind)) { ok=false; break; }
      }
      if(!ok) continue;
      const reach=spot.reach.filter(([x,z])=>free(x,z,taken));
      if(spot.reach.length&&!reach.length) continue;
      if(++checks>80) break;
      if(!connected(taken,reach.length?[reach]:[])) continue;
      for(const [x,z] of spot.water) g.set(x,y-1,z,'water','interior');
      for(const [x,yy,z,state] of spot.cells) {
        if(state) g.set(x,yy,z,state,'interior');
        else { keepAir.add(key(x,z)); reserved.add(key(x,z)); }
      }
      for(const k of taken) used.add(k);
      if(reach.length) needs.push(reach);
      placedPieces.push(p.id);
      if(p.group) groups.add(p.group);
      if(p.feature) features.push(p.feature);
      if(p.bed) bed=true;
      if(spot.rug.length) { rug(spot.rug); rugs++; }
      return true;
    }
    return false;
  };
  // Empty cells inside these pieces reserve clear space against later
  // carpets, lights and furniture. The same flood test protects every entrance.
  if(requested?.portal && room.h>=5) {
    const cells:Cell[]=[];
    for(let x=0;x<4;x++) for(let h=0;h<5;h++)
      cells.push([x,h,0,x===0||x===3||h===0||h===4?'obsidian':'']);
    if(place({id:'portal frame',cells,reach:[[1,1],[2,1],[1,-1],[2,-1]],feature:'portal'})) requested.portal=false;
  }
  if(requested?.enchanting) {
    const cells:Cell[]=[[0,0,0,'enchanting_table']];
    for(let x=-2;x<=2;x++) {
      cells.push([x,0,-2,'bookshelf']);
      if(x!==0) cells.push([x,1,-2,'bookshelf']);
    }
    for(let z=-1;z<=1;z++) for(let x=-2;x<=2;x++) {
      if(Math.abs(x)===2) cells.push([x,0,z,'bookshelf']);
      else if(x||z) cells.push([x,0,z,''],[x,1,z,'']);
    }
    if(place({id:'enchanting library',cells,reach:[[0,1]],feature:'enchanting'})) requested.enchanting=false;
  }
  // Bedrooms try their bed first; every room tries pieces in kit order and keeps the first fit.
  // Big rooms go round the kit again, so furniture keeps pace with floor area.
  const area=[...Array(x1-x0+1).keys()].reduce((t,i)=>t+[...Array(z1-z0+1).keys()].filter(j=>inRoom(x0+i,z0+j)).length,0);
  const rounds=1+Math.min(2,Math.floor(area/45));
  for(let round=0;round<rounds;round++) {
    const list=pieces(room.kind,m,r,room,()=>r.pick(m.plants));
    if(round===0&&requireBed&&!list.some(p=>p.bed)) list.unshift(...pieces('bedroom',m,r,room,()=>r.pick(m.plants)).filter(p=>p.bed));
    const order=round===0&&requireBed?[...list.filter(p=>p.bed),...list.filter(p=>!p.bed)]:list;
    groups.clear();
    // Later rounds add seating, tables and storage, never a second bed, pool or bar.
    if(round>0) for(const once of ['bed','pool','bar']) groups.add(once);
    // The main room gets a feature piece first: its kit's own, else a planter box, a hearth or a book wall.
    if(round===0&&requireBed) for(const p of order) if(p.bed&&place(p)) break;
    if(round===0&&requested?.storage) {
      const barrels:Piece={id:'storage rack',wall:true,feature:'storage',reach:[[0,1]],
        cells:[[0,0,0,'barrel[facing=@S]'],[0,1,0,'barrel[facing=@S]']]};
      while(requested.storage>0 && (place(barrels)||place({...barrels,wall:false}))) requested.storage-=2;
    }
    if(round===0&&room.main) for(const p of [...order.filter(p=>p.feature&&!p.bed),...pieces('feature',m,r,room,()=>r.pick(m.plants))]) if(p.feature&&place(p)) break;
    for(const p of order) place(p);
  }
  function rug(cells:[number,number][]) {
    const xs=cells.map(c=>c[0]), zs=cells.map(c=>c[1]);
    const a=Math.min(...xs), b=Math.max(...xs), c=Math.min(...zs), d=Math.max(...zs);
    for(const [x,z] of cells) {
      if(keepAir.has(key(x,z))||!inRoom(x,z)||g.get(x,y,z)!==''||!g.get(x,y-1,z)||g.get(x,y-1,z)==='water') continue;
      const edge=x===a||x===b||z===c||z===d;
      g.set(x,y,z,(edge?m.rug[0]:m.rug[1])+'_carpet','interior');
    }
  }
  // A central rug where the kit left open floor.
  if(!rugs) {
    const cx=(x0+x1)>>1, cz=(z0+z1)>>1, hw=Math.max(0,((x1-x0)>>1)-1), hd=Math.max(0,((z1-z0)>>1)-1);
    const cells:[number,number][]=[];
    for(let x=cx-hw;x<=cx+hw;x++) for(let z=cz-hd;z<=cz+hd;z++) cells.push([x,z]);
    if(cells.length>=2) rug(cells);
  }
  // Light: hang lanterns from the ceiling, on chains under a high roof, about one per sixteen cells.
  const lamps=Math.max(1,Math.round((x1-x0+1)*(z1-z0+1)/16));
  const spots:[number,number][]=[];
  const hx=Math.max(1,Math.ceil((x1-x0+1)/Math.ceil(Math.sqrt(lamps)))), hz=Math.max(1,Math.ceil((z1-z0+1)/Math.ceil(lamps/Math.ceil(Math.sqrt(lamps)))));
  for(let x=x0+(hx>>1);x<=x1;x+=hx) for(let z=z0+(hz>>1);z<=z1;z+=hz) spots.push([x,z]);
  let lit=0;
  for(const [x,z] of spots) {
    if(keepAir.has(key(x,z))) continue;
    const ly=y+Math.min(2,room.h-1);
    if(ly<=y+1&&!g.get(x,ly,z)) continue;
    let ceiling=0;
    for(let yy=ly+1;yy<=ly+10;yy++) if(g.get(x,yy,z)) { ceiling=yy; break; }
    if(!ceiling||g.get(x,ly,z)) continue;
    if(!hangable(g.get(x,ceiling,z))||/chain/.test(g.get(x,ceiling,z))) continue;
    let clear=true;
    for(let yy=ly;yy<ceiling;yy++) if(g.get(x,yy,z)) clear=false;
    if(!clear) continue;
    for(let yy=ceiling-1;yy>ly;yy--) g.set(x,yy,z,'iron_chain[axis=y]','interior');
    g.set(x,ly,z,'lantern[hanging=true]','interior');
    lit++;
  }
  // Narrow rooms take a torch on the wall instead of a lantern in the way.
  const solid=(s:string)=>!!s&&!/_stairs|_slab|_fence|_wall\[|glass|_pane|_door|_trapdoor|_leaves|ladder|lantern|torch|vine|_banner|bookshelf/.test(s);
  if(!lit) for(let x=x0;x<=x1&&!lit;x++) for(let z=z0;z<=z1&&!lit;z++) {
    if(keepAir.has(key(x,z))||!inRoom(x,z)||g.get(x,y+1,z)) continue;
    for(const d of bearings) {
      const bx=x-steps[d][0], bz=z-steps[d][1];
      if(inRoom(bx,bz)||!solid(g.get(bx,y+1,bz))) continue;
      g.set(x,y+1,z,'wall_torch[facing='+d+']','interior'); lit++; break;
    }
  }
  if(!lit) for(let x=x0;x<=x1&&!lit;x++) for(let z=z0;z<=z1&&!lit;z++) {
    if(g.get(x,y,z)!==''||reserved.has(key(x,z))||!g.get(x,y-1,z)) continue;
    const taken=new Set(used); taken.add(key(x,z));
    if(!connected(taken,[])) continue;
    g.set(x,y,z,'lantern','interior'); used.add(key(x,z)); lit++;
  }
  return {pieces:placedPieces,features,bed};
}
