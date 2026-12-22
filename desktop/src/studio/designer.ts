import { bearings, connects, steps, type Dir } from './blocks.ts';
import { accent } from './survival.ts';
import type { StudioBlock, StudioBrief, StudioPlan } from './types.ts';
import { random, shellCode, type Concept, type Feature, type FloorPattern, type InteriorPalette, type Random, type RoomKit } from './concept.ts';
import { furnishRoom, hangable, type Room, type RoomKind } from './interiors.ts';
import { auditPlan, type DesignFacts, type Opening, type RoomFact } from './audit.ts';

// Composes a Concept into blocks on an exact plot. Each volume carries walls, floors and a roof form.
// All pitched roofs share one height field, so wings, bays and dormers meet in valleys and hips.
type Role = StudioBlock['role'];
type Cell = {state:string; role:Role};
type Rect = {x0:number;z0:number;x1:number;z1:number};
type Kind = 'main'|'wing'|'tower'|'gate'|'wall'|'annex'|'dormer'|'bay'|'pavilion';
type RoofKind = 'gable'|'hip'|'gambrel'|'mansard'|'flat'|'battlement'|'cone'|'pyramid'|'spire';
type Skin = 'stone'|'timber'|'plaster'|'chalet';
type Vol = Rect & {
  round?:boolean; base:number; levels:number; sh:number; roof:RoofKind; ridge:'x'|'z'; pitch:number;
  eave:number; verge:number; skin:Skin; kind:Kind; win:Concept['windows']; cap?:boolean; rr?:Rect;
  windows:boolean; furnish:boolean; outward?:Dir; corbel?:boolean; merlons?:boolean;
};
/** A door in one wall of a volume. Cells run along the wall from (x,z). */
type Door = {x:number;z:number;w:number;vol:Vol;face?:Dir;fixed?:boolean};
type Garden = Rect & {style:'parterre'|'orchard'|'pond'|'kitchen'|'court'};
type Layout = {
  vols:Vol[]; door:Door; annexDoors:Door[]; gates:(Rect&{h:number})[]; courts:Rect[]; gardens:Garden[];
  chimneys:{x:number;z:number;from:number}[]; balconies:{vol:Vol;level:number;a:number;b:number;depth:number}[];
  porch?:{x0:number;x1:number;z:number;depth:number}; arcades:Rect[]; well?:{x:number;z:number};
  pathWidth:number; fence:boolean; hedge:boolean; doorways:Opening[];
};
const MAX_Y=110;
const back:Record<Dir,Dir>={north:'south',south:'north',east:'west',west:'east'};
const clamp=(n:number,lo:number,hi:number)=>Math.max(lo,Math.min(hi,n));
const odd=(n:number)=>n%2?n:n-1;
const top=(v:Vol)=>v.base+v.levels*v.sh;
const sloped=(roof:RoofKind)=>roof!=='flat'&&roof!=='battlement';

class Grid {
  readonly cells=new Map<number,Cell>();
  readonly w:number; readonly d:number;
  constructor(w:number,d:number){ this.w=w; this.d=d; }
  inside(x:number,y:number,z:number){ return x>=0&&z>=0&&y>=0&&x<this.w&&z<this.d&&y<MAX_Y; }
  key(x:number,y:number,z:number){ return x+64*(z+64*y); }
  get(x:number,y:number,z:number){ return this.inside(x,y,z)?this.cells.get(this.key(x,y,z))?.state??'':''; }
  role(x:number,y:number,z:number){ return this.inside(x,y,z)?this.cells.get(this.key(x,y,z))?.role:undefined; }
  set(x:number,y:number,z:number,state:string,role:Role){
    if(!this.inside(x,y,z)) return false;
    if(state) this.cells.set(this.key(x,y,z),{state,role}); else this.cells.delete(this.key(x,y,z));
    return true;
  }
  put(x:number,y:number,z:number,state:string,role:Role){
    return this.inside(x,y,z)&&!this.cells.has(this.key(x,y,z))&&this.set(x,y,z,state,role);
  }
}

// ---------------------------------------------------------------- materials
const woods=['oak','spruce','birch','jungle','acacia','dark_oak','mangrove','cherry','pale_oak','crimson','warped','bamboo'];
const stairable=new Set(['stone','cobblestone','mossy_cobblestone','stone_brick','mossy_stone_brick','granite','polished_granite',
  'diorite','polished_diorite','andesite','polished_andesite','cobbled_deepslate','polished_deepslate','deepslate_brick',
  'deepslate_tile','brick','mud_brick','sandstone','smooth_sandstone','red_sandstone','smooth_red_sandstone','prismarine',
  'prismarine_brick','dark_prismarine','nether_brick','red_nether_brick','quartz','smooth_quartz','purpur','blackstone',
  'polished_blackstone','polished_blackstone_brick','end_stone_brick','tuff','polished_tuff','tuff_brick','cut_copper',
  'exposed_cut_copper','weathered_cut_copper','oxidized_cut_copper','resin_brick',...woods]);
const walled=new Set(['cobblestone','mossy_cobblestone','stone_brick','mossy_stone_brick','granite','diorite','andesite',
  'cobbled_deepslate','polished_deepslate','deepslate_brick','deepslate_tile','brick','mud_brick','sandstone','red_sandstone',
  'prismarine','nether_brick','red_nether_brick','blackstone','polished_blackstone','polished_blackstone_brick',
  'end_stone_brick','tuff','polished_tuff','tuff_brick','resin_brick']);
function cut(block:string) {
  if(block==='quartz_block') return 'quartz';
  if(block==='purpur_block') return 'purpur';
  if(block.endsWith('_planks')) return block.slice(0,-7);
  return block.replace(/(brick|tile)s$/,'$1');
}
const stairOf=(block:string,fallback:string)=>stairable.has(cut(block))?cut(block)+'_stairs':fallback;
const slabOf=(block:string,fallback:string)=>stairable.has(cut(block))?cut(block)+'_slab':fallback;
const wallOf=(block:string,fallback:string)=>walled.has(cut(block))?cut(block)+'_wall':fallback;
const logOf=(wood:string)=>wood+(wood==='bamboo'?'_block':wood==='crimson'||wood==='warped'?'_stem':'_log');
const leafy=['oak','spruce','birch','jungle','acacia','dark_oak','mangrove','cherry','pale_oak'];
const light=/calcite|quartz|sandstone|white|birch|diorite|bone|snow|smooth_stone|end_stone/;
type Theme = StudioBrief['theme'];
// Seeded defaults for parts the brief leaves open. A named panel or tile always wins.
const roofSets:Record<Theme,{grand:string[];small:string[]}> = {
  hearth:{grand:['bricks','dark_oak_planks','deepslate_tiles','spruce_planks'],small:['dark_oak_planks','spruce_planks','bricks','mud_bricks']},
  tide:{grand:['dark_prismarine','deepslate_tiles','prismarine_bricks','cobbled_deepslate'],small:['deepslate_tiles','spruce_planks','dark_prismarine','cobbled_deepslate']},
  briar:{grand:['purpur_block','nether_bricks','crimson_planks','deepslate_tiles'],small:['crimson_planks','dark_oak_planks','mangrove_planks','purpur_block']},
};
// Stone and slate only. A timber roof reads wrong on a crenellated keep.
const masonryRoofs:Record<Theme,string[]> = {
  hearth:['deepslate_tiles','deepslate_tiles','bricks','cobbled_deepslate'], tide:['dark_prismarine','deepslate_tiles','deepslate_tiles','prismarine_bricks'],
  briar:['deepslate_tiles','nether_bricks','polished_blackstone_bricks','purpur_block'],
};
const stoneSets:Record<Theme,string[]> = {
  hearth:['stone_bricks','stone_bricks','tuff_bricks','deepslate_bricks'], tide:['stone_bricks','deepslate_bricks','polished_andesite','stone_bricks'],
  briar:['stone_bricks','polished_blackstone_bricks','deepslate_bricks','stone_bricks'],
};
const plasterSets:Record<Theme,string[]> = {
  hearth:['white_terracotta','calcite','smooth_sandstone','white_terracotta'], tide:['calcite','white_terracotta','smooth_quartz','calcite'],
  briar:['calcite','white_terracotta','smooth_quartz','calcite'],
};

type Mat = ReturnType<typeof materials>;
function materials(c:Concept, brief:StudioBrief, wood:string, r:Random, noise:(x:number,y:number,z:number)=>number) {
  const panel=brief.finish?.panel&&brief.finish.panel!=='mixed'?brief.finish.panel:undefined;
  const tile=brief.finish?.tile&&brief.finish.tile!=='mixed'?brief.finish.tile:undefined;
  const masonry=c.archetype==='castle'||c.archetype==='tower_house';
  const grand=masonry||c.archetype==='manor'||c.archetype==='courtyard';
  const theme=brief.theme;
  const plaster=r.pick(plasterSets[theme]);
  const brickManor=c.archetype==='manor'&&theme==='hearth'&&r.chance(.4);
  const wallBlock=panel??(masonry?r.pick(stoneSets[theme]):brickManor?'bricks':c.archetype==='courtyard'&&r.chance(.3)?r.pick(stoneSets[theme]):plaster);
  const weather=c.ornament==='plain'?.32:c.ornament==='trimmed'?.22:.16;
  const variants:Record<string,string[]>={stone_bricks:['mossy_stone_bricks','cracked_stone_bricks'],cobblestone:['mossy_cobblestone'],
    deepslate_bricks:['cracked_deepslate_bricks'],deepslate_tiles:['cracked_deepslate_tiles'],
    polished_blackstone_bricks:['cracked_polished_blackstone_bricks'],nether_bricks:['cracked_nether_bricks']};
  const stoneBlock=masonry||!light.test(wallBlock)&&!wallBlock.includes('terracotta')&&wallBlock!=='bricks'?wallBlock:r.pick(stoneSets[theme]);
  const stoneMix=variants[stoneBlock];
  // Weathering gathers at the foot of a wall and fades with height. Upper walls stay clean.
  const stone=(x:number,y:number,z:number)=>{
    if(!stoneMix) return stoneBlock;
    const fade=y<=2?1:y<=4?.4:y<=7?.12:.03;
    return noise(x,y,z)<weather*fade?stoneMix[y<=3?0:Math.floor(noise(z,x,y)*stoneMix.length)]!:stoneBlock;
  };
  const dark=/deepslate|blackstone/.test(stoneBlock);
  const base=dark?'cobbled_deepslate':stoneBlock==='cobblestone'?'stone_bricks':'cobblestone';
  const trim=dark?'polished_deepslate':stoneBlock==='tuff_bricks'?'polished_tuff':stoneBlock==='stone_bricks'||stoneBlock==='andesite'?'polished_andesite':'stone_bricks';
  const accentWood=accent(wood);
  const roofBlock=tile??(masonry?r.pick(masonryRoofs[theme]):r.pick(roofSets[theme][grand?'grand':'small']));
  const roofWood=roofBlock.endsWith('_planks');
  const verge=masonry&&!roofWood?cut(trim):roofWood?accent(cut(roofBlock)):accentWood===wood?accent(wood):accentWood;
  const leaf=leafy.includes(wood)?wood:'oak';
  const color=theme==='hearth'?'red':theme==='tide'?'cyan':'purple';
  const flowers=brief.garden==='rose'?['poppy','red_tulip','pink_tulip','oxeye_daisy','poppy']:
    brief.garden==='lavender'?['allium','cornflower','azure_bluet','blue_orchid','allium']:
    ['dandelion','orange_tulip','oxeye_daisy','cornflower','azure_bluet'];
  const paved=c.archetype==='castle'||c.archetype==='manor'||c.archetype==='courtyard';
  return {
    wallBlock, stone, stoneBlock, base, baseStair:stairOf(base,'cobblestone_stairs'), trim, trimStair:stairOf(trim,'stone_brick_stairs'), trimSlab:slabOf(trim,'stone_brick_slab'),
    trimWall:wallOf(trim,wallOf(base,'cobblestone_wall')), baseWall:wallOf(base,'cobblestone_wall'),
    infill:panel&&!masonry?panel:plaster, log:logOf(wood), planks:wood+'_planks',
    dark:accentWood, darkLog:logOf(accentWood), darkPlanks:accentWood+'_planks', darkStair:accentWood+'_stairs', darkSlab:accentWood+'_slab',
    roofFull:roofBlock, roofStair:stairOf(roofBlock,accentWood+'_stairs'), roofSlab:slabOf(roofBlock,accentWood+'_slab'),
    vergeStair:stairOf(verge,verge+'_stairs'), vergeSlab:slabOf(verge,verge+'_slab'), roofWood,
    floor:wood+'_planks', stoneFloor:'polished_andesite', door:(masonry?accentWood:wood)+'_door',
    fence:wood+'_fence', darkFence:accentWood+'_fence', shutter:accentWood+'_trapdoor', glass:'glass_pane',
    leaf:leaf+'_leaves[persistent=true]', trunk:logOf(leaf), flowers, banner:color+'_wall_banner',
    carpet:color+'_carpet', bed:(theme==='hearth'?'red':theme==='tide'?'light_blue':'magenta')+'_bed',
    path:(x:number,z:number)=>{
      const n=noise(x,0,z);
      if(c.archetype==='castle') return n<.45?'cobblestone':n<.72?'gravel':n<.9?'stone_bricks':'mossy_cobblestone';
      if(paved) return n<.7?'stone_bricks':n<.9?'polished_andesite':'cracked_stone_bricks';
      return n<.85?'dirt_path':'coarse_dirt';
    },
  };
}

// ---------------------------------------------------------------- geometry
function inFoot(v:Vol,x:number,z:number) {
  if(x<v.x0||x>v.x1||z<v.z0||z>v.z1) return false;
  if(!v.round) return true;
  const r=(v.x1-v.x0)/2, dx=x-(v.x0+r), dz=z-(v.z0+r);
  return dx*dx+dz*dz<=r*r+r*.6;
}
function isEdge(v:Vol,x:number,z:number) {
  return inFoot(v,x,z)&&bearings.some(d=>!inFoot(v,x+steps[d][0],z+steps[d][1]));
}
function sideOf(v:Vol,x:number,z:number):Dir|undefined {
  if(v.round) {
    const r=(v.x1-v.x0)/2, dx=x-(v.x0+r), dz=z-(v.z0+r);
    return Math.abs(dx)>=Math.abs(dz)?(dx<0?'west':'east'):(dz<0?'north':'south');
  }
  if(z===v.z0) return 'north';
  if(z===v.z1) return 'south';
  if(x===v.x0) return 'west';
  if(x===v.x1) return 'east';
}
function vol(x0:number,z0:number,x1:number,z1:number,o:Partial<Vol>={}):Vol {
  const rect={x0:Math.min(x0,x1),z0:Math.min(z0,z1),x1:Math.max(x0,x1),z1:Math.max(z0,z1)};
  return {base:0,levels:1,sh:4,roof:'gable',ridge:rect.x1-rect.x0>=rect.z1-rect.z0?'x':'z',pitch:1,eave:1,verge:1,
    skin:'timber',kind:'main',win:'paired',windows:true,furnish:true,...o,...rect};
}
/** The parent's style without its position or footprint. */
function style(p:Vol):Partial<Vol> {
  return {levels:p.levels,sh:p.sh,roof:p.roof,pitch:p.pitch,eave:p.eave,verge:p.verge,skin:p.skin,win:p.win,merlons:p.merlons};
}

// ---------------------------------------------------------------- layouts
type Ctx = {W:number;D:number;c:Concept;r:Random;west:boolean;skin:Skin;sh:number;has:(f:Feature)=>boolean};

function layout(door:Door, extra:Partial<Layout>={}):Layout {
  return {vols:[door.vol],door,annexDoors:[],gates:[],courts:[],gardens:[],chimneys:[],balconies:[],arcades:[],
    pathWidth:1,fence:false,hedge:false,doorways:[],...extra};
}
const roofFor=(c:Concept):RoofKind=>c.roof==='cross_gable'?'gable':c.roof;
const capRoof=(c:Concept):RoofKind=>c.cap==='battlement'?'battlement':c.cap;
const centerDoor=(v:Vol):Door=>({x:(v.x0+v.x1)>>1,z:v.z0,w:(v.x1-v.x0)%2===1&&v.x1-v.x0>=7?2:1,vol:v});

/** A front gable bay or entrance pavilion on the door axis. Its roof runs back into the parent ridge. */
function frontBay(p:Vol, width:number, depth:number, extra:Partial<Vol>={}):Vol {
  const w=odd(clamp(width,3,p.x1-p.x0-2)), cx=(p.x0+p.x1)>>1, half=(w-1)/2;
  const b=vol(cx-half,p.z0-depth,cx+half,p.z0,{...style(p),kind:'bay',ridge:'z',roof:'gable',furnish:false,...extra});
  b.rr={x0:b.x0-b.eave,z0:Math.max(0,b.z0-b.verge),x1:b.x1+b.eave,z1:(p.z0+p.z1)>>1};
  return b;
}
/** A wing sharing one wall line with its parent. Its roof runs into the parent toward the ridge. */
function wing(p:Vol, x0:number,z0:number,x1:number,z1:number, o:Partial<Vol>={}):Vol {
  const w=vol(x0,z0,x1,z1,{...style(p),kind:'wing',...o});
  w.ridge=o.ridge??((w.x1-w.x0)>=(w.z1-w.z0)?'x':'z');
  const pr:Rect={x0:w.x0,z0:w.z0,x1:w.x1,z1:w.z1};
  const pmx=(p.x0+p.x1)>>1, pmz=(p.z0+p.z1)>>1;
  if(w.ridge==='z') {
    pr.x0-=w.eave; pr.x1+=w.eave;
    if(w.z1<=p.z0) { pr.z1=pmz; pr.z0-=w.verge; } else if(w.z0>=p.z1) { pr.z0=pmz; pr.z1+=w.verge; }
    else { pr.z0-=w.verge; pr.z1+=w.verge; }
  } else {
    pr.z0-=w.eave; pr.z1+=w.eave;
    if(w.x1<=p.x0) { pr.x1=pmx; pr.x0-=w.verge; } else if(w.x0>=p.x1) { pr.x0=pmx; pr.x1+=w.verge; }
    else { pr.x0-=w.verge; pr.x1+=w.verge; }
  }
  w.rr=pr;
  return w;
}
function towerAt(ctx:Ctx, cx:number, cz:number, size:number, levels:number, o:Partial<Vol>={}):Vol {
  const capped=o.roof??capRoof(ctx.c);
  const round=o.round??(size%2===1&&size>=5&&capped!=='pyramid'&&ctx.r.chance(capped==='cone'?.8:.5));
  const lo=(size-1)>>1;
  return vol(cx-lo,cz-lo,cx-lo+size-1,cz-lo+size-1,{kind:'tower',levels,sh:ctx.sh,skin:'stone',
    pitch:capped==='spire'?3:capped==='pyramid'?(size>=5&&ctx.r.chance(.5)?2:1):2,eave:capped==='battlement'?0:1,verge:1,cap:true,
    win:'slit',furnish:false,corbel:capped==='battlement'&&ctx.c.ornament!=='plain',merlons:true,...o,
    roof:!round&&capped==='cone'?'pyramid':capped,round});
}

