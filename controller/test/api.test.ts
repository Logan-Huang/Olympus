import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempDisposableSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import {
  ApiOptionsSchema, ApiProvider, OlympusEngine, RoutingSchema, type ApiOptions, type OwnerCommand, type Routing,
} from '../src/index.js';
import { childEnvironment, configuration } from '../src/launcher.js';

// No credentials, keychain, provider servers or real fetch calls in these tests.
const fakeKey = 'fixture-credential-for-unit-tests';
const credential = async () => fakeKey;
const example: ApiOptions = {
  service: 'openai', model: 'fixture', acceptBilling: true, acceptDataTransfer: true, maxRequests: 1,
};
const target = { name: 'primary', kind: 'api', options: example } as const;
const local = { name: 'local', kind: 'ollama', options: { model: 'fixture' } } as const;
const routing: Routing = { providers: [target], routes: { command: ['primary'] } };
const ownerId = randomUUID();
const config = { database: ':memory:', ownerIds: [ownerId], routing };
const scope = { worldId: randomUUID(), agentId: randomUUID() };
const command = (): OwnerCommand => ({
  requestId: randomUUID(), ownerId, instruction: 'Could you bring me some wood?',
  observation: { ...scope, alias: 'Atlas', health: 20, food: 20, allowedActions: ['wait', 'collect_logs'] },
});
const action = { type: 'collect_logs', count: 3 };
const text = JSON.stringify({ action });
const usage = { input_tokens: 33, output_tokens: 12 };
const plan = {
  status: 'completed', usage,
  output: [{ type: 'reasoning' }, { type: 'message', role: 'assistant', content: [{ type: 'output_text', text }] }],
};
const input = { context: '{}', memories: ['a secret'] };

test('API routing rejects implicit consent, unbounded billing, paid fallback and undeclared automation', () => {
  for (const invalid of [
    { acceptBilling: false }, { acceptDataTransfer: false }, { maxRequests: 0 },
    { maxRequests: undefined }, { maxRequests: 1001 }, { model: '../../foo' },
    { service: 'kimi-code' }, { service: 'gemini' }, { apiKey: fakeKey }, { url: 'http://localhost' },
  ]) assert.equal(ApiOptionsSchema.safeParse({ ...example, ...invalid }).success, false);
  for (const invalid of [
    { providers: [local, target], routes: { command: ['local', 'primary'] } },
    { providers: [target], routes: { situation: ['primary'] } },
    { providers: [target], routes: { command: ['missing'] } },
    { providers: [target, { ...target, name: 'other' }], routes: { command: ['primary'], dialogue: ['other'] } },
  ]) assert.equal(RoutingSchema.safeParse(invalid).success, false);
  assert.equal(RoutingSchema.safeParse({
    providers: [target, local], routes: { command: ['primary', 'local'], situation: ['local'] },
  }).success, true);
  assert.throws(() => new OlympusEngine(config), /explicit credential access/);
});

test('development launcher requires additional service opt-in and strips provider environment from Gradle', () => {
  using directory = mkdtempDisposableSync(join(tmpdir(), 'olympus-routing-'));
  const file = join(directory.path, 'routing.json');
  writeFileSync(file, JSON.stringify(routing));
  const env = { OLYMPUS_PROVIDERS_FILE: file, OPENAI_API_KEY: fakeKey };
  assert.throws(() => configuration('dev', ':memory:', env), /disabled/);
  const optedIn = { ...env, OLYMPUS_PAID_SERVICES: 'openai', JAVA_HOME: '/jdk' };
  assert.deepEqual(childEnvironment({ ...optedIn, CLAUDE_CODE_OAUTH_TOKEN: fakeKey, moonshot_api_key: fakeKey }),
    { JAVA_HOME: '/jdk' });
  assert.deepEqual(configuration('dev', ':memory:', optedIn).routing?.routes.command, ['primary']);
  assert.throws(() => configuration('dev', ':memory:', { ...optedIn, OLYMPUS_MODEL: 'x' }));
  assert.equal(configuration('smoke', ':memory:', { ...optedIn, OLYMPUS_PROVIDERS_FILE: 'missing' }).routing, undefined);
});

test('only OS, JDK and approved runtime settings reach the Gradle child', () => {
  const safe = {
    JAVA_HOME: '/jdk', GRADLE_USER_HOME: '/cache', HOME: '/home', Path: '/usr/bin',
    SystemRoot: 'C:\\Windows', ComSpec: 'cmd.exe', TMP: '/tmp', LANG: 'en_US.UTF-8',
    OLYMPUS_PERFORMANCE: 'balanced', OLYMPUS_TARGET_MSPT: '38', OLYMPUS_INSTANCE_DIR: '/data',
  };
  const inherited = {
    ...safe, EXAMPLE_PROVIDER_SECRET: fakeKey, SOME_SESSION: fakeKey, GITHUB_TOKEN: fakeKey,
    SSH_AUTH_SOCK: '/socket', GRADLE_OPTS: fakeKey, JAVA_TOOL_OPTIONS: fakeKey,
    OLYMPUS_BRIDGE_TOKEN: fakeKey, OLYMPUS_OWNER_IDS: fakeKey, OLYMPUS_MODEL: 'x',
    NODE_OPTIONS: '--inspect', DYLD_INSERT_LIBRARIES: '/bad', _JAVA_OPTIONS: fakeKey,
  };
  assert.deepEqual(childEnvironment(inherited), safe);
});

