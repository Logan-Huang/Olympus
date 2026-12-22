import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { test, type TestContext } from 'node:test';
import { OlympusEngine, type OwnerCommand } from '../src/index.js';
import { configuration } from '../src/launcher.js';
import { slotId } from '../src/profiles.js';

const ownerId = randomUUID(), worldId = randomUUID();
const options = { database: ':memory:', ownerIds: [ownerId] };
const request = (slot: string, instruction = 'How is your day?'): OwnerCommand => ({
  ownerId, requestId: randomUUID(), instruction,
  observation: { worldId, agentId: slotId(slot), alias: 'Renamed', health: 20, food: 20,
    allowedActions: ['design', 'speak', 'collect_logs', 'wait'] },
});
const preview = { type: 'design', style: 'nordic', wood: 'spruce', width: 7, depth: 6, turns: 1 };
const gallery = { ...preview, width: 11, depth: 7 };
const speak = { type: 'speak', text: 'Going well. We have shelter.' };

async function models(t: TestContext) {
  const calls: { model: string; messages: { content: string }[]; think: boolean }[] = [];
  let active = 0;
  let peak = 0;
  const server = createServer((req, res) => {
    assert.equal(req.headers.authorization, undefined);
    if (req.url === '/api/tags') {
      res.end(JSON.stringify({ models: [{ name: 'small:1b', size: 9 }, { name: 'fast:2b', size: 12 },
        { name: 'hosted', size: 13, remote_host: 'remote' }] }));
      return;
    }
    assert.equal(req.url, '/api/chat');
    let data = '';
    req.setEncoding('utf8');
    req.on('data', chunk => { data += chunk; });
    req.on('end', () => {
      const body = JSON.parse(data);
      calls.push(body);
      assert.equal(body.think, false);
      if (!body.messages.length) {
        res.end(JSON.stringify({ done: true, done_reason: 'load' }));
        return;
      }
      active++;
      peak = Math.max(peak, active);
      const prompt = String(body.messages.at(-1).content);
      const action = prompt.includes('Preview a welcoming house') ? gallery
        : prompt.includes('a grand home') || prompt.includes('woodland manor')
          ? { type: 'design', style: 'lodge', width: 15, depth: 9, wood: 'spruce', turns: -1 } : speak;
      setTimeout(() => {
        res.end(JSON.stringify({ done: true, done_reason: 'stop',
          message: { role: 'assistant', content: JSON.stringify({ action }) } }));
        active--;
      }, 75);
    });
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  const address = server.address();
  assert.ok(address && typeof address !== 'string');
  t.after(() => { server.closeAllConnections(); server.close(); });
  return { calls, peak: () => peak, config: { port: address.port, model: 'small:1b' } };
}

test('model overrides require exact roster slots and local tags, ignoring smoke overrides', () => {
  for (const entry of ['[true]', 'null', '{"atlas":"x"}', '{"Atlas":"a:cloud"}', '{"Hera":"x"}',
    '{"Atlas":"host/foo/model"}', '{"Atlas":"x:local"}', '{"__proto__":"x"}']) {
    assert.throws(() => configuration('dev', ':memory:', { OLYMPUS_MODELS: entry }));
    assert.equal(configuration('smoke', ':memory:', { OLYMPUS_MODELS: entry }).models, undefined);
  }
  const result = configuration('dev', ':memory:', { OLYMPUS_MODEL: 'small:1b',
    OLYMPUS_MODELS: '{"Atlas":"fast:2b","Hermes":null}' });
  assert.deepEqual(result.models, { Atlas: 'fast:2b', Hermes: null });
});

test('stable slots share distinct warmups and support simultaneous, private dialogue', async t => {
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, ollama: f.config,
    queue: { minIntervalMs: 0 }, models: { Atlas: 'fast:2b', Athena: 'fast:2b', Hermes: null } });
  t.after(() => engine.close());
  await engine.warmup();
  assert.deepEqual(f.calls.map(c => c.model), ['small:1b:local', 'fast:2b:local']);
  assert.equal(engine.agentInference(slotId('Atlas')).health, 'ready');
  assert.equal(engine.agentInference(slotId('Hermes')).health, 'deterministic');
  const first = engine.generateDialogue(request('Atlas', 'Only for Atlas'));
  const second = engine.generateDialogue(request('Ares', 'Only for Ares'));
  assert.equal(engine.agentInference(slotId('Atlas')).pending, 1);
  assert.equal(engine.getUsageStatus().queue.active, 2);
  const results = await Promise.all([first, second]);
  assert.equal(f.peak(), 2);
  assert.deepEqual(results.map(r => r.action), [speak, speak]);
  const atlas = f.calls.find(c => c.messages.length && c.model === 'fast:2b:local');
  assert.match(JSON.stringify(atlas), /Only for Atlas/);
  assert.doesNotMatch(JSON.stringify(atlas), /Only for Ares/);
  const stats = engine.agentInference(slotId('Atlas'));
  assert.equal(stats.model, 'fast:2b');
  assert.equal(stats.lastSource, 'ollama');
  assert.equal(stats.pending, 0);
  assert.equal(stats.completed, 1);
  assert.ok((stats.lastElapsedMs ?? 0) >= 70);
  assert.equal((await engine.generateDialogue(request('Hermes'))).source, 'deterministic');
  assert.equal(f.calls.length, 4);
});