function generic(ctx:Ctx):Layout {
  const {W,D,c,r,west,has,sh}=ctx;
  const arch=c.archetype;
  const manor=arch==='manor', chalet=arch==='chalet', longhouse=arch==='longhouse', cottage=arch==='cottage';
  const m=W>=24?3:W>=13?2:1;
  const front=D>=40?Math.min(9,Math.floor(D*.16)):D>=16?Math.min(5,Math.floor(D*.22)):D>=10?2:1;
  const rear=D>=24?3:D>=14?2:1;
  const aw=W-2*m, ad=D-front-rear;
  let storeys=clamp(c.storeys,manor||chalet?2:1,manor||chalet?3:2);
  if(aw<7) storeys=Math.min(storeys,2);
  if(cottage&&aw<9) storeys=1;
  const roof=roofFor(c);
  let mw:number, md:number, ridge:'x'|'z'='x';
  if(longhouse) {
    if(ad>aw*1.2) { ridge='z'; mw=odd(clamp(Math.round(aw*.6),7,Math.min(aw,11))); md=clamp(Math.round(ad*(.5+r.next()*.3)),Math.min(ad,mw+2),Math.min(ad,45)); }
    else { mw=clamp(Math.round(aw*(.65+r.next()*.3)),Math.min(aw,11),Math.min(aw,45)); md=odd(clamp(Math.round(ad*.6),Math.min(ad,7),Math.min(ad,11))); }
  } else if(chalet) {
    ridge='z'; mw=odd(clamp(Math.round(aw*(.6+r.next()*.3)),Math.min(aw,7),Math.min(aw,15))); md=clamp(mw+r.int(-1,3),Math.min(ad,7),Math.min(ad,15));
  } else if(manor) {
    mw=odd(clamp(Math.round(aw*(.75+r.next()*.25)),Math.min(aw,9),Math.min(aw,29))); md=odd(clamp(r.pick([9,9,11]),Math.min(ad,7),Math.min(ad,11)));
  } else {
    const share=aw<=9?1:.65+r.next()*.3;
    mw=odd(clamp(Math.round(aw*share),Math.min(aw,5),Math.min(aw,13))); md=odd(clamp(Math.round(mw*(.6+r.next()*.25)),Math.min(ad,5),Math.min(ad,9)));
  }
  const spare=ad-md;
  const wingy=c.massing==='u'||c.massing==='l'||c.massing==='t';
  const wingLen=wingy?clamp(Math.round(spare*(.45+r.next()*.35)),0,manor?24:longhouse?14:10):0;
  const forward=c.massing==='u'&&wingLen>=5&&r.chance(.45);
  const shift=c.massing==='cluster'&&aw-mw>=8?(west?-1:1)*Math.floor((aw-mw)/2):0;
  const x0=Math.floor((W-mw)/2)+shift, z0=front+(forward?wingLen:0);
  const pitch=roof==='gambrel'||roof==='mansard'?1:chalet?(r.chance(.6)?.5:1):manor&&mw>=19&&roof==='hip'&&r.chance(.25)?.5:1;
  const main=vol(x0,z0,x0+mw-1,z0+md-1,{levels:storeys,sh,roof,ridge,pitch,skin:ctx.skin,win:c.windows,
    verge:chalet?2:1,eave:chalet&&pitch===1?2:1});
  const L=layout(centerDoor(main),{pathWidth:manor?3:1,fence:!manor&&m>=2&&r.chance(.7),hedge:manor&&m>=2});
  const vols=L.vols;
  // Entrance projections on the door axis.
  if(c.roof==='cross_gable'&&ridge==='x'&&mw>=9&&main.z0>=4) {
    const bay=frontBay(main,mw>=17?7:5,Math.min(main.z0-2,r.int(2,3)));
    vols.push(bay); L.door=centerDoor(bay);
  } else if(manor&&mw>=13&&main.z0>=4) {
    const hip=r.chance(.5);
    const pav=frontBay(main,mw>=21?7:5,Math.min(main.z0-2,2),{roof:hip?'hip':'gable',
      levels:main.levels+(c.ornament==='ornate'&&r.chance(.6)?1:0)});
    if(hip) pav.rr={x0:pav.x0-1,z0:Math.max(0,pav.z0-1),x1:pav.x1+1,z1:pav.z1+1};
    vols.push(pav); L.door=centerDoor(pav);
  } else if(c.roof==='cross_gable'&&ridge==='z'&&aw>=mw+2) {
    const cz=(main.z0+main.z1)>>1, half=Math.max(2,(Math.min(md,7)-1)>>1);
    vols.push(wing(main,main.x0-1,cz-half,main.x1+1,cz+half,{ridge:'x',levels:main.levels,pitch:1,eave:1,verge:1}));
  }
  // Wings.
  const ww=odd(clamp(md-2+r.int(0,2),5,manor?11:7));
  const wingRoof:RoofKind=roof==='mansard'?'hip':roof;
  const wingLevels=Math.max(1,main.levels-(r.chance(.35)?1:0));
  const wings:Vol[]=[];
  const addWing=(left:boolean,len:number,north:boolean,width=ww,center=false)=>{
    const wx0=center?((main.x0+main.x1)>>1)-((width-1)>>1):left?main.x0:main.x1-width+1;
    const a=north?main.z0-len:main.z1, b=north?main.z0:main.z1+len;
    const w=wing(main,wx0,a,wx0+width-1,b,{ridge:'z',levels:wingLevels,roof:wingRoof,pitch:wingRoof==='gambrel'?1:main.pitch===.5?.5:1});
    vols.push(w); wings.push(w);
  };
  if(wingLen>=4&&mw>=2*ww+3) {
    if(c.massing==='u') { addWing(true,wingLen,forward); addWing(false,wingLen,forward); }
    else if(c.massing==='l') addWing(west,wingLen,false);
  }
  if(wingLen>=4&&c.massing==='t') addWing(false,wingLen,false,odd(clamp(ww,5,mw-4)),true);
  if(c.massing==='l'&&!wings.length&&mw>=ww+2&&spare>=4) addWing(west,clamp(spare-1,3,8),false);
  // Outbuildings fill the larger leftover region and keep a yard around them.
  if(c.massing==='cluster') {
    const spots:Rect[]=[];
    // Keep a three-block yard between buildings so each outbuilding door has a clear approach.
    if(shift) spots.push(shift>0?{x0:m,z0:main.z0,x1:main.x0-4,z1:D-1-rear}:{x0:main.x1+4,z0:main.z0,x1:W-1-m,z1:D-1-rear});
    if(D-1-rear-(main.z1+4)>=5) spots.push({x0:m,z0:main.z1+4,x1:W-1-m,z1:D-1-rear});
    for(const s of spots.slice(0,2)) {
      const w=Math.min(s.x1-s.x0+1,r.int(5,9)), d=Math.min(s.z1-s.z0+1,r.int(5,8));
      if(w<5||d<5) continue;
      const ax=s.x0+Math.floor((s.x1-s.x0+1-w)/2), az=s.z0;
      const annex=vol(ax,az,ax+w-1,az+d-1,{kind:'annex',levels:1,sh:4,roof:r.pick(['gable','gable','hip','gambrel'] as const),
        skin:ctx.skin==='plaster'?'timber':ctx.skin==='chalet'?'timber':ctx.skin,win:'paired',pitch:1,furnish:true});
      vols.push(annex); L.annexDoors.push(centerDoor(annex));
    }
  }
  // Corner towers on the outer front corners.
  const towers=aw<11?0:Math.min(c.towers,manor?2:1);
  if(towers>0) {
    const anchor=forward&&wings.length===2?wings:[main];
    const size=manor&&mw>=17?5:3;
    const xs=towers>=2?[anchor[0]!.x0,anchor[anchor.length-1]!.x1]:[west?anchor[0]!.x0:anchor[anchor.length-1]!.x1];
    for(const x of xs) vols.push(towerAt(ctx,x,anchor[0]!.z0,size,Math.max(...anchor.map(a=>a.levels))+1,
      {skin:ctx.skin==='timber'||ctx.skin==='chalet'?'stone':ctx.skin}));
  }
  // Dormers on the front slope.
  if(has('dormers')&&main.ridge==='x'&&['gable','hip','gambrel','mansard'].includes(main.roof)&&mw>=9) {
    const count=clamp(Math.floor((mw-3)/6),1,4);
    const gap=(mw-1)/(count+1);
    for(let i=1;i<=count;i++) {
      const x=Math.round(main.x0+gap*i);
      if(L.door.vol!==main&&Math.abs(x-L.door.x)<=(L.door.vol.x1-L.door.vol.x0)/2+2) continue;
      if(wings.some(w=>x>=w.x0-1&&x<=w.x1+1&&w.z1<=main.z0)) continue;
      const d=vol(x-1,main.z0,x+1,main.z0+2,{kind:'dormer',base:top(main),levels:1,sh:2,roof:'gable',ridge:'z',pitch:1,
        eave:1,verge:0,skin:ctx.skin==='chalet'?'timber':ctx.skin,win:'tall',furnish:false});
      d.rr={x0:x-2,z0:main.z0-1,x1:x+2,z1:main.z0+3};
      vols.push(d);
    }
  }
  if(has('chimney')) {
    const cz=(main.z0+main.z1)>>1;
    const gableEnd=main.ridge==='x'&&(main.roof==='gable'||main.roof==='gambrel');
    const ends=manor&&c.ornament!=='plain'?[main.x0-1,main.x1+1]:[west?main.x1+1:main.x0-1];
    for(const x of ends) {
      if(gableEnd&&x>=0&&x<W&&!vols.some(v=>inFoot(v,x,cz))) L.chimneys.push({x,z:cz,from:1});
      else if(main.ridge==='z'&&x>=0&&x<W) L.chimneys.push({x,z:cz,from:1});
      else L.chimneys.push({x:x<main.x0?main.x0+2:main.x1-2,z:cz,from:top(main)});
    }
  }
  if(has('porch')&&L.door.z>=3&&!L.door.vol.cap) L.porch={x0:L.door.x-1,x1:L.door.x+L.door.w,z:L.door.z,depth:2};
  if((has('balcony')||chalet)&&main.levels>=2) {
    const host=L.door.vol;
    const depth=chalet&&host.z0>=4?2:1;
    if(host.z0-depth>=1) L.balconies.push({vol:host,level:1,a:host.x0+(host===main?1:0),b:host.x1-(host===main?1:0),depth});
  }
  if(has('bay')&&main.z0>=4) {
    for(const x of [main.x0+3,main.x1-3]) {
      if(mw<13||Math.abs(x-L.door.x)<=3||vols.some(v=>v!==main&&v.kind!=='dormer'&&x+1>=v.x0-1&&x-1<=v.x1+1&&v.z1<=main.z0)) continue;
      vols.push(vol(x-1,main.z0-2,x+1,main.z0,{kind:'bay',levels:1,sh:main.sh,roof:'hip',pitch:1,eave:0,verge:0,
        skin:ctx.skin==='chalet'||ctx.skin==='timber'?'plaster':ctx.skin,win:'tall',furnish:false}));
    }
  }
  // Gardens fill what the buildings leave.
  const builtTo=Math.max(...vols.map(v=>v.z1));
  if(D-1-rear-(builtTo+3)>=5&&c.massing!=='cluster') {
    L.gardens.push({x0:m,z0:builtTo+3,x1:W-1-m,z1:D-1-rear,
      style:manor?'parterre':r.pick(cottage||longhouse?['orchard','kitchen','pond'] as const:['orchard','pond'] as const)});
  }
  if(forward&&wings.length===2) L.gardens.push({x0:wings[0]!.x1+2,z0:wings[0]!.z0+1,x1:wings[1]!.x0-2,z1:main.z0-2,style:'court'});
  return L;
}

function keepRoofOf(c:Concept):RoofKind { return c.roof==='flat'?'battlement':c.roof==='cross_gable'||c.roof==='gambrel'?'gable':c.roof; }

function castle(ctx:Ctx):Layout {
  const {W,D,c,r,west,has,sh}=ctx;
  const small=Math.min(W,D);
  const keepRoof=keepRoofOf(c);
  const keepOf=(x0:number,z0:number,x1:number,z1:number)=>vol(x0,z0,x1,z1,{levels:clamp(c.storeys,2,4),sh,roof:keepRoof,skin:'stone',
    win:c.windows,eave:0,pitch:1,merlons:true,corbel:c.ornament!=='plain'&&keepRoof==='battlement'});
  const turretCap:RoofKind=c.cap==='cone'?'pyramid':capRoof(c);
  if(small<11) {
    const kw=odd(W-2), kd=Math.min(D-3,15);
    const keep=keepOf(1,D-1-kd,kw,D-2);
    const L=layout(centerDoor(keep));
    if(c.towers>=2&&kw>=7) for(const x of [keep.x0+1,keep.x1-1]) L.vols.push(towerAt(ctx,x,keep.z0+1,3,keep.levels+1,{round:false,roof:turretCap}));
    return L;
  }
  if(small<19) {
    // Keep at the back, a walled forecourt and a gate on the street. One free row keeps every face visible.
    const kw=odd(W-4), kd=clamp(Math.round(D*(.45+r.next()*.1)),7,Math.min(15,D-8));
    const keep=keepOf(2,D-2-kd,1+kw,D-2);
    const hW=5, gx=(keep.x0+keep.x1)>>1;
    const vols:Vol[]=[keep];
    const wall=(a:Rect,outward:Dir)=>vol(a.x0,a.z0,a.x1,a.z1,{kind:'wall',levels:1,sh:hW,roof:'battlement',skin:'stone',windows:false,
      furnish:false,outward,merlons:true,eave:0});
    const wx0=keep.x0, wx1=keep.x1, wz=2;
    vols.push(wall({x0:wx0,z0:wz,x1:wx1,z1:wz},'north'),wall({x0:wx0,z0:wz,x1:wx0,z1:keep.z0},'west'),wall({x0:wx1,z0:wz,x1:wx1,z1:keep.z0},'east'));
    for(const x of [wx0,wx1]) vols.push(towerAt(ctx,x,wz,3,2,{round:false,roof:turretCap}));
    if(wx1-wx0>=12) vols.push(vol(gx-2,wz-1,gx+2,wz+1,{kind:'gate',levels:2,sh,roof:'battlement',skin:'stone',win:'slit',merlons:true,eave:0,
      furnish:false,corbel:c.ornament==='ornate'}));
    if(c.towers>=4&&kw>=9) for(const x of [keep.x0+1,keep.x1-1]) vols.push(towerAt(ctx,x,keep.z1-1,3,keep.levels+1,{round:false,roof:turretCap}));
    const L=layout(centerDoor(keep),{vols,gates:[{x0:gx-1,x1:gx+1,z0:wz-1,z1:wz+1,h:4}],courts:[{x0:wx0+1,z0:wz+1,x1:wx1-1,z1:keep.z0-2}],pathWidth:3});
    if(has('chimney')) L.chimneys.push({x:keep.x1-2,z:(keep.z0+keep.z1)>>1,from:top(keep)});
    return L;
  }
  // A curtain wall with corner towers, a gatehouse and a keep. Long plots add an inner ward.
  const t=small>=23?2:1, hW=c.ornament==='ornate'?7:6;
  const ts=small>=36?9:small>=24?7:5;
  const inset=(ts>>1)+1;
  const x0=inset, x1=W-1-inset, z0=inset, z1=D-1-inset;
  const wallVol=(a:Rect,outward:Dir)=>vol(a.x0,a.z0,a.x1,a.z1,{kind:'wall',levels:1,sh:hW,roof:'battlement',skin:'stone',
    windows:false,furnish:false,outward,merlons:true,eave:0});
  const vols:Vol[]=[];
  vols.push(wallVol({x0,z0,x1,z1:z0+t-1},'north'),wallVol({x0,z0:z1-t+1,x1,z1},'south'),
    wallVol({x0,z0,x1:x0+t-1,z1},'west'),wallVol({x0:x1-t+1,z0,x1,z1},'east'));
  const levels=Math.ceil((hW+r.int(4,7))/sh);
  for(const [x,z] of [[x0,z0],[x1,z0],[x0,z1],[x1,z1]] as const) vols.push(towerAt(ctx,x,z,ts,levels));
  const gx=W>>1;
  const gates:Layout['gates']=[];
  const gateBlock=(z:number)=>{
    const gw=c.ornament==='plain'?5:7, half=gw>>1;
    vols.push(vol(gx-half,Math.max(0,z-1),gx+half,z+t,{kind:'gate',levels:Math.ceil((hW+3)/sh),sh,roof:'battlement',skin:'stone',win:'slit',
      merlons:true,eave:0,furnish:false,corbel:c.ornament==='ornate'&&z>=2}));
    gates.push({x0:gx-1,x1:gx+1,z0:Math.max(0,z-1),z1:z+t,h:4});
    const gs=5, room=(x1-x0)-2*ts-gw;
    if(room>=2*gs+4&&(has('gatehouse')||c.ornament==='ornate')) {
      for(const x of [gx-half-1-(gs>>1),gx+half+1+(gs>>1)]) vols.push(towerAt(ctx,x,z+((t-1)>>1),gs,Math.ceil((hW+3)/sh)+1,{round:false}));
    }
  };
  gateBlock(z0);
  let inner=z0;
  const longPlot=D>=40&&(z1-z0)>=1.7*(x1-x0);
  if(longPlot) {
    inner=z0+Math.round((z1-z0)*(.38+r.next()*.08));
    vols.push(wallVol({x0,z0:inner,x1,z1:inner+t-1},'north'));
    for(const x of [x0,x1]) vols.push(towerAt(ctx,x,inner+((t-1)>>1),Math.max(5,ts-2),levels,{round:c.cap!=='pyramid'}));
    gateBlock(inner);
  } else if(c.towers>4&&Math.max(W,D)>=30) {
    const mid=Math.round((z0+z1)/2);
    for(const x of [x0,x1]) vols.push(towerAt(ctx,x,mid,Math.max(5,ts-2),levels));
  }
  // Keep at the far end of the inner ward.
  const iw=x1-x0-1-2*t, id=z1-(inner+t)-1;
  const kw=odd(clamp(Math.round(iw*(.5+r.next()*.25)),7,Math.min(iw-2,17)));
  const kd=clamp(Math.round(Math.min(id*.5,kw*(.8+r.next()*.3))),7,Math.min(id-6,15));
  const kx=Math.floor((W-kw)/2)+(c.massing==='l'||c.massing==='cluster'?(west?-1:1)*Math.max(0,Math.floor((iw-kw)/2)-2):0);
  const kz=z1-t-kd;
  const keep=keepOf(kx,kz,kx+kw-1,kz+kd-1);
  vols.push(keep);
  if(c.ornament!=='plain'&&kw>=9&&c.towers>=3) for(const x of [keep.x0,keep.x1]) vols.push(towerAt(ctx,x,keep.z0,3,keep.levels+1,{round:false,roof:turretCap}));
  const L=layout(centerDoor(keep),{vols,gates,courts:[{x0:x0+t,z0:z0+t,x1:x1-t,z1:z1-t}],pathWidth:3});
  // Halls along the walls of the ward.
  const halls=c.massing==='u'?2:c.massing==='single'?0:1;
  const ward={z0:(longPlot?inner+t:z0+t)+(ts>>1)+1,z1:kz-3};
  for(let i=0;i<halls;i++) {
    const hw=iw>=21?7:5, left=i===0?west:!west;
    const hx0=left?x0+t:x1-t-hw+1;
    if(ward.z1-ward.z0<7||iw<15) break;
    const len=clamp(Math.round((ward.z1-ward.z0)*(.6+r.next()*.3)),7,30);
    vols.push(vol(hx0,ward.z0,hx0+hw-1,ward.z0+len-1,{kind:'annex',levels:clamp(c.storeys-1,1,2),sh,roof:'gable',ridge:'z',pitch:1,
      eave:1,verge:0,skin:'stone',win:c.windows==='slit'?'arched':c.windows,furnish:true}));
  }
  if(longPlot) {
    // Stables in the outer ward.
    const oz0=z0+t+(ts>>1)+1, oz1=inner-(ts>>1)-2;
    if(oz1-oz0>=6&&iw>=15) {
      const bw=5, bx=west?x1-t-bw+1:x0+t;
      vols.push(vol(bx,oz0,bx+bw-1,oz1,{kind:'annex',levels:1,sh:4,roof:'gable',ridge:'z',pitch:1,eave:1,verge:0,skin:'timber',
        win:'paired',furnish:true}));
    }
    L.well={x:west?x0+t+4:x1-t-4,z:(z0+inner)>>1};
  } else if(id-kd>=10) L.well={x:west?x1-t-3:x0+t+3,z:(z0+kz)>>1};
  if(has('chimney')) L.chimneys.push({x:keep.x1-2,z:(keep.z0+keep.z1)>>1,from:top(keep)});
  return L;
}

