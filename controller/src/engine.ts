import { z } from 'zod';
import { defaults } from './profiles.js';
import {
  ActionSchema, CommandError, CommandSchema, IdSchema, ObservationSchema, type Action, type MemoryInput,
  type MemoryQuery, type Experience, type Outcome, type OwnerCommand, type Proposal, type ValidatedObservation,
} from './contracts.js';
import type { ReadCredential } from './api.js';
import { OllamaOptionsSchema } from './ollama.js';
import type { ReasoningInput } from './reasoning.js';
import { ProviderRouter, RoutingSchema, type Decision, type Task } from './router.js';
import { directAction, permitted } from './policy.js';
import { InferenceError, InferenceQueue, QueueOptionsSchema } from './queue.js';
import { Store, sha256 } from './store.js';

const profiles = {
  eco: { concurrency: 1, capacity: 10, minIntervalMs: 2_000, keepAliveSeconds: 0, contextTokens: 4096 },
  balanced: { concurrency: 1, capacity: 16, minIntervalMs: 500, keepAliveSeconds: 300, contextTokens: 8192 },
  maximum: { concurrency: 2, capacity: 32, minIntervalMs: 250, keepAliveSeconds: 600, contextTokens: 16384 },
};

export const ProfileSchema = z.strictObject({
  specialty: z.string().min(1).max(100),
  traits: z.array(z.string().min(1).max(40)).max(8),
  goals: z.array(z.string().min(1).max(120)).max(5),
  autonomy: z.enum(['manual', 'assisted', 'autonomous', 'civilization']).default('manual'),
});
export type AgentProfile = z.input<typeof ProfileSchema>;

const EngineOptionsSchema = z.strictObject({
  ownerIds: z.array(IdSchema).min(1).max(64),
  database: z.string().min(1),
  profile: z.enum(['eco', 'balanced', 'maximum']).default('balanced'),
  agents: z.record(IdSchema, ProfileSchema).default({}),
  queue: QueueOptionsSchema.optional(),
  ollama: OllamaOptionsSchema.optional(),
  routing: RoutingSchema.optional(),
}).refine(o => !(o.ollama && o.routing), 'Configure ollama or routing once');
export type EngineOptions = z.input<typeof EngineOptionsSchema>;

export const EventSchema = z.strictObject({
  requestId: IdSchema,
  trigger: z.enum(['task_completed', 'task_failed', 'plan_invalid', 'opportunity', 'coordination']),
  observation: ObservationSchema,
});
export type Situation = z.input<typeof EventSchema>;

export class OlympusEngine {
  private readonly options: z.output<typeof EngineOptionsSchema>;
  private readonly store: Store;
  private readonly queue: InferenceQueue<Decision>;
  private readonly provider: ProviderRouter | undefined;
  private readonly pending = new Map<string, { hash: string; callers: number }>();
  private closed = false;

  constructor(options: EngineOptions, credential?: ReadCredential) {
    this.options = EngineOptionsSchema.parse({ ...options, agents: { ...defaults(), ...options.agents } });
    const profile = profiles[this.options.profile];
    const { concurrency, capacity, minIntervalMs, keepAliveSeconds, contextTokens } = profile;
    this.queue = new InferenceQueue({ concurrency, capacity, minIntervalMs, ...options.queue });
    if (options.ollama) {
      this.provider = new ProviderRouter({
        providers: [{ name: 'local', kind: 'ollama', options: { keepAliveSeconds, contextTokens, ...options.ollama } }],
        routes: { command: ['local'], dialogue: ['local'], situation: ['local'] },
      });
    } else if (options.routing) {
      this.provider = new ProviderRouter(options.routing, credential);
    }
    this.store = new Store(this.options.database);
  }

  async interpretCommand(input: OwnerCommand, signal?: AbortSignal): Promise<Proposal> {
    const command = CommandSchema.parse(input);
    if (!this.options.ownerIds.includes(command.ownerId)) throw new CommandError('unauthorized');
    const { requestId, observation, instruction, ownerName } = command;
    const direct = this.answer(instruction, observation) ?? directAction(instruction, observation, ownerName);
    return this.decide('command', requestId, observation, command, { instruction, ownerName }, direct, 10, signal);
  }

  biography(worldId: string, agentId: string) {
    return { profile: this.options.agents[agentId], ...this.store.biography(worldId, agentId) };
  }

  experience(input: Experience) { this.store.experience(input); }

  private answer(instruction: string, state: ValidatedObservation): Action | undefined {
    const text = instruction.trim().replace(/[.!?]$/u, '').toLowerCase();
    const { worldId, agentId, alias, health, food } = state;
    const profile = this.options.agents[agentId];
    let reply: string;
    if (profile && ['who are you', 'what is your goal'].includes(text)) {
      reply = "I'm " + alias + '. I focus on ' + profile.specialty + '. ' + (profile.goals[0] ?? '');
    } else if (['how are you', 'how are you doing'].includes(text)) {
      const mood = this.biography(worldId, agentId).mood;
      reply = "I'm " + mood + '. My health is ' + Math.round(health) + ' and my food level is ' + food + '.';
    } else if (text.startsWith('what do you remember')) {
      const query = text.replace(/^what do you remember( about)?/u, '').trim();
      const facts = this.recall({ worldId, agentId, query }).filter(m => m.source.startsWith('survival/')
        || m.source.startsWith('project/'));
      reply = facts[0]?.text ?? "I haven't recorded anything about that yet.";
    } else return undefined;
    const clean = reply.normalize('NFKC').replaceAll('/', ' ').replaceAll(String.fromCharCode(92), ' ').trim();
    const action = ActionSchema.safeParse({ type: 'speak', text: clean.slice(0, 160).trim() });
    return action.success ? action.data : { type: 'wait' };
  }

