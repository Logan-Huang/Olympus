import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer, type ServerResponse } from 'node:http';
import { test, type TestContext } from 'node:test';
import {
  OllamaOptionsSchema, OllamaProvider, OlympusEngine, type Action, type OwnerCommand, type Routing,
} from '../src/index.js';

const local = { name: 'example:latest', size: 4000 };
const ownerId = randomUUID();
const scope = { agentId: randomUUID(), worldId: randomUUID() };
const command = (): OwnerCommand => ({
  requestId: randomUUID(), ownerId, instruction: 'We need four logs for repairs',
  observation: {
    ...scope, alias: 'Atlas', health: 20, food: 20,
    allowedActions: ['wait', 'follow', 'collect_logs', 'speak'], visiblePlayers: ['Sam'],
  },
});
const options = { ownerIds: [ownerId], database: ':memory:', queue: { minIntervalMs: 0, retries: 0 } };
const action: Action = { type: 'collect_logs', count: 4 };
const valid = {
  done: true, done_reason: 'stop', message: { role: 'assistant', content: JSON.stringify({ action }) },
  prompt_eval_count: 47, eval_count: 21, total_duration: 5_000_000,
};

test('local public dialogue keeps the newest question separate from the previous answer', async t => {
  const f = await fixture(t, (url, response) => response.end(JSON.stringify(url === '/api/tags' ? { models: [local] }
    : { ...valid, message: { role: 'assistant', content: JSON.stringify({ action: { type: 'speak', text: 'Hi there!' } }) } })));
  const engine = new OlympusEngine({ ...options, ollama: f.config });
  t.after(() => engine.close());
  const ask = (instruction: string) => engine.playerDialogue({ ...command(), ownerName: 'Sam', instruction,
    observation: { ...command().observation, allowedActions: ['speak', 'wait'] } });
  assert.equal((await ask('hello')).source, 'ollama');
  assert.equal((await ask('Can you hear me?')).source, 'ollama');
  const turns = f.posts.at(-1)!.messages;
  assert.deepEqual(turns.slice(-3).map(m => m.role), ['user', 'assistant', 'user']);
  assert.equal(turns.at(-1)?.content, 'Can you hear me?');
  assert.equal(turns.at(-3)?.content, 'hello');
  assert.doesNotMatch(turns[0]!.content, /Can you hear me/);
});

