import { useState } from 'react';
import { BrainCircuit, Cable, Cpu, RefreshCw, Save, ShieldCheck } from 'lucide-react';
import { humanize, LocalModels, matchModel } from './data';
import type { Monitor } from './monitor';
import { Choices, InferenceLimits } from './Profiles';
import { listLocalModels, type Launch } from './runtime';
import { StateTag } from './ui';

function Interpreter({ monitor: m, launch }: { monitor: Monitor; launch: Launch }) {
  const [ollama, enable] = useState(launch.model !== null);
  const [model, select] = useState(launch.model ?? '');
  const [profile, choose] = useState(launch.profile);
  const [tags, setTags] = useState<string[] | null>(null);
  const [checking, check] = useState(false);
  const [error, fail] = useState('');
  const [unreachable, offline] = useState(false);
  const disabled = !m.canConfigure || checking;
  const provisional = ollama ? model : null;
  const hasChanges = provisional !== launch.model || ollama && profile !== launch.profile;
  const installed = matchModel(tags, model);
  const valid = !ollama || !!installed || !!model && model === launch.model;
  const connected = tags !== null;
  async function probe() {
    if (checking || !m.native || m.file || m.fault) return;
    check(true);
    offline(false);
    setTags(null);
    try {
      const names = LocalModels.parse(await listLocalModels());
      setTags(names);
    } catch {
      offline(true);
    } finally {
      check(false);
    }
  }
  async function save() {
    if (disabled || !valid || !hasChanges) return;
    fail('');
    try {
      await m.configure({ ...launch, profile: ollama ? profile : launch.profile, model: provisional });
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : 'Could not save the interpreter.');
    }
  }
  return <div className="split providers">
    <div className="stack">
      <section className="panel padded launch">
        <div className="row spread wrap"><h2><BrainCircuit size={17} />Instruction handling</h2><small>Next launch</small></div>
        <Choices label="Interpreter" options={['direct instructions', 'local Ollama'] as const}
          selected={ollama ? 'local Ollama' : 'direct instructions'} choose={value => enable(value === 'local Ollama')} disabled={disabled} />
        <p>Direct instructions come first. {ollama ? 'A shared local model can interpret requests outside the direct grammar.'
          : 'The controller uses its built-in grammar. Unrecognized requests leave the agent waiting.'}</p>
        {ollama && <>
          <label className="model-field">Local model
            <select value={model} disabled={disabled || !tags?.length} onChange={event => select(event.currentTarget.value)}>
              <option value="" disabled>{tags?.length ? 'Choose an installed model' : 'Check Ollama for models'}</option>
              {model && !tags?.includes(model) && <option value={model}>{model}</option>}
              {tags?.map(tag => <option key={tag} value={tag}>{tag}</option>)}
            </select>
          </label>
          {connected && model && !installed && <div className="alert">The saved model was unavailable at the last check.</div>}
          <InferenceLimits selected={profile} choose={choose} disabled={disabled} />
        </>}
        <div className="row spread wrap">
          <small>{!m.stopped ? 'Stop the server to change these settings.' : hasChanges ? 'Unsaved changes' : 'Current launch settings'}</small>
          <button className="primary" disabled={disabled || !valid || !hasChanges} onClick={() => void save()}>
            <Save size={15}/>Save for next launch</button>
        </div>
        {error && <div role="alert" className="alert">{error}</div>}
      </section>
      <Privacy/>
    </div>
    <div className="stack">
      <section className="panel padded launch">
        <div className="row spread wrap">
          <h2><Cable size={17}/>Ollama</h2>
          <StateTag text={checking ? 'Checking' : connected ? 'Reached at last check' : unreachable ? 'Unavailable' : 'Unchecked'}
            tone={connected ? 'good' : unreachable ? 'danger' : ''}/>
        </div>
        <div className="row spread wrap">
          <code>127.0.0.1:11434</code>
          <button disabled={checking || !!m.fault || m.busy} onClick={() => void probe()}>
            <RefreshCw size={14}/>{checking ? 'Checking…' : 'Check Ollama'}</button>
        </div>
        <p role="status">{unreachable ? 'Could not read the local model list. Start a compatible Ollama daemon and check again.'
          : connected ? tags.length ? tags.length + (tags.length === 1 ? ' local model found.' : ' local models found.') + ' Select Local Ollama to choose a model.'
            : 'No eligible local models found. Install local weights in Ollama and check again.'
          : 'Check installed models without sending a prompt. Use a trusted local daemon with cloud features disabled.'}</p>
      </section>
      <Controller monitor={m} launch={launch}/>
      {m.memory && <Usage stats={m.memory}/>}
    </div>
  </div>;
}

