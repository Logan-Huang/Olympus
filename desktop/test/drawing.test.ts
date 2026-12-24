import { test } from 'node:test';
import assert from 'node:assert/strict';
import { drawingRequest,offerFields,planOf,readDrawing,reviewed,type AccessList } from '../src/studio/drawing.ts';
import { blockIds,blockInfo } from '../src/studio/catalog.ts';
import { countBlocks,stateCounts } from '../src/studio/grid.ts';
import { exampleList,loadExample } from '../src/studio/exampleDesigns.ts';
import { schematicBytes } from '../src/studio/schematic.ts';
import { readSchematic } from '../src/studio/readSchematic.ts';
import { studioOrder } from './studioOrder.ts';

const tile={x:100,z:105,pixels:Buffer.from(String.fromCharCode(4,130).repeat(256),'binary').toString('base64').slice(0,-1)};
const surface={tiles:[tile],colors:[]},plot={span:7,center:{x:'1607',z:'1687'}} as const;

test('A request with a running server carries the site and leaves the offer to it',()=>{
  const draft=drawingRequest('A cool house',plot,surface);
  assert.match(draft.message,/^Studio draft Custom 7x7 · A cool house · Map /);
  assert.match(draft.message,/ · Local samples sand 64 rock 0 trees 0 · Drawing$/);
  assert.doesNotMatch(draft.message,/1607|1687|Stock|Obtainable|Discovered/);
  const order=studioOrder(draft.message);
  assert.deepEqual([order?.kind,order?.width,order?.brief,order?.map?.length,order?.offer],['drawing',7,'A cool house',13,undefined]);
  assert.throws(()=>drawingRequest('A house',{span:7,center:{x:'1',z:'1'}}),/Map this plot/);
});

test('Briefs up to the new length fit, and a longer line names what to shorten',()=>{
  const large={span:{width:128,depth:96}} as const;
  const words='tall '.repeat(400).trim();
  assert.equal(studioOrder(drawingRequest(words,large).message)?.brief,words);
  assert.equal(studioOrder(drawingRequest('A 40 by 30 hall',large).message)?.width,40);
  assert.throws(()=>drawingRequest('x'.repeat(8000),large),/Shorten your brief by \d+ characters/);
});

test('Without a server the last known materials go along in short form and in the three states',()=>{
  const states=new Map([['spruce','obtainable'],['quartz','discovered']]);
  const access=blockIds.flatMap(id=>{
    const {item,family}=blockInfo(id)!,state=states.get(family);
    return state?[{item,state,stock:0}]:[];
  });
  const list=[...access,{item:'gold_block',state:'in_stock',stock:7,limited:true},{item:'cobblestone',state:'in_stock',stock:900},
    {item:'bricks',state:'obtainable',stock:0}] as AccessList;
  const {message}=drawingRequest('A manor',{span:{width:30,depth:30}},undefined,list);
  assert.match(message,/ · Stock gold_block=7 · Obtainable .*family:spruce.* · Discovered family:quartz · Drawing$/);
  const offer=studioOrder(message)!.offer!;
  const line=(state:string,block:string)=>offer.find(l=>l.state===state&&l.blocks.includes(block));
  assert.equal(line('in_stock','gold_block')?.limit,7);
  assert.ok(line('obtainable','spruce_stairs'));
  assert.ok(line('obtainable','cobblestone')?.limit===undefined);
  assert.ok(line('discovered','quartz_pillar'));
  // Everything at once still is one valid request.
  const all=drawingRequest('A manor',{span:30} as never,undefined,blockIds.map(id=>({item:blockInfo(id)!.item,state:'obtainable',stock:0})));
  assert.ok(all.message.length<=8000&&studioOrder(all.message)?.offer?.length);
  assert.ok(offerFields(list,60).length<=60);
});

const strokes=['sandstone 0 0 0 6 3 6','air 1 1 1 5 2 5','air 2 1 0 2 2 0','glass 1 2 0 1 2 0'];
const size={width:7,depth:7},receipt=(extra:string[]=[],shape=size)=>'Astra '+JSON.stringify({type:'drawing',...shape,strokes:[...strokes,...extra]});

test('Old drawings keep their blocks, and a refused one says why',()=>{
  const {review,drawing}=readDrawing(receipt(),size),plan=planOf(review);
  assert.equal(countBlocks(plan),144);
  assert.equal(plan.blocks.length,144);
  assert.equal(plan.blocks.find(b=>b.x===1&&b.y===2&&b.z===0)?.state,'glass');
  assert.equal(plan.blocks.some(b=>b.x===2&&b.y===1&&b.z===0),false);
  assert.equal(planOf(reviewed(drawing)),plan);
  assert.throws(()=>readDrawing(receipt(),{width:9,depth:7}),/drew 7 × 7 instead of 9 × 7/);
  assert.throws(()=>readDrawing(receipt(['bedrock 1 2 0 1 2 0']),size),/cannot be built: .*bedrock/);
  assert.throws(()=>readDrawing(receipt(['sandstone 2 6 1 2 6 1']),size),/cannot be built/);
  assert.throws(()=>readDrawing(receipt().slice(0,-9),size),/cut off/);
  assert.throws(()=>readDrawing('Studio · hearth · 7 × 7',size),/did not return a drawing/);
  assert.throws(()=>readDrawing('Astra {"type":"drawing","width":7,"depth":7,"strokes":[],"command":"/stop"}',size),/not a complete drawing/);
});

test('Every shipped example reads, exports and comes back with the same blocks',async()=>{
  for(const {id,kind} of exampleList) {
    if(kind!=='house') continue;
    const example=await loadExample(id);
    assert.ok(example.kind==='house');
    const review=reviewed(example.drawing),plan=planOf(review,example.title);
    assert.deepEqual([id,review.issues],[id,[]]);
    const back=await readSchematic(new File([await schematicBytes(plan)],id+'.schem'));
    assert.deepEqual([...stateCounts(back)].sort(),[...stateCounts(plan)].sort());
  }
});
