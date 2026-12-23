import { AgentSlots } from './data.ts';
import type { Accounts, PlanLaunch } from './runtime.ts';

export const astraModel = 'gpt-6.3-astra';

// Remember an opaque handle only. Never silently switch accounts after a sign-out or quota error.
export function designProfile(accounts: Accounts['accounts'], preferred: string | null) {
  return accounts.find(a => a.connected && (!preferred || a.id === preferred));
}

export function designGrant(id: string): PlanLaunch {
  return { id, model: astraModel, consent: true, slots: [...AgentSlots.options], designOnly: true, cap: 0 };
}
