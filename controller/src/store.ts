import { createHash, randomUUID } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import {
  CommandError, IdSchema, MemoryInputSchema, MemoryQuerySchema, MemorySchema, OutcomeSchema, ProposalSchema,
  type Memory, type MemoryInput, type MemoryQuery, type Outcome, type Proposal,
} from './contracts.js';

const APPLICATION = 0x4f4c5950; // OLYP
// One transaction per upgrade. Never change a migration already shipped.
const migrations = [
  `CREATE TABLE memories (
    seq INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, worldId TEXT NOT NULL, agentId TEXT NOT NULL,
    category TEXT NOT NULL, source TEXT NOT NULL, text TEXT NOT NULL, fingerprint TEXT NOT NULL,
    confidence REAL NOT NULL CHECK(confidence BETWEEN 0 AND 1),
    importance REAL NOT NULL CHECK(importance BETWEEN 0 AND 1),
    createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, occurrences INTEGER NOT NULL,
    retired INTEGER NOT NULL DEFAULT 0
  ) STRICT;
  CREATE UNIQUE INDEX active_fact ON memories(worldId,agentId,category,source,fingerprint) WHERE retired=0;
  CREATE INDEX personal ON memories(worldId,agentId,updatedAt DESC) WHERE retired=0;
  CREATE INDEX shared ON memories(worldId,updatedAt DESC) WHERE retired=0 AND category='settlement';
  CREATE VIRTUAL TABLE terms USING fts5(text,content='');
  CREATE TABLE commands (
    requestId TEXT NOT NULL, worldId TEXT NOT NULL, agentId TEXT NOT NULL,
    inputHash TEXT NOT NULL, proposal TEXT NOT NULL, outcome TEXT,
    createdAt INTEGER NOT NULL, finishedAt INTEGER,
    PRIMARY KEY(worldId,agentId,requestId)
  ) STRICT;`,
];

export function sha256(text: string): string {
  return createHash('sha256').update(text).digest('hex');
}

type Reference = Pick<Proposal, 'worldId' | 'agentId' | 'requestId'>;

export class Store {
  private readonly db: DatabaseSync;

  constructor(path: string) {
    this.db = new DatabaseSync(path, { timeout: 1000, allowExtension: false });
    try {
      this.transaction(() => {
        const app = this.db.prepare('PRAGMA application_id').get()?.['application_id'];
        const version = Number(this.db.prepare('PRAGMA user_version').get()?.['user_version']);
        if (app !== APPLICATION) {
          const occupied = this.db.prepare('SELECT 1 FROM sqlite_master LIMIT 1').get();
          if (app !== 0 || version !== 0 || occupied) throw new Error('Not an Olympus controller database');
          this.db.exec(`PRAGMA application_id=${APPLICATION}`);
        }
        if (version > migrations.length || version < 0) throw new Error('Unsupported database version');
        migrations.forEach((sql, index) => {
          if (index >= version) this.db.exec(`${sql} PRAGMA user_version=${index + 1}`);
        });
      });
      this.db.exec('PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL');
    } catch (error) {
      this.db.close();
      throw error;
    }
  }

