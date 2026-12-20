import assert from 'node:assert/strict';
import { test } from 'node:test';
import { snapshot, type Chest, type Project } from '../src/data.ts';
import { materialCoverage, sharedStock } from '../src/stock.ts';

const dimension = 'minecraft:overworld';
const base = {
  version: 1, timestamp: 1_500_000, online: true, stopped: false, world: 'test', dimension,
  day: 0, time: 0, tps: 0, mspt: 0, heapMiB: 0, maxHeapMiB: 0, controller: 'off', humans: [], agents: [],
  protectedAreas: [], terrain: [], events: [],
};
const box: Chest = {
  dimension, x: 11, y: 63, z: -24, observedAt: 1_499_000, crew: true, fresh: true,
  opened: true, kind: 'chest', items: { oak_log: 12, diamond: 2 }, available: { oak_log: 6 }, reserved: { oak_log: 3 },
};

test('storage totals include only witnessed crew contributions in this dimension', () => {
  const data = snapshot({ ...base, storage: [
    box, { ...box, x: 2, kind: 'barrel' }, { ...box, dimension: 'minecraft:the_nether' },
    { ...box, x: 3, fresh: false, available: {} },
    { dimension, x: 4, y: 63, z: 2, observedAt: 1_400_000, items: { oak_log: 20 } },
  ] });
  assert.deepEqual([...sharedStock(data.storage!, dimension)], [['oak_log', 12]]);
  assert.equal(data.storage![0]?.reserved?.oak_log, 3);
});

test('availability cannot exceed physical stock or survive invalidation', () => {
  for (const bad of [{ available: { oak_log: 13 } }, { available: { coal: 1 } },
    { opened: false }, { crew: false }, { fresh: false }]) {
    assert.throws(() => snapshot({ ...base, storage: [{ ...box, ...bad }] }), /storage/);
  }
});

test('finished parts count once, without spending logs as planks a second time', () => {
  const plan: Project = {
    name: 'Bay', status: 'build', completed: 1, total: 3, placedIndices: [0], workers: [],
    materials: { oak_log: 2, oak_planks: 1 },
    blocks: ['oak_log', 'oak_log', 'oak_planks'].map((item, x) => ({ x, y: 0, z: 0, item, role: 'wall' })),
  };
  const stock = sharedStock([box], dimension);
  assert.deepEqual(materialCoverage(plan, stock), { exact: true, lines: [
    { id: 'oak_log', amount: 1, shared: 6, gap: 0 },
    { id: 'oak_planks', amount: 1, shared: 0, gap: 1 },
  ] });
  const unknown = materialCoverage({ ...plan, placedIndices: [] }, stock);
  assert.equal(unknown.exact, false);
  assert.equal(unknown.lines[0]?.amount, 2);
});
