import assert from 'node:assert/strict';
import { createHmac, randomBytes, randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { connect } from 'node:net';
import { createInterface } from 'node:readline';
import { test, type TestContext } from 'node:test';
import { designLimits, listenBridge, OlympusEngine, type Bridge, type OwnerCommand } from '../src/index.js';
import { configuration } from '../src/launcher.js';

const ownerId = '00000000-0000-4000-8000-000000000001';
const scope = { worldId: randomUUID(), agentId: randomUUID() };
const command: OwnerCommand = {
  ownerId, requestId: randomUUID(), instruction: 'gather 3 logs',
  observation: { ...scope, alias: 'Atlas', health: 20, food: 20, allowedActions: ['collect_logs', 'speak'] },
};
const ping = JSON.stringify({ type: 'ping' }) + '\n';

async function fixture(t: TestContext) {
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [ownerId] });
  const bridge = await listenBridge(engine);
  t.after(async () => { await bridge.close(); engine.close(); });
  return { bridge, engine };
}

function proofs(bridge: Bridge) {
  const nonce = randomBytes(32).toString('hex');
  const sign = (prefix: string) => createHmac('sha256', Buffer.from(bridge.token, 'ascii'))
    .update(prefix + ':' + nonce, 'utf8').digest('hex');
  return {
    hello: { type: 'hello', version: 1, nonce, proof: sign('java') },
    ready: { type: 'ready', version: 1, proof: sign('node') },
  };
}

async function client(bridge: Bridge) {
  const socket = connect({ host: '127.0.0.1', port: bridge.port });
  socket.setTimeout(3000, () => socket.destroy(new Error('No bridge response')));
  const lines = createInterface({ input: socket })[Symbol.asyncIterator]();
  await once(socket, 'connect');
  assert.equal(socket.remoteAddress, '127.0.0.1');
  return {
    socket,
    send(input: object) { socket.write(JSON.stringify(input) + '\n'); },
    async read(): Promise<unknown> {
      const line = await lines.next();
      return line.done ? undefined : JSON.parse(line.value);
    },
  };
}

async function authenticate(bridge: Bridge) {
  const { hello, ready } = proofs(bridge);
  const connection = await client(bridge);
  connection.send(hello);
  assert.deepEqual(await connection.read(), ready);
  return { ...connection, hello };
}

test('smoke configuration refuses real owners or inference, development requires UUIDs', () => {
  const extra = randomUUID();
  const env = { OLYMPUS_OWNER_IDS: ownerId + ', ' + extra, OLYMPUS_MODEL: 'installed' };
  const database = ':memory:';
  assert.deepEqual(configuration('smoke', database, env), { ownerIds: [ownerId], database });
  assert.deepEqual(configuration('dev', database, {}), { ownerIds: [ownerId], database });
  assert.deepEqual(configuration('dev', database, env),
    { ownerIds: [ownerId, extra], database, ollama: { model: 'installed' } });
  assert.throws(() => configuration('dev', database, { OLYMPUS_OWNER_IDS: 'Steve' }));
});

test('handshake is mutual, versioned, role-separated, strict and resistant to replay', async t => {
  const { bridge } = await fixture(t);
  assert.match(bridge.token, /^[0-9a-f]{64}$/u);
  const first = await authenticate(bridge);
  const { hello, ready } = proofs(bridge);
  for (const invalid of [
    { type: 'request', request: command }, { type: 'hello', version: 1, token: bridge.token },
    first.hello, { ...hello, version: 2 }, { ...hello, extra: 1 }, { ...hello, proof: ready.proof },
    { ...hello, proof: '0'.repeat(64) }, { ...hello, proof: 'wrong' },
  ]) {
    const attempt = await client(bridge);
    attempt.send(invalid);
    assert.equal(await attempt.read(), undefined);
  }
  first.socket.write(ping);
  assert.deepEqual(await first.read(), { type: 'pong' });
  const replacement = await authenticate(bridge);
  assert.equal(await first.read(), undefined);
  replacement.socket.end();
});

test('fragmented UTF-8, multiple frames and verified outcome become one attributable memory', async t => {
  const { bridge, engine } = await fixture(t);
  const peer = await authenticate(bridge);
  const request = { ...command, instruction: 'Say Hello, 世界!' };
  const payload = Buffer.from(JSON.stringify({ type: 'request', request }) + '\n');
  const boundary = payload.indexOf('世') + 1;
  peer.socket.write(payload.subarray(0, boundary));
  peer.socket.write(payload.subarray(boundary));
  const ref = { ...scope, requestId: request.requestId };
  assert.deepEqual(await peer.read(), {
    type: 'proposal', proposal: { ...ref, source: 'deterministic', action: { type: 'speak', text: 'Hello, 世界!' } },
  });
  assert.deepEqual(engine.recall({ ...scope, query: '' }), []);
  const outcome = { ...ref, status: 'succeeded', detail: 'Message delivered' };
  const line = JSON.stringify({ type: 'outcome', outcome }) + '\n';
  peer.socket.write(line + line + ping);
  assert.deepEqual(await peer.read(), { type: 'pong' });
  const memories = engine.recall({ ...scope, query: 'delivered' });
  assert.equal(memories.length, 1);
  assert.equal(memories[0]?.source, 'server:' + request.requestId);
  assert.equal(memories[0]?.occurrences, 1);
  peer.socket.end();
});

