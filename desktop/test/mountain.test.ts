import {test} from 'node:test';
import assert from 'node:assert/strict';
import {chalet, chaletSize, hillside, sampleSlope, slopeDirection} from '../src/studio/mountain.ts';
import {survey} from '../src/studio/grade.ts';
import {themes} from '../src/studio/types.ts';
import {schematicBytes} from '../src/studio/schematic.ts';
import {bearings} from '../src/studio/blocks.ts';

const area=(turn:number,rise:number)=>({dimension:'minecraft:overworld',protectedAreas:[],
  terrain:Array.from({length:361},(_,i)=>{
    const x=i%19,z=Math.floor(i/19);
    return {x,z,y:65+Math.floor([z,18-x,18-z,x][turn]!*rise/18),block:'stone'};
  })});
const brief={theme:'hearth',tower:'left',seed:827,garden:'rose'} as const;

test('four valley aspects preserve footing, high access and oriented states',()=>{
  for(let n=0;n<4;n++) for(const rise of [2,5,9,12]) {
    const g=survey(area(n,rise),9,9,chaletSize,true);
    assert.equal(slopeDirection(g),n);
    const plan=chalet(brief,g);
    assert.equal(plan.height,rise+14);
    assert.equal(plan.blocks.filter(b=>b.state.startsWith('spruce_door')).length,4);
    const lower=plan.blocks.find(b=>b.state.startsWith('spruce_door')&&b.state.includes('half=lower'))!;
    assert.ok(lower.state.includes('facing='+bearings[n]));
    const support=new Map<number,number>();
    for(const {x,y,z,role} of plan.blocks) {
      const i=x+z*19;
      assert.ok(y+g.low+1>g.surface[i]!);
      if(role==='foundation') support.set(i,Math.min(y,support.get(i)??Infinity));
    }
    const footings=[...support].filter(([i,y])=>g.low+y===g.surface[i]);
    assert.ok(footings.length>=16);
    assert.ok(footings.length<support.size);
  }
});
test('sample hillside remains separate from exported architecture in each palette',async()=>{
  const g=sampleSlope();
  assert.equal(g.observed,0);
  for(const theme of themes) {
    const plan=chalet({...brief,theme},g);
    const before=await schematicBytes(plan);
    assert.equal(hillside(plan,g).blocks.some(b=>b.role==='site'),true);
    assert.equal(plan.blocks.some(b=>b.role==='site'),false);
    assert.deepEqual(await schematicBytes(plan),before);
  }
});
test('a sharp lip at the rear keeps the entry stairs connected to the hall',()=>{
  const data=area(0,7);
  for(const cell of data.terrain) if(cell.z>=14) cell.y=cell.z===14?72:69;
  const plan=chalet(brief,survey(data,9,9,chaletSize,true));
  const walk=plan.blocks.filter(b=>b.x===9&&b.z>=15&&b.role==='foundation').sort((a,b)=>a.z-b.z);
  assert.deepEqual(walk.filter(b=>b.state.startsWith('stone_brick_stairs')).map(b=>b.y),[6,5,4]);
});
test('unsafe grades, missing edges, obstructions and reserved areas fail before fitting',()=>{
  for(const rise of [0,1,13]) assert.throws(()=>survey(area(0,rise),9,9,chaletSize,true));
  const data=area(0,6);
  assert.throws(()=>survey({...data, terrain:data.terrain.slice(0,65)},9,9,chaletSize,true));
  assert.throws(()=>survey({...data,protectedAreas:[{dimension:data.dimension,minX:0,minY:0,minZ:0,maxX:1,maxY:100,maxZ:1}]},9,9,chaletSize,true));
  for(const block of ['water','spruce_log','oak_planks','barrel']) {
    data.terrain[55]!.block=block;
    assert.throws(()=>survey(data,9,9,chaletSize,true));
  }
});