function towerHouse(ctx:Ctx):Layout {
  const {W,D,c,r,west,has}=ctx;
  const m=W>=13?2:1, front=D>=14?3:1, rear=D>=14?2:1;
  const aw=W-2*m, ad=D-front-rear;
  const wantHall=c.massing!=='single';
  let size=clamp(Math.min(aw,ad),5,9);
  if(wantHall&&aw<size+6) size=aw>=14?clamp(aw-7,5,9):ad>=12?clamp(Math.min(size,ad-7),5,9):size;
  const round=c.cap==='cone'||c.cap==='spire'?r.chance(.7):false;
  if(round&&size%2===0) size--;
  const hall=wantHall&&aw-size>=6&&ad>=5;
  const behind=wantHall&&!hall&&ad-size>=7;
  const tx=hall?(west?m:W-m-size):Math.floor((W-size)/2);
  const tz=front+(behind?0:Math.max(0,Math.floor((ad-size)/(hall?3:2))));
  const cap=capRoof(c);
  const tw=vol(tx,tz,tx+size-1,tz+size-1,{kind:'main',round,levels:clamp(c.storeys+1,3,5),sh:ctx.sh,
    roof:!round&&cap==='cone'?'pyramid':cap,pitch:cap==='spire'?3:cap==='pyramid'?1:2,eave:cap==='battlement'?0:1,skin:'stone',win:c.windows,
    cap:true,merlons:true,corbel:cap==='battlement'&&c.ornament!=='plain'});
  const L=layout({x:(tw.x0+tw.x1)>>1,z:tw.z0,w:1,vol:tw},{fence:m>=2&&r.chance(.5)});
  if(hall) {
    const hw=Math.min(aw-size+1,clamp(Math.round(size*1.6),7,15));
    const hd=odd(clamp(size-2,5,9));
    const hx0=west?tw.x1:tw.x0-hw+1, hz0=tw.z0+((size-hd)>>1);
    const hroof:RoofKind=c.roof==='flat'?'flat':c.roof==='cross_gable'?'gable':c.roof;
    const h=vol(hx0,hz0,hx0+hw-1,hz0+hd-1,{kind:'wing',levels:clamp(c.storeys-1,1,2),sh:ctx.sh,roof:hroof,ridge:'x',pitch:1,
      skin:c.ornament==='plain'?'stone':r.pick(['stone','timber','plaster'] as const),win:c.windows==='slit'?'paired':c.windows});
    h.rr={x0:h.x0-1,z0:h.z0-1,x1:h.x1+1,z1:h.z1+1};
    if(h.z0>=2) {
      L.vols.push(h); L.door=centerDoor(h);
      if(has('chimney')) L.chimneys.push({x:west?h.x1+1:h.x0-1,z:(h.z0+h.z1)>>1,from:1});
    }
  }
  if(behind) {
    const hw=odd(clamp(size-2,5,Math.min(aw,9)));
    const len=clamp(Math.round((ad-size)*(.6+r.next()*.3)),5,16);
    const hx0=((tw.x0+tw.x1)>>1)-((hw-1)>>1);
    const h=vol(hx0,tw.z1,hx0+hw-1,tw.z1+len,{kind:'wing',levels:clamp(c.storeys-1,1,2),sh:ctx.sh,roof:c.roof==='flat'?'flat':'gable',ridge:'z',
      pitch:1,skin:c.ornament==='plain'?'stone':r.pick(['stone','timber','plaster'] as const),win:c.windows==='slit'?'paired':c.windows});
    h.rr={x0:h.x0-1,z0:h.z0,x1:h.x1+1,z1:h.z1+1};
    L.vols.push(h);
    if(has('chimney')) L.chimneys.push({x:h.x0-1,z:(h.z0+h.z1)>>1,from:1});
  }
  if(c.towers>=2&&!tw.round&&size>=7) {
    L.vols.push(towerAt(ctx,west?tw.x0:tw.x1,tw.z1,3,tw.levels+1,{round:false,roof:cap==='battlement'?'battlement':'pyramid'}));
  }
  if(c.massing==='cluster'&&D-rear-1-(tw.z1+3)>=5) {
    const s=vol(west?W-m-7:m,tw.z1+3,west?W-m-1:m+6,Math.min(D-rear-1,tw.z1+8),{kind:'annex',levels:1,roof:'gable',skin:'timber',furnish:true});
    if(s.z1-s.z0>=4&&s.x0>=0) { L.vols.push(s); L.annexDoors.push(centerDoor(s)); }
  }
  if(has('balcony')&&tw.z0>=2&&!tw.round) L.balconies.push({vol:tw,level:tw.levels-1,a:tw.x0+1,b:tw.x1-1,depth:1});
  const builtTo=Math.max(...L.vols.map(v=>v.z1));
  if(D-1-rear-(builtTo+3)>=5) L.gardens.push({x0:m,z0:builtTo+3,x1:W-1-m,z1:D-1-rear,style:r.pick(['orchard','pond','kitchen'] as const)});
  return L;
}

function courtyard(ctx:Ctx):Layout {
  const {W,D,c,r,has}=ctx;
  const m=W>=24?2:1, front=D>=24?3:2, rear=D>=20?2:1;
  const X0=m, X1=W-1-m, Z0=front;
  let Z1=D-1-rear;
  // Very deep plots keep a square-ish court and leave a garden behind it.
  if(Z1-Z0>1.5*(X1-X0)) Z1=Z0+Math.round(1.35*(X1-X0));
  const rd=odd(clamp(Math.round(Math.min(X1-X0,Z1-Z0)*.26),5,9));
  if(X1-X0+1<2*rd+3||Z1-Z0+1<2*rd+3) return generic({...ctx,c:{...c,archetype:'manor',massing:'u'}});
  const storeys=clamp(c.storeys,1,3);
  const roof:RoofKind=c.roof==='flat'?'flat':c.roof==='cross_gable'||c.roof==='gambrel'?'gable':c.roof==='mansard'?'hip':c.roof;
  const skin=ctx.skin;
  const o:Partial<Vol>={levels:storeys,sh:ctx.sh,roof,skin,win:c.windows,pitch:roof==='hip'&&rd>=9?.5:1,merlons:has('battlements')};
  const north=vol(X0,Z0,X1,Z0+rd-1,{...o,ridge:'x'});
  const south=vol(X0,Z1-rd+1,X1,Z1,{...o,ridge:'x',kind:'wing'});
  const westR=vol(X0,Z0+rd-1,X0+rd-1,Z1-rd+1,{...o,ridge:'z',kind:'wing'});
  const eastR=vol(X1-rd+1,Z0+rd-1,X1,Z1-rd+1,{...o,ridge:'z',kind:'wing'});
  const mid=(a:number,b:number)=>(a+b)>>1;
  westR.rr={x0:X0-1,z0:mid(Z0,Z0+rd-1),x1:X0+rd,z1:mid(Z1-rd+1,Z1)};
  eastR.rr={x0:X1-rd,z0:mid(Z0,Z0+rd-1),x1:X1+1,z1:mid(Z1-rd+1,Z1)};
  const vols=[north,south,westR,eastR];
  const gx=W>>1;
  const court={x0:X0+rd,z0:Z0+rd,x1:X1-rd,z1:Z1-rd};
  const L=layout({x:gx-1,z:Z0,w:2,vol:north},{vols,courts:[court],pathWidth:3,hedge:m>=2,
    gates:[{x0:gx-1,x1:gx,z0:Z0,z1:Z0+rd-1,h:Math.min(3,ctx.sh-1)}]});
  if(c.towers>0) {
    const corners:[number,number][]=[[X0,Z0],[X1,Z0],[X0,Z1],[X1,Z1]];
    for(const [x,z] of corners.slice(0,c.towers>=4?4:c.towers>=2?2:1)) {
      vols.push(vol(x===X0?x:x-rd+1,z===Z0?z:z-rd+1,x===X0?x+rd-1:x,z===Z0?z+rd-1:z,{kind:'pavilion',levels:storeys+1,sh:ctx.sh,
        roof:c.cap==='battlement'?'battlement':'pyramid',pitch:1,eave:1,skin:skin==='timber'?'plaster':skin,win:c.windows,cap:true,
        furnish:false,merlons:true}));
    }
  }
  // A raised gatehouse projects from the street range and carries the entrance.
  if((has('gatehouse')||c.ornament==='ornate')&&Z0>=3) {
    const crenel=has('battlements')||c.cap==='battlement';
    const gh=vol(gx-3,Z0-2,gx+2,Z0+rd-1,{kind:'pavilion',levels:storeys+1,sh:ctx.sh,roof:crenel?'battlement':'hip',pitch:1,eave:crenel?0:1,
      skin:crenel?'stone':skin==='timber'?'plaster':skin,win:c.windows,furnish:false,merlons:crenel,corbel:crenel&&c.ornament!=='plain'});
    vols.push(gh);
    L.gates[0]!.z0=gh.z0;
    L.door={x:gx-1,z:gh.z0,w:2,vol:gh};
  }
  // Every range opens onto the court.
  const cz=mid(court.z0,court.z1), cx=mid(court.x0,court.x1);
  L.annexDoors.push({x:westR.x1,z:cz,w:1,vol:westR,face:'east',fixed:true},{x:eastR.x0,z:cz,w:1,vol:eastR,face:'west',fixed:true},
    {x:cx,z:south.z0,w:1,vol:south,face:'north',fixed:true});
  for(const x of [court.x0+1,court.x1-1]) if(Math.abs(x-gx)>2) L.annexDoors.push({x,z:north.z1,w:1,vol:north,face:'south',fixed:true});
  if((has('arcade')||c.ornament!=='plain')&&court.x1-court.x0>=4&&court.z1-court.z0>=4) L.arcades.push(court);
  L.well={x:mid(court.x0,court.x1),z:mid(court.z0,court.z1)};
  if(has('chimney')) L.chimneys.push({x:X0+2,z:mid(Z1-rd+1,Z1),from:top(south)});
  if(D-1-rear-(Z1+3)>=5) L.gardens.push({x0:m,z0:Z1+3,x1:W-1-m,z1:D-1-rear,style:r.pick(['parterre','orchard'] as const)});
  return L;
}

// ---------------------------------------------------------------- composition
const overlaps=(a:Rect,b:Rect,gap=0)=>a.x0<=b.x1+gap&&a.x1>=b.x0-gap&&a.z0<=b.z1+gap&&a.z1>=b.z0-gap;
/** Cells a new volume must leave alone: other volumes, gardens, courts, gates and the approach to the door. */
function blocked(ctx:Ctx, L:Layout, R:Rect, ignore?:Vol, gap=1) {
  const d=L.door;
  if(R.x0<1||R.z0<1||R.x1>ctx.W-2||R.z1>ctx.D-2) return true;
  if(L.vols.some(o=>o!==ignore&&overlaps(R,o,o.kind==='dormer'?0:gap))) return true;
  if([...L.gardens,...L.courts,...L.arcades,...L.gates].some(o=>overlaps(R,o,1))) return true;
  if(L.chimneys.some(ch=>overlaps(R,{x0:ch.x,z0:ch.z,x1:ch.x,z1:ch.z},1))) return true;
  if(L.porch&&overlaps(R,{x0:L.porch.x0,z0:L.porch.z-L.porch.depth,x1:L.porch.x1,z1:L.porch.z},1)) return true;
  return overlaps(R,{x0:d.x-2,z0:0,x1:d.x+d.w+1,z1:d.z},0);
}
/** A gabled bay on any side of a pitched block. Its ridge runs back into the parent roof. */
function sideBay(p:Vol, side:Dir, center:number, width:number, depth:number, o:Partial<Vol>={}):Vol {
  const half=(width-1)>>1, mx=(p.x0+p.x1)>>1, mz=(p.z0+p.z1)>>1;
  const R=side==='north'?{x0:center-half,z0:p.z0-depth,x1:center+half,z1:p.z0}:side==='south'?{x0:center-half,z0:p.z1,x1:center+half,z1:p.z1+depth}
    :side==='west'?{x0:p.x0-depth,z0:center-half,x1:p.x0,z1:center+half}:{x0:p.x1,z0:center-half,x1:p.x1+depth,z1:center+half};
  const ridge=side==='north'||side==='south'?'z':'x';
  const b=vol(R.x0,R.z0,R.x1,R.z1,{...style(p),kind:'bay',ridge,roof:'gable',furnish:false,windows:true,...o});
  const e=b.eave, v=b.verge;
  b.rr=side==='north'?{x0:b.x0-e,z0:b.z0-v,x1:b.x1+e,z1:mz}:side==='south'?{x0:b.x0-e,z0:mz,x1:b.x1+e,z1:b.z1+v}
    :side==='west'?{x0:b.x0-v,z0:b.z0-e,x1:mx,z1:b.z1+e}:{x0:mx,z0:b.z0-e,x1:b.x1+v,z1:b.z1+e};
  return b;
}
/** Long elevations become compositions: end pavilions on a long front, cross-gabled bays every 9–11 blocks elsewhere. */
function compose(ctx:Ctx, L:Layout) {
  const {r,c}=ctx;
  const hosts=L.vols.filter(v=>(v.kind==='main'||v.kind==='wing')&&!v.round&&['gable','hip','gambrel','mansard'].includes(v.roof));
  for(const p of hosts) for(const side of bearings) {
    const along=side==='north'||side==='south';
    if((p.roof==='gable'||p.roof==='gambrel')&&(p.ridge==='x')!==along) continue;
    if(side==='north'&&L.vols.some(o=>o.kind==='dormer'&&inFoot(p,o.x0,o.z0))) continue;
    if(L.balconies.some(bl=>bl.vol===p)&&side==='north') continue;
    const a0=along?p.x0:p.z0, a1=along?p.x1:p.z1, len=a1-a0+1;
    if(len<(c.ornament==='plain'?23:15)) continue;
    const front=side==='north'&&L.door.vol===p;
    const width=front?(len>=27?7:5):len>=15?5:3;
    const centers:number[]=[];
    if(front||side==='north'&&len>=21) { if(len>=19) centers.push(a0+2+(width>>1),a1-2-(width>>1)); }
    else { const count=Math.max(1,Math.round(len/11)); for(let i=0;i<count;i++) centers.push(a0+Math.round((i+.5)*len/count)); }
    for(const center of centers) {
      for(const depth of [2]) {
        const bay=sideBay(p,side,center,width,depth,front?{kind:'pavilion',roof:'hip',levels:p.levels+(c.ornament==='ornate'&&r.chance(.5)?1:0),pitch:1}:{});
        if(front) bay.rr={x0:bay.x0-1,z0:bay.z0-1,x1:bay.x1+1,z1:bay.z1+1};
        const out=side==='north'?{...bay,z1:bay.z1-1}:side==='south'?{...bay,z0:bay.z0+1}:side==='west'?{...bay,x1:bay.x1-1}:{...bay,x0:bay.x0+1};
        if(blocked(ctx,L,out,p)) continue;
        L.vols.push(bay);
        break;
      }
    }
  }
}
/** Large plots become designed grounds: forecourt parterres, side gardens, a walled boundary and an outbuilding yard behind the main garden. */
function fillPlot(ctx:Ctx, L:Layout) {
  const {W,D,r,c}=ctx;
  if(W*D<600||c.archetype==='castle') return;
  const area=()=>L.vols.filter(v=>v.kind!=='dormer').reduce((s,v)=>s+(v.x1-v.x0+1)*(v.z1-v.z0+1),0);
  const skin:Skin=ctx.skin==='plaster'||ctx.skin==='chalet'?'timber':ctx.skin;
  // A very deep rear garden gives its far half to the outbuilding yard and an orchard.
  let yard:Rect|undefined;
  for(const G of L.gardens) if(G.z1-G.z0>=20&&G.z1-G.z0>=G.x1-G.x0) {
    const cut=G.z0+Math.floor((G.z1-G.z0)*.5);
    yard={x0:2,z0:cut+3,x1:W-3,z1:D-3};
    G.z1=cut;
  }
  for(let n=0;n<3&&area()<W*D*.3;n++) {
    let best:Rect|undefined, score=-Infinity;
    for(const [w,d] of [[9,7],[7,9],[7,7],[7,5],[5,7]] as const) for(let x0=2;x0+w<=W-2;x0++) for(let z0=3;z0+d<=D-2;z0++) {
      const R={x0,z0,x1:x0+w-1,z1:z0+d-1};
      // Outbuildings stand beside or behind the house, never in front of its facade.
      if(R.z0<L.door.vol.z0+2||blocked(ctx,L,{...R,z0:R.z0-2},undefined,1)) continue;
      // Prefer a spot a short walk from another building, beside the house before behind it.
      const gap=Math.min(...L.vols.map(o=>Math.max(o.x0-R.x1,R.x0-o.x1,o.z0-R.z1,R.z0-o.z1)));
      const s=w*d-Math.abs(gap-3)*3+(R.z0<=L.door.vol.z1?8:0)-Math.abs((R.x0+R.x1)-(W-1))*(n===0?1:0);
      if(s>score) { score=s; best=R; }
    }
    if(!best) break;
    const annex=vol(best.x0,best.z0,best.x1,best.z1,{kind:'annex',levels:r.chance(.4)?2:1,sh:4,roof:r.pick(['gable','hip','gambrel'] as const),
      skin,win:'paired',pitch:1,furnish:true});
    L.vols.push(annex); L.annexDoors.push(centerDoor(annex));
  }
  // A forecourt parterre on each side of the approach.
  const built=L.vols.filter(v=>v.kind!=='dormer');
  const d=L.door, z1=Math.min(...built.map(v=>v.z0))-2;
  if(z1>=5) for(const R of [{x0:2,z0:1,x1:d.x-4,z1},{x0:d.x+d.w+3,z0:1,x1:W-3,z1}]) {
    if(R.x1-R.x0>=4&&!blocked(ctx,L,R,undefined,0)) L.gardens.push({...R,style:'parterre'});
  }
  // Gardens run down the open strips beside the buildings.
  const bz0=Math.min(...built.map(v=>v.z0)), bz1=Math.max(...built.map(v=>v.z1));
  const strip=(x0:number,x1:number)=>{
    if(x1-x0<4) return;
    let z=Math.max(2,bz0);
    while(z+4<=Math.min(D-3,bz1+2)) {
      let e=z-1;
      while(e+1<=Math.min(D-3,bz1+2)&&!blocked(ctx,L,{x0,z0:z,x1,z1:e+1},undefined,1)) e++;
      if(e-z>=4) { L.gardens.push({x0,z0:z,x1,z1:e,style:r.pick(e-z>=12?['orchard','kitchen','parterre'] as const:['kitchen','parterre'] as const)}); z=e+3; }
      else z++;
    }
  };
  const west=Math.min(...built.map(v=>v.x0)), east=Math.max(...built.map(v=>v.x1));
  strip(1,west-2); strip(east+2,W-2);
  // Whatever the yard leaves becomes orchard. Trees keep clear of the outbuildings.
  if(yard&&yard.z1-yard.z0>=4) L.gardens.push({...yard,style:'orchard'});
  if(!L.fence&&!L.hedge) { if(ctx.skin==='timber'||ctx.skin==='chalet') L.fence=true; else L.hedge=true; }
}

