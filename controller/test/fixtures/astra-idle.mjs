// Deliberately slow loopback test. Neither an account nor a real model is used.
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { cottageExample } from '../../build/src/architect.js';
import { consoleId } from '../../build/src/contracts.js';
import { studioDraft } from '../../build/src/desktop-plan.js';
import { ChatPlan } from '../../build/src/plan-provider.js';
import { slots } from '../../build/src/profiles.js';

const idle = 310_000;
const model = 'gpt-6.3-astra';
const text = ['SCHEM 9 9 Pine Hall', ...cottageExample.strokes, 'END'].join('\n');
const message = { type: 'message', role: 'assistant', content: [{ type: 'output_text', text }] };
const done = { type: 'response.completed', response: { status: 'completed', output: [message] } };
const timers = [];
const server = createServer((req, res) => {
  req.resume();
  res.setHeader('content-type', 'text/event-stream');
  if (req.url === '/body') res.write('data: {"type":"response.created"}\n\n');
  timers.push(setTimeout(() => res.end('data: ' + JSON.stringify(done) + '\n\n'), idle));
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
const local = 'http://127.0.0.1:' + server.address().port;
const realFetch = globalThis.fetch;
const paths = ['/headers', '/body'];
globalThis.fetch = (_, init) => {
  assert.ok(init.dispatcher);
  const path = paths.shift();
  assert.ok(path);
  return realFetch(local + path, { ...init, signal: AbortSignal.any([init.signal, AbortSignal.timeout(idle + 15_000)]) });
};
try {
  const start = performance.now();
  const results = await Promise.all([1, 2].map(() => {
    const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), 1, async () => 'fixture', undefined, true);
    return studioDraft(plan, 'Studio draft Custom 9x9 · A small home · Drawing');
  }));
  assert.equal(paths.length, 0);
  for (const result of results) assert.match(result, /^Astra .*Pine Hall/);
  console.log('Both delayed Studio previews passed after %d ms', Math.round(performance.now() - start));
} finally {
  globalThis.fetch = realFetch;
  for (const timer of timers) clearTimeout(timer);
  server.close();
  server.closeAllConnections();
}