type Body = {
  model: string; stream: boolean; keep_alive: number; format: { type: string };
  messages: { role: string; content: string }[]; options: { temperature: number; num_ctx: number; num_predict: number };
};
async function fixture(t: TestContext, respond: (url: string, response: ServerResponse) => void) {
  const posts: Body[] = [];
  const urls: string[] = [];
  const server = createServer((request, response) => {
    const url = request.url ?? '';
    urls.push(url);
    assert.equal(request.headers.authorization, undefined);
    let payload = '';
    request.setEncoding('utf8');
    request.on('data', chunk => { payload += chunk; });
    request.on('end', () => {
      if (payload) posts.push(JSON.parse(payload));
      respond(url, response);
    });
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  const address = server.address();
  assert.ok(address && typeof address !== 'string');
  t.after(async () => {
    server.closeAllConnections();
    await new Promise<void>(resolve => server.close(() => resolve()));
  });
  return { urls, posts, config: { model: 'example', port: address.port } };
}

test('Ollama checks installed models, sends structured requests and unloads without a cloud route', async t => {
  let unload = false;
  const f = await fixture(t, (url, response) => {
    const chat = unload ? { done: true, done_reason: 'unload' } : valid;
    response.end(JSON.stringify(url === '/api/tags' ? { models: [local] } : chat));
  });
  const engine = new OlympusEngine({ ...options, profile: 'eco', ollama: f.config });
  t.after(() => engine.close());
  assert.equal(await engine.checkAvailability(), true);
  engine.remember({
    ...scope, text: 'Oak logs at the pond', source: 'Atlas', category: 'spatial', confidence: 0.9, importance: 0.7,
  });
  const plan = await engine.interpretCommand(command());
  assert.equal(plan.source, 'ollama');
  assert.deepEqual(plan.action, action);
  assert.equal(f.posts.length, 1);
  const body = f.posts[0];
  assert.ok(body);
  assert.equal(body.stream, false);
  assert.equal(body.model, 'example:latest:local');
  assert.equal(body.format.type, 'object');
  assert.equal(body.keep_alive, 0);
  assert.equal(body.options.temperature, 0);
  assert.equal(body.options.num_ctx, 4096);
  assert.equal(body.options.num_predict, 192);
  assert.ok(body.messages[1]?.content.includes('Oak logs at the pond'));
  assert.ok(!JSON.stringify(body).includes(ownerId));
  const usage = engine.getUsageStatus().providers['local'];
  assert.equal(usage?.completed, 1);
  assert.equal(usage?.inputTokens, 47);
  assert.equal(usage?.outputTokens, 21);
  assert.equal(usage?.lastModelMs, 5);
  unload = true;
  await engine.unload();
  assert.deepEqual(f.posts[1], { model: 'example:latest:local', messages: [], keep_alive: 0, stream: false });
  assert.deepEqual(f.urls, ['/api/tags', '/api/tags', '/api/chat', '/api/tags', '/api/chat']);
});

test('local-only transport refuses remote tags, redirects, cloud selectors and oversized prompts', async t => {
  for (const model of ['cloud', 'model-cloud', 'model:cloud', 'x:y:local', 'role@host', 'a/../../b']) {
    assert.equal(OllamaOptionsSchema.safeParse({ model }).success, false);
  }
  const candidates = [
    { ...local, remote_model: 'other' }, { ...local, remote_host: 'https://example.invalid' },
    { ...local, size: 0 }, { ...local, name: 'wrong' },
  ];
  const f = await fixture(t, (_url, response) => {
    if (candidates.length) response.end(JSON.stringify({ models: [candidates.pop()] }));
    else response.writeHead(302, { location: '/elsewhere' }).end();
  });
  const provider = new OllamaProvider(f.config);
  for (let i = 0; i < 5; i++) assert.equal(await provider.checkAvailability(), false);
  await assert.rejects(provider.generateStructuredPlan({
    context: 'x'.repeat(9000), memories: [],
  }, new AbortController().signal), /budget/);
  assert.deepEqual(f.urls, Array<string>(5).fill('/api/tags'));
  assert.deepEqual(f.posts, []);
});

test('tool responses, extra keys, incomplete generations and invisible targets cannot trigger actions', async t => {
  const invalid = [
    { ...valid, message: { ...valid.message, tool_calls: [{ name: 'shell' }] } },
    { ...valid, message: { ...valid.message, content: JSON.stringify({ action, tool: 'shell' }) } },
    { ...valid, done_reason: 'length' },
    { ...valid, remote_model: 'cloud' },
    { ...valid, message: { ...valid.message, content: 'x'.repeat(140_000) } },
    { ...valid, message: { ...valid.message, content: '{"action":{"type":"follow","player":"Hidden"}}' } },
  ];
  const f = await fixture(t, (url, response) => {
    response.end(JSON.stringify(url === '/api/tags' ? { models: [local] } : invalid.pop()));
  });
  const engine = new OlympusEngine({
    ...options, queue: { ...options.queue, failureLimit: 10 }, ollama: f.config,
  });
  t.after(() => engine.close());
  for (let i = 0; i < 6; i++) {
    const plan = await engine.interpretCommand(command());
    assert.equal(plan.source, 'fallback');
    assert.deepEqual(plan.action, { type: 'wait' });
  }
  assert.equal(f.posts.length, 6);
});

test('concurrent requests share work, cancellation of one listener preserves the other', async t => {
  const f = await fixture(t, (url, response) => {
    response.end(JSON.stringify(url === '/api/tags' ? { models: [local] } : valid));
  });
  const engine = new OlympusEngine({ ...options, ollama: f.config });
  t.after(() => engine.close());
  const cancel = new AbortController();
  const first = engine.interpretCommand(command(), cancel.signal);
  const second = engine.interpretCommand(command());
  cancel.abort();
  await assert.rejects(first, { name: 'AbortError' });
  assert.deepEqual((await second).action, action);
  assert.equal(f.posts.length, 1);
  assert.equal(engine.getUsageStatus().queue.deduplicated, 1);
});

test('task routes prioritize local models and fall back after timeouts, dialogue cannot initiate gameplay', async t => {
  const slow = await fixture(t, () => {});
  const f = await fixture(t, (url, response) => {
    response.end(JSON.stringify(url === '/api/tags' ? { models: [local] } : valid));
  });
  const routing: Routing = {
    providers: [
      { name: 'first', kind: 'ollama', options: { ...slow.config, timeoutMs: 100 } },
      { name: 'second', kind: 'ollama', options: f.config },
    ],
    routes: { command: ['first', 'second'], dialogue: ['second'], situation: ['second'] },
  };
  const engine = new OlympusEngine({
    ...options, routing, agents: { [scope.agentId]: {
      specialty: 'leadership', autonomy: 'autonomous', goals: ['build a shelter'], traits: ['careful'],
    } },
  });
  t.after(() => engine.close());
  assert.deepEqual((await engine.interpretCommand(command())).action, action);
  const talk = await engine.generateDialogue(command());
  assert.equal(talk.source, 'fallback');
  assert.equal(talk.action.type, 'speak');
  assert.deepEqual((await engine.evaluateSituation({
    requestId: randomUUID(), trigger: 'opportunity', observation: command().observation,
  })).action, action);
  assert.equal(slow.urls.length, 1);
  assert.equal(f.posts.length, 3);
  assert.ok(f.posts[2]?.messages[1]?.content.includes('build a shelter'));
});

// The materials every world starts with. See StudioPalette on the server.
const masonry = ['stone', 'cobblestone', 'stone_bricks', 'cobbled_deepslate', 'deepslate_bricks', 'deepslate_tiles',
  'polished_deepslate', 'sandstone', 'smooth_sandstone'];
const palette = { tiles: masonry, woods: [], panels: [...masonry, 'glass', 'deepslate', 'smooth_stone', 'chiseled_stone_bricks',
  'cracked_stone_bricks', 'cut_sandstone'] };
const envelope = (words: string, settings = '') => ('Studio Cottage · ' + words + ' · Current settings tide right clock grand rose'
  + settings + ' · Map ' + Array<string>(13).fill('0123456789abc').join(' '));

test('the default profile sends Studio designs to the local model with the materials the server offers', async t => {
  // Like structured output, the stand-in model can only pick from the menus in the request it received.
  let menus = { panels: [] as string[], tiles: [] as string[] };
  let chosen = {};
  const f = await fixture(t, (url, response) => {
    if (url === '/api/tags') { response.end(JSON.stringify({ models: [local] })); return; }
    const system = f.posts.at(-1)!.messages[0]!.content;
    const { panel, tile } = JSON.parse(system.slice(system.lastIndexOf('\n') + 1)).properties.action.properties.finish.properties;
    menus = { panels: panel.enum ?? [panel.const], tiles: tile.enum ?? [tile.const] };
    chosen = { type: 'design', style: 'tide', width: 7, depth: 7, wood: 'oak', turns: -1,
      studio: { facade: 'clock', skyline: 'grand', garden: 'rose' }, finish: { panel: menus.panels.at(-1), tile: menus.tiles.at(-1) } };
    response.end(JSON.stringify({ ...valid, message: { role: 'assistant', content: JSON.stringify({ action: chosen }) } }));
  });
  const engine = new OlympusEngine({ ...options, ollama: f.config });
  t.after(() => engine.close());
  const design = async (instruction: string, choices: typeof palette) => {
    assert.ok(instruction.length <= 512);
    const { observation, ...rest } = command();
    const result = await engine.designArchitecture({ ...rest, instruction, palette: choices,
      observation: { ...observation, allowedActions: ['design', 'wait'] } });
    assert.equal(result.source, 'ollama', instruction);
    assert.deepEqual(result.action, chosen);
    const body = f.posts.at(-1)!;
    assert.equal(body.options.num_ctx, 4096);
    assert.ok(Buffer.byteLength(body.messages.map(m => m.content).join('')) + body.options.num_predict + 384 <= 4096);
  };
  await design(envelope('Adapt this design to the site.'), palette);
  assert.deepEqual(menus, { panels: ['mixed', ...palette.panels], tiles: ['mixed', ...palette.tiles] });

  // The longest owner request and a long exploration stay in the same context with part of each menu.
  const words = 'warm '.repeat(80).trim();
  const longest = envelope(words.slice(envelope(words).length - 512));
  assert.equal(longest.length, 512);
  await design(longest, palette);
  assert.ok(menus.panels.length > 5 && menus.tiles.length > 5);
  const sighted = Array.from({ length: 200 }, (_, i) => 'sighted_material_' + i);
  const wide = { ...palette, panels: [...palette.panels, ...sighted, 'tuff_bricks', 'calcite'], tiles: [...masonry, ...sighted, 'tuff_bricks'] };
  for (const name of ['Tuff Bricks', 'tuff_bricks', 'tuff-bricks']) {
    await design(envelope('Pale walls of ' + name), wide);
    assert.ok(menus.panels.includes('tuff_bricks') && menus.tiles.includes('tuff_bricks'), name);
    assert.ok(menus.panels.length > 5 && menus.panels.length < 60);
  }
  await design(envelope('Mine', ' timber oak panel sandstone tile cobblestone'), wide);
  assert.deepEqual(menus, { panels: ['sandstone'], tiles: ['cobblestone'] });
  assert.equal(f.posts.length, 6);
});

test('requests too large for the local context fall back without silencing the model for other players', async t => {
  const speak = { type: 'speak', text: 'The river looks calm today.' };
  const f = await fixture(t, (url, response) => response.end(JSON.stringify(url === '/api/tags' ? { models: [local] }
    : { ...valid, message: { role: 'assistant', content: JSON.stringify({ action: speak }) } })));
  const engine = new OlympusEngine({ ...options, ollama: f.config });
  t.after(() => engine.close());
  for (let i = 0; i < 4; i++) {
    const request = command();
    const result = await engine.designArchitecture({ ...request, instruction: envelope('河'.repeat(240) + i), palette,
      observation: { ...request.observation, allowedActions: ['design', 'wait'] } });
    assert.equal(result.source, 'fallback');
    assert.equal(result.action.type, 'design');
  }
  assert.equal(f.posts.length, 0);
  assert.equal(engine.getUsageStatus().queue.consecutiveFailures, 0);
  assert.notEqual(engine.getUsageStatus().providers['local']?.health, 'unavailable');
  const chat = await engine.generateDialogue({ ...command(), instruction: 'What do you think of the river view?' });
  assert.equal(chat.source, 'ollama');
  assert.deepEqual(chat.action, speak);
});

test('a small fallback model that refuses a prompt does not hide the failure of the first model', async t => {
  const broken = await fixture(t, (_url, response) => { response.statusCode = 500; response.end(); });
  const small = await fixture(t, (_url, response) => response.end(JSON.stringify({ models: [local] })));
  const targets: Routing['providers'] = [
    { name: 'first', kind: 'ollama', options: { ...broken.config, contextTokens: 65536 } },
    { name: 'small', kind: 'ollama', options: { ...small.config, contextTokens: 4096 } },
  ];
  for (const [order, failures] of [[['first', 'small'], 1], [['small', 'first'], 1], [['small'], 0]] as const) {
    const engine = new OlympusEngine({ ...options, routing: {
      providers: targets.filter(({ name }) => order.some(id => id === name)), routes: { architecture: [...order] } } });
    t.after(() => engine.close());
    const { observation, ...rest } = command();
    assert.equal((await engine.designArchitecture({ ...rest, instruction: envelope('河'.repeat(240)), palette,
      observation: { ...observation, allowedActions: ['design', 'wait'] } })).source, 'fallback');
    assert.equal(engine.getUsageStatus().queue.consecutiveFailures, failures, order.join());
  }
  assert.ok(broken.urls.length > 0);
  assert.equal(small.posts.length, 0);
});