test('official API request envelopes and usage are validated locally with fixed hosts and no redirects', async t => {
  const responses = {
    openai: { host: 'api.openai.com/v1/responses', json: plan },
    anthropic: {
      host: 'api.anthropic.com/v1/messages',
      json: { stop_reason: 'end_turn', role: 'assistant', content: [{ type: 'text', text }], usage },
    },
    moonshot: {
      host: 'api.moonshot.ai/v1/chat/completions',
      json: {
        choices: [{ finish_reason: 'stop', message: { role: 'assistant', content: text } }],
        usage: { prompt_tokens: 33, completion_tokens: 12 },
      },
    },
  };
  for (const service of ['openai', 'anthropic', 'moonshot'] as const) {
    const { host, json } = responses[service];
    const calls: { url: string; request: RequestInit }[] = [];
    const mock = t.mock.method(globalThis, 'fetch', async (url: string, request: RequestInit) => {
      calls.push({ url, request });
      return Response.json(json);
    });
    const provider = new ApiProvider({ ...example, service }, credential);
    assert.equal(await provider.checkAvailability(), true);
    assert.equal(calls.length, 0);
    const signal = new AbortController().signal;
    assert.deepEqual(await provider.generateStructuredPlan(input, signal), action);
    await assert.rejects(provider.generateStructuredPlan(input, signal), /budget/);
    assert.equal(await provider.checkAvailability(), false);
    assert.equal(calls.length, 1);
    const call = calls[0];
    assert.ok(call);
    assert.equal(call.url, 'https://' + host);
    assert.equal(call.request.redirect, 'error');
    assert.equal(call.request.method, 'POST');
    const headers = new Headers(call.request.headers);
    if (service === 'anthropic') assert.equal(headers.get('x-api-key'), fakeKey);
    else assert.equal(headers.get('authorization'), 'Bearer ' + fakeKey);
    const body = String(call.request.body);
    assert.match(body, /512/u);
    assert.ok(!body.includes('a secret') && !body.includes(fakeKey));
    if (service === 'openai') assert.match(body, /"store":false/u);
    const status = provider.getUsageStatus();
    assert.equal(status.inputTokens, 33);
    assert.equal(status.outputTokens, 12);
    assert.equal(status.requestsRemaining, 0);
    assert.ok(!JSON.stringify(status).includes(fakeKey));
    mock.mock.restore();
  }
});

test('only authorized ambiguous requests reach a configured API, with no memory, IDs or concurrent overspend', async t => {
  const payloads: string[] = [];
  t.mock.method(globalThis, 'fetch', async (_: string, request: RequestInit) => {
    payloads.push(String(request.body));
    return Response.json(plan);
  });
  const engine = new OlympusEngine({ ...config, queue: { minIntervalMs: 0, concurrency: 2 } }, credential);
  t.after(() => engine.close());
  engine.remember({ ...scope, category: 'semantic', source: 'somebody', text: 'Private facts', confidence: 1, importance: 1 });
  await assert.rejects(engine.interpretCommand({ ...command(), ownerId: randomUUID() }));
  assert.equal((await engine.interpretCommand({ ...command(), instruction: 'collect logs' })).source, 'deterministic');
  assert.equal((await engine.generateDialogue(command())).source, 'fallback');
  assert.equal((await engine.interpretCommand({ ...command(), instruction: 'collect 9999 logs' })).source, 'fallback');
  assert.equal(payloads.length, 0);
  const [first, second] = await Promise.all([
    engine.interpretCommand(command()), engine.interpretCommand({ ...command(), instruction: 'wood for the house?' }),
  ]);
  assert.equal(first.source, 'api');
  assert.deepEqual(first.action, action);
  assert.equal(second.source, 'fallback');
  assert.equal(payloads.length, 1);
  for (const secret of ['Private facts', ownerId, scope.worldId, scope.agentId, fakeKey]) {
    assert.ok(!payloads[0]?.includes(secret));
  }
});

test('rate limits and refused output trigger safe fallback without retrying a paid call', async t => {
  const mock = t.mock.method(globalThis, 'fetch', async () =>
    new Response(null, { status: 429, headers: { 'retry-after': '120' } }));
  const provider = new ApiProvider({ ...example, maxRequests: 3 }, credential);
  await assert.rejects(provider.generateStructuredPlan(input, new AbortController().signal), /unavailable/);
  assert.ok(provider.getUsageStatus().cooldownMs > 110_000);
  await assert.rejects(provider.generateStructuredPlan(input, new AbortController().signal), /unavailable/);
  assert.equal(mock.mock.callCount(), 1);
  const engine = new OlympusEngine(config, credential);
  t.after(() => engine.close());
  assert.equal((await engine.interpretCommand(command())).source, 'fallback');
  assert.equal(engine.getUsageStatus().queue.retries, 0);
  assert.equal(mock.mock.callCount(), 2);
  mock.mock.restore();
  t.mock.method(globalThis, 'fetch', async () => Response.json({ ...plan, output: [{ type: 'function_call' }] }));
  const other = new ApiProvider(example, credential);
  await assert.rejects(other.generateStructuredPlan(input, new AbortController().signal), /invalid_response/);
});
