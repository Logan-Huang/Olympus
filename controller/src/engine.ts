import { z } from 'zod';
import { defaults } from './profiles.js';
import { performance } from 'node:perf_hooks';
import { parseBrief, type Brief } from './design.js';
import { parseTechnicalBrief, type TechnicalBrief } from './technical.js';
import { districtContext } from './district.js';
import { houseContext, orderContext } from './architect.js';
import { designBudget, designTime } from './design-check.js';
import { studioOrder, type StudioOrder } from './studio-order.js';
import type { ChatPlan } from './plan-provider.js';
import {
  ActionSchema, ArchitectureCommand, CommandError, CommandSchema, IdSchema, ObservationSchema, type Action, type MemoryInput,
  consoleId, type District, type Refusal, type Site, type StudioSlot,
  type MemoryQuery, type Experience, type Outcome, type OwnerCommand, type Proposal, type ValidatedObservation,
} from './contracts.js';
import type { ReadCredential } from './api.js';
import { OllamaOptionsSchema } from './ollama.js';
import type { ReasoningInput } from './reasoning.js';
import { ModelsSchema, ProviderRouter, RoutingSchema, type Decision, type Task } from './router.js';
import { smallTalk, tidySpeech } from './chat.js';
import { directAction, permitted } from './policy.js';
import { DesignRefused, InferenceError, InferenceQueue, QueueOptionsSchema } from './queue.js';
import { Store, sha256 } from './store.js';
import { ChatTriage, ChatTriageSettingsSchema, triageOff } from './chat-triage.js';

const profiles = {
  eco: { concurrency: 1, capacity: 15, minIntervalMs: 2_000, keepAliveSeconds: 0, contextTokens: 4096 },
  balanced: { concurrency: 2, capacity: 16, minIntervalMs: 50, keepAliveSeconds: 600, contextTokens: 4096 },
  maximum: { concurrency: 3, capacity: 32, minIntervalMs: 20, keepAliveSeconds: 900, contextTokens: 8192 },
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
  models: ModelsSchema.optional(),
  routing: RoutingSchema.optional(),
  requireAstra: z.boolean().optional(),
  chatTriage: ChatTriageSettingsSchema.optional(),
}).refine(o => !((o.ollama || o.models) && o.routing), 'Configure ollama or routing once');
export type EngineOptions = z.input<typeof EngineOptionsSchema>;

export const EventSchema = z.strictObject({
  requestId: IdSchema,
  trigger: z.enum(['task_completed', 'task_failed', 'plan_invalid', 'opportunity', 'coordination']),
  observation: ObservationSchema,
});
export type Situation = z.input<typeof EventSchema>;

/** Why the owner has no drawing, in words written here. The reasons of a refusal come from the checks. */
function refusal(error?: unknown): Refusal {
  const plain = (code: Refusal['code'], detail: string, tries = 0): Refusal => ({ type: 'refused', code, tries, detail });
  if (error instanceof DesignRefused) {
    const count = error.reasons.length - 1;
    return plain('drawing', `Refused after ${error.tries} ${error.tries === 1 ? 'try' : 'tries'}: ${error.reasons[0] ?? 'unreadable answer'
      }${count > 0 ? ` and ${count} more` : ''}`.replace(/[^\p{L}\p{N}\p{P}\p{S} ]/gu, ' ').slice(0, 240).trim(), Math.min(3, error.tries));
  }
  const code = error instanceof InferenceError ? error.code : error instanceof DOMException && error.name === 'TimeoutError' ? 'deadline' : undefined;
  switch (code) {
    case 'limit': return plain('limit', 'The ChatGPT plan has reached its usage limit for now. Try again later');
    case 'session': return plain('session', 'The ChatGPT session has ended. Connect the profile again in AI providers');
    case 'budget': return plain('grant', 'This launch has used all its design requests, or the request is too long');
    case 'deadline': return plain('timeout', 'The design timed out before Astra returned a finished drawing.');
    case 'stream_lost': return plain('unavailable', 'The Astra stream ended with an incomplete response. No partial drawing was used.');
    case 'provider_http': return plain('unavailable', 'ChatGPT returned an error before sending the drawing. No extra request was made.');
    case 'invalid_response': return plain('unavailable', 'Astra returned an incomplete or unsupported response. No drawing was accepted.');
    case 'capacity': return plain('unavailable', 'Too many designs are waiting. Try again in a minute');
    case 'circuit_open': return plain('unavailable', 'ChatGPT failed several times. Olympus tries again in half a minute');
    default: return plain('unavailable', error === undefined ? 'No Astra designer is available' : 'ChatGPT could not be reached or gave no usable answer');
  }
}

