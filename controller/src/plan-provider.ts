import { z } from 'zod';
import { delayFor } from './api.js';
import { houseContext, orderContext, repairContext } from './architect.js';
import { astraSchematic, maxSchematicChars } from './astra-schematic.js';
import { designLimits, type Action } from './contracts.js';
import { designBudget, reviewDesign, type Verdict } from './design-check.js';
import { districtContext } from './district.js';
import { DesignRefused, InferenceError } from './queue.js';
import { prompt, parseJson, parsePlan, type ReasoningInput, type ReasoningProvider, type ProviderUsage } from './reasoning.js';
import { slots, slotId } from './profiles.js';

export const slug = z.string().regex(/^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,126}$/u);
export type TokenSupplier = (signal: AbortSignal) => Promise<string>;
export const manage = 'https://chatgpt.com/settings/usage';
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

/** Characters of context and answer, and bytes of the event stream around it. A stream repeats its text several times. */
const plain = { context: 4096, answer: 4096, stream: 512 * 1024 };
const design = { context: 98_304, answer: maxSchematicChars, stream: 24 * 1024 * 1024 };
/** One design: the first request and at most two that repair it. */
const maxTries = 3;
/** The least time worth starting a repair with. It takes about as long as the answer before it. */
const repairTime = 25_000;

// No intermediate deltas are displayed or executed. Only a completed, tool-free response is usable.
function readCompletion(text: string, limit: number) {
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
  const answer = messages[0].content[0].text;
  if (answer.length > limit || (answer.length > designLimits.answer && !answer.trimStart().startsWith('SCHEM '))) throw new InferenceError('invalid_response');
  return { answer, usage: result.response.usage };
}

