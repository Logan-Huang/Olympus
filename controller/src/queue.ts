import { performance } from 'node:perf_hooks';
import { z } from 'zod';
import type { Drawing } from './house-drawing.js';

export const maxDesignMs = 15 * 60_000;

export const QueueOptionsSchema = z.strictObject({
  concurrency: z.int().min(1).max(8).default(1),
  capacity: z.int().min(1).max(128).default(16),
  minIntervalMs: z.int().min(0).max(60_000).default(500),
  timeoutMs: z.int().min(10).max(maxDesignMs).default(40_000),
  retries: z.int().min(0).max(4).default(2),
  backoffMs: z.int().min(1).max(30_000).default(500),
  failureLimit: z.int().min(1).max(20).default(3),
  cooldownMs: z.int().min(1).max(300_000).default(30_000),
});
export type QueueOptions = z.input<typeof QueueOptionsSchema>;

export type FailureCode = 'capacity' | 'circuit_open' | 'deadline' | 'unavailable' | 'stream_lost' | 'provider_http'
  | 'invalid_response' | 'wrong_model' | 'budget' | 'closed' | 'preempted' | 'limit' | 'session' | 'refused';

export class InferenceError extends Error {
  constructor(readonly code: FailureCode, readonly transient = false) {
    super(code);
    this.name = 'InferenceError';
  }
}

/** A complete answer that the checks turned down. The provider is healthy and the reasons can go back to it. */
export class DesignRefused extends InferenceError {
  tries = 1;
  /**
   * `reasons` are written by the checks. `previous` is the answer itself, cut to the characters of a design.
   * `salvage` is the same design without its loose pieces, for when no better one comes.
   */
  constructor(readonly reasons: readonly string[], readonly previous?: string, readonly salvage?: Drawing) {
    super('refused');
    this.name = 'DesignRefused';
  }
}

type Listener<T> = { resolve: (result: T) => void; reject: (reason: unknown) => void };
type Circuit = { failures: number; openUntil: number; retryAt: number; active: number };
type Job<T> = {
  key: string;
  circuit: Circuit;
  priority: number;
  run: (signal: AbortSignal) => Promise<T>;
  listeners: Set<Listener<T>>;
  controller: AbortController;
  deadline: NodeJS.Timeout;
  attempts: number;
  background: boolean;
};

export class InferenceQueue<T> {
  private readonly options: z.output<typeof QueueOptionsSchema>;
  private readonly jobs = new Map<string, Job<T>>();
  private readonly pending: Job<T>[] = [];
  private active = 0;
  private intervalUntil = 0;
  private wake?: NodeJS.Timeout;
  private readonly circuits = new Map<string, Circuit>();
  private closed = false;
  private readonly counters = { attempts: 0, deduplicated: 0, retries: 0, timeouts: 0 };

  constructor(options: QueueOptions = {}) {
    this.options = QueueOptionsSchema.parse(options);
  }

  status() {
    const { concurrency, capacity, minIntervalMs } = this.options;
    const routes = [...this.circuits.values()];
    return {
      concurrency, capacity, minIntervalMs,
      active: this.active, waiting: this.pending.length, closed: this.closed,
      cooldownMs: Math.max(0, ...routes.map(c => Math.ceil(c.openUntil - performance.now()))),
      consecutiveFailures: Math.max(0, ...routes.map(c => c.failures)), ...this.counters,
    };
  }

  /**
   * Auxiliary local work, such as chat categories. It starts only while the queue is idle, never retries here,
   * keeps its own route circuit and yields to any later request. Callers retry 'capacity' and 'preempted'.
   */
  async background<R>(input: string, run: (signal: AbortSignal) => Promise<R>, signal: AbortSignal | undefined,
    route: string, timeoutMs: number): Promise<R> {
    signal?.throwIfAborted();
    if (this.closed) throw new InferenceError('closed');
    if (this.active || this.pending.length || this.jobs.size) throw new InferenceError('capacity', true);
    // The queue never inspects results, so a background result can share the job bookkeeping.
    return this.submit(input, -1, run as unknown as Job<T>['run'], signal, route, timeoutMs, true) as unknown as Promise<R>;
  }

