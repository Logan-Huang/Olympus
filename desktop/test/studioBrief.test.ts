import assert from 'node:assert/strict';
import {test} from 'node:test';
import { description, initialBook, interpret, materialsOf, readPreferences, reroll, revise, Seed, StudioAnswer } from '../src/studio/brief.ts';
import {generate} from '../src/studio/generate.ts';
import type { StudioBrief } from '../src/studio/types.ts';

const hero=initialBook.editions[0]!.brief;
const choices={theme:'hearth',tower:'left',garden:'meadow',skyline:'country',facade:'timber'} as const;

test('typed model choices are bounded, with explicit client details taking priority', ()=>{
  const valid={design:choices,model:'qwen2.5:1.5b',elapsedMs:246};
  assert.deepEqual(StudioAnswer.parse(valid),valid);
  for (const edit of [{garden:'plants'},{theme:'invalid'},{tower:'high'},{skyline:'three'},{facade:'none'},{text:'other'}]) {
    assert.throws(()=>StudioAnswer.parse({...valid, design:{...choices,...edit}}));
  }
  for(const model of ['https://other','some:cloud','two\nlines']) assert.throws(()=>StudioAnswer.parse({...valid,model}));
  const change=interpret('A stained-glass rosette and matching turrets with plum roof tiles, seed 246.',hero,choices);
  assert.deepEqual(change,{...choices,facade:'rose',skyline:'twin',theme:'briar',seed:246});
  assert.equal(interpret('Rose window and lavender beds',hero,choices).garden,'lavender');
  assert.equal(interpret('A rose garden and a clock',hero,choices).facade,'clock');
  assert.equal(interpret('The tower belongs on the right',hero,choices).tower,'right');
});

test('local interpretation keeps unspecified details and treats conflicts as an open choice',()=>{
  assert.deepEqual(interpret('A warm terracotta manor with wildflowers, a timber gable and chimney on the left.',hero),
    {...choices,seed:827});
  assert.deepEqual(interpret('Teal verdigris spires with a clock, roses and grand tower on the right.',hero),hero);
  assert.equal(readPreferences('Plum or warm brick?').theme,undefined);
  assert.equal(readPreferences('No clock please').facade,undefined);
  assert.equal(readPreferences('Please add a rose window.').garden,undefined);
  for(const bad of ['Seed 0','Seed #10000000','Seed -1','Seed 17.3']) assert.throws(()=>readPreferences(bad));
  for(const bad of ['','\u202dhidden','a'.repeat(2001)]) assert.throws(()=>description.parse(bad));
});

test('materials combine orientation states and account for the full generated structure',()=>{
  const plan=generate(hero);
  const rows=materialsOf(plan);
  assert.equal(rows.reduce((sum,[,count])=>sum+count,0),plan.blocks.length);
  const steps=plan.blocks.filter(b=>b.state.startsWith('dark_prismarine_stairs'));
  assert.ok(steps.length>1);
  assert.equal(rows.find(([key])=>key==='dark_prismarine_stairs')?.[1],steps.length);
  assert.ok(rows.every(([id,n],i)=>!id.includes('[') && (!i||n<=rows[i-1]![1])));
});

test('rerolls stay in range, undo branches replace redo history, and edition count stays bounded',()=>{
  let book=initialBook;
  let next: StudioBrief=hero;
  for(let i=0;i<28;i++) {
    const seed=Seed.parse(reroll(next.seed));
    assert.notEqual(seed,next.seed);
    next={...next,seed};
    book=revise(book,{brief:next,source:'Direct settings'});
  }
  assert.equal(book.editions.length,24);
  const branch=revise({...book,index:2},initialBook.editions[0]!);
  assert.equal(branch.editions.length,4);
  assert.equal(branch.index,3);
  assert.deepEqual(branch.editions.at(-1)?.brief,hero);
});
