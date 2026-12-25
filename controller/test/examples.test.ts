import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';
import { ActionSchema } from '../src/contracts.js';
import { gradeDrawing } from '../src/drawing-grade.js';
import { reviewDrawing, type Box, type Drawing, type ReviewedDrawing } from '../src/house-drawing.js';
import { doorways, drawingOrder, enclosed, planIssues, type MasterPlan } from '../src/masterplan.js';

type Example = { title: string; brief: string } & Omit<Drawing, 'type'>;
type City = { title: string; brief: string; plan: MasterPlan; drawings: Record<string, string[]> };
const folder = new URL('../../src/examples/', import.meta.url);
const read = (name: string) => JSON.parse(readFileSync(new URL(name, folder), 'utf8')) as unknown;
const single = readdirSync(folder).filter(name => name !== 'aurelia.json').sort();

function counted(r: ReviewedDrawing, blocks: number, items: string[]) {
  assert.deepEqual(r.issues, []);
  assert.equal(r.blocks, blocks);
  for (const item of items) assert.ok(r.bill[item], item);
  // Good work is left alone: at most one hint, and never a low mark.
  const grade = gradeDrawing(r);
  assert.ok(grade.score >= 88 && grade.hints.length <= 1, JSON.stringify(grade));
}

test('every example passes the wire contract and the drawing review as it stands', () => {
  assert.deepEqual(single, ['baths.json', 'cottage.json', 'keep.json', 'lighthouse.json', 'lodge.json', 'teahouse.json', 'villa.json']);
  const expected: Record<string, [number, string[]]> = {
    cottage: [622, ['spruce_stairs', 'cobblestone', 'glass_pane', 'white_bed', 'chest']],
    lodge: [3531, ['spruce_log', 'spruce_stairs', 'glass_pane', 'spruce_door', 'crafting_table']],
    lighthouse: [3874, ['white_concrete', 'spruce_slab', 'copper_door', 'glowstone']],
    villa: [3070, ['smooth_quartz', 'quartz_pillar', 'light_blue_stained_glass', 'waxed_cut_copper']],
    keep: [11052, ['nether_bricks', 'polished_blackstone_bricks', 'gold_block', 'soul_lantern']],
    baths: [5641, ['prismarine', 'dark_prismarine', 'sea_lantern', 'smooth_quartz']],
    teahouse: [3841, ['cherry_planks', 'cherry_leaves', 'cherry_log', 'pink_petals']],
  };
  for (const name of single) {
    const { title, brief, ...rest } = read(name) as Example;
    assert.ok(title && brief);
    const drawing: Drawing = { type: 'drawing', ...rest };
    assert.deepEqual(ActionSchema.parse(drawing), drawing, name);
    const [blocks, items] = expected[name.slice(0, -5)]!;
    counted(reviewDrawing(drawing, { limits: 'studio' }), blocks, items);
  }
});

test('the example city is a valid plan and every section keeps its agreed doorways', () => {
  const { plan, drawings } = read('aurelia.json') as City;
  assert.deepEqual(ActionSchema.parse(plan), plan);
  assert.deepEqual(planIssues(plan), []);
  assert.equal(plan.sections.length, 14);
  assert.deepEqual(Object.keys(drawings).sort(), plan.sections.map(s => s.id).sort());
  let blocks = 0;
  const bill: Record<string, number> = {};
  for (const section of drawingOrder(plan)) {
    const drawing: Drawing = { type: 'drawing', width: section.width, depth: section.depth, strokes: drawings[section.id]! };
    assert.deepEqual(ActionSchema.parse(drawing), drawing, section.id);
    const doors = doorways(plan, section.id);
    assert.ok(doors.length, section.id);
    const r = reviewDrawing(drawing, {
      limits: 'section', open: !enclosed(section.kind), doorways: doors.map((d): Box => [d.x, d.y, d.z, d.X, d.Y, d.Z]),
    });
    assert.deepEqual(r.issues, [], section.id);
    assert.ok(r.height <= section.height, section.id);
    const grade = gradeDrawing(r, { open: !enclosed(section.kind), joined: true });
    assert.ok(grade.score >= 85 && grade.hints.length <= 1, section.id + ' ' + JSON.stringify(grade));
    blocks += r.blocks;
    for (const [item, count] of Object.entries(r.bill)) bill[item] = (bill[item] ?? 0) + count;
  }
  assert.equal(blocks, 56375);
  for (const item of ['quartz_bricks', 'waxed_oxidized_cut_copper', 'gold_block', 'end_stone_bricks', 'purpur_block', 'nether_bricks', 'prismarine'])
    assert.ok(bill[item], item);
});