/** Depth on every straight wall: a sloped plinth, projecting string courses and pilasters between window bays. */
function articulate(b:Build, L:Layout) {
  const {g,m,vols,c}=b;
  const doors=[L.door,...L.annexDoors];
  const nearDoor=(x:number,z:number)=>doors.some(d=>doorCells(d).some(([cx,cz])=>Math.abs(x-cx)<=2&&Math.abs(z-cz)<=2))
    ||L.gates.some(t=>x>=t.x0-2&&x<=t.x1+2&&z>=t.z0-2&&z<=t.z1+2);
  for(const v of vols) {
    if(v.round||v.kind==='wall'||v.kind==='dormer') continue;
    const t=top(v), masonry=v.skin==='stone'||v.skin==='plaster', body=['main','wing','annex','pavilion'].includes(v.kind);
    for(const dir of bearings) {
      const [ox,oz]=steps[dir];
      const cells:[number,number][]=[];
      if(dir==='north'||dir==='south') for(let x=v.x0;x<=v.x1;x++) cells.push([x,dir==='north'?v.z0:v.z1]);
      else for(let z=v.z0;z<=v.z1;z++) cells.push([dir==='west'?v.x0:v.x1,z]);
      const open=(x:number,z:number)=>{ const ex=x+ox, ez=z+oz; return g.inside(ex,1,ez)&&!vols.some(o=>inFoot(o,ex,ez))&&!nearDoor(ex,ez); };
      if(body&&masonry&&c.ornament!=='plain'&&t-v.base>=4&&cells.length>=13) {
        const column=(x:number,z:number)=>{
          if(!open(x,z)) return false;
          for(let y=v.base+1;y<t;y++) { const s=g.get(x,y,z); if(!s||/glass|_door|_trapdoor|ladder/.test(s)||g.get(x+ox,y,z+oz)) return false; }
          return true;
        };
        // A pilaster between bays every 7–9 blocks. Corners keep their quoins.
        const picks:number[]=[];
        const bays=Math.round((cells.length-1)/8);
        for(let k=1;k<bays;k++) {
          const want=Math.round(k*(cells.length-1)/bays);
          const hit=[0,1,-1,2,-2].map(o=>want+o).find(i=>i>2&&i<cells.length-3&&column(...cells[i]!));
          if(hit!==undefined) picks.push(hit);
        }
        for(const i of picks) {
          const [x,z]=cells[i]!;
          if(!column(x,z)) continue;
          for(let y=v.base+1;y<t;y++) g.set(x+ox,y,z+oz,y===1?m.base:m.trim,'wall');
          if(v.base===0) g.set(x+ox,0,z+oz,m.base,'foundation');
        }
      }
      if(masonry&&c.ornament!=='plain'&&cells.length>=5) for(let k=1;k<v.levels;k++) {
        const y=v.base+k*v.sh;
        for(const [x,z] of cells) if(open(x,z)&&g.get(x,y,z)&&!/glass|_door/.test(g.get(x,y,z))) g.put(x+ox,y,z+oz,m.trimStair+'[facing='+back[dir]+',half=top]','detail');
      }
      if(v.base===0&&v.kind!=='bay') for(const [x,z] of cells) {
        const ex=x+ox, ez=z+oz;
        if(open(x,z)&&g.get(x,1,z)&&!/_door|glass/.test(g.get(x,1,z))&&!g.get(ex,1,ez)&&g.get(ex,0,ez)) g.put(ex,1,ez,m.baseStair+'[facing='+back[dir]+',half=bottom]','foundation');
      }
    }
  }
}

// ---------------------------------------------------------------- raising volumes
type Build = {g:Grid; m:Mat; c:Concept; r:Random; vols:Vol[]; noise:(x:number,y:number,z:number)=>number; seed:number};

function wallBlock(b:Build, v:Vol, x:number, y:number, z:number):string {
  const {m,c}=b;
  const rel=y-v.base, t=top(v);
  const corner=!v.round&&(x===v.x0||x===v.x1)&&(z===v.z0||z===v.z1);
  const band=rel>0&&rel%v.sh===0&&y<t;
  const side=sideOf(v,x,z);
  const axis=side==='north'||side==='south'?'x':'z';
  let skin=v.skin;
  if(skin==='chalet') skin=rel<=v.sh?'stone':'timber';
  const plinth=rel===1&&v.kind!=='dormer'&&v.base===0;
  // Quoins: each course turns the corner on alternate faces. Narrow towers dress every other course instead.
  const wideX=v.x1-v.x0>=6, wideZ=v.z1-v.z0>=6;
  const quoin=!v.round&&v.kind!=='dormer'&&((x===v.x0+1||x===v.x1-1)&&(z===v.z0||z===v.z1)&&wideX&&rel%2===0
    ||(z===v.z0+1||z===v.z1-1)&&(x===v.x0||x===v.x1)&&wideZ&&rel%2===1);
  const dressed=c.ornament!=='plain';
  if(skin==='stone') {
    if(plinth) return m.base;
    if(dressed&&(corner&&(wideX&&wideZ||rel%2===0)||quoin)) return m.trim;
    if(dressed&&(band||y===t&&sloped(v.roof))) return m.trim;
    return m.stone(x,y,z);
  }
  if(skin==='plaster') {
    if(plinth) return m.base;
    if(corner) return m.trim;
    if(band||y===t) return m.trim;
    return m.infill;
  }
  // Timber frame: log posts, beams at each floor and a stone plinth.
  if(plinth&&v.kind!=='bay') return m.base;
  if(corner) return m.log+'[axis=y]';
  const along=axis==='x'?x-v.x0:z-v.z0;
  const span=axis==='x'?v.x1-v.x0:v.z1-v.z0;
  const spacing=span>=12?4:3;
  if(!v.round&&along%spacing===0&&span-along>=2) return m.log+'[axis=y]';
  if(band||y===t) return m.log+'[axis='+axis+']';
  return m.infill;
}

function raise(b:Build, v:Vol) {
  const {g,m}=b;
  const t=top(v);
  for(let x=v.x0;x<=v.x1;x++) for(let z=v.z0;z<=v.z1;z++) {
    if(!inFoot(v,x,z)) continue;
    if(v.kind==='dormer') {
      // Front and cheeks only. The back opens into the roof space.
      if(z===v.z0||((x===v.x0||x===v.x1)&&z<v.z1)) for(let y=v.base+1;y<=t;y++) g.set(x,y,z,wallBlock(b,v,x,y,z),'wall');
      continue;
    }
    if(v.kind==='wall') { for(let y=1;y<=t;y++) g.set(x,y,z,y===1?m.base:m.stone(x,y,z),'wall'); g.set(x,0,z,m.base,'foundation'); continue; }
    if(isEdge(v,x,z)) {
      for(let y=v.base+1;y<=t;y++) g.set(x,y,z,wallBlock(b,v,x,y,z),'wall');
      if(v.base===0) g.set(x,0,z,m.base,'foundation');
      continue;
    }
    for(let y=v.base+1;y<=t;y++) g.set(x,y,z,'','wall');
    if(v.base===0) g.set(x,0,z,v.skin==='stone'&&v.kind!=='main'&&v.kind!=='wing'?m.stoneFloor:m.floor,'foundation');
    for(let k=1;k<v.levels;k++) g.set(x,v.base+k*v.sh,z,m.planks,'foundation');
    if(!sloped(v.roof)) g.set(x,t,z,v.skin==='stone'?'stone_bricks':m.planks,'roof');
  }
}

function windowRows(v:Vol, k:number) {
  const sb=v.base+k*v.sh;
  if(v.kind==='dormer') return [v.base+1,v.base+2];
  const tall=v.win==='tall'||v.win==='arched';
  if(v.sh>=5) return tall?[sb+2,sb+3,sb+4]:[sb+2,sb+3];
  return tall||v.win==='slit'?[sb+2,sb+3]:[sb+2];
}

function placeWindows(b:Build, v:Vol) {
  const {g,m,c}=b;
  if(!v.windows) return;
  const lines:{dir:Dir;cells:[number,number][]}[]=[];
  if(v.round) {
    const r=(v.x1-v.x0)>>1, cx=v.x0+r, cz=v.z0+r;
    for(const dir of bearings) lines.push({dir,cells:[[cx+steps[dir][0]*r,cz+steps[dir][1]*r]]});
  } else {
    for(const dir of bearings) {
      if(v.kind==='dormer'&&dir!=='north') continue;
      const cells:[number,number][]=[];
      if(dir==='north'||dir==='south') for(let x=v.x0+1;x<v.x1;x++) cells.push([x,dir==='north'?v.z0:v.z1]);
      else for(let z=v.z0+1;z<v.z1;z++) cells.push([dir==='west'?v.x0:v.x1,z]);
      lines.push({dir,cells});
    }
  }
  const pref=v.win==='paired'?2:v.win==='arched'&&c.ornament!=='plain'&&v.sh>=5&&v.kind!=='tower'?3:1;
  for(const {dir,cells} of lines) {
    const [ox,oz]=steps[dir];
    const along:[number,number]=dir==='north'||dir==='south'?[1,0]:[0,1];
    const doorNear=(x:number,z:number,ys:number[])=>[-1,0,1].some(s=>ys.some(y=>/_door/.test(g.get(x+along[0]*s,y,z+along[1]*s))));
    const ok=(x:number,y:number,z:number)=>{
      const s=g.get(x,y,z);
      if(!s||/_door|glass|ladder|_log|_stem|bamboo_block/.test(s)) return false;
      if(!g.inside(x+ox,y,z+oz)||g.get(x+ox,y,z+oz)) return false;
      if(b.vols.some(o=>o!==v&&o.kind!=='dormer'&&inFoot(o,x+ox,z+oz)&&y<=top(o))) return false;
      return v.kind==='dormer'||!g.get(x-ox,y,z-oz);
    };
    const levels=v.kind==='dormer'?1:v.levels;
    for(let k=0;k<levels;k++) {
      const rows=windowRows(v,k);
      if(v.round) {
        if(v.kind==='tower'&&k===0&&dir!=='north') continue;
        const [x,z]=cells[0]!;
        if(rows.every(y=>ok(x,y,z))&&!doorNear(x,z,rows)) for(const y of rows) g.set(x,y,z,m.glass,'wall');
        continue;
      }
      // Split the wall into bays between posts so the frame stays whole.
      const runs:[number,number][][]=[];
      let run:[number,number][]=[];
      for(const cell of cells) {
        if(/_log|_stem|_door/.test(g.get(cell[0],rows[0]!,cell[1]))||doorNear(cell[0],cell[1],rows)) { if(run.length) runs.push(run); run=[]; }
        else run.push(cell);
      }
      if(run.length) runs.push(run);
      const spans:[number,number][][]=[];
      for(const cellsRun of runs) {
        const n=cellsRun.length;
        if(n<=4) {
          const w=n<=2?n:pref>=2&&n>=3?(n===3?3:2):1;
          const start=Math.floor((n-w)/2);
          spans.push(cellsRun.slice(start,start+w));
          continue;
        }
        const width=Math.min(pref,n);
        const period=v.win==='slit'?(v.kind==='tower'?2:4):width>=2?width+3:3;
        const count=Math.max(1,Math.floor((n-2-width)/period)+1);
        const start=Math.floor((n-((count-1)*period+width))/2);
        for(let i=0;i<count;i++) spans.push(cellsRun.slice(start+i*period,start+i*period+width));
      }
      for(const span of spans) {
        if(!span.length||!span.every(([x,z])=>rows.every(y=>ok(x,y,z))&&!doorNear(x,z,rows))) continue;
        for(const [x,z] of span) for(const y of rows) g.set(x,y,z,m.glass,'wall');
        const ys=rows[0]!, ye=rows[rows.length-1]!;
        const first=span[0]!, last=span[span.length-1]!;
        if(span.length===3&&v.win==='arched') {
          const lo=dir==='north'||dir==='south'?'west':'north';
          g.set(first[0],ye,first[1],m.trimStair+'[facing='+back[lo]+',half=top]','wall');
          g.set(last[0],ye,last[1],m.trimStair+'[facing='+lo+',half=top]','wall');
        }
        if(c.ornament==='plain'||v.kind==='dormer'||v.win==='slit') continue;
        const timber=v.skin==='timber'||v.skin==='chalet';
        if(!timber&&ye+1<top(v)) for(const [x,z] of span) if(ok(x,ye+1,z)) g.set(x,ye+1,z,m.trim,'wall');
        for(const [x,z] of span) g.put(x+ox,ys-1,z+oz,(timber?m.darkSlab:m.trimSlab)+'[type=top]','detail');
        // A drip hood over each opening, unless a string course already runs there.
        if(!timber&&ye+1<top(v)-1&&(ye+1-v.base)%v.sh!==0) for(const [x,z] of span) g.put(x+ox,ye+1,z+oz,m.trimStair+'[facing='+back[dir]+',half=top]','detail');
        if(v.win==='paired'&&v.skin!=='stone') for(const y of rows) {
          g.put(first[0]-along[0]+ox,y,first[1]-along[1]+oz,m.shutter+'[facing='+dir+',half=bottom,open=true]','detail');
          g.put(last[0]+along[0]+ox,y,last[1]+along[1]+oz,m.shutter+'[facing='+dir+',half=bottom,open=true]','detail');
        }
      }
    }
  }
}

/** The wall cells a door occupies. North and south doors run along x, east and west doors along z. */
function doorCells(d:Door):[number,number][] {
  const face=d.face??'north', ns=face==='north'||face==='south';
  return Array.from({length:d.w},(_,i)=>ns?[d.x+i,d.z]:[d.x,d.z+i]);
}
function door(b:Build, d:Door) {
  const {g,m}=b;
  const y=d.vol.base+1;
  const face=d.face??'north';
  const [dx,dz]=steps[face];
  for(const [i,[x,z]] of doorCells(d).entries()) {
    const hinge=d.w===2?(i===0?'left':'right'):'left';
    g.set(x,y,z,m.door+'[facing='+face+',half=lower,hinge='+hinge+']','wall');
    g.set(x,y+1,z,m.door+'[facing='+face+',half=upper,hinge='+hinge+']','wall');
    if(y===1) g.set(x,0,z,m.base,'foundation');
    for(const s of [1,-1]) for(const yy of [y,y+1]) {
      const ix=x+dx*s, iz=z+dz*s;
      const there=g.get(ix,yy,iz);
      if(there&&!/_door|_log|ladder/.test(there)&&g.role(ix,yy,iz)!=='foundation') g.set(ix,yy,iz,'','site');
    }
  }
  if(face==='north'&&b.c.ornament!=='plain'&&(d.vol.skin==='stone'||d.vol.skin==='plaster')) {
    for(let i=-1;i<=d.w;i++) {
      const x=d.x+i;
      if(g.get(x,y+2,d.z)&&!/glass|_log/.test(g.get(x,y+2,d.z))) g.set(x,y+2,d.z,i<0?m.trimStair+'[facing=east,half=top]':i===d.w?m.trimStair+'[facing=west,half=top]':m.trim,'wall');
    }
  }
}

// ---------------------------------------------------------------- roofs
type Cand = {v:Vol;y:number;kind:'stair'|'slab'|'slabTop'|'full';face:Dir|null;top2:number;verge:boolean};
function profile(v:Vol, R:Rect, x:number, z:number):Cand|undefined {
  const shallow=v.pitch===.5;
  const yb=top(v)+1-(shallow?0:v.eave);
  let d:number, face:Dir|null;
  if(v.round&&(v.roof==='cone'||v.roof==='spire'||v.roof==='pyramid')) {
    const r=(v.x1-v.x0)/2, cx=v.x0+r, cz=v.z0+r, R2=r+v.eave;
    const dx=cx-x, dz=cz-z, dist=Math.sqrt(dx*dx+dz*dz);
    if(dist>R2+.5) return;
    d=Math.max(0,Math.round(R2-dist));
    face=dx===0&&dz===0?null:Math.abs(dx)>=Math.abs(dz)?(dx>0?'east':'west'):(dz>0?'south':'north');
  } else {
    const dn=z-R.z0, ds=R.z1-z, dw=x-R.x0, de=R.x1-x;
    if(v.roof==='gable'||v.roof==='gambrel') {
      if(v.ridge==='x') { d=Math.min(dn,ds); face=dn<ds?'south':ds<dn?'north':null; }
      else { d=Math.min(dw,de); face=dw<de?'east':de<dw?'west':null; }
    } else {
      d=Math.min(dn,ds,dw,de);
      const options:[number,Dir][]=[[dn,'south'],[ds,'north'],[dw,'east'],[de,'west']];
      const low=options.filter(([n])=>n===d);
      const opposite=low.length===2&&back[low[0]![1]]===low[1]![1];
      face=low.length>=3||opposite?null:low[0]![1];
    }
  }
  const verge=v.roof==='gable'||v.roof==='gambrel'?(v.ridge==='x'?x<v.x0||x>v.x1:z<v.z0||z>v.z1):false;
  let y:number, kind:Cand['kind']='stair';
  if(v.roof==='gambrel') {
    const half=v.ridge==='x'?(R.z1-R.z0)>>1:(R.x1-R.x0)>>1, k=Math.max(1,Math.ceil(half*.45));
    y=d<=k?yb+2*d:yb+2*k+(d-k);
  } else if(v.roof==='mansard') {
    const half=Math.min(R.z1-R.z0,R.x1-R.x0)>>1, k=clamp(Math.ceil(half*.5),1,3);
    if(d<=k) y=yb+2*d; else { y=yb+2*k; kind='full'; face=null; }
  } else if(shallow) {
    y=yb+(d>>1); kind=d%2?'slabTop':'slab';
  } else y=yb+v.pitch*d;
  if(face===null&&kind==='stair') kind='slab';
  return {v,y,kind,face,top2:2*y+(kind==='slab'?1:2),verge};
}

function roofRect(v:Vol):Rect {
  if(v.rr) return v.rr;
  const e=v.eave, g=v.roof==='gable'||v.roof==='gambrel'?v.verge:e;
  return v.ridge==='x'?{x0:v.x0-g,z0:v.z0-e,x1:v.x1+g,z1:v.z1+e}:{x0:v.x0-e,z0:v.z0-g,x1:v.x1+e,z1:v.z1+g};
}

