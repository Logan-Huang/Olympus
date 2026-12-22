import { bearings, steps, type Dir } from './blocks.ts';
import type { Finish } from './textures.ts';

export type V3 = [number,number,number];
export type Surface = {id:string; finish?:Finish; emission?:number};
type Shapes = {
  box:(lo:V3, hi:V3, surface?:Surface)=>void;
  cross:(bottom:number, height:number,width:number, surface:Surface)=>void;
  lamp:(height:number,cold?:boolean,power?:number,dx?:number,dz?:number)=>void;
};
export function opaque(id:string) {
  if(id==='chest'||id==='trapped_chest'||id==='ender_chest')return false;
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
  const iron={id:'iron'}, plank:Surface={id,finish:'board'}, post:Surface={id,finish:'wood'};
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
  } else if(id.endsWith('_pane')||id==='iron_bars'){
    const bars=id==='iron_bars';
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
    const side=dir[0]?'east':'south';
    for(const x of [0,.84]) panel(x,.25,.38,.16,.75,.24,post,side);
    for(const y of [.32,.75]) panel(.14,y,.415,.72,.16,.17,plank,side);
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
  } else if(id.endsWith('lantern')){
    const hanging=props.hanging==='true', y=hanging?.21:0;
    box([.285,y,.285],[.715,y+.085,.715],iron);
    box([.31,y+.08,.31],[.69,y+.49,.69],{id,emission:1.5});
    box([.275,y+.49,.275],[.725,y+.58,.725],iron);
    box([.373,y+.58,.373],[.627,y+.68,.627],iron);
    box([.455,y+.68,.455],[.545,y+.79,.545],iron);
    lamp(y+.3,id.startsWith('soul'));
  } else if(id.endsWith('wall_torch')){
    const cold=id.startsWith('soul');
    for(let step=0;step<4;step++)panel(.4375,.19+step*.125,step*.0625,.125,.16,.125,{id:'oak'});
    panel(.422,.69,.23,.156,.125,.156,{id:cold?'soul_lantern':'embers',emission:1.1});
    panel(.45,.815,.26,.1,.075,.1,{id:cold?'soul_lantern':'flame',emission:1.5});
    lamp(.8,cold,.86,-dir[0]*.19,-dir[1]*.19);
  } else if(id.endsWith('lightning_rod') || id.endsWith('chain') || id.endsWith('torch')){
    const rod=id.endsWith('rod'), torch=id.endsWith('torch');
    const metal=rod?{id}:torch?{id:'oak'}:iron;
    if(props.axis==='x') box([0,.436,.436],[1,.564,.564],metal);
    else if(props.axis==='z') box([.436,.436,0],[.564,.564,1],metal);
    else box([.4375,0,.4375],[.5625,torch?.5:1,.5625],metal);
    if(rod)box([.383,.77,.383],[.617,1,.617],metal);
    if(torch) {
      const cold=id.startsWith('soul');
      box([.422,.5,.422],[.578,.625,.578],{id:cold?'soul_lantern':'embers',emission:1.1});
      box([.45,.625,.45],[.55,.7,.55],{id:cold?'soul_lantern':'flame',emission:1.5});
      lamp(.6,cold,.86);
    }
  } else if(id==='ladder'){
    for(const x of [.11,.8]) panel(x,0,.02,.09,1,.1,{id:'oak'});
    for(const y of [.08,.41,.74]) panel(.07,y,.12,.86,.084,.073,{id:'oak'});
  } else if(id==='chest'||id==='trapped_chest'||id==='ender_chest'){
    const timber:Surface={id:id==='ender_chest'?'blackstone':'chest',finish:'wood'};
    box([.0625,0,.0625],[.9375,.56,.9375],timber);
    box([.08,.56,.08],[.92,.625,.92],iron);
    box([.0625,.625,.0625],[.9375,.875,.9375],timber);
    panel(.4375,.4375,.9375,.125,.25,.0625,{id:'brass'});
  } else if(id==='barrel'||id==='composter'){
    box([.012,0,.012],[.988,1,.988],{id,finish:'wood'});
    for(const y of [.14,.78]) box([0,y,0],[1,y+.085,1],iron);
    panel(.38,.38,.97,.23,.23,.03,{id:'brass'});
  } else if(id.endsWith('campfire')){
    for (const offset of [.14,.64]) {
      box([offset,0,0],[offset+.22,.24,1],{id:'oak_log',finish:'bark'});
      box([0,.24,offset],[1,.44,offset+.22],{id:'oak_log',finish:'bark'});
    }
    if(props.lit!=='false') { cross(.23,.73,1,{id:'flame',finish:'flame',emission:1.1}); lamp(.54,false,1.4); }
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
  } else if(id==='lily_pad'||id.endsWith('_plate')||id.endsWith('carpet')||id==='pink_petals'){
    box([.015,0,.015],[.985,.065,.985],{id});
  } else if(id.endsWith('rail')){
    for(const x of [.09,.82]) box([x,.036,0],[x+.092,.085,1],iron);
    for(const z of [.15,.70]) box([0,0,z],[1,.036,z+.15],{id:'spruce'});
  } else if(id.endsWith('_button')){
    panel(.35,.36,0,.30,.24,.145,{id});
  } else if(id.endsWith('_banner')||id.endsWith('_sign')){
    panel(.035,0,.04,.93,.97,.07,{id});
  } else if(id.endsWith('_bed')){
    const head=props.part==='head';
    panel(0,.1875,0,1,.125,1,{id:'oak_planks',finish:'board'});
    panel(0,.3125,0,1,.25,head?.625:1,{id});
    if(head)panel(0,.3125,.625,1,.25,.375,{id:'white_wool'});
    for(const x of [0,.8125]) panel(x,0,head?.8125:0,.1875,.1875,.1875,{id:'oak'});
  } else if(!opaque(id)) {
    const grass=/_grass|^grass|fern/.test(id);
    cross(0,props.half||grass?1:.93,1.1,{id,finish:props.half==='lower'?'lower':props.half==='upper'?'upper':grass?'grass':'flower'});
  } else {
    const lit=id==='shroomlight'||id==='glowstone';
    if(lit)lamp(.5,false,.72);
    box([0,0,0],[1,id==='dirt_path'?.938:1,1],lit?{id,emission:.92}:undefined);
  }
}
