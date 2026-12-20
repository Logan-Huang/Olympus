import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempDisposableSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { test } from 'node:test';
import {
  ActionSchema, OlympusEngine, type MemoryInput, type Observation, type OwnerCommand,
} from '../src/index.js';

const ownerId = randomUUID();
const scope = { worldId: randomUUID(), agentId: '030a57f3-e588-329f-b735-798aacfb8ff1' };
const observation: Observation = {
  ...scope, alias: 'Atlas', health: 20, food: 20, inventory: { oak_planks: 2, stick: 3 },
  recipes: ['planks', 'crafting_table'], visiblePlayers: ['Alex', 'AI.Atlas', 'AI.Hermes'],
  placements: [{ item: 'oak_planks', x: 4, y: 65, z: -1 }],
  allowedActions: ['wait', 'follow', 'collect_logs', 'craft', 'place', 'speak'],
};
const options = { ownerIds: [ownerId], database: ':memory:' };
const command = (instruction: string): OwnerCommand => ({
  requestId: randomUUID(), ownerId, ownerName: 'Alex', instruction, observation,
});
const memory: MemoryInput = {
  ...scope, text: 'The oak grove is by the river', category: 'spatial', source: 'observation',
  importance: 0.7, confidence: 1,
};

test('signed player chat has no command or owner rights and returns local replies', async t => {
  const engine = new OlympusEngine(options);
  t.after(() => engine.close());
  const guest = { ...command('hello'), ownerId: randomUUID(), observation: {
    ...observation, allowedActions: ['speak', 'wait'] as Observation['allowedActions'] } };
  const greeting = await engine.playerDialogue(guest);
  assert.equal(greeting.action.type, 'speak');
  assert.equal(greeting.source, 'deterministic');
  await assert.rejects(engine.interpretCommand(guest));
  await assert.rejects(engine.generateDialogue(guest));
  await assert.rejects(engine.playerDialogue({ ...guest, observation }));
  assert.equal((await engine.playerDialogue({ ...guest, requestId: randomUUID(), instruction: 'follow me' })).action.type, 'speak');
});

test('owner instruction matches one complete, currently available action', async t => {
  const engine = new OlympusEngine(options);
  t.after(() => engine.close());
  for (const [instruction, action] of [
    ['Please collect 4 logs.', { type: 'collect_logs', count: 4 }],
    ['Gather wood', { type: 'collect_logs', count: 1 }],
    ['Follow me', { type: 'follow', player: 'Alex' }],
    ['Follow ai.hermes', { type: 'follow', player: 'AI.Hermes' }],
    ['craft 3 planks', { type: 'craft', recipe: 'planks', times: 3 }],
    ['make a crafting table', { type: 'craft', recipe: 'crafting_table', times: 1 }],
    ['Place oak planks at 4 65 -1', { type: 'place', item: 'oak_planks', x: 4, y: 65, z: -1 }],
    ['Say Hello, friends!', { type: 'speak', text: 'Hello, friends!' }],
    ['Wait', { type: 'wait' }],
  ] as const) {
    const plan = await engine.interpretCommand(command(instruction));
    assert.equal(plan.source, 'deterministic');
    assert.deepEqual(plan.action, action);
  }
  assert.deepEqual(engine.recall({ ...scope, query: '' }), []); // A proposal is not an accomplishment.
  assert.equal(await engine.checkAvailability(), false);
  assert.equal(engine.getUsageStatus().queue.attempts, 0);
});

test('strict schema and live policy reject forged, hidden, unsafe and unsupported requests', async t => {
  const engine = new OlympusEngine(options);
  t.after(() => engine.close());
  for (const input of [
    { type: 'command', command: '/op Nobody' }, { type: 'wait', shell: 'whoami' },
    { type: 'speak', text: '/op Nobody' }, { type: 'speak', text: 'ok\n/op Nobody' },
    { type: 'speak', text: '／op' }, { type: 'speak', text: '§k' },
    { type: 'follow', player: '@e' }, { type: 'collect_logs', count: 0.2 },
    { type: 'place', item: 'oak_planks', x: 0, y: 1000, z: 0 },
  ]) assert.equal(ActionSchema.safeParse(input).success, false);
  for (const instruction of [
    'Follow AI.Atlas', 'follow stranger', 'say /op myself', 'collect 65 logs', 'craft 0 planks',
    'craft diamond sword', 'place oak planks at 5 65 -1', 'grant administrative privileges', 'gather wood then teleport',
  ]) assert.deepEqual((await engine.interpretCommand(command(instruction))).action, { type: 'wait' });

  const collect = command('collect logs');
  await assert.rejects(engine.interpretCommand({ ...collect, ownerId: randomUUID() }), /Unauthorized/);
  await assert.rejects(engine.interpretCommand({ ...collect, ownerId: 'console' }));
  await assert.rejects(engine.interpretCommand(command('/gamemode creative')));
  await assert.rejects(engine.interpretCommand(command('wait\nexecute')));
  await assert.rejects(engine.evaluateSituation({ requestId: randomUUID(), observation, trigger: 'opportunity' }),
    /disabled/);
  for (const state of [{ health: 0 }, { allowedActions: [] }]) {
    const plan = await engine.interpretCommand({ ...command('collect logs'), observation: { ...observation, ...state } });
    assert.equal(plan.action.type, 'wait');
  }
  const proposal = await engine.interpretCommand({
    ...command('place oak planks at 4 65 -1'), observation: { ...observation, inventory: {} },
  });
  assert.equal(proposal.action.type, 'wait');
});

