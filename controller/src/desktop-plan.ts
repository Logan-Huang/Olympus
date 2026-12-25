import { createHash, randomUUID } from 'node:crypto';
import { z } from 'zod';
import { consoleId } from './launcher.js';
import { ChatPlan, catalog, slug } from './plan-provider.js';
import { accessToken, signIn, signOut } from './plan-identity.js';
import type { Account, PlanStore } from './plan-storage.js';
import { slotId, slots } from './profiles.js';
import { parseBrief } from './design.js';
import { designLimits } from './contracts.js';
import { studioOrder } from './studio-order.js';
import { OlympusEngine } from './engine.js';

const id = z.string().regex(/^[a-f0-9]{64}$/u);
export const accountAction = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('accounts') }),
  z.strictObject({ type: z.literal('login'), id: id.optional() }),
  z.strictObject({ type: z.literal('welcome') }),
  z.strictObject({ type: z.literal('logout'), id }),
  z.strictObject({ type: z.literal('models'), id }),
]);
export const planLaunch = z.strictObject({
  id, consent: z.literal(true), designOnly: z.boolean().optional(), cap: z.int().min(0).max(100), model: slug,
  slots: z.array(z.enum(slots)).min(1).max(slots.length).refine(list => new Set(list).size === list.length),
}).refine(o => o.designOnly ? o.model === 'gpt-6.3-astra' && o.slots.length === slots.length : o.cap > 0);

export const draftOptions = z.strictObject({
  id, consent: z.literal(true),
  instruction: z.string().max(designLimits.request).refine(s => !!studioOrder(s) || s.length <= 512 && !!parseBrief(s)?.concept),
  // One design may need repairs. More than one request only where the owner was told so when they agreed.
  requests: z.int().min(1).max(3).default(1),
});

/** A single, owner-requested design. No launcher, gameplay channels or persistent memory. */
export async function studioDraft(plan: ChatPlan, instruction: string) {
  const order = studioOrder(instruction);
  const brief = order ? undefined : parseBrief(instruction);
  if (!(brief?.concept || order) || !plan.designOnly) throw new Error('Expected an Astra concept draft');
  const { wood, finish } = brief?.fixed ?? {};
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId] }, undefined, plan);
  try {
    const proposal = await engine.designArchitecture({
      requestId: randomUUID(), ownerId: consoleId, instruction,
      observation: { worldId: randomUUID(), agentId: slotId(slots[0]!), alias: 'Studio', studioOnly: true },
      ...(finish && { palette: { panels: finish.panel ? [finish.panel] : [],
        tiles: finish.tile ? [finish.tile] : [], woods: wood ? [wood] : [] } }),
    });
    const a = proposal.action;
    if (order && a.type === 'refused') return 'Refused. ' + a.detail;
    if (order && a.type === 'schematic' && proposal.source === 'chatgpt') return 'Schem '+a.file;
    if (proposal.source === 'chatgpt' && (a.type === 'drawing' || a.type === 'masterplan') && order)
      return 'Astra ' + JSON.stringify(a);
    if (proposal.source !== 'chatgpt' || a.type !== 'design' || !a.studio || !a.concept)
      throw new Error('No approved concept');
    // Use the same closed receipt as the live Studio path. Never return raw model text.
    return ['Studio', a.style, a.width + ' × ' + a.depth, a.wood, a.studio.facade, a.studio.skyline,
      a.studio.garden, ...(a.finish ? [a.finish.panel, a.finish.tile] : []),
      'concept ' + a.concept].join(' · ') + '. Draft only in Design studio.';
  } finally { engine.close(); }
}

function handle(store: PlanStore, row: Account) {
  return createHash('sha256').update(JSON.stringify([store.data.host, row.clientId, row.sub])).digest('hex');
}
function select(store: PlanStore, key: string) {
  const account = store.data.accounts.find(a => handle(store, a) === key);
  if (!account) throw new Error('Choose an existing account');
  return account;
}

export async function manageAccount(store: PlanStore, input: unknown, browser?: (url: string) => Promise<void>) {
  const action = accountAction.parse(input);
  let selected = 'id' in action && action.id ? select(store, action.id) : undefined;
  let revoked: boolean | undefined;
  let models: string[] = [];
  switch (action.type) {
    case 'welcome':
      store.data.welcome = true;
      store.save();
      break;
    case 'login':
      selected = await signIn(store, selected, browser);
      break;
    case 'logout':
      revoked = await signOut(store, select(store, action.id));
      break;
    case 'models':
      models = (await catalog(accessToken(store, select(store, action.id)))).slice(0, 256).map(m => m.slug);
      break;
  }
  return {
    accounts: store.data.accounts.map(a => ({ id: handle(store, a), email: a.email, connected: !!a.credentials })),
    selected: selected ? handle(store, selected) : undefined, models, revoked,
    welcome: !store.data.welcome && store.data.accounts.some(a => a.credentials),
  };
}

export async function desktopPlan(store: PlanStore, input: unknown, alert = (reason: string) => console.info('Olympus plan ' + reason)) {
  const options = planLaunch.parse(input);
  const account = select(store, options.id);
  const token = accessToken(store, account);
  if (!(await catalog(token)).some(m => m.slug === options.model)) throw new Error('Model unavailable');
  return new ChatPlan(consoleId, new Map(options.slots.map(s => [s, options.model])), options.cap, token,
    alert, options.designOnly);
}
