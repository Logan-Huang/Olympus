import { createInterface } from 'node:readline/promises';
import { consoleId, launch } from './launcher.js';
import { ChatPlan, catalog, manage } from './plan-provider.js';
import { accessToken, signIn, signOut } from './plan-identity.js';
import { PlanStore } from './plan-storage.js';
import { slots } from './profiles.js';

const help = [
  'Interactive ChatGPT plan access for your local Olympus console',
  'npm run plan -- login     Add or reconnect an account in the system browser',
  'npm run plan -- accounts  Show local registrations',
  'npm run plan -- models    List models available to the selected account',
  'npm run plan -- play      Choose players, models and a request cap, then start local play',
  'npm run plan -- logout    Revoke the selected session and erase local tokens',
  'Manage usage at ' + manage,
].join('\n');

async function run(command: string | undefined): Promise<number> {
  if (process.argv.length < 4 && (!command || command === 'help')) {
    console.info(help);
    return 0;
  }
  if (!process.stdin.isTTY || !process.stdout.isTTY || process.argv.length !== 3
      || !command || !['login', 'logout', 'models', 'accounts', 'play'].includes(command)) {
    console.error('Use an interactive terminal and one operation.\n' + help);
    return 2;
  }
  if (command === 'play' && process.env['OLYMPUS_PROVIDERS_FILE']) {
    console.error('Unset OLYMPUS_PROVIDERS_FILE before using interactive plan access.');
    return 2;
  }
  await using store = await PlanStore.open();
  const { accounts } = store.data;
  const ui = createInterface({ input: process.stdin, output: process.stdout, historySize: 0 });
  const cancel = new AbortController();
  ui.on('SIGINT', () => { cancel.abort(); ui.close(); });
  ui.on('close', () => cancel.abort());
  const ask = (prompt: string) => ui.question(prompt + ' ', { signal: cancel.signal });
  try {
    console.info('ChatGPT accounts on this host');
    accounts.forEach((row, index) => console.info('%d. %s (%s)', index + 1, row.email,
      row.credentials ? 'connected' : 'signed out'));
    if (!accounts.length) console.info('No registrations. Use npm run plan -- login to connect.');
    if (command === 'accounts') return 0;
    const registering = command === 'login';
    if (!accounts.length && !registering) return 2;
    const selection = accounts.length ? await ask(registering ?
      'Choose an account number or type new for a new registration.' : 'Choose an account number.') : 'new';
    const current = /^[0-9]+$/u.test(selection) && accounts[Number(selection) - 1] || undefined;
    if (!current && (!registering || selection !== 'new')) return 2;
    if (registering) {
      console.info('Use your ChatGPT plan or credits for eligible requests. Manage usage at ' + manage);
      if (await ask('Continue with ChatGPT in your browser? [y/N]') !== 'y') return 0;
      const account = await signIn(store, current);
      console.info('Connected account %d (%s).', accounts.indexOf(account) + 1, account.email);
      if (!store.data.welcome) {
        console.info("You're using your ChatGPT plan. Eligible requests share plan usage or credits.");
        console.info('Manage usage at ' + manage);
        await ask('Got it [enter]');
        store.data.welcome = true;
        store.save();
      }
      return 0;
    }
    if (!current?.credentials) {
      console.error('Please sign in again with npm run plan -- login.');
      return 2;
    }
    console.info('Account %d (%s)', accounts.indexOf(current) + 1, current.email);
    if (command === 'logout') {
      if (await ask('Sign out and revoke this session? [y/N]') !== 'y') return 0;
      console.info(await signOut(store, current) ? 'Signed out.' :
        'Signed out locally. Remote revocation could not be confirmed. Disconnect Olympus in ChatGPT Settings.');
      return 0;
    }
    const token = accessToken(store, current);
    const models = await catalog(token);
    console.info('Using ChatGPT plan. Manage usage at ' + manage);
    if (!models.length) {
      console.error('No eligible models. Check your account settings.');
      return 2;
    }
    models.forEach((row, index) => console.info('%d. %s (%s)', index + 1, row.display_name, row.slug));
    if (command === 'models') return 0;
    console.info('Player slots: %s', slots.join(', '));
    const selectionText = await ask('Assign model numbers to slots, e.g. Atlas=1,Athena=2');
    const choices = new Map<string, string>();
    for (const pair of selectionText.split(',')) {
      const [, slot, number] = /^([A-Za-z]+)=([1-9][0-9]*)$/u.exec(pair.trim()) ?? [];
      const selected = models[Number(number) - 1];
      if (!slot || !selected || !slots.some(s => slot === s) || choices.has(slot)) {
        console.error('Use unique roster slots and available model numbers.');
        return 2;
      }
      choices.set(slot, selected.slug);
    }
    const cap = await ask('Maximum requests across all chosen players this launch (1–100)?');
    if (!/^(?:[1-9]\d?|100)$/u.test(cap)) return 2;
    const plan = new ChatPlan(consoleId, choices, Number(cap), token, reason => {
      if (reason === 'cap') console.info('Last authorized plan request for this launch. Further requests stay local.');
      else if (reason === 'limit') console.warn('ChatGPT usage limit reached. Manage usage at ' + manage);
      else console.warn('ChatGPT plan access unavailable. Stop this session and reconnect with npm run plan -- login.');
    });
    choices.forEach((model, slot) => console.info('%s uses %s', slot, model));
    console.info('Only console talk and architecture requests for these players go to OpenAI.');
    console.info('Olympus sends the instruction and player alias. Dialogue includes current team aliases and tasks.');
    console.info('This can consume shared usage or credits. The request count is not a spending limit.');
    console.info('Up to %d requests this launch. Manage usage at %s', Number(cap), manage);
    if (await ask('Type USE PLAN to authorize and start the local server.') !== 'USE PLAN') return 0;
    ui.close();
    return await launch('dev', [], plan);
  } finally { ui.close(); }
}

try {
  process.exitCode = await run(process.argv[2]);
} catch {
  console.error('Plan operation failed or cancelled. Check for another session, OS vault access and plan permissions.');
  console.error('Refresh your sign-in with npm run plan -- login or manage access at ' + manage);
  process.exitCode = 1;
}
