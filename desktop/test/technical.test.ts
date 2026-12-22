import assert from 'node:assert/strict';
import { test } from 'node:test';
import { snapshot } from '../src/data.ts';
import { farmAnchor, spawnerPins } from '../src/spawnerMap.ts';
import { defaultChoice, technicalCode, technicalProject } from '../src/technical.ts';
import { projectScene } from '../src/studio/projectPlan.ts';

const offline = {
  version: 1, timestamp: 1_500_000, online: true, stopped: false, world: 'test', dimension: 'minecraft:overworld',
  day: 0, time: 0, tps: 20, mspt: 1, heapMiB: 0, maxHeapMiB: 0, controller: 'off', humans: [], agents: [],
  protectedAreas: [], terrain: [], events: [],
};
// The shape TechnicalDesk.View serializes. Gson omits null fields.
const view = {
  status: 'Technical · Cobblestone generator · 6x2x4',
  preview: {
    code: 'cobble_generator/south', title: 'Cobblestone generator', kind: 'cobble_generator', width: 6, height: 4, depth: 4,
    blocks: [
      { x: 1, y: 1, z: 2, item: 'hopper', role: 'collector', state: 'hopper[enabled=true,facing=north]' },
      { x: 1, y: 1, z: 1, item: 'chest', role: 'storage', state: 'chest[facing=north,type=single,waterlogged=false]' },
      { x: 0, y: 2, z: 2, item: 'lava', role: 'lava', state: 'lava[level=0]' },
      { x: 3, y: 2, z: 2, item: 'water', role: 'water', state: 'water[level=0]' },
    ],
    materials: { chest: 1, hopper: 1, lava_bucket: 1, water_bucket: 1, cobblestone: 14 },
    marks: [{ kind: 'stand', x: 1, y: 2, z: 0 }, { kind: 'generator', x: 1, y: 2, z: 2 }],
    notes: ['Pour the lava and water last.'], approved: false,
  },
  spawners: [{ x: 24, y: -30, z: 24, mob: 'skeleton', witness: 'Atlas', tick: 24 }],
  kinds: ['creeper_farm', 'spawner_xp', 'cane_farm', 'cobble_generator'],
};

test('the live snapshot carries a bounded technical preview and known spawners', () => {
  const data = snapshot({ ...offline, technical: view });
  assert.equal(data.technical?.preview?.code, 'cobble_generator/south');
  assert.equal(data.technical?.spawners[0]?.witness, 'Atlas');
  assert.equal(snapshot(offline).technical, undefined);
  assert.equal(snapshot({ ...offline, technical: { ...view, preview: null } }).technical?.preview, null);
  const preview = view.preview;
  for (const wrong of [
    { ...preview, kind: 'cane_farm' },
    { ...preview, code: 'cobble_generator/south; stop' },
    { ...preview, blocks: [{ ...preview.blocks[0]!, x: 6 }] },
    { ...preview, blocks: [{ ...preview.blocks[0]!, state: 'chest[facing=north]' }] },
    { ...preview, file: '../escape.schem' },
    { ...preview, marks: [{ kind: 'Stand!', x: 0, y: 0, z: 0 }] },
  ]) assert.throws(() => snapshot({ ...offline, technical: { ...view, preview: wrong } }), /technical/);
});

test('spawner pins keep height, witness and dimension, including legacy Overworld sightings', () => {
  const old = view.spawners[0]!;
  const spawners = [old, { ...old, y: -10, mob: 'trial' },
    { ...old, y: -12, mob: 'unknown' }, { ...old, dimension: 'minecraft:the_nether' }];
  const parsed = snapshot({ ...offline, technical: { ...view, spawners } }).technical!.spawners;
  const pins = spawnerPins(parsed, offline.dimension);
  assert.deepEqual(pins.map(pin => pin.title), ['Skeleton spawner', 'Trial spawner', 'Monster spawner']);
  assert.equal(pins[0]!.label, 'Skeleton spawner at 24, -30, 24 · Seen by Atlas');
  assert.equal(new Set(pins.map(pin => pin.id)).size, 3);
  assert.equal(spawnerPins(parsed, 'minecraft:the_nether').length, 1);
  assert.deepEqual(spawnerPins(undefined, offline.dimension), []);
  assert.deepEqual(parsed.filter(farmAnchor), [parsed[0]]);
  for (const bad of [[{ ...old, dimension: 'not a dimension' }], Array(65).fill(old)])
    assert.throws(() => snapshot({ ...offline, technical: { ...view, spawners: bad } }), /technical/);
});

test('owner choices compose only canonical clamped codes', () => {
  assert.equal(technicalCode(defaultChoice('creeper_farm')), 'creeper_farm/7/2/24/south');
  assert.equal(technicalCode({ kind: 'creeper_farm', arm: 12, layers: 0, drop: 99, collect: 'east' }), 'creeper_farm/7/1/40/east');
  assert.equal(technicalCode(defaultChoice('spawner_xp')), 'spawner_xp/skeleton/south/11/latest');
  assert.equal(technicalCode({ kind: 'spawner_xp', mob: 'zombie', facing: 'west', fall: 2.5, spawner: [24, -30, 24] }),
    'spawner_xp/zombie/west/6/24,-30,24');
  assert.equal(technicalCode({ kind: 'cane_farm', length: 5, facing: 'north' }), 'cane_farm/5/north');
  assert.equal(technicalCode(defaultChoice('cobble_generator')), 'cobble_generator/south');
});

test('a technical preview renders in the shared project viewer', () => {
  const project = technicalProject(snapshot({ ...offline, technical: view }).technical!.preview!);
  assert.equal(project.status, 'preview ready');
  assert.equal(project.total, 4);
  const scene = projectScene(project);
  assert.ok(scene && scene.plan.blocks.some(b => b.state.startsWith('hopper[')));
});
