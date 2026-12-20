import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { test, type TestContext } from 'node:test';
import { OlympusEngine } from '../src/index.js';
import { ActionSchema, ProposalSchema } from '../src/contracts.js';
import { permitted } from '../src/policy.js';
import { parsePlan, prompt, type ReasoningInput } from '../src/reasoning.js';
import { parseTechnicalBrief, parseTechnicalCode, technicalCode, type TechnicalChoice } from '../src/technical.js';

const ownerId = randomUUID();
const scope = { agentId: randomUUID(), worldId: randomUUID() };
const observation = { ...scope, alias: 'Athena', health: 20, food: 20, allowedActions: ['wait', 'design'] as ('wait' | 'design')[] };
const request = (instruction: string) => ({ requestId: randomUUID(), ownerId, instruction, observation });

test('technical codes are canonical, closed and mirror the server grammar', () => {
  const choices: [TechnicalChoice, string][] = [
    [{ kind: 'creeper_farm', arm: 7, layers: 2, drop: 24, collect: 'south' }, 'creeper_farm/7/2/24/south'],
    [{ kind: 'spawner_xp', mob: 'skeleton', facing: 'east', fall: 11, spawner: 'latest' }, 'spawner_xp/skeleton/east/11/latest'],
    [{ kind: 'spawner_xp', mob: 'zombie', facing: 'west', fall: 6, spawner: { x: -120, y: -31, z: 4410 } },
      'spawner_xp/zombie/west/6/-120,-31,4410'],
    [{ kind: 'cane_farm', length: 3, facing: 'north' }, 'cane_farm/3/north'],
    [{ kind: 'cobble_generator', facing: 'west' }, 'cobble_generator/west'],
  ];
  for (const [choice, code] of choices) {
    assert.equal(technicalCode(choice), code);
    assert.deepEqual(parseTechnicalCode(code), choice);
    assert.ok(ActionSchema.safeParse({ type: 'technical', build: code }).success);
  }
  for (const bad of ['creeper_farm/8/2/24/south', 'creeper_farm/7/4/24/south', 'creeper_farm/7/2/22/south',
    'creeper_farm/07/2/24/south', 'spawner_xp/spider/east/11/latest', 'spawner_xp/skeleton/east/12/latest',
    'spawner_xp/skeleton/east/5/latest', 'spawner_xp/skeleton/east/11/nearest', 'spawner_xp/skeleton/east/11/-0,1,2',
    'spawner_xp/skeleton/east/11/1,400,2', 'spawner_xp/skeleton/east/11/30000000,1,2', 'cane_farm/9/east',
    'cobble_generator/up', 'cobble_generator/west ', 'COBBLE_GENERATOR/west', 'cobble_generator/west/1',
    'cobble_generator/west;stop', '', 'x'.repeat(81)]) {
    assert.equal(parseTechnicalCode(bad), null, bad);
    assert.ok(!ActionSchema.safeParse({ type: 'technical', build: bad }).success, bad);
  }
  assert.ok(!ActionSchema.safeParse({ type: 'technical', build: 'cane_farm/5/east', extra: 1 }).success);
});

test('owner briefs select one kind and fix only what they name', () => {
  const creeper = parseTechnicalBrief('Build a creeper farm with 3 layers, collection facing east');
  assert.deepEqual(creeper?.fixed, { kind: 'creeper_farm', layers: 3, collect: 'east' });
  assert.deepEqual(creeper?.local, { type: 'technical', build: 'creeper_farm/7/3/24/east' });
  assert.equal(creeper?.exact, false);
  assert.deepEqual(parseTechnicalBrief('Make a gunpowder farm with arms of 9 and a drop of 60')?.local,
    { type: 'technical', build: 'creeper_farm/7/2/40/south' });
  const xp = parseTechnicalBrief('Convert the zombie spawner we found into an XP farm with a fall of 8');
  assert.deepEqual(xp?.fixed, { kind: 'spawner_xp', mob: 'zombie', fall: 8 });
  assert.equal(xp?.local.build, 'spawner_xp/zombie/south/8/latest');
  assert.equal(parseTechnicalBrief('Skeleton XP farm please')?.local.build, 'spawner_xp/skeleton/south/11/latest');
  assert.equal(parseTechnicalBrief('Build a spider xp farm'), null);
  assert.equal(parseTechnicalBrief('sugar cane farm, 5 long, facing west')?.local.build, 'cane_farm/5/west');
  assert.equal(parseTechnicalBrief('a cobblestone generator')?.local.build, 'cobble_generator/south');
  // Building beside something is a location, not a facing.
  assert.equal(parseTechnicalBrief('cobblestone generator to the north of the base')?.local.build, 'cobble_generator/south');
  assert.equal(parseTechnicalBrief('a creeper farm and a cane farm'), null);
  assert.equal(parseTechnicalBrief('Design a cosy cottage'), null);
  const exact = parseTechnicalBrief('technical spawner_xp/skeleton/north/9/12,-40,-7');
  assert.deepEqual(exact, { fixed: { kind: 'spawner_xp' }, local: { type: 'technical', build: 'spawner_xp/skeleton/north/9/12,-40,-7' }, exact: true });
  assert.equal(parseTechnicalBrief('technical spawner_xp/skeleton/north/9/12,-40,-07'), null);
});

