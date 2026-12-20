import { test } from 'node:test';
import assert from 'node:assert/strict';
import { tileKey, studioTile, installTiles, localTile } from '../src/localTiles.ts';
import { texture } from '../src/studio/textures.ts';

test('wood trim, fence rails, oriented log ends and masonry resolve to client block names', () => {
  assert.equal(tileKey('minecraft:birch_stairs'),'birch_planks');
  assert.equal(tileKey('dark_oak_fence'),'dark_oak_planks');
  assert.equal(tileKey('birch_log','end'),'birch_log_top');
  assert.equal(tileKey('oak_door','upperDoor'),'oak_door_top');
  assert.equal(tileKey('stone_brick_slab'),'stone_bricks');
  assert.equal(tileKey('deepslate_tile_stairs'),'deepslate_tiles');
  assert.equal(tileKey('../outside'),'');
});
test('both renderers can read a validated in-memory tile, preserving the fallback and sharp edges', () => {
  const fake=Buffer.alloc(1024,255);
  fake[0]=2; fake[4]=53; fake[64]=84;
  installTiles({birch_planks:fake.toString('base64'), oak_planks:'invalid', '../bad':fake.toString('base64')});
  assert.equal(localTile('oak_stairs'), undefined);
  installTiles({'item/iron_pickaxe': fake.toString('base64'), 'item/birch_door': fake.toString('base64')});
  assert.equal(tileKey('iron_pickaxe', 'inventory'), 'item/iron_pickaxe');
  assert.equal(tileKey('minecraft:birch_door', 'inventory'), 'item/birch_door');
  assert.equal(tileKey('birch_door'), 'birch_door_bottom');
  assert.equal(tileKey('birch_stairs', 'inventory'), 'birch_planks');
  assert.equal(tileKey('item/iron_pickaxe', 'inventory'), '');
  assert.equal(localTile('iron_pickaxe'), undefined);
  assert.equal(localTile('birch_slab')![4],53);
  const rendered=texture('birch_stairs','board');
  assert.deepEqual(rendered,studioTile('birch_planks','board'));
  assert.equal(rendered[0],2);
  assert.equal(rendered[4],2);
  assert.equal(rendered[8],53);
  assert.equal(rendered[256],84);
});
