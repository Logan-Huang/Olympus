import { useState } from 'react';
import { Boxes, ChevronRight, Hammer, House, MapPin, MessageCircle, PencilRuler, Store } from 'lucide-react';
import { activityLabel, activeProject, humanize, position, suggestedCrew } from './data';
import { BlueprintLibrary } from './BlueprintLibrary';
import { TechnicalBuilds } from './TechnicalBuilds';
import { StockPanel } from './StockPanel';
import { DistrictBoard, DistrictGuide } from './DistrictBoard';
import { districtBuilders } from './district';
import type { Monitor } from './monitor';
import type { Ask } from './Controls';
import type { StartChat } from './Messages';
import { Empty, Mark, StateTag } from './ui';

import { Preview } from './Preview';
import { SiteDecisionView } from './SiteDecisionView';
import { LodgeMark } from './LodgeMark';
import { woodTone, workGroups } from './building';
import { tileImage } from './localTiles';
import { houseContinuation, houseProgress } from './houseContinuation';
import { modelSize, plotText, previewBounds } from './houseSize';
import { roomProgress } from './roomProgress';
import { SchematicReport } from './SchematicReport';
import './houseSize.css';

function Rooms({progress,preview,custom}:{progress:NonNullable<ReturnType<typeof roomProgress>>;preview:boolean;custom:boolean}) {
  const {phases,room,left,remaining}=progress;
  return <section className="panel padded plan-rooms">
    <div className="row spread wrap">
      <h2>{custom?'Interior':'Rooms and grounds'}</h2>
      {!!room.planned&&<StateTag tone={preview||!left?'good':'amber'} text={preview?room.planned+' interior blocks':left?left+' interior blocks left':'Interior complete'}/>}
    </div>
    {phases.map(({key,label,total,placed})=><div key={key} className="room-line">
      <div className="row spread wrap"><span>{label}</span>
        <span className={'mono '+(preview?'':placed===total?'complete':'owed')}>{preview?total+' planned':placed+' / '+total}</span></div>
      {!preview&&<span className="bar wide"><i style={{width:100*placed/total+'%'}}/></span>}
    </div>)}
    {custom?(preview?<p>Flooring and furnishings count toward the build total.</p>:
      !!remaining.length&&<details>
        <summary>Interior blocks left to place</summary>
        <dl className="facts">{remaining.map(([item,count])=><div key={item}><dt>{humanize(item)}</dt><dd className="mono">{count}</dd></div>)}</dl>
      </details>):<p>{preview?'The crew lays the floor first and fits out the interior after roofing.':
        'The construction total tracks the shell. Room and garden counts come from verified work on site.'}</p>}
  </section>;
}

function Material({item}:{item:string}) {
  const image = tileImage(item);
  return image
    ? <img width={18} height={18} src={image} alt="" style={{imageRendering:'pixelated', verticalAlign:'middle', marginRight:4, borderRadius:2}}/>
    : <i className="swatch" style={{background:woodTone(item)}}/>;
}

