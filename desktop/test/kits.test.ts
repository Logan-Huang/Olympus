import { test } from 'node:test';
import assert from 'node:assert/strict';
import { suggestedCrew } from '../src/data.ts';
import { woodTone } from '../src/building.ts';

test('prefer a physically grouped crew that can cover the actual imported roles', () => {
  const person = (alias:string,x:number,item:string,count:number) => ({
    slot:alias, alias, online:true, state:'idle', dimension:'minecraft:overworld', x, y:65, z:0, health:20,
    inventory:[{item,count,slot:1}],
  });
  const roster = [person('Ares', 0, 'birch_planks', 30), person('Apollo', 2, 'glass_pane', 2),
    person('Athena', 3, 'oak_door', 1), person('Atlas', 5, 'oak_log', 4), person('Hades', 75, 'oak_log', 16)];
  assert.deepEqual(suggestedCrew(roster, undefined, [{oak_door:1},{oak_log:6},{glass_pane:2}]).slice(0,3),
    ['Athena','Atlas','Apollo']);
  assert.deepEqual(suggestedCrew(roster, 'Ares', [{oak_door:1},{oak_log:6},{glass_pane:2}]).slice(0,3),
    ['Ares','Atlas','Apollo']);
});

test('imports retain distinct glass, post, stone and dye previews', () => {
  assert.equal(woodTone('minecraft:stripped_spruce_log'),woodTone('spruce_log'));
  assert.equal(woodTone('blue_stained_glass_pane'),woodTone('blue_stained_glass'));
  assert.equal(new Set(['glass_pane','stone_bricks','birch_planks','blue_concrete','red_terracotta'].map(woodTone)).size, 5);
});