function roofs(b:Build) {
  const {g,m,vols,c}=b;
  const pitched=vols.filter(v=>sloped(v.roof));
  const field=new Map<number,Cand>();
  // A high overhang can cast a shadow on a second, occupied roof.
  // Track the roof over the actual footprint independently of the skyline.
  const shell=new Map<number,Cand>();
  const rank=(v:Vol)=>v.kind==='dormer'?0:v.kind==='tower'||v.kind==='pavilion'?3:v.kind==='bay'?1:2;
  const keep=(layer:Map<number,Cand>,key:number,cand:Cand)=>{
    const prev=layer.get(key);
    if(!prev||cand.top2>prev.top2||cand.top2===prev.top2&&rank(cand.v)>rank(prev.v)) layer.set(key,cand);
  };
  for(const v of pitched) {
    const R=roofRect(v);
    for(let x=Math.max(0,R.x0);x<=Math.min(g.w-1,R.x1);x++) for(let z=Math.max(0,R.z0);z<=Math.min(g.d-1,R.z1);z++) {
      const own=inFoot(v,x,z);
      if(!own&&!v.rr&&vols.some(o=>o!==v&&o.kind!=='dormer'&&inFoot(o,x,z)&&top(o)>=top(v)-1)) continue;
      if(!own&&vols.some(o=>o!==v&&(o.kind==='tower'||o.kind==='wall'||o.kind==='gate')&&inFoot(o,x,z))) continue;
      const cand=profile(v,R,x,z);
      if(!cand) continue;
      keep(field,x+64*z,cand);
      if(own) keep(shell,x+64*z,cand);
    }
  }
  const capped=(v:Vol)=>v.cap&&m.roofWood&&v.skin==='stone';
  const mats=(v:Vol)=>capped(v)?{full:'deepslate_tiles',stair:'deepslate_tile_stairs',slab:'deepslate_tile_slab'}
    :{full:m.roofFull,stair:m.roofStair,slab:m.roofSlab};
  const tile=(x:number,z:number,cd:Cand)=>{
    const mat=mats(cd.v);
    const trimmed=c.ornament!=='plain'&&!cd.v.cap;
    let state:string;
    if(cd.kind==='stair') state=(cd.verge&&trimmed?m.vergeStair:mat.stair)+'[facing='+cd.face+',half=bottom]';
    else if(cd.kind==='slab') state=(cd.face===null&&trimmed&&cd.v.roof!=='mansard'?m.vergeSlab:mat.slab)+'[type=bottom]';
    else if(cd.kind==='slabTop') state=(cd.verge&&trimmed?m.vergeSlab:mat.slab)+'[type=top]';
    else state=mat.full;
    g.put(x,cd.y,z,state,'roof');
    return mat;
  };
  for(const [key,cd] of field) {
    const x=key%64, z=Math.floor(key/64);
    const own=inFoot(cd.v,x,z);
    const eaveCourse=!own&&cd.kind==='stair'&&!cd.verge&&cd.y===top(cd.v)+1-cd.v.eave&&!vols.some(o=>inFoot(o,x,z));
    const mat=tile(x,z,cd);
    let low=cd.y;
    for(const dir of bearings) {
      const nx=x+steps[dir][0], nz=z+steps[dir][1];
      if(!g.inside(nx,0,nz)) continue;
      const n=field.get(nx+64*nz), neighbor=shell.get(nx+64*nz);
      low=Math.min(low,n?n.y:cd.y);
      if(own&&neighbor?.v===cd.v) low=Math.min(low,neighbor.y);
    }
    const floor=Math.max(top(cd.v)+1-cd.v.eave,low);
    for(let y=cd.y-1;y>=floor;y--) g.put(x,y,z,mat.full,'roof');
    // Keep the lower pitch beneath a tower eave or dormer. Match its own
    // rise, including two-block mansard steps. Never tile through a room.
    const lower=shell.get(key);
    if(!own&&lower&&lower.y<=floor&&lower.v.kind!=='dormer'
        &&!vols.some(o=>o!==lower.v&&inFoot(o,x,z)&&top(o)>=lower.y)) {
      const under=tile(x,z,lower), R=roofRect(lower.v);
      let bottom=lower.y;
      for(const dir of bearings) {
        const [dx,dz]=steps[dir];
        if(x+dx<R.x0||x+dx>R.x1||z+dz<R.z0||z+dz>R.z1) continue;
        const adjacent=profile(lower.v,R,x+dx,z+dz);
        if(adjacent) bottom=Math.min(bottom,adjacent.y);
      }
      for(let y=lower.y-1;y>=Math.max(top(lower.v)+1,bottom);y--) g.put(x,y,z,under.full,'roof');
    }
    if(eaveCourse&&c.ornament!=='plain'&&(x+z)%2===0&&cd.face) {
      const ix=x+steps[cd.face][0], iz=z+steps[cd.face][1];
      if(inFoot(cd.v,ix,iz)&&g.get(ix,cd.y-1,iz)&&!/glass/.test(g.get(ix,cd.y-1,iz))) g.put(x,cd.y-1,z,(cd.v.skin==='stone'||cd.v.skin==='plaster'?m.trimStair:m.darkStair)+'[facing='+cd.face+',half=top]','detail');
    }
    if(cd.kind==='slab'&&cd.face===null&&(cd.v.roof==='cone'||cd.v.roof==='spire'||cd.v.roof==='pyramid')) {
      g.set(x,cd.y,z,mat.full,'roof');
      g.put(x,cd.y+1,z,c.ornament==='plain'?m.trimWall:'lightning_rod[facing=up]','roof');
    }
  }
  // Gable ends close the triangle under each verge.
  for(const v of pitched) {
    if(v.roof!=='gable'&&v.roof!=='gambrel') continue;
    const ends:[number,number,Dir][]=[];
    if(v.ridge==='x') for(let z=v.z0;z<=v.z1;z++) ends.push([v.x0,z,'west'],[v.x1,z,'east']);
    else for(let x=v.x0;x<=v.x1;x++) ends.push([x,v.z0,'north'],[x,v.z1,'south']);
    for(const [x,z,dir] of ends) {
      if(v.kind==='dormer'&&dir!=='north') continue;
      const ox=x+steps[dir][0], oz=z+steps[dir][1];
      if(vols.some(o=>o!==v&&o.kind!=='dormer'&&inFoot(o,ox,oz)&&top(o)>top(v))) continue;
      const cd=field.get(x+64*z);
      if(!cd) continue;
      const mid=v.ridge==='x'?(v.z0+v.z1)/2:(v.x0+v.x1)/2;
      const off=Math.abs((v.ridge==='x'?z:x)-mid);
      for(let y=top(v)+1;y<cd.y;y++) {
        let state:string;
        if(v.skin==='stone') state=m.stone(x,y,z);
        else if(v.skin==='plaster') state=m.infill;
        else state=off<.6?m.log+'[axis=y]':v.skin==='chalet'?m.planks:m.infill;
        const glass=v.kind!=='dormer'&&off===(v.skin==='chalet'?0:1)&&y===top(v)+2&&cd.y-top(v)>=4;
        g.put(x,y,z,glass?m.glass:state,glass?'wall':'roof');
      }
    }
  }
  return field;
}

function flatTops(b:Build) {
  const {g,m,vols,c}=b;
  for(const v of vols) {
    if(sloped(v.roof)&&!(v.merlons&&v.eave===0)) continue;
    const t=top(v);
    const crenel=v.roof==='battlement'||!!v.merlons;
    const ring:[number,number][]=[];
    for(let x=v.x0;x<=v.x1;x++) for(let z=v.z0;z<=v.z1;z++) if(isEdge(v,x,z)) ring.push([x,z]);
    const covered=(x:number,z:number)=>vols.some(o=>o!==v&&o.kind!=='dormer'&&o.kind!=='bay'&&o.kind!=='wall'&&top(o)>=t&&inFoot(o,x,z));
    if(v.kind==='wall') {
      const thick=Math.min(v.x1-v.x0,v.z1-v.z0)>=1;
      for(const [x,z] of ring) {
        const outer=!thick||(v.outward==='north'&&z===v.z0)||(v.outward==='south'&&z===v.z1)||(v.outward==='west'&&x===v.x0)||(v.outward==='east'&&x===v.x1);
        if(!outer||covered(x,z)) continue;
        g.put(x,t+1,z,m.stone(x,t+1,z),'wall');
        if((x+z)%2===0) g.put(x,t+2,z,m.stone(x,t+2,z),'wall');
      }
      continue;
    }
    if(v.corbel&&crenel&&!sloped(v.roof)) {
      for(const [x,z] of ring) for(const dir of bearings) {
        const ox=x+steps[dir][0], oz=z+steps[dir][1];
        if(inFoot(v,ox,oz)||!g.inside(ox,t,oz)||vols.some(o=>o!==v&&inFoot(o,ox,oz))||g.get(ox,t,oz)) continue;
        g.set(ox,t,oz,m.trimStair+'[facing='+back[dir]+',half=top]','wall');
        g.put(ox,t+1,oz,m.stone(ox,t+1,oz),'wall');
        if((ox+oz)%2===0) g.put(ox,t+2,oz,m.trim,'wall');
      }
      continue;
    }
    for(const [x,z] of ring) {
      if(covered(x,z)) continue;
      if(!crenel) { g.put(x,t+1,z,m.trimSlab+'[type=bottom]','wall'); continue; }
      if(g.role(x,t+1,z)==='roof') g.set(x,t+1,z,m.stone(x,t+1,z),'wall'); else g.put(x,t+1,z,m.stone(x,t+1,z),'wall');
      if((x+z)%2===0) g.put(x,t+2,z,c.ornament==='ornate'?m.trim:m.stone(x,t+2,z),'wall');
    }
  }
}

// ---------------------------------------------------------------- details
function chimneys(b:Build, L:Layout, field:Map<number,Cand>) {
  const {g,m}=b;
  const brick=m.wallBlock==='bricks'?'stone_bricks':'bricks';
  const stack=b.c.archetype==='castle'||b.c.archetype==='tower_house'?m.base:brick;
  for(const ch of L.chimneys) {
    let high=0;
    for(let dx=-2;dx<=2;dx++) for(let dz=-2;dz<=2;dz++) high=Math.max(high,field.get(ch.x+dx+64*(ch.z+dz))?.y??0);
    if(!high) continue;
    for(let y=ch.from;y<=high+1;y++) g.set(ch.x,y,ch.z,stack,'detail');
    g.set(ch.x,high+2,ch.z,m.trim,'detail');
    g.set(ch.x,high+3,ch.z,m.trimSlab+'[type=bottom]','detail');
    if(ch.from===1) g.set(ch.x,0,ch.z,m.base,'foundation');
  }
}

function buttresses(b:Build) {
  const {g,m,vols,c}=b;
  if(!c.features.includes('buttress')) return;
  for(const v of vols) {
    if(v.skin!=='stone'||v.round||!['main','wing','annex'].includes(v.kind)||top(v)<6) continue;
    for(const dir of bearings) {
      const horizontal=dir==='north'||dir==='south';
      const len=horizontal?v.x1-v.x0:v.z1-v.z0;
      if(len<8) continue;
      const count=Math.floor(len/5);
      for(let i=1;i<count;i++) {
        const a=Math.round(i*len/count);
        const x=horizontal?v.x0+a:dir==='west'?v.x0-1:v.x1+1;
        const z=horizontal?(dir==='north'?v.z0-1:v.z1+1):v.z0+a;
        const h=top(v)-2;
        if(!g.inside(x,1,z)||vols.some(o=>inFoot(o,x,z))) continue;
        let clear=true;
        for(let y=1;y<=h;y++) if(g.get(x,y,z)) clear=false;
        if(!clear||/glass|_door/.test(g.get(x-steps[dir][0],2,z-steps[dir][1]))) continue;
        for(let y=1;y<h;y++) g.set(x,y,z,y===1?m.base:m.stone(x,y,z),'wall');
        g.set(x,h,z,m.trimStair+'[facing='+back[dir]+',half=bottom]','wall');
        g.set(x,0,z,m.base,'foundation');
      }
    }
  }
}

function porchAndBalconies(b:Build, L:Layout) {
  const {g,m}=b;
  if(L.porch) {
    const {x0,x1,z,depth}=L.porch;
    const zf=z-depth;
    for(const x of [x0,x1]) for(let y=1;y<=2;y++) g.set(x,y,zf,m.fence,'detail');
    for(let x=x0;x<=x1;x++) {
      g.set(x,3,zf,m.darkStair+'[facing=south,half=bottom]','roof');
      for(let zz=zf+1;zz<z;zz++) g.put(x,3,zz,m.darkSlab+'[type=top]','roof');
      for(let zz=zf;zz<z;zz++) g.set(x,0,zz,m.darkPlanks,'foundation');
    }
    // Lanterns hang beside the door from a beam end, never over its threshold.
    for(const x of [x0,x1]) if(zf+1<z&&!g.get(x,2,z-1)) { g.set(x,3,z-1,m.darkPlanks,'roof'); g.set(x,2,z-1,'lantern[hanging=true]','detail'); }
  }
  for(const bal of L.balconies) {
    const v=bal.vol, y=v.base+bal.level*v.sh;
    for(let a=bal.a;a<=bal.b;a++) for(let d=1;d<=bal.depth;d++) {
      const z=v.z0-d;
      if(!g.inside(a,y,z)||g.get(a,y,z)) continue;
      g.set(a,y,z,m.darkSlab+'[type=top]','detail');
      if(d===bal.depth||a===bal.a||a===bal.b) g.put(a,y+1,z,m.darkFence,'detail');
    }
    for(const a of [bal.a,bal.b]) g.put(a,y-1,v.z0-1,m.darkStair+'[facing=south,half=top]','detail');
    const mid=(bal.a+bal.b)>>1;
    // A door only where the balcony is deep enough to step out beside its rail.
    if(bal.depth>=2&&g.get(mid,y+1,v.z0)&&!g.get(mid,y+1,v.z0+1)&&!/_log/.test(g.get(mid,y+1,v.z0))) door(b,{x:mid,z:v.z0,w:1,vol:{...v,base:y}});
  }
}

