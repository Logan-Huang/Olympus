import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { mkdtempDisposableSync, readFileSync, writeFileSync } from 'node:fs';
import { get } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test, type TestContext } from 'node:test';
import { OlympusEngine, type OwnerCommand } from '../src/index.js';
import { consoleId } from '../src/launcher.js';
import { accessToken, signIn, signOut } from '../src/plan-identity.js';
import { issuer, resource } from '../src/plan-login.js';
import { ChatPlan, catalog } from '../src/plan-provider.js';
import { PlanStore } from '../src/plan-storage.js';
import { slotId } from '../src/profiles.js';

function vault() {
  let key: string | null = null;
  return { async getPassword() { return key; }, async setPassword(value: string) { key = value; } };
}
const fixture = () => mkdtempDisposableSync(join(tmpdir(), 'olympus-plan-'));

test('encrypted plan registrations survive restart and reject corruption, missing keys or concurrent writes', async () => {
  using dir = fixture();
  const secret = vault();
  let host: string;
  {
    await using store = await PlanStore.open(dir.path, secret);
    host = store.data.host;
    store.data.accounts.push({ clientId: 'oaiapp_a', sub: 'only-person', email: 'test@example.com' });
    store.save();
    await assert.rejects(PlanStore.open(dir.path, secret));
  }
  const file = join(dir.path, 'plan', 'accounts.bin');
  const ciphertext = readFileSync(file);
  assert.equal(ciphertext.includes('only-person'), false);
  {
    await using store = await PlanStore.open(dir.path, secret);
    assert.equal(store.data.host, host);
    assert.equal(store.data.accounts[0]?.sub, 'only-person');
  }
  await assert.rejects(PlanStore.open(dir.path, vault()));
  ciphertext.writeUInt8(ciphertext.readUInt8(29) ^ 1, 29);
  writeFileSync(file, ciphertext);
  await assert.rejects(PlanStore.open(dir.path, secret));
});

function loopback(url: string) {
  assert.match(url, /^http:\/\/127\.0\.0\.1:\d+\//u);
  return new Promise<{ location?: string | undefined; status?: number | undefined }>((resolve, reject) => {
    get(url, { agent: false }, response => {
      response.resume();
      resolve({ status: response.statusCode, location: response.headers.location });
    }).once('error', reject);
  });
}

const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const encoded = (value: unknown) => Buffer.from(JSON.stringify(value)).toString('base64url');
const scopes = 'openid email profile offline_access chatgpt.tokens.use.direct resource.invoke';

function identity(t: TestContext, store: PlanStore) {
  const setup = { code: 'code', id: 'oaiapp_a', nonce: '', sub: 'subject', issuer, scopes,
    audience: 'oaiapp_a', badSignature: false, returning: false, saved: false, expires: 1 };
  let params = new URLSearchParams();
  let exchanges = 0, refreshes = 0, revokes = 0;
  const browser = async (address: string) => {
    const start = await loopback(address);
    assert.equal(start.status, 302);
    const url = new URL(start.location ?? '');
    assert.equal(url.origin + url.pathname, issuer + '/api/accounts/authorize');
    params = url.searchParams;
    assert.equal(params.get('client_id'), setup.returning ? 'oaiapp_a' : 'dynamic_agent_client');
    assert.equal(params.get('agent_name_hint'), setup.returning ? null : 'Olympus');
    assert.equal(params.has('id_token_hint'), setup.saved);
    assert.equal(params.get('resource'), resource);
    assert.equal(params.get('ext_agent_host_id'), store.data.host);
    assert.equal(params.get('code_challenge_method'), 'S256');
    const callback = params.get('redirect_uri');
    assert.ok(callback);
    assert.equal((await loopback(callback + '?error=access_denied&state=bogus')).status, 400);
    await loopback(callback + '?' + new URLSearchParams({
      state: params.get('state') ?? '', code: setup.code, ...(setup.id ? { client_id: setup.id } : {}),
    }));
  };
  t.mock.method(globalThis, 'fetch', async (url: string, request: RequestInit) => {
    assert.equal(request.redirect, 'error');
    if (url === issuer + '/.well-known/jwks.json') {
      return Response.json({ keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'key' }] });
    }
    assert.ok(request.body instanceof URLSearchParams);
    const body = request.body;
    assert.equal(body.get('client_id'), 'oaiapp_a');
    if (url === issuer + '/api/accounts/oauth/revoke') {
      revokes++;
      assert.equal(body.get('token_type_hint'), 'refresh_token');
      assert.equal(body.get('token'), 'rotated');
      return new Response(null, { status: revokes === 1 ? 503 : 200 });
    }
    assert.equal(url, issuer + '/api/accounts/oauth/token');
    assert.equal(body.get('resource'), resource);
    if (body.get('grant_type') === 'refresh_token') {
      refreshes++;
      assert.equal(body.has('scope'), false);
      assert.equal(body.get('refresh_token'), 'original');
      return Response.json({ token_type: 'Bearer', access_token: 'new', refresh_token: 'rotated', expires_in: 3600 });
    }
    exchanges++;
    assert.equal(body.get('code'), 'code');
    assert.equal(body.get('redirect_uri'), params.get('redirect_uri'));
    assert.equal(createHash('sha256').update(body.get('code_verifier') ?? '').digest('base64url'), params.get('code_challenge'));
    const signed = encoded({ alg: 'RS256', kid: 'key' }) + '.' + encoded({
      iss: setup.issuer, sub: setup.sub, aud: setup.audience, nonce: setup.nonce || params.get('nonce'),
      email: 'test@example.com', exp: Math.floor(Date.now() / 1000) + 180,
    });
    const signature = sign('RSA-SHA256', Buffer.from(signed), privateKey).toString('base64url');
    return Response.json({ token_type: 'Bearer', access_token: 'first', refresh_token: 'original', scope: setup.scopes,
      id_token: signed + '.' + (setup.badSignature ? 'invalid' : signature), expires_in: setup.expires });
  });
  return { browser, setup, calls: () => ({ exchanges, refreshes, revokes }) };
}

