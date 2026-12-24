import assert from 'node:assert/strict';
import { test } from 'node:test';
import { blockIds, blockInfo, plain } from '../src/studio/catalog.ts';
import { Mesher, kept, mesh, shows, vertexAt, type Chunk } from '../src/studio/mesh.ts';
import { limits, pack } from '../src/studio/model.ts';
import { opaque, sculpt, type V3 } from '../src/studio/sculpt.ts';
import { settle, settleModel } from '../src/studio/settle.ts';
import { pigment } from '../src/studio/textures.ts';
import type { StudioBlock, StudioPlan } from '../src/studio/types.ts';

const block=(x:number,y:number,z:number,state:string):StudioBlock=>({x,y,z,state,role:'wall'});
const plan=(width:number,height:number,depth:number,blocks:StudioBlock[]):StudioPlan=>({name:'Sample',width,height,depth,blocks});
const stateAt=(blocks:StudioBlock[],x:number,y:number,z:number)=>blocks.find(b=>b.x===x&&b.y===y&&b.z===z)?.state;
const parts=(id:string,props:Record<string,string>={})=>{
  const boxes:[V3,V3][]=[],crosses:number[]=[],lamps:number[]=[];
  sculpt(id,props,{box:(lo,hi)=>{boxes.push([lo,hi]);},cross:h=>{crosses.push(h);},lamp:h=>{lamps.push(h);}});
  return {boxes,crosses,lamps};
};

test('every block a design may name has a shape of its own and a colour that is not the fallback',()=>{
  const generated=/^(?:grindstone|stonecutter|enchanting_table|ender_chest|candle|pointed_dripstone|daylight_detector|brewing_stand|(?:soul_)?campfire)$/;
  for(const id of blockIds) {
    const props=Object.fromEntries(Object.entries(blockInfo(id)!.props).map(([k,v])=>[k,v[0]!]));
    const {boxes,crosses}=parts(id,props);
    assert.ok(boxes.length+crosses.length>0,id);
    for(const [lo,hi] of boxes) for(const i of [0,1,2]) assert.ok(lo[i]!<hi[i]!&&lo[i]!>=-1&&hi[i]!<=2,id+' '+lo+' '+hi);
    if(!generated.test(id)) assert.notEqual(pigment(id),0x998078,id);
    if(/^(?:cube|column)$/.test(blockInfo(id)!.shape)) assert.ok(boxes.length&&!crosses.length,id);
    // Only a block that fills its cell may hide its neighbours.
    if(opaque(id)&&id!=='barrel') assert.deepEqual(boxes[0],[[0,0,0],[1,1,1]],id);
  }
  for(const id of ['sea_lantern','jack_o_lantern','ochre_froglight','copper_bulb','redstone_lamp']) assert.ok(opaque(id),id);
  for(const id of ['copper_grate','mangrove_roots','glass','tinted_glass','oak_leaves','copper_lantern','copper_chain','oxidized_copper_bars','snow','candle','red_carpet']) assert.ok(!opaque(id),id);
  assert.equal(pigment('waxed_oxidized_cut_copper'),pigment('oxidized_cut_copper'));
  assert.equal(new Set(['copper_block','exposed_copper','weathered_copper','oxidized_copper'].map(pigment)).size,4);
});

test('stairs around a hip roof turn into outer corners and around a pit into inner corners, both ways up',()=>{
  for(const half of ['bottom','top']) {
    const ring:StudioBlock[]=[];
    for(let i=0;i<5;i++)for(let j=0;j<5;j++) {
      if(i>0&&i<4&&j>0&&j<4)continue;
      const facing=j===0?'south':j===4?'north':i===0?'east':'west';
      ring.push(block(i,0,j,`oak_stairs[facing=${facing},half=${half}]`));
    }
    const out=settle(ring,5,5);
    assert.match(stateAt(out,0,0,0)!,/shape=outer_left/);
    assert.match(stateAt(out,4,0,0)!,/shape=outer_right/);
    assert.match(stateAt(out,4,0,4)!,/shape=outer_left/);
    assert.match(stateAt(out,0,0,4)!,/shape=outer_right/);
    assert.ok(!stateAt(out,2,0,0)!.includes('shape='));
    const pit=settle(ring.map(b=>({...b,state:b.state.replace(/facing=(\w+)/,(_,f:string)=>'facing='+({north:'south',south:'north',east:'west',west:'east'} as Record<string,string>)[f])})),5,5);
    assert.match(stateAt(pit,0,0,0)!,/shape=inner_/);
  }
});

