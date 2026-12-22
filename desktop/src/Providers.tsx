import { ChatGPT } from './ChatGPT';
import { useState } from 'react';
import { BrainCircuit, Cable, Cpu, RefreshCw, Save, ShieldCheck } from 'lucide-react';
import { AgentSlots, slotLabel, humanize, LocalModels, matchModel, modelFor, type Inference } from './data';
import type { Monitor } from './monitor';
import { InferenceLimits } from './Profiles';
import { listLocalModels, type Launch } from './runtime';
import { Mark, StateTag } from './ui';
import { Dependency } from './Setup';
import { ChatCategorySetting } from './PublicChat';

type Models = NonNullable<Launch['models']>;

function ModelChoice({ label, value, inherit, tags, disabled, choose }: {
  label: string; value: string | null | undefined; inherit?: string; tags: string[] | null;
  disabled: boolean; choose: (model: string | null | undefined) => void;
}) {
  return <select aria-label={label} title={value ?? inherit} disabled={disabled}
    value={value === undefined ? '#default' : value ?? '#direct'}
    onChange={event => {
      const selection = event.currentTarget.value;
      choose(selection === '#default' ? undefined : selection === '#direct' ? null : selection);
    }}>
    {inherit && <option value="#default">Default · {inherit}</option>}
    <option value="#direct">Direct instructions</option>
    {value && !tags?.includes(value) && <option value={value}>{value}</option>}
    {tags?.map(tag => <option key={tag} value={tag}>{tag}</option>)}
    {!tags?.length && <option disabled>Check Ollama for models</option>}
  </select>;
}

const ms = (value?: number) => value == null ? '—' : Math.round(value).toLocaleString() + ' ms';

function Health({ stats }: { stats?: Inference }) {
  if (!stats) return <>—</>;
  const state = stats.health;
  return <StateTag text={humanize(state)}
    tone={state === 'ready' ? 'good' : state === 'error' || state === 'unavailable' ? 'danger' : state === 'warming' ? 'amber' : ''}/>;
}

