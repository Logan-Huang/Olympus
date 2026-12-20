import { createHash } from 'node:crypto';
import { z } from 'zod';
import { consoleId } from './launcher.js';
import { ChatPlan, catalog, slug } from './plan-provider.js';
import { accessToken, signIn, signOut } from './plan-identity.js';
import type { Account, PlanStore } from './plan-storage.js';
import { slots } from './profiles.js';

const id = z.string().regex(/^[a-f0-9]{64}$/u);
export const accountAction = z.discriminatedUnion('type', [
  z.strictObject({ type: z.literal('accounts') }),
  z.strictObject({ type: z.literal('login'), id: id.optional() }),
  z.strictObject({ type: z.literal('welcome') }),
  z.strictObject({ type: z.literal('logout'), id }),
  z.strictObject({ type: z.literal('models'), id }),
]);
export const planLaunch = z.strictObject({
  id, consent: z.literal(true), designOnly: z.boolean().optional(), cap: z.int().min(1).max(100), model: slug,
  slots: z.array(z.enum(slots)).min(1).max(slots.length).refine(list => new Set(list).size === list.length),
}).refine(o => !o.designOnly || (o.model === 'gpt-6.3-astra' && o.slots.length === slots.length));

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

export async function desktopPlan(store: PlanStore, input: unknown) {
  const options = planLaunch.parse(input);
  const account = select(store, options.id);
  const token = accessToken(store, account);
  if (!(await catalog(token)).some(m => m.slug === options.model)) throw new Error('Model unavailable');
  return new ChatPlan(consoleId, new Map(options.slots.map(s => [s, options.model])), options.cap, token,
    reason => console.info('Olympus plan ' + reason), options.designOnly);
}
