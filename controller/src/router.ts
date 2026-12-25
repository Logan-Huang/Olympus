import { z } from 'zod';
import { ApiOptionsSchema, ApiProvider, type ReadCredential } from './api.js';
import type { Action } from './contracts.js';
import { OllamaOptionsSchema, OllamaProvider, type OllamaOptions } from './ollama.js';
import { slots, slotId } from './profiles.js';
import type { ChatPlan } from './plan-provider.js';
import { InferenceError } from './queue.js';
import { DrawingFailure, type ReasoningInput, type ReasoningProvider } from './reasoning.js';

const name = z.string().regex(/^[a-z][a-z0-9_-]{0,31}$/u);
const route = z.array(name).max(8).default([]);
const targets = z.discriminatedUnion('kind', [
  z.strictObject({ name, kind: z.literal('ollama'), options: OllamaOptionsSchema }),
  z.strictObject({ name, kind: z.literal('api'), options: ApiOptionsSchema }),
]);

export const RoutingSchema = z.strictObject({
  providers: z.array(targets).min(1).max(8),
  routes: z.strictObject({ command: route, dialogue: route, situation: route, architecture: route }),
}).refine(({ providers, routes }) => {
  if (new Set(providers.map(p => p.name)).size !== providers.length) return false;
  const services = providers.filter(p => p.kind === 'api').map(p => p.options.service);
  if (new Set(services).size !== services.length) return false;
  const used = new Set(Object.values(routes).flat());
  if (providers.some(p => !used.has(p.name))) return false;
  return Object.entries(routes).every(([task, names]) =>
    new Set(names).size === names.length && names.every((id, index) => {
      const provider = providers.find(p => p.name === id);
      if (!provider) return false;
      if (provider.kind === 'ollama') return true;
      return index === 0 && (task !== 'situation' || provider.options.allowAutonomous);
    }));
}, 'Invalid provider route or implicit paid fallback');

export type Routing = z.input<typeof RoutingSchema>;
export type Task = keyof Routing['routes'];
export type Decision = { action: Action; source: 'ollama' | 'api' | 'chatgpt' };
export type SlotModels = Partial<Record<typeof slots[number], string | null>>;
export const ModelsSchema = z.preprocess((value: SlotModels) => value && typeof value === 'object'
    && Object.hasOwn(value, '__proto__') ? null : value,
  z.partialRecord(z.enum(slots), OllamaOptionsSchema.shape.model.nullable()));

type Target = { kind: Decision['source']; provider: ReasoningProvider };
export class ProviderRouter {
  private readonly targets = new Map<string, Target>();
  private readonly assignments = new Map<string, string | null>();
  private designOnly = false;
  private readonly interactive = new Map<string, string>();
  private readonly routes: Record<Task, string[]>;

  constructor(config?: Routing, credential?: ReadCredential) {
    if (!config) {
      this.routes = { command: [], dialogue: [], situation: [], architecture: [] };
      return;
    }
    const { providers, routes } = RoutingSchema.parse(config);
    this.routes = routes;
    for (const { kind, name, options } of providers) {
      if (kind === 'ollama') {
        this.targets.set(name, { kind, provider: new OllamaProvider(options) });
      } else {
        if (!credential) throw new Error('Paid API requires explicit credential access');
        this.targets.set(name, { kind, provider: new ApiProvider(options, credential) });
      }
    }
  }

  static local(defaultModel: string | undefined, models: z.output<typeof ModelsSchema>, options: Omit<OllamaOptions, 'model'>) {
    const router = new ProviderRouter();
    const unique = new Map<string, string>();
    function register(model: string) {
      const existing = unique.get(model);
      if (existing) return existing;
      const name = unique.size ? 'local_' + (unique.size + 1) : 'local';
      router.targets.set(name, { kind: 'ollama', provider: new OllamaProvider({ ...options, model }) });
      unique.set(model, name);
      return name;
    }
    if (defaultModel) {
      const target = register(defaultModel);
      for (const names of Object.values(router.routes)) names.push(target);
    }
    for (const slot of slots) {
      const model = models[slot];
      if (model !== undefined) router.assignments.set(slotId(slot), model === null ? null : register(model));
    }
    return router;
  }

