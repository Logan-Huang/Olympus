import { Boxes, ChevronRight, FileBox, Hammer, House, MapPin, MessageCircle, PencilRuler, Store } from 'lucide-react';
import { activeProject, BlueprintFile, humanize, position } from './data';
import type { Monitor } from './monitor';
import type { Ask } from './Controls';
import type { StartChat } from './Messages';
import { Empty, Mark, StateTag } from './ui';

import { Preview } from './Preview';
import { LodgeMark } from './LodgeMark';
import { woodTone, workGroups } from './building';

function Planner({ monitor: m, ask, converse }: { monitor: Monitor; ask: Ask; converse: StartChat }) {
  const plan = m.data?.project;
  if (m.file || !m.managed || activeProject(plan)) return null;
  const preview = plan?.status.startsWith('preview');
  const unsupported = preview && plan?.status !== 'preview ready';
  const ready = m.data?.agents.filter(a => a.online && a.state === 'idle').map(a => a.alias) ?? [];
  const first = m.host?.blueprintFiles?.find(name => BlueprintFile.safeParse(name).success);
  const architect = m.agents.find(a => a.online && a.id && m.memory?.agents[a.id]?.inference?.model)
    ?? m.agents.find(a => a.online);
  return <section className="panel padded planner">
    <div className="row spread wrap">
      <h2><Boxes size={17}/>Building planner</h2>
      <div className="row wrap">
        <button className="lodge-preset" title="Forest lodge · 15 × 9" disabled={!m.canSend}
          onClick={() => ask({ type:'house', style:'lodge', width:15, depth:9, wood:'spruce', turns:-1 })}>
          <LodgeMark/>Forest lodge</button>
        <button disabled={!m.canSend} onClick={() => ask({ type: 'house', style: 'rustic', width: 5, depth: 5, wood: 'oak', turns: -1 })}>
          <House size={15}/>Design house</button>
        {architect && <button disabled={!m.canSend || m.data?.stopped || m.data?.controller !== 'ready'}
          onClick={() => converse(architect.alias, 'design')}><MessageCircle size={15}/>Ask an agent</button>}
        <button disabled={!m.canSend} onClick={() => ask({ type: 'design', width: 3, depth: 4, wood: 'oak', turns: 0 })}>
          <PencilRuler size={15}/>Design shelter</button>
        <button disabled={!m.canSend || !first} onClick={() => first && ask({ type: 'preview', file: first })}>
          <FileBox size={15}/>Preview blueprint</button>
        {!unsupported && <button className="primary" disabled={!m.canSend || m.data?.stopped || ready.length < 3}
          onClick={() => ask({ type: preview ? 'build' : 'base', leader: ready[0]!, left: ready[1]!, right: ready[2]! })}>
          <Hammer size={15}/>{preview ? 'Build preview' : 'Build starter base'}</button>}
      </div>
    </div>
    <p>House plans allow equivalent wood substitutions. File imports keep exact materials.
      {!first && <> Put JSON, NBT, Schem or Litematic files in <code>server/run/config/olympus-blueprints</code>.</>}</p>
    {!unsupported && (m.data?.stopped ? <p>Resume agents to start construction.</p> : ready.length < 3 &&
      <p>Construction requires three idle agents on the ground in the Overworld, within 24 blocks of the leader. Currently idle · {ready.length}.
        {m.agents.some(a => !a.online) && <> <button className="more" onClick={() => ask({ type: 'join', agents: [] })}>Bring agents online<ChevronRight size={13}/></button></>}</p>)}
  </section>;
}

function Settlement({ monitor: m, ask }: { monitor: Monitor; ask: Ask }) {
  const data = m.data;
  if (!data || m.file || !m.managed || data.expansion == null) return null;
  const crew = data.agents.filter(a => a.online && a.mode === 'civilization');
  const worker = data.agents.find(a => a.online && a.state === 'idle');
  return <section className="panel padded planner">
    <div className="row spread wrap">
      <h2><Store size={17}/>Settlement</h2>
      <div className="row wrap">
        <button disabled={!m.canSend || !worker || data.stopped} onClick={() => worker && ask({ type: 'works',
          agent: worker.alias, kind:'road', direction:'north', length:3,
          x: Math.floor(worker.x!), y: Math.floor(worker.y!), z: Math.floor(worker.z!) })}>
          <MapPin size={15}/>Site work</button>
        <button disabled={!m.canSend || data.stopped} onClick={() => ask({ type:'expand', count: data.expansion ?? 0 })}>
          <House size={15}/>Set house queue</button>
      </div>
    </div>
    <p>{data.buildings?.length ?? 0} recorded structures · {data.expansion} houses queued · {crew.length} civilization agents online</p>
    {!worker && <p>Site work requires an idle agent. Choose a location for a road, garden, bridge, wall, bench, lamps, porch, balcony or workshop.</p>}
    {data.expansion > 0 && crew.length < 3 && <p>Set three online agents to Civilization mode to use the house queue.</p>}
  </section>;
}