function arcades(b:Build, L:Layout) {
  const {g,m}=b;
  for(const a of L.arcades) {
    for(let x=a.x0;x<=a.x1;x++) for(let z=a.z0;z<=a.z1;z++) {
      if(!(x===a.x0||x===a.x1||z===a.z0||z===a.z1)) continue;
      const corner=(x===a.x0||x===a.x1)&&(z===a.z0||z===a.z1);
      const doorway=bearings.some(d=>/_door\[/.test(g.get(x+steps[d][0],1,z+steps[d][1])));
      if(!doorway&&(corner||((x-a.x0)%2===0&&(z===a.z0||z===a.z1))||((z-a.z0)%2===0&&(x===a.x0||x===a.x1)))) for(let y=1;y<3;y++) g.set(x,y,z,m.trimWall,'wall');
      g.set(x,3,z,m.trimSlab+'[type=bottom]','roof');
      g.set(x,0,z,m.path(x,z),'site');
    }
  }
}

function banners(b:Build, L:Layout) {
  const {g,m,c}=b;
  if(!c.features.includes('banners')) return;
  const hang=(x:number,y:number,z:number)=>{
    if(g.get(x,y,z+1)&&g.inside(x,y,z)&&!g.get(x,y,z)&&!g.get(x,y-1,z)&&!/glass|_door/.test(g.get(x,y,z+1))) g.set(x,y,z,m.banner+'[facing=north]','detail');
  };
  const v=L.door.vol;
  for(const x of [v.x0+1,v.x1-1]) hang(x,top(v)-1,v.z0-1);
  for(const t of b.vols.filter(o=>o.kind==='tower'||o.kind==='gate')) hang((t.x0+t.x1)>>1,top(t)-1,t.z0-1);
}

function ivy(b:Build) {
  const {g,c,r,vols}=b;
  if(!c.features.includes('ivy')) return;
  for(const v of vols) {
    if(v.kind==='dormer'||v.kind==='bay') continue;
    for(let x=v.x0;x<=v.x1;x++) for(let z=v.z0;z<=v.z1;z++) {
      if(!isEdge(v,x,z)||!r.chance(.1)) continue;
      const dir=sideOf(v,x,z)!;
      const ox=x+steps[dir][0], oz=z+steps[dir][1];
      const h=r.int(2,Math.max(2,top(v)-1));
      for(let y=top(v)-1;y>=Math.max(2,top(v)-h);y--) {
        if(!g.inside(ox,y,oz)||g.get(ox,y,oz)||!/stone|brick|cobble|_log|planks|calcite|terracotta|andesite|quartz|sandstone/.test(g.get(x,y,z))) break;
        g.set(ox,y,oz,'vine['+back[dir]+'=true]','detail');
      }
    }
  }
}

function openings(b:Build, L:Layout) {
  const {g,m}=b;
  for(const gt of L.gates) {
    for(let x=gt.x0;x<=gt.x1;x++) for(let z=gt.z0;z<=gt.z1;z++) {
      for(let y=1;y<=gt.h;y++) g.set(x,y,z,'','site');
      g.set(x,0,z,m.path(x,z),'site');
    }
    for(let z=gt.z0;z<=gt.z1;z++) {
      if(g.get(gt.x0-1,gt.h,z)) g.set(gt.x0,gt.h,z,m.trimStair+'[facing=east,half=top]','wall');
      if(g.get(gt.x1+1,gt.h,z)) g.set(gt.x1,gt.h,z,m.trimStair+'[facing=west,half=top]','wall');
    }
    if(b.c.archetype==='castle') for(let x=gt.x0+1;x<gt.x1;x++) if(g.get(x,gt.h+1,gt.z0)) g.set(x,gt.h,gt.z0,'iron_bars','detail');
  }
  // Doorways between joined rooms on the ground floor.
  const vs=b.vols.filter(v=>v.kind==='main'||v.kind==='wing'||v.kind==='bay'||v.kind==='annex'||v.kind==='pavilion');
  for(let i=0;i<vs.length;i++) for(let j=i+1;j<vs.length;j++) {
    const a=vs[i]!, c=vs[j]!;
    let x:number|undefined, z:number|undefined, dir:Dir|undefined;
    const xs=[Math.max(a.x0,c.x0)+1,Math.min(a.x1,c.x1)-1], zs=[Math.max(a.z0,c.z0)+1,Math.min(a.z1,c.z1)-1];
    if((a.z1===c.z0||c.z1===a.z0)&&xs[1]!>=xs[0]!) { z=a.z1===c.z0?a.z1:a.z0; x=(xs[0]!+xs[1]!)>>1; dir='north'; }
    else if((a.x1===c.x0||c.x1===a.x0)&&zs[1]!>=zs[0]!) { x=a.x1===c.x0?a.x1:a.x0; z=(zs[0]!+zs[1]!)>>1; dir='west'; }
    if(x===undefined||z===undefined||!dir) continue;
    const [dx,dz]=steps[dir];
    // Try the middle of the shared wall first, then step outward until both sides are open.
    const span=dir==='north'?xs:zs;
    const offsets=[0,1,-1,2,-2,3,-3,4,-4];
    for(const o of offsets) {
      const cx=dir==='north'?x+o:x, cz=dir==='north'?z:z+o;
      if((dir==='north'?cx:cz)<span[0]!||(dir==='north'?cx:cz)>span[1]!) continue;
      if(g.get(cx+dx,1,cz+dz)||g.get(cx-dx,1,cz-dz)||g.get(cx+dx,2,cz+dz)||g.get(cx-dx,2,cz-dz)) continue;
      if(!g.get(cx,1,cz)&&!g.get(cx,2,cz)) break;
      if(/_log|_stem|_door|glass/.test(g.get(cx,1,cz)+g.get(cx,2,cz))) continue;
      g.set(cx,1,cz,'','wall'); g.set(cx,2,cz,'','wall');
      g.set(cx,0,cz,m.floor,'foundation');
      L.doorways.push({x:cx,y:1,z:cz,axis:dir==='north'?'z':'x',label:'Doorway '+cx+',1,'+cz});
      break;
    }
  }
}

// ---------------------------------------------------------------- landscape
const ground=/^(?:grass_block|dirt|coarse_dirt|podzol|moss_block)$/;
function landscape(b:Build, L:Layout) {
  const {g,m,r,c}=b;
  const W=g.w, D=g.d;
  const solidAt=(x:number,z:number)=>{ for(let y=1;y<7;y++) if(g.get(x,y,z)) return true; return false; };
  const foot=(x:number,z:number)=>b.vols.some(v=>inFoot(v,x,z));
  const inGate=(x:number,z:number)=>L.gates.some(gt=>x>=gt.x0&&x<=gt.x1&&z>=gt.z0&&z<=gt.z1);
  const path=new Set<number>();
  const pave=(x:number,z:number,force=false)=>{
    if(x<0||z<0||x>=W||z>=D||(foot(x,z)&&!inGate(x,z))) return false;
    path.add(x+64*z);
    if(g.get(x,0,z)==='grass_block') g.set(x,0,z,m.path(x,z),'site');
    for(let y=1;y<=2;y++) if(g.role(x,y,z)==='site'||force&&clutter(g,x,y,z)) g.set(x,y,z,'','site');
    return true;
  };
  // The approach runs from the door to the street edge, through any gates.
  const d=L.door, half=L.pathWidth>>1;
  const lo=d.x-half+(d.w>=2&&half>0?1:0), hi=d.x+d.w-1+half-(d.w>=2&&half>0?1:0);
  for(let z=d.z-1;z>=0;z--) for(let x=lo;x<=hi;x++) pave(x,z);
  // Each outbuilding door gets its own route through the yard to the approach, around every building.
  for(const a of L.annexDoors) for(const [x,z] of route(b,L,path,apron(a))) pave(x,z,true);
  for(const C of L.courts) {
    const mx=(C.x0+C.x1)>>1, mz=(C.z0+C.z1)>>1;
    for(let x=C.x0;x<=C.x1;x++) for(let dz=-half;dz<=half;dz++) if(!solidAt(x,mz+dz)) pave(x,mz+dz);
    for(let z=C.z0;z<=C.z1;z++) for(let dx=-half;dx<=half;dx++) if(!solidAt(mx+dx,z)) pave(mx+dx,z);
  }
  const clear=(x0:number,z0:number,x1:number,z1:number)=>{
    for(let x=x0;x<=x1;x++) for(let z=z0;z<=z1;z++) if(!g.inside(x,1,z)||solidAt(x,z)||foot(x,z)||path.has(x+64*z)) return false;
    return true;
  };
  const fountain=(x:number,z:number)=>{
    if(!clear(x-2,z-2,x+2,z+2)) return false;
    for(let dx=-2;dx<=2;dx++) for(let dz=-2;dz<=2;dz++) { g.set(x+dx,0,z+dz,m.path(x+dx,z+dz),'site'); path.add(x+dx+64*(z+dz)); g.set(x+dx,1,z+dz,'','site'); }
    for(let dx=-1;dx<=1;dx++) for(let dz=-1;dz<=1;dz++) g.set(x+dx,0,z+dz,dx||dz?'water':m.base,'site');
    g.set(x,1,z,m.trimWall,'detail'); g.set(x,2,z,m.trimWall,'detail'); g.set(x,3,z,'lantern','detail');
    for(let dx=-2;dx<=2;dx++) for(let dz=-2;dz<=2;dz++) if(Math.max(Math.abs(dx),Math.abs(dz))===2) g.set(x+dx,1,z+dz,m.trimSlab+'[type=bottom]','detail');
    return true;
  };
  const well=(x:number,z:number)=>{
    if(!clear(x-2,z-2,x+2,z+2)) return false;
    for(let dx=-1;dx<=1;dx++) for(let dz=-1;dz<=1;dz++) {
      g.set(x+dx,0,z+dz,dx===0&&dz===0?'water':m.base,'site');
      if(dx||dz) g.set(x+dx,1,z+dz,m.baseWall,'detail');
    }
    for(const [dx,dz] of [[-1,-1],[1,1]] as const) { g.set(x+dx,2,z+dz,m.fence,'detail'); g.set(x+dx,3,z+dz,m.fence,'detail'); }
    for(let dx=-1;dx<=1;dx++) for(let dz=-1;dz<=1;dz++) g.set(x+dx,4,z+dz,m.darkSlab+'[type=bottom]','detail');
    g.set(x,3,z,'lantern[hanging=true]','detail');
    return true;
  };
  if(L.well) (c.archetype==='courtyard'?fountain:well)(L.well.x,L.well.z);
  const tree=(x:number,z:number,small=false)=>{
    const h=small?r.int(2,3):r.int(3,5), rad=small?1:2;
    for(let y=1;y<=h;y++) g.set(x,y,z,m.trunk+'[axis=y]','site');
    for(let y=h-1;y<=h+1;y++) for(let dx=-rad;dx<=rad;dx++) for(let dz=-rad;dz<=rad;dz++) {
      const rr=Math.abs(dx)+Math.abs(dz);
      if(rr>(y===h+1?1:rad+1)||(dx===0&&dz===0&&y<=h)||(Math.abs(dx)===2&&Math.abs(dz)===2)) continue;
      if(rr>=3&&r.chance(.15)) continue;
      if(y<=2&&path.has(x+dx+64*(z+dz))) continue;
      g.put(x+dx,y,z+dz,m.leaf,'site');
    }
    g.put(x,h+2,z,m.leaf,'site');
  };
  for(const G of L.gardens) {
    const gw=G.x1-G.x0+1, gd=G.z1-G.z0+1;
    if(gw<5||gd<5) continue;
    const mx=(G.x0+G.x1)>>1, mz=(G.z0+G.z1)>>1;
    if(G.style==='court') {
      for(let x=G.x0;x<=G.x1;x++) for(let z=G.z0;z<=G.z1;z++) if(!solidAt(x,z)&&!foot(x,z)) pave(x,z);
      fountain(mx,mz);
      continue;
    }
    if(G.style==='parterre'&&(gw<9||gd<9)) {
      // A small knot garden: a clipped hedge, a gravel walk inside it and flower beds in the middle.
      for(let x=G.x0;x<=G.x1;x++) for(let z=G.z0;z<=G.z1;z++) {
        if(foot(x,z)||solidAt(x,z)||path.has(x+64*z)) continue;
        const ring=Math.min(x-G.x0,G.x1-x,z-G.z0,G.z1-z);
        if(ring===0&&z!==((G.z0+G.z1)>>1)) g.set(x,1,z,m.leaf,'site');
        else if(ring===0) pave(x,z);
        else if(ring===1) pave(x,z);
        else g.set(x,1,z,(x+z)%3===0?m.leaf:m.flowers[(x*7+z*3)%m.flowers.length]!,'site');
      }
      continue;
    }
    if(G.style==='parterre') {
      for(let x=G.x0;x<=G.x1;x++) for(let z=G.z0;z<=G.z1;z++) {
        if(foot(x,z)||solidAt(x,z)||path.has(x+64*z)) continue;
        const ring=x===G.x0||x===G.x1||z===G.z0||z===G.z1, cross=Math.abs(x-mx)<=half||Math.abs(z-mz)<=half;
        if(ring||cross) { pave(x,z); continue; }
        const edge=x===G.x0+1||x===G.x1-1||z===G.z0+1||z===G.z1-1||Math.abs(x-mx)===half+1||Math.abs(z-mz)===half+1;
        g.set(x,1,z,edge?m.leaf:m.flowers[(Math.abs(x-mx)+Math.abs(z-mz))%m.flowers.length]!,'site');
      }
      if(gw>=9&&gd>=9) { for(let dx=-2;dx<=2;dx++) for(let dz=-2;dz<=2;dz++) g.set(mx+dx,1,mz+dz,'','site'); fountain(mx,mz); }
      continue;
    }
    if(G.style==='pond') {
      const rx=Math.max(2,(gw>>1)-2), rz=Math.max(2,Math.min(gd>>1,8)-2);
      for(let x=G.x0;x<=G.x1;x++) for(let z=G.z0;z<=G.z1;z++) {
        if(((x-mx)/rx)**2+((z-mz)/rz)**2>1||solidAt(x,z)||foot(x,z)||path.has(x+64*z)) continue;
        g.set(x,0,z,'water','site');
        if(b.noise(x,4,z)<.12) g.set(x,1,z,'lily_pad','site');
      }
      continue;
    }
    if(G.style==='kitchen') {
      const kx0=G.x0+1, kx1=Math.min(G.x1-1,G.x0+12), kz0=G.z0+1, kz1=Math.min(G.z1-1,G.z0+8);
      for(let x=kx0;x<=kx1;x++) for(let z=kz0;z<=kz1;z++) {
        if(solidAt(x,z)||foot(x,z)||path.has(x+64*z)) continue;
        if(x===kx0||x===kx1||z===kz0||z===kz1) { if(!(z===kz0&&x===((kx0+kx1)>>1))) g.set(x,1,z,m.fence,'site'); continue; }
        const row=(z-kz0)%2===1;
        g.set(x,0,z,row?'coarse_dirt':'dirt_path','site');
        if(row) g.set(x,1,z,(x+z)%3===0?'azalea':'fern','site');
      }
      continue;
    }
    for(let x=G.x0+2;x<=G.x1-2;x+=5) for(let z=G.z0+2;z<=G.z1-2;z+=5) if(clear(x-1,z-1,x+1,z+1)&&!path.has(x+64*z)) tree(x,z,true);
  }
  if(L.fence||L.hedge) {
    // Plant in small groups inside the verge, leaving gaps to the natural ground.
    for(let x=1;x<W-1;x++) for(let z=1;z<D-1;z++) {
      const edge=Math.min(x,z,W-1-x,D-1-z);
      if(Math.abs(x-d.x)<=3&&Math.abs(z-d.z)<=3) continue;
      const clump=b.noise(x>>2,6,z>>2);
      if(edge>3||edge>1+Math.floor(3*clump)||clump<.23||path.has(x+64*z)||solidAt(x,z)||foot(x,z)) continue;
      if(g.get(x,0,z)==='grass_block') g.set(x,1,z,L.hedge||edge>1?m.leaf:m.fence,'site');
    }
  }
  // Beds along the front of each building.
  for(const v of b.vols) {
    if(v.kind==='dormer'||v.kind==='wall'||v.base>0) continue;
    for(let x=v.x0;x<=v.x1;x++) {
      const z=v.z0-1;
      if(!inFoot(v,x,v.z0)||!g.inside(x,1,z)||path.has(x+64*z)||g.get(x,1,z)||g.get(x,0,z)!=='grass_block'||foot(x,z)) continue;
      if(g.get(x,2,z)&&!/stairs|slab/.test(g.get(x,2,z))) continue;
      g.set(x,1,z,(x-v.x0)%4===0?m.leaf:m.flowers[Math.floor(b.noise(x,1,z)*m.flowers.length)]!,'site');
    }
  }
  // Shade trees in open ground, clear of walls, paths and the approach. None in front of the facade.
  const facade=b.vols.filter(v=>v.kind!=='dormer');
  const fx0=Math.min(...facade.map(v=>v.x0)), fx1=Math.max(...facade.map(v=>v.x1)), fz=Math.min(...facade.map(v=>v.z0));
  const free=(x:number,z:number)=>{
    if(z<d.z+2&&Math.abs(x-d.x)<=half+3) return false;
    if(z<fz+2&&x>=fx0-2&&x<=fx1+2) return false;
    for(let dx=-3;dx<=3;dx++) for(let dz=-3;dz<=3;dz++) {
      const xx=x+dx, zz=z+dz, near=Math.abs(dx)<=2&&Math.abs(dz)<=2;
      if(xx<0||zz<0||xx>=W||zz>=D) { if(near) return false; continue; }
      if(foot(xx,zz)||g.get(xx,0,zz)==='water') return false;
      if(near&&(path.has(xx+64*zz)||g.get(xx,1,zz)&&!/^(?:short_grass|poppy|.*_tulip|oxeye_daisy|dandelion|allium|cornflower|azure_bluet|blue_orchid)$/.test(g.get(xx,1,zz)))) return false;
    }
    return true;
  };
  const trees:[number,number][]=[];
  const want=Math.floor(W*D/160);
  for(let i=0;i<want*8&&trees.length<want;i++) {
    const x=r.int(2,W-3), z=r.int(2,D-3);
    if(!free(x,z)||trees.some(([a,e])=>Math.abs(a-x)+Math.abs(e-z)<7)) continue;
    trees.push([x,z]); tree(x,z);
  }
  for(let x=0;x<W;x++) for(let z=0;z<D;z++) {
    if(g.get(x,0,z)!=='grass_block'||g.get(x,1,z)||path.has(x+64*z)) continue;
    const n=b.noise(x,7,z);
    if(n<.04) g.set(x,1,z,m.flowers[Math.floor(b.noise(z,3,x)*m.flowers.length)]!,'site');
    else if(n<.1) g.set(x,1,z,'short_grass','site');
  }
  // Lamp posts light every path, beside it and never on it: closer together with the lanterns feature.
  const spacing=c.features.includes('lanterns')||c.ornament==='ornate'?4:5;
  const posts:[number,number][]=[];
  const soft=/flower|tulip|poppy|daisy|grass|allium|orchid|bluet|cornflower|dandelion|fern/;
  const cells=[...path].map(k=>[k%64,Math.floor(k/64)] as [number,number]).sort((a,e)=>e[1]-a[1]||a[0]-e[0]);
  for(const [px,pz] of cells) {
    if(posts.some(([x,z])=>Math.max(Math.abs(x-px),Math.abs(z-pz))<spacing)) continue;
    for(const [x,z] of [[px-1,pz],[px+1,pz],[px,pz-1],[px,pz+1]] as const) {
      if(!g.inside(x,1,z)||x<1||z<1||x>W-2||z>D-2||foot(x,z)||path.has(x+64*z)||g.get(x,2,z)||g.get(x,3,z)) continue;
      if(g.get(x,1,z)&&!soft.test(g.get(x,1,z))) continue;
      if(g.get(x,0,z)==='water'||!g.get(x,0,z)) continue;
      if([...L.annexDoors,L.door].some(dr=>doorCells(dr).some(([cx,cz])=>Math.abs(cx-x)+Math.abs(cz-z)<=2))) continue;
      g.set(x,1,z,m.darkFence,'detail'); g.set(x,2,z,m.darkFence,'detail'); g.set(x,3,z,'lantern','detail');
      posts.push([x,z]);
      break;
    }
  }
  return {path,entrance:Array.from({length:hi-lo+1},(_,i)=>({x:lo+i,z:0}))};
}

// ---------------------------------------------------------------- access, dressing and checks
/** Anything outside the structure that may be cleared for a path: sills, plinth steps, plants, posts. */
function clutter(g:Grid, x:number, y:number, z:number) {
  const role=g.role(x,y,z), s=g.get(x,y,z);
  return !!s&&role!=='wall'&&role!=='roof'&&!/_door\[/.test(s);
}
/** The outside cell in front of a door. */
function apron(d:Door):[number,number] {
  const [x,z]=doorCells(d)[0]!, [dx,dz]=steps[d.face??'north'];
  return [x+dx,z+dz];
}
/** Picks the wall of an outbuilding that opens onto a yard joined to the street, preferring the deepest yard.
 * When no wall can reach the street, the door faces the nearest building, which gains a back door. */
function orientDoor(ctx:Ctx, L:Layout, v:Vol):Door[] {
  const {W,D}=ctx;
  const gate=(x:number,z:number)=>L.gates.some(t=>x>=t.x0&&x<=t.x1&&z>=t.z0&&z<=t.z1);
  const built=(x:number,z:number)=>!gate(x,z)&&(L.vols.some(o=>inFoot(o,x,z))||L.chimneys.some(ch=>ch.x===x&&ch.z===z));
  const taken=(x:number,z:number)=>x<1||z<1||x>W-2||z>D-2||built(x,z);
  // Open ground joined to the street edge.
  const street=new Set<number>(), q:number[]=[];
  for(let x=0;x<W;x++) if(!built(x,0)) { street.add(x); q.push(x); }
  for(let i=0;i<q.length;i++) {
    const k=q[i]!, x=k%64, z=Math.floor(k/64);
    for(const d of bearings) { const nx=x+steps[d][0], nz=z+steps[d][1], nk=nx+64*nz; if(nx>=0&&nz>=0&&nx<W&&nz<D&&!street.has(nk)&&!built(nx,nz)) { street.add(nk); q.push(nk); } }
  }
  const home=L.door, hx=home.x, hz=home.z;
  let best:Door=centerDoor(v), score=-Infinity;
  for(const face of bearings) {
    const x=face==='west'?v.x0:face==='east'?v.x1:(v.x0+v.x1)>>1;
    const z=face==='north'?v.z0:face==='south'?v.z1:(v.z0+v.z1)>>1;
    const [dx,dz]=steps[face], [lx,lz]=[dz,dx];
    let depth=0;
    for(let k=1;k<=4;k++) {
      if(taken(x+dx*k,z+dz*k)||k<=2&&(taken(x+dx*k+lx,z+dz*k+lz)||taken(x+dx*k-lx,z+dz*k-lz))) break;
      depth=k;
    }
    const joined=depth>0&&street.has(x+dx+64*(z+dz));
    const toward=Math.sign(hx-x)*dx+Math.sign(hz-z)*dz;
    const s=(joined?100:0)+depth*4+(face==='north'?2:0)+(toward>0?1:0);
    if(s>score) { score=s; best={x,z,w:1,vol:v,face}; }
  }
  if(score>=100) return [best];
  // Shut in: face the nearest building across a yard and give it a back door onto that yard.
  for(const face of bearings) {
    const x=face==='west'?v.x0:face==='east'?v.x1:(v.x0+v.x1)>>1;
    const z=face==='north'?v.z0:face==='south'?v.z1:(v.z0+v.z1)>>1;
    const [dx,dz]=steps[face];
    for(let k=2;k<=5;k++) {
      const wx=x+dx*k, wz=z+dz*k;
      const host=L.vols.find(o=>inFoot(o,wx,wz));
      if(!host) continue;
      if(!['main','wing','annex'].includes(host.kind)||host.round||!isEdge(host,wx,wz)
        ||[1,-1].some(sg=>!inFoot(host,wx+dz*sg,wz+dx*sg))) break;
      for(let j=1;j<k;j++) if(built(x+dx*j,z+dz*j)) return [best];
      return [{x,z,w:1,vol:v,face},{x:wx,z:wz,w:1,vol:host,face:back[face],fixed:true}];
    }
  }
  return [best];
}
/** Path cells joined to the street edge over open ground. */
function streetCells(b:Build, path:Set<number>) {
  const {g}=b;
  const open=(x:number,z:number)=>path.has(x+64*z)&&g.get(x,0,z)!==''&&g.get(x,0,z)!=='water'
    &&[1,2].every(y=>{ const s=g.get(x,y,z); return !s||/_carpet|_fence_gate|_door\[|_pressure_plate/.test(s); });
  const seen=new Set<number>(), q:number[]=[];
  for(const k of path) if(Math.floor(k/64)===0&&open(k%64,0)) { seen.add(k); q.push(k); }
  for(let i=0;i<q.length;i++) {
    const k=q[i]!, x=k%64, z=Math.floor(k/64);
    for(const d of bearings) { const nx=x+steps[d][0], nz=z+steps[d][1], nk=nx+64*nz; if(!seen.has(nk)&&open(nx,nz)) { seen.add(nk); q.push(nk); } }
  }
  return seen;
}
/** Cheapest walk from a door to the street-joined path network, or straight to the street edge through a new gap in the boundary.
 * It goes around buildings, chimneys and water and prefers open yard. */
function route(b:Build, L:Layout, path:Set<number>, start:[number,number]):[number,number][] {
  const {g}=b, W=g.w, D=g.d;
  const goal=streetCells(b,path);
  const inGate=(x:number,z:number)=>L.gates.some(gt=>x>=gt.x0&&x<=gt.x1&&z>=gt.z0&&z<=gt.z1);
  const foot=(x:number,z:number)=>!inGate(x,z)&&b.vols.some(v=>inFoot(v,x,z));
  const cost=(x:number,z:number)=>{
    if(goal.has(x+64*z)) return 1;
    if(foot(x,z)&&!/_door\[/.test(g.get(x,1,z))||!g.get(x,0,z)||g.get(x,0,z)==='water') return Infinity;
    let c=1;
    for(const y of [1,2]) { const s=g.get(x,y,z); if(!s||/_fence_gate|_carpet|_door\[/.test(s)) continue; if(!clutter(g,x,y,z)) return Infinity; c+=3; }
    if(x===0||z===0||x===W-1||z===D-1) c+=4;
    if(bearings.some(d=>foot(x+steps[d][0],z+steps[d][1]))) c+=2;
    return c;
  };
  const dist=new Map<number,number>(), prev=new Map<number,number>();
  const heap:[number,number][]=[];
  const push=(d:number,k:number)=>{ heap.push([d,k]); let i=heap.length-1; while(i>0) { const p=(i-1)>>1; if(heap[p]![0]<=d) break; [heap[p],heap[i]]=[heap[i]!,heap[p]!]; i=p; } };
  const pop=()=>{ const top=heap[0]!, last=heap.pop()!; if(heap.length) { heap[0]=last; let i=0; for(;;) { const l=2*i+1, r=l+1; let m=i;
    if(l<heap.length&&heap[l]![0]<heap[m]![0]) m=l; if(r<heap.length&&heap[r]![0]<heap[m]![0]) m=r; if(m===i) break; [heap[m],heap[i]]=[heap[i]!,heap[m]!]; i=m; } } return top; };
  const s0=start[0]+64*start[1];
  if(start[0]<0||start[1]<0||start[0]>=W||start[1]>=D) return [];
  dist.set(s0,0); push(0,s0);
  while(heap.length) {
    const [d,k]=pop();
    if(d>(dist.get(k)??Infinity)) continue;
    const x=k%64, z=Math.floor(k/64);
    if(goal.has(k)||z===0&&cost(x,z)<Infinity) {
      const out:[number,number][]=[];
      for(let c:number|undefined=k;c!==undefined;c=prev.get(c)) out.push([c%64,Math.floor(c/64)]);
      return out;
    }
    for(const dir of bearings) {
      const nx=x+steps[dir][0], nz=z+steps[dir][1];
      if(nx<0||nz<0||nx>=W||nz>=D) continue;
      const nk=nx+64*nz, c=cost(nx,nz);
      if(c===Infinity) continue;
      if(d+c<(dist.get(nk)??Infinity)) { dist.set(nk,d+c); prev.set(nk,k); push(d+c,nk); }
    }
  }
  return [start];
}

const potsFor:Record<StudioBrief['garden'],string[]>={rose:['potted_poppy','potted_red_tulip','potted_pink_tulip'],
  lavender:['potted_allium','potted_cornflower','potted_blue_orchid'],meadow:['potted_dandelion','potted_oxeye_daisy','potted_cornflower']};
/** Window boxes under every window, lanterns beside every outside door and a lit gate in the boundary. */
function dress(b:Build, L:Layout, path:Set<number>, garden:StudioBrief['garden']) {
  const {g,m,c}=b;
  const pots=potsFor[garden];
  const doors=[L.door,...L.annexDoors];
  const nearDoor=(x:number,z:number)=>doors.some(d=>doorCells(d).some(([cx,cz])=>Math.abs(cx-x)+Math.abs(cz-z)<=1));
  for(const v of b.vols) {
    if(v.kind==='wall'||v.kind==='dormer'||v.round) continue;
    for(let x=v.x0;x<=v.x1;x++) for(let z=v.z0;z<=v.z1;z++) {
      if(!isEdge(v,x,z)) continue;
      const dir=sideOf(v,x,z);
      if(!dir) continue;
      const ox=x+steps[dir][0], oz=z+steps[dir][1];
      if(b.vols.some(o=>inFoot(o,ox,oz))||path.has(ox+64*oz)||nearDoor(ox,oz)) continue;
      for(let y=2;y<top(v);y++) {
        if(!/glass/.test(g.get(x,y,z))||/glass/.test(g.get(x,y-1,z))) continue;
        const sill=g.get(ox,y-1,oz);
        if(!sill) { if(!g.inside(ox,y-1,oz)||g.get(ox,y,oz)) continue; g.set(ox,y-1,oz,(v.skin==='timber'||v.skin==='chalet'?m.darkSlab:m.trimSlab)+'[type=top]','detail'); }
        else if(!/_slab\[type=top\]/.test(sill)) continue;
        if(c.ornament==='ornate'||(ox+oz)%2===0) g.put(ox,y,oz,pots[(ox*3+oz+y)%pots.length]!,'detail');
      }
    }
  }
  // A lantern on each side of every ground-floor door, under a bracket or the porch roof.
  for(const d of doors) {
    if(d.vol.base!==0) continue;
    const face=d.face??'north', [dx,dz]=steps[face], cells=doorCells(d);
    const ns=face==='north'||face==='south', [ax,az]=ns?[1,0]:[0,1];
    const first=cells[0]!, last=cells[cells.length-1]!;
    const beside=[[first[0]-ax,first[1]-az],[last[0]+ax,last[1]+az]] as const;
    let lit=0;
    for(const [wx,wz] of beside) {
      const lx=wx+dx, lz=wz+dz;
      if(!g.inside(lx,3,lz)||path.has(lx+64*lz)&&L.pathWidth<3||g.get(lx,2,lz)) continue;
      if(g.get(lx,3,lz)) { if(hangable(g.get(lx,3,lz))) { g.set(lx,2,lz,'lantern[hanging=true]','detail'); lit++; } continue; }
      const wall=g.get(wx,3,wz);
      if(!wall||/glass|_door|_pane|lantern/.test(wall)) continue;
      // A fence bracket from the wall carries the lantern.
      g.set(lx,3,lz,m.darkFence,'detail');
      g.set(lx,2,lz,'lantern[hanging=true]','detail');
      lit++;
    }
    // Otherwise a torch on the wall beside the door, at head height or just above.
    const solid=(s:string)=>!!s&&!/_stairs|_slab|_fence|_wall\[|glass|_pane|_door|_trapdoor|_leaves|ladder|lantern|torch|vine|_banner/.test(s);
    for(const [wx,wz] of beside) for(const y of [2,3]) {
      if(lit) break;
      const lx=wx+dx, lz=wz+dz;
      if(!g.inside(lx,y,lz)||g.get(lx,y,lz)||!solid(g.get(wx,y,wz))||b.vols.some(v=>inFoot(v,lx,lz))) continue;
      g.set(lx,y,lz,'wall_torch[facing='+face+']','detail');
      lit++;
    }
    // Last, a lamp post in the yard close to the door.
    const [ax0,az0]=apron(d);
    const soft=/^(?:short_grass|fern|poppy|dandelion|oxeye_daisy|allium|cornflower|azure_bluet|blue_orchid|[a-z_]*_tulip)$/;
    for(let rr=1;rr<=3&&!lit;rr++) for(let px=ax0-rr;px<=ax0+rr&&!lit;px++) for(let pz=az0-rr;pz<=az0+rr&&!lit;pz++) {
      if(Math.max(Math.abs(px-ax0),Math.abs(pz-az0))!==rr||!g.inside(px,3,pz)) continue;
      if(path.has(px+64*pz)||b.vols.some(v=>inFoot(v,px,pz))||!g.get(px,0,pz)||g.get(px,0,pz)==='water') continue;
      if(g.get(px,1,pz)&&!soft.test(g.get(px,1,pz))||g.get(px,2,pz)||g.get(px,3,pz)) continue;
      if(doors.some(o=>doorCells(o).some(([cx,cz])=>{ const [ox,oz]=steps[o.face??'north']; return cx+ox===px&&cz+oz===pz; }))) continue;
      g.set(px,1,pz,m.darkFence,'detail'); g.set(px,2,pz,m.darkFence,'detail'); g.set(px,3,pz,'lantern','detail');
      lit++;
    }
  }
  // A gate in a timber fence, with lanterns on its posts.
  if(L.fence&&!L.hedge) for(const k of path) {
    const x=k%64, z=Math.floor(k/64);
    if(z!==0) continue;
    g.set(x,1,z,m.fence.replace('_fence','_fence_gate')+'[facing=north,in_wall=false,open=false,powered=false]','site');
    for(const px of [x-1,x+1]) if(!path.has(px+64*z)&&/_fence$/.test(g.get(px,1,z))&&!g.get(px,2,z)) g.set(px,2,z,'lantern','detail');
  }
}

/** Last pass before shapes and pruning: every door and doorway keeps clear floor-level and head-height cells on both sides. */
function repair(b:Build, L:Layout, path:Set<number>) {
  const {g,m}=b;
  const sides:{x:number;y:number;z:number;dx:number;dz:number}[]=[];
  for(const [k,cell] of g.cells) {
    if(!/_door\[/.test(cell.state)||!cell.state.includes('half=lower')) continue;
    const [x,y,z]=decode(k), f=facingOf(cell.state)??'north';
    sides.push({x,y,z,dx:steps[f][0],dz:steps[f][1]});
  }
  for(const o of L.doorways) sides.push({x:o.x,y:o.y,z:o.z,dx:o.axis==='x'?1:0,dz:o.axis==='z'?1:0});
  for(const d of sides) for(const s of [1,-1]) {
    const x=d.x+d.dx*s, z=d.z+d.dz*s;
    for(const y of [d.y,d.y+1]) { const at=g.get(x,y,z); if(at&&!at.endsWith('_carpet')&&clutter(g,x,y,z)) g.set(x,y,z,'',g.role(x,y,z)??'site'); }
    if(d.y===1&&g.inside(x,0,z)&&(!g.get(x,0,z)||g.get(x,0,z)==='water')) g.set(x,0,z,b.vols.some(v=>inFoot(v,x,z))?m.floor:m.path(x,z),'site');
  }
  // Outside doors that still have no walk to the approach get a cleared route.
  for(const d of [L.door,...L.annexDoors]) {
    if(d.vol.base!==0) continue;
    const [ax,az]=apron(d);
    if(streetCells(b,path).has(ax+64*az)) continue;
    for(const [x,z] of route(b,L,path,[ax,az])) {
      path.add(x+64*z);
      if(g.get(x,0,z)==='grass_block'||!g.get(x,0,z)) g.set(x,0,z,m.path(x,z),'site');
      for(const y of [1,2]) if(clutter(g,x,y,z)) g.set(x,y,z,'','site');
    }
  }
}
// ---------------------------------------------------------------- interiors
type InteriorChoice = {palette:InteriorPalette;floor:FloorPattern;rooms:RoomKit[]};
const roomDefaults:Record<Concept['archetype'],RoomKit[]>={
  castle:['dining','library','bar','workshop','kitchen'], tower_house:['library','workshop','lounge'], cottage:['lounge','kitchen','library'],
  manor:['lounge','dining','library','bar','kitchen'], longhouse:['dining','kitchen','workshop'], chalet:['lounge','kitchen','library'],
  courtyard:['dining','lounge','garden','library'],
};
export function interiorChoice(c:Concept, theme:StudioBrief['theme']):InteriorChoice {
  const palette=c.palette??(c.archetype==='cottage'||c.archetype==='chalet'?'cottage':c.archetype==='castle'||c.archetype==='manor'?(theme==='tide'?'coastal':'royal')
    :theme==='tide'?'coastal':'rustic');
  return {palette,floor:c.floor??(palette==='modern'?'checker':palette==='royal'?'border':'boards'),rooms:c.rooms??[]};
}
const walkable=(s:string)=>s===''||s.endsWith('_carpet')||/^(?:ladder|[a-z_]*_door|[a-z_]*_pressure_plate)(?:\[|$)/.test(s);
/** Interior floor on one level reached from the seeds, after cutting doorways through inner walls into any closed-off part. */
function joinFloor(b:Build, L:Layout, y:number, seeds:[number,number][]) {
  const {g,m}=b;
  const W=g.w, D=g.d;
  const rooms=b.vols.filter(v=>['main','wing','annex','bay','pavilion'].includes(v.kind)&&v.base<y&&y<top(v));
  const within=(x:number,z:number)=>rooms.some(v=>inFoot(v,x,z)&&!isEdge(v,x,z))||L.doorways.some(o=>o.y===y&&o.x===x&&o.z===z);
  const open=(x:number,z:number)=>x>=0&&z>=0&&x<W&&z<D&&within(x,z)&&walkable(g.get(x,y,z))&&walkable(g.get(x,y+1,z))
    &&!!g.get(x,y-1,z)&&g.get(x,y-1,z)!=='water';
  const key=(x:number,z:number)=>x+64*z;
  const grow=(from:[number,number][], into:Set<number>)=>{
    const q=from.filter(([x,z])=>open(x,z)&&!into.has(key(x,z))).map(([x,z])=>key(x,z));
    for(const k of q) into.add(k);
    for(let i=0;i<q.length;i++) {
      const k=q[i]!, x=k%64, z=Math.floor(k/64);
      for(const d of bearings) { const nx=x+steps[d][0], nz=z+steps[d][1], nk=key(nx,nz); if(!into.has(nk)&&open(nx,nz)) { into.add(nk); q.push(nk); } }
    }
  };
  const reach=new Set<number>();
  grow(seeds,reach);
  if(!reach.size) return reach;
  // Closed-off parts of at least six cells are worth a doorway. Smaller pockets stay closed.
  const big=new Set<number>();
  {
    const seen=new Set<number>(reach);
    for(let x=1;x<W-1;x++) for(let z=1;z<D-1;z++) {
      if(seen.has(key(x,z))||!open(x,z)) continue;
      const part=new Set<number>();
      grow([[x,z]],part);
      for(const k of part) seen.add(k);
      if(part.size>=6) for(const k of part) big.add(k);
    }
  }
  for(let pass=0;pass<12;pass++) {
    let best:{x:number;z:number;axis:'x'|'z';score:number}|undefined;
    for(let x=1;x<W-1;x++) for(let z=1;z<D-1;z++) {
      if(!big.has(key(x,z))||reach.has(key(x,z))) continue;
      for(const d of bearings) {
        const wx=x+steps[d][0], wz=z+steps[d][1], ox=wx+steps[d][0], oz=wz+steps[d][1];
        if(!reach.has(key(ox,oz))||/ladder/.test(g.get(x,y-1,z)+g.get(ox,y-1,oz)+g.get(x,y,z)+g.get(ox,y,oz))) continue;
        const lo=g.get(wx,y,wz), hi=g.get(wx,y+1,wz);
        if(!lo||!hi||g.role(wx,y,wz)!=='wall'||/_door|ladder/.test(lo+hi)||!g.get(wx,y-1,wz)) continue;
        // Plain wall first, then timber posts, then glass. Keep clear of corners.
        const side:[number,number]=[steps[d][1],steps[d][0]];
        const corner=[1,-1].some(sg=>!g.get(wx+side[0]*sg,y,wz+side[1]*sg)&&!within(wx+side[0]*sg,wz+side[1]*sg));
        const score=(/_log|_stem|_wood|_hyphae/.test(lo+hi)?4:0)+(/glass|_pane/.test(lo+hi)?2:0)+(corner?8:0);
        if(!best||score<best.score) best={x:wx,z:wz,axis:steps[d][0]?'x':'z',score};
      }
    }
    if(!best) break;
    g.set(best.x,y,best.z,'','wall'); g.set(best.x,y+1,best.z,'','wall');
    if(g.role(best.x,y-1,best.z)==='wall') g.set(best.x,y-1,best.z,y===1?m.floor:m.planks,'foundation');
    L.doorways.push({x:best.x,y,z:best.z,axis:best.axis,label:'Doorway '+best.x+','+y+','+best.z});
    grow([[best.x,best.z]],reach);
  }
  return reach;
}
/** Ladders, rooms and furniture for every furnished volume. A bed is guaranteed before anything else is placed. */
function interiors(b:Build, L:Layout, brief:StudioBrief, wood:string):RoomFact[] {
  const {g,m,c,r}=b;
  const choice=interiorChoice(c,brief.theme);
  const homes=b.vols.filter(v=>v.furnish&&v.x1-v.x0>=4&&v.z1-v.z0>=4&&['main','wing','annex'].includes(v.kind));
  const inside=(v:Vol)=>(x:number,z:number)=>inFoot(v,x,z)&&!isEdge(v,x,z)&&!L.gates.some(t=>x>=t.x0&&x<=t.x1&&z>=t.z0&&z<=t.z1);
  // Ground floors are entered from every outside door. Closed-off parts get a doorway; what stays closed is left empty.
  const reach=new Map<number,Set<number>>();
  const insideOf=(d:Door):[number,number][]=>doorCells(d).map(([x,z])=>[x-steps[d.face??'north'][0],z-steps[d.face??'north'][1]]);
  reach.set(1,joinFloor(b,L,1,[L.door,...L.annexDoors].filter(d=>d.vol.base===0).flatMap(insideOf)));
  const reached=(x:number,y:number,z:number)=>reach.get(y)?.has(x+64*z)??false;
  // A ladder against the outer wall, corners first, with solid wall behind it at every height. Windows behind it become wall.
  const ladders:[Vol,number,number][]=[];
  for(const v of [...homes].sort((a,e)=>a.base-e.base)) {
    if(v.levels<2||!reached(v.x0,v.base+1,v.z0)&&![...Array(v.x1-v.x0+1).keys()].some(i=>[...Array(v.z1-v.z0+1).keys()].some(j=>reached(v.x0+i,v.base+1,v.z0+j)))) continue;
    const yTop=v.base+(v.levels-1)*v.sh+1, open=inside(v);
    const spots:[number,number,Dir][]=[];
    for(let x=v.x0+1;x<v.x1;x++) for(let z=v.z0+1;z<v.z1;z++) for(const f of bearings) {
      const bx=x-steps[f][0], bz=z-steps[f][1];
      if(open(x,z)&&isEdge(v,bx,bz)) spots.push([x,z,f]);
    }
    const corner=([x,z]:[number,number,Dir])=>Math.min(x-v.x0,v.x1-x)+Math.min(z-v.z0,v.z1-z)+(z<(v.z0+v.z1)/2?1:0);
    spots.sort((a,e)=>corner(a)-corner(e));
    const behind=(x:number,z:number,f:Dir)=>[x-steps[f][0],z-steps[f][1]] as const;
    const nearDoor=(x:number,z:number)=>bearings.some(d=>/_door|^$/.test(g.get(x+steps[d][0],v.base+1,z+steps[d][1]))&&!open(x+steps[d][0],z+steps[d][1]));
    const fits=([x,z,f]:[number,number,Dir], strict:boolean)=>{
      const [bx,bz]=behind(x,z,f);
      if(!reached(x,v.base+1,z)) return false;
      for(let y=v.base+1;y<=yTop;y++) {
        const w=g.get(bx,y,bz);
        if(g.get(x,y,z)&&g.role(x,y,z)!=='foundation'||!w||/_door|ladder/.test(w)||strict&&/glass|_pane/.test(w)) return false;
      }
      return !nearDoor(x,z);
    };
    const spot=spots.find(s=>fits(s,true))??spots.find(s=>fits(s,false));
    if(!spot) continue;
    const [x,z,f]=spot, [bx,bz]=behind(x,z,f);
    for(let y=v.base+1;y<=yTop;y++) {
      if(/glass|_pane/.test(g.get(bx,y,bz))) g.set(bx,y,bz,wallBlock(b,v,bx,y,bz),'wall');
      g.set(x,y,z,'ladder[facing='+f+']','interior');
    }
    ladders.push([v,x,z]);
  }
  // Each upper floor is entered from a ladder, once every ladder stands.
  for(const [v,x,z] of ladders) for(let k=1;k<v.levels;k++) {
    const y=v.base+k*v.sh+1, got=joinFloor(b,L,y,[[x,z]]);
    const into=reach.get(y)??new Set<number>();
    for(const c of got) into.add(c);
    reach.set(y,into);
  }
  type Slot = Room & {vol:Vol;k:number;cells:Set<number>};
  const slots:Slot[]=[];
  const doorVol=L.door.vol.kind==='bay'||L.door.vol.kind==='pavilion'?homes.find(v=>v.kind==='main')??homes[0]:L.door.vol;
  const front=insideOf(L.door).map(([x,z])=>x+64*z);
  // A room is one connected stretch of reachable floor on one level. Doorways and gate passages stay clear.
  for(const [y,cells] of [...reach].sort((a,e)=>a[0]-e[0])) {
    const ways=new Set(L.doorways.filter(o=>o.y===y).map(o=>o.x+64*o.z));
    const free=new Set([...cells].filter(k=>!ways.has(k)&&!L.gates.some(t=>k%64>=t.x0&&k%64<=t.x1&&Math.floor(k/64)>=t.z0&&Math.floor(k/64)<=t.z1)));
    const done=new Set<number>();
    for(const k0 of free) {
      if(done.has(k0)) continue;
      const part=new Set([k0]), q=[k0];
      for(let i=0;i<q.length;i++) {
        const k=q[i]!;
        for(const d of bearings) { const n=k+steps[d][0]+64*steps[d][1]; if(free.has(n)&&!part.has(n)&&Math.abs(n%64-k%64)<=1) { part.add(n); q.push(n); } }
      }
      for(const k of part) done.add(k);
      if(part.size<4) continue;
      const xs=[...part].map(k=>k%64), zs=[...part].map(k=>Math.floor(k/64));
      const tally=(v:Vol)=>[...part].filter(k=>inFoot(v,k%64,Math.floor(k/64))).length;
      const host=[...b.vols].filter(v=>v.base<y&&y<top(v)).sort((a,e)=>tally(e)-tally(a)||(homes.includes(e)?1:0)-(homes.includes(a)?1:0))[0];
      if(!host) continue;
      const k=Math.max(0,Math.min(host.levels-1,Math.floor((y-1-host.base)/host.sh)));
      const h=k<host.levels-1||!sloped(host.roof)?host.sh-1:host.sh;
      const x0=Math.min(...xs), z0=Math.min(...zs);
      slots.push({label:(host.kind==='annex'?'Outbuilding':host.kind==='wing'?'Wing':host.kind==='main'?'House':'Hall')+' '
        +(y===1?'ground floor':'floor '+(k+1))+' '+x0+','+z0,
        kind:'lounge',x0,z0,x1:Math.max(...xs),z1:Math.max(...zs),y,h,ground:y===1,main:y===1&&front.some(f=>part.has(f)),
        accent:slots.length,vol:host,k,cells:part,mask:(x:number,z:number)=>part.has(x+64*z)});
    }
  }
  if(!slots.length&&brief.amenities) throw new DesignCheckError(['Choose a larger plot with an accessible room for the requested fittings.']);
  if(!slots.length) return [];
  const area=(s:Slot)=>s.cells.size;
  // Narrow strips and vestibules are halls. The main room is then the largest ground-floor room of the house.
  const narrow=(s:Slot)=>s.cells.size<12||Math.min(s.x1-s.x0,s.z1-s.z0)<2;
  const halls=new Set(slots.filter(narrow));
  if(slots.some(s=>s.main&&halls.has(s))||!slots.some(s=>s.main)) {
    for(const s of slots) s.main=false;
    const rank=(list:Slot[])=>list.sort((a,e)=>(e.vol===doorVol?1:0)-(a.vol===doorVol?1:0)||area(e)-area(a))[0];
    // A house too small for anything but a hall lives in that hall.
    const main=rank(slots.filter(s=>s.ground&&!halls.has(s)))??rank(slots.filter(s=>s.ground))??rank([...slots]);
    if(main) { main.main=true; halls.delete(main); }
  }
  // The bedroom: upstairs in the house, else a wing or outbuilding, else a sleeping corner in the only room.
  const order=[...slots].sort((a,e)=>{
    const rank=(s:Slot)=>halls.has(s)?11:s.vol.kind==='annex'?10:s.main?9:s.k>0&&s.vol===doorVol?0:s.k>0?1:s.vol.kind==='wing'?2:4;
    return rank(a)-rank(e)||area(a)-area(e);
  });
  // A house with one room sleeps in a corner of it; outbuildings only take the bed when the house cannot.
  const bedroom=order.find(s=>!halls.has(s)&&!s.main&&s.vol.kind!=='annex');
  const wanted=[...choice.rooms.filter(k=>k!=='bedroom'),...roomDefaults[c.archetype].filter(k=>!choice.rooms.includes(k))];
  const kinds=new Map<Slot,RoomKind>();
  for(const s of halls) if(s!==bedroom) kinds.set(s,'hall');
  if(bedroom) kinds.set(bedroom,'bedroom');
  const main=slots.find(s=>s.main)??slots[0]!;
  if(!kinds.has(main)) kinds.set(main,slots.length===1?'studio':wanted.shift()??'lounge');
  const annexKinds:RoomKit[]=['workshop','kitchen','garden','bar'];
  for(const s of [...slots].sort((a,e)=>area(e)-area(a))) {
    if(kinds.has(s)) continue;
    let kind:RoomKind|undefined;
    if(s.vol.kind==='annex') { const i=wanted.findIndex(k=>annexKinds.includes(k)); kind=i>=0?wanted.splice(i,1)[0]:'workshop'; }
    else if(s.k>0&&!choice.rooms.length) kind=[...kinds.values()].includes('bedroom')&&r.chance(.5)?'library':'bedroom';
    kind??=wanted.shift()??(r.chance(.5)?'bedroom':'library');
    kinds.set(s,kind);
  }
  const facts:RoomFact[]=[];
  const furnished=new Set<Slot>();
  const requested=brief.amenities&&{...brief.amenities};
  let bed=false;
  const fill=(s:Slot, requireBed:boolean)=>{
    const room:Room={...s,kind:kinds.get(s)!};
    const result=furnishRoom(g,room,choice.palette,choice.floor,brief.theme,wood,m.dark,random(b.seed,'room/'+s.label),requireBed,requested);
    furnished.add(s);
    if(result.bed) bed=true;
    facts.push({label:s.label,kind:room.kind,x0:s.x0,z0:s.z0,x1:s.x1,z1:s.z1,y:s.y,h:s.h,main:s.main,pieces:result.pieces,features:result.features,
      mask:s.mask});
    return result.bed;
  };
  // Bed first: the bedroom, then any other room in bedroom order until one takes a bed.
  const sleepers=[...(bedroom?[bedroom]:[]),...order.filter(s=>s!==bedroom)];
  for(const s of sleepers) {
    if(bed) break;
    fill(s,true);
  }
  for(const s of slots) if(!furnished.has(s)) fill(s,false);
  if(requested&&(requested.portal||requested.enchanting||requested.storage>0)) {
    const missing=[requested.portal&&'a 4 × 5 Nether portal frame',requested.enchanting&&'an enchanting library',
      requested.storage>0&&requested.storage+' more barrels'].filter(Boolean);
    throw new DesignCheckError(['Choose a larger plot or a wider room for '+missing.join(' and ')+'.']);
  }
  return facts;
}

// ---------------------------------------------------------------- finishing passes
const facingOf=(s:string)=>(/facing=(north|south|east|west)/.exec(s)?.[1]) as Dir|undefined;
const halfOf=(s:string)=>/half=top/.test(s)?'top':'bottom';
const ccw:Record<Dir,Dir>={north:'west',west:'south',south:'east',east:'north'};
const decode=(key:number)=>{ const y=Math.floor(key/4096), rest=key%4096; return [rest%64,y,Math.floor(rest/64)] as const; };

/** Corner shapes follow the game's own stair rule, so previews match placed blocks. */
function stairShapes(g:Grid) {
  const shapes=new Map<number,string>();
  for(const [key,cell] of g.cells) {
    if(!cell.state.includes('_stairs[')) continue;
    const [x,y,z]=decode(key);
    const facing=facingOf(cell.state)!, half=halfOf(cell.state);
    const stairAt=(dir:Dir)=>{ const s=g.get(x+steps[dir][0],y,z+steps[dir][1]); return s.includes('_stairs[')&&halfOf(s)===half?facingOf(s):undefined; };
    const differs=(dir:Dir)=>{ const f=stairAt(dir); return f===undefined||f!==facing; };
    const crosses=(f:Dir)=>(f==='east'||f==='west')!==(facing==='east'||facing==='west');
    let shape='straight';
    const ahead=stairAt(facing);
    if(ahead&&crosses(ahead)&&differs(back[ahead])) shape=ahead===ccw[facing]?'outer_left':'outer_right';
    else {
      const behind=stairAt(back[facing]);
      if(behind&&crosses(behind)&&differs(behind)) shape=behind===ccw[facing]?'inner_left':'inner_right';
    }
    if(shape!=='straight') shapes.set(key,cell.state.replace(']',',shape='+shape+']'));
  }
  for(const [key,state] of shapes) g.cells.get(key)!.state=state;
}

function connections(g:Grid) {
  const updates:[number,string][]=[];
  for(const [key,cell] of g.cells) {
    const name=cell.state.split('[')[0]!;
    if(!/(?:_fence|_pane|_wall|iron_bars)$/.test(name)||name.endsWith('_wall_banner')) continue;
    const [x,y,z]=decode(key);
    const wall=name.endsWith('_wall');
    const links=bearings.map(dir=>{
      const linked=connects(name,dir,g.get(x+steps[dir][0],y,z+steps[dir][1]));
      return dir+'='+(wall?(linked?'low':'none'):String(linked));
    });
    updates.push([key,name+'['+links.join(',')+']']);
  }
  for(const [key,state] of updates) g.cells.get(key)!.state=state;
}

const plant=/^(?:poppy|red_tulip|pink_tulip|orange_tulip|white_tulip|oxeye_daisy|dandelion|allium|cornflower|azure_bluet|blue_orchid|short_grass|fern|azalea|flowering_azalea)$/;
/** Drops anything that would pop off or float, then keeps only cells joined to the ground layer. */
function settle(g:Grid) {
  let removed=0;
  for(let pass=0;pass<2;pass++) for(const [key,cell] of [...g.cells]) {
    const [x,y,z]=decode(key);
    const s=cell.state, below=g.get(x,y-1,z), above=g.get(x,y+1,z);
    let bad=false;
    if(plant.test(s)) bad=!ground.test(below);
    else if(s==='lily_pad') bad=below!=='water';
    else if(s==='lantern') bad=!below||plant.test(below)||below.endsWith('_carpet')||below.includes('_door')||below==='water';
    else if(s==='lantern[hanging=true]') bad=!hangable(above);
    else if(s.endsWith('_carpet')) bad=!below||below.endsWith('_carpet');
    else if(s.startsWith('vine[')) { const dir=/(north|south|east|west)=true/.exec(s)?.[1] as Dir; bad=!g.get(x+steps[dir][0],y,z+steps[dir][1]); }
    else if(s.includes('_door[')&&s.includes('half=lower')) bad=!below||!above.includes('_door');
    else if(s.includes('_door[')&&s.includes('half=upper')) bad=!below.includes('_door');
    else if(s.includes('_bed[')) {
      const f=facingOf(s)!, [dx,dz]=steps[s.includes('part=head')?back[f]:f];
      bad=!g.get(x+dx,y,z+dz).includes('_bed[');
    }
    if(bad) { g.cells.delete(key); removed++; }
  }
  const seen=new Set<number>();
  const queue:number[]=[];
  for(const key of g.cells.keys()) if(key<4096) { seen.add(key); queue.push(key); }
  for(let i=0;i<queue.length;i++) {
    const [x,y,z]=decode(queue[i]!);
    for(const [dx,dy,dz] of [[1,0,0],[-1,0,0],[0,1,0],[0,-1,0],[0,0,1],[0,0,-1]] as const) {
      if(!g.inside(x+dx,y+dy,z+dz)) continue;
      const n=g.key(x+dx,y+dy,z+dz);
      if(seen.has(n)||!g.cells.has(n)) continue;
      seen.add(n); queue.push(n);
    }
  }
  for(const key of [...g.cells.keys()]) if(!seen.has(key)) { g.cells.delete(key); removed++; }
  return removed;
}

const syllables=['Ash','Briar','Cinder','Dawn','Elder','Fern','Gale','Haven','Iron','Juniper','Kestrel','Lark','Moss','North',
  'Oak','Pine','Quill','Raven','Stone','Thorn','Umber','Vale','Willow','Wren','Amber','Silver','Hollow','Frost','Ember','Heath'];
const endings=['mere','ford','wick','crest','gate','moor','brook','fell','combe','haven','ridge','holt','stead','vale'];
const titles:Record<Concept['archetype'],string[]>={castle:['Castle','Keep','Hold','Fortress'],tower_house:['Tower','Spire','Watch'],
  cottage:['Cottage','Croft','Cottage'],manor:['Manor','Hall','House'],longhouse:['Longhouse','Hall','Lodge'],
  chalet:['Chalet','Lodge'],courtyard:['Court','Cloister','House']};

export function designName(c:Concept, seed:number) {
  const r=random(seed,'name');
  const first=r.pick(syllables);
  const end=r.pick(endings.filter(e=>e!==first.toLowerCase()));
  return first+end+' '+r.pick(titles[c.archetype]);
}

/** Lays out and builds one concept. `pruned` counts cells the settle pass removed. */
export function composeConcept(c:Concept, brief:StudioBrief, width:number, depth:number, wood:string) {
  if(![width,depth].every(n=>Number.isInteger(n)&&n>=7&&n<=64)) throw new RangeError('Each side must be 7–64 blocks');
  if(!Number.isInteger(brief.seed)||brief.seed<0) throw new RangeError('Seed must be a non-negative integer');
  const seed=brief.seed;
  const r=random(seed,shellCode(c)+'/'+width+'x'+depth+'/'+wood+'/'+brief.theme+'/'+brief.tower);
  const noise=(x:number,y:number,z:number)=>{
    let n=Math.imul(x+117,0x2c1b3c6d)^Math.imul(y+793,0x297a2d39)^Math.imul(z+11,0x9e3779b9|0)^seed;
    n=Math.imul(n^(n>>>16),0x7feb352d); n=Math.imul(n^(n>>>15),0x846ca68b|0);
    return ((n^(n>>>16))>>>0)/4294967296;
  };
  const g=new Grid(width,depth);
  const m=materials(c,brief,wood,random(seed,'materials/'+brief.theme+'/'+c.archetype),noise);
  const skin:Skin=c.archetype==='castle'||c.archetype==='tower_house'?'stone'
    :c.archetype==='courtyard'||c.archetype==='manor'?(light.test(m.wallBlock)||m.wallBlock.includes('terracotta')?'plaster':'stone')
    :c.archetype==='chalet'?'chalet':'timber';
  const ctx:Ctx={W:width,D:depth,c,r,west:brief.tower==='left',skin,sh:brief.amenities?.portal?6:c.archetype==='castle'?5:c.archetype==='manor'&&c.ornament==='ornate'?5:4,
    has:f=>c.features.includes(f)};
  const L=c.archetype==='castle'?castle(ctx):c.archetype==='tower_house'?towerHouse(ctx):c.archetype==='courtyard'?courtyard(ctx):generic(ctx);
  compose(ctx,L);
  fillPlot(ctx,L);
  const vols=L.vols.filter(v=>v.x0>=0&&v.z0>=0&&v.x1<width&&v.z1<depth&&v.x1-v.x0>=2&&v.z1-v.z0>=2);
  // A projection that no longer fits gives its entrance back to the main block.
  if(!vols.includes(L.door.vol)) {
    const host=vols.find(v=>v.kind==='main')??vols.find(v=>v.kind!=='wall'&&v.kind!=='tower'&&v.kind!=='dormer');
    if(!host) throw new Error('Entrance volume left the plot');
    L.door=centerDoor(host);
  }
  for(const v of vols) if(v.rr) v.rr={x0:Math.max(0,v.rr.x0),z0:Math.max(0,v.rr.z0),x1:Math.min(width-1,v.rr.x1),z1:Math.min(depth-1,v.rr.z1)};
  L.vols=vols;
  // Outbuilding doors face the deepest open yard, never a neighbouring wall.
  L.annexDoors=L.annexDoors.filter(a=>vols.includes(a.vol)).flatMap(a=>a.fixed?[a]:orientDoor(ctx,L,a.vol));
  const b:Build={g,m,c,r,vols,noise,seed};
  for(let x=0;x<width;x++) for(let z=0;z<depth;z++) g.set(x,0,z,'grass_block','site');
  const order=(v:Vol)=>v.kind==='wall'?0:v.kind==='main'||v.kind==='annex'?1:v.kind==='wing'?2:v.kind==='bay'||v.kind==='pavilion'?3:v.kind==='gate'?4:v.kind==='tower'?5:6;
  for(const v of [...vols].sort((a,e)=>order(a)-order(e))) raise(b,v);
  openings(b,L);
  door(b,L.door);
  for(const a of L.annexDoors) door(b,a);
  buttresses(b);
  for(const v of vols) placeWindows(b,v);
  flatTops(b);
  const field=roofs(b);
  chimneys(b,L,field);
  porchAndBalconies(b,L);
  arcades(b,L);
  articulate(b,L);
  banners(b,L);
  ivy(b);
  const rooms=interiors(b,L,brief,wood);
  const {path,entrance}=landscape(b,L);
  dress(b,L,path,brief.garden);
  repair(b,L,path);
  // A shaded grass block can turn to dirt before a survival crew finishes the roof.
  // Extend the plinth under projecting stonework in the design itself.
  for(let x=0;x<width;x++) for(let z=0;z<depth;z++) {
    if(g.get(x,0,z)!=='grass_block') continue;
    const cover=g.get(x,1,z);
    if(cover&&!plant.test(cover)&&!/_leaves|_fence|_wall|_carpet|_banner|torch|lantern|vine|potted_|flower_pot/.test(cover))
      g.set(x,0,z,m.base,'foundation');
  }
  // The plot is a work area. Empty yard cells are air above the existing
  // ground, so they never become hundreds of paid, raised grass tiles.
  const clearGround:{x:number;z:number}[]=[];
  // Let the landscape run up to the walls. Only unbuilt lawn and
  // incidental flowers can recede. Keep the approach and every foundation.
  for(let x=0;x<width;x++) for(let z=0;z<depth;z++) {
    if(g.get(x,0,z)!=='grass_block'||path.has(x+64*z)) continue;
    const cover=g.get(x,1,z);
    if(cover&&(!plant.test(cover)||g.role(x,1,z)!=='site'||g.get(x,2,z))) continue;
    const edge=Math.min(x,z,width-x-1,depth-z-1);
    const corner=Math.min(x,width-x-1)+Math.min(z,depth-z-1);
    const band=1+Math.floor(3*noise(x>>2,6,z>>2)+noise(x,4,z));
    if(edge>=band&&corner>5) {
      if(cover) continue;
      clearGround.push({x,z});
    }
    g.set(x,0,z,'','site');
    if(cover) g.set(x,1,z,'','site');
  }
  stairShapes(g);
  connections(g);
  const pruned=settle(g);
  const blocks:StudioBlock[]=[];
  let height=0;
  for(const [key,cell] of g.cells) {
    const [x,y,z]=decode(key);
    blocks.push({x,y,z,state:cell.state,role:cell.role});
    height=Math.max(height,y+1);
  }
  blocks.sort((a,e)=>a.y-e.y||a.z-e.z||a.x-e.x);
  const d=L.door;
  const plan={name:designName(c,seed),width,depth,height,blocks,preserveGround:true,clearGround} as StudioPlan;
  const streets=[...path].filter(k=>Math.floor(k/64)===0).map(k=>({x:k%64,z:0}));
  const facts:DesignFacts={entrance:streets.length?streets:entrance,openings:L.doorways,rooms,
    buildings:vols.filter(v=>v.kind!=='wall'&&v.kind!=='dormer').map(v=>({x0:v.x0,z0:v.z0,x1:v.x1,z1:v.z1,label:v.kind}))};
  const audit=auditPlan(plan,facts);
  return {plan,pruned,door:{x:d.x,y:d.vol.base+1,z:d.z,w:d.w},facts,audit};
}

/** A design that fails the walk, door or bed check is not shown or exported. The error names the problem. */
export class DesignCheckError extends Error {
  readonly problems:string[];
  constructor(problems:string[]) { super('This design failed its checks: '+problems.join(' ')); this.name='DesignCheckError'; this.problems=problems; }
}
export function checkedConcept(c:Concept, brief:StudioBrief, width:number, depth:number, wood:string) {
  const out=composeConcept(c,brief,width,depth,wood);
  if(out.audit.problems.length) throw new DesignCheckError(out.audit.problems);
  return out;
}
export function conceptHouse(c:Concept, brief:StudioBrief, width:number, depth:number, wood:string):StudioPlan {
  const fit=brief.fit;
  if(!fit||fit.width!==width||fit.depth!==depth) return checkedConcept(c,brief,width,depth,wood).plan;
  const inner=checkedConcept(c,brief,fit.across,fit.back,wood).plan;
  const offset=<T extends {x:number;z:number}>(b:T)=>({...b,x:b.x+fit.left,z:b.z+fit.front});
  return {...inner,width,depth,blocks:inner.blocks.map(offset),clearGround:(inner.clearGround??[]).map(offset)};
}