function Interpreter({ monitor: m, launch }: { monitor: Monitor; launch: Launch }) {
  const [model, select] = useState(launch.model);
  const [models, assign] = useState<Models>(launch.models ?? {});
  const [profile, choose] = useState(launch.profile);
  const [tags, setTags] = useState<string[] | null>(null);
  const [checking, check] = useState(false);
  const [error, fail] = useState('');
  const [unreachable, offline] = useState(false);
  const disabled = !m.canConfigure || checking;
  const changed = model !== launch.model || profile !== launch.profile ||
    AgentSlots.options.some(slot => models[slot] !== launch.models?.[slot]);
  const connected = tags !== null && !unreachable;
  const current = { model, models };
  const active = new Set(AgentSlots.options.map(slot => modelFor(current, slot)).filter(Boolean)).size;
  const editing = m.stopped;
  const valid = (!model || launch.model === model || !!matchModel(tags, model)) &&
    Object.entries(models).every(([slot, value]) => !value || value === launch.models?.[slot] || !!matchModel(tags, value));
  function setSlot(slot: string, value: string | null | undefined) {
    const next = { ...models };
    if (value === undefined) delete next[slot];
    else next[slot] = value;
    assign(next);
  }
  async function probe() {
    if (checking || !m.native || m.file || m.fault) return;
    check(true);
    offline(false);
    try {
      setTags(LocalModels.parse(await listLocalModels()));
    } catch {
      offline(true);
      setTags(null);
    } finally {
      check(false);
    }
  }
  async function save() {
    if (disabled || !valid || !changed) return;
    fail('');
    try {
      await m.configure({ ...launch, profile, model, models });
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : 'Could not save model assignments.');
    }
  }
  const saveButton = editing && <button className="primary" disabled={disabled || !valid || !changed} onClick={() => void save()}>
    <Save size={15}/>Save for next launch</button>;
  return <>
    <ChatGPT monitor={m}/>
    <section className="panel padded model-intro">
      <div className="row spread wrap">
        <h2><Cable size={17}/>Ollama catalog <StateTag text={checking ? 'Checking' : connected ? 'Reached' : unreachable ? 'Unavailable' : 'Unchecked'}
          tone={connected ? 'good' : unreachable ? 'danger' : ''}/></h2>
        <div className="row wrap">
          <code>127.0.0.1:11434</code>
          {unreachable && <Dependency name="ollama"/>}
          <button className={!tags?.length ? 'primary' : ''} disabled={checking || !!m.fault || m.busy} onClick={() => void probe()}>
            <RefreshCw size={14}/>{checking ? 'Checking…' : 'Check Ollama'}</button>
        </div>
      </div>
      <p role="status">{unreachable ? 'Ollama did not respond. Start it on this computer, then check again.'
        : connected ? tags.length ? tags.length + (tags.length === 1 ? ' local model found.' : ' local models found.') +
          (editing ? ' Choose a shared default or assign a model to each player below.' : ' Stop the server to change assignments.')
          : 'No eligible models found. Install a model in Ollama, then check again.'
        : 'Run Ollama with local weights and cloud features disabled. Check for installed models without sending a prompt.'}</p>
    </section>
    <section className="panel model-panel">
      <div className="panel-title wrap">
        <h2><BrainCircuit size={17}/>Player models</h2>
        <div className="row wrap">
          <small>{!editing ? 'Stop the server to edit' : changed ? 'Unsaved changes' : 'Next launch'} · {active} distinct {active === 1 ? 'model' : 'models'}</small>
          {saveButton}
        </div>
      </div>
      {editing && <div className="model-default row spread wrap">
        <label className="row">Shared default
          <ModelChoice label="Shared default" value={model} tags={tags} disabled={disabled} choose={next => select(next ?? null)}/>
        </label>
        <button disabled={disabled || !Object.keys(models).length} onClick={() => assign({})}>Use default for all</button>
      </div>}
      <div className="table-scroll"><table className="model-grid"><thead><tr>
        <th>Agent</th><th>{editing ? 'Next launch' : 'Model'}</th><th>{editing ? 'Last check' : 'Health'}</th>
        {editing ? <th>Slot</th> : <><th>Pending</th><th>Queue wait</th><th>Last reply</th><th>Failures</th></>}
      </tr></thead><tbody>
        {AgentSlots.options.map(slot => {
          const agent = m.agents.find(a => a.slot === slot);
          const name = agent?.alias ?? slotLabel(slot);
          const stats = agent?.id ? m.memory?.agents[agent.id]?.inference : undefined;
          const effective = modelFor(current, slot);
          const installed = effective && matchModel(tags, effective);
          return <tr key={slot}>
            <td><span className="row"><Mark slot={slot}/>{name}</span></td>
            {editing ? <>
              <td><ModelChoice label={'Model for ' + name} value={models[slot]} tags={tags} disabled={disabled}
                inherit={model ?? 'Direct instructions'} choose={value => setSlot(slot, value)} /></td>
              <td>{!effective ? <small>Direct</small> : !connected ? <small>Unchecked</small>
                : installed ? <StateTag text="Installed" tone="good"/> : <StateTag text="Missing" tone="danger"/>}</td>
              <td className="dim">{slotLabel(slot)}</td>
            </> : <>
              <td className="clipped" title={stats?.model ?? effective ?? ''}>{stats ? stats.model ?? 'Direct instructions' : effective ?? 'Direct instructions'}</td>
              <td><Health stats={stats}/></td>
              <td>{stats?.pending ?? '—'}</td><td>{ms(stats?.lastQueueMs)}</td>
              <td title={stats?.lastSource}>{ms(stats?.lastElapsedMs)}</td><td>{stats?.failures ?? '—'}</td>
            </>}
          </tr>;
        })}
      </tbody></table></div>
      {editing && <div className="model-default row spread wrap">
        <small>Assignments follow the roster slot when an agent is renamed.</small>
      </div>}
      {error && <div role="alert" className="alert">{error}</div>}
    </section>
    <div className="split providers">
      <div className="stack">
        <section className="panel padded launch">
          <InferenceLimits selected={profile} choose={choose} disabled={disabled} />
          <p>For faster replies, choose small local models that fit together in memory. Sharing a model avoids repeated loading.</p>
          {editing && changed && <button className="primary" disabled={disabled || !valid} onClick={() => void save()}>
            <Save size={14}/>Save profile and assignments</button>}
        </section>
        <Privacy/>
        <ChatCategorySetting monitor={m} launch={launch} tags={tags}/>
      </div>
      <div className="stack">
        <Controller monitor={m} launch={launch}/>
        {m.memory && <Usage stats={m.memory}/>}
      </div>
    </div>
  </>;
}

function Usage({ stats }: { stats: NonNullable<Monitor['memory']> }) {
  const queue = stats.queue;
  return <section className="panel padded">
    <h2>Inference this session</h2>
    <dl className="facts">
      <div><dt>Active / waiting</dt><dd>{queue.active} / {queue.waiting}</dd></div>
      {queue.capacity != null && <div><dt>Total job capacity</dt><dd>{queue.capacity}</dd></div>}
      {queue.deduplicated != null && <div><dt>Duplicate requests avoided</dt><dd>{queue.deduplicated}</dd></div>}
      {!!queue.cooldownMs && <div><dt>Cooldown</dt><dd>{ms(queue.cooldownMs)}</dd></div>}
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
      <div><dt>Default interpreter</dt><dd>{launch.model ?? 'Direct instructions'}</dd></div>
      <div><dt>Launch profile</dt><dd>{humanize(launch.profile)}</dd></div>
      <div><dt>Developer API keys</dt><dd>Disabled</dd></div>
    </dl> : <p>Use the desktop app with a stopped server to configure direct instructions or a local Ollama model.</p>}
  </section>;
}

function Privacy() {
  return <section className="panel padded">
    <h2><ShieldCheck size={17}/>Local inference</h2>
    <p>Standard launches use local inference. Ollama receives the instruction and relevant game observations on this computer.</p>
    <p>The controller checks local weights before generation. A fallback response can appear when a model is unavailable. Olympus downloads no models.</p>
  </section>;
}

export function Providers({ monitor: m }: { monitor: Monitor }) {
  const launch = !m.file && m.host?.phase !== 'external' ? m.host?.launch : undefined;
  if (!launch) return <div className="stack"><Controller monitor={m}/><Privacy/></div>;
  return <Interpreter monitor={m} key={JSON.stringify(launch)} launch={launch}/>;
}
