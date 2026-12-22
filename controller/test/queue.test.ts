import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { test } from 'node:test';
import { InferenceError, InferenceQueue } from '../src/index.js';

test('priority scheduling is bounded, stable at equal priority, and coalesces shared work', async t => {
  const queue = new InferenceQueue<number>({ concurrency: 2, capacity: 5, minIntervalMs: 0 });
  t.after(() => queue.close());
  const gate = Promise.withResolvers<number>();
  const a = queue.submit('a', 1, () => gate.promise);
  const b = queue.submit('b', 1, () => gate.promise);
  const order: string[] = [];
  const run = (key: string, priority: number) => queue.submit(key, priority, async () => order.push(key));
  const pending = [run('background', 0), run('owner', 10), run('retry', 10), run('owner', 10)];
  await assert.rejects(run('overflow', 10), /capacity/);
  assert.equal(queue.status().active, 2);
  assert.equal(queue.status().waiting, 3);
  assert.equal(queue.status().deduplicated, 1);
  gate.resolve(42);
  assert.deepEqual(await Promise.all([a, b, ...pending]), [42, 42, 3, 1, 2, 1]);
  assert.deepEqual(order, ['owner', 'retry', 'background']);
});

test('cancelling a subscriber preserves other listeners; cancellation of the last aborts upstream', async t => {
  const queue = new InferenceQueue<number>({ minIntervalMs: 0 });
  t.after(() => queue.close());
  const gate = Promise.withResolvers<number>();
  const first = new AbortController();
  const second = new AbortController();
  let aborted = false;
  const one = queue.submit('a', 1, async signal => {
    signal.addEventListener('abort', () => {
      aborted = true;
      gate.reject(signal.reason);
    });
    return gate.promise;
  }, first.signal);
  const two = queue.submit('a', 1, async () => 10, second.signal);
  first.abort();
  await assert.rejects(one, { name: 'AbortError' });
  assert.equal(aborted, false);
  second.abort();
  await assert.rejects(two, { name: 'AbortError' });
  assert.equal(aborted, true);
  const next = await queue.submit('a', 1, async () => 99);
  assert.equal(next, 99);
  assert.equal(queue.status().consecutiveFailures, 0);
});

test('transient failures retry with backoff and a breaker fails fast then probes', async t => {
  const queue = new InferenceQueue<number>({
    retries: 2, backoffMs: 5, minIntervalMs: 0, failureLimit: 3, cooldownMs: 15,
  });
  t.after(() => queue.close());
  let attempts = 0;
  const fail = async () => { attempts++; throw new InferenceError('unavailable', true); };
  const start = performance.now();
  await assert.rejects(queue.submit('fail', 1, fail), /unavailable/);
  assert.ok(performance.now() - start >= 14);
  assert.equal(attempts, 3);
  assert.equal(queue.status().retries, 2);
  await assert.rejects(queue.submit('fail', 1, fail), /circuit_open/);
  await sleep(20);
  assert.equal(await queue.submit('probe', 1, async () => 7), 7);
  assert.equal(queue.status().consecutiveFailures, 0);
});

test('deadline includes queued time, shutdown rejects work without leaking unhandled promises', async () => {
  const queue = new InferenceQueue<number>({ timeoutMs: 20, minIntervalMs: 500 });
  const run = (signal: AbortSignal) => new Promise<number>((_resolve, reject) => {
    signal.addEventListener('abort', () => reject(signal.reason));
  });
  const promises = ['a', 'b'].map(key => assert.rejects(queue.submit(key, 1, run), /deadline/));
  await Promise.all(promises);
  assert.equal(queue.status().attempts, 1);
  assert.equal(queue.status().timeouts, 2);
  const pending = queue.submit('new', 1, run);
  queue.close();
  await assert.rejects(pending, /closed/);
  await assert.rejects(queue.submit('late', 1, run), /closed/);
});

test('provider downtime cannot open the circuit or block queued dialogue on a different route', async t => {
  const queue = new InferenceQueue<number>({ concurrency: 1, failureLimit: 1, minIntervalMs: 0, cooldownMs: 900 });
  t.after(() => queue.close());
  const gate = Promise.withResolvers<number>();
  const first = assert.rejects(queue.submit('same', 2, () => gate.promise, undefined, 'bad'), /unavailable/);
  const next = assert.rejects(queue.submit('other', 2, async () => 4, undefined, 'bad'), /circuit_open/);
  const healthy = queue.submit('same', 1, async () => 3, undefined, 'healthy');
  gate.reject(new InferenceError('unavailable'));
  await Promise.all([first, next]);
  assert.equal(await healthy, 3);
  await assert.rejects(queue.submit('other', 2, async () => 9, undefined, 'bad'), /circuit_open/);
  assert.equal(queue.status().deduplicated, 0);
});

test('a local budget refusal never counts as provider failure, even while a route recovers', async t => {
  const queue = new InferenceQueue<number>({ retries: 0, minIntervalMs: 0, failureLimit: 2, cooldownMs: 150 });
  t.after(() => queue.close());
  const refuse = async () => { throw new InferenceError('budget'); };
  const down = async () => { throw new InferenceError('unavailable'); };
  for (let i = 0; i < 4; i++) await assert.rejects(queue.submit('large', 1, refuse, undefined, 'shared'), /budget/);
  assert.equal(queue.status().consecutiveFailures, 0);
  assert.equal(await queue.submit('chat', 1, async () => 5, undefined, 'shared'), 5);
  // A refusal says nothing about the model, so it neither clears real failures nor ends a recovery probe.
  await assert.rejects(queue.submit('chat', 1, down, undefined, 'shared'), /unavailable/);
  await assert.rejects(queue.submit('large', 1, refuse, undefined, 'shared'), /budget/);
  await assert.rejects(queue.submit('chat', 1, down, undefined, 'shared'), /unavailable/);
  await assert.rejects(queue.submit('chat', 1, async () => 5, undefined, 'shared'), /circuit_open/);
  await sleep(170);
  await assert.rejects(queue.submit('large', 1, refuse, undefined, 'shared'), /budget/);
  assert.equal(queue.status().consecutiveFailures, 2);
  assert.equal(await queue.submit('chat', 1, async () => 6, undefined, 'shared'), 6);
  assert.equal(queue.status().consecutiveFailures, 0);
});