test('walls, panes, bars and fences join the way the game joins them, and finished states stay untouched',()=>{
  const out=settle([
    ...[0,1,2,3].map(x=>block(x,0,0,'cobblestone_wall')),block(1,1,0,'stone'),block(3,1,0,'torch'),
    block(0,0,2,'stone'),block(1,0,2,'glass_pane'),block(2,0,2,'iron_bars'),block(3,0,2,'stone_brick_wall'),
    block(0,0,4,'copper_bars'),block(1,0,4,'oak_leaves[persistent=true]'),block(2,0,4,'oak_fence'),block(3,0,4,'oak_fence_gate[facing=north]'),
    block(3,0,3,'glass_pane[east=false,north=false,south=false,west=false]'),
  ],5,5);
  assert.equal(stateAt(out,0,0,0),'cobblestone_wall[north=none,east=low,south=none,west=none,up=true]');
  assert.equal(stateAt(out,1,0,0),'cobblestone_wall[north=none,east=tall,south=none,west=tall,up=false]');
  assert.equal(stateAt(out,2,0,0),'cobblestone_wall[north=none,east=low,south=none,west=low,up=false]');
  assert.match(stateAt(out,1,0,2)!,/east=true.*west=true/);
  assert.match(stateAt(out,2,0,2)!,/east=true.*west=true/);
  assert.match(stateAt(out,3,0,2)!,/west=low/);
  assert.match(stateAt(out,0,0,4)!,/east=false/);
  assert.match(stateAt(out,2,0,4)!,/east=true.*west=false/);
  assert.equal(stateAt(out,3,0,3),'glass_pane[east=false,north=false,south=false,west=false]');
  assert.deepEqual(settle(out,5,5),out);
});

test('doors, beds and tall flowers get their second half once, and a packed grid settles like the list',()=>{
  const cells=[block(0,0,0,'oak_door[facing=south,hinge=left,open=false]'),block(2,0,2,'red_bed[facing=east]'),block(1,0,1,'sunflower'),
    block(4,0,4,'cherry_door[facing=north,half=lower]'),block(4,1,4,'cherry_door[facing=north,half=upper]'),block(4,0,0,'oak_stairs[facing=east]')];
  const out=settle(cells,5,5);
  assert.equal(out.length,9);
  assert.match(stateAt(out,0,1,0)!,/half=upper/);
  assert.match(stateAt(out,3,0,2)!,/red_bed\[facing=east,part=head\]/);
  assert.match(stateAt(out,1,1,1)!,/sunflower\[half=upper\]/);
  const model=settleModel(pack(plan(5,2,5,cells)));
  for(const b of out) assert.equal(model.palette[model.cells[b.x+5*(b.z+5*b.y)]!-1],b.state);
  assert.equal(model.cells.filter(Boolean).length,out.length);
});

/** The turn of a quad, computed from its corners, must agree with the normal it is lit with. */
function checkWinding(chunk:Chunk) {
  for(let q=0;q<chunk.quads;q++) {
    const [a,b,c]=[0,1,2].map(i=>vertexAt(chunk,q*4+i));
    const u=[0,1,2].map(i=>b!.position[i]!-a!.position[i]!),v=[0,1,2].map(i=>c!.position[i]!-a!.position[i]!);
    const cross=[u[1]!*v[2]!-u[2]!*v[1]!,u[2]!*v[0]!-u[0]!*v[2]!,u[0]!*v[1]!-u[1]!*v[0]!];
    const facing=cross[0]!*a!.normal[0]+cross[1]!*a!.normal[1]+cross[2]!*a!.normal[2];
    assert.ok(facing>0,'quad '+q+' faces the wrong way');
  }
}

