import { randomUUID } from 'node:crypto';
import { rename, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { OlympusEngine } from './engine.js';
import { defaults } from './profiles.js';

const roster = Object.keys(defaults());

/**
 * Local read model. Cache unchanged bios and omit owner commands, model text and arbitrary notes. The one
 * exception is the bounded list of unanswered public chat with its local category and label (ADR 0023).
 */
export class MemoryPublisher implements AsyncDisposable {
  private readonly timer: NodeJS.Timeout;
  private readonly cache = new Map<string, object>();
  private world: string | undefined;
  private saving: Promise<void> | undefined;
  private warned = false;

  constructor(private readonly engine: OlympusEngine, private readonly directory: string) {
    this.timer = setInterval(() => { void this.publish(); }, 2_000);
    this.timer.unref();
  }

  readonly observe = (worldId: string, agentId?: string) => {
    if (agentId === undefined) {
      this.world = worldId;
      this.cache.clear();
    } else if (this.world === worldId) {
      this.cache.delete(agentId);
    }
  };

  async publish() {
    if (!this.world || this.saving) return this.saving;
    this.saving = this.save(this.world).then(() => { this.warned = false; }).catch(() => {
      if (!this.warned) console.warn('Unable to update the local memory snapshot.');
      this.warned = true;
    }).finally(() => { this.saving = undefined; });
    return this.saving;
  }

  private async save(worldId: string) {
    for (const id of roster) {
      if (this.cache.has(id)) continue;
      const { profile, skills, teammates, mood, recent } = this.engine.biography(worldId, id);
      if (!profile) continue;
      const { specialty, goals, traits } = profile;
      this.cache.set(id, { specialty, goals, traits, skills, teammates, mood, recent });
    }
    const agents = Object.fromEntries([...this.cache].map(([id, bio]) =>
      [id, { ...bio, inference: this.engine.agentInference(id) }]));
    // Recent unanswered public chat and its informational categories for the owner's desktop only.
    const data = JSON.stringify({ version: 1, timestamp: Date.now(), worldId,
      agents, ...this.engine.getUsageStatus(), chat: this.engine.chatTriage(worldId) });
    if (Buffer.byteLength(data) > 256 * 1024) throw new Error('Oversize memory snapshot');
    const target = join(this.directory, 'olympus-memory.json');
    const temp = join(this.directory, '.snapshot-' + randomUUID());
    try {
      await writeFile(temp, data, { flag: 'wx', mode: 0o600 });
      if (worldId === this.world) await rename(temp, target);
    } finally {
      await rm(temp, { force: true });
    }
  }

  async [Symbol.asyncDispose]() {
    clearInterval(this.timer);
    await this.saving;
    await this.publish();
  }
}
