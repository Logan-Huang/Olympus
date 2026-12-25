import { createHash } from 'node:crypto';
import { z } from 'zod';
import { maxSchematicChars } from './astra-schematic.js';
import type { DrawingIssue } from './house-drawing.js';
import { delayFor } from './api.js';
import type { Action } from './contracts.js';
import { districtContext } from './district.js';
import { InferenceError } from './queue.js';
import { DrawingFailure, prompt, parseJson, parsePlan, type ReasoningInput, type ReasoningProvider, type ProviderUsage } from './reasoning.js';
import { slots, slotId } from './profiles.js';

export const slug = z.string().regex(/^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,126}$/u);
export type TokenSupplier = (signal: AbortSignal) => Promise<string>;
export const manage = 'https://chatgpt.com/settings/usage';
// Complete block drawings can take much longer than chat or a palette vote.
export const drawingTimeoutMs = 295_000;

// One correction on the next explicit matching Studio request. Never reissue
// a paid request, keep model text, or send the previous owner's brief.
const correction: Record<DrawingIssue,string> = {
  FLOATING:'A component floated. Build outward from the grounded structure. Trace every overhang, railing, tip and roof layer back through adjacent faces to that structure. Remove isolated ornaments.',
  ENTRY:'The room was inaccessible. Recheck the entrance after furnishings. Carve the opening last, through the full wall thickness at y=1 and y=2.',
  MATERIAL:'An unavailable material was used. Check every record against the allowed IDs, including decorative parts.',
  STOCK:'A limited block was overused. Prefer materials without a stock limit and count every remaining limited block.',
  BOUNDS:'Part of the design was out of bounds. Keep even the eaves within the allowed coordinates.',
  SIZE:'The returned dimensions differed from the fixed plot. Keep the full requested width and depth.',
  BUDGET:'The final drawing was empty or over budget. Check the final occupied volume and use hollow interiors.',
  FORMAT:'The drawing format failed. Use the SCHEM header, one record per line and END. Check the palette and all coordinate triples.',
  RESPONSE:'The response was incomplete. Return a complete schematic ending with END. Use repeated offsets to keep it compact.',
};

function draftKey(input: ReasoningInput) {
  if (!input.drawing || !input.remoteContext) return;
  try {
    const {instruction}=z.object({instruction:z.string().max(512)}).parse(JSON.parse(input.remoteContext));
    // Preserve the brief and relative map. Nearby workers' finite stock changes as they move.
    return createHash('sha256').update(instruction.split(' · Local samples ')[0]!).digest('hex');
  } catch { return; }
}
const models = z.object({ models: z.array(z.object({
  visibility: z.string(), slug: z.string(), display_name: z.string(),
})).max(1000) });
const completion = z.object({
  type: z.literal('response.completed'), response: z.object({
    status: z.literal('completed'),
    output: z.array(z.discriminatedUnion('type', [
      z.object({ type: z.literal('reasoning') }),
      z.object({ type: z.literal('message'), role: z.literal('assistant'),
        content: z.tuple([z.object({ type: z.literal('output_text'), text: z.string().min(1).max(maxSchematicChars) })]) }),
    ])).max(8),
    usage: z.object({ input_tokens: z.int().nonnegative(), output_tokens: z.int().nonnegative() }).optional(),
  }),
});

export async function limitedText(response: Response, limit = 512 * 1024) {
  if (!response.ok || !response.body) {
    await response.body?.cancel();
    throw new InferenceError('unavailable');
  }
  const decoder = new TextDecoder('utf8', { fatal: true });
  let result = '';
  let size = 0;
  const reader = response.body.getReader();
  try {
    for (;;) {
      const part = await reader.read();
      if (part.done) break;
      size += part.value.byteLength;
      if (size > limit) throw new InferenceError('invalid_response');
      result += decoder.decode(part.value, { stream: true });
    }
    return result + decoder.decode();
  } finally { await reader.cancel().catch(() => undefined); reader.releaseLock(); }
}

