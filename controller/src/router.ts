import { z } from 'zod';
import { ApiOptionsSchema, ApiProvider, type ReadCredential } from './api.js';
import type { Action } from './contracts.js';
import { OllamaOptionsSchema, OllamaProvider } from './ollama.js';
import { InferenceError } from './queue.js';
import type { ReasoningInput, ReasoningProvider } from './reasoning.js';

const name = z.string().regex(/^[a-z][a-z0-9_-]{0,31}$/u);
const route = z.array(name).max(8).default([]);
const targets = z.discriminatedUnion('kind', [
  z.strictObject({ name, kind: z.literal('ollama'), options: OllamaOptionsSchema }),
  z.strictObject({ name, kind: z.literal('api'), options: ApiOptionsSchema }),
]);

export const RoutingSchema = z.strictObject({
  providers: z.array(targets).min(1).max(8),
  routes: z.strictObject({ command: route, dialogue: route, situation: route }),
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
export type Decision = { action: Action; source: 'ollama' | 'api' };

type Target = { kind: Decision['source']; provider: ReasoningProvider };
export class ProviderRouter {
  private readonly targets = new Map<string, Target>();
  private readonly routes: Record<Task, string[]>;

  constructor(config: Routing, credential?: ReadCredential) {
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

  getCapabilities() {
    return [...this.targets].map(([name, { kind, provider }]) => ({
      name, kind, model: provider.getUsageStatus().model, supportsUnload: !!provider.unload,
      tasks: Object.entries(this.routes).filter(([, order]) => order.includes(name)).map(([task]) => task),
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

  enabled(task: Task) { return this.routes[task].length > 0; }

  async generateStructuredPlan(task: Task, input: ReasoningInput, signal: AbortSignal): Promise<Decision> {
    let failure = new InferenceError('unavailable');
    let paidAttempt = false;
    for (const name of this.routes[task]) {
      signal.throwIfAborted();
      const target = this.targets.get(name);
      if (!target) throw new InferenceError('unavailable');
      paidAttempt ||= target.kind === 'api';
      try {
        const action = await target.provider.generateStructuredPlan(input, signal);
        return { action, source: target.kind };
      } catch (error) {
        signal.throwIfAborted();
        if (error instanceof InferenceError) failure = error;
        else if (error instanceof DOMException && error.name === 'TimeoutError') failure = new InferenceError('deadline');
        else throw error;
      }
    }
    // Queue retries rerun this entire route. Never replay an API request.
    throw paidAttempt ? new InferenceError(failure.code) : failure;
  }
}
