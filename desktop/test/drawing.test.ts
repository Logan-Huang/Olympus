import { test } from 'node:test';
import assert from 'node:assert/strict';
import { drawingRequest,readDrawing } from '../src/studio/drawing.ts';

test('Astra gets relative terrain and counted materials without a template or absolute positions',()=>{
  const tile={x:100,z:105,pixels:Buffer.from(String.fromCharCode(4,130).repeat(256),'binary').toString('base64').slice(0,-1)};
  const draft=drawingRequest('A cool house',{span:7,center:{x:'1607',z:'1687'}},{tiles:[tile],colors:[]});
  assert.match(draft.message,/^Studio draft Custom 7x7 · A cool house · Map /);
  assert.match(draft.message,/sand 64 rock 0 trees 0/);
  assert.deepEqual([...draft.supplies!.keys()],['sandstone']);
  const stocked=drawingRequest('A house',{span:7,center:{x:'1607',z:'1687'}},{tiles:[tile],colors:[]},[
    {slot:'Atlas',alias:'bot1',online:true,dimension:'minecraft:overworld',x:1606,z:1688,
      inventory:[{item:'glass',slot:0,count:2}]},
    {slot:'Apollo',alias:'bot2',online:true,dimension:'minecraft:overworld',x:1300,z:1600,
      inventory:[{item:'oak_log',slot:0,count:32}]},
  ]);
  assert.match(stocked.message,/Allowed sandstone glass=2/);
  assert.doesNotMatch(stocked.message,/oak_log|bot1|bot2/);
  assert.doesNotMatch(draft.message,/1607|1687|Concept|Current settings|Cottage/);
  assert.throws(()=>drawingRequest('A house',{span:7,center:{x:'1',z:'1'}}));
});

test('block drawings preserve asymmetric geometry and reject substitutions, sealed rooms and floating blocks',()=>{
  const size={width:7,depth:7};
  const strokes=['sandstone 0 0 0 6 3 6','air 1 1 1 5 2 5','air 2 1 0 2 2 0','glass 1 2 0 1 2 0'];
  const draw=(extra:string[]=[])=>readDrawing('Astra '+JSON.stringify({type:'drawing',...size,strokes:[...strokes,...extra]}),size);
  assert.equal(draw()?.blocks.length,144);
  const receipt='Astra '+JSON.stringify({type:'drawing',...size,strokes});
  assert.equal(readDrawing(receipt,size,new Map([['sandstone',Infinity]])),undefined);
  assert.equal(readDrawing(receipt,size,new Map([['sandstone',Infinity],['glass',1]]))?.blocks.length,144);
  assert.equal(draw()?.blocks.find(b=>b.x===1&&b.y===2&&b.z===0)?.state,'minecraft:glass');
  assert.equal(draw()?.blocks.some(b=>b.x===2&&b.y===1&&b.z===0),false);
  assert.equal(draw(['sandstone 2 1 0 2 2 0']),undefined);
  assert.equal(draw(['sandstone 2 6 1 2 6 1']),undefined);
  assert.equal(draw(['bedrock 1 2 0 1 2 0']),undefined);
  assert.equal(draw(['air 0 0 0 7 0 0']),undefined);
  assert.equal(readDrawing('Studio · hearth · 7 × 7',size),undefined);
});