export async function catalog(token: TokenSupplier) {
  const signal = AbortSignal.timeout(15_000);
  const access = await token(signal);
  const result = await fetch('https://api.openai.com/v1/models', {
    redirect: 'error', signal, headers: { authorization: 'Bearer ' + access },
  });
  return models.parse(parseJson(await limitedText(result, 2_000_000))).models
    .filter(row => row.visibility === 'list' && slug.safeParse(row.slug).success
      && !/[\p{Cc}\p{Cf}]/u.test(row.display_name) && row.display_name.length <= 100);
}

// No intermediate deltas are displayed or executed. Only a completed, tool-free response is usable.
function readCompletion(text: string, drawing?: ProviderUsage['lastDrawing']) {
  let result: z.infer<typeof completion> | undefined;
  for (const group of text.split(/\r?\n\r?\n/u)) {
    const data = group.split(/\r?\n/u).filter(line => line.startsWith('data:'))
      .map(line => line.slice(5).trimStart()).join('\n');
    if (!data || data.trim() === '[DONE]') continue;
    const event = parseJson(data);
    const { type, item } = z.object({ type: z.string(), item: z.object({ type: z.string() }).optional() }).parse(event);
    if (item && item.type !== 'message' && item.type !== 'reasoning') throw new InferenceError('invalid_response');
    if (/failed|incomplete|error|tool_call|function_call|refusal/u.test(type)) throw new InferenceError('invalid_response');
    if (type === 'response.completed') {
      if (result) throw new InferenceError('invalid_response');
      result = completion.parse(event);
    }
  }
  const messages = result?.response.output.filter(item => item.type === 'message');
  if (!result || messages?.length !== 1 || !messages[0]) throw new InferenceError('invalid_response');
  const output = messages[0].content[0].text;
  if (!drawing && output.length > 4096) throw new InferenceError('invalid_response');
  if (drawing) {
    drawing.characters = output.length;
  }
  return { value: drawing ? output : parseJson(output), usage: result.response.usage };
}

/** Zero is reserved for an uncapped, architecture-only Astra grant. Provider limits still apply. */
export class ChatPlan {
  readonly assignments = new Map<string, string>();
  private readonly providers = new Map<string, ReasoningProvider>();
  private remaining: number;
  private next = 0;
  private lastRejected?: {key:string; issue:DrawingIssue};

  constructor(readonly ownerId: string, assignments: ReadonlyMap<string, string>, maxRequests: number,
      private readonly token: TokenSupplier, private readonly alert?: (reason: 'limit' | 'cap' | 'session') => void,
      readonly designOnly = false) {
    if (designOnly && (assignments.size !== slots.length || [...assignments.values()].some(m => m !== 'gpt-6.3-astra'))) {
      throw new Error('All designers must use GPT-6.3 Astra');
    }
    this.remaining = designOnly && maxRequests === 0 ? Infinity : z.int().min(1).max(100).parse(maxRequests);
    if (!assignments.size) throw new Error('Choose at least one player');
    for (const [slot, name] of assignments) {
      if (!slots.some(s => s === slot)) throw new Error('Unknown player slot');
      this.assignments.set(slotId(slot), slug.parse(name));
    }
  }

  provider(model: string): ReasoningProvider {
    if (![...this.assignments.values()].includes(model)) throw new Error('Unassigned model');
    const existing = this.providers.get(model);
    if (existing) return existing;
    const usage: ProviderUsage = { model, requests: 0, completed: 0, inputTokens: 0, outputTokens: 0, health: 'unknown' };
    const provider: ReasoningProvider = {
      checkAvailability: async () => this.remaining > 0 && this.next <= performance.now(),
      getUsageStatus: () => ({ ...usage, ...(Number.isFinite(this.remaining) && { requestsRemaining: this.remaining }),
        cooldownMs: Math.max(0, Math.ceil(this.next - performance.now())) }),
      generateStructuredPlan: async (input, signal) => {
        if ((input.house || input.drawing) && (!this.designOnly || model !== 'gpt-6.3-astra'
            || input.house && input.remoteContext !== JSON.stringify(input.house))) throw new InferenceError('unavailable');
        if (input.district && (!this.designOnly || model !== 'gpt-6.3-astra'
            || input.remoteContext !== districtContext(input.district))) throw new InferenceError('unavailable');
        if (input.task !== 'architecture' && (this.designOnly || input.task !== 'dialogue')) throw new InferenceError('unavailable');
        if (this.remaining <= 0) throw new InferenceError('budget');
        if (this.next > performance.now()) throw new InferenceError('unavailable');
        signal.throwIfAborted();
        const start = performance.now();
        this.remaining--;
        if (this.remaining === 0) this.alert?.('cap');
        usage.requests++;
        try {
          const deadline = AbortSignal.timeout(input.drawing || input.house ? drawingTimeoutMs : 30_000);
          const action = await this.request(input, model, usage, AbortSignal.any([signal, deadline]));
          usage.completed++;
          usage.health = 'ready';
          return action;
        } catch (error) {
          signal.throwIfAborted();
          if (error instanceof DrawingFailure) {
            usage.health = error.countsAsServiceFailure ? 'error' : 'ready';
            throw error;
          }
          usage.health = 'error';
          throw new InferenceError('unavailable');
        } finally { usage.lastElapsedMs = performance.now() - start; }
      },
    };
    this.providers.set(model, provider);
    return provider;
  }

