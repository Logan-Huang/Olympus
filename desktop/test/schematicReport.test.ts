import assert from 'node:assert/strict';
import test from 'node:test';
import { previewSignature, SchematicReport, snapshot } from '../src/data.ts';
import { feasibility, timeText } from '../src/schematicFeasibility.ts';

// The shape the server's SchematicPlan.Report record serialises to, as measured in the phase 93 smoke run.
const report = {
  name: 'mixed.schem', format: 'schem', width: 7, height: 6, length: 8, blocks: 248, targets: 243,
  buildable: 241, supplied: 2, unsupported: 0, impossible: 3, temporary: 0, entities: 0, blockEntities: 0, regions: 1,
  effortTicks: 22900, fingerprint: '0123456789abcdef',
  materials: [
    { item: 'lantern', count: 1, tier: 'supplied', source: 'supply' },
    { item: 'red_bed', count: 1, tier: 'supplied', source: 'supply' },
    { item: 'cobblestone', count: 77, tier: 'buildable', source: 'gather' },
    { item: 'oak_planks', count: 68, tier: 'buildable', source: 'craft' },
  ],
  skipped: [
    { block: 'bedrock', count: 1, tier: 'impossible', reason: 'creative or generated only' },
    { block: 'command_block', count: 1, tier: 'impossible', reason: 'creative or generated only' },
  ],
  notes: ['2 block entity records ignored: containers are placed empty and signs blank'],
};

test('schematic reports are bounded and internally consistent', () => {
  assert.ok(SchematicReport.safeParse(report).success);
  assert.ok(!SchematicReport.safeParse({ ...report, buildable: 240 }).success, 'counts must add up');
  assert.ok(!SchematicReport.safeParse({ ...report, targets: 300, buildable: 298 }).success, 'targets never exceed blocks');
  assert.ok(!SchematicReport.safeParse({ ...report, fingerprint: 'not-hex' }).success);
  assert.ok(!SchematicReport.safeParse({ ...report, format: 'exe' }).success);
  assert.ok(!SchematicReport.safeParse({ ...report, width: 513 }).success);
  assert.ok(!SchematicReport.safeParse({ ...report, materials: [{ item: 'Bad Item', count: 1, tier: 'supplied', source: 'x' }] }).success);
  assert.ok(!SchematicReport.safeParse({ ...report, skipped: [{ ...report.skipped[0]!, reason: 'a\u202eb' }] }).success);
});

test('time for one worker is told in words that fit its length', () => {
  assert.deepEqual([1, 59, 60, 749, 2879, 21_600].map(timeText), ['1 min', '59 min', '1 hour', '12 hours', '2 days', '15 days']);
});

test('feasibility lists supplies first and never invents counts', () => {
  const f = feasibility(SchematicReport.parse(report));
  assert.equal(f.tone, 'amber');
  assert.deepEqual(f.supply.map(m => m.item), ['lantern', 'red_bed']);
  assert.deepEqual(f.sourced.map(m => m.item), ['cobblestone', 'oak_planks']);
  assert.equal(f.skipped, 3);
  assert.equal(f.workerMinutes, 20);
  assert.match(f.verdict, /2 of 243/);
  const clean = feasibility(SchematicReport.parse({ ...report, buildable: 243, supplied: 0, impossible: 0, skipped: [],
    materials: report.materials.filter(m => m.tier === 'buildable') }));
  assert.equal(clean.tone, 'good');
  assert.match(clean.verdict, /all 243/);
  const empty = feasibility(SchematicReport.parse({ ...report, targets: 0, buildable: 0, supplied: 0, materials: [] }));
  assert.equal(empty.tone, 'danger');
});

test('a changed file under the same name needs a new approval', () => {
  const project = { name: 'mixed.schem', status: 'preview ready', workers: [], completed: 0, total: 243, materials: {},
    blocks: [], schematic: SchematicReport.parse(report) };
  const signature = previewSignature(project);
  assert.ok(signature);
  assert.notEqual(previewSignature({ ...project, schematic: { ...project.schematic, fingerprint: 'fedcba9876543210' } }), signature);
  assert.equal(previewSignature({ ...project, status: 'build' }), null);
});

test('the live snapshot carries the report on the project and rejects a malformed one', () => {
  const frame = {
    version: 1, timestamp: 100_000, worldId: '099f59aa-b213-3acf-a8b9-2b42de59e123', world: 'test', online: true,
    stopped: false, dimension: 'minecraft:overworld', day: 0, time: 0, tps: 20, mspt: 10, heapMiB: 100, maxHeapMiB: 1000,
    controller: 'ready', humans: [], agents: [], protectedAreas: [], terrain: [], events: [],
    project: { name: 'mixed.schem', status: 'preview ready', workers: [], completed: 0, total: 243,
      materials: { lantern: 1, cobblestone: 77 }, blocks: [], schematic: report },
  };
  assert.equal(snapshot(frame).project?.schematic?.impossible, 3);
  assert.equal(snapshot({ ...frame, project: { ...frame.project, schematic: null } }).project?.schematic, null);
  assert.throws(() => snapshot({ ...frame, project: { ...frame.project, schematic: { ...report, supplied: -1 } } }), /project/);
});
