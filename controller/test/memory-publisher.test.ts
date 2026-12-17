import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdtempDisposableSync, readFileSync, readdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { OlympusEngine } from '../src/index.js';
import { MemoryPublisher } from '../src/memory-publisher.js';
import { slotId } from '../src/profiles.js';

test('desktop feed is limited to the authenticated world and omits command and model text', async () => {
  using dir = mkdtempDisposableSync(join(tmpdir(), 'olympus-memory-'));
  const ownerId = randomUUID();
  const worldId = randomUUID();
  const agentId = slotId('Atlas');
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [ownerId] });
  try {
    await using publisher = new MemoryPublisher(engine, dir.path);
    await publisher.publish();
    assert.deepEqual(readdirSync(dir.path), []);
    publisher.observe(worldId);
    await publisher.publish();
    const read = () => readFileSync(join(dir.path, 'olympus-memory.json'), 'utf8');
    const before = JSON.parse(read());
    assert.equal(Object.keys(before.agents).length, 10);
    assert.equal(before.agents[agentId].mood, 'steady');
    const requestId = randomUUID();
    await engine.interpretCommand({ requestId, ownerId, instruction: 'say private reply',
      observation: { worldId, agentId, alias: 'Atlas', health: 20, food: 20, allowedActions: ['speak'] } });
    engine.recordOutcome({ worldId, agentId, requestId, status: 'succeeded', detail: 'private outcome' });
    engine.experience({ worldId, agentId, eventId: randomUUID(), skill: 'construction', status: 'succeeded',
      detail: 'Placed a door', team: [slotId('Athena')], x: 1, y: 64, z: 2, dimension: 'minecraft:overworld' });
    publisher.observe(worldId, agentId);
    await publisher.publish();
    assert.doesNotMatch(read(), /private|proposal|ownerId/u);
    const atlas = JSON.parse(read()).agents[agentId];
    assert.equal(atlas.recent[0].detail, 'Placed a door');
    assert.equal(atlas.teammates[0].trust, 2 / 3);
    assert.equal(atlas.skills[0].successes, 1);
    publisher.observe(randomUUID());
    await publisher.publish();
    assert.doesNotMatch(read(), /Placed a door/u);
    assert.deepEqual(readdirSync(dir.path), ['olympus-memory.json']);
  } finally { engine.close(); }
});
