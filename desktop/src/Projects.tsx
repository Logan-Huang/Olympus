import { useState } from 'react';
import { Boxes, ChevronRight, FileBox, Hammer, Layers, PencilRuler, RotateCw } from 'lucide-react';
import { activeProject, BlueprintFile, humanize, position, type Project } from './data';
import type { Monitor } from './monitor';
import type { Ask } from './Controls';
import { Empty, Mark, StateTag } from './ui';

const tones: Record<string, string> = {
  oak: '#f2cc93', birch: '#e8d8a5', spruce: '#b48655', jungle: '#d59573',
  acacia: '#d9794c', dark_oak: '#88604a', mangrove: '#ad564a', cherry: '#ecb3bb',
  pale_oak: '#e5dbcd', poplar: '#d3c587', crimson: '#99465f', warped: '#429886', bamboo: '#d8c16b',
};
function woodTone(item: string) {
  return tones[item.replace(/^minecraft:/, '').replace(/_(planks|door)$/, '')] ?? '#e0b47a';
}

export function Preview({ project }: { project: Project }) {
  const [turns, rotate] = useState(2);
  const [roof, cover] = useState(true);
  const blocks = project.blocks.filter(block => roof || block.role !== 'roof').map(block => {
    let { x, z } = block;
    for (let n = 0; n < turns; n++) [x, z] = [-z, x];
    return { ...block, x, z, u: (x - z) * 20, v: (x + z) * 10 - block.y * 22 };
  }).sort((a, b) => a.x + a.z - b.x - b.z || a.y - b.y);
  if (!blocks.length) return <Empty icon={Boxes} title="No blueprint available">The plan will appear after the site survey.</Empty>;
  const left = Math.min(...blocks.map(b => b.u)) - 48, right = Math.max(...blocks.map(b => b.u)) + 48;
  const top = Math.min(...blocks.map(b => b.v)) - 52, bottom = Math.max(...blocks.map(b => b.v)) + 63;
  const minZ = Math.min(...blocks.map(b => b.z)), maxZ = Math.max(...blocks.map(b => b.z));
  const maxX = Math.max(...blocks.map(b => b.x));
  return <div className="blueprint">
    <svg role="img" aria-label="Isometric planned structure" viewBox={[left, top, right - left, bottom - top].join(' ')}>
      {blocks.map(({ u, v, role, item, x, z }, i) => {
        const color = woodTone(item);
        const doorPlane = z === maxZ ? '1 .5 0 1 -20 -22' : z === minZ ? '1 .5 0 1 0 -32'
          : x === maxX ? '1 -.5 0 1 0 -12' : '1 -.5 0 1 -20 -22';
        return <g key={i} transform={`translate(${u} ${v})`} stroke="#3c3024" strokeWidth=".7" strokeLinejoin="round">
          <title>{humanize(item)}</title>
          {role === 'light' ? <><path d="M0 24V8" stroke="#ac7753" strokeWidth="3"/><circle r="3.2" cy="7" fill="#ffe29a" /></>
            : role === 'door' ? <g transform={`matrix(${doorPlane})`}>
              <rect width="20" height="44" fill={color} /><rect width="20" height="44" fill="#23170f" opacity=".57" />
              <rect x="3" y="4" width="14" height="15" fill="#ccb277"/>
              <path d="M10 4v15M3 12h14" strokeWidth="2"/><circle cx="16" cy="26" r="1.4" fill="#d6b376"/></g>
            : <g fill={color}>
              <path d="M-20 0 0 -10 20 0 0 10Z" />
              <path d="M-20 0 0 10 0 32 -20 22Z" />
              <path d="M0 10 20 0 20 22 0 32Z" />
              <path d="M-20 0 0 10 0 32 -20 22Z" fill="#301604" opacity=".32" />
              <path d="M0 10 20 0 20 22 0 32Z" fill="#301604" opacity=".5" />
              {role === 'roof' && <path d="M-20 0 0 -10 20 0 20 22 0 32 -20 22Z" fill="#332519" opacity=".14" />}
              <path d="M-20 7 0 17 20 7M-20 15 0 25 20 15M-13 -3 7 7M-7 -7 13 3" strokeOpacity=".3" fill="none"/>
            </g>}
        </g>;
      })}
    </svg>
    <div className="row"><button onClick={() => rotate((turns + 1) % 4)}><RotateCw size={15}/>Rotate</button>
      {!!project.blocks.some(b => b.role === 'roof') && <button aria-pressed={!roof} onClick={() => cover(!roof)}><Layers size={15}/>{roof ? 'Hide roof' : 'Show roof'}</button>}</div>
  </div>;
}

