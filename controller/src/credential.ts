import { createInterface } from 'node:readline/promises';
import { Writable } from 'node:stream';
import { ServiceSchema } from './api.js';
import { entry } from './vault.js';

async function readSecret(): Promise<string> {
  const discard = new Writable({ write(_chunk, _encoding, next) { next(); } });
  const prompt = createInterface({ input: process.stdin, output: discard, terminal: true, historySize: 0 });
  const cancel = new AbortController();
  prompt.once('SIGINT', () => cancel.abort());
  prompt.once('close', () => cancel.abort());
  try {
    process.stderr.write('Developer API key (input hidden): ');
    const key = await prompt.question('', { signal: cancel.signal });
    if (!/^[!-~]{16,512}$/u.test(key)) throw new Error('Invalid key');
    return key;
  } finally {
    prompt.close();
    process.stderr.write('\n');
  }
}

const operation = process.argv[2];
const result = ServiceSchema.safeParse(process.argv[3]);
if (!process.stdin.isTTY || !result.success || process.argv.length !== 4
    || (operation !== 'set' && operation !== 'remove')) {
  console.error('Use an interactive terminal. npm run key -- set|remove openai|anthropic|moonshot');
  process.exitCode = 2;
} else {
  try {
    const credential = await entry(result.data);
    if (operation === 'remove') {
      console.info(await credential.deleteCredential() ? 'Credential removed.' : 'Credential already absent.');
    } else {
      await credential.setPassword(await readSecret());
      console.info('Credential saved in the OS credential store. Paid inference stays off until configured.');
    }
  } catch {
    console.error('Credential operation failed or cancelled. Check access to the OS credential store.');
    process.exitCode = 1;
  }
}
