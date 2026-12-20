import assert from 'node:assert/strict';
import { test } from 'node:test';
import { areaCenter, areaSize, dimensions, footprint, selectPlot } from '../src/houseSize.ts';
import { initialBook } from '../src/studio/brief.ts';
import { customHouse } from '../src/studio/custom.ts';
import { plotDesign } from '../src/studio/plotBrief.ts';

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
  assert.throws(()=>plotDesign('house 19x88',current,plot),/width and depth/);
  assert.throws(()=>plotDesign('roof of deepslate bricks',current,plot,choices),/unavailable/);
  assert.throws(()=>plotDesign('please just do it',current,plot),/Describe/);
  assert.match(plotDesign('A rose window with twin turrets',current,plot).message,/estate export/);
});