function Planner({ monitor: m, ask }: { monitor: Monitor; ask: Ask }) {
  const plan = m.data?.project;
  if (m.file || !m.managed || activeProject(plan)) return null;
  const preview = plan?.status.startsWith('preview');
  const unsupported = preview && plan?.status !== 'preview ready';
  const ready = m.data?.agents.filter(a => a.online && a.state === 'idle').map(a => a.alias) ?? [];
  const first = m.host?.blueprintFiles?.find(name => BlueprintFile.safeParse(name).success);
  return <section className="panel padded planner">
    <div className="row spread wrap">
      <h2><Boxes size={17}/>Shelter planner</h2>
      <div className="row wrap">
        <button disabled={!m.canSend} onClick={() => ask({ type: 'design', width: 3, depth: 4, wood: 'oak', turns: 0 })}>
          <PencilRuler size={15}/>Design shelter</button>
        <button disabled={!m.canSend || !first} onClick={() => first && ask({ type: 'preview', file: first })}>
          <FileBox size={15}/>Preview blueprint</button>
        {!unsupported && <button className="primary" disabled={!m.canSend || m.data?.stopped || ready.length < 3}
          onClick={() => ask({ type: preview ? 'build' : 'base', leader: ready[0]!, left: ready[1]!, right: ready[2]! })}>
          <Hammer size={15}/>{preview ? 'Build preview' : 'Build starter base'}</button>}
      </div>
    </div>
    {!first && <p>For file previews, place a JSON, NBT, Schem or Litematic shelter in <code>server/run/config/olympus-blueprints</code>.</p>}
    {!unsupported && (m.data?.stopped ? <p>Resume agents to start construction.</p> : ready.length < 3 &&
      <p>Construction requires three idle agents on the ground in the Overworld, within 24 blocks of the leader. Currently idle · {ready.length}.</p>)}
  </section>;
}

export function Projects({ monitor: m, inspect, ask }: { monitor: Monitor; inspect: (agent: string) => void; ask: Ask }) {
  const plan = m.data?.project;
  const planner = <Planner monitor={m} ask={ask}/>;
  if (!plan) return <>{planner}<section className="panel blank">
    <Empty icon={Boxes} title="No construction project">
      {m.managed ? 'Design a shelter, preview a local blueprint or start the standard three-agent build.'
        : 'A running server can report its selected blueprint and construction progress here.'}
    </Empty>
  </section></>;
  const preview = plan.status.startsWith('preview');
  const supported = plan.status === 'preview ready';
  const percent = plan.total ? Math.round(plan.completed * 100 / plan.total) : 0;
  const width = Math.max(0, ...plan.blocks.map(b => b.x + 1));
  const depth = Math.max(0, ...plan.blocks.map(b => b.z + 1));
  const tone = supported || plan.status.startsWith('built ') ? 'good' : /halted|incomplete/.test(plan.status) ? 'danger' : 'amber';
  return <>{planner}
    <div className="split">
      <section className="panel">
        <div className="panel-title"><h2>{plan.name}</h2><StateTag tone={tone} text={humanize(plan.status)} /></div>
        <Preview key={plan.name} project={plan} />
        <div className="padded">
          {preview ? <>
            <div className="row spread">
              <h3>Planned footprint</h3><span className="mono">{width} × {depth} · {plan.total} placements</span>
            </div>
            <p>{supported ? 'The server approved this layout. The crew still needs a safe site and enough supplies.'
              : 'Preview only. Relative to the entrance, use 3–7 blocks across and 4–7 deep. Place any torch in line with the door.'}</p>
          </> : <>
            <div className="row spread"><h3>Construction progress</h3>
              <span className="mono">{plan.completed} / {plan.total} · {percent}%</span></div>
            <span className="bar wide"><i style={{ width: percent + '%' }} /></span>
            <p>Planned geometry · {position(plan) === '—' ? 'Survey pending' : 'Origin ' + position(plan)}</p>
          </>}
        </div>
      </section>
      <div className="stack">
        <section className="panel padded">
          <h2>Materials</h2>
          <dl className="facts">{Object.entries(plan.materials).map(([item, count]) =>
            <div key={item}><dt className="row"><i className="swatch" style={{ background: woodTone(item) }}/>{humanize(item)}</dt>
              <dd className="mono">{count}</dd></div>)}</dl>
          {!Object.keys(plan.materials).length && <p>Requirements pending.</p>}
        </section>
        {!!plan.workers.length && <section className="panel padded"><h2>Assigned agents</h2>
          {plan.workers.map(name => {
            const worker = m.data?.agents.find(a => a.alias === name);
            return <button key={name} className="location" disabled={!worker} onClick={() => inspect(name)}>
              <Mark slot={worker?.slot ?? name} /><span>{name}</span><ChevronRight size={14} /></button>;
          })}
        </section>}
      </div>
    </div>
  </>;
}
