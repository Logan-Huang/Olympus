import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Concept } from '../src/studio/concept.ts';
import { conceptHouse } from '../src/studio/designer.ts';
import type { StudioBrief } from '../src/studio/types.ts';

function manor(roof:Concept['roof'],tower:StudioBrief['tower']='right') {
  const plan=conceptHouse({
    archetype:'manor',massing:'single',roof,cap:'pyramid',storeys:3,towers:1,
    windows:'tall',ornament:'trimmed',features:['dormers','porch'],
  },{
    theme:'briar',tower,garden:'rose',seed:182,finish:{panel:'diorite',tile:'cobbled_deepslate'},
  },16,23,'spruce');
  const cells=new Map(plan.blocks.map(b=>[[b.x,b.y,b.z].join(),b.state]));
  return (x:number,y:number,z:number)=>cells.get([x,y,z].join())??'';
}

test('Oakbrook House closes the gable roof beneath the tower without sealing its windows',()=>{
  const at=manor('gable');
  for(let dz=0;dz<4;dz++) assert.match(at(9,13+dz,5+dz),/^cobbled_deepslate_stairs\[facing=south/);
  assert.match(at(9,16,5),/^cobbled_deepslate_stairs\[facing=east/);
  assert.match(at(5,13,5),/^cobbled_deepslate_stairs/);
  assert.match(at(11,14,3),/^potted_/);
  assert.match(at(11,14,4),/^glass_pane/);
  assert.match(at(7,13,5),/^glass_pane/);
  assert.match(at(7,1,5),/^spruce_door/);
  assert.equal(at(9,11,6),'');
});

test('a mirrored tower keeps both rises of the steep mansard under its eaves',()=>{
  const at=manor('mansard','left');
  assert.equal(at(4,13,5),'cobbled_deepslate');
  assert.match(at(4,14,5),/^cobbled_deepslate_stairs\[facing=south/);
  assert.equal(at(4,15,6),'cobbled_deepslate');
  assert.match(at(4,16,5),/^cobbled_deepslate_stairs\[facing=west/);
});
