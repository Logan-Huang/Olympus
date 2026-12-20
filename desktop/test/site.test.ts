import { test } from 'node:test';
import assert from 'node:assert/strict';
import { SiteDecision } from '../src/data.ts';

const site = { width: 5, depth: 7, entrance: 2, compared: 17, feasible: 3, facing: 'north',
  district: true, shift: 1, choice: { cuts: 1, fills: 1, supports: 1, cost: 11 },
  alternative: { cuts: 1, fills: 0, supports: 2, cost: 13 },
  tiles: [{ x: 2, z: 0, action: 'timber' }, { x: 1, z: 2, action: 'cut' }, { x: 0, z: -3, action: 'fill' }] };

test('the map represents only surveyed work, including the outer station pad', () => {
  assert.deepEqual(SiteDecision.parse(site), site);
  assert.ok(SiteDecision.safeParse({ ...site, width: 3, entrance: 1,
    tiles: [...site.tiles.slice(0, 2), { x: -1, z: -3, action: 'fill' }] }).success);
  assert.ok(SiteDecision.safeParse({ ...site, alternative: undefined }).success);
});

test('reject impossible and contradictory terrain reports', () => {
  for (const partial of [{ tiles: [] }, { feasible: 18 }, { shift: -1 }, { facing: 'up' },
    { choice: { ...site.choice, cuts: 8 } }, { width: 19 }, { entrance: 0 },
    ...[{x: 1, z: 2}, {x: -1, z: 1}, {x: 0, z: -4}, {x: 2, z: 7}].map(point =>
       ({ tiles: [...site.tiles.slice(0, 2), { ...point, action: 'fill' }] }))]) {
    assert.equal(SiteDecision.safeParse({ ...site, ...partial }).success, false);
  }
});

test('tiered cuts charge every block and reject terrain overlap above 30 percent', () => {
  const shelf = { ...site, planned: 40, overlap: 12,
    choice: { cuts: 12, fills: 0, supports: 0, cost: 60 },
    tiles: [0, 1, 2, 3].map(x => ({x, z: 1, action: 'cut', height: 3})) };
  assert.ok(SiteDecision.safeParse(shelf).success);
  for (const partial of [{ planned: 39 }, { planned: 769 }, { overlap: 13 }, { overlap: undefined },
    { choice: {...shelf.choice, cuts: 4} }, { tiles: shelf.tiles.map(t => ({...t, height: 4})) }]) {
    assert.equal(SiteDecision.safeParse({...shelf, ...partial}).success, false);
  }
});
