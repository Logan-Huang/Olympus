import { performance } from 'node:perf_hooks';
import { z } from 'zod';
import type { Action } from './contracts.js';
import { InferenceError } from './queue.js';
import { contextFor, fitPalette, parseJson, parsePlan, prompt, type ProviderUsage, type ReasoningInput, type ReasoningProvider } from './reasoning.js';

export const ServiceSchema = z.enum(['openai', 'anthropic', 'moonshot']);
export type Service = z.infer<typeof ServiceSchema>;
export type ReadCredential = (service: Service, signal: AbortSignal) => Promise<string | null>;

export const ApiOptionsSchema = z.strictObject({
  service: ServiceSchema,
  model: z.string().max(128).regex(/^[a-zA-Z0-9][a-zA-Z0-9_.-]*$/u),
  acceptBilling: z.literal(true),
  acceptDataTransfer: z.literal(true),
  allowAutonomous: z.boolean().default(false),
  maxRequests: z.int().min(1).max(1000),
  timeoutMs: z.int().min(250).max(30_000).default(15_000),
});
export type ApiOptions = z.input<typeof ApiOptionsSchema>;

const maxOutput = 512;
const maxBytes = 128_000;
const count = z.int().nonnegative();
const text = z.string().min(1).max(8192);
const tokens = z.object({ input_tokens: count, output_tokens: count });
const openAIResponse = z.object({
  status: z.literal('completed'),
  output: z.array(z.discriminatedUnion('type', [
    z.object({ type: z.literal('reasoning') }),
    z.object({
      type: z.literal('message'), role: z.literal('assistant'),
      content: z.tuple([z.object({ type: z.literal('output_text'), text })]),
    }),
  ])).max(4),
  usage: tokens,
});
const anthropicResponse = z.object({
  stop_reason: z.literal('end_turn'), role: z.literal('assistant'),
  content: z.tuple([z.object({ type: z.literal('text'), text })]),
  usage: tokens,
});
const moonshotResponse = z.object({
  choices: z.tuple([z.object({
    finish_reason: z.literal('stop'),
    message: z.object({
      role: z.literal('assistant'), content: text, tool_calls: z.array(z.never()).max(0).nullish(),
    }),
  })]),
  usage: z.object({ prompt_tokens: count, completion_tokens: count }),
});

function encode(service: Service, key: string, model: string, content: string, system: string) {
  const user = { role: 'user', content };
  const bearer = { authorization: 'Bearer ' + key };
  switch (service) {
    case 'openai':
      return {
        url: 'https://api.openai.com/v1/responses', headers: bearer,
        body: {
          model, store: false, instructions: system, input: content,
          text: { format: { type: 'json_object' } }, max_output_tokens: maxOutput,
        },
      };
    case 'anthropic':
      return {
        url: 'https://api.anthropic.com/v1/messages',
        headers: { 'x-api-key': key, 'anthropic-version': '2023-06-01' },
        body: { model, system, messages: [user], max_tokens: maxOutput },
      };
    case 'moonshot':
      return {
        url: 'https://api.moonshot.ai/v1/chat/completions', headers: bearer,
        body: {
          model, messages: [{ role: 'system', content: system }, user],
          response_format: { type: 'json_object' }, max_completion_tokens: maxOutput,
        },
      };
  }
}

function decode(service: Service, raw: unknown) {
  switch (service) {
    case 'openai': {
      const { output, usage } = openAIResponse.parse(raw);
      const messages = output.filter(item => item.type === 'message');
      const content = messages[0]?.content[0].text;
      if (messages.length !== 1 || !content) throw new InferenceError('invalid_response');
      return { content, ...usage };
    }
    case 'anthropic': {
      const { content, usage } = anthropicResponse.parse(raw);
      return { content: content[0].text, ...usage };
    }
    case 'moonshot': {
      const { choices, usage } = moonshotResponse.parse(raw);
      return {
        content: choices[0].message.content,
        input_tokens: usage.prompt_tokens, output_tokens: usage.completion_tokens,
      };
    }
  }
}