test('a dedicated architecture request previews a shelter, never commands a worker to start', async t => {
  const direct = new OlympusEngine(options);
  t.after(() => direct.close());
  const brief = request('Atlas', 'Design a spacious Nordic longhouse in spruce 7x6, rotate 90');
  assert.deepEqual((await direct.designArchitecture(brief)).action, preview);
  assert.deepEqual((await direct.designArchitecture(request('Atlas', 'make a gothic cottage 9x9'))).action, { type: 'wait' });
  await assert.rejects(direct.designArchitecture({ ...brief, ownerId: randomUUID() }), /Unauthorized/);
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, queue: { minIntervalMs: 0 }, ollama: f.config });
  t.after(() => engine.close());
  assert.deepEqual((await engine.designArchitecture(request('Atlas', 'Preview a welcoming house'))).action, gallery);
  assert.equal((await engine.generateDialogue(request('Atlas', 'Preview a welcoming house'))).action.type, 'speak');
  assert.deepEqual((await engine.interpretCommand(request('Atlas', 'Preview a welcoming house'))).action, { type: 'wait' });
  assert.deepEqual((await engine.designArchitecture(request('Atlas', 'send a message'))).action, { type: 'wait' });
});

test('unavailable model reports health only for that provider and never routes to cloud', async t => {
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, ollama: f.config, models: { Atlas: 'hosted' } });
  t.after(() => engine.close());
  await engine.warmup();
  assert.equal(engine.agentInference(slotId('Atlas')).health, 'unavailable');
  assert.equal(engine.agentInference(slotId('Ares')).health, 'ready');
  assert.equal(f.calls.length, 1);
  assert.equal((await engine.generateDialogue(request('Atlas'))).source, 'fallback');
  assert.equal(f.calls.length, 1);
});

test('deterministic dialogue attributes only current server tasks to teammates and keeps player specialties', async t => {
  const engine = new OlympusEngine(options);
  t.after(() => engine.close());
  const ask = async (instruction: string) => {
    const input = request('Atlas', instruction);
    input.observation.team = [{ alias: 'Renamed', task: 'collect_logs' }, { alias: 'Hermes', task: 'craft' }];
    const { action } = await engine.generateDialogue(input);
    assert.equal(action.type, 'speak');
    return action.text;
  };
  assert.equal(await ask('Hi!'), "Hey! How's it going?");
  assert.match(await ask('Who are you?'), /Renamed.*settlement planning/u);
  assert.match(await ask('What are you doing?'), /collect logs/u);
  assert.match(await ask('What is everyone doing?'), /Hermes \(craft\)/u);
  const invalid = request('Atlas');
  invalid.observation.team = [{ alias: 'Renamed', task: '/op' }];
  await assert.rejects(engine.generateDialogue(invalid));
});

test('Ollama remembers a short conversation only for the original player, world and authenticated owner', async t => {
  const f = await models(t);
  const secondOwner = randomUUID();
  const engine = new OlympusEngine({ ...options, ownerIds: [ownerId, secondOwner], ollama: f.config,
    queue: { minIntervalMs: 0 } });
  t.after(() => engine.close());
  const request1 = request('Atlas', 'private first question');
  const { requestId, agentId } = await engine.generateDialogue(request1);
  engine.recordOutcome({ requestId, agentId, worldId, status: 'succeeded', detail: 'Message delivered' });
  await engine.generateDialogue({ ...request('Atlas'), ownerId: secondOwner });
  const nextWorld = request('Atlas');
  nextWorld.observation.worldId = randomUUID();
  await engine.generateDialogue(nextWorld);
  await engine.generateDialogue(request('Atlas', 'private followup'));
  for (const call of f.calls.slice(1, 3)) assert.doesNotMatch(JSON.stringify(call), /private first question|Going well/);
  assert.match(JSON.stringify(f.calls.at(-1)), /private first question/);
  assert.doesNotMatch(JSON.stringify(engine.recall({ worldId, agentId, query: '' })), /private first question|Going well/);
});

