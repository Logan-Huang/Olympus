import assert from 'node:assert/strict';
import test from 'node:test';
import { gradeDrawing, type Part } from '../src/drawing-grade.js';
import { reviewDrawing } from '../src/house-drawing.js';

const judge = (strokes: string[], options: { open?: boolean } = {}) => {
  const review = reviewDrawing({ type: 'drawing', width: 17, depth: 15, strokes }, { limits: options.open ? 'section' : 'studio', ...options });
  assert.deepEqual(review.issues, []);
  return gradeDrawing(review, options);
};
const named = (strokes: string[]) => judge(strokes).hints.map(h => h.part);

// One simple good house, taken apart piece by piece below.
const foot = ['cobblestone 3 0 3 13 0 10', 'spruce_planks 4 0 4 12 0 9', 'stone_bricks 7 0 11 9 0 12'];
const walls = ['walls oak_planks 3 1 3 13 4 10', 'walls cobblestone 3 1 3 13 1 10'];
const posts = ['oak_log 3 1 3 3 4 3', 'repeat 1 10 0 0', 'repeat 1 0 0 7', 'oak_log 6 1 11 6 3 11', 'repeat 1 4 0 0', 'oak_planks 6 4 11 10 4 12', 'oak_log 6 1 12 6 3 12', 'repeat 1 4 0 0'];
const panes = ['glass_pane 5 2 3 6 3 3', 'repeat 1 5 0 0', 'glass_pane 4 2 10 5 3 10', 'repeat 1 7 0 0', 'glass_pane 3 2 5 3 3 6', 'repeat 1 10 0 0'];
const roof = ['gable x o1 spruce_stairs spruce_slab 3 5 3 13 9 10'];
const door = ['clear 8 1 10 8 2 10', 'oak_door 8 1 10 8 1 10'];
const things = ['white_bed 4 1 4 4 1 4', 'chest 11 1 4 12 1 4', 'crafting_table 4 1 9 4 1 9', 'furnace 12 1 9 12 1 9', 'bookshelf 8 1 4 9 2 4'];
const lights = ['wall_torch 4 3 7 4 3 7', 'wall_torch 12 3 7 12 3 7', 'lantern 8 3 12 8 3 12'];
const good = [...foot, ...walls, ...posts, ...panes, ...roof, ...door, ...things, ...lights];

test('a simple good house gets a high mark and no hint', () => {
  const grade = judge(good);
  assert.ok(grade.score >= 85, JSON.stringify(grade));
  assert.deepEqual(grade.hints, []);
});

test('each missing piece is named', () => {
  const cases: [Part, string[]][] = [
    ['windows', good.filter(s => !panes.includes(s))],
    ['light', good.filter(s => !lights.includes(s))],
    ['rooms', good.filter(s => !things.includes(s))],
    ['access', good.map(s => s.startsWith('oak_door') ? 'clear 8 1 10 8 2 10' : s)],
    ['materials', good.map(s => s.replace(/^(walls )?(?:cobblestone|oak_planks|oak_log|stone_bricks) /, '$1spruce_planks '))],
    ['roof', [...foot, ...walls, ...panes, ...door, ...things, 'oak_planks 3 5 3 13 5 10', 'torch 5 1 7 5 1 7', 'torch 11 1 7 11 1 7']],
  ];
  for (const [part, strokes] of cases) {
    const without = named(strokes);
    assert.ok(without.includes(part), part + ': ' + without.join(' '));
    assert.ok(judge(strokes).score < judge(good).score, part);
  }
});

test('a bare box is told everything, the worst first, and still gets no refusal', () => {
  const grade = judge(['cobblestone 1 0 1 9 0 9', 'walls cobblestone 1 1 1 9 4 9', 'cobblestone 1 5 1 9 5 9', 'clear 5 1 9 5 2 9']);
  assert.ok(grade.score < 35, JSON.stringify(grade));
  assert.equal(grade.hints.length, 6);
  assert.deepEqual(grade.hints.slice(0, 3).map(h => h.part).sort(), ['materials', 'relief', 'windows']);
  for (const { text } of grade.hints) assert.ok(text.length <= 160 && /^[\x20-\x7e]+$/.test(text), text);
});

test('a plain modern house passes with a fair mark', () => {
  const grade = judge(['smooth_quartz 1 0 1 13 0 11', 'walls smooth_quartz 1 1 1 13 4 11', 'smooth_quartz 1 5 1 13 5 11', 'walls smooth_quartz 1 6 1 13 6 11',
    'glass 3 1 11 11 3 11', 'glass 13 1 3 13 3 9', 'clear 2 1 11 2 2 11', 'oak_door 2 1 11 2 1 11', 'sea_lantern 7 5 6 7 5 6', 'white_bed 2 1 2 2 1 2', 'chest 4 1 2 6 1 2',
    'crafting_table 8 1 2 8 1 2', 'bookshelf 10 1 2 12 2 2']);
  assert.ok(grade.score >= 55, JSON.stringify(grade));
  assert.ok(!grade.hints.some(h => ['roof', 'windows', 'rooms', 'light', 'access'].includes(h.part)), JSON.stringify(grade.hints));
});

test('a bare stretch of wall is found with its side and size', () => {
  const plain = ['stone_bricks 1 0 1 15 0 5', 'stone_bricks 1 1 2 15 8 4', 'glass 1 1 3 1 8 3', 'stone_bricks 4 1 1 4 8 1', 'stone_bricks 4 1 5 4 8 5'];
  assert.match(judge(plain, { open: true }).hints.map(h => h.text).join('\n'), /bare stretch of stone bricks 11 wide and 8 high on the (?:north|south) side/);
});

test('gardens and roads are not asked for rooms, doors, windows or roofs', () => {
  const garden = ['gravel 1 0 1 15 0 2', 'stone_bricks 1 0 3 15 0 3', 'walls oak_leaves 2 1 5 8 1 9', 'cobblestone_wall 4 1 1 4 1 1', 'lantern 4 2 1 4 2 1'];
  const grade = judge(garden, { open: true });
  assert.deepEqual(Object.keys(grade.parts).sort(), ['light', 'materials', 'relief']);
});

test('the largest drawing is graded within its bound', () => {
  const review = reviewDrawing({ type: 'drawing', width: 128, depth: 128, strokes: ['walls stone 0 0 0 127 95 127', 'stone 0 0 0 127 0 127', 'repeat 7 0 12 0', 'clear 60 1 127 62 3 127', 'glass 5 3 0 90 9 0'] }, { limits: 'studio' });
  assert.deepEqual(review.issues, []);
  const start = performance.now();
  const grade = gradeDrawing(review);
  assert.ok(performance.now() - start < 8000);
  assert.ok(grade.score < 50 && grade.hints.length, JSON.stringify(grade));
});

test('a refused drawing has no mark', () => {
  assert.deepEqual(gradeDrawing(reviewDrawing({ type: 'drawing', width: 17, depth: 15, strokes: ['nothing'] }, { limits: 'studio' })), { score: 0, parts: {}, hints: [] });
});