  private transaction<T>(run: () => T): T {
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const result = run();
      this.db.exec('COMMIT');
      return result;
    } catch (error) {
      if (this.db.isTransaction) this.db.exec('ROLLBACK');
      throw error;
    }
  }

  private writeMemory(input: MemoryInput): string {
    const m = MemoryInputSchema.parse(input);
    const now = Date.now();
    const canonical = m.text.normalize('NFKC').trim().toLowerCase().replace(/\s+/gu, ' ');
    const row = this.db.prepare(`
      INSERT INTO memories (id,worldId,agentId,category,source,text,fingerprint,confidence,importance,
                            createdAt,updatedAt,occurrences)
      VALUES (?,?,?,?,?,?,?,?,?,?,?,1)
      ON CONFLICT (worldId,agentId,category,source,fingerprint) WHERE retired=0
      DO UPDATE SET updatedAt=excluded.updatedAt, occurrences=occurrences+1,
                    confidence=excluded.confidence, importance=excluded.importance
      RETURNING id,seq,occurrences
    `).get(randomUUID(), m.worldId, m.agentId, m.category, m.source, m.text, sha256(canonical),
           m.confidence, m.importance, now, now);
    if (!row) throw new Error('Memory could not be persisted');
    if (row['occurrences'] === 1) {
      this.db.prepare('INSERT INTO terms(rowid,text) VALUES (?,?)').run(Number(row['seq']), canonical);
    }
    return IdSchema.parse(row['id']);
  }

  remember(input: MemoryInput): string {
    return this.transaction(() => this.writeMemory(input));
  }

  correct(id: string, replacement: MemoryInput): string {
    return this.transaction(() => {
      const result = this.db.prepare(`
        UPDATE memories SET retired=1 WHERE id=? AND worldId=? AND agentId=? AND category=? AND retired=0
      `).run(IdSchema.parse(id), replacement.worldId, replacement.agentId, replacement.category);
      if (result.changes !== 1) throw new Error('No matching memory to correct');
      return this.writeMemory(replacement);
    });
  }

  recall(input: MemoryQuery): Memory[] {
    const { worldId, agentId, query, limit } = MemoryQuerySchema.parse(input);
    // Quoted alphanumeric tokens only. FTS operators in human text are never interpreted.
    const words = [...new Set(query.normalize('NFKC').toLowerCase().match(/[\p{L}\p{N}]+/gu))].slice(0, 16);
    const expression = words.map(w => '"' + w + '"').join(' OR ') || '""';
    const rows = this.db.prepare(`
      WITH visible AS NOT MATERIALIZED (
        SELECT rowid AS key,* FROM memories WHERE worldId=? AND retired=0
        AND (agentId=? OR category='settlement')
      ), relevant AS (
        SELECT key FROM visible WHERE key IN (SELECT rowid FROM terms WHERE terms MATCH ?)
        ORDER BY importance*confidence DESC,updatedAt DESC LIMIT 128
      ), recent AS (
        SELECT key FROM visible ORDER BY updatedAt DESC LIMIT 64
      )
      SELECT id,worldId,agentId,category,source,text,confidence,importance,
             createdAt,updatedAt,occurrences,0 AS score
      FROM visible WHERE key IN (SELECT key FROM relevant UNION SELECT key FROM recent)
    `).all(worldId, agentId, expression);
    const now = Date.now();
    return rows.map(row => {
      const memory = MemorySchema.parse(row);
      const tokens = new Set(memory.text.normalize('NFKC').toLowerCase().match(/[\p{L}\p{N}]+/gu));
      const coverage = words.filter(word => tokens.has(word)).length / Math.max(words.length, 1);
      const days = Math.max(0, now - memory.updatedAt) / 86_400_000;
      const freshness = 1 / (1 + days / 30);
      const score = memory.confidence * (3 * coverage + memory.importance + 0.5 * freshness);
      return { ...memory, score };
    }).sort((a, b) => b.score - a.score || b.updatedAt - a.updatedAt || a.id.localeCompare(b.id))
      .slice(0, limit);
  }

  lookup(ref: Reference, inputHash: string): Proposal | undefined {
    const row = this.db.prepare(`
      SELECT inputHash,proposal FROM commands WHERE worldId=? AND agentId=? AND requestId=?
    `).get(ref.worldId, ref.agentId, ref.requestId);
    if (!row) return undefined;
    if (row['inputHash'] !== inputHash) throw new CommandError('conflict');
    return ProposalSchema.parse(JSON.parse(String(row['proposal'])));
  }

  saveProposal(proposal: Proposal, inputHash: string): Proposal {
    return this.transaction(() => {
      const existing = this.lookup(proposal, inputHash);
      if (existing) return existing;
      const checked = ProposalSchema.parse(proposal);
      this.db.prepare(`
        INSERT INTO commands (worldId,agentId,requestId,inputHash,proposal,createdAt) VALUES (?,?,?,?,?,?)
      `).run(checked.worldId, checked.agentId, checked.requestId, inputHash, JSON.stringify(checked), Date.now());
      return checked;
    });
  }

  recordOutcome(input: Outcome): void {
    const outcome = OutcomeSchema.parse(input);
    const { worldId, agentId, requestId, status, detail } = outcome;
    this.transaction(() => {
      const row = this.db.prepare(`
        SELECT proposal,outcome FROM commands WHERE worldId=? AND agentId=? AND requestId=?
      `).get(worldId, agentId, requestId);
      if (!row) throw new Error('Unknown proposal');
      const serialized = JSON.stringify(outcome);
      if (row['outcome'] === serialized) return;
      if (row['outcome'] !== null) throw new Error('Conflicting outcome');
      const { action } = ProposalSchema.parse(JSON.parse(String(row['proposal'])));
      this.db.prepare(`
        UPDATE commands SET outcome=?,finishedAt=? WHERE worldId=? AND agentId=? AND requestId=?
      `).run(serialized, Date.now(), worldId, agentId, requestId);
      this.writeMemory({
        worldId, agentId, source: 'server:' + requestId, category: 'episodic',
        text: `${JSON.stringify(action)} ${status}. ${detail}`,
        importance: status === 'failed' ? 0.85 : 0.6, confidence: 1,
      });
    });
  }

  close(): void {
    if (this.db.isOpen) this.db.close();
  }
}