test('merged and single quads face outwards, and a cut shows the cells behind it',()=>{
  const solid:StudioBlock[]=[];
  for(let y=0;y<40;y++)for(let z=0;z<6;z++)for(let x=0;x<6;x++) solid.push(block(x,y,z,y%7===0?'oak_log[axis=x]':'stone_bricks'));
  solid.push(block(7,1,1,'oak_stairs[facing=west,half=top]'),block(7,1,3,'glass'),block(7,3,3,'poppy'));
  const sample=plan(8,40,6,solid),built=mesh(sample);
  for(const chunk of built.chunks) checkWinding(chunk);
  // A tower of 1,440 blocks needs far fewer quads than exposed faces.
  assert.ok(built.quads<260,String(built.quads));
  const mesher=new Mesher(pack(sample,2));
  for(let i=0;i<mesher.steps;i++) mesher.step(i);
  const cap=mesher.cap({top:10})!;
  checkWinding(cap);
  assert.equal(cap.quads,36);
  assert.ok(Array.from({length:cap.quads*4},(_,i)=>vertexAt(cap,i)).every(v=>v.position[1]===12&&v.normal[1]===1));
  const side=mesher.cap({side:{from:'west',depth:3}})!;
  assert.equal(side.quads,6*40);
  assert.ok(Array.from({length:side.quads*4},(_,i)=>vertexAt(side,i)).every(v=>v.position[0]===3&&v.normal[0]===-1));
  assert.equal(mesher.cap({top:40}),undefined);
  assert.deepEqual(kept({top:10,side:{from:'south',depth:2}},sample),[[0,0,0],[8,10,4]]);
  assert.ok(!shows({side:{from:'east',depth:2}},sample,6,0,0)&&shows({side:{from:'east',depth:2}},sample,5,0,0));
});

test('the largest drawing and a merged megabase stay within bounded buffers',()=>{
  const states=['stone_bricks','deepslate_tiles','oak_planks','glass','oak_stairs[facing=south]','cobblestone_wall','lantern','quartz_block','oak_leaves','white_concrete'];
  const town=(w:number,h:number,d:number,most:number)=>{
    // Towers with floors, windows, stair cornices and lanterns, as a dense district would have them.
    const blocks:StudioBlock[]=[];
    for(let y=0;y<h;y++)for(let z=0;z<d;z++)for(let x=0;x<w;x++) {
      if(blocks.length>=most) return blocks;
      const a=x%16,b=z%16,tower=a<13&&b<13&&y<h-((x>>4)*7+(z>>4)*5)%40;
      if(y&&!tower)continue;
      const shell=!y||a===0||b===0||a===12||b===12||y%6===0;
      if(shell)blocks.push(block(x,y,z,!y?states[7]!:y%6===3&&(a+b)%3===0?'glass':y%6===5?states[4]!:states[((x>>4)+(z>>4))%3]!));
      else if(y%6===4&&a%4===2&&b%4===2)blocks.push(block(x,y,z,'lantern[hanging=true]'));
    }
    return blocks;
  };
  for(const [w,h,d,most] of [[128,96,128,262_144],[256,128,256,limits.blocks]] as const) {
    const sample=plan(w,h,d,town(w,h,d,most));
    const packed=performance.now(),mesher=new Mesher(pack(sample,2)),start=performance.now();
    let quads=0,bytes=0,slowest=0;
    for(let i=0;i<mesher.steps;i++) {
      const before=performance.now(),chunk=mesher.step(i);
      slowest=Math.max(slowest,performance.now()-before);
      quads+=chunk?.quads??0;bytes+=chunk?.vertices.byteLength??0;
    }
    console.log(`# ${w}x${h}x${d} ${sample.blocks.length} blocks: pack ${Math.round(start-packed)} ms, mesh ${Math.round(performance.now()-start)} ms, slowest piece ${Math.round(slowest)} ms, ${quads} quads, ${(bytes/1048576).toFixed(1)} MiB, ${mesher.lamps.length} lamps`);
    assert.ok(quads<sample.blocks.length*3&&quads<limits.quads);
  }
  assert.equal(plain('minecraft:oak_log[axis=x]'),'oak_log');
});
