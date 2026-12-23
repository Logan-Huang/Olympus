import { spawn } from 'node:child_process';
import { z } from 'zod';
import { once } from 'node:events';
import { existsSync, mkdirSync, mkdtempDisposableSync, readFileSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { isAbsolute, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { MemoryPublisher } from './memory-publisher.js';
import type { ChatPlan } from './plan-provider.js';
import { listenBridge } from './bridge.js';
import { consoleId, IdSchema } from './contracts.js';
import { ModelsSchema, RoutingSchema } from './router.js';
import { readCredential } from './vault.js';
import { OlympusEngine, ProfileSchema, type EngineOptions } from './engine.js';
import { triageSettings } from './chat-triage.js';

export { consoleId };
const root = fileURLToPath(new URL('../../../', import.meta.url));
type Mode = 'dev' | 'smoke';

export function configuration(mode: Mode, database: string, env: NodeJS.ProcessEnv): EngineOptions {
  if (mode === 'smoke') return { ownerIds: [consoleId], database };
  const additional = (env['OLYMPUS_OWNER_IDS'] ?? '').split(',').map(s => s.trim()).filter(Boolean);
  const model = env['OLYMPUS_MODEL']?.trim();
  const raw = env['OLYMPUS_MODELS'];
  if (raw !== undefined && Buffer.byteLength(raw) > 4096) throw new Error('Invalid model assignment');
  const models = raw === undefined ? undefined : ModelsSchema.parse(JSON.parse(raw));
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
    if (model || models || !stat.isFile() || stat.size > 32_768) throw new Error('Invalid inference settings');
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
    ...(models ? { models } : {}),
  };
}

// Start from a narrow OS and runtime environment. Credential names and JVM injection
// variables are open-ended. Trusted bridge and owner fields are supplied after filtering.
const forwarded = new Set([
  'PATH', 'HOME', 'USER', 'LOGNAME', 'LANG', 'LC_CTYPE', 'LC_ALL', 'TZ', 'TERM',
  'TMP', 'TEMP', 'TMPDIR', 'JAVA_HOME', 'GRADLE_USER_HOME',
  'SYSTEMROOT', 'WINDIR', 'COMSPEC', 'PATHEXT', 'OS', 'PROGRAMDATA', 'PROGRAMFILES',
  'PROGRAMFILES(X86)', 'PROGRAMW6432', 'APPDATA', 'LOCALAPPDATA', 'USERPROFILE',
  'USERNAME', 'HOMEDRIVE', 'HOMEPATH', 'NUMBER_OF_PROCESSORS', 'PROCESSOR_ARCHITECTURE',
  'OLYMPUS_INSTANCE_DIR', 'OLYMPUS_PERFORMANCE', 'OLYMPUS_TARGET_MSPT',
]);

export function childEnvironment(parent: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = {};
  for (const [name, value] of Object.entries(parent)) {
    const upper = name.toUpperCase();
    if (value !== undefined && forwarded.has(upper)) {
      if (upper.startsWith('OLYMPUS_') && process.platform !== 'win32' && upper !== name) continue;
      // Preserve platform spelling (notably ComSpec) but canonicalize instance overrides,
      // so smoke launches remove them even on a case-insensitive host.
      env[upper.startsWith('OLYMPUS_') ? upper : name] = value;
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

export async function launch(mode: Mode, extra: string[], plan?: ChatPlan): Promise<number> {
  if (mode !== 'dev' && plan) throw new Error('Interactive plan requests require development mode');
  const { file, args } = wrapper(mode, extra);
  using temporary = mode === 'smoke' ? mkdtempDisposableSync(join(tmpdir(), 'olympus-smoke-')) : undefined;
  const instance = mode === 'dev' ? process.env['OLYMPUS_INSTANCE_DIR'] : undefined;
  if (instance !== undefined && !isAbsolute(instance)) throw new Error('Expected an absolute instance path');
  const directory = temporary?.path ?? join(instance ?? root, 'controller', 'run');
  mkdirSync(directory, { recursive: true, mode: 0o700 });
  const options = configuration(mode, join(directory, 'memory.sqlite'), process.env);
  if (mode === 'dev' && existsSync(join(directory, 'astra-designs-only'))) {
    if (plan && !plan.designOnly) throw new Error('Select Astra for all designs in AI providers');
    options.requireAstra = true;
  }
  // Smoke launches never categorize chat. See ADR 0023.
  if (mode === 'dev') options.chatTriage = triageSettings(process.env, directory);
  const engine = new OlympusEngine(options, readCredential, plan);
  try {
    await using publisher = new MemoryPublisher(engine, directory);
    const bridge = await listenBridge(engine, publisher.observe);
    try {
      const env = childEnvironment(process.env);
      if (mode === 'smoke') delete env['OLYMPUS_INSTANCE_DIR'];
      env['OLYMPUS_OWNER_IDS'] = options.ownerIds.filter(id => id !== consoleId).join(',');
      // Grant an event channel only to explicitly configured profiles with an active reasoning route.
      env['OLYMPUS_SITUATION_IDS'] = Object.entries(options.agents ?? {})
        .filter(([id, profile]) => engine.allowsSituation(id)
          && (profile.autonomy === 'autonomous' || profile.autonomy === 'civilization'))
        .map(([id]) => id).join(',');
      env['OLYMPUS_BRIDGE_PORT'] = String(bridge.port);
      if (mode === 'dev') env['OLYMPUS_ASTRA_HOUSES'] = plan?.designOnly ? '1' : 'waiting';
      env['OLYMPUS_BRIDGE_TOKEN'] = bridge.token;
      // The server forwards unanswered public chat only with this grant and a usable local model.
      if (engine.chatTriageActive) env['OLYMPUS_CHAT_TRIAGE'] = '1';
      const providers = engine.getCapabilities();
      const paid = options.routing?.providers.filter(item => item.kind === 'api') ?? [];
      for (const target of paid) {
        console.warn('Paid API enabled for %s, maximum %d attempts this launch.',
          target.options.service, target.options.maxRequests);
      }
      console.info('Olympus controller ready on loopback (%s).', providers.length ? 'inference enabled' : 'deterministic');
      if (options.chatTriage?.enabled) {
        console.info('Chat categories %s.', engine.chatTriageActive ? 'use local Ollama' : 'need a local Ollama model');
      }
      const child = spawn(file, args, { cwd: root, env, shell: false, stdio: 'inherit' });
      void engine.warmup().catch(() => console.warn('Local model warmup unavailable'));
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