/** A design may come back inside a code fence. Anything else around it makes the answer unreadable. */
// Master plans and older drawing receipts retain their wire format. A mapped
// drawing must always pass the site, stock and section checks below.
function reviewAnswer(input: ReasoningInput, answer: string): Verdict {
  if (input.order?.kind === 'plan' || !answer.trimStart().startsWith('SCHEM '))
    return reviewDesign(input, readDesign(answer));
  const lines = answer.trim().split(/\r?\n/).map(s => s.trim()).filter(Boolean);
  const heading = /^SCHEM +(\d{1,3}) +(\d{1,3}) +([A-Za-z0-9][A-Za-z0-9 '-]{0,63})$/.exec(lines.shift() ?? '');
  if (!heading || lines.pop() !== 'END') throw new DesignRefused(['Use SCHEM width depth Name, one stroke per line, then END']);
  if (lines.some(s => s.startsWith('@') || /^[A-Z]\s*=/.test(s))) {
    if (!input.order || input.order.section || input.order.offer || input.order.map || input.order.safe || input.order.samples)
      throw new DesignRefused(['Use full block names and parts on surveyed plots']);
    try { return { action: astraSchematic(answer, input.order), score: 100, advice: [] }; }
    catch { throw new DesignRefused(['Check the palette, size, supports and entrances']); }
  }
  const strokes = lines.map(line => {
    const row = line.replace(/^minecraft:/, '').replace(/ +/g, ' ');
    const single = /^([a-z_][a-z0-9_]*(?:\[[a-z0-9_,=]+\])?) (\d+ \d+ \d+)$/.exec(row);
    return single && !['repeat','put'].includes(single[1]!) ? row+' '+single[2] : row;
  });
  return reviewDesign(input, { type: 'drawing', width: Number(heading[1]), depth: Number(heading[2]), title: heading[3], strokes });
}

function readDesign(answer: string): unknown {
  try { return JSON.parse(/^\s*```(?:json)?\s*([^]*?)\s*```\s*$/u.exec(answer)?.[1] ?? answer); }
  catch { throw new DesignRefused(['The answer was not one complete JSON object']); }
}

/** Zero is reserved for an uncapped, architecture-only Astra grant. Provider limits still apply. */
export class ChatPlan {
  readonly assignments = new Map<string, string>();
  private readonly providers = new Map<string, ReasoningProvider>();
  private remaining: number;
  private next = 0;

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
        const drawing = !!(input.house || input.order);
        if (drawing && (!this.designOnly || model !== 'gpt-6.3-astra' || !!input.house === !!input.order
            || input.remoteContext !== (input.house ? houseContext(input.house) : orderContext(input.order!))))
          throw new InferenceError('unavailable');
        if (input.district && (!this.designOnly || model !== 'gpt-6.3-astra'
            || input.remoteContext !== districtContext(input.district))) throw new InferenceError('unavailable');
        if (input.task !== 'architecture' && (this.designOnly || input.task !== 'dialogue')) throw new InferenceError('unavailable');
        if (drawing) return this.design(input, model, usage, signal);
        try {
          const action = parsePlan(input, parseJson(await this.ask(input, input.remoteContext, model, usage, signal, 30_000, plain)));
          usage.completed++;
          usage.health = 'ready';
          return action;
        } catch (error) {
          signal.throwIfAborted();
          usage.health = 'error';
          throw error instanceof InferenceError && error.code === 'budget' ? error : new InferenceError('unavailable');
        }
      },
    };
    this.providers.set(model, provider);
    return provider;
  }

  /**
   * One design from request to accepted answer. A refused answer goes back with the reasons, a sound one that lacks
   * something gets one chance to add it. The last sound design always survives a failed repair.
   */
  private async design(input: ReasoningInput, model: string, usage: ProviderUsage, signal: AbortSignal): Promise<Action> {
    const end = input.deadline ?? performance.now() + designBudget(input);
    let content = input.remoteContext;
    let refusal: DesignRefused | undefined;
    let sound: Verdict | undefined, spare: Action | undefined;
    for (let tries = 1; ; tries++) {
      try {
        const text = await this.ask(input, content, model, usage, signal, end - performance.now(), design);
        usage.health = 'ready';
        const verdict = reviewAnswer(input, text);
        usage.completed++;
        // One request for something better, then the better of the two.
        if (sound) return (verdict.score >= sound.score ? verdict : sound).action;
        if (!verdict.advice.length) return verdict.action;
        sound = verdict;
        refusal = new DesignRefused(verdict.advice, JSON.stringify(verdict.action));
      } catch (error) {
        signal.throwIfAborted();
        if (sound) return sound.action;
        // A repair that never arrived leaves the reasons of the drawing before it.
        if (!(error instanceof DesignRefused)) {
          if (spare) return spare;
          throw refusal ?? error;
        }
        refusal = error;
        refusal.tries = tries;
        spare = error.salvage ?? spare;
      }
      if (tries >= maxTries || this.remaining <= 0 || this.next > performance.now()
          || end - performance.now() < Math.max(repairTime, 0.8 * (usage.lastElapsedMs ?? 0))) {
        const kept = sound?.action ?? spare;
        if (kept) return kept;
        throw refusal;
      }
      content = repairContext(input.remoteContext!, refusal.previous, refusal.reasons);
    }
  }

  /** One request against the plan and its cap. Returns the completed text. */
  private async ask(input: ReasoningInput, content: string | undefined, model: string, usage: ProviderUsage, signal: AbortSignal,
      timeout: number, limits: typeof plain): Promise<string> {
    if (this.remaining <= 0 || !content || Buffer.byteLength(content) > limits.context) throw new InferenceError('budget');
    if (this.next > performance.now()) throw new InferenceError(this.next === Number.MAX_SAFE_INTEGER ? 'session' : 'limit');
    signal.throwIfAborted();
    const start = performance.now();
    this.remaining--;
    if (this.remaining === 0) this.alert?.('cap');
    usage.requests++;
    try {
      return await this.request(input, content, model, usage,
        AbortSignal.any([signal, AbortSignal.timeout(Math.max(1, Math.ceil(timeout)))]), limits);
    } catch (error) {
      signal.throwIfAborted();
      usage.health = 'error';
      if (error instanceof DOMException && error.name === 'TimeoutError') throw new InferenceError('deadline');
      throw error instanceof InferenceError ? error : new InferenceError('unavailable');
    } finally { usage.lastElapsedMs = performance.now() - start; }
  }

  private async request(input: ReasoningInput, content: string, model: string, usage: ProviderUsage,
      signal: AbortSignal, limits: typeof plain): Promise<string> {
    const access = await this.token(signal);
    signal.throwIfAborted();
    const response = await fetch('https://api.openai.com/v1/responses', {
      method: 'POST', redirect: 'error', signal,
      headers: { authorization: 'Bearer ' + access, 'content-type': 'application/json', accept: 'text/event-stream' },
      body: JSON.stringify({
        model, stream: true, store: false, instructions: prompt(input).system,
        ...(limits === design && { reasoning: { effort: 'xhigh' } }),
        input: [{ role: 'user', content }],
      }),
    });
    if (response.status === 429) {
      this.next = Math.max(this.next, performance.now() + delayFor(response.headers.get('retry-after')));
      this.alert?.('limit');
      await response.body?.cancel();
      throw new InferenceError('limit');
    } else if (response.status === 401 || response.status === 403) {
      this.next = Number.MAX_SAFE_INTEGER;
      this.alert?.('session');
      await response.body?.cancel();
      throw new InferenceError('session');
    }
    // Some plan streams omit Content-Type. Accept only a bounded SSE envelope
    // at this fixed HTTPS endpoint and still require a single tool-free completion.
    const media = response.headers.get('content-type')?.split(';')[0]?.trim().toLowerCase();
    if (media !== undefined && media !== 'text/event-stream') {
      await response.body?.cancel();
      throw new InferenceError('invalid_response');
    }
    const stream = await limitedText(response, limits.stream);
    if (media === undefined && !/^(?:event: *response\.|data: *\{)/u.test(stream.trimStart())) {
      throw new InferenceError('invalid_response');
    }
    const data = readCompletion(stream, limits.answer);
    usage.inputTokens += data.usage?.input_tokens ?? 0;
    usage.outputTokens += data.usage?.output_tokens ?? 0;
    return data.answer;
  }
}