function Planner({ monitor: m, ask, converse }: { monitor: Monitor; ask: Ask; converse: StartChat }) {
  const plan = m.data?.project;
  if (m.file || !m.managed || activeProject(plan)) return null;
  const preview = plan?.status.startsWith('preview');
  const unsupported = preview && plan?.status !== 'preview ready';
  // Studio halls and general schematics both take a free-form crew through the same confirmation.
  const general = !!plan?.custom || !!plan?.schematic;
  const ready = suggestedCrew(districtBuilders(m.data,m.data?.agents??[]), undefined, plan?.crewMaterials,
    preview && (general || plan?.blocks.some(b => b.role.toLowerCase() === 'post')));
  const missing = plan && !plan.custom && /^(halted|interrupted)/u.test(plan.status) && plan.placedIndices
    ? plan.blocks.filter((_,i)=>!plan.placedIndices!.includes(i)) : [];
  const compact = plan?.blocks.every(b=>b.x<7 && b.z<7);
  const ridge = compact && missing.length > 0 && missing.every(b=>b.y===3 && b.role==='roof' && /_(stairs|slab)$/u.test(b.item));
  const builders = ridge && plan ? m.data?.agents.filter(a=>a.online && plan.workers.includes(a.alias) &&
    a.dimension==='minecraft:overworld' && missing.every(b=>
      (a.inventory??[]).reduce((n,s)=>n+(s.item===b.item?s.count:0),0)>=missing.filter(v=>v.item===b.item).length)) : [];
  const checking = m.previewResult?.kind === 'pending';
  const architect = m.agents.find(a => a.online && a.id && m.memory?.agents[a.id]?.inference?.model)
    ?? m.agents.find(a => a.online);
  return <section className="panel padded planner">
    <div className="row spread wrap">
      <h2><Boxes size={17}/>Building planner</h2>
      <div className="row wrap">
        <button className="lodge-preset" title="Foxglove Keep · 15 × 9" disabled={!m.canSend}
          onClick={() => ask({ type:'house', style:'hearth', width:15, depth:9, wood:'spruce', turns:-1 })}>
          <LodgeMark/>Foxglove Keep</button>
        <button disabled={!m.canSend} onClick={() => ask({ type: 'house', style: 'tide', width: 11, depth: 7, wood: 'oak', turns: -1 })}>
          <House size={15}/>Design house</button>
        {architect && <button disabled={!m.canSend || m.data?.stopped || m.data?.controller !== 'ready'}
          onClick={() => converse(architect.alias, 'design')}><MessageCircle size={15}/>Ask an agent</button>}
        <button disabled={!m.canSend} onClick={() => ask({ type: 'design', width: 3, depth: 4, wood: 'oak', turns: 0 })}>
          <PencilRuler size={15}/>Design shelter</button>
        {!unsupported && <button className="primary" disabled={checking || !m.canSend || m.data?.stopped || ready.length < (preview && general ? 1 : 3)}
          onClick={() => ask(preview && general ? {type:'hallCrew', agents:ready.slice(0,3)}
            : { type: preview ? 'build' : 'base', leader: ready[0]!, left: ready[1]!, right: ready[2]! })}>
          <Hammer size={15}/>{preview ? 'Build preview' : 'Build starter base'}</button>}
      </div>
    </div>
    {ridge && <div className="row wrap">
      <strong>{missing.length} roof pieces left</strong>
      {builders?.map(a=><button key={a.id} className="primary" disabled={!m.canSend || m.data?.stopped || a.state!=='idle'}
        onClick={()=>ask({type:'finishRoof',agent:a.alias})}>Finish roof · {a.alias}</button>)}
      <small>Use one original builder with the remaining parts and three ladders or enough wood to craft them. The server checks access and the unfinished side.</small>
    </div>}
    <p>{plan?.custom?'Choose a starting crew. Nearby residents can join with matching materials. The floor starts above clear ground at center height.':
      'Check the exact materials before starting. Other residents can supply the crew and cover for unavailable builders.'}</p>
    {!unsupported && (m.data?.stopped ? <p>Resume agents to start construction.</p> : preview && general ?
      <p>Start with one or more builders within 96 blocks of the plot. Available · {ready.length}</p> : ready.length < 3 &&
      <p>Choose three available workers on the ground in the Overworld. Use a 24-block radius for local projects. House crews can meet on foot from up to 96 blocks away. Available · {ready.length}.
        {m.agents.some(a => !a.online) && <> <button className="more" onClick={() => ask({ type: 'join', agents: [] })}>Bring agents online<ChevronRight size={13}/></button></>}</p>)}
  </section>;
}

function Settlement({ monitor: m, ask }: { monitor: Monitor; ask: Ask }) {
  const data = m.data;
  if (!data || m.file || !m.managed || data.expansion == null) return null;
  const crew = data.agents.filter(a => a.online && a.mode === 'civilization');
  const worker = districtBuilders(data,m.agents)[0];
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
    {!worker && <p>Site work needs a free builder or one who can regroup.</p>}
    {data.expansion > 0 && crew.length < 3 && <p>Set three online agents to Civilization mode to use the house queue.</p>}
  </section>;
}