test('the model only fills the schema, keeps owner constants and never chooses coordinates', () => {
  const brief = parseTechnicalBrief('Creeper farm with 3 layers facing east')!;
  const input: ReasoningInput = { task: 'architecture', context: '{}', memories: [], technical: brief.fixed };
  const built = prompt(input);
  const design = JSON.parse(JSON.stringify(built.format)).properties.action.properties.design;
  assert.equal(design.properties.layers.const, 3);
  assert.equal(design.properties.collect.const, 'east');
  assert.equal(design.properties.arm.minimum, 3);
  assert.equal(design.properties.arm.maximum, 7);
  assert.match(built.system, /function-verified/);
  const reply = { action: { type: 'technical', design: { kind: 'creeper_farm', arm: 5, layers: 3, drop: 30, collect: 'east' } } };
  assert.deepEqual(parsePlan(input, reply), { type: 'technical', build: 'creeper_farm/5/3/30/east' });
  for (const change of [{ layers: 2 }, { collect: 'west' }, { arm: 8 }, { drop: 22 }, { kind: 'cane_farm' }, { extra: true }])
    assert.throws(() => parsePlan(input, { action: { ...reply.action, design: { ...reply.action.design, ...change } } }), /invalid_response/);
  assert.throws(() => parsePlan(input, { action: { type: 'technical', build: 'creeper_farm/5/3/30/east' } }), /invalid_response/);
  assert.throws(() => parsePlan(input, { action: { type: 'design', style: 'rustic', wood: 'oak', width: 7, depth: 7, turns: 0 } }),
    /invalid_response/);
  assert.throws(() => parsePlan({ ...input, studio: true }, reply), /invalid_response/);
  const spawner: ReasoningInput = { ...input, technical: { kind: 'spawner_xp', mob: 'skeleton' } };
  const xp = { action: { type: 'technical', design: { kind: 'spawner_xp', mob: 'skeleton', facing: 'north', fall: 10, spawner: 'latest' } } };
  assert.deepEqual(parsePlan(spawner, xp), { type: 'technical', build: 'spawner_xp/skeleton/north/10/latest' });
  assert.throws(() => parsePlan(spawner, { action: { ...xp.action, design: { ...xp.action.design, spawner: { x: 1, y: 2, z: 3 } } } }),
    /invalid_response/);
  assert.throws(() => parsePlan(spawner, { action: { ...xp.action, design: { ...xp.action.design, mob: 'zombie' } } }), /invalid_response/);
});

test('a technical build is an architecture preview, never an order', () => {
  const action = { type: 'technical', build: 'cane_farm/5/east' } as const;
  const state = { ...observation, inventory: {}, visiblePlayers: [], recipes: [], placements: [] };
  assert.ok(permitted(action, state, 'architecture'));
  assert.ok(!permitted(action, state, 'command'));
  assert.ok(!permitted(action, state, 'situation'));
  assert.ok(!permitted(action, state, 'dialogue'));
  assert.ok(!permitted(action, { ...state, allowedActions: ['wait'] }, 'architecture'));
  assert.ok(ProposalSchema.safeParse({ requestId: randomUUID(), ...scope, action, source: 'ollama' }).success);
});

async function model(t: TestContext, reply: () => unknown) {
  const posts: { messages: { role: string; content: string }[]; format: unknown }[] = [];
  const server = createServer((req, res) => {
    let payload = '';
    req.setEncoding('utf8');
    req.on('data', chunk => { payload += chunk; });
    req.on('end', () => {
      if (payload) posts.push(JSON.parse(payload));
      res.end(JSON.stringify(req.url === '/api/tags' ? { models: [{ name: 'example:latest', size: 4000 }] } : {
        done: true, done_reason: 'stop', message: { role: 'assistant', content: JSON.stringify(reply()) },
        prompt_eval_count: 40, eval_count: 20, total_duration: 5_000_000,
      }));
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
  const engine = new OlympusEngine({ ownerIds: [ownerId], database: ':memory:', queue: { minIntervalMs: 0, retries: 0 },
    ollama: { model: 'example', port: address.port } });
  t.after(() => engine.close());
  return { engine, posts };
}

test('a mocked local model chooses farm parameters and the wire carries only the code', async t => {
  let reply: unknown = { action: { type: 'technical', design: { kind: 'creeper_farm', arm: 5, layers: 3, drop: 30, collect: 'west' } } };
  const { engine, posts } = await model(t, () => reply);
  const proposal = await engine.designArchitecture(request('Build a creeper farm with 3 layers'));
  assert.equal(proposal.source, 'ollama');
  assert.deepEqual(proposal.action, { type: 'technical', build: 'creeper_farm/5/3/30/west' });
  assert.equal(posts.length, 1);
  assert.match(posts[0]!.messages[0]!.content, /function-verified/);
  // A reply outside the brief falls back to the safe parametric default, never to model text.
  reply = { action: { type: 'technical', design: { kind: 'creeper_farm', arm: 5, layers: 1, drop: 30, collect: 'west' } } };
  const fallback = await engine.designArchitecture(request('Build a creeper farm with 3 layers'));
  assert.equal(fallback.source, 'fallback');
  assert.deepEqual(fallback.action, { type: 'technical', build: 'creeper_farm/7/3/24/south' });
  // An exact code needs no model at all.
  const exact = await engine.designArchitecture(request('technical cobble_generator/east'));
  assert.equal(exact.source, 'deterministic');
  assert.deepEqual(exact.action, { type: 'technical', build: 'cobble_generator/east' });
  assert.equal(posts.length, 2);
});

test('without a model a technical brief resolves to its local default', async t => {
  const engine = new OlympusEngine({ ownerIds: [ownerId], database: ':memory:', queue: { minIntervalMs: 0 } });
  t.after(() => engine.close());
  const proposal = await engine.designArchitecture(request('Turn the skeleton spawner into an xp farm facing north'));
  assert.equal(proposal.source, 'deterministic');
  assert.deepEqual(proposal.action, { type: 'technical', build: 'spawner_xp/skeleton/north/11/latest' });
  await assert.rejects(engine.designArchitecture({ ...request('creeper farm'), ownerId: randomUUID() }));
});