  private async request(input: ReasoningInput, model: string, usage: ProviderUsage, signal: AbortSignal): Promise<Action> {
    // Keep only sizes and validation progress. Never retain prompts, deltas or rejected output.
    const drawing: ProviderUsage['lastDrawing'] = input.house || input.drawing ? { stage:'request' } : undefined;
    if (drawing) usage.lastDrawing = drawing;
    if (!input.remoteContext || Buffer.byteLength(input.remoteContext) > 4096) throw new InferenceError('budget');
    const access = await this.token(signal);
    signal.throwIfAborted();
    const key=draftKey(input);
    const prior=this.lastRejected;
    const feedback=key && prior?.key===key ? '\nPrevious validation result. '+correction[prior.issue] : '';
    const response = await fetch('https://api.openai.com/v1/responses', {
      method: 'POST', redirect: 'error', signal,
      headers: { authorization: 'Bearer ' + access, 'content-type': 'application/json', accept: 'text/event-stream' },
      body: JSON.stringify({
        model, stream: true, store: false, ...(drawing && {reasoning:{effort:'xhigh'}}), instructions: prompt(input).system+feedback,
        input: [{ role: 'user', content: input.remoteContext }],
      }),
    });
    if (response.status === 429) {
      this.next = Math.max(this.next, performance.now() + delayFor(response.headers.get('retry-after')));
      this.alert?.('limit');
    } else if (response.status === 401 || response.status === 403) {
      this.next = Number.MAX_SAFE_INTEGER;
      this.alert?.('session');
    }
    // Some plan streams omit Content-Type. Accept only a bounded SSE envelope
    // at this fixed HTTPS endpoint and still require a single tool-free completion.
    const media = response.headers.get('content-type')?.split(';')[0]?.trim().toLowerCase();
    if (media !== undefined && media !== 'text/event-stream') {
      await response.body?.cancel();
      throw new InferenceError('invalid_response');
    }
    // The wire includes an event envelope around every delta, plus the final
    // complete message. Large palette files have many more deltas than short dialogue.
    if (drawing) drawing.stage = 'stream';
    const stream = await limitedText(response, drawing ? 24 * 1024 * 1024 : undefined);
    if (drawing) {
      drawing.stage = 'completion';
      drawing.bytes = Buffer.byteLength(stream);
    }
    if (media === undefined && !/^(?:event: *response\.|data: *\{)/u.test(stream.trimStart())) {
      throw new InferenceError('invalid_response');
    }
    try {
      const data = readCompletion(stream, drawing);
      usage.inputTokens += data.usage?.input_tokens ?? 0;
      usage.outputTokens += data.usage?.output_tokens ?? 0;
      if (drawing) drawing.stage = 'validation';
      const action = parsePlan(input, data.value);
      if (key && this.lastRejected?.key===key) delete this.lastRejected;
      if (drawing) drawing.stage = 'accepted';
      return action;
    } catch (error) {
      if (!drawing) throw error;
      drawing.issue = error instanceof DrawingFailure ? error.issue : 'RESPONSE';
      if (key) this.lastRejected={key,issue:drawing.issue};
      throw new DrawingFailure(drawing.issue);
    }
  }
}
