import { test } from 'node:test';
import assert from 'node:assert/strict';
import { drawingRequest,readDesign,readDrawing } from '../src/studio/drawing.ts';
import { schematicBytes } from '../src/studio/schematic.ts';
import { studioExchange, updateThread } from '../src/inboxData.ts';

test('a large schematic survives the authenticated inbox and keeps its states, title and exact footprint',async()=>{
  const size={width:97,depth:97};
  const request=drawingRequest('A 97x97 keep',{span:7});
  assert.deepEqual(request.size,size);
  assert.throws(()=>drawingRequest('A 1000x97 keep',{span:7}),/width and depth/);
  let seed=41;
  const blocks=Array.from({length:97*97},(_,i)=>{
    seed=(Math.imul(seed,1664525)+1013904223)>>>0;
    return {x:i%97,y:0,z:Math.floor(i/97),role:'foundation' as const,
      state:['stone','glass','cobblestone','sandstone','oak_planks','granite','spruce_log[axis=x]','stone_bricks'][seed>>>29]!};
  });
  const plan={...size,name:'Ice Keep',height:50,blocks:[...blocks,...blocks.slice(1).map(b=>({...b,y:3})),
    ...Array.from({length:49},(_,i)=>({x:0,y:i+1,z:0,state:'stone',role:'wall' as const}))]};
  const file=await schematicBytes(plan);
  const text='Schem '+Buffer.from(file).toString('base64');
  assert.ok(text.length>4608);
  const nonce=crypto.randomUUID(),worldId=crypto.randomUUID(),alias='bot1',purpose='design' as const;
  const note={nonce,alias,purpose,text:request.message,sentAt:0};
  const reply={nonce,alias,purpose,text,source:'chatgpt',status:'succeeded',elapsedMs:260000,timestamp:260000};
  const page={version:1,worldId,timestamp:260000,replies:[reply]};
  const received=updateThread([note],page,worldId,260001)[0]!;
  assert.equal(received.reply?.text,text);
  assert.deepEqual(studioExchange(received),{brief:'A 97x97 keep',size:'97 × 97',drawn:true});
  const result=await readDesign(text,size);
  assert.equal(result?.name,plan.name);
  assert.equal(result?.height,50);
  assert.equal(result?.blocks.length,plan.blocks.length);
  assert.ok(result?.blocks.some(b=>b.state==='minecraft:spruce_log[axis=x]'));
  assert.equal(await readDesign(text,{...size,width:96}),undefined);
  assert.equal(await readDesign(text,size,new Map([['stone',Infinity]])),undefined);
  assert.equal(updateThread([note],{...page,replies:[{...reply,source:'ollama'}]},worldId,260001)[0]?.reply,undefined);
});

test('a snowy 26 by 13 clearing can use nearby spruce and smelt local stone for a workshop',()=>{
  const tile=(x:number,id:number)=>({x,z:0,pixels:Buffer.from([id*2,130]).toString('latin1').repeat(256)});
  const tiles=[tile(0,8),tile(5,64),tile(-4,11),tile(8,2)].map(t=>({...t,pixels:btoa(t.pixels).slice(0,-1)}));
  const size={width:26,depth:13};
  const draft=drawingRequest('A spruce house with stone bricks, a chimney, and a workshop to the left.',
    {span:size,center:{x:'7',z:'7'}},{tiles,colors:[],choices:{woods:['spruce'],panels:[],tiles:[]}});
  assert.ok(draft.message.length<=512);
  assert.match(draft.message,/Local samples sand 0 rock 0 trees 0/);
  assert.match(draft.message,/stone_bricks/);
  assert.match(draft.message,/spruce_planks/);
  assert.match(draft.message,/spruce_slab/);
  assert.match(draft.message,/spruce_fence/);
  assert.equal(draft.supplies?.has('glass_pane'),false);
  assert.doesNotMatch(draft.message,/sandstone|oak_log/);
  const strokes=['spruce_planks 0 0 0 25 4 12','air 1 1 1 24 3 11','air 2 1 0 2 2 0','stone_bricks 4 1 4 4 6 4'];
  const receipt='Astra '+JSON.stringify({type:'drawing',...size,strokes});
  assert.equal(readDrawing(receipt,size,draft.supplies)?.name,'Spruce Lodge');
  assert.equal(readDrawing(receipt,size,draft.supplies,' Winter Spruce House ')?.name,'Winter Spruce House');
  assert.equal(readDrawing(receipt.replace('stone_bricks','obsidian'),size,draft.supplies),undefined);
});

test('Astra gets relative terrain and counted materials without a template or absolute positions',()=>{
  const tile={x:100,z:105,pixels:Buffer.from(String.fromCharCode(4,130).repeat(256),'binary').toString('base64').slice(0,-1)};
  const draft=drawingRequest('A cool house',{span:7,center:{x:'1607',z:'1687'}},{tiles:[tile],colors:[]});
  assert.match(draft.message,/^Studio draft Custom 7x7 · A cool house · Map /);
  assert.match(draft.message,/sand 64 rock 0 trees 0/);
  assert.match(draft.message,/Ground sand · Allowed/);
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