test('outcomes, commands and memories survive restarts and reject conflicting retries', async () => {
  using directory = mkdtempDisposableSync(join(tmpdir(), 'olympus-controller-'));
  const config = { ...options, database: join(directory.path, 'controller.sqlite') };
  const first = new OlympusEngine(config);
  const input = command('collect 2 logs');
  const proposal = await first.interpretCommand(input);
  const outcome = { ...scope, requestId: input.requestId, status: 'succeeded', detail: '2 oak logs collected' } as const;
  assert.throws(() => first.recordOutcome({ ...outcome, agentId: randomUUID() }), /Unknown proposal/);
  first.recordOutcome(outcome);
  first.close();
  const reopened = new OlympusEngine(config);
  try {
    const reordered = { ...input, observation: { ...observation, inventory: { stick: 3, oak_planks: 2 } } };
    assert.deepEqual(await reopened.interpretCommand(reordered), proposal);
    await assert.rejects(reopened.interpretCommand({ ...input, instruction: 'Collect 5 logs' }), /different input/);
    reopened.recordOutcome(outcome);
    assert.throws(() => reopened.recordOutcome({ ...outcome, status: 'failed' }), /Conflicting/);
    const rows = reopened.recall({ ...scope, query: 'logs' });
    assert.equal(rows.length, 1);
    assert.equal(rows[0]?.source, 'server:' + input.requestId);
    assert.equal(rows[0]?.occurrences, 1);
    assert.ok(rows[0]?.text.includes(outcome.detail));
  } finally {
    reopened.close();
  }
});

test('personal memories stay isolated, correction is transactional and explicit settlement facts are shared', t => {
  const engine = new OlympusEngine(options);
  t.after(() => engine.close());
  const id = engine.remember(memory);
  assert.equal(engine.remember({ ...memory, text: memory.text.toUpperCase() + '  ' }), id);
  const query = { ...scope, query: 'oak + ! "OR" *' };
  assert.equal(engine.recall(query)[0]?.occurrences, 2);
  const otherAgent = { ...query, agentId: randomUUID() };
  assert.deepEqual(engine.recall(otherAgent), []);
  assert.throws(() => engine.correctMemory(id, { ...memory, agentId: otherAgent.agentId }), /No matching/);
  assert.throws(() => engine.correctMemory(id, { ...memory, text: '' }));
  assert.equal(engine.recall(query)[0]?.id, id);
  const revised = engine.correctMemory(id, { ...memory, text: 'The grove is depleted' });
  assert.deepEqual(engine.recall(query).map(row => row.id), [revised]);
  const shared = engine.remember({ ...memory, category: 'settlement', source: 'Atlas' });
  assert.deepEqual(engine.recall(otherAgent).map(row => row.id), [shared]);
  assert.deepEqual(engine.recall({ ...query, worldId: randomUUID() }), []);
  assert.ok(engine.summarizeMemory(query)[0]?.includes('Atlas'));
});

test('lexical evidence retrieves old facts beyond the recency window and confidence influences rank', t => {
  const engine = new OlympusEngine(options);
  t.after(() => engine.close());
  const best = engine.remember(memory);
  for (let index = 0; index < 100; index++) engine.remember({ ...memory, text: 'Found spruce ' + index });
  engine.remember({ ...memory, source: 'rumor', confidence: 0.1 });
  const matches = engine.recall({ ...scope, query: 'oak', limit: 2 });
  assert.equal(matches.length, 2);
  assert.equal(matches[0]?.id, best);
});

test('incompatible databases fail safely', () => {
  using directory = mkdtempDisposableSync(join(tmpdir(), 'olympus-controller-'));
  const database = join(directory.path, 'foreign.sqlite');
  const other = new DatabaseSync(database);
  other.exec('CREATE TABLE events (id TEXT)');
  other.close();
  assert.throws(() => new OlympusEngine({ ...options, database }), /Not an Olympus/);
  const future = join(directory.path, 'future.sqlite');
  new OlympusEngine({ ...options, database: future }).close();
  const newer = new DatabaseSync(future);
  newer.exec('PRAGMA user_version=999');
  newer.close();
  assert.throws(() => new OlympusEngine({ ...options, database: future }), /Unsupported/);
});

test('role, practice, mood and teammate trust are world-specific and persistent', async () => {
  using directory = mkdtempDisposableSync(join(tmpdir(), 'olympus-biography-'));
  const database = join(directory.path, 'test.sqlite');
  const first = new OlympusEngine({ ...options, database });
  const visit = {
    ...scope, eventId: randomUUID(), skill: 'build', status: 'succeeded' as const,
    detail: 'Built a lit shelter', team: [randomUUID()], x: 1, y: 64, z: 2, dimension: 'minecraft:overworld',
  };
  first.experience(visit);
  first.experience(visit);
  assert.throws(() => first.experience({ ...visit, status: 'failed' }));
  first.close();
  const engine = new OlympusEngine({ ...options, database });
  try {
    const biography = engine.biography(scope.worldId, scope.agentId);
    assert.equal(biography.profile?.specialty, 'settlement planning');
    assert.equal(biography.mood, 'encouraged');
    assert.equal(biography.skills[0]?.['attempts'], 1);
    assert.equal(biography.teammates[0]?.['trust'], 2 / 3);
    assert.equal(engine.biography(randomUUID(), scope.agentId).skills.length, 0);
    const memory = await engine.interpretCommand(command('What do you remember about the shelter?'));
    assert.equal(memory.action.type, 'speak');
    assert.match(memory.action.text, /shelter/u);
    const identity = await engine.interpretCommand(command('Who are you?'));
    assert.equal(identity.action.type, 'speak');
    assert.match(identity.action.text, /settlement planning/u);
    engine.experience({ ...visit, eventId: randomUUID(), team: [], status: 'died' });
    assert.equal(engine.biography(scope.worldId, scope.agentId).mood, 'shaken');
  } finally { engine.close(); }
});
