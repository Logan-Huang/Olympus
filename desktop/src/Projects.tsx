import { lazy, Suspense, useMemo, useState } from 'react';
import {reviewedShape} from './studioHandoff';
import { countBlocks } from './studio/grid';
import { MaterialTable } from './MaterialTable';
import { useLibraryModel } from './libraryModel';
import { materialRows, planBill, siteRows } from './materials';
import { requestLimits } from './studio/receipt';
import type { StudioPlan } from './studio/types';
import { plotOrigin, siteTiles } from './studio/landscape';
import { Boxes, ChevronLeft, ChevronRight, Hammer, House, MapPin, Sparkles, Store } from 'lucide-react';
import { activityLabel, humanize, position } from './data';
import { BlueprintLibrary } from './BlueprintLibrary';
import { SavedDesign } from './SavedDesign';
import { TechnicalBuilds } from './TechnicalBuilds';
import { StockPanel } from './StockPanel';
import { DistrictBoard, DistrictGuide } from './DistrictBoard';
import { ConstructionControl } from './ConstructionControl';
import { buildPreviews, projectSite, verifiedWork } from './construction';
import { districtBuilders, constructionCrew } from './district';
import type { Monitor } from './monitor';
import type { Ask } from './Controls';
import { Empty, Mark, StateTag } from './ui';

import { Preview } from './Preview';
import { SiteDecisionView } from './SiteDecisionView';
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

const StudioScene=lazy(async()=>({default:(await import('./studio/StudioScene')).StudioScene}));

function DesignPreview({plan,studio,patch}:{plan:StudioPlan;studio:boolean;patch:string|undefined}) {
  const [open,cut]=useState(false);
  const view=useMemo(()=>open?{...plan,blocks:plan.blocks.filter(b=>b.role!=='roof')}:plan,[plan,open]);
  return <>
    <div className="project-views"><span>{studio?'Studio design':'Imported design'} · {countBlocks(plan).toLocaleString()} blocks</span>
      {!plan.grid && plan.blocks.some(b=>b.role==='roof') && <button aria-pressed={open} onClick={()=>cut(!open)}>{open?'Show roof':'Hide roof'}</button>}
    </div>
    <div className="project-scene"><Suspense fallback={<span role="status">Preparing the model…</span>}>
      <StudioScene plan={view} front={0} custom patch={patch}/>
    </Suspense></div>
  </>;
}

function StartCrew({monitor: m, ask, crew}: {monitor: Monitor; ask: Ask; crew: string[]}) {
  return <button className="primary" disabled={m.previewResult?.kind==='pending'||!m.canSend||m.data?.stopped||crew.length<3}
    onClick={()=>ask({type:'hallCrew',agents:crew.slice(0,3)})}><Hammer size={15}/>Start construction</button>;
}

function Planner({design}: {design:(text:string)=>void}) {
  const [text,setText] = useState('');
  const [error,setError] = useState('');
  return <form className="house-prompt" onSubmit={event=>{
    event.preventDefault();
    if (!text.trim()) return;
    try { design(text); }
    catch (reason) { setError(reason instanceof Error ? reason.message : 'Could not design this house.'); }
  }}>
    <div className="row wrap">
      <textarea aria-label="Describe your house" aria-describedby="house-hint" aria-invalid={!!error}
        placeholder="A two-storey spruce cottage with stone brick walls, a porch and a library…"
        rows={2} maxLength={requestLimits.brief} required value={text}
        onChange={event=>{setText(event.currentTarget.value);setError('');}}
        onKeyDown={event=>{
          if (event.key==='Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
            event.preventDefault();
            event.currentTarget.form?.requestSubmit();
          }
        }}/>
      <button type="submit" className="primary" disabled={!text.trim()}><Sparkles size={15}/>Generate house</button>
    </div>
    <small id="house-hint">{error ? <span role="alert" className="danger">{error}</span>
      : 'Asks GPT-6.3 Astra for a Studio preview using your brief and any selected terrain and material samples. May use ChatGPT credits. Construction requires a separate order.'}</small>
  </form>;
}

