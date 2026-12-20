import { useState } from 'react';
import { Check, Cog, Eye, Hammer, Swords, X } from 'lucide-react';
import { activeProject, humanize } from './data';
import type { Monitor } from './monitor';
import { Preview } from './Preview';
import { StateTag } from './ui';
import { bounds, defaultChoice, facings, technicalCode, technicalKinds, technicalProject,
  type Facing, type TechnicalChoice, type TechnicalKind } from './technical';

function Number_({ label, value, range, set }: { label: string; value: number; range: readonly [number, number]; set: (n: number) => void }) {
  return <label>{label}
    <input type="number" min={range[0]} max={range[1]} step={1} value={value}
      onChange={e => set(Math.min(range[1], Math.max(range[0], Math.trunc(Number(e.currentTarget.value) || range[0]))))}/>
  </label>;
}

function Bearing({ label, value, set }: { label: string; value: Facing; set: (f: Facing) => void }) {
  return <label>{label}
    <select value={value} onChange={e => set(e.currentTarget.value as Facing)}>
      {facings.map(f => <option key={f} value={f}>{humanize(f)}</option>)}
    </select>
  </label>;
}

/** Owner-chosen farms and machines. The server generates and checks every block from the code. */
export function TechnicalBuilds({ monitor: m, build }: { monitor: Monitor;
  /** Queues the saved schematic for the Blueprint library's survival preview. */
  build?: (file: string) => void }) {
  const view = m.data?.technical;
  const [choice, choose] = useState<TechnicalChoice>(() => defaultChoice('creeper_farm'));
  const [error, fail] = useState('');
  if (!view || m.file || !m.managed) return null;
  const preview = view.preview;
  const ready = m.canSend && !m.busy && !activeProject(m.data?.project) && !m.data?.stopped;
  const spawners = view.spawners;
  const code = technicalCode(choice);
  const killers = m.data?.agents.filter(a => a.online && a.state === 'idle') ?? [];
  async function send(action: Parameters<Monitor['perform']>[0]) {
    fail('');
    try { await m.perform(action); } catch (reason) {
      fail(reason instanceof Error ? reason.message : 'The server did not accept this request.');
    }
  }
  const pick = (kind: TechnicalKind) => {
    const next = defaultChoice(kind);
    if (next.kind === 'spawner_xp' && spawners[0]) next.mob = spawners[0].mob === 'zombie' ? 'zombie' : 'skeleton';
    choose(next);
  };
  const witnessed = choice.kind === 'spawner_xp'
    ? spawners.filter(s => s.mob === choice.mob) : [];
  return <section className="panel padded technical-builds" aria-label="Technical builds">
    <div className="row spread wrap">
      <div><h2><Cog size={17}/>Technical builds</h2>
        <small>Function-tested farms and machines. Choose a design and its settings. The server generates every block.</small></div>
      <StateTag tone={preview?.approved ? 'good' : preview ? 'amber' : ''} text={view.status}/>
    </div>
    <div className="row wrap" role="group" aria-label="Design">
      {technicalKinds.map(k => <button key={k.kind} aria-pressed={choice.kind === k.kind} title={k.detail}
        onClick={() => pick(k.kind)}>{k.title}</button>)}
    </div>
    <p>{technicalKinds.find(k => k.kind === choice.kind)?.detail}</p>
    <div className="row wrap technical-fields">
      {choice.kind === 'creeper_farm' && <>
        <Number_ label="Arm length" value={choice.arm} range={bounds.arm} set={arm => choose({ ...choice, arm })}/>
        <Number_ label="Layers" value={choice.layers} range={bounds.layers} set={layers => choose({ ...choice, layers })}/>
        <Number_ label="Drop" value={choice.drop} range={bounds.drop} set={drop => choose({ ...choice, drop })}/>
        <Bearing label="Collection" value={choice.collect} set={collect => choose({ ...choice, collect })}/>
      </>}
      {choice.kind === 'spawner_xp' && <>
        <label>Spawner
          <select value={choice.spawner === 'latest' ? 'latest' : choice.spawner.join(',')} onChange={e => {
            const value = e.currentTarget.value;
            const at = spawners.find(s => [s.x, s.y, s.z].join(',') === value);
            choose({ ...choice, spawner: at ? [at.x, at.y, at.z] : 'latest',
              mob: at ? at.mob === 'zombie' ? 'zombie' : 'skeleton' : choice.mob });
          }}>
            <option value="latest">Latest {choice.mob} sighting</option>
            {spawners.filter(s => s.mob === 'skeleton' || s.mob === 'zombie').map(s =>
              <option key={[s.x, s.y, s.z].join(',')} value={[s.x, s.y, s.z].join(',')}>
                {humanize(s.mob)} · {s.x}, {s.y}, {s.z} · seen by {s.witness}</option>)}
          </select>
        </label>
        <label>Mob
          <select value={choice.mob} disabled={choice.spawner !== 'latest'}
            onChange={e => choose({ ...choice, mob: e.currentTarget.value === 'zombie' ? 'zombie' : 'skeleton' })}>
            <option value="skeleton">Skeleton</option><option value="zombie">Zombie</option>
          </select>
        </label>
        <Number_ label="Fall" value={choice.fall} range={bounds.fall} set={fall => choose({ ...choice, fall })}/>
        <Bearing label="Kill window" value={choice.facing} set={facing => choose({ ...choice, facing })}/>
      </>}
      {choice.kind === 'cane_farm' && <>
        <Number_ label="Canes" value={choice.length} range={bounds.length} set={length => choose({ ...choice, length })}/>
        <Bearing label="Facing" value={choice.facing} set={facing => choose({ ...choice, facing })}/>
      </>}
      {choice.kind === 'cobble_generator' && <Bearing label="Stand" value={choice.facing} set={facing => choose({ ...choice, facing })}/>}
    </div>
    {choice.kind === 'spawner_xp' && !witnessed.length && choice.spawner === 'latest' &&
      <p>No crew member has seen a {choice.mob} spawner yet. Explore caves together first. The farm wraps a spawner someone actually saw.</p>}
    {choice.kind === 'spawner_xp' && <p>Spiders are not supported. They are too wide for the drop shaft and climb its walls.</p>}
    <div className="row wrap">
      <button className="primary" disabled={!ready} onClick={() => void send({ type: 'technical', code })}><Eye size={15}/>Preview</button>
      <code className="mono">{code}</code>
    </div>
    {error && <p className="alert" role="alert">{error}</p>}
    {preview && <div className="split technical-preview">
      <section className="panel project-view">
        <div className="panel-title"><h3>{preview.title}</h3>
          <span className="mono">{preview.width} × {preview.depth} × {preview.height}</span></div>
        <Preview key={preview.code} project={technicalProject(preview)} terrain={[]}/>
        <div className="padded">
          {preview.x != null && <p>Origin {preview.x}, {preview.y}, {preview.z}{preview.meet ? ' · crew meets near ' + preview.meet : ''}</p>}
          {preview.notes.map(note => <p key={note}>{note}</p>)}
          <div className="row wrap">
            {!preview.approved && <button className="primary" disabled={!m.canSend || m.busy} onClick={() => void send({ type: 'technicalApprove' })}>
              <Check size={15}/>Approve and save</button>}
            <button disabled={!m.canSend || m.busy} onClick={() => void send({ type: 'technicalClear' })}><X size={15}/>Clear</button>
            {preview.approved && preview.kind === 'spawner_xp' && killers.map(a =>
              <button key={a.id} disabled={!m.canSend || m.busy} title="Walk to the stand and finish weakened mobs"
                onClick={() => void send({ type: 'technicalKill', agent: a.alias })}><Swords size={15}/>Kill window · {a.alias}</button>)}
          </div>
          {preview.approved && preview.file && <div className="row wrap">
            <p>Saved as {preview.file}. The Blueprint library checks it for survival before you choose a crew.</p>
            {build && <button className="primary" disabled={!ready} onClick={() => build(preview.file!)}>
              <Hammer size={15}/>Preview for a crew</button>}
          </div>}
        </div>
      </section>
      <section className="panel padded">
        <h3>Materials</h3>
        <dl className="facts">{Object.entries(preview.materials).map(([item, count]) =>
          <div key={item}><dt>{humanize(item)}</dt><dd className="mono">{count}</dd></div>)}</dl>
        <p>Buckets count water and lava sources. The spawner itself stays in place.</p>
      </section>
    </div>}
  </section>;
}