test('rejected provider output and open circuit still return grounded replies or previews without gameplay', async t => {
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, ollama: f.config,
    queue: { failureLimit: 1, minIntervalMs: 0, cooldownMs: 30_000 } });
  t.after(() => engine.close());
  // The fixture returns a speak action for this brief. It must be rejected before local interpretation.
  const result = await engine.designArchitecture(request('Atlas', '7x6 spruce Nordic longhouse'));
  assert.deepEqual(result.action, { ...preview, turns: -1 });
  assert.equal(result.source, 'fallback');
  assert.ok(engine.getUsageStatus().queue.cooldownMs > 0);
  const hi = await engine.generateDialogue(request('Atlas', 'Hi!'));
  assert.equal(hi.source, 'fallback');
  assert.equal(hi.action.type, 'speak');
  assert.equal(hi.action.text, "Hey! How's it going?");
  const status = await engine.generateDialogue(request('Atlas', 'How are you?'));
  assert.equal(status.action.type, 'speak');
  assert.match(status.action.text, /How about you/u);
  const stats = engine.agentInference(slotId('Atlas'));
  assert.equal(stats.lastSource, 'fallback');
  assert.equal(stats.failures, 3);
  assert.equal(stats.completed, 0);
  assert.equal(stats.health, 'error');
  for (const prompt of ['collect 3 logs', 'follow AI.Ares', 'craft sticks', 'place oak planks at 1 64 0', 'say private text']) {
    const declined = await engine.generateDialogue(request('Atlas', prompt));
    assert.equal(declined.source, 'fallback');
    assert.equal(declined.action.type, 'speak');
  }
  const blocked = request('Atlas', 'hi');
  blocked.observation.allowedActions = ['wait'];
  assert.deepEqual((await engine.generateDialogue(blocked)).action, { type: 'wait' });
  const dead = request('Atlas', 'hi');
  dead.observation.health = 0;
  assert.deepEqual((await engine.generateDialogue(dead)).action, { type: 'wait' });
  assert.equal(f.calls.length, 1);
});

test('local fallback can survive a missed deadline but never cancellation or an invalid owner', async t => {
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, ollama: f.config,
    queue: { timeoutMs: 15, minIntervalMs: 0 } });
  t.after(() => engine.close());
  const command = request('Athena', 'What are you doing?');
  command.observation.team = [{ alias: 'Renamed', task: 'gather' }];
  const result = await engine.generateDialogue(command);
  assert.equal(result.source, 'fallback');
  assert.equal(result.action.type, 'speak');
  assert.match(result.action.text, /gather/u);
  assert.equal(engine.getUsageStatus().queue.timeouts, 1);
  const abort = new AbortController();
  const pending = engine.generateDialogue(request('Athena', 'Hello!'), abort.signal);
  abort.abort();
  await assert.rejects(pending, { name: 'AbortError' });
  await assert.rejects(engine.generateDialogue({ ...command, ownerId: randomUUID() }), /Unauthorized/);
  assert.equal(engine.agentInference(slotId('Athena')).failures, 1);
});

test('fully specified or invalid designs avoid inference and conflicting proposals use the owner brief', async t => {
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, ollama: f.config, queue: { minIntervalMs: 0 } });
  t.after(() => engine.close());
  const all = await engine.designArchitecture(request('Athena', 'Design a 7 by 6 Nordic house in spruce facing east'));
  assert.equal(all.source, 'deterministic');
  assert.deepEqual(all.action, preview);
  for (const invalid of ['Modern and medieval house', 'Design a steampunk house', 'Design a 7x6 watchtower']) {
    assert.deepEqual((await engine.designArchitecture(request('Athena', invalid))).action, { type: 'wait' });
  }
  assert.equal(f.calls.length, 0);
  const proposal = await engine.designArchitecture(request('Athena', 'Preview a welcoming house in cherry, auto-align to terrain'));
  assert.equal(proposal.source, 'fallback');
  assert.equal(proposal.action.type, 'design');
  assert.equal(proposal.action.turns, -1);
  assert.equal(proposal.action.wood, 'cherry');
  assert.equal(f.calls.length, 1);
});

test('explicit and open lodge previews preserve model source and never authorize a build', async t => {
  const f = await models(t);
  const engine = new OlympusEngine({ ...options, ollama: f.config, queue: { minIntervalMs: 0 } });
  t.after(() => engine.close());
  const lodge = { type: 'design', style: 'lodge', width: 15, depth: 9, wood: 'spruce', turns: -1 };
  for (const brief of ['Design a grand home', 'Sketch a woodland manor']) {
    const result = await engine.designArchitecture(request('Athena', brief));
    assert.equal(result.source, 'ollama');
    assert.deepEqual(result.action, lodge);
  }
  const manual = await engine.designArchitecture(request('Athena', 'Forest House in spruce, auto'));
  assert.equal(manual.source, 'deterministic');
  assert.deepEqual(manual.action, lodge);
  const invalid = await engine.designArchitecture(request('Athena', '7x7 mansion'));
  assert.deepEqual(invalid.action, { type: 'wait' });
  assert.equal(f.calls.length, 2);
  const fallback = await engine.designArchitecture(request('Athena', 'Sketch a woodland manor in pale oak'));
  assert.equal(fallback.source, 'fallback');
  assert.deepEqual(fallback.action, { ...lodge, wood: 'pale_oak' });
});
