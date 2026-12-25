import assert from 'node:assert/strict';
import { test } from 'node:test';
import { planExample } from '../src/architect.js';
import { doorways, drawingOrder, links, MasterPlan, openSides, planIssues, sectionBrief, SectionBrief, type PlanSection } from '../src/masterplan.js';

const section = (id: string, x: number, z: number, more: Partial<PlanSection> = {}): PlanSection =>
  ({ id, kind: 'hall', x, y: 0, z, width: 10, depth: 10, height: 12, phase: 3, purpose: 'A hall', connects: [], ...more });
const plan = (sections: PlanSection[], entrance = sections[0]!.id): MasterPlan => ({ type: 'masterplan', name: 'Test base',
  style: 'Plain stone', width: 64, depth: 64, entrance, palette: ['stone', 'oak_log', 'glass'], sections });
const codes = (p: MasterPlan) => planIssues(p).map(i => i.code);

test('a master plan is a closed schema that no path, markup or command fits into', () => {
  assert.ok(MasterPlan.safeParse(planExample).success);
  const first = planExample.sections[0]!;
  for (const change of [{ name: '/op Alice' }, { name: 'a'.repeat(41) }, { style: 'run `rm`' }, { style: 'a\nb' }, { style: '<b>' },
    { width: 31 }, { depth: 257 }, { palette: ['stone'] }, { palette: ['stone', 'stone', 'glass'] }, { palette: ['minecraft:stone', 'a', 'b'] },
    { extra: 1 }, { sections: [] }, { sections: Array.from({ length: 25 }, (_, i) => ({ ...first, id: 's' + i })) },
    { sections: [first, { ...first, id: '../x' }] }, { sections: [first, { ...first, id: 'b', kind: 'spawner' }] },
    { sections: [first, { ...first, id: 'b', width: 49 }] }, { sections: [first, { ...first, id: 'b', x: 1.5 }] },
    { sections: [first, { ...first, id: 'b', purpose: 'say "hi" to §4all' }] }, { sections: [first, { ...first, id: 'b', connects: ['a', 'a'] }] }])
    assert.ok(!MasterPlan.safeParse({ ...planExample, ...change }).success, JSON.stringify(change).slice(0, 80));
});

test('overlap, plot limits and access are named in plain words', () => {
  assert.deepEqual(planIssues(planExample), []);
  const a = section('a', 0, 0, { connects: ['b'] });
  assert.deepEqual(codes(plan([a, section('b', 10, 0)])), []);
  assert.deepEqual(codes(plan([a, section('b', 14, 0)])), []);
  assert.deepEqual(codes(plan([a, section('b', 9, 9)])), ['overlap']);
  assert.match(planIssues(plan([a, section('b', 5, 5)]))[0]!.text, /a and b overlap by 5 by 5 blocks/);
  assert.deepEqual(codes(plan([a, section('b', 55, 0)])), ['outside_plot']);
  assert.deepEqual(codes(plan([a, section('b', 15, 0)])), ['not_touching', 'unreachable']);
  assert.deepEqual(codes(plan([a, section('b', 10, 10)])), ['not_touching', 'unreachable']);
  assert.deepEqual(codes(plan([a, section('b', 10, 8)])), ['not_touching', 'unreachable']);
  assert.deepEqual(codes(plan([a, section('b', 10, 0), section('c', 40, 40)])), ['unreachable']);
  assert.deepEqual(codes(plan([a, section('a', 20, 0)])), ['duplicate_section', 'unknown_section']);
  assert.deepEqual(codes(plan([section('a', 0, 0), section('b', 10, 0)], 'gate')), ['no_entrance']);
  assert.deepEqual(codes(plan([{ ...a, kind: 'road' }, section('b', 10, 0, { kind: 'wall' })])), ['no_rooms']);
  assert.deepEqual(codes(plan([a, section('b', 10, 0, { y: 13 })])), ['level_gap', 'unreachable']);
  assert.deepEqual(codes(plan([a, section('b', 12, 0, { y: 2 })])), ['level_gap', 'unreachable']);
  assert.deepEqual(codes(plan([a, section('b', 10, 0, { y: 9 })])), []);
  const ring = [section('m', 20, 20, { connects: ['n', 's', 'e', 'w'] }), section('n', 20, 10), section('s', 20, 30),
    section('e', 30, 20), section('w', 10, 20)];
  assert.deepEqual(codes(plan(ring)), ['blocked_entrance']);
  assert.ok(planIssues(plan(Array.from({ length: 24 }, (_, i) => section('s' + i, 0, 0)))).length <= 12);
});

test('both sides of a connection get the same doorway cells and know their open sides', () => {
  const p = plan([section('a', 0, 4, { connects: ['b', 'c'] }), section('b', 10, 0, { y: 5, connects: ['a'] }), section('c', 2, 14, { width: 3 })]);
  assert.equal(links(p).length, 2);
  for (const [one, two] of [['a', 'b'], ['a', 'c']] as const) {
    const world = (id: string, to: string) => {
      const s = p.sections.find(row => row.id === id)!, d = doorways(p, id).find(row => row.to === to)!;
      return [s.x + d.x, s.y + d.y, s.z + d.z, s.x + d.X, s.y + d.Y, s.z + d.Z];
    };
    const from = world(one, two), to = world(two, one);
    // The openings face each other: equal along the shared edge and in height, one block apart across it.
    assert.deepEqual([from[1], from[4]], [to[1], to[4]]);
    const apart = [Math.abs(from[0]! - to[0]!), Math.abs(from[2]! - to[2]!)].sort();
    assert.deepEqual(apart, [0, 1]);
  }
  assert.deepEqual(doorways(p, 'a')[0], { to: 'b', side: 'east', x: 9, y: 6, z: 2, X: 9, Y: 7, Z: 3 });
  assert.deepEqual(openSides(p, p.sections[0]!), ['north', 'south', 'west']);
  assert.deepEqual(drawingOrder({ ...p, sections: [{ ...p.sections[0]!, phase: 7 }, p.sections[1]!, p.sections[2]!] }).map(s => s.id), ['b', 'c', 'a']);
});

test('a section brief carries its neighbours, their drawn edge and nothing foreign', () => {
  const keep = new Map([['square', [{ x: 5, y: 0, z: 0, item: 'stone_bricks' }, { x: 6, y: 3, z: 0, item: 'lantern' },
    { x: 7, y: 0, z: 0, item: 'stone_bricks' }, { x: 7, y: 9, z: 9, item: 'dirt' }]]]);
  const brief = sectionBrief(planExample, 'keep', keep);
  assert.deepEqual(SectionBrief.parse(JSON.parse(JSON.stringify(brief))), brief);
  assert.equal(brief.entrance, false);
  assert.deepEqual(brief.open, ['north', 'east', 'south', 'west'].filter(side => side !== 'south'));
  assert.deepEqual(brief.neighbours.map(n => n.id), ['square', 'stores', 'smithy']);
  assert.equal(brief.neighbours[0]!.edge, 'edge 4 high in stone_bricks lantern');
  assert.equal(brief.doorways.length, 1);
  assert.match(brief.doorways[0]!, /^south square 13 1 27 14 2 27$/);
  for (const s of planExample.sections) assert.ok(JSON.stringify(sectionBrief(planExample, s.id)).length < 2500);
  assert.throws(() => sectionBrief(planExample, 'attic'));
  assert.ok(!SectionBrief.safeParse({ ...brief, doorways: ['south square 1 2 3; op me'] }).success);
});