interface SlotUsage {
  pending: number; completed: number; failures: number;
  lastElapsedMs?: number; lastQueueMs?: number; lastSource?: Proposal['source'];
}

export class OlympusEngine {
  private readonly options: z.output<typeof EngineOptionsSchema>;
  private readonly store: Store;
  private readonly queue: InferenceQueue<Decision>;
  // A design with its repairs takes minutes. In its own lane it never keeps a conversation waiting.
  private readonly designs: InferenceQueue<Decision>;
  private readonly provider: ProviderRouter | undefined;
  private readonly playerModels: ProviderRouter | undefined;
  private readonly pending = new Map<string, { hash: string; callers: number }>();
  private readonly slotUsage = new Map<string, SlotUsage>();
  private readonly shutdown = new AbortController();
  private readonly triage: ChatTriage | undefined;
  private readonly dialogue = new Map<string, { at: number; turns: { question: string; reply: string }[] }>();
  private readonly lines = new Map<string, number>();
  private closed = false;

  constructor(options: EngineOptions, credential?: ReadCredential, private readonly plan?: ChatPlan) {
    this.options = EngineOptionsSchema.parse({ ...options, agents: { ...defaults(), ...options.agents } });
    const profile = profiles[this.options.profile];
    const { concurrency, capacity, minIntervalMs, keepAliveSeconds, contextTokens } = profile;
    this.queue = new InferenceQueue({ concurrency, capacity, minIntervalMs, ...options.queue });
    this.designs = new InferenceQueue({ capacity: 8, minIntervalMs, ...options.queue, concurrency: 3, timeoutMs: designTime.studio });
    if (options.ollama || options.models) {
      this.provider = ProviderRouter.local(options.ollama?.model, this.options.models ?? {},
        { keepAliveSeconds, contextTokens, ...options.ollama });
    } else if (options.routing) {
      this.provider = new ProviderRouter(options.routing, credential);
    }
    if (plan) {
      if (options.routing || !this.options.ownerIds.includes(plan.ownerId)) {
        throw new Error('ChatGPT plan requires an authorized owner and separate provider settings');
      }
      this.provider ??= new ProviderRouter();
      this.provider.attachPlan(plan);
    }
    this.playerModels = this.provider?.localDialogue();
    this.store = new Store(this.options.database);
    try {
      const triage = this.options.chatTriage;
      this.triage = triage?.enabled ? new ChatTriage(triage, this.queue, this.provider?.localModels() ?? [],
        { keepAliveSeconds, contextTokens }) : undefined;
    } catch (error) {
      this.store.close();
      throw error;
    }
  }

  /** Informational categories only. Chat text never reaches a route, memory, prompt or action. */
  unansweredChat(input: unknown) { return this.triage?.accept(input) ?? false; }
  chatTriage(worldId: string) { return this.triage?.snapshot(worldId) ?? triageOff; }
  get chatTriageActive() { return this.triage?.usable ?? false; }

  async warmup() {
    if (this.closed || this.options.routing) return;
    await this.provider?.warmup({ eco: 0, balanced: 2, maximum: 3 }[this.options.profile], this.shutdown.signal);
  }

  agentInference(agentId: string) {
    const target = this.provider?.assignment(agentId, 'dialogue') ?? this.provider?.assignment(agentId, 'command')
      ?? this.provider?.assignment(agentId, 'architecture') ?? this.provider?.assignment(agentId, 'situation');
    const stats = this.slotUsage.get(agentId) ?? { pending: 0, completed: 0, failures: 0 };
    return { ...stats, model: target?.model ?? null, provider: target?.name ?? null,
      health: target ? target.health ?? 'unknown' : 'deterministic' };
  }

