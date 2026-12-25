import assert from 'node:assert/strict';
import { test } from 'node:test';
import { areaCenter, areaSize, dimensions, footprint, selectPlot, suggestedSize } from '../src/houseSize.ts';
import { initialBook, moveDesign } from '../src/studio/brief.ts';
import { customHouse } from '../src/studio/custom.ts';
import { conceptHouse } from '../src/studio/designer.ts';
import { planHouse, plotDesign } from '../src/studio/plotBrief.ts';

const current=initialBook.editions[0]!;
const area={a:{x:0,z:-34},b:{x:33,z:-16}};
const anchor={area,name:'Giant Stone House',size:areaSize(area),...areaCenter(area)};
const plot=selectPlot(anchor);
const choices={woods:['spruce' as const],panels:['stone_bricks'],tiles:['cobblestone']};

test('a prompt on a saved area uses the inclusive boundary, selected timber and both finishes',()=>{
  const result=plotDesign('A spruce house with stone brick walls and a cobblestone roof, workshop on the left.',current,plot,choices);
  const {width,depth}=dimensions(result.span);
  assert.deepEqual([width,depth],[34,19]);
  assert.deepEqual(footprint(anchor,{width,depth}),area);
  assert.equal(result.edition.brief.tower,'left');
  const plan=customHouse(result.edition.brief,width,depth,result.edition.wood);
  for(const state of ['spruce_log','stone_bricks','cobblestone_stairs']) {
    assert.ok(plan.blocks.some(b=>b.state.startsWith(state)),state);
  }
  assert.ok(plan.blocks.some(b=>b.role==='interior'));
});

test('independent dimensions, exact materials and actionable unsupported prompt feedback',()=>{
  for(const size of ['19x34','19 × 34','19 by 34']) {
    const design=plotDesign('Build a '+size+' dark oak lodge',current,{span:7});
    assert.deepEqual(design.span,{width:19,depth:34});
    assert.equal(design.edition.wood,'dark_oak');
  }
  assert.throws(()=>plotDesign('house 19x34',current,plot),/beyond Giant Stone House/);
  assert.throws(()=>plotDesign('house 19x121',current,plot),/width and depth/);
  assert.throws(()=>plotDesign('roof of deepslate bricks',current,plot,choices),/unavailable/);
  assert.throws(()=>plotDesign('please just do it',current,plot),/Describe/);
  assert.match(plotDesign('A rose window with twin turrets',current,plot).message,/estate export/);
});

const cottage='A 17x13 two-storey spruce cottage with stone brick walls, a porch and a library, seed 42';
function renderHouse({book,plot}:ReturnType<typeof planHouse>) {
  const design=book.editions[book.index]!;
  assert.ok(design.concept && design.wood && !design.frame && !design.mountain);
  const {width,depth}=dimensions(plot.span);
  return conceptHouse(design.concept,design.brief,width,depth,design.wood);
}

test('Building planner sends a furnished, prompt-specific design to the Studio renderer',()=>{
  const result=planHouse(cottage,initialBook,{},choices);
  assert.equal(result.book.text,cottage);
  const design=result.book.editions[result.book.index]!;
  assert.equal(design.source,'Local designer');
  assert.equal(design.concept?.archetype,'cottage');
  assert.equal(design.concept?.storeys,2);
  assert.ok(design.concept?.features.includes('porch'));
  const plan=renderHouse(result);
  assert.deepEqual([plan.width,plan.depth],[17,13]);
  const materials=new Set(plan.blocks.map(b=>b.state.split('[')[0]));
  for (const item of ['spruce_log','stone_bricks','bookshelf']) assert.ok(materials.has(item),item);
  assert.ok(plan.blocks.some(b=>b.role==='interior' && b.state.includes('_bed[')));
  assert.deepEqual(renderHouse(planHouse(cottage,initialBook,{})),plan);
  const other=planHouse('A 17x13 modern courtyard house with a flat roof and kitchen, seed 42',initialBook,{});
  assert.equal(other.book.editions[other.book.index]?.concept?.roof,'flat');
  assert.notDeepEqual(renderHouse(other).blocks,plan.blocks);
});

test('planner undo and redo restore the previous brief and footprint, including a preset span',()=>{
  const first=planHouse(cottage,{...initialBook,slot:'Atlas'},plot);
  const second=planHouse('An 11 by 7 birch chalet, seed 9',first.book,first.plot);
  assert.equal(second.book.slot,'Atlas');
  assert.equal(second.plot.span,11);
  assert.deepEqual(second.plot.center,plot.center);
  assert.equal(second.plot.anchor,plot.anchor);
  const undo=moveDesign(second.book,second.plot.span,first.book.index);
  assert.equal(undo.book.text,cottage);
  assert.deepEqual(undo.span,first.plot.span);
  assert.deepEqual(undo.book.editions[undo.book.index],first.book.editions[first.book.index]);
  const redo=moveDesign(undo.book,undo.span,second.book.index);
  assert.equal(redo.book.text,second.book.text);
  assert.equal(redo.span,11);
  assert.equal(redo.book.editions[redo.book.index]?.concept?.archetype,'chalet');
});

test('a free-form brief can start from an estate or frame, with a fresh seed and no server',()=>{
  const estate={...initialBook,text:'Old brief',editions:[{...current,mountain:true,frame:true}]};
  const {book,plot}=planHouse('  Two floors, flat roof\nand tall windows  ',estate,{});
  assert.deepEqual(plot.span,suggestedSize);
  assert.equal(book.text,'Two floors, flat roof and tall windows');
  const design=book.editions[book.index]!;
  assert.ok(!design.mountain && !design.frame);
  assert.equal(design.concept?.windows,'tall');
  assert.equal(design.concept?.storeys,2);
  assert.notEqual(design.brief.seed,current.brief.seed);
  const undo=moveDesign(book,plot.span,0);
  assert.equal(undo.span,undefined);
  assert.equal(undo.book.text,estate.text);
  assert.deepEqual(undo.book.editions[0],estate.editions[0]);
});

test('invalid briefs leave the existing Studio design and linked area intact',()=>{
  const first=planHouse(cottage,initialBook,plot);
  const before=structuredClone(first);
  for (const invalid of ['  ','house\u202d','house'.repeat(103),'please just do it','house seed -3',
    'house 6x8','house 60x60','oak and birch house','house with a deepslate brick roof']) {
    assert.throws(()=>planHouse(invalid,first.book,first.plot,choices),Error,invalid);
  }
  assert.deepEqual(first,before);
});
