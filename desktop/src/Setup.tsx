import { useState, type FormEvent } from 'react';
import { Check, Download, ExternalLink, HardDrive, MemoryStick, Save, ServerCog, ShieldCheck } from 'lucide-react';
import { bytes, RulesSchema } from './data';
import type { Monitor, Page } from './monitor';
import { openDependency, type Rules } from './runtime';
import { StateTag } from './ui';

export function Dependency({ name }: { name: 'jdk' | 'ollama' }) {
  const [failure, fail] = useState(false);
  const java = name === 'jdk';
  const path = java ? 'https://adoptium.net/temurin/releases/?version=25' : 'https://ollama.com/download';
  return <>
    <button type="button" onClick={() => {
      fail(false);
      void openDependency(name).catch(() => fail(true));
    }} title={path}><ExternalLink size={14}/>{java ? 'Get JDK 25' : 'Get Ollama'}</button>
    {failure && <small role="alert" className="wraptext">Open {path} in your browser.</small>}
  </>;
}

export function Setup({ monitor: m, go }: { monitor: Monitor; go: (page: Page) => void }) {
  const server = m.host;
  if (!server || m.file || !m.stopped || m.fault) return null;
  const java = server.prerequisiteError?.includes('JDK 25');
  const fresh = server.rules?.seed != null;
  if (!fresh && !m.needsSetup && !server.upgradePending) return null;
  return <section className="panel padded onboarding">
    <div className="row spread wrap">
      <h2><ServerCog size={18}/>{server.upgradePending ? 'Runtime update' : 'Set up your world'}</h2>
      <small>Olympus {server.appVersion} · Minecraft Java 26.4</small>
    </div>
    {server.upgradePending && <p>The installed runtime changed. The next start verifies a full backup of your world and controller memories before opening either.</p>}
    <div className="setup-list">
      {java && <div><Download size={18}/><div><strong>Install Java first</strong>
        <p>Choose a JDK 25 build for this computer. Restart Olympus after installation.</p></div><Dependency name="jdk"/></div>}
      {!server.eulaAccepted && <div><ShieldCheck size={18}/><div><strong>Review the Minecraft agreement</strong>
        <p>Acceptance applies to this installation.</p></div><button onClick={() => go('Settings')}>Review agreement</button></div>}
      {fresh && <div><HardDrive size={18}/><div><strong>World settings</strong>
        <p>Use a random seed or set one before the first launch. Online authentication stays enabled.</p></div>
        <button onClick={() => go('Settings')}>Configure</button></div>}
      <div><MemoryStick size={18}/><div><strong>Player models · optional</strong>
        <p>Use direct instructions or assign local Ollama models. Bring players online once the world is ready.</p></div>
        <button onClick={() => go('AI providers')}>Choose models</button></div>
      {m.canStart && <div><Check size={18}/><div><strong>Ready to start</strong>
        <p>Use Start server above. The first launch downloads the game dependencies and may take several minutes.</p></div>
        <StateTag text="Ready" tone="good"/></div>}
    </div>
  </section>;
}

export function WorldOptions({ monitor: m, rules }: { monitor: Monitor; rules: Rules }) {
  const [error, fail] = useState('');
  const [saving, save] = useState(false);
  const disabled = !m.canConfigure || saving;
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled) return;
    const form = new FormData(event.currentTarget);
    const value = (name:string) => String(form.get(name) ?? '').trim();
    const next = RulesSchema.safeParse({ revision: rules.revision, maxPlayers: Number(value('maxPlayers')),
      viewDistance: Number(value('viewDistance')), simulationDistance: Number(value('simulationDistance')),
      seed: rules.seed == null ? null : value('seed') });
    if (!next.success) { fail('Use whole numbers in range and a signed 64-bit integer for the optional seed.'); return; }
    fail('');
    save(true);
    try { await m.saveWorldOptions(next.data); }
    catch (reason) { fail(reason instanceof Error ? reason.message : 'Could not save the local settings.'); }
    finally { save(false); }
  }
  return <form className="panel world-options" onSubmit={event => void submit(event)}>
    <div className="row spread wrap">
      <h2><ServerCog size={17}/>Minecraft server</h2>
      <small>{m.stopped ? 'Applies on next launch' : 'Stop the server to edit'}</small>
    </div>
    <div className="rules-inputs">
      {rules.seed != null && <label>World seed<input name="seed" type="text" inputMode="numeric" maxLength={20}
        placeholder="Random" defaultValue={rules.seed} disabled={disabled}/></label>}
      <label>Player limit<input type="number" name="maxPlayers" defaultValue={rules.maxPlayers} min="1" max="100" required disabled={disabled}/></label>
      <label>View distance · chunks<input type="number" name="viewDistance" defaultValue={rules.viewDistance} min="2" max="32" required disabled={disabled}/></label>
      <label>Simulation · chunks<input type="number" name="simulationDistance" defaultValue={rules.simulationDistance} min="2" max="32" required disabled={disabled}/></label>
    </div>
    <p>The player limit includes humans and up to 25 bots. Allow at least 26 for all bots and one human. Greater distances increase server work. {rules.seed != null
      ? 'The seed locks when the world is created.' : 'This world already exists.'}</p>
    {error && <div role="alert" className="alert">{error}</div>}
    <div className="row spread wrap">
      <small>{m.host?.diskFreeBytes == null ? '' : bytes(m.host.diskFreeBytes) + ' free · '}127.0.0.1 · Survival</small>
      <button className="primary" disabled={disabled} type="submit"><Save size={14}/>Save server settings</button>
    </div>
  </form>;
}
