import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Project } from '../src/data.ts';
import { bearings, connects } from '../src/studio/blocks.ts';
import { mesh, stride } from '../src/studio/mesh.ts';
import { projectScene, sameProjectModel } from '../src/studio/projectPlan.ts';
import { generate } from '../src/studio/generate.ts';
import { edition, spans } from '../src/studio/survival.ts';
import { themes, type StudioBrief, type StudioPlan } from '../src/studio/types.ts';
import { sculpt, type V3 } from '../src/studio/sculpt.ts';
import { texture } from '../src/studio/textures.ts';
import { tileKey } from '../src/localTiles.ts';

function receipt(brief:StudioBrief, span:typeof spans[number]):Project {
  const blocks=edition(brief,span).plan.blocks.filter(p=>!p.state.includes('half=upper')).map(p=>({
    item:p.state.split('[')[0]!,x:p.x,y:p.y,z:p.z,role:p.state.includes('_door[')?'door':p.role,
  }));
  return {name:brief.theme+(brief.tower==='left'?'west':'')+' house',status:'active',completed:0,
    total:blocks.length,workers:[],materials:{},blocks,x:-47,y:71,z:185,
    decor:{facade:brief.facade!,skyline:brief.skyline!,garden:brief.garden}};
}

test('all survival frame sizes and orientations share the exact Studio finishes',()=>{
  const digest=(plan:StudioPlan)=>plan.blocks.map(p=>[p.x,p.y,p.z,p.state].join('/')).sort();
  for(const span of spans)for(const theme of themes)for(const tower of ['left','right'] as const) {
    const brief:StudioBrief={theme,tower,garden:'lavender',seed:827,skyline:'twin',facade:'rose'};
    const project=receipt(brief,span);
    const source=generate(brief,span);
    assert.deepEqual(digest(projectScene(project)!.plan),digest(source));
    let rotated=project;
    for(let i=1;i<4;i++){
      rotated={...rotated,blocks:rotated.blocks.map(p=>({...p,x:-p.z,z:p.x}))};
      const {plan,front}=projectScene(rotated)!;
      assert.equal(front,i*Math.PI/2);
      assert.equal(plan.blocks.length,source.blocks.length);
      assert.equal(plan.width,i%2?source.depth:source.width);
      const bed=plan.blocks.find(p=>p.state.includes('part=foot'))!;
      assert.ok(bed.state.includes('facing='+bearings[(i+1)%4]));
      assert.ok(plan.blocks.every(p=>p.x>=0&&p.z>=0&&p.x<plan.width&&p.z<plan.depth));
    }
  }
});

test('local wood frames carry their actual lintel color through porch hoods while shelves keep the door wood',()=>{
  const frame=receipt({theme:'hearth',tower:'right',garden:'rose',seed:827,skyline:'grand',facade:'clock'},7);
  for(const main of ['birch','dark_oak','spruce'])for(const trim of [main,'cherry']) {
    const blocks=frame.blocks.map(p=>({...p,item:p.item.replace(/^(oak|spruce)_/,(_,id)=> (id==='oak'?main:trim)+'_')}));
    const built=projectScene({...frame,blocks})!.plan.blocks;
    assert.equal(built.filter(p=>p.z===2 && p.state===trim+'_slab[type=top]').length,3);
    assert.equal(built.filter(p=>p.z===2 && p.state.startsWith(main+'_fence')).length,2);
    const shelves=built.filter(p=>p.role==='interior' && p.state.includes('_slab'));
    assert.ok(shelves.length>0 && shelves.every(p=>p.state===main+'_slab[type=top]'));
    assert.ok(built.filter(p=>p.role==='interior' && p.y===1).every(p=>p.state===main+'_planks'));
  }
});

test('observed mode keeps the substituted shell but only shows paid details and infers bed heads',()=>{
  const project=receipt({theme:'hearth',tower:'right',garden:'rose',seed:827,skyline:'grand',facade:'clock'},7);
  const frame=project.blocks.map(p=>({...p,x:6-p.z,z:p.x,item:p.item==='oak_log'?'birch_log':p.item}));
  const east={...project,blocks:frame,placedIndices:[0]};
  const updated:Project={...east,finishes:[
    {x:-45,y:71,z:187,item:'red_bed',role:'furniture',facing:'south'},
    {x:-45,y:70,z:187,item:'spruce_planks',role:'floor',facing:''},
    {x:-39,y:71,z:191,item:'birch_leaves',role:'hedge',facing:''},
    {x:2000,y:71,z:185,item:'poppy',role:'flower',facing:''},
  ]};
  assert.ok(!sameProjectModel(east,updated));
  assert.ok(sameProjectModel(updated,structuredClone(updated)));
  const observed=projectScene(updated,true,true)!.plan;
  assert.equal(observed.blocks.length,frame.length+1+4);
  assert.ok(observed.blocks.some(p=>p.state==='birch_log'));
  assert.ok(observed.blocks.some(p=>p.state==='red_bed[facing=south,part=foot]'&&p.x===2&&p.z===2));
  assert.ok(observed.blocks.some(p=>p.state==='red_bed[facing=south,part=head]'&&p.x===2&&p.z===3));
  assert.ok(observed.blocks.some(p=>p.state==='birch_leaves[persistent=true]'&&p.x===8&&p.z===6));
  assert.ok(!observed.blocks.some(p=>p.state==='dirt_path'||p.state==='poppy'));
  const design=projectScene(updated)!.plan;
  assert.ok(design.blocks.some(p=>p.state==='dirt_path'));
  assert.ok(design.blocks.some(p=>p.state==='red_bed[facing=south,part=foot]'));
  assert.equal(new Set(design.blocks.map(p=>[p.x,p.y,p.z].join('/'))).size,design.blocks.length);
  const cut=projectScene(updated,false,true)!.plan;
  assert.ok(!cut.blocks.some(p=>p.role==='roof'));
  assert.ok(cut.blocks.some(p=>p.state==='red_bed[facing=south,part=foot]'));
});

