import { createCipheriv, createDecipheriv, randomBytes, randomUUID } from 'node:crypto';
import { existsSync, lstatSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { z } from 'zod';

export const client = z.string().regex(/^[a-zA-Z0-9_-]{1,256}$/u).refine(id => id !== 'dynamic_agent_client');
export const token = z.string().min(1).max(32768).regex(/^[!-~]+$/u);
export const identity = {
  sub: z.string().min(1).max(256).regex(/^[!-~]+$/u),
  email: z.email().max(254),
};
const account = z.strictObject({
  clientId: client, ...identity,
  credentials: z.strictObject({
    access: token, refresh: token, id: token, expires: z.int().positive(), scopes: z.array(token).max(64),
  }).optional(),
});
const state = z.strictObject({
  version: z.literal(1),
  host: z.string().startsWith('urn:uuid:').refine(s => z.uuidv4().safeParse(s.slice(9)).success),
  welcome: z.boolean(),
  accounts: z.array(account).max(16).refine(a => new Set(a.map(r => r.clientId)).size === a.length),
});
export type Account = z.output<typeof account>;
type State = z.output<typeof state>;
interface Secret {
  getPassword(): Promise<string | null>;
  setPassword(key: string): Promise<void>;
}

async function keyring(): Promise<Secret> {
  const { AsyncEntry } = existsSync(new URL('./plan-keyring.node', import.meta.url))
    ? createRequire(import.meta.url)('./plan-keyring.node') as typeof import('@napi-rs/keyring')
    : await import('@napi-rs/keyring');
  return new AsyncEntry('dev.olympus.chatgpt', 'encryption-key', { linux: { store: 'secret-service' } });
}

function directory(path: string) {
  mkdirSync(path, { recursive: true, mode: 0o700 });
  const stat = lstatSync(path);
  if (!stat.isDirectory() || (process.platform !== 'win32'
      && ((stat.mode & 0o077) || stat.uid !== process.getuid?.()))) throw new Error('Unsafe plan directory');
}

// OAuth records can exceed Windows credential size limits. Only the random encryption key
// lives in the OS vault. The exclusive SQLite transaction contains no credentials and is
// released by the OS on a crash, so refresh token rotation has only one writer.
export class PlanStore implements AsyncDisposable {
  private readonly pending = new Set<Promise<unknown>>();
  private closed = false;
  private constructor(private readonly file: string, private readonly key: Buffer,
    private readonly lock: DatabaseSync, readonly data: State) {}

  static async open(base = join(homedir(), '.olympus'), vault?: Secret) {
    directory(base);
    const path = join(base, 'plan');
    directory(path);
    const file = join(path, 'accounts.bin');
    const lockfile = join(path, 'session.sqlite');
    for (const p of [file, lockfile]) {
      const stat = lstatSync(p, { throwIfNoEntry: false });
      if (stat && (!stat.isFile() || stat.nlink !== 1 || stat.size > 2_000_000)) throw new Error('Unsafe plan file');
    }
    const lock = new DatabaseSync(lockfile, { timeout: 0, allowExtension: false });
    try {
      lock.exec('BEGIN EXCLUSIVE');
      const fresh = !existsSync(file);
      const store = vault ?? await keyring();
      let value = await store.getPassword();
      if (!value && fresh) {
        value = randomBytes(32).toString('base64url');
        await store.setPassword(value);
      }
      if (!value || !/^[\w-]{43}$/u.test(value)) throw new Error('Plan storage key unavailable');
      const key = Buffer.from(value, 'base64url');
      let data: State;
      if (fresh) {
        data = { version: 1, host: 'urn:uuid:' + randomUUID(), welcome: false, accounts: [] };
      } else {
        const encrypted = readFileSync(file);
        const cipher = createDecipheriv('aes-256-gcm', key, encrypted.subarray(0, 12));
        cipher.setAuthTag(encrypted.subarray(12, 28));
        const plain = Buffer.concat([cipher.update(encrypted.subarray(28)), cipher.final()]);
        data = state.parse(JSON.parse(plain.toString('utf8')));
      }
      const result = new PlanStore(file, key, lock, data);
      if (fresh) result.save();
      return result;
    } catch (error) {
      lock.close();
      throw error;
    }
  }

  save() {
    if (this.closed) throw new Error('Session closed');
    const iv = randomBytes(12);
    const cipher = createCipheriv('aes-256-gcm', this.key, iv);
    const encrypted = Buffer.concat([cipher.update(JSON.stringify(state.parse(this.data))), cipher.final()]);
    if (encrypted.length > 1_990_000) throw new Error('Plan store full');
    const temp = this.file + '.' + randomUUID();
    writeFileSync(temp, Buffer.concat([iv, cipher.getAuthTag(), encrypted]), { flag: 'wx', mode: 0o600, flush: true });
    renameSync(temp, this.file);
  }

  async track<T>(work: Promise<T>) {
    this.pending.add(work);
    try { return await work; } finally { this.pending.delete(work); }
  }

  async [Symbol.asyncDispose]() {
    await Promise.allSettled(this.pending);
    this.closed = true;
    this.key.fill(0);
    this.lock.close();
  }
}