  async warmup(limit: number, signal: AbortSignal) {
    for (const { provider } of this.targets.values()) {
      if (!provider.warmup || signal.aborted || limit <= 0) continue;
      limit--;
      await provider.warmup(signal);
    }
  }

  /** Loopback Ollama targets for auxiliary local work. API and ChatGPT plan targets are never returned. */
  localModels() {
    return [...this.targets].flatMap(([name, { kind, provider }]) =>
      kind === 'ollama' && provider instanceof OllamaProvider ? [{ name, kind, provider }] : []);
  }

  /** Shared local runtimes only. Never attach API routes or plan assignments to player chat. */
  localDialogue() {
    const local = new ProviderRouter();
    for (const [name, target] of this.targets) if (target.kind === 'ollama') local.targets.set(name, target);
    for (const [id, target] of this.assignments) local.assignments.set(id, target);
    local.routes.dialogue = this.routes.dialogue.filter(name => local.targets.has(name));
    return local;
  }

  attachPlan(plan: ChatPlan) {
    this.designOnly = plan.designOnly;
    const names = new Map<string, string>();
    for (const [id, model] of plan.assignments) {
      const name = names.get(model) ?? 'chatgpt_' + (names.size + 1);
      names.set(model, name);
      this.targets.set(name, { kind: 'chatgpt', provider: plan.provider(model) });
      this.interactive.set(id, name);
    }
  }

  private order(task: Task, agentId?: string) {
    const interactive = agentId && this.interactive.get(agentId);
    if (interactive && (task === 'architecture' || (task === 'dialogue' && !this.designOnly))) return [interactive];
    const selection = agentId ? this.assignments.get(agentId) : undefined;
    return selection === undefined ? this.routes[task] : selection === null ? [] : [selection];
  }

  assignment(agentId: string, task: Task) {
    const name = this.order(task, agentId)[0];
    if (!name) return;
    const target = this.targets.get(name);
    if (!target) return;
    return { name, ...target.provider.getUsageStatus() };
  }

  getCapabilities() {
    return [...this.targets].map(([name, { kind, provider }]) => ({
      name, kind, model: provider.getUsageStatus().model, supportsUnload: !!provider.unload,
      tasks: kind === 'chatgpt' ? (this.designOnly ? ['architecture'] : ['dialogue', 'architecture']) : Object.entries(this.routes).filter(([, order]) => order.includes(name)
        || [...this.assignments.values()].includes(name)).map(([task]) => task),
    }));
  }

  getUsageStatus() {
    return Object.fromEntries([...this.targets].map(([name, { provider }]) => [name, provider.getUsageStatus()]));
  }

  async checkAvailability(signal?: AbortSignal) {
    for (const { provider } of this.targets.values()) {
      if (await provider.checkAvailability(signal)) return true;
    }
    return false;
  }

  async unload(signal?: AbortSignal) {
    for (const { provider } of this.targets.values()) await provider.unload?.(signal);
  }

  enabled(task: Task, agentId: string) { return this.order(task, agentId).length > 0; }

  async generateStructuredPlan(task: Task, input: ReasoningInput, signal: AbortSignal, agentId?: string): Promise<Decision> {
    if ((input.district || input.house || input.drawing) && (task !== 'architecture' || !this.designOnly || !agentId || !this.interactive.has(agentId)))
      throw new InferenceError('unavailable');
    let failure = new InferenceError('unavailable');
    let paidAttempt = false;
    let attempted = false;
    for (const name of this.order(task, agentId)) {
      signal.throwIfAborted();
      const target = this.targets.get(name);
      if (!target) throw new InferenceError('unavailable');
      paidAttempt ||= target.kind === 'api' || target.kind === 'chatgpt';
      try {
        const action = await target.provider.generateStructuredPlan(input, signal);
        return { action, source: target.kind };
      } catch (error) {
        signal.throwIfAborted();
        if (error instanceof DrawingFailure) throw error;
        // A real failure outranks another target's local refusal, so the circuit still sees it.
        if (error instanceof InferenceError) failure = error.code === 'budget' && attempted ? failure : error;
        else if (error instanceof DOMException && error.name === 'TimeoutError') failure = new InferenceError('deadline');
        else throw error;
        attempted ||= failure.code !== 'budget';
      }
    }
    // Queue retries rerun this entire route. Never replay an API request.
    throw paidAttempt ? new InferenceError(failure.code) : failure;
  }
}
