import { test } from 'node:test';
import assert from 'node:assert/strict';
import { aboveGround,baseRecord,baseRequest,initialBase,mergeBase,nextSection,ordered,planKey,readPlan,readSection,restoreBase,reviewSection,sectionRequest,
  swapBack,takeBack,tally,withDrawing,withError,withNote,withPlan,type BaseBook,type Design } from '../src/studio/base.ts';
import { loadExample } from '../src/studio/exampleDesigns.ts';
import { countBlocks,stateCounts } from '../src/studio/grid.ts';
import { readSchematic } from '../src/studio/readSchematic.ts';
import { sameShape } from '../src/studioHandoff.ts';
import { schematicBytes } from '../src/studio/schematic.ts';
import { studioOrder } from './studioOrder.ts';
import { readFileSync } from 'node:fs';
import { gunzipSync } from 'node:zlib';

const city=await loadExample('aurelia');
assert.ok(city.kind==='base');
const {design}=city,{plan}=design;
const answer=(value:unknown)=>'Astra '+JSON.stringify(value);

test('A master plan is asked for, read and refused in plain words',()=>{
  const order=studioOrder(baseRequest('A walled city · with gardens',{width:121,depth:121}));
  assert.deepEqual([order?.kind,order?.width,order?.brief],['plan',121,'A walled city · with gardens']);
  assert.deepEqual(readPlan(answer(plan),{width:121,depth:121}),plan);
  assert.throws(()=>readPlan(answer(plan),{width:128,depth:128}),/121 × 121 instead of 128 × 128/);
  const apart={...plan,sections:plan.sections.map(s=>({...s,connects:[]}))};
  assert.throws(()=>readPlan(answer(apart),plan),/does not work: Nobody can walk from gate/);
  assert.throws(()=>readPlan(answer({...plan,run:'/stop'}),plan),/not a complete master plan/);
});

test('Every section goes out as one valid request that knows its drawn neighbours',()=>{
  for(const section of plan.sections) {
    const message=sectionRequest(design,section.id);
    const order=studioOrder(message);
    assert.ok(message.length<=8000,section.id+' '+message.length);
    assert.equal(order?.kind,'section',section.id);
    assert.equal(order?.section?.section.id,section.id);
  }
  const gate=studioOrder(sectionRequest(design,'gate'))!.section!;
  assert.ok(gate.neighbours.some(n=>n.edge?.startsWith('edge ')));
  const bare=studioOrder(sectionRequest({plan,work:{gate:{note:'Two owls over the door'}}},'gate'))!;
  assert.equal(bare.brief,'Two owls over the door');
  assert.ok(bare.section!.neighbours.every(n=>!n.edge));
});

test('Sections are drawn from the first phase outward, one failure does not stop the others',()=>{
  let book:BaseBook=withPlan({...initialBase,brief:'city'},plan);
  const key=planKey(plan),order=ordered(plan).map(s=>s.id);
  assert.equal(nextSection(book.design!,new Set())?.id,order[0]);
  assert.equal(nextSection(book.design!,new Set([order[0]!]))?.id,order[1]);
  book=withError(book,key,order[0]!,'Floating blocks at 3 9 4');
  assert.equal(nextSection(book.design!,new Set())?.id,order[1]);
  const drawing=readSection(plan,'gate',answer(design.work['gate']!.drawing));
  book=withDrawing(book,key,'gate',drawing);
  assert.deepEqual(tally(book.design!),{drawn:1,failed:1,total:14,blocks:tally(book.design!).blocks});
  // A drawing for another plan or part never lands here.
  assert.equal(withDrawing(book,'00000000','plaza',drawing),book);
  assert.throws(()=>readSection(plan,'plaza',answer(design.work['gate']!.drawing)),/instead of 39 × 30/);
  // A second try keeps the first drawing within reach, also when it fails.
  book=withNote(book,key,'gate','Taller');
  const again={...drawing,strokes:[...drawing.strokes]};
  book=withError(withDrawing(book,key,'gate',again),key,'gate','No answer');
  assert.equal(book.design!.work['gate']!.drawing,again);
  book=swapBack(book,key,'gate');
  assert.deepEqual([book.design!.work['gate']!.drawing===drawing,book.design!.work['gate']!.previous===again,book.design!.work['gate']!.note],[true,true,'Taller']);
  // A new plan does not lose the old one.
  const fresh=withPlan(book,{...plan,name:'Second try'});
  assert.equal(Object.keys(fresh.design!.work).length,0);
  assert.equal(takeBack(fresh).design,book.design);
});