export function Projects({ monitor: m, inspect, ask, converse, studio, areas, incoming, received }: { monitor: Monitor; inspect: (agent: string) => void; ask: Ask; converse: StartChat; studio:()=>void; areas:()=>void;
  incoming?: string; received?: () => void }) {
  // An approved technical build waits here until the Blueprint library requests its preview.
  const [technical, queue] = useState<string>();
  const plan = m.data?.project;
  // The library comes first: a design sent from the Studio is reviewed, or replaces the active project, here.
  const planner = <><BlueprintLibrary monitor={m} ask={ask} incoming={incoming ?? technical}
      received={() => { received?.(); queue(undefined); }}/><section className="panel padded row spread wrap">
    <div><h2>Design studio</h2><small>Choose a cottage, gallery or manor. Fit the design to your map with Astra.</small></div>
    <div className="row wrap"><button onClick={areas} disabled={!m.data}><MapPin size={15}/>Plan an area</button>
      <button className="primary" onClick={studio}>Open Design studio</button></div>
    <DistrictGuide/>
  </section><DistrictBoard data={m.data} inspect={inspect}/>
    <TechnicalBuilds monitor={m} build={queue}/><Planner monitor={m} ask={ask} converse={converse}/></>;
  if (!plan) return <>{planner}{!m.data?.projects?.length&&<section className="panel blank">
    <Empty icon={Boxes} title="No construction project">
      {m.managed ? 'Design a shelter, preview a local blueprint or start the standard three-agent build.'
        : 'A running server can report its selected blueprint and construction progress here.'}
    </Empty>
  </section>}<StockPanel data={m.data} active={m.active}/><Settlement monitor={m} ask={ask}/></>;
  const preview = plan.status.startsWith('preview');
  const supported = plan.status === 'preview ready';
  const large = plan.name.toLowerCase() === 'forest lodge';
  const verified = plan.total > 0 && plan.total === plan.completed && plan.placedIndices?.length === plan.total;
  const percent = plan.total ? Math.round(plan.completed * 100 / plan.total) : 0;
  const {width,depth} = modelSize(plan);
  const continuation = houseContinuation(plan, m.agents, m.canSend, !!m.data?.stopped);
  const room=roomProgress(plan);
  const decorating = !preview&&!plan.custom&&(verified||plan.status.startsWith('built '))&&room&&(room.left>0||room.grounds);
  const tone = decorating?'amber':supported || plan.status.startsWith('built ') ? 'good' : /halted|incomplete/.test(plan.status) ? 'danger' : 'amber';
  return <>{planner}
    <div className="split">
      <section className="panel project-view">
        <div className="panel-title"><h2>{plan.name}</h2><StateTag tone={tone} text={decorating?(room?.left?'Shell built · room unfinished':'Exterior details pending'):humanize(plan.status)} /></div>
        <Preview key={plan.name+':'+width+'x'+depth} project={plan} terrain={m.data?.terrain ?? []} />
        <div className="padded">
          {preview ? <>
            <div className="row spread">
              <h3>Planned footprint</h3><span className="mono">{width} × {depth} · {plan.total} placements</span>
            </div>
            {supported&&m.studioArea&&<p>{m.studioArea.district??'Studio area'} · {plan.custom
              ? plotText(previewBounds(m.studioArea))+' · Floor Y '+m.studioArea.near[1]+' · North entrance'
              : 'Survey near '+m.studioArea.near.join(', ')}</p>}
            <p>{large ? (supported ? 'Plan approved. Check the materials and leave open ground around this 15 × 9 site before assigning a crew.' : 'Preview only. Check the latest server activity before assigning a crew.')
              : supported ? 'The server approved this layout. The crew still needs a safe site and enough supplies.'
              : 'Preview only. Check the latest server activity and supported shelter dimensions.'}</p>
          </> : <>
            <div className="row spread"><h3>Construction progress</h3>
              <span className="mono">{continuation ? houseProgress(plan) : plan.completed + ' / ' + plan.total + ' · ' + percent + '%'}</span></div>
            <span className="bar wide"><i style={{ width: percent + '%' }} /></span>
            <p>{verified ? 'Structure verified' : 'Footprint'} · {width} × {depth} · {position(plan) === '—' ? 'Survey pending' : 'Origin ' + position(plan)}</p>
            {continuation && <>
              <button className="primary" disabled={!continuation.action}
                onClick={() => continuation.action && ask(continuation.action)}>
                <Hammer size={15}/>Continue house</button>
              <p>{continuation.detail}</p>
            </>}
            {plan.site && <SiteDecisionView site={plan.site} elevation={plan.y}/>}
          </>}
        </div>
      </section>
      <div className="stack">
        {plan.schematic&&<SchematicReport report={plan.schematic} preview={preview}/>}
        {room&&<Rooms progress={room} preview={preview} custom={!!plan.custom}/>}
        <section className="panel padded">
          <h2>Materials</h2>{plan.terrainRotation && <p>{plan.x == null ? 'The crew will choose the entrance orientation after it surveys the site.' : 'The crew chose the entrance orientation after surveying the site.'}</p>}
          {plan.custom&&<p className="strict-palette"><strong>Exact materials required.</strong> These are total placements. Missing parts must be gathered or crafted before they can be installed.</p>}
          {plan.crewMaterials ? <>
            <p>Finished parts by role. The leader may need extra planks for footings after the survey.</p>
            <div style={{ overflowX: 'auto' }}>
              <table className="kit-table">
                <thead><tr><th scope="col">Item</th><th scope="col">Leader</th><th scope="col">Helper 1</th>
                  <th scope="col">Helper 2</th><th scope="col">Total</th></tr></thead>
                <tbody>{Object.entries(plan.materials).map(([item, count]) =>
                  <tr key={item}><th scope="row"><Material item={item}/>{humanize(item)}</th>
                    {plan.crewMaterials!.map((kit, i) => <td key={i}>{kit[item] ?? <span>–</span>}</td>)}
                    <td>{count}</td></tr>)}
                </tbody>
                <tfoot><tr><th scope="row">Placements</th>{plan.crewMaterials.map((kit, i) =>
                  <td key={i}>{Object.values(kit).reduce((sum, n) => sum + n, 0)}</td>)}<td>{plan.total}</td></tr></tfoot>
              </table>
            </div>
            <p>Suggested roles favor nearby builders carrying matching parts. Workers can also craft some parts at a table.</p>
          </> : <dl className="facts">{Object.entries(plan.materials).map(([item, count]) =>
            <div key={item}><dt className="row"><Material item={item}/>{humanize(item)}</dt>
              <dd className="mono">{count}</dd></div>)}</dl>}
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
              <Mark slot={worker?.slot ?? name} /><span>{name}</span><small className="clipped" title={worker && activityLabel(worker)}>{worker && activityLabel(worker)}</small><ChevronRight size={14} /></button>;
          })}
        </section>}
      </div>
    </div>
    <StockPanel data={m.data} active={m.active}/>
    <Settlement monitor={m} ask={ask}/>
  </>;
}