test('offset entries and the centre slope keep the local builder orientation on all four sides',()=>{
  let plan:Project={name:'Offset porch',status:'ready',completed:0,total:6,workers:[],materials:{},blocks:[
    {item:'oak_door',role:'door',x:2,y:0,z:0},
    {item:'oak_log',role:'post',x:0,y:0,z:7},
    {item:'oak_log',role:'post',x:10,y:0,z:7},
    {item:'oak_stairs',role:'roof',x:1,y:3,z:0},
    {item:'minecraft:stone_brick_stairs',role:'roof',x:2,y:4,z:1},
    {item:'spruce_stairs',role:'roof',x:3,y:3,z:0},
  ]};
  for(let i=0;i<4;i++){
    const {plan:scene,front}=projectScene(plan)!;
    assert.equal(front,i*Math.PI/2);
    const states=scene.blocks.map(p=>p.state);
    assert.ok(states.includes('oak_stairs[facing='+bearings[(i+1)%4]+',half=bottom]'));
    for(const wood of ['spruce','stone_brick'])assert.ok(states.includes(wood+'_stairs[facing='+bearings[(i+3)%4]+',half=bottom]'));
    assert.ok(states.includes('oak_door[facing='+bearings[(i+2)%4]+',half=lower]'));
    plan={...plan,blocks:plan.blocks.map(p=>({...p,x:-p.z,z:p.x}))};
  }
});

test('Studio exports leave pane and fence sides open toward flower beds',()=>{
  for (const name of ['glass_pane', 'iron_bars', 'spruce_fence', 'stone_brick_wall']) {
    for (const plant of ['allium','azure_bluet','blue_orchid','lily_of_the_valley','dandelion','pink_petals','wildflowers','short_grass','flower_pot','potted_allium']) {
      assert.equal(connects(name,'north',plant),false, name+' toward '+plant);
    }
    assert.equal(connects(name,'north','stone_bricks'), true);
  }
});

test('fence arms stop at half-slabs, glass panes and the low edge of a stair',()=>{
  assert.equal(connects('spruce_fence','north','stone_brick_slab[type=bottom]'),false);
  assert.equal(connects('spruce_fence','north','stone_brick_slab[type=double]'),true);
  assert.equal(connects('spruce_fence','north','glass_pane'),false);
  assert.equal(connects('spruce_fence','north','cobblestone_stairs[facing=south]'),true);
  assert.equal(connects('spruce_fence','north','cobblestone_stairs[facing=north]'),false);
  assert.equal(connects('glass_pane','east','orange_stained_glass_pane'),true);
  const boxes:[V3,V3][]=[];
  sculpt('stone_brick_stairs',{facing:'north',shape:'outer_left'},{
    box:(lo,hi)=>{boxes.push([lo,hi]);},lamp:()=>{},cross:()=>{},
  });
  assert.deepEqual(boxes[1],[[0,.5,0],[.5,1,.5]]);
});

test('riser contact darkens the exposed tread and windows draw after opaque joinery',()=>{
  const {vertices,indices,solidCount}=mesh({name:'Joinery',width:4,depth:1,height:4,blocks:[
    {x:0,y:3,z:0,state:'glass_pane[east=true]',role:'wall'},
    {x:2,y:3,z:0,state:'pale_oak_stairs[facing=east,half=bottom]',role:'roof'},
  ]});
  assert.ok(solidCount>0 && solidCount<indices.length);
  for(const [i,v] of indices.entries())assert.equal(vertices[v*stride+13]===3,i>=solidCount);
  const light=new Map<number,number>();
  for(let i=0;i<vertices.length;i+=stride){
    if(vertices[i+1]===3.5&&vertices[i+4]===1)light.set(vertices[i]!,vertices[i+9]!);
  }
  assert.equal(light.size,2);
  assert.ok(light.get(2)!>light.get(2.5)!);
  assert.equal(tileKey('crafting_table','top'),'crafting_table_top');
  assert.notDeepEqual(texture('cobblestone','face'),texture('stone_brick_stairs','face'));
  assert.ok(texture('glass_pane','glass').some((c,i)=>i%4===3&&c>0&&c<255));
});