test('loopback PKCE uses issued client ID, serializes refreshes, revokes and reuses registration', async t => {
  using dir = fixture();
  await using store = await PlanStore.open(dir.path, vault());
  const f = identity(t, store);
  const account = await signIn(store, undefined, f.browser);
  const access = accessToken(store, account);
  const signal = new AbortController().signal;
  assert.deepEqual(await Promise.all([access(signal), access(signal)]), ['new', 'new']);
  assert.equal(await signOut(store, account), true);
  assert.equal(account.credentials, undefined);
  await assert.rejects(access(signal));
  Object.assign(f.setup, { id: '', returning: true });
  await signIn(store, account, f.browser);
  assert.equal(store.data.accounts.length, 1);
  assert.deepEqual(f.calls(), { exchanges: 2, refreshes: 1, revokes: 2 });
});

test('rejects callback and account substitution, missing grants, wrong issuer, audience, nonce or signature', async t => {
  using dir = fixture();
  await using store = await PlanStore.open(dir.path, vault());
  const f = identity(t, store);
  const initial = { ...f.setup };
  for (const fields of [{ id: '' }, { id: 'dynamic_agent_client' }, { issuer: 'unknown' }, { scopes: 'openid' },
    { nonce: 'different' }, { audience: 'other' }, { badSignature: true }]) {
    Object.assign(f.setup, initial, fields);
    await assert.rejects(signIn(store, undefined, f.browser));
    assert.deepEqual(store.data.accounts, []);
  }
  Object.assign(f.setup, initial);
  const account = await signIn(store, undefined, f.browser);
  Object.assign(f.setup, { id: 'oaiapp_other', returning: true, saved: true });
  await assert.rejects(signIn(store, account, f.browser));
  Object.assign(f.setup, { id: '', sub: 'someone-else' });
  await assert.rejects(signIn(store, account, f.browser));
  assert.equal(account.sub, 'subject');
  assert.equal(f.calls().exchanges, 7);
});

const request = (slot: string): OwnerCommand => ({
  requestId: randomUUID(), ownerId: consoleId, instruction: 'Hi',
  observation: { agentId: slotId(slot), worldId: randomUUID(), alias: slot, health: 20, food: 20,
    allowedActions: ['wait', 'speak', 'collect_logs', 'design'], inventory: { apple: 3 },
    team: [{ alias: 'Atlas', task: 'craft' }, { alias: 'Hermes', task: 'idle' }] },
});
const reply = { type: 'speak', text: 'Hello!' };
function completed(action: unknown, extra: unknown[] = []) {
  const message = { type: 'message', role: 'assistant', content: [{ type: 'output_text', text: JSON.stringify({ action }) }] };
  const event = { type: 'response.completed', response: { status: 'completed', output: [message, ...extra] } };
  return new Response('data: ' + JSON.stringify(event) + '\r\n\r\ndata: [DONE]\n\n',
    { headers: { 'content-type': 'text/event-stream' } });
}