  allowsSituation(agentId: string) { return this.provider?.enabled('situation', agentId) ?? false; }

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
    const text = instruction.trim().replace(/[.!?]+$/u, '').toLowerCase().replaceAll('’', "'");
    const { worldId, agentId, alias, health, food, team } = state;
    const profile = this.options.agents[agentId];
    let reply: string;
    if (/^(?:hi|hello|hey|howdy|good morning|good evening)(?: there)?$/u.test(text)
        || ['hi ', 'hey ', 'hello '].some(start => text === start + alias.toLowerCase())) {
      reply = "Hey! How's it going?";
    } else if (/^(?:what(?:'s| is) (?:the team|everyone|your team) doing|who is working|team status)$/u.test(text)) {
      reply = team?.length ? team.map(person => person.alias + ' (' + person.task.replaceAll('_', ' ') + ')').join(', ') + '.'
        : "I don't have a team update right now.";
    } else if (/^(?:what are you (?:doing|working on|up to)|what(?:'s| is) your (?:job|current task|task)|status)(?: right now)?$/u.test(text)) {
      const current = team?.find(person => person.alias === alias)?.task;
      reply = current === 'idle' ? "I'm free for a task." : current ? 'Current task is ' + current.replaceAll('_', ' ') + '.'
        : "I don't have a current task update.";
      if (profile) reply += ' I focus on ' + profile.specialty + '.';
    } else if (['what do you have', 'what are you carrying', 'what is in your inventory', "what's in your inventory",
      'inventory'].includes(text)) {
      const items = Object.entries(state.inventory).filter(([, n]) => n > 0).slice(0, 5)
        .map(([name, count]) => count + ' ' + name.replaceAll('_', ' '));
      reply = items.length ? "I'm carrying " + items.join(', ') + '.' : "I don't have any supplies to report.";
    } else if (profile && ['who are you', 'what is your goal', "what's your goal", 'what do you do',
      'what are your plans', 'what is your role', 'what can you do'].includes(text)) {
      reply = "I'm " + alias + '. I focus on ' + profile.specialty + '. ' + (profile.goals[0] ?? '');
    } else if (['how are you', 'how are you doing', 'how is your day', "how's your day", "how's it going",
      'how are you feeling', 'how is it going'].includes(text)) {
      reply = (health <= 8 ? "I'm pretty hurt." : food <= 6 ? "I'm getting hungry." : "I'm doing well!") + " How about you?";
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

  /** Words only, built from the message and this player's own facts. The varied wording follows the conversation. */
  private chatLine(instruction: string, state: ValidatedObservation, conversation: string): Action | undefined {
    const turns = this.lines.get(conversation) ?? 0;
    this.lines.delete(conversation);
    this.lines.set(conversation, turns + 1);
    const first = this.lines.keys().next().value;
    if (first && this.lines.size > 64) this.lines.delete(first);
    const line = tidySpeech(smallTalk(instruction, { state, profile: this.options.agents[state.agentId], turns }));
    const action = ActionSchema.safeParse({ type: 'speak', text: line });
    return action.success ? action.data : undefined;
  }

  /** The authenticated game server checks signed sender, allowlist and rate limit. */
  async playerDialogue(input: OwnerCommand, signal?: AbortSignal): Promise<Proposal> {
    const command = CommandSchema.parse(input);
    const { requestId, observation, instruction, ownerName } = command;
    if (!ownerName || observation.allowedActions.some(kind => kind !== 'speak' && kind !== 'wait')) {
      throw new CommandError('unauthorized');
    }
    const direct = this.playerModels?.enabled('dialogue', observation.agentId) || /^what do you remember/iu.test(instruction.trim())
      ? undefined : this.answer(instruction, observation);
    return this.decide('dialogue', requestId, observation, command, { instruction }, direct, 4, signal, undefined, true);
  }

  async generateDialogue(input: OwnerCommand, signal?: AbortSignal): Promise<Proposal> {
    const command = CommandSchema.parse(input);
    if (!this.options.ownerIds.includes(command.ownerId)) throw new CommandError('unauthorized');
    const { requestId, observation, instruction, ownerName } = command;
    observation.allowedActions = observation.allowedActions.filter(kind => kind === 'speak' || kind === 'wait');
    const direct = this.provider?.enabled('dialogue', observation.agentId) ? undefined
      : this.answer(instruction, observation) ?? directAction(instruction, observation, ownerName);
    return this.decide('dialogue', requestId, observation, command, { instruction, ownerName }, direct, 5, signal);
  }

  async designArchitecture(input: z.input<typeof ArchitectureCommand>, signal?: AbortSignal): Promise<Proposal> {
    const command = ArchitectureCommand.parse(input);
    if (!this.options.ownerIds.includes(command.ownerId)) throw new CommandError('unauthorized');
    const { requestId, observation, instruction, ownerName } = command;
    const order = studioOrder(instruction);
    // The server knows what its crew has. Offers written into the text only count without it.
    if (order && command.offer) order.offer = command.offer;
    if (!('studioOnly' in observation) && !command.site && !command.district
        && (command.preview || !command.house && !order)) {
      // Technical builds retain their own validated parameter codes and local resolver.
      const technical = parseTechnicalBrief(instruction);
      if (technical) {
        const model = !technical.exact && this.provider?.enabled('architecture', observation.agentId);
        return this.decide('architecture', requestId, observation, command, { instruction, ownerName, technical },
          model ? undefined : technical.local, 6, signal);
      }
    }
    if (command.house || command.preview) {
      if ('studioOnly' in observation || !this.plan?.designOnly || command.ownerId !== consoleId
          || this.plan.ownerId !== consoleId || ownerName !== undefined || !command.house
          || (!command.preview && instruction !== 'Draw a survival house')
          || this.plan.assignments.get(observation.agentId) !== 'gpt-6.3-astra') throw new CommandError('unauthorized');
      const house = { ...command.house, ...(command.preview && { brief: instruction }), ...(command.problem && { lastProblem: command.problem }) };
      return this.decide('architecture', requestId, observation, command,
        { instruction, house }, undefined, 6, signal);
    }
    if (order) {
      if (!this.plan?.designOnly || command.ownerId !== consoleId || this.plan.ownerId !== consoleId
          || ownerName !== undefined || command.site || command.district
          || this.plan.assignments.get(observation.agentId) !== 'gpt-6.3-astra') throw new CommandError('unauthorized');
      return this.decide('architecture', requestId, observation, command, {instruction,order}, undefined, order.kind === 'section' ? 5 : 6, signal);
    }
    if ('studioOnly' in observation) {
      const brief = parseBrief(instruction);
      if (command.ownerId !== consoleId || ownerName !== undefined || command.site || command.district
          || !brief?.studio || this.plan?.ownerId !== consoleId
          || this.plan.assignments.get(observation.agentId) !== 'gpt-6.3-astra')
        throw new CommandError('unauthorized');
      return this.decide('architecture', requestId, observation, command, { instruction, palette: command.palette },
        undefined, 6, signal, brief);
    }
    observation.allowedActions = observation.allowedActions.filter(kind => kind === 'design' || kind === 'wait');
    if (command.site || command.district) {
      if (!this.plan?.designOnly || command.ownerId !== this.plan.ownerId || ownerName !== undefined
          || this.plan.assignments.get(observation.agentId) !== 'gpt-6.3-astra'
          || command.district && command.ownerId !== consoleId
          || instruction !== (command.district ? 'Review surveyed district' : 'Review surveyed house site'))
        throw new CommandError('unauthorized');
      if (command.district) return this.decide('architecture', requestId, observation, command,
        { instruction, district: command.district }, undefined, 6, signal);
      return this.decide('architecture', requestId, observation, command, { instruction, site: command.site, palette: command.palette },
        undefined, 6, signal);
    }
    const brief = parseBrief(instruction);
    const strict = this.options.requireAstra || this.plan?.designOnly;
    const assigned = this.plan?.designOnly && this.plan.assignments.has(observation.agentId);
    const model = brief && (strict ? assigned : brief.studio || Object.keys(brief.fixed).length < 5)
      && this.provider?.enabled('architecture', observation.agentId);
    return this.decide('architecture', requestId, observation, command, { instruction, ownerName, palette: command.palette },
      model ? undefined : strict ? null : brief?.local ?? null, 6, signal, brief ?? undefined);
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
    task: Task, requestId: string, state: ValidatedObservation | StudioSlot, input: object, objective: {
      instruction: string; ownerName?: string | undefined; trigger?: string;
      site?: Site | undefined; district?: District; palette?: ReasoningInput['palette']; house?: ReasoningInput['house'];
      technical?: TechnicalBrief; order?: StudioOrder;
    },
    direct: Action | null | undefined, priority: number, signal?: AbortSignal, design?: Brief, playerChat = false,
  ): Promise<Proposal> {
    if (this.closed) throw new InferenceError('closed');
    signal?.throwIfAborted();
    const player = 'studioOnly' in state ? undefined : state;
    if (player) player.inventory = Object.fromEntries(Object.entries(player.inventory).sort(([a], [b]) => a.localeCompare(b)));
    const { worldId, agentId } = state;
    const provider = playerChat ? this.playerModels : this.provider;
    if (!playerChat && (task === 'architecture' || (task === 'dialogue' && !this.plan?.designOnly)) && this.plan?.assignments.has(agentId)
        && (!('ownerId' in input) || input.ownerId !== this.plan.ownerId)) throw new CommandError('unauthorized');
    const ref = { requestId, worldId, agentId };
    const hash = sha256(JSON.stringify([playerChat ? 'playerChat' : task, input]));
    const existing = this.store.lookup(ref, hash);
    if (existing) return existing;
    const key = JSON.stringify(ref);
    const current = this.pending.get(key) ?? { hash, callers: 0 };
    if (current.hash !== hash) throw new CommandError('conflict');
    this.pending.set(key, current);
    current.callers++;
    const started = performance.now();
    const owner = 'ownerId' in input ? input.ownerId : undefined;
    const conversation = JSON.stringify([worldId, agentId, owner, playerChat]);
    const usage: SlotUsage = this.slotUsage.get(agentId) ?? { pending: 0, completed: 0, failures: 0 };
    if (this.options.agents[agentId]) this.slotUsage.set(agentId, usage);
    usage.pending++;
    let queued: number | undefined;
    const { house, order } = objective;
    const drawing = house || order;
    try {
      let action: Action = drawing ? refusal() : { type: 'wait' };
      let source: Proposal['source'] = 'fallback';
      const prior = this.dialogue.get(conversation);
      const history = task === 'dialogue' && prior && started - prior.at < 900_000 ? prior.turns : undefined;
      // Memory stays with the owner. A visitor asking about it gets ordinary conversation.
      const known = task === 'dialogue' && !(playerChat && /^what do you remember/iu.test(objective.instruction.trim()))
        && player ? this.answer(objective.instruction, player) : undefined;
      const spoken = task === 'dialogue' && player ? known ?? this.chatLine(objective.instruction, player, conversation) : undefined;
      if (spoken && permitted(spoken, state, task)) action = spoken;
      if (direct && permitted(direct, state, task)) {
        action = direct;
        source = 'deterministic';
      } else if (direct === undefined && provider?.enabled(task, agentId)
          && (player ? player.health > 0 && player.allowedActions.some(kind => kind !== 'wait')
            : task === 'architecture' && (design?.studio || objective.order))) {
        const { alias } = state;
        const { health, food, inventory = {}, visiblePlayers, recipes, placements, allowedActions, team } = player ?? {};
        const brief = task === 'architecture' || task === 'dialogue';
        const memories = playerChat || task === 'architecture' ? [] : this.summarizeMemory({
          worldId, agentId, query: objective.instruction, limit: brief ? 2 : 6,
        });
        const { profile, mood } = this.biography(worldId, agentId);
        const facts = brief ? { instruction: objective.instruction, alias, team: task === 'dialogue' ? team : undefined }
          : { ...objective, alias, health, food, inventory, visiblePlayers, recipes, placements, allowedActions };
        const context = JSON.stringify(task === 'dialogue' ? { profile, mood, health, food, team, scene: player?.scene,
          inventory: Object.fromEntries(Object.entries(inventory).slice(0, 16)) }
          : task === 'architecture' ? { ...facts, specialty: profile?.specialty } : { ...facts, profile, mood });
        const site = objective.site;
        const district = objective.district;
        const survey = house ? houseContext(house) : order ? orderContext(order) : district && districtContext(district);
        const request: ReasoningInput = { task, context: survey ?? context, remoteContext: survey ?? JSON.stringify(site ?? facts), memories,
          ...(task === 'dialogue' && { chat: { alias, latest: objective.instruction, prior: history ?? [] } }),
          ...(district && { district }),
          ...(house && { house }), ...(order && { order }),
          ...(site && { site }),
          ...(objective.palette && { palette: objective.palette }),
          ...(design && { fixed: design.fixed }), ...(design?.studio && { studio: true }), ...(design?.concept && { concept: true }),
          ...(objective.technical && { technical: objective.technical.fixed }) };
        const fingerprint = sha256(JSON.stringify([worldId, agentId, owner, task, request]));
        // A slow or unavailable model cannot turn speech into gameplay. Fallback only
        // reads the authenticated brief and local facts, never the model's output.
        const fallback = !player ? undefined : task === 'dialogue' ? spoken
          : objective.technical ? objective.technical.local
          : this.options.requireAstra || this.plan?.designOnly ? undefined : design?.local;
        // A sleeping model needs time to load. Wait for it when the local line would only be small talk.
        const budget = fallback ? known ? 8000 : task === 'dialogue' ? 20_000 : 16_000 : drawing ? designBudget(request) : undefined;
        // Leave the queue a moment to hand over a sound drawing whose repair ran out of time.
        const deadline = drawing && budget ? started + budget - 2000 : undefined;
        try {
          const candidate = await (drawing ? this.designs : this.queue).submit(fingerprint, priority, token => {
            queued = Math.round(performance.now() - started);
            return provider.generateStructuredPlan(task, deadline ? { ...request, deadline } : request, token, agentId);
          }, signal, provider.assignment(agentId, task)?.name, budget);
          if ((!playerChat || candidate.action.type === 'speak') && permitted(candidate.action, state, task)) {
            action = ActionSchema.parse(candidate.action);
            source = candidate.source;
          }
        } catch (error) {
          signal?.throwIfAborted();
          if (!(error instanceof InferenceError) && !(error instanceof DOMException && error.name === 'TimeoutError')) {
            throw error;
          }
          if (drawing) action = refusal(error);
        }
        if (source === 'fallback' && fallback && permitted(fallback, state, task)) action = fallback;
      }
      signal?.throwIfAborted();
      if (this.closed) throw new InferenceError('closed');
      const proposal = this.store.saveProposal({ ...ref, action, source }, hash);
      if (task === 'dialogue' && proposal.action.type === 'speak' && source === 'ollama' && current.callers === 1) {
        const prior = this.dialogue.get(conversation);
        const turns = prior && started - prior.at < 900_000 ? prior.turns.slice(-1) : [];
        turns.push({ question: objective.instruction.slice(0, 180), reply: proposal.action.text });
        this.dialogue.delete(conversation);
        this.dialogue.set(conversation, { at: performance.now(), turns });
        const first = this.dialogue.keys().next().value;
        if (first && this.dialogue.size > 64) this.dialogue.delete(first);
      }
      usage.lastElapsedMs = Math.round(performance.now() - started);
      usage.lastQueueMs = queued ?? (source === 'fallback' ? usage.lastElapsedMs : 0);
      usage.lastSource = source;
      if (source === 'fallback') usage.failures++; else usage.completed++;
      return proposal;
    } finally {
      usage.pending--;
      if (--current.callers === 0) this.pending.delete(key);
    }
  }

  recordOutcome(outcome: Outcome) { this.store.recordOutcome(outcome); }
  remember(memory: MemoryInput) { return this.store.remember(memory); }
  correctMemory(id: string, memory: MemoryInput) { return this.store.correct(id, memory); }
  recall(input: MemoryQuery) { return this.store.recall(input); }

  /** Extractive summary with provenance. The provider trims whole records to its actual budget. */
  summarizeMemory(input: MemoryQuery): string[] {
    return this.recall(input).filter(m => !m.source.startsWith('server:') || !/^\{"type":"(?:speak|design|drawing|schematic|masterplan|technical)"/u.test(m.text))
      .map(({ category, text, confidence, source }) =>
      JSON.stringify({ category, text: [...text].slice(0, 256).join(''), confidence, source }));
  }

  getCapabilities() { return this.provider?.getCapabilities() ?? []; }

  getUsageStatus() {
    return { queue: this.queue.status(), designs: this.designs.status(), providers: this.provider?.getUsageStatus() ?? {} };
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
    this.shutdown.abort();
    this.dialogue.clear();
    this.lines.clear();
    this.triage?.close();
    this.queue.close();
    this.designs.close();
    this.store.close();
  }
}