function Usage({ stats }: { stats: NonNullable<Monitor['memory']> }) {
  const queue = stats.queue;
  return <section className="panel padded">
    <h2>Inference this session</h2>
    <dl className="facts">
      <div><dt>Active / waiting</dt><dd>{queue.active} / {queue.waiting}</dd></div>
      {queue.attempts != null && <div><dt>Attempts</dt><dd>{queue.attempts}</dd></div>}
      {queue.retries != null && <div><dt>Retries</dt><dd>{queue.retries}</dd></div>}
      {queue.timeouts != null && <div><dt>Timeouts</dt><dd>{queue.timeouts}</dd></div>}
    </dl>
    {Object.entries(stats.providers ?? {}).map(([name, usage]) => <div className="usage" key={name}>
      <h3>{name === 'local' ? 'Local Ollama' : humanize(name)}</h3>
      <dl className="facts">
        {usage.model && <div><dt>Model</dt><dd>{usage.model}</dd></div>}
        <div><dt>Requests</dt><dd>{usage.requests}</dd></div>
        {usage.completed != null && <div><dt>Completed</dt><dd>{usage.completed}</dd></div>}
        {usage.requestsRemaining != null && <div><dt>Requests remaining</dt><dd>{usage.requestsRemaining}</dd></div>}
        {usage.cooldownMs != null && usage.cooldownMs > 0 && <div><dt>Cooldown</dt><dd>{Math.ceil(usage.cooldownMs / 1000)} s</dd></div>}
        {usage.inputTokens != null && <div><dt>Input tokens</dt><dd>{usage.inputTokens.toLocaleString()}</dd></div>}
        {usage.outputTokens != null && <div><dt>Output tokens</dt><dd>{usage.outputTokens.toLocaleString()}</dd></div>}
        {usage.lastElapsedMs != null && <div><dt>Last response</dt><dd>{Math.round(usage.lastElapsedMs)} ms</dd></div>}
        {usage.lastModelMs != null && <div><dt>Model duration</dt><dd>{Math.round(usage.lastModelMs)} ms</dd></div>}
      </dl>
    </div>)}
  </section>;
}

function Controller({ monitor: m, launch }: { monitor: Monitor; launch?: Launch }) {
  const link = m.data?.controller;
  return <section className="panel padded">
    <div className="row spread wrap"><h2><Cpu size={17}/>Controller link</h2>
      <StateTag text={link ? humanize(link) : 'Unavailable'} tone={link === 'ready' ? 'good' : ''}/></div>
    <p>The server reports the controller connection. Model availability is checked separately.</p>
    {launch ? <dl className="facts">
      <div><dt>Launch interpreter</dt><dd>{launch.model ?? 'Direct instructions'}</dd></div>
      {launch.model && <div><dt>Launch profile</dt><dd>{humanize(launch.profile)}</dd></div>}
      <div><dt>Paid inference</dt><dd>Disabled</dd></div>
    </dl> : <p>Use the desktop app with a stopped server to configure direct instructions or a local Ollama model.</p>}
  </section>;
}

function Privacy() {
  return <section className="panel padded">
    <h2><ShieldCheck size={17}/>Local inference</h2>
    <p>Desktop launches keep paid providers disabled. Ollama receives the instruction and relevant game observations on this computer.</p>
    <p>The controller checks local weights before generation. A failed request leaves the agent waiting. No models are downloaded by Olympus.</p>
  </section>;
}

export function Providers({ monitor: m }: { monitor: Monitor }) {
  const launch = !m.file && m.host?.phase !== 'external' ? m.host?.launch : undefined;
  if (!launch) return <div className="stack"><Controller monitor={m}/><Privacy/></div>;
  return <Interpreter monitor={m} key={JSON.stringify(launch)} launch={launch}/>;
}