  async generateDialogue(input: OwnerCommand, signal?: AbortSignal): Promise<Proposal> {
    const command = CommandSchema.parse(input);
    if (!this.options.ownerIds.includes(command.ownerId)) throw new CommandError('unauthorized');
    const { requestId, observation, instruction, ownerName } = command;
    observation.allowedActions = observation.allowedActions.filter(kind => kind === 'speak' || kind === 'wait');
    const direct = this.answer(instruction, observation) ?? directAction(instruction, observation, ownerName);
    return this.decide('dialogue', requestId, observation, command, { instruction, ownerName }, direct, 5, signal);
  }

  /** Only a trusted gameplay event can initiate unattended reasoning. */
  async evaluateSituation(input: Situation, signal?: AbortSignal): Promise<Proposal> {
    const event = EventSchema.parse(input);
    const { requestId, observation, trigger } = event;
    const profile = this.options.agents[observation.agentId];
    if (profile?.autonomy !== 'autonomous' && profile?.autonomy !== 'civilization') {
      throw new Error('Unattended reasoning disabled for this agent');
    }
    return this.decide('situation', requestId, observation, event, {
      instruction: 'Choose the next safe action toward the configured personal goals.',
      trigger,
    }, undefined, 1, signal);
  }

  private async decide(
    task: Task, requestId: string, state: ValidatedObservation, input: object, objective: { instruction: string; ownerName?: string | undefined; trigger?: string },
    direct: Action | null | undefined, priority: number, signal?: AbortSignal,
  ): Promise<Proposal> {
    if (this.closed) throw new InferenceError('closed');
    signal?.throwIfAborted();
    state.inventory = Object.fromEntries(Object.entries(state.inventory).sort(([a], [b]) => a.localeCompare(b)));
    const { worldId, agentId } = state;
    const ref = { requestId, worldId, agentId };
    const hash = sha256(JSON.stringify([task, input]));
    const existing = this.store.lookup(ref, hash);
    if (existing) return existing;
    const key = JSON.stringify(ref);
    const current = this.pending.get(key) ?? { hash, callers: 0 };
    if (current.hash !== hash) throw new CommandError('conflict');
    this.pending.set(key, current);
    current.callers++;
    try {
      let action: Action = { type: 'wait' };
      let source: Proposal['source'] = 'fallback';
      if (direct && permitted(direct, state)) {
        action = direct;
        source = 'deterministic';
      } else if (direct === undefined && this.provider?.enabled(task) && state.health > 0
          && state.allowedActions.some(kind => kind !== 'wait')) {
        const memories = this.summarizeMemory({ worldId, agentId, query: objective.instruction });
        const { alias, health, food, inventory, visiblePlayers, recipes, placements, allowedActions } = state;
        const context = JSON.stringify({
          ...objective, alias, health, food, inventory, visiblePlayers, recipes, placements, allowedActions,
          ...this.biography(worldId, agentId),
        });
        const request: ReasoningInput = { context, memories };
        const fingerprint = sha256(JSON.stringify([worldId, agentId, task, request]));
        const provider = this.provider;
        try {
          const candidate = await this.queue.submit(fingerprint, priority,
            token => provider.generateStructuredPlan(task, request, token), signal);
          if (permitted(candidate.action, state)) {
            action = ActionSchema.parse(candidate.action);
            source = candidate.source;
          }
        } catch (error) {
          signal?.throwIfAborted();
          if (!(error instanceof InferenceError) && !(error instanceof DOMException && error.name === 'TimeoutError')) {
            throw error;
          }
        }
      }
      signal?.throwIfAborted();
      if (this.closed) throw new InferenceError('closed');
      return this.store.saveProposal({ ...ref, action, source }, hash);
    } finally {
      if (--current.callers === 0) this.pending.delete(key);
    }
  }

  recordOutcome(outcome: Outcome) { this.store.recordOutcome(outcome); }
  remember(memory: MemoryInput) { return this.store.remember(memory); }
  correctMemory(id: string, memory: MemoryInput) { return this.store.correct(id, memory); }
  recall(input: MemoryQuery) { return this.store.recall(input); }

  /** Extractive summary with provenance. The provider trims whole records to its actual budget. */
  summarizeMemory(input: MemoryQuery): string[] {
    return this.recall(input).map(({ category, text, confidence, source }) =>
      JSON.stringify({ category, text: [...text].slice(0, 256).join(''), confidence, source }));
  }

  getCapabilities() { return this.provider?.getCapabilities() ?? []; }

  getUsageStatus() {
    return { queue: this.queue.status(), providers: this.provider?.getUsageStatus() ?? {} };
  }

  async checkAvailability(signal?: AbortSignal): Promise<boolean> {
    if (this.closed || !this.provider) return false;
    return this.provider.checkAvailability(signal);
  }

  async unload(signal?: AbortSignal) {
    const { active, waiting } = this.queue.status();
    if (active || waiting) throw new Error('Cannot unload while reasoning is queued or running');
    if (this.closed) throw new InferenceError('closed');
    await this.provider?.unload(signal);
  }

  close() {
    this.closed = true;
    this.queue.close();
    this.store.close();
  }
}
