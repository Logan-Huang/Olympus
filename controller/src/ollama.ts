import { request } from 'node:http';
import { performance } from 'node:perf_hooks';
import { z } from 'zod';
import { PlanSchema, type Action } from './contracts.js';
import { InferenceError } from './queue.js';
import {
  contextFor, format, parseJson, system, type ReasoningInput, type ReasoningProvider, type ProviderUsage,
} from './reasoning.js';

export const OllamaOptionsSchema = z.strictObject({
  model: z.string().max(128)
    .regex(/^(?:[\w-]+\/)?[\w.-]+(?::[\w.-]+)?$/u)
    .refine(name => !/(?:^|[-:])(?:cloud|local)$/iu.test(name)),
  port: z.int().min(1).max(65535).default(11434),
  contextTokens: z.int().min(4096).max(65536).default(8192),
  keepAliveSeconds: z.int().min(0).max(3600).default(300),
  timeoutMs: z.int().min(100).max(300_000).default(45_000),
});
export type OllamaOptions = z.input<typeof OllamaOptionsSchema>;

const Tags = z.object({
  models: z.array(z.object({
    name: z.string(), size: z.int().nonnegative(),
    remote_model: z.string().optional(), remote_host: z.string().optional(),
  })),
});
const Chat = z.object({
  done: z.literal(true),
  done_reason: z.literal('stop').optional(),
  message: z.object({
    role: z.literal('assistant'),
    content: z.string().min(1).max(8192),
    tool_calls: z.array(z.never()).max(0).optional(),
  }),
  remote_model: z.never().optional(),
  remote_host: z.never().optional(),
  prompt_eval_count: z.int().nonnegative().optional(),
  eval_count: z.int().nonnegative().optional(),
  total_duration: z.int().nonnegative().optional(),
});
// Native HTTP with a literal loopback address, no proxy agent, automatic redirects or credentials.
async function localJson(
  port: number, path: '/api/tags' | '/api/chat', signal: AbortSignal, body?: unknown,
): Promise<unknown> {
  signal.throwIfAborted();
  const payload = body ? JSON.stringify(body) : undefined;
  const limit = path === '/api/tags' ? 2_000_000 : 128_000;
  const data = await new Promise<string>((resolve, reject) => {
    const failure = () => reject(signal.aborted ? signal.reason : new InferenceError('unavailable', true));
    const req = request({
      hostname: '127.0.0.1', port, path, signal, agent: false,
      method: payload ? 'POST' : 'GET',
      headers: payload ? { 'content-type': 'application/json', 'content-length': Buffer.byteLength(payload) } : {},
    }, response => {
      response.once('error', failure);
      const status = response.statusCode ?? 0;
      if (status !== 200) {
        reject(new InferenceError('unavailable', status === 429 || status >= 500));
        response.destroy();
        return;
      }
      const chunks: Buffer[] = [];
      let size = 0;
      response.on('data', (chunk: Buffer) => {
        size += chunk.length;
        if (size > limit) {
          reject(new InferenceError('invalid_response'));
          response.destroy();
        } else chunks.push(chunk);
      });
      response.once('end', () => {
        try { resolve(new TextDecoder('utf8', { fatal: true }).decode(Buffer.concat(chunks))); }
        catch { reject(new InferenceError('invalid_response')); }
      });
    });
    req.once('error', failure);
    req.end(payload);
  });
  return parseJson(data);
}

export class OllamaProvider implements ReasoningProvider {
  private readonly options: z.output<typeof OllamaOptionsSchema>;
  private readonly usage: ProviderUsage;

  constructor(input: OllamaOptions) {
    this.options = OllamaOptionsSchema.parse(input);
    this.usage = { model: this.options.model, requests: 0, completed: 0, inputTokens: 0, outputTokens: 0 };
  }

  private async localModel(signal: AbortSignal): Promise<string> {
    const { model, port } = this.options;
    const tags = Tags.safeParse(await localJson(port, '/api/tags', signal));
    if (!tags.success) throw new InferenceError('invalid_response');
    const entry = tags.data.models.find(row => row.name === model || row.name === model + ':latest');
    if (!entry || entry.remote_model || entry.remote_host || !entry.size) {
      throw new InferenceError('wrong_model');
    }
    // The explicit local source also prevents a model changed after preflight from routing to cloud.
    return entry.name + ':local';
  }

  async checkAvailability(signal?: AbortSignal) {
    const timeout = AbortSignal.timeout(5000);
    try {
      await this.localModel(signal ? AbortSignal.any([signal, timeout]) : timeout);
      return true;
    } catch {
      signal?.throwIfAborted();
      return false;
    }
  }

  getUsageStatus() { return { ...this.usage }; }

  async unload(signal?: AbortSignal) {
    const timeout = AbortSignal.timeout(5000);
    const bounded = signal ? AbortSignal.any([signal, timeout]) : timeout;
    const model = await this.localModel(bounded);
    const response = await localJson(this.options.port, '/api/chat', bounded, { model, messages: [], keep_alive: 0, stream: false });
    if (!z.object({ done: z.literal(true), done_reason: z.literal('unload') }).safeParse(response).success) {
      throw new InferenceError('invalid_response');
    }
  }

  async generateStructuredPlan(input: ReasoningInput, signal: AbortSignal): Promise<Action> {
    const { contextTokens, keepAliveSeconds, port, timeoutMs } = this.options;
    const bounded = AbortSignal.any([signal, AbortSignal.timeout(timeoutMs)]);
    const output = 192;
    const content = contextFor(input, contextTokens, output);
    const started = performance.now();
    const model = await this.localModel(bounded);
    this.usage.requests++;
    const result = Chat.safeParse(await localJson(port, '/api/chat', bounded, {
      model, stream: false, format, keep_alive: keepAliveSeconds,
      messages: [{ role: 'system', content: system }, { role: 'user', content }],
      options: { temperature: 0, num_ctx: contextTokens, num_predict: output },
    }));
    this.usage.lastElapsedMs = performance.now() - started;
    if (!result.success) throw new InferenceError('invalid_response');
    const response = result.data;
    this.usage.inputTokens += response.prompt_eval_count ?? 0;
    this.usage.outputTokens += response.eval_count ?? 0;
    if (response.total_duration !== undefined) this.usage.lastModelMs = response.total_duration / 1_000_000;
    const plan = PlanSchema.safeParse(parseJson(response.message.content));
    if (!plan.success) throw new InferenceError('invalid_response');
    this.usage.completed++;
    return plan.data.action;
  }
}