test('The whole city becomes one file with its sections, and comes back block for block',async()=>{
  const merged=mergeBase(design)!;
  assert.deepEqual([merged.width,merged.depth,countBlocks(merged),merged.sections!.length,merged.ground],[121,121,
    plan.sections.reduce((n,s)=>n+reviewSection(plan,s,design.work[s.id]!.drawing!).blocks,0),14,0]);
  const bytes=await schematicBytes(merged),raw=gunzipSync(bytes).toString('latin1');
  const text=/OlympusSections..(\[.*?\])\x03\x00\x0dOlympusGround\x00\x00\x00\x00/su.exec(raw)?.[1];
  assert.deepEqual(JSON.parse(text!),merged.sections);
  assert.deepEqual(merged.sections![0],{name:'Boulevard',kind:'road',phase:2,x:53,y:0,z:72,width:15,height:merged.sections![0]!.height,depth:32});
  const back=await readSchematic(new File([bytes],'city.schem'));
  assert.deepEqual([...stateCounts(back)].sort(),[...stateCounts(merged)].sort());
  // After a restart Projects shows this copy again, unless another file took its name.
  const report={width:121,length:121,height:merged.height,blocks:countBlocks(merged)} as Parameters<typeof sameShape>[1];
  assert.deepEqual([sameShape(back,report),sameShape(back,{...report,blocks:report.blocks-1})],[true,false]);
  // Between the parts nobody may touch the land.
  assert.equal(merged.grid!.cells[0],0);
});

test('A base with a cellar keeps its ground layer, and the view from outside starts there',()=>{
  const small={type:'drawing' as const,width:9,depth:9,strokes:['stone_bricks 0 0 0 8 4 8','clear 1 1 1 7 3 7','clear 4 1 0 4 2 0']};
  const deep:Design={plan:{...plan,width:40,depth:40,entrance:'hall',sections:[
    {id:'hall',kind:'hall',x:2,y:0,z:2,width:9,depth:9,height:12,phase:3,purpose:'Hall',connects:['vault']},
    {id:'vault',kind:'storage',x:11,y:-5,z:2,width:9,depth:9,height:12,phase:2,purpose:'Vault',connects:[]},
  ]},work:{hall:{drawing:small},vault:{drawing:small}}};
  const merged=mergeBase(deep)!;
  assert.deepEqual([merged.ground,merged.height,merged.sections!.map(s=>s.y)],[5,10,[5,0]]);
  const above=aboveGround(merged);
  assert.equal(above.height,5);
  assert.ok(countBlocks(above)<countBlocks(merged)&&countBlocks(above)>=countBlocks(merged)/2);
  assert.equal(mergeBase({...deep,work:{}}),undefined);
});

test('A base survives a restart. Damaged parts are dropped without the rest',()=>{
  const book:BaseBook={brief:'A city',size:{width:121,depth:121},open:true,design,before:{plan,work:{}}};
  assert.deepEqual(restoreBase(structuredClone(baseRecord(book))),book);
  const damaged=structuredClone(baseRecord(book)) as never as {design:Design};
  (damaged.design.work['gate']!.drawing as {width:number}).width=9;
  const restored=restoreBase(damaged)!;
  assert.equal(restored.design!.work['gate']!.drawing,undefined);
  assert.ok(restored.design!.work['plaza']!.drawing);
  assert.equal(restoreBase({version:2}),undefined);
  assert.equal(restoreBase({version:1,brief:'x',size:{width:64,depth:64},design:{plan:{}}})!.design,undefined);
});

test('The file for the server scene is what the Studio writes today',async()=>{
  const {hamlet}=await import('./hamlet.ts');
  for(const s of hamlet.plan.sections)
    assert.deepEqual([s.id,reviewSection(hamlet.plan,s,hamlet.work[s.id]!.drawing!).issues],[s.id,[]]);
  assert.deepEqual(readPlan(answer(hamlet.plan),hamlet.plan),hamlet.plan);
  const merged=mergeBase(hamlet)!;
  assert.deepEqual([merged.ground,merged.sections!.map(s=>s.name+' '+s.y)],[3,['Gate 3','Hall 3','Store 0']]);
  const file=readFileSync(new URL('../../server/src/smoke/resources/designs/hamlet.schem',import.meta.url));
  assert.deepEqual(gunzipSync(file),gunzipSync(await schematicBytes(merged)));
});
