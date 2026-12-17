import { performance } from 'node:perf_hooks';
import { z } from 'zod';

export const QueueOptionsSchema = z.strictObject({
  concurrency: z.int().min(1).max(8).default(1),
  capacity: z.int().min(1).max(128).default(16),
  minIntervalMs: z.int().min(0).max(60_000).default(500),
  timeoutMs: z.int().min(10).max(300_000).default(40_000),
  retries: z.int().min(0).max(4).default(2),
  backoffMs: z.int().min(1).max(30_000).default(500),
  failureLimit: z.int().min(1).max(20).default(3),
  cooldownMs: z.int().min(1).max(300_000).default(30_000),
});
export type QueueOptions = z.input<typeof QueueOptionsSchema>;

export type FailureCode = 'capacity' | 'circuit_open' | 'deadline' | 'unavailable'
  | 'invalid_response' | 'wrong_model' | 'budget' | 'closed';

export class InferenceError extends Error {
  constructor(readonly code: FailureCode, readonly transient = false) {
    super(code);
    this.name = 'InferenceError';
  }
}

type Listener<T> = { resolve: (result: T) => void; reject: (reason: unknown) => void };
type Job<T> = {
  key: string;
  priority: number;
  run: (signal: AbortSignal) => Promise<T>;
  listeners: Set<Listener<T>>;
  controller: AbortController;
  deadline: NodeJS.Timeout;
  attempts: number;
};

export class InferenceQueue<T> {
  private readonly options: z.output<typeof QueueOptionsSchema>;
  private readonly jobs = new Map<string, Job<T>>();
  private readonly pending: Job<T>[] = [];
  private active = 0;
  private intervalUntil = 0;
  private wake?: NodeJS.Timeout;
  private failures = 0;
  private openUntil = 0;
  private closed = false;
  private readonly counters = { attempts: 0, deduplicated: 0, retries: 0, timeouts: 0 };

  constructor(options: QueueOptions = {}) {
    this.options = QueueOptionsSchema.parse(options);
  }

  status() {
    return {
      active: this.active, waiting: this.pending.length, closed: this.closed,
      cooldownMs: Math.max(0, Math.ceil(this.openUntil - performance.now())),
      consecutiveFailures: this.failures, ...this.counters,
    };
  }

  async submit(key: string, priority: number, run: Job<T>['run'], signal?: AbortSignal): Promise<T> {
    signal?.throwIfAborted();
    if (this.closed) throw new InferenceError('closed');
    const existing = this.jobs.get(key);
    if (existing) {
      if (existing.listeners.size >= 32) throw new InferenceError('capacity');
      this.counters.deduplicated++;
      existing.priority = Math.max(existing.priority, priority);
      return this.subscribe(existing, signal);
    }
    if (this.openUntil > performance.now()) throw new InferenceError('circuit_open');
    if (this.jobs.size >= this.options.capacity) throw new InferenceError('capacity');
    const job: Job<T> = {
      key, priority, run, attempts: 0, listeners: new Set(), controller: new AbortController(),
      deadline: setTimeout(() => {
        this.counters.timeouts++;
        this.cancel(job, new InferenceError('deadline'));
        if (job.attempts > 0) this.fail();
      }, this.options.timeoutMs),
    };
    this.jobs.set(key, job);
    this.pending.push(job);
    const subscribed = this.subscribe(job, signal);
    this.pump();
    return subscribed;
  }

  private subscribe(job: Job<T>, signal?: AbortSignal): Promise<T> {
    return new Promise<T>((resolve, reject) => {
      const onAbort = () => {
        job.listeners.delete(listener);
        reject(signal?.reason);
        if (!job.listeners.size) this.cancel(job, signal?.reason);
      };
      const listener: Listener<T> = {
        resolve: value => { signal?.removeEventListener('abort', onAbort); resolve(value); },
        reject: error => { signal?.removeEventListener('abort', onAbort); reject(error); },
      };
      job.listeners.add(listener);
      signal?.addEventListener('abort', onAbort, { once: true });
    });
  }

  private remove(job: Job<T>) {
    clearTimeout(job.deadline);
    this.jobs.delete(job.key);
    const index = this.pending.indexOf(job);
    if (index >= 0) this.pending.splice(index, 1);
  }

  private cancel(job: Job<T>, reason: unknown) {
    this.remove(job);
    job.controller.abort(reason);
    for (const listener of job.listeners) listener.reject(reason);
    job.listeners.clear();
  }

  private fail() {
    if (++this.failures < this.options.failureLimit) return;
    this.openUntil = performance.now() + this.options.cooldownMs;
    for (const job of [...this.pending]) this.cancel(job, new InferenceError('circuit_open'));
  }

  private pump() {
    clearTimeout(this.wake);
    while (this.pending.length && this.active < this.options.concurrency && !this.closed) {
      const now = performance.now();
      // Admit one probe after a breaker opens. Restore normal capacity only after it succeeds.
      if (this.openUntil && (this.active > 0 || this.openUntil > now)) return;
      if (this.intervalUntil > now) {
        this.wake = setTimeout(() => this.pump(), Math.ceil(this.intervalUntil - now));
        return;
      }
      this.pending.sort((a, b) => b.priority - a.priority);
      const job = this.pending.shift();
      if (!job) return;
      this.intervalUntil = now + this.options.minIntervalMs;
      this.active++;
      this.counters.attempts++;
      void this.execute(job, this.openUntil > 0);
    }
  }

  private async execute(job: Job<T>, probing: boolean) {
    job.attempts++;
    try {
      const result = await job.run(job.controller.signal);
      if (job.controller.signal.aborted) return;
      if (probing || this.openUntil === 0) {
        this.openUntil = 0;
        this.failures = 0;
      }
      this.remove(job);
      for (const listener of job.listeners) listener.resolve(result);
    } catch (error) {
      if (job.controller.signal.aborted) return;
      this.fail();
      if (error instanceof InferenceError && error.transient && !this.openUntil
          && job.attempts <= this.options.retries) {
        this.counters.retries++;
        const delay = this.options.backoffMs * 2 ** (job.attempts - 1);
        this.intervalUntil = Math.max(this.intervalUntil, performance.now() + delay);
        this.pending.push(job);
      } else {
        this.cancel(job, error);
      }
    } finally {
      this.active--;
      this.pump();
    }
  }

  close() {
    this.closed = true;
    clearTimeout(this.wake);
    for (const job of this.jobs.values()) this.cancel(job, new InferenceError('closed'));
  }
}
