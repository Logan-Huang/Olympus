import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { launch } from './launcher.js';
import { PlanStore } from './plan-storage.js';
import { accountAction, manageAccount, desktopPlan, draftOptions, studioDraft } from './desktop-plan.js';
import { slots } from './profiles.js';

async function main() {
  const options = process.env['OLYMPUS_DESKTOP_PLAN'];
  delete process.env['OLYMPUS_DESKTOP_PLAN'];
  if (!options || Buffer.byteLength(options) > 24_576) return 2;
  const input: unknown = JSON.parse(options);
  if (process.argv[2] === 'account' && process.argv.length === 3) {
    const action = accountAction.parse(input);
    if (action.type === 'accounts' && !existsSync(join(homedir(), '.olympus', 'plan', 'accounts.bin'))) {
      console.info(JSON.stringify({ accounts: [], models: [], welcome: false }));
      return 0;
    }
    await using store = await PlanStore.open();
    console.info(JSON.stringify(await manageAccount(store, action)));
    return 0;
  }
  if (process.argv[2] === 'draft' && process.argv.length === 3) {
    const { id, instruction, consent, requests } = draftOptions.parse(input);
    await using store = await PlanStore.open();
    const plan = await desktopPlan(store, { id, consent, designOnly: true, slots, model: 'gpt-6.3-astra', cap: requests },
      () => {});
    console.info(JSON.stringify(await studioDraft(plan, instruction)));
    return 0;
  }
  if (process.argv[2] !== 'start' || process.env['OLYMPUS_PROVIDERS_FILE']) return 2;
  await using store = await PlanStore.open();
  return await launch('dev', process.argv.slice(3), await desktopPlan(store, input));
}
try { process.exitCode = await main(); }
catch {
  console.error('Olympus launcher failed. Check ChatGPT account access.');
  process.exitCode = 1;
}