  async submit(input: string, priority: number, run: Job<T>['run'], signal?: AbortSignal,
    route = '', timeoutMs = this.options.timeoutMs, background = false): Promise<T> {
    signal?.throwIfAborted();
    if (this.closed) throw new InferenceError('closed');
    if (!background) {
      for (const job of [...this.jobs.values()]) if (job.background) this.cancel(job, new InferenceError('preempted', true));
    }
    const key = JSON.stringify([route, input]);
    const existing = this.jobs.get(key);
    if (existing) {
      if (existing.listeners.size >= 32) throw new InferenceError('capacity');
      this.counters.deduplicated++;
      existing.priority = Math.max(existing.priority, priority);
      return this.subscribe(existing, signal);
    }
    let circuit = this.circuits.get(route);
    if (!circuit) {
      if (this.circuits.size >= 32) throw new InferenceError('capacity');
      circuit = { failures: 0, openUntil: 0, retryAt: 0, active: 0 };
      this.circuits.set(route, circuit);
    }
    if (circuit.openUntil > performance.now()) throw new InferenceError('circuit_open');
    if (this.jobs.size >= this.options.capacity) throw new InferenceError('capacity');
    const job: Job<T> = {
      key, circuit, priority, run, attempts: 0, background, listeners: new Set(), controller: new AbortController(),
      deadline: setTimeout(() => {
        this.counters.timeouts++;
        this.cancel(job, new InferenceError('deadline'));
        if (job.attempts > 0) this.fail(job.circuit);
      }, Math.min(this.options.timeoutMs, timeoutMs)),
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

  private fail(circuit: Circuit) {
    if (++circuit.failures < this.options.failureLimit) return;
    circuit.openUntil = performance.now() + this.options.cooldownMs;
    for (const job of [...this.pending]) {
      if (job.circuit === circuit) this.cancel(job, new InferenceError('circuit_open'));
    }
  }

  private pump() {
    clearTimeout(this.wake);
    while (this.pending.length && this.active < this.options.concurrency && !this.closed) {
      const now = performance.now();
      if (this.intervalUntil > now) {
        this.wake = setTimeout(() => this.pump(), Math.ceil(this.intervalUntil - now));
        return;
      }
      this.pending.sort((a, b) => b.priority - a.priority);
      // Backoff and single-probe recovery are local to a route. A broken model
      // must not stall independent conversations on other healthy models.
      let earliest = Infinity;
      const index = this.pending.findIndex(({ circuit }) => {
        if (circuit.openUntil && circuit.active) return false;
        const ready = Math.max(circuit.retryAt, circuit.openUntil);
        earliest = Math.min(earliest, ready);
        return ready <= now;
      });
      if (index < 0) {
        if (Number.isFinite(earliest)) this.wake = setTimeout(() => this.pump(), Math.ceil(earliest - now));
        return;
      }
      const [job] = this.pending.splice(index, 1);
      if (!job) return;
      if (!job.background) this.intervalUntil = now + this.options.minIntervalMs;
      this.active++;
      job.circuit.active++;
      this.counters.attempts++;
      void this.execute(job, job.circuit.openUntil > 0);
    }
  }

  private async execute(job: Job<T>, probing: boolean) {
    const { circuit } = job;
    job.attempts++;
    try {
      const result = await job.run(job.controller.signal);
      if (job.controller.signal.aborted) return;
      if (probing || circuit.openUntil === 0) {
        circuit.openUntil = 0;
        circuit.failures = 0;
        circuit.retryAt = 0;
      }
      this.remove(job);
      for (const listener of job.listeners) listener.resolve(result);
    } catch (error) {
      if (job.controller.signal.aborted) return;
      // A local refusal, such as an oversized prompt, never reached the model and says nothing about its health.
      // A refused design did reach it and shows that it answers.
      if (!(error instanceof InferenceError && (error.code === 'budget' || error.code === 'refused'))) this.fail(circuit);
      if (error instanceof InferenceError && error.transient && !circuit.openUntil && !job.background
          && job.attempts <= this.options.retries) {
        this.counters.retries++;
        const delay = this.options.backoffMs * 2 ** (job.attempts - 1);
        circuit.retryAt = Math.max(circuit.retryAt, performance.now() + delay);
        this.pending.push(job);
      } else {
        this.cancel(job, error);
      }
    } finally {
      this.active--;
      circuit.active--;
      this.pump();
    }
  }

  close() {
    this.closed = true;
    clearTimeout(this.wake);
    for (const job of this.jobs.values()) this.cancel(job, new InferenceError('closed'));
  }
}