test('player speech crosses the authenticated bridge without granting management rights', async t => {
  const { bridge } = await fixture(t);
  const peer = await authenticate(bridge);
  const request = { ...command, ownerName: 'Visitor', ownerId: randomUUID(), instruction: 'hello',
    observation: { ...command.observation, allowedActions: ['speak','wait'] } };
  peer.send({ type:'playerChat', request });
  assert.deepEqual(await peer.read(), { type:'proposal', proposal:{ ...scope, requestId:request.requestId,
    source:'deterministic', action:{ type:'speak', text:"Hey! How's it going?" } } });
  for (const type of ['dialogue','architecture','request']) {
    peer.send({ type, request });
    assert.deepEqual(await peer.read(), { type:'error', requestId:request.requestId, reason:'unauthorized' });
  }
  peer.socket.destroy();
});

test('authorized peer receives bounded error codes without reflected payload or secrets', async t => {
  const { bridge } = await fixture(t);
  const peer = await authenticate(bridge);
  const { requestId } = command;
  for (const [request, reason] of [
    [{ ...command, instruction: '/op Nobody' }, 'invalid'],
    [{ ...command, ownerId: randomUUID() }, 'unauthorized'],
    [{ ...command, nested: { token: bridge.token } }, 'invalid'],
  ]) {
    peer.send({ type: 'request', request });
    assert.deepEqual(await peer.read(), { type: 'error', requestId, reason });
  }
  peer.send({ type: 'request', request: command });
  assert.deepEqual(await peer.read(), {
    type: 'proposal',
    proposal: { ...scope, requestId, source: 'deterministic', action: { type: 'collect_logs', count: 3 } },
  });
  peer.send({ type: 'request', request: { ...command, instruction: 'wait' } });
  assert.deepEqual(await peer.read(), { type: 'error', requestId, reason: 'conflict' });
  peer.socket.end();
});

test('no recovery within sessions after malformed framing, invalid UTF-8, unbound outcome or oversized input', async t => {
  const { bridge, engine } = await fixture(t);
  const badOutcome = { ...scope, requestId: command.requestId, status: 'succeeded', detail: 'Invented' };
  for (const invalid of [
    Buffer.from([0xc3, 0x28, 0x0a]), 'not json\n', 'x'.repeat(designLimits.frame + 1),
    '{"type":"ping","extra":"junk"}\n', JSON.stringify({ type: 'outcome', outcome: badOutcome }) + '\n',
  ]) {
    const peer = await authenticate(bridge);
    peer.socket.write(invalid);
    assert.equal(await peer.read(), undefined);
  }
  const peer = await authenticate(bridge);
  peer.socket.write(ping.trim().padEnd(designLimits.frame) + '\n');
  assert.deepEqual(await peer.read(), { type: 'pong' });
  peer.socket.end();
  assert.deepEqual(engine.recall({ ...scope, query: '' }), []);
});

test('a conflicting repeat report is ignored without closing the link, an unknown outcome still closes it', async t => {
  const { bridge, engine } = await fixture(t);
  const warnings = t.mock.method(console, 'warn', () => {});
  const peer = await authenticate(bridge);
  peer.send({ type: 'request', request: { ...command, instruction: 'Say hello' } });
  await peer.read();
  // Another player waits for its own answer throughout.
  let waiting: AbortSignal | undefined;
  t.mock.method(engine, 'interpretCommand', async (_: OwnerCommand, signal: AbortSignal) => {
    waiting = signal;
    await once(signal, 'abort');
    throw new Error('cancelled');
  });
  const other = { ...command, requestId: randomUUID(), observation: { ...command.observation, agentId: randomUUID() } };
  peer.send({ type: 'request', request: other });

  const experience = { ...scope, eventId: randomUUID(), skill: 'road', status: 'failed', detail: 'missing shovel',
    dimension: 'minecraft:overworld', x: 10, y: 64, z: 10, team: [] };
  const outcome = { ...scope, requestId: command.requestId, status: 'succeeded', detail: 'Message delivered' };
  for (const repeat of [{}, {}, { x: 11 }, { status: 'succeeded', detail: 'finished the road' }])
    peer.send({ type: 'experience', experience: { ...experience, ...repeat } });
  for (const repeat of [{}, {}, { status: 'failed' }, { detail: 'Something else' }])
    peer.send({ type: 'outcome', outcome: { ...outcome, ...repeat } });
  peer.send({ type: 'ping' });
  assert.deepEqual(await peer.read(), { type: 'pong' });
  assert.equal(waiting?.aborted, false);

  // The first report of each stands, once.
  const memories = engine.recall({ ...scope, query: '' });
  assert.equal(memories.length, 2);
  assert.ok(memories.every(m => m.occurrences === 1));
  assert.ok(memories.some(m => m.text === 'road failed near minecraft:overworld 10 64 10. missing shovel'));
  assert.ok(memories.some(m => m.text === 'Message delivered'));
  const lines = warnings.mock.calls.map(call => String(call.arguments[0]));
  assert.equal(lines.length, 4);
  assert.ok(lines.every(line => line.startsWith('event=report_conflict ') && !/shovel|road|Something/u.test(line)));

  // Another player's name on a known request is an unknown proposal, not a repeat.
  peer.send({ type: 'outcome', outcome: { ...outcome, agentId: other.observation.agentId } });
  assert.equal(await peer.read(), undefined);
  assert.equal(waiting?.aborted, true);
});