async function readResponse(response: Response): Promise<unknown> {
  if (!response.body) throw new InferenceError('invalid_response');
  const chunks: Uint8Array[] = [];
  let size = 0;
  for await (const chunk of response.body) {
    size += chunk.byteLength;
    if (size > maxBytes) throw new InferenceError('invalid_response');
    chunks.push(chunk);
  }
  return parseJson(new TextDecoder('utf8', { fatal: true }).decode(Buffer.concat(chunks)));
}

export function delayFor(retryAfter: string | null): number {
  if (!retryAfter) return 60_000;
  const seconds = Number(retryAfter);
  const delay = Number.isFinite(seconds) ? seconds * 1000 : Date.parse(retryAfter) - Date.now();
  return Number.isFinite(delay) ? Math.max(60_000, delay) : 60_000;
}

/** Authenticated developer APIs only. A failed attempt consumes budget and is never retried. */
export class ApiProvider implements ReasoningProvider {
  private readonly options: z.output<typeof ApiOptionsSchema>;
  private readonly usage: ProviderUsage;
  private nextRequest = 0;

  constructor(options: ApiOptions, private readonly credential: ReadCredential) {
    this.options = ApiOptionsSchema.parse(options);
    this.usage = { model: this.options.model, requests: 0, completed: 0, inputTokens: 0, outputTokens: 0 };
  }

  getUsageStatus() {
    return {
      ...this.usage, requestsRemaining: this.options.maxRequests - this.usage.requests,
      cooldownMs: Math.max(0, Math.ceil(this.nextRequest - performance.now())),
    };
  }

  // Do not probe paid endpoints for health. This checks local eligibility and credential presence.
  async checkAvailability(signal: AbortSignal = new AbortController().signal): Promise<boolean> {
    signal.throwIfAborted();
    if (this.getUsageStatus().cooldownMs || this.usage.requests >= this.options.maxRequests) return false;
    try {
      await this.key(AbortSignal.any([signal, AbortSignal.timeout(5000)]));
      return true;
    } catch {
      signal.throwIfAborted();
      return false;
    }
  }

  private async key(signal: AbortSignal) {
    const key = await this.credential(this.options.service, signal);
    signal.throwIfAborted();
    if (!key || !/^[!-~]{16,512}$/u.test(key)) throw new InferenceError('unavailable');
    return key;
  }

  async generateStructuredPlan(request: ReasoningInput, signal: AbortSignal): Promise<Action> {
    const { service, model, maxRequests, timeoutMs } = this.options;
    signal.throwIfAborted();
    const bounded = AbortSignal.any([signal, AbortSignal.timeout(timeoutMs)]);
    // Never include stored player memories in a remote request.
    const input = fitPalette({ ...request, context: request.remoteContext ?? request.context, memories: [] }, 8192, maxOutput);
    const content = contextFor(input, 8192, maxOutput);
    if (this.usage.requests >= maxRequests) throw new InferenceError('budget');
    if (this.nextRequest > performance.now()) throw new InferenceError('unavailable');
    // Reserve before any await. This also caps concurrent dispatch and keychain prompts.
    this.usage.requests++;
    const start = performance.now();
    this.nextRequest = start + 1000;
    try {
      const endpoint = encode(service, await this.key(bounded), model, content, prompt(input).system);
      const response = await fetch(endpoint.url, {
        method: 'POST', redirect: 'error', signal: bounded,
        headers: { ...endpoint.headers, 'content-type': 'application/json' },
        body: JSON.stringify(endpoint.body),
      });
      if (!response.ok) {
        this.nextRequest = performance.now() + delayFor(response.headers.get('retry-after'));
        await response.body?.cancel();
        throw new InferenceError('unavailable');
      }
      const result = decode(service, await readResponse(response));
      this.usage.inputTokens += result.input_tokens;
      this.usage.outputTokens += result.output_tokens;
      const action = parsePlan(input, parseJson(result.content));
      this.usage.health = 'ready';
      this.usage.completed++;
      return action;
    } catch (error) {
      signal.throwIfAborted();
      this.usage.health = 'error';
      this.nextRequest = Math.max(this.nextRequest, performance.now() + 30_000);
      if (error instanceof InferenceError) throw error;
      throw new InferenceError(error instanceof z.ZodError ? 'invalid_response' : 'unavailable');
    } finally {
      this.usage.lastElapsedMs = performance.now() - start;
    }
  }
}
