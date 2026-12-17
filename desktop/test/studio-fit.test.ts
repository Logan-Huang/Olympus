import { test } from 'node:test';
import assert from 'node:assert/strict';
import { generate } from '../src/studio/generate.ts';
import { survey, raised, suggest } from '../src/studio/grade.ts';

const plan=generate({theme:'briar',tower:'left',seed:3289,garden:'lavender',facade:'rose',skyline:'twin'});
const area={dimension:'minecraft:overworld',protectedAreas:[],terrain:Array.from({length:53*43},(_,i)=>({
  x:i%53,y:64+Math.floor(i/53/8),z:Math.floor(i/53),block:'grass_block',
}))};

test('fit reaches every observed column, keeps houses level, and steps up from the approach',()=>{
  const g=survey(area,26,21,plan);
  assert.deepEqual(suggest(area,26,21,plan),{x:26,z:21});
  assert.equal(g.observed,53*43);
  assert.deepEqual([g.low,g.high],[64,69]);
  const result=raised(plan,g);
  assert.deepEqual([result.width,result.depth,result.height],[53,50,plan.height+5]);
  assert.ok(!result.blocks.some(b=>b.y===5 && b.state==='gravel'));
  const cells=new Map(result.blocks.map(b=>[[b.x,b.y,b.z].join(),b.state]));
  assert.equal(cells.size,result.blocks.length);
  for(const {x,y,z} of area.terrain) {
    assert.ok(cells.has([x,y-64,z+7].join()));
    assert.ok(!cells.has([x,y-65,z+7].join()));
    assert.ok(cells.has([x,5,z+7].join()));
  }
  for(let i=0;i<7;i++) assert.equal(cells.get([26,i,i].join()),'stone_brick_stairs[facing=south,half=bottom]');
  for(const b of plan.blocks.filter(b=>b.y>1)) assert.equal(cells.get([b.x,b.y+5,b.z+7].join()),b.state);
});

test('unseen ground is estimated explicitly, without mutating the map or counting tree canopies',()=>{
  const slice=area.terrain.slice(0,100);
  const sparse={...area,terrain:[...slice,{x:25,y:160,z:25,block:'oak_leaves'}]};
  const g=survey(sparse,26,21,plan);
  assert.equal(g.observed,100);
  assert.equal(g.known.reduce((a,b)=>a+b),100);
  assert.equal(g.high,64);
  assert.equal(g.surface.at(-1),64);
  assert.equal(sparse.terrain.length,101);
});

test('grade refuses sparse, protected, developed, flooded and excessively steep sites',()=>{
  const extra={x:2,y:80,z:5,block:'dirt'};
  assert.throws(()=>survey(area,26.5,21,plan));
  assert.throws(()=>survey({...area,terrain:area.terrain.slice(0,47)},26,21,plan),/48/);
  for(const block of ['water','chest','lava','stone_bricks','oak_planks','dirt']) {
    assert.throws(()=>survey({...area,terrain:[...area.terrain.slice(0,100),{...extra,block}]},26,21,plan),/fluids|grade/);
  }
  assert.throws(()=>survey({...area,protectedAreas:[{dimension:area.dimension,minX:25,maxX:27,
    minY:61,maxY:64,minZ:-5,maxZ:-4}]},26,21,plan),/protected/);
});
