import { spawn } from 'node:child_process';
import { z } from 'zod';
import { once } from 'node:events';
import { mkdirSync, mkdtempDisposableSync, readFileSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { isAbsolute, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { listenBridge } from './bridge.js';
import { IdSchema } from './contracts.js';
import { RoutingSchema } from './router.js';
import { readCredential } from './vault.js';
import { OlympusEngine, ProfileSchema, type EngineOptions } from './engine.js';

const consoleId = '00000000-0000-4000-8000-000000000001';
const root = fileURLToPath(new URL('../../../', import.meta.url));
type Mode = 'dev' | 'smoke';

export function configuration(mode: Mode, database: string, env: NodeJS.ProcessEnv): EngineOptions {
  if (mode === 'smoke') return { ownerIds: [consoleId], database };
  const additional = (env['OLYMPUS_OWNER_IDS'] ?? '').split(',').map(s => s.trim()).filter(Boolean);
  const model = env['OLYMPUS_MODEL']?.trim();
  const file = env['OLYMPUS_PROVIDERS_FILE'];
  const profile = env['OLYMPUS_PROFILE'] || undefined;
  if (profile !== undefined && profile !== 'eco' && profile !== 'balanced' && profile !== 'maximum') throw new Error('Bad profile');
  let agents;
  const roster = env['OLYMPUS_AGENTS_FILE'];
  if (roster) {
    const info = statSync(roster);
    if (!info.isFile() || info.size > 32768) throw new Error('Invalid agent profiles');
    agents = z.record(IdSchema, ProfileSchema).parse(JSON.parse(readFileSync(roster, 'utf8')));
  }
  let routing;
  if (file) {
    const stat = statSync(file);
    if (model || !stat.isFile() || stat.size > 32_768) throw new Error('Invalid inference settings');
    routing = RoutingSchema.parse(JSON.parse(readFileSync(file, 'utf8')));
    const consent = (env['OLYMPUS_PAID_SERVICES'] ?? '').split(',').map(value => value.trim());
    for (const target of routing.providers) {
      if (target.kind === 'api' && !consent.includes(target.options.service)) {
        throw new Error('Paid service disabled');
      }
    }
  }
  return {
    ownerIds: Array.from(new Set([consoleId, ...additional.map(id => IdSchema.parse(id))])),
    database,
    ...(routing ? { routing } : {}),
    ...(agents ? { agents } : {}),
    ...(profile ? { profile } : {}),
    ...(model ? { ollama: { model } } : {}),
  };
}

export function childEnvironment(parent: NodeJS.ProcessEnv) {
  const env = { ...parent };
  for (const name of Object.keys(env)) {
    if (/^(?:OLYMPUS_(?:MODEL|PROFILE|AGENTS_FILE|SITUATION_IDS|PROVIDERS_FILE|PAID_SERVICES|BRIDGE_.*|OWNER_IDS)|(?:OPENAI|ANTHROPIC|CLAUDE|GOOGLE|GEMINI|KIMI|MOONSHOT|OLLAMA)_.*|.*(?:API_KEY|AUTH_TOKEN))$/iu.test(name)) {
      delete env[name];
    }
  }
  return env;
}

function wrapper(mode: Mode, extra: string[]) {
  const task = mode === 'dev' ? ':server:runServer' : ':server:smokeTest';
  const args = [task, '--console=plain', ...extra];
  if (process.platform !== 'win32') return { file: './gradlew', args };
  // Windows batch files require cmd.exe. Pass only simple Gradle flags, never shell syntax.
  if (extra.some(arg => !/^[-a-zA-Z0-9_./:=]+$/u.test(arg))) {
    throw new Error('Unsupported Windows Gradle option');
  }
  return { file: process.env['ComSpec'] ?? 'cmd.exe', args: ['/d', '/c', 'gradlew.bat', ...args] };
}

export async function launch(mode: Mode, extra: string[]): Promise<number> {
  const { file, args } = wrapper(mode, extra);
  using temporary = mode === 'smoke' ? mkdtempDisposableSync(join(tmpdir(), 'olympus-smoke-')) : undefined;
  const instance = mode === 'dev' ? process.env['OLYMPUS_INSTANCE_DIR'] : undefined;
  if (instance !== undefined && !isAbsolute(instance)) throw new Error('Expected an absolute instance path');
  const directory = temporary?.path ?? join(instance ?? root, 'controller', 'run');
  mkdirSync(directory, { recursive: true, mode: 0o700 });
  const options = configuration(mode, join(directory, 'memory.sqlite'), process.env);
  const engine = new OlympusEngine(options, readCredential);
  try {
    const bridge = await listenBridge(engine);
    try {
      const env = childEnvironment(process.env);
      if (mode === 'smoke') delete env['OLYMPUS_INSTANCE_DIR'];
      env['OLYMPUS_OWNER_IDS'] = options.ownerIds.filter(id => id !== consoleId).join(',');
      // Grant an event channel only to explicitly configured profiles with an active reasoning route.
      const reasoning = options.ollama || options.routing?.routes.situation?.length;
      env['OLYMPUS_SITUATION_IDS'] = reasoning ? Object.entries(options.agents ?? {})
        .filter(([, profile]) => profile.autonomy === 'autonomous' || profile.autonomy === 'civilization')
        .map(([id]) => id).join(',') : '';
      env['OLYMPUS_BRIDGE_PORT'] = String(bridge.port);
      env['OLYMPUS_BRIDGE_TOKEN'] = bridge.token;
      const providers = engine.getCapabilities();
      const paid = options.routing?.providers.filter(item => item.kind === 'api') ?? [];
      for (const target of paid) {
        console.warn('Paid API enabled for %s, maximum %d attempts this launch.',
          target.options.service, target.options.maxRequests);
      }
      console.info('Olympus controller ready on loopback (%s).', providers.length ? 'inference enabled' : 'deterministic');
      const child = spawn(file, args, { cwd: root, env, shell: false, stdio: 'inherit' });
      const interrupt = () => { child.kill('SIGINT'); };
      const terminate = () => { child.kill('SIGTERM'); };
      process.on('SIGINT', interrupt);
      process.on('SIGTERM', terminate);
      try {
        const [code] = await once(child, 'exit');
        return typeof code === 'number' ? code : 1;
      } finally {
        process.off('SIGINT', interrupt);
        process.off('SIGTERM', terminate);
      }
    } finally {
      await bridge.close();
    }
  } finally {
    engine.close();
  }
}