test('cancel and disconnect abort pending work with no stale replies', async t => {
  const { bridge, engine } = await fixture(t);
  const signals: AbortSignal[] = [];
  t.mock.method(engine, 'interpretCommand', async (_: OwnerCommand, signal: AbortSignal) => {
    signals.push(signal);
    await once(signal, 'abort');
    throw new Error('cancelled');
  });
  const peer = await authenticate(bridge);
  const request = JSON.stringify({ type: 'request', request: command }) + '\n';
  const cancel = JSON.stringify({ type: 'cancel', requestId: command.requestId }) + '\n';
  peer.socket.write(request + request + cancel + request + ping);
  assert.deepEqual(await peer.read(), { type: 'error', requestId: command.requestId, reason: 'busy' });
  assert.deepEqual(await peer.read(), { type: 'pong' });
  assert.equal(signals.length, 2);
  assert.equal(signals[0]?.aborted, true);
  const signal = signals[1];
  assert.ok(signal && !signal.aborted);
  const disconnected = once(signal, 'abort', { signal: AbortSignal.timeout(2000) });
  peer.socket.end();
  await disconnected;
  assert.equal(await peer.read(), undefined);
});

test('dialogue requests cannot authorize physical actions and events require an enabled profile', async t => {
  const { bridge } = await fixture(t);
  const peer = await authenticate(bridge);
  const request = { ...command, requestId: randomUUID() };
  peer.send({ type: 'dialogue', request });
  // Words are the only thing a conversation can produce, with or without a model.
  const said = await peer.read() as { type: string; proposal: { action: { type: string }; source: string; requestId: string } };
  assert.equal(said.type, 'proposal');
  assert.equal(said.proposal.requestId, request.requestId);
  assert.equal(said.proposal.action.type, 'speak');
  assert.equal(said.proposal.source, 'fallback');
  const event = { requestId: randomUUID(), trigger: 'opportunity', observation: command.observation };
  peer.send({ type: 'situation', request: { ...event, instruction: 'gather 64 logs' } });
  assert.deepEqual(await peer.read(), { type: 'error', requestId: event.requestId, reason: 'invalid' });
  peer.send({ type: 'situation', request: event });
  assert.deepEqual(await peer.read(), { type: 'error', requestId: event.requestId, reason: 'internal' });
  peer.socket.end();
});

test('a trusted event can be evaluated once in the autonomous profile without external access', async t => {
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [ownerId], agents: {
    [scope.agentId]: { autonomy: 'autonomous', traits: [], specialty: 'scouting', goals: [] },
  } });
  const bridge = await listenBridge(engine);
  t.after(async () => { await bridge.close(); engine.close(); });
  const peer = await authenticate(bridge);
  const request = { requestId: randomUUID(), trigger: 'task_completed', observation: command.observation };
  for (let attempt = 0; attempt < 2; attempt++) {
    peer.send({ type: 'situation', request });
    assert.deepEqual(await peer.read(), { type: 'proposal', proposal: {
      ...scope, requestId: request.requestId, action: { type: 'wait' }, source: 'fallback',
    } });
  }
  peer.socket.end();
});

test('dedicated architecture frame only provides validated previews and enforces watchtower dimensions', async t => {
  const { bridge } = await fixture(t);
  const peer = await authenticate(bridge);
  for (const [instruction, expected] of [
    ['Design an oak watchtower', { type: 'design', style: 'watchtower', width: 7, depth: 7, turns: -1, wood: 'oak' }],
    ['Design a 5x5 watchtower', { type: 'wait' }],
    ['Design a Forest House in dark oak facing west',
      { type: 'design', style: 'lodge', width: 15, depth: 9, turns: 3, wood: 'dark_oak' }],
    ['Design a 7x7 Forest House', { type: 'wait' }],
    ['Design a spacious Nordic longhouse in spruce 7x6, rotate 90',
      { type: 'design', style: 'nordic', width: 7, depth: 6, turns: 1, wood: 'spruce' }],
    ['collect 3 logs', { type: 'wait' }],
  ] as const) {
    const requestId = randomUUID();
    peer.send({ type: 'architecture', request: { ...command, instruction, requestId,
      observation: { ...command.observation, allowedActions: ['design', 'wait'] } } });
    assert.deepEqual(await peer.read(), { type: 'proposal', proposal: {
      ...scope, requestId, source: expected.type === 'wait' ? 'fallback' : 'deterministic', action: expected,
    } });
  }
  peer.socket.end();
});