test('interactive plan uses a private allowlisted input, only chosen slots, console and tasks, with one shared launch cap', async t => {
  const extraOwner = randomUUID();
  const token = async () => 'synthetic';
  const plan = new ChatPlan(consoleId, new Map([['Atlas', 'a'], ['Hermes', 'b']]), 2, token);
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId, extraOwner],
    queue: { minIntervalMs: 0 } }, undefined, plan);
  t.after(() => engine.close());
  const calls: string[] = [];
  const design = { type: 'design', style: 'watchtower', width: 7, depth: 7, wood: 'oak', turns: -1 };
  t.mock.method(globalThis, 'fetch', async (url: string, request: RequestInit) => {
    assert.equal(new Headers(request.headers).get('authorization'), 'Bearer synthetic');
    assert.equal(request.redirect, 'error');
    if (url === resource + '/models') {
      return Response.json({ models: [{ slug: 'a', display_name: 'Model A', visibility: 'list' },
        { slug: 'b', display_name: 'Model B', visibility: 'hidden' }] });
    }
    assert.equal(url, resource + '/responses');
    const data = JSON.parse(String(request.body));
    assert.deepEqual(Object.keys(data).sort(), ['input', 'instructions', 'model', 'store', 'stream']);
    assert.equal(data.stream, true);
    assert.equal(data.store, false);
    const facts = JSON.parse(data.input[0].content);
    assert.deepEqual(Object.keys(facts).sort(), data.model === 'a' ? ['alias', 'instruction', 'team'] : ['alias', 'instruction']);
    calls.push(data.model);
    return completed(data.model === 'a' ? reply : design);
  });
  assert.deepEqual((await catalog(token)).map(row => row.slug), ['a']);
  await assert.rejects(engine.generateDialogue({ ...request('Atlas'), ownerId: extraOwner }), /Unauthorized/);
  assert.equal((await engine.interpretCommand(request('Atlas'))).source, 'deterministic');
  assert.equal((await engine.generateDialogue(request('Ares'))).source, 'deterministic');
  assert.equal(engine.allowsSituation(slotId('Atlas')), false);
  const dialogue = await engine.generateDialogue(request('Atlas'));
  assert.equal(dialogue.source, 'chatgpt');
  assert.deepEqual(dialogue.action, reply);
  assert.deepEqual((await engine.designArchitecture({ ...request('Hermes'), instruction: 'Design a watchtower' })).action, design);
  assert.equal((await engine.generateDialogue(request('Atlas'))).source, 'fallback');
  assert.deepEqual(calls, ['a', 'b']);
});

test('plan declines automation, tools, gameplay actions, excess output and HTTP error retries', async t => {
  let count = 0;
  const alerts: string[] = [];
  const plan = new ChatPlan(consoleId, new Map([['Atlas', 'a']]), 10, async () => 'fixture', issue => alerts.push(issue));
  assert.throws(() => plan.provider('unassigned'));
  const provider = plan.provider('a');
  const input = { context: '', remoteContext: '{}', memories: [], task: 'dialogue' as const };
  const signal = new AbortController().signal;
  t.mock.method(globalThis, 'fetch', async () => {
    count++;
    if (count === 1) return completed(reply, [{ type: 'function_call' }]);
    if (count === 2) return completed({ type: 'collect_logs', count: 10 });
    if (count === 3) return completed({ type: 'speak', text: 'x'.repeat(600_000) });
    return new Response('No more', { status: 429, headers: { 'retry-after': '120' } });
  });
  await assert.rejects(provider.generateStructuredPlan({ ...input, task: 'situation' }, signal));
  for (let n = 0; n < 5; n++) await assert.rejects(provider.generateStructuredPlan(input, signal));
  assert.equal(count, 4);
  assert.deepEqual(alerts, ['limit']);
  assert.ok((provider.getUsageStatus().cooldownMs ?? 0) > 119000);
  assert.equal(provider.getUsageStatus().completed, 0);
});
