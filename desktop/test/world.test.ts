import assert from 'node:assert/strict';
import { test } from 'node:test';
import { activeProject, BlueprintFile, matchingMemory, previewSignature, ShelterSchema, snapshot, Woods } from '../src/data.ts';

const member = '030a57f3-e588-329f-b735-798aacfb8ff1';
const helper = 'd8607d60-e8c9-3c92-b8cb-81f11076a976';
const worldId = '099f59aa-b213-3acf-a8b9-2b42de59e123';
const timestamp = 100_000;
const frame = snapshot({
  version: 1, timestamp, worldId, world: 'test', online: true, stopped: false, dimension: 'minecraft:overworld',
  day: 0, time: 0, tps: 20, mspt: 10, heapMiB: 100, maxHeapMiB: 1000, controller: 'ready', humans: [], agents: [],
  protectedAreas: [], terrain: [], events: [],
});
const bio = {
  specialty: 'construction', traits: ['decisive'], goals: ['Build shelter'], mood: 'steady',
  skills: [{ skill: 'construction', attempts: 2, successes: 1 }],
  teammates: [{ teammate: helper, attempts: 2, successes: 1, trust: 0.5 }],
  recent: [{ timestamp, skill: 'construction', status: 'succeeded', detail: 'Base completed' }],
};
const memory = { version: 1, timestamp, worldId, agents: { [member]: bio }, queue: { active: 1, waiting: 0, attempts: 1 },
  providers: { local: { requests: 1, inputTokens: 192, outputTokens: 12, lastElapsedMs: 150 } } };

test('a biography requires fresh server and controller data from the same world', () => {
  assert.deepEqual(matchingMemory(memory, frame, timestamp)?.agents[member], bio);
  assert.equal(matchingMemory(memory, frame, timestamp + 10_000)?.providers?.local?.requests, 1);
  assert.equal(matchingMemory(memory, frame, timestamp + 10_001), null);
  assert.equal(matchingMemory(memory, frame, timestamp - 1), null);
  assert.equal(matchingMemory(memory, { ...frame, worldId: helper }, timestamp), null);
  assert.equal(matchingMemory(memory, { ...frame, worldId: undefined }, timestamp), null);
  assert.equal(matchingMemory(memory, { ...frame, online: false }, timestamp), null);
  assert.equal(matchingMemory(memory, { ...frame, timestamp: 0 }, timestamp), null);
});

test('invalid controller data fails independently of world telemetry', () => {
  for (const invalid of [null, { ...memory, version: 2 }, { ...memory, queue: { active: -1, waiting: 0 } },
    { ...memory, providers: { test: { requests: -1 } } }]) {
    assert.equal(matchingMemory(invalid, frame, timestamp), null);
  }
  for (const fields of [{ mood: 'unrecognized' }, { teammates: [{ ...bio.teammates[0], trust: 1.2 }] },
    { skills: [{ skill: 'test', successes: 2, attempts: 1 }] }, { recent: Array(6).fill(bio.recent[0]) }]) {
    assert.equal(matchingMemory({ ...memory, agents: { [member]: { ...bio, ...fields } } }, frame, timestamp), null);
  }
  assert.equal(snapshot(frame).online, true);
});

test('storage records are bounded per dimension, position and observed item counts', () => {
  const chest = { x: 2, y: -60, z: 4, dimension: frame.dimension, observedAt: timestamp, items: { torch: 2 } };
  assert.deepEqual(snapshot({ ...frame, storage: [chest] }).storage?.[0], chest);
  assert.equal(snapshot({ ...frame, storage: [chest, { ...chest, dimension: 'minecraft:the_nether' }] }).storage?.length, 2);
  for (const storage of [[chest, chest], [{ ...chest, x: .5 }], [{ ...chest, observedAt: -1 }],
    [{ ...chest, items: { stone: -1 } }], Array.from({ length: 129 }, (_, x) => ({ ...chest, x }))]) {
    assert.throws(() => snapshot({ ...frame, storage }));
  }
});

test('previews accept only supported filenames and shelter design arguments', () => {
  for (const file of ['test.nbt', 'My_shelter-4.schem', 'x.json', 'x.litematic']) {
    assert.equal(BlueprintFile.parse(file), file);
  }
  for (const file of ['../x.json', 'CON.nbt', 'lpt1.schem', 'house.schem\nstop', '.json', 'file.jar', 'file.schem.exe',
    'x'.repeat(49) + '.nbt', '_hidden.litematic']) {
    assert.throws(() => BlueprintFile.parse(file));
  }
  const design = { width: 3, depth: 4, turns: 2, wood: 'oak' };
  for (const wood of Woods.options) assert.equal(ShelterSchema.parse({ ...design, wood }).wood, wood);
  for (const change of [{ depth: 3 }, { width: 17 }, { depth: 2 }, { turns: 4 }, { wood: 'unknown' }]) {
    assert.throws(() => ShelterSchema.parse({ ...design, ...change }));
  }
});

test('a build approval cannot carry across changed names, geometries, or phases', () => {
  const project = { name: 'test.schem', status: 'preview ready', workers: [], completed: 0, total: 1,
    materials: { oak_planks: 1 }, blocks: [{ x: 0, y: 1, z: 2, item: 'oak_planks', role: 'wall' }] };
  const signature = previewSignature(project);
  assert.ok(signature);
  assert.notEqual(previewSignature({ ...project, name: 'other.schem' }), signature);
  assert.notEqual(previewSignature({ ...project, blocks: [] }), signature);
  for (const status of ['survey', 'supply', 'build']) {
    assert.equal(activeProject({ ...project, status }), true);
    assert.equal(previewSignature({ ...project, status }), null);
  }
  assert.equal(activeProject(project), false);
  assert.equal(previewSignature({ ...project, status: 'preview only, unsupported work layout' }), null);
});
