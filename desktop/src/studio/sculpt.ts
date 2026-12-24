import { bearings, steps, type Dir } from './blocks.ts';
import { blockInfo, pierced } from './catalog.ts';
import type { Finish } from './textures.ts';

export type V3 = [number,number,number];
export type Surface = {id:string; finish?:Finish; emission?:number};
type Shapes = {
  box:(lo:V3, hi:V3, surface?:Surface)=>void;
  cross:(bottom:number, height:number,width:number, surface:Surface)=>void;
  lamp:(height:number,cold?:boolean,power?:number,dx?:number,dz?:number)=>void;
};
/** Whether a block hides the faces next to it. The shared table knows every block a design may name;
 * the pattern below covers the rest of a foreign schematic. */
export function opaque(id:string) {
  const shape=blockInfo(id)?.shape;
  if(shape)return /^(?:cube|column)$/.test(shape)&&!pierced(id);
  if(id==='trapped_chest')return false;
  return !/(_stairs|_slab|_wall|_fence|_gate|_door|_trapdoor|_pane|glass|iron_bars|lantern|chain|ladder|lightning_rod|_leaves|azalea|_button|_plate|carpet|_rail|_banner|_sign|campfire|torch|pot|^potted_.*|_bed|_sapling|^vine|^water|^lily_pad|^rail|^grass|_grass|fern|poppy|tulip|peony|allium|cornflower|tall_grass|lilac|bush|daisy|orchid|bluet|petals|dandelion|sunflower|_mushroom)$/.test(id);
}
export function sculpt(id:string, props:Record<string,string>, {box,cross,lamp}:Shapes) {
  const facing=(props.facing??'north') as Dir;
  const dir=steps[facing] ?? steps.north;
  const panel=(x:number,y:number,z:number,w:number,h:number,d:number,surface:Surface,face:Dir=facing)=>{
    const [dx,dz]=steps[face] ?? steps.north;
    if(dz) box([x,y,dz<0?1-z-d:z],[x+w,y+h,dz<0?1-z:z+d],surface);
    else box([dx<0?1-z-d:z,y,x],[dx<0?1-z:z+d,y+h,x+w],surface);
  };
  // Copper parts age like the full blocks. Everything else is dark wrought iron.
  const age=/^(?:waxed_)?(exposed_|weathered_|oxidized_)?copper_/.exec(id);
  const iron:Surface={id:age?age[1]?age[1]+'copper':'copper_block':'iron'}, plank:Surface={id,finish:'board'}, post:Surface={id,finish:'wood'};
  if(id.endsWith('_stairs')) {
    const top=props.half==='top';
    box([0,top?.5:0,0],[1,top?1:.5,1]);
    const [dx,dz]=dir;
    const rise=(x:number,z:number)=>box([x>0?.5:0,top?0:.5,z>0?.5:0],[x<0?.5:1,top?.5:1,z<0?.5:1]);
    const hand=props.shape?.endsWith('_left')?-1:1;
    if(props.shape?.startsWith('outer_'))rise(dx-hand*dz,dz+hand*dx);
    else {
      rise(dx,dz);
      if(props.shape?.startsWith('inner_'))rise(-dx-hand*dz,-dz+hand*dx);
    }
  } else if(id.endsWith('_slab')){
    const top=props.type==='top';
    box([0,top?.5:0,0],[1,top||props.type==='double'?1:.5,1]);
  } else if(id.endsWith('_wall') || id.endsWith('_fence')){
    const wall=id.endsWith('_wall'), half=wall?.25:.125;
    if(!wall || props.up!=='false') box([.5-half,0,.5-half],[.5+half,1,.5+half],wall?undefined:post);
    for (const side of bearings) {
      const link=props[side];
      if(link!=='true' && link!=='low' && link!=='tall') continue;
      if(wall) panel(.3125,0,.5,.375,link==='tall'?1:.875,.5,{id},side);
      else for(const y of [.375,.75]) panel(.4375,y,.625,.125,.1875,.375,plank,side);
    }
  } else if(id.endsWith('_pane')||id.endsWith('_bars')){
    const bars=id.endsWith('_bars');
    const glass:Surface=bars ? iron:{id,finish:'glass',emission:id.includes('stained')?.72:.19};
    if(!bars&&/yellow|orange/.test(id))lamp(.52,false,.32);
    const x=props.west==='true'||props.east==='true', z=props.north==='true'||props.south==='true';
    if (bars) {
      box([.456,0,.456],[.544,1,.544],iron);
      for(const side of bearings) if(props[side]==='true') {
        panel(.46,0,.78,.08,1,.08,iron,side);
        for(const y of [0,.925])panel(.456,y,.5,.088,.075,.5,iron,side);
      }
    } else {
      if(x || !z) box([props.west==='true'||!x?0:.44,0,.442],[props.east==='true'||!x?1:.56,1,.558],glass);
      if(z) box([.44,0,props.north==='true'?0:.44],[.56,1,props.south==='true'?1:.56],glass);
    }
  } else if(id.endsWith('glass')) {
    if(/yellow|orange/.test(id))lamp(.5,false,.44);
    box([0,0,0],[1,1,1],{id,finish:'glass',emission:id.includes('stained')?.72:.17});
  } else if(id.endsWith('_fence_gate')) {
    const side=dir[0]?'east':'south',low=props.in_wall==='true'?.1875:0;
    for(const x of [0,.84]) panel(x,.25-low,.38,.16,.75,.24,post,side);
    if(props.open==='true') for(const x of [0,.84])for(const y of [.32,.75]) panel(x,y-low,.6,.13,.16,.4,plank,facing);
    else for(const y of [.32,.75]) panel(.14,y-low,.415,.72,.16,.17,plank,side);
  } else if(id.endsWith('_trapdoor')){
    if(props.open==='true') panel(0,0,0,1,1,.1875,{id,finish:'hatch'});
    else {
      const y=props.half==='top'?.8125:0;
      box([0,y,0],[1,y+.1875,1],{id,finish:'hatch'});
    }
  } else if(id.endsWith('_door')){
    const upper=props.half==='upper';
    const face=props.open==='true'?bearings[(bearings.indexOf(facing)+(props.hinge==='right'?1:3))%4]!:facing;
    panel(0,0,0,1,1,.1875,{id,finish:upper?'upperDoor':'door'},face);
    if(!upper) for (const depth of [-.08,.1875]) {
      const right=(props.hinge==='right')!==(face==='north'||face==='east');
      panel(right?.14:.76,.72,depth,.10,.12,.09,{id:'brass'},face);
    }
  } else if(/(?:^|_)lantern$/.test(id)&&!opaque(id)){
    const hanging=props.hanging==='true', y=hanging?.21:0;
    box([.285,y,.285],[.715,y+.085,.715],iron);
    box([.31,y+.08,.31],[.69,y+.49,.69],{id:id.startsWith('soul')?'soul_lantern':'lantern',emission:1.5});
    box([.275,y+.49,.275],[.725,y+.58,.725],iron);
    box([.373,y+.58,.373],[.627,y+.68,.627],iron);
    box([.455,y+.68,.455],[.545,y+.79,.545],iron);
    lamp(y+.3,id.startsWith('soul'));
  } else if(id.endsWith('wall_torch')){
    const cold=/^soul|^copper/.test(id),dull=id.startsWith('redstone');
    for(let step=0;step<4;step++)panel(.4375,.19+step*.125,step*.0625,.125,.16,.125,{id:'oak'});
    panel(.422,.69,.23,.156,.125,.156,{id:cold?'soul_lantern':'embers',emission:1.1});
    panel(.45,.815,.26,.1,.075,.1,{id:cold?'soul_lantern':dull?'embers':'flame',emission:1.5});
    lamp(.8,cold,dull?.35:.86,-dir[0]*.19,-dir[1]*.19);
  } else if(id.endsWith('_rod')) {
    const end=id==='end_rod',metal:Surface=end?{id:'end_rod_light',emission:1.2}:iron;
    // Rods point away from the block they stand on.
    const along=(from:number,to:number,half:number,surface:Surface)=>{
      const lo:V3=[.5-half,.5-half,.5-half],hi:V3=[.5+half,.5+half,.5+half];
      const axis=props.facing==='east'||props.facing==='west'?0:props.facing==='north'||props.facing==='south'?2:1;
      const back=props.facing==='west'||props.facing==='north'||props.facing==='down';
      lo[axis]=back?1-to:from;hi[axis]=back?1-from:to;box(lo,hi,surface);
    };
    if(end){along(0,.0625,.125,{id:'purpur_block'});along(.0625,1,.0625,metal);lamp(.5,false,.7);}
    else {along(0,.77,.0625,{id});along(.77,1,.117,{id});}
  } else if(id.endsWith('chain')) {
    if(props.axis==='x') box([0,.436,.436],[1,.564,.564],iron);
    else if(props.axis==='z') box([.436,.436,0],[.564,.564,1],iron);
    else box([.4375,0,.4375],[.5625,1,.5625],iron);
  } else if(id.endsWith('torch')){
    const cold=/^soul|^copper/.test(id),dull=id.startsWith('redstone');
    box([.4375,0,.4375],[.5625,.5,.5625],{id:'oak'});
    box([.422,.5,.422],[.578,.625,.578],{id:cold?'soul_lantern':'embers',emission:1.1});
    box([.45,.625,.45],[.55,.7,.55],{id:cold?'soul_lantern':dull?'embers':'flame',emission:1.5});
    lamp(.6,cold,dull?.35:.86);
  } else if(id==='ladder'){
    for(const x of [.11,.8]) panel(x,0,.02,.09,1,.1,{id:'oak'});
    for(const y of [.08,.41,.74]) panel(.07,y,.12,.86,.084,.073,{id:'oak'});
  } else if(id==='chest'||id.endsWith('_chest')){
    const timber:Surface=age?iron:{id:id==='ender_chest'?'blackstone':'chest',finish:'wood'};
    box([.0625,0,.0625],[.9375,.56,.9375],timber);
    box([.08,.56,.08],[.92,.625,.92],iron);
    box([.0625,.625,.0625],[.9375,.875,.9375],timber);
    panel(.4375,.4375,.9375,.125,.25,.0625,{id:'brass'});
  } else if(id==='composter'){
    box([0,0,0],[1,.125,1],{id,finish:'wood'});
    for(const side of bearings) panel(0,.125,0,1,.875,.125,{id,finish:'wood'},side);
  } else if(id==='barrel'){
    box([.012,0,.012],[.988,1,.988],{id,finish:'wood'});
    for(const y of [.14,.78]) box([0,y,0],[1,y+.085,1],iron);
    panel(.38,.38,.97,.23,.23,.03,{id:'brass'});
  } else if(id.endsWith('campfire')){
    for (const offset of [.14,.64]) {
      box([offset,0,0],[offset+.22,.24,1],{id:'oak_log',finish:'bark'});
      box([0,.24,offset],[1,.44,offset+.22],{id:'oak_log',finish:'bark'});
    }
    const cold=id.startsWith('soul');
    if(props.lit!=='false') { cross(.23,.73,1,{id:cold?'soul_flame':'flame',finish:'flame',emission:1.1}); lamp(.54,cold,1.4); }
  } else if(id==='vine') {
    for(const side of bearings) if(props[side]==='true') panel(0,0,.975,1,1,.024,{id,finish:'vine'},side);
    if(props.up==='true') box([0,.97,0],[1,1,1],{id,finish:'vine'});
  } else if(id==='flower_pot'||id.startsWith('potted_')){
    box([.325,0,.325],[.675,.31,.675],{id:'flower_pot'});
    box([.285,.275,.285],[.715,.39,.715],{id:'flower_pot'});
    box([.34,.39,.34],[.66,.41,.66],{id:'dirt'});
    if(id==='potted_cactus') box([.375,.405,.375],[.625,1,.625],{id:'cactus'});
    else if(id.endsWith('_azalea_bush')) {
      cross(.405,.36,.66,{id,finish:'flower'});
      box([.19,.65,.19],[.81,.99,.81],{id});
    } else if(id!=='flower_pot') cross(.405,.59,.74,{id:id.slice(7),finish:'flower'});
  } else if(id.endsWith('_leaves')||id.endsWith('azalea')) {
    if(id.endsWith('azalea')) box([.41,0,.41],[.59,.53,.59],{id:'oak_log',finish:'bark'});
    box([0,id.endsWith('azalea')?.34:0,0],[1,1,1],{id,finish:'foliage'});
  } else if(id==='water') {
    box([0,0,0],[1,.91,1],{id});
  } else if(/^(?:lily_pad|pink_petals|wildflowers|leaf_litter)$|_plate$|carpet$/.test(id)){
    box([.015,0,.015],[.985,.065,.985],{id});
  } else if(id.endsWith('rail')){
    for(const x of [.09,.82]) box([x,.036,0],[x+.092,.085,1],iron);
    for(const z of [.15,.70]) box([0,0,z],[1,.036,z+.15],{id:'spruce'});
  } else if(id.endsWith('_button')){
    if(props.face==='floor') box([.31,0,.375],[.69,.125,.625]);
    else if(props.face==='ceiling') box([.31,.875,.375],[.69,1,.625]);
    else panel(.35,.36,0,.30,.24,.125,{id});
  } else if(id==='lever'){
    const floor=props.face==='floor',ceiling=props.face==='ceiling';
    if(floor||ceiling){const y=ceiling?.81:0;box([.31,y,.25],[.69,y+.19,.75],{id:'cobblestone'});box([.45,ceiling?.3:.19,.45],[.55,ceiling?.81:.7,.55],{id:'oak'});}
    else {panel(.31,.25,0,.38,.5,.19,{id:'cobblestone'});panel(.45,.45,.19,.1,.1,.5,{id:'oak'});}
  } else if(id.endsWith('_banner')||id.endsWith('_sign')){
    // Standing pieces turn in sixteenths. The preview shows the nearest quarter.
    const face=props.rotation===undefined?facing:(['south','west','north','east'] as const)[Math.round(Number(props.rotation)/4)&3]!;
    const wall=id.includes('_wall_'),wood:Surface={id:id.replace(/_(?:wall_)?(?:hanging_)?sign$/,'_planks'),finish:'board'};
    if(id.endsWith('_banner')) {
      const cloth:Surface={id:id.replace(/_(?:wall_)?banner$/,'_wool')};
      if(wall) {panel(.03,.81,.02,.94,.06,.07,{id:'oak'});panel(.06,-.8,.04,.88,1.62,.04,cloth);}
      else {panel(.47,0,.47,.06,1.85,.06,{id:'oak'},face);panel(.03,1.8,.46,.94,.07,.08,{id:'oak'},face);panel(.06,.2,.54,.88,1.62,.04,cloth,face);}
    } else if(id.endsWith('_hanging_sign')) {
      panel(.0625,0,.4375,.875,.625,.125,wood,wall?facing:face);
      if(wall) panel(0,.875,.375,1,.125,.25,wood);
      for(const x of [.15,.78]) panel(x,.625,.47,.07,.375,.06,iron,wall?facing:face);
    } else if(wall) panel(0,.28,.02,1,.5,.085,wood);
    else {panel(.455,0,.455,.09,.59,.09,wood,face);panel(0,.58,.455,1,.5,.09,wood,face);}
  } else if(id.endsWith('_shelf')) {
    const wood:Surface={id:id.replace(/_shelf$/,'_planks'),finish:'board'};
    panel(0,0,0,1,1,.1875,wood);
    for(const y of [0,.75]) panel(0,y,.1875,1,.25,.125,wood);
  } else if(id==='candle'||id.endsWith('_candle')) {
    const spots=[[[.5,.5]],[[.38,.45],[.63,.55]],[[.38,.38],[.65,.45],[.47,.66]],[[.36,.36],[.64,.36],[.36,.64],[.64,.64]]];
    const wax:Surface={id:id==='candle'?'candle_wax':id.replace('_candle','_wool')};
    for(const [i,[x=0,z=0]] of spots[Math.min(3,Math.max(0,Number(props.candles??1)-1))]!.entries()) {
      const top=[.375,.31,.25,.34][i]!;
      box([x-.0625,0,z-.0625],[x+.0625,top,z+.0625],wax);
      if(props.lit==='true'){box([x-.02,top+.03,z-.02],[x+.02,top+.13,z+.02],{id:'flame',emission:1.5});lamp(top+.1,false,.22,x-.5,z-.5);}
    }
  } else if(id==='snow') {
    box([0,0,0],[1,Math.min(8,Math.max(1,Number(props.layers??1)))/8,1]);
  } else if(id==='farmland') {
    box([0,0,0],[1,.9375,1]);
  } else if(id==='hopper') {
    box([0,.6875,0],[1,.75,1]);
    for(const side of bearings) panel(0,.75,0,1,.25,.125,{id},side);
    box([.25,.25,.25],[.75,.6875,.75]);
    if(steps[facing]&&props.facing) panel(.375,.25,.75,.25,.25,.25,{id});
    else box([.375,0,.375],[.625,.25,.625]);
  } else if(id.endsWith('anvil')) {
    const across=dir[0]?bearings[0]:bearings[1];
    box([.125,0,.125],[.875,.25,.875]);
    panel(.25,.25,.3125,.5,.0625,.375,{id},across);panel(.3125,.3125,.375,.375,.3125,.25,{id},across);
    panel(.1875,.625,0,.625,.375,1,{id},facing);
  } else if(id==='grindstone') {
    for(const x of [.125,.75]) panel(x,0,.375,.125,.8,.25,{id:'dark_oak_log',finish:'bark'});
    panel(.25,.25,.125,.5,.75,.75,{id:'smooth_stone'});
  } else if(id==='stonecutter') {
    box([0,0,0],[1,.5625,1],{id:'stone'});
    panel(.0625,.5625,.49,.875,.375,.02,{id:'iron_block'});
  } else if(id==='lectern') {
    const wood:Surface={id:'oak_planks',finish:'board'};
    box([0,0,0],[1,.125,1],wood);box([.25,.125,.25],[.75,.85,.75],{id:'bookshelf'});
    panel(.03,.85,.05,.94,.16,.9,wood);
  } else if(id==='enchanting_table') {
    box([0,0,0],[1,.7,1],{id:'obsidian'});box([0,.7,0],[1,.75,1],{id:'red_wool'});
    for(const x of [0,.84])for(const z of [0,.84]) box([x,.75,z],[x+.16,.78,z+.16],{id:'diamond_block'});
    box([.28,1,.33],[.72,1.07,.67],{id:'white_wool'});box([.26,.96,.31],[.74,1,.69],{id:'brown_wool'});lamp(1.1,true,.3);
  } else if(id==='cauldron') {
    for(const x of [0,.75])for(const z of [0,.75]) box([x,0,z],[x+.25,.1875,z+.25]);
    box([0,.1875,0],[1,.25,1]);
    for(const side of bearings) panel(0,.25,0,1,.75,.125,{id},side);
  } else if(id==='brewing_stand') {
    for(const [x,z] of [[.56,.31],[.06,.06],[.06,.56]] as const) box([x,0,z],[x+.375,.125,z+.375],{id:'cobblestone'});
    box([.4375,0,.4375],[.5625,.875,.5625],{id:'flame',emission:.4});
  } else if(id==='decorated_pot') {
    box([.0625,0,.0625],[.9375,1,.9375],{id:'terracotta'});box([.3125,1,.3125],[.6875,1.06,.6875],{id:'terracotta'});
    box([.25,1.06,.25],[.75,1.25,.75],{id:'terracotta'});
  } else if(id==='daylight_detector') {
    box([0,0,0],[1,.375,1],{id:'dark_oak_planks',finish:'board'});box([.06,.375,.06],[.94,.385,.94],{id:'light_blue_wool'});
  } else if(id==='pointed_dripstone') {
    const down=props.vertical_direction==='down';
    for(const [half,from,to] of [[.25,0,.35],[.17,.35,.7],[.09,.7,1]] as const)
      box([.5-half,down?1-to:from,.5-half],[.5+half,down?1-from:to,.5+half],{id:'dripstone_block'});
  } else if(id==='cactus') {
    box([.0625,0,.0625],[.9375,1,.9375]);
  } else if(id==='bamboo') {
    box([.42,0,.42],[.58,1,.58],{id:'bamboo_block',finish:'bark'});cross(.45,.55,.8,{id:'bamboo_leaves',finish:'grass'});
  } else if(id==='big_dripleaf') {
    box([.44,0,.44],[.56,.94,.56],{id:'bamboo_leaves'});box([0,.94,0],[1,1,1],{id});
  } else if(id==='spore_blossom') {
    box([.06,.94,.06],[.94,1,.94],{id:'moss_block'});cross(.45,.5,1,{id,finish:'flower'});
  } else if(id.endsWith('_bed')){
    const head=props.part==='head';
    panel(0,.1875,0,1,.125,1,{id:'oak_planks',finish:'board'});
    panel(0,.3125,0,1,.25,head?.625:1,{id});
    if(head)panel(0,.3125,.625,1,.25,.375,{id:'white_wool'});
    for(const x of [0,.8125]) panel(x,0,head?.8125:0,.1875,.1875,.1875,{id:'oak'});
  } else if(!opaque(id)&&!pierced(id)) {
    const grass=/_grass|^grass|fern/.test(id);
    cross(0,props.half||grass?1:.93,1.1,{id,finish:props.half==='lower'?'lower':props.half==='upper'?'upper':grass?'grass':'flower'});
  } else {
    // Full blocks that shine: sea lanterns, froglights, glowstone, a carved lantern pumpkin, lit bulbs.
    const light=/(?:_bulb|redstone_lamp)$/.test(id)?props.lit==='true'?13:0:blockInfo(id)?.light??0;
    if(light>=9)lamp(.5,/^sea_|^verdant|^crying/.test(id),.72*light/15);
    box([0,0,0],[1,id==='dirt_path'?.9375:1,1],light>=13?{id,emission:id==='jack_o_lantern'?.35:.92}:undefined);
  }
}