export function Projects({ monitor: m, inspect, ask, converse }: { monitor: Monitor; inspect: (agent: string) => void; ask: Ask; converse: StartChat }) {
  const plan = m.data?.project;
  const planner = <Planner monitor={m} ask={ask} converse={converse}/>;
  if (!plan) return <>{planner}<section className="panel blank">
    <Empty icon={Boxes} title="No construction project">
      {m.managed ? 'Design a shelter, preview a local blueprint or start the standard three-agent build.'
        : 'A running server can report its selected blueprint and construction progress here.'}
    </Empty>
  </section><Settlement monitor={m} ask={ask}/></>;
  const preview = plan.status.startsWith('preview');
  const supported = plan.status === 'preview ready';
  const large = plan.name.toLowerCase() === 'forest lodge';
  const verified = plan.total > 0 && plan.total === plan.completed && plan.placedIndices?.length === plan.total;
  const percent = plan.total ? Math.round(plan.completed * 100 / plan.total) : 0;
  const width = Math.max(0, ...plan.blocks.map(b => b.x + 1));
  const depth = Math.max(0, ...plan.blocks.map(b => b.z + 1));
  const tone = supported || plan.status.startsWith('built ') ? 'good' : /halted|incomplete/.test(plan.status) ? 'danger' : 'amber';
  return <>{planner}
    <div className="split">
      <section className="panel project-view">
        <div className="panel-title"><h2>{plan.name}</h2><StateTag tone={tone} text={humanize(plan.status)} /></div>
        <Preview key={plan.name} project={plan} terrain={m.data?.terrain ?? []} />
        <div className="padded">
          {preview ? <>
            <div className="row spread">
              <h3>Planned footprint</h3><span className="mono">{width} × {depth} · {plan.total} placements</span>
            </div>
            <p>{large ? (supported ? 'Plan approved. Check the materials and leave open ground around this 15 × 9 site before assigning a crew.' : 'Preview only. Check the latest server activity before assigning a crew.')
              : supported ? 'The server approved this layout. The crew still needs a safe site and enough supplies.'
              : 'Preview only. Check the latest server activity and supported shelter dimensions.'}</p>
          </> : <>
            <div className="row spread"><h3>Construction progress</h3>
              <span className="mono">{plan.completed} / {plan.total} · {percent}%</span></div>
            <span className="bar wide"><i style={{ width: percent + '%' }} /></span>
            <p>{verified ? 'All placements verified' : 'Planned geometry'} · {position(plan) === '—' ? 'Survey pending' : 'Origin ' + position(plan)}</p>
          </>}
        </div>
      </section>
      <div className="stack">
        <section className="panel padded">
          <h2>Materials</h2>{plan.terrainRotation && <p>{plan.x == null ? 'The crew will choose the entrance orientation after it surveys the site.' : 'The crew chose the entrance orientation after surveying the site.'}</p>}
          <dl className="facts">{Object.entries(plan.materials).map(([item, count]) =>
            <div key={item}><dt className="row"><i className="swatch" style={{ background: woodTone(item) }}/>{humanize(item)}</dt>
              <dd className="mono">{count}</dd></div>)}</dl>
          {!Object.keys(plan.materials).length && <p>Requirements pending.</p>}
        </section>
        {!!plan.blocks.length && <section className="panel padded">
          <h2>Construction sequence</h2>
          <dl className="facts">{workGroups(plan).map(group =>
            <div key={group.label}><dt>{group.label}</dt>
              <dd className="mono">{group.count == null ? group.total + ' blocks' : group.count + ' / ' + group.total}</dd></div>)}</dl>
          <p>Wall sections need supported footing. Roof tiers depend on the blocks below. Crews can work on separate sections at once.</p>
        </section>}
        {!!plan.workers.length && <section className="panel padded"><h2>Assigned agents</h2>
          {plan.workers.map(name => {
            const worker = m.data?.agents.find(a => a.alias === name);
            return <button key={name} className="location" disabled={!worker} onClick={() => inspect(name)}>
              <Mark slot={worker?.slot ?? name} /><span>{name}</span><small title={worker?.state}>{worker?.state && humanize(worker.state)}</small><ChevronRight size={14} /></button>;
          })}
        </section>}
      </div>
    </div>
    <Settlement monitor={m} ask={ask}/>
  </>;
}