function PresetCrew({monitor: m, ask}: {monitor: Monitor; ask: Ask}) {
  const plan = m.data?.project;
  if (m.file || !m.managed || plan?.status!=='preview ready' || plan.custom || plan.schematic) return null;
  const ready = constructionCrew(m.data,m.agents,m.studioArea?.near);
  return <div className="row spread wrap">
    <button className="primary" disabled={m.previewResult?.kind==='pending' || !m.canSend || m.data?.stopped || ready.length < 3}
      onClick={() => ask({type:'build',leader:ready[0]!,left:ready[1]!,right:ready[2]!})}>
      <Hammer size={15}/>Start construction</button>
    {m.data?.stopped ? <span>Resume agents to start construction.</span> : ready.length < 3 &&
      <span>This preset needs three workers to start. {ready.length} available.
        {' '}Online residents can leave their current tasks to join.
        {m.agents.some(a => !a.online) && <> <button className="more" onClick={() => ask({ type: 'join', agents: [] })}>Bring agents online<ChevronRight size={13}/></button></>}</span>}
  </div>;
}

function FinishRoof({monitor: m, ask}: {monitor: Monitor; ask: Ask}) {
  const plan = m.data?.project;
  if (m.file || !m.managed || !plan || plan.custom || !/^(halted|interrupted)/u.test(plan.status) || !plan.placedIndices) return null;
  const missing = plan.blocks.filter((_,i)=>!plan.placedIndices!.includes(i));
  const compact = plan.blocks.every(b=>b.x<7 && b.z<7);
  const ridge = compact && missing.length > 0 && missing.every(b=>b.y===3 && b.role==='roof' && /_(stairs|slab)$/u.test(b.item));
  if (!ridge) return null;
  const builders = m.data?.agents.filter(a=>a.online && plan.workers.includes(a.alias) &&
    a.dimension==='minecraft:overworld' && missing.every(b=>
      (a.inventory??[]).reduce((n,s)=>n+(s.item===b.item?s.count:0),0)>=missing.filter(v=>v.item===b.item).length));
  return <div className="row wrap">
    <strong>{missing.length} roof pieces left</strong>
    {builders?.map(a=><button key={a.id} className="primary" disabled={!m.canSend || m.data?.stopped || a.state!=='idle'}
      onClick={()=>ask({type:'finishRoof',agent:a.alias})}>Finish roof · {a.alias}</button>)}
    <small>Use one original builder with the remaining parts and three ladders or enough wood to craft them. The server checks access and the unfinished side.</small>
  </div>;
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

export function Projects({ monitor: m, inspect, ask, design, studio, areas, incoming, received }: { monitor: Monitor; inspect: (agent: string) => void; ask: Ask; design:(text:string)=>void; studio:()=>void; areas:()=>void;
  incoming?: string; received?: () => void }) {
  // An approved technical build waits here until the Blueprint library requests its preview.
  const [technical, queue] = useState<string>();
  const [selection,select] = useState<{id:string;review:number|undefined}>();
  const choices=buildPreviews(m.data);
  const review=m.previewCheck?.since;
  const current=choices.find(c=>selection?.review===review && c.id===selection?.id)??choices[0];
  const plan=current?.plan;
  const choose=(id:string)=>select({id,review});
  const cycle=(step:number)=>{
    const index=choices.findIndex(c=>c.id===current?.id);
    choose(choices[(index+step+choices.length)%choices.length]!.id);
  };
  const primary=plan===m.data?.project;
  const drawing=useMemo(()=>plan&&reviewedShape(plan),[plan?.name,plan?.schematic?.fingerprint,!!plan?.schematic?.drawing]);
  const saved=useLibraryModel(plan,m.file?undefined:m.host?.blueprintFiles,!(primary&&m.studioPlan)&&!drawing);
  const scene=(primary?m.studioPlan:undefined)??drawing??saved;
  const running=plan&&projectSite(m.data,plan);
  // A finished house needs nothing any more, so only previews and running sites get the full table.
  const bill=useMemo(()=>running?.materials?.length?siteRows(running.materials,m.data)
    :scene&&plan?.schematic?materialRows(planBill(scene),m.data)
    // A large file comes back without a drawing, but the server lists everything it needs.
    :plan?.status==='preview ready'&&plan.schematic?.materials.length?materialRows(plan.schematic.materials.map(l=>[l.item,l.count] as const),m.data)
    :undefined,[running?.materials,scene,plan?.status,plan?.schematic?.fingerprint,m.data]);
  // The library comes first: a design sent from the Studio can be reviewed while other projects run.
  const planner = <><BlueprintLibrary monitor={m} ask={ask} incoming={incoming ?? technical}
      received={() => { received?.(); queue(undefined); }}/>
  <section className="panel padded row spread wrap" aria-label="Building planner">
    <h2><Boxes size={17}/>Building planner</h2>
    <div className="row wrap"><SavedDesign files={m.file?undefined:m.host?.blueprintFiles}/>
      <button className="more" onClick={areas} disabled={!m.data}><MapPin size={14}/>Plan an area</button>
      <button className="more" onClick={studio}>Open Design studio<ChevronRight size={13}/></button></div>
    <Planner design={design}/>
    <DistrictGuide/>
  </section><DistrictBoard monitor={m} inspect={inspect}/>
    <TechnicalBuilds monitor={m} build={queue}/></>;
  if (m.previewResult?.kind==='pending') return <>{planner}<section className="panel padded" role="status">
    <h2>Checking {m.previewCheck?.file}</h2><progress aria-label="Checking schematic"/>
  </section></>;
  if (!plan) return <>{planner}{!m.data?.projects?.length&&!m.data?.construction?.length&&<section className="panel blank">
    <Empty icon={Boxes} title="No construction project">
      {m.managed ? 'Describe a house in Building planner or preview a saved blueprint.'
        : 'A running server can report its selected blueprint and construction progress here.'}
    </Empty>
  </section>}<StockPanel data={m.data} active={m.active}/><Settlement monitor={m} ask={ask}/></>;
  const preview = plan.status.startsWith('preview');
  const supported = plan.status === 'preview ready';
  const crew = supported && (plan.schematic||plan.custom) && m.managed && !m.file
    ? constructionCrew(m.data,m.agents,m.studioArea?.near) : undefined;
  const large = plan.name.toLowerCase() === 'forest lodge';
  const site=projectSite(m.data,plan);
  const origin=site?.x!=null&&site.y!=null&&site.z!=null?{x:site.x,y:site.y,z:site.z}
    :preview&&primary&&scene&&m.studioArea?plotOrigin(scene,m.studioArea.near):undefined;
  const {completed,total,status}=site??plan;
  const progress=verifiedWork({completed,total,prefilled:site?.prefilled??plan.schematic?.prefilled});
  const verified = total > 0 && total === completed && (plan.schematic?status==='built':plan.placedIndices?.length === total);
  const {width,depth} = modelSize(plan);
  const continuation = primary && houseContinuation(plan, m.agents, m.canSend, !!m.data?.stopped);
  const room=roomProgress(plan);
  const decorating = !preview&&!plan.custom&&(verified||plan.status.startsWith('built '))&&room&&(room.left>0||room.grounds);
  const tone = decorating?'amber':supported || status.startsWith('built') ? 'good' : /halted|incomplete|stopped/.test(status) ? 'danger' : 'amber';
  return <>{planner}
    {choices.length>1&&<div className="panel build-picker row wrap">
      <label htmlFor="build-preview">Build preview</label>
      <select id="build-preview" value={current?.id} onChange={e=>choose(e.currentTarget.value)}>
        {choices.map(({id,plan:p})=><option key={id} value={id}>
          {p.name} · {p.status.startsWith('preview')?'For review':position(p)+' · '+p.completed+' / '+p.total}
        </option>)}
      </select>
      <button aria-label="Previous build" onClick={()=>cycle(-1)}><ChevronLeft size={16}/></button>
      <button aria-label="Next build" onClick={()=>cycle(1)}><ChevronRight size={16}/></button>
    </div>}
    <div className="split">
      <section className="panel project-view">
        <div className="panel-title wrap"><h2>{plan.name}</h2><div className="row wrap">
          <StateTag tone={tone} text={decorating?(room?.left?'Shell built · room unfinished':'Exterior details pending'):humanize(status)} />
          {site&&<ConstructionControl monitor={m} site={site}/>}
          {crew&&<StartCrew monitor={m} ask={ask} crew={crew}/>}
        </div></div>
        {scene?<DesignPreview patch={siteTiles(m.data?.surface,origin,scene)} key={plan.schematic?.fingerprint} plan={scene} studio={!plan.schematic||plan.schematic.name.startsWith('Studio-')}/>:plan.schematic?
          <div className="padded"><h3>{plan.schematic.name}</h3>
            <p>{width} × {depth} · {plan.schematic.height} blocks tall · {plan.schematic.blocks.toLocaleString()} blocks in the file</p>
            <p>No 3D model for this file. The server sends one for small files only, and the Blueprint library has no matching copy.</p></div>:
          <Preview key={plan.name+':'+width+'x'+depth} project={plan} terrain={m.data?.terrain ?? []} />}
        <div className="padded">
          {preview ? <>
            <div className="row spread">
              <h3>Planned footprint</h3><span className="mono">{width} × {depth} · {plan.total.toLocaleString()} placements</span>
            </div>
            {supported&&m.studioArea&&<p>{m.studioArea.district??'Studio area'} · {plan.schematic
              ? plotText(previewBounds(m.studioArea))+' · Center '+m.studioArea.near.join(', '):plan.custom
              ? plotText(previewBounds(m.studioArea))+' · Floor Y '+m.studioArea.near[1]+' · North entrance'
              : 'Survey near '+m.studioArea.near.join(', ')}</p>}
            {crew ? <span>{m.data?.stopped ? 'Resume the agents first.' : crew.length>=3 ? crew.length+' builders to choose from' : 'Bring at least three agents online.'}</span>
              : <PresetCrew monitor={m} ask={ask}/>}
            <p>{crew ? 'Preview only. Confirm the crew to begin site work. Other residents can join and gather materials as construction progresses.' : plan.schematic ? 'Preview only. Check the material list and server status before assigning a crew.' : large ? (supported ? 'Plan approved. Check the materials and leave open ground around this 15 × 9 site before assigning a crew.' : 'Preview only. Check the latest server activity before assigning a crew.')
              : supported ? 'The server approved this layout. The crew still needs a safe site and enough supplies.'
              : 'Preview only. Check the latest server activity and supported shelter dimensions.'}</p>
          </> : <>
            <div className="row spread"><h3>Construction progress</h3>
              <span className="mono">{continuation ? houseProgress(plan) : completed.toLocaleString() + ' / ' + total.toLocaleString() + ' · ' + progress.percent + '%'}</span></div>
            <span className="bar wide" role="progressbar" aria-label={plan.name} aria-valuenow={completed} aria-valuemax={total}>
              <i style={{ width: progress.percent + '%' }} /></span>
            {plan.schematic&&<p>{progress.summary}</p>}
            <p>{verified ? 'Structure verified' : 'Footprint'} · {width} × {depth} · {position(plan) === '—' ? 'Survey pending' : 'Origin ' + position(plan)}</p>
            <FinishRoof monitor={m} ask={ask}/>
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
        {plan.schematic&&<SchematicReport report={plan.schematic} preview={preview} supply={m.data?.supply}/>}
        {room&&<Rooms progress={room} preview={preview} custom={!!plan.custom}/>}
        <section className="panel padded">
          <h2>Materials</h2>{plan.terrainRotation && <p>{plan.x == null ? 'The crew will choose the entrance orientation after it surveys the site.' : 'The crew chose the entrance orientation after surveying the site.'}</p>}
          {plan.custom&&<p className="strict-palette"><strong>Exact materials required.</strong> These are total placements. Missing parts must be gathered or crafted before they can be installed.</p>}
          {bill ? <MaterialTable rows={bill}/> : plan.crewMaterials ? <>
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
          {!bill && !Object.keys(plan.materials).length && <p>Requirements pending.</p>}
        </section>
        {!!plan.blocks.length && <section className="panel padded">
          <h2>Construction sequence</h2>
          <dl className="facts">{workGroups(plan).map(group =>
            <div key={group.label}><dt>{group.label}</dt>
              <dd className="mono">{group.count == null ? group.total + ' blocks' : group.count + ' / ' + group.total}</dd></div>)}</dl>
          <p>Wall sections need supported footing. Roof tiers depend on the blocks below. Crews can work on separate sections at once.</p>
        </section>}
        {status!=='stopped'&&!!plan.workers.length && <section className="panel padded"><h2>Assigned agents</h2>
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
