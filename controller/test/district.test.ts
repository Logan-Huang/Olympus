import assert from 'node:assert/strict';
import { test } from 'node:test';
import { ArchitectureCommand, District, ProposalSchema } from '../src/contracts.js';
import { districtContext } from '../src/district.js';
import { parsePlan, prompt, type ReasoningInput } from '../src/reasoning.js';

const point = { east: -96, south: -96, up: -32 };
const surroundings = Array<string>(13).fill('0WLT?1234az9h');
const segment = { kind: 'bridge', ...point, endEast: -96, endSouth: -96, group: 0, effort: 4096 } as const;
const survey: District = {
  stage: 'middle', wood: 'mangrove', boards: 4096, stone: 4096, focus: 'bridge', surroundings,
  homes: [point], candidates: [segment, { ...segment, endSouth: -90 }, { ...segment, group: 22, kind: 'lamps' }],
};
const input: ReasoningInput = { task: 'architecture', context: '{}', memories: [], district: survey };
const chosen = { type: 'design', width: 7, depth: 7, turns: -1, style: 'tidewest', wood: 'mangrove', district: [0, 22] };

test('a complete local district including all offered segments fits the existing plan input limit', () => {
  const d = District.parse({ ...survey, homes: Array(32).fill(point),
    candidates: Array.from({ length: 64 }, (_, i) => ({ ...segment, group: i % 32 })) });
  const remote = districtContext(d);
  assert.ok(Buffer.byteLength(remote) <= 4096);
  const data = JSON.parse(remote);
  assert.equal(data.candidates.length, 64);
  assert.equal(data.homes.length, 32);
  assert.deepEqual(data.homes[0], [-96, -32, -96]);
  assert.deepEqual(data.candidates[31], [31, 'bridge', -96, -32, -96, -96, -96, 4096]);
  assert.deepEqual(data.surroundings, surroundings);
  const order = Array.from({ length: 12 }, (_, i) => i);
  assert.deepEqual(parsePlan({ ...input, district: d }, { action: { ...chosen, district: order } }).type, 'design');
  assert.throws(() => parsePlan({ ...input, district: d }, { action: { ...chosen, district: [...order, 12] } }));
});

test('survey packets reject absolute positions, names, bad counts, arbitrary terrain and unknown work', () => {
  for (const invalid of [{ x: 0 }, { instruction: 'move here' }, { homes: [{ ...point, owner: 'Visitor' }] },
    { candidates: [] }, { candidates: Array(65).fill(segment) }, { homes: Array(33).fill(point) },
    { stone: -1 }, { boards: 4097 }, { wood: 'quartz' }, { stage: 'dawn' }, { focus: 'castle' },
    { surroundings: surroundings.slice(1) }, { surroundings: Array(13).fill('X'.repeat(13)) }]) {
    assert.equal(District.safeParse({ ...survey, ...invalid }).success, false);
  }
  for (const illegal of [{ up: -33 }, { up: 33 }, { east: -97 }, { south: 97 }, { endEast: 97 }, { endSouth: -97 },
    { group: 32 }, { group: -1 }, { group: .1 }, { effort: -1 }, { effort: 4097 }, { kind: 'house' }, { y: 0 }]) {
    assert.equal(District.safeParse({ ...survey, candidates: [segment, { ...segment, ...illegal }] }).success, false);
  }
});

test('district review uses group IDs, including a mandatory route, and cannot become a normal build', () => {
  const system = prompt(input).system;
  assert.match(system, /\[group,kind,east,up,south,endEast,endSouth,effort\]/u);
  assert.match(system, /"uniqueItems":true/u);
  assert.match(system, /"contains":\{"const":0\}/u);
  assert.deepEqual(parsePlan(input, { action: chosen }), chosen);
  for (const invalid of [{ district: [] }, { district: [0, 0] }, { district: [0, 1] }, { district: [22] },
    { district: ['0'] }, { district: [0.1] }, { district: undefined }, { plot: 0 }, { roof: 'cobblestone' },
    { studio: { facade: 'clock', skyline: 'grand', garden: 'rose' } }, { turns: 0 }, { width: 15 },
    { finish: { panel: 'mixed', tile: 'mixed' } }, { style: 'medieval' }, { wood: 'oak' }, { command: 'build' }]) {
    assert.throws(() => parsePlan(input, { action: { ...chosen, ...invalid } }), /invalid_response/u);
  }
  for (const focus of ['town', 'detail', 'path', 'wall', 'bridge'] as const) {
    const candidates = survey.candidates.slice(2);
    const d = District.safeParse({ ...survey, candidates, focus });
    if (focus === 'town' || focus === 'detail') {
      assert.ok(d.success);
      assert.equal(parsePlan({ ...input, district: d.data }, { action: { ...chosen, district: [22] } }).type, 'design');
    } else {
      assert.equal(d.success, false);
      assert.throws(() => parsePlan({ ...input, district: { ...survey, focus } },
        { action: { ...chosen, district: [22] } }));
    }
  }
  const standalone: ReasoningInput = { task: 'architecture', context: '{}', memories: [] };
  for (const task of ['architecture', 'command', 'situation', 'dialogue'] as const)
    assert.throws(() => parsePlan({ ...standalone, task }, { action: chosen }));
  const id = '00000000-0000-4000-8000-000000000001';
  const ref = { requestId: id, agentId: id, worldId: id };
  assert.ok(ProposalSchema.safeParse({ ...ref, action: chosen, source: 'chatgpt' }).success);
  for (const source of ['api', 'ollama', 'fallback', 'deterministic'])
    assert.equal(ProposalSchema.safeParse({ ...ref, action: chosen, source }).success, false);
  const command = { requestId: id, ownerId: id, instruction: 'Review surveyed district', district: survey,
    observation: { agentId: id, worldId: id, alias: 'Atlas', health: 20, food: 20, allowedActions: ['design', 'wait'] } };
  assert.ok(ArchitectureCommand.safeParse(command).success);
  assert.equal(ArchitectureCommand.safeParse({ ...command, palette: { woods: [], tiles: [], panels: [] } }).success, false);
});
