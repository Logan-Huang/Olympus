import { lazy, Suspense, useRef, useState } from 'react';
import { Activity as Pulse, AlertCircle, ArrowUpRight, Bot, Box, ChartNoAxesCombined, ChevronRight, Clock3, Compass, Cpu,
  FileJson2, FolderOpen, Gauge, Globe2, HardDrive, LayoutGrid, Map as MapIcon, MessageCircle, Moon, Network, OctagonX, Play,
  PenTool, Power, Server, Settings2, Sun, UsersRound, X, type LucideIcon } from 'lucide-react';
import { Performance, Settings } from './Admin';
import { Providers } from './Providers';
import { Activity, ProfileDrawer, Roster, Timeline } from './Agents';
import { Atlas } from './Atlas';
import { WorldMap } from './AreaPlanner';
import { Discoveries } from './DiscoveriesPanel';
import { DistrictBoard } from './DistrictBoard';
import { selectPlot, suggestedSize, type StudioPlot } from './houseSize';
import { Controls, type Request } from './Controls';
import { dateTime, humanize, worldScope, worldTime, type Profile } from './data';
import { useMonitor, type Monitor, type Page } from './monitor';
import { Messages, type StartChat } from './Messages';
import { PublicChat } from './PublicChat';
import type { Purpose } from './inboxData';
import { Projects } from './Projects';
import { Setup } from './Setup';
import { More, Mountain, ServerState } from './ui';
import logo from './olympus.svg';
import { bookRecord, description, drawnSpan, initialBook, rememberView, restoreBook, revise } from './studio/brief';
import { baseRecord, initialBase, restoreBase } from './studio/base';
import { useDesk, useWork } from './studio/useDesk';
import { studioDesigners } from './studio/architect';

const Studio = lazy(() => import('./studio/Studio'));
const BaseStudio = lazy(() => import('./studio/BaseStudio'));

const navigation: [Page, LucideIcon][] = [
  ['Overview', LayoutGrid], ['Agents', Bot], ['Messages', MessageCircle], ['World', MapIcon], ['Discoveries', Compass],
  ['Projects', Box], ['Design studio', PenTool], ['AI providers', Network], ['Performance', ChartNoAxesCombined], ['Settings', Settings2],
];

function Metrics({ monitor: m }: { monitor: Monitor }) {
  const data = m.data;
  if (!data) return null;
  const metrics: [LucideIcon, string, string, string][] = [
    [Bot, 'Agents online', String(data.agents.filter(a => a.online).length), '/ ' + data.agents.length],
    [UsersRound, 'Human players', String(data.humans.length), data.humans.join(', ')],
    [Pulse, 'Tick rate', data.tps.toFixed(1), 'TPS'],
    [Gauge, 'Tick duration', data.mspt.toFixed(1), 'ms'],
    [Cpu, 'Java heap', (data.heapMiB / 1024).toFixed(2), '/ ' + (data.maxHeapMiB / 1024).toFixed(1) + ' GiB'],
  ];
  return <div className="metrics">{metrics.map(([Icon, label, value, unit]) =>
    <div key={label}><div className="row"><Icon size={15}/>{label}</div>
      <strong>{value}</strong><small title={unit}>{unit}</small></div>)}</div>;
}

function Welcome({ monitor: m, open, settings, studio }: {
  monitor: Monitor; open: () => void; settings: () => void; studio: () => void;
}) {
  const external = m.host?.phase === 'external';
  const needs = m.needsSetup;
  const starting = m.host?.phase === 'starting' || m.host?.phase === 'running';
  return <section className="welcome">
    <Mountain />
    <div><span className="eyebrow"><Globe2 size={15}/>{m.native ? 'Local instance' : 'Snapshot viewer'}</span>
      <h2>{!m.native ? 'Explore a saved world' : external ? 'World in use' : starting ? 'Waiting for the world' : needs ? 'Finish server setup' : 'Server offline'}</h2>
      <p>{!m.native ? 'Open an Olympus snapshot to explore the terrain, inspect agents and review recent events privately on this device.'
        : external ? 'Another process is using this world. Close that process before starting or restoring a server here.'
        : starting ? 'The first launch may take several minutes to fetch and verify game dependencies. Check Performance for startup progress.'
        : needs ? !m.host?.eulaAccepted ? 'Review the Minecraft EULA in Settings before starting this local server.'
          : 'Check the server prerequisites in Settings.'
        : 'Start the local server to monitor your world and bring agents online.'}</p>
      <div className="welcome-choices">
      {!m.native ? <button className="primary" onClick={open}><FolderOpen size={16}/>Open snapshot</button>
        : needs && !external ? <button onClick={settings}>{m.host?.eulaAccepted ? 'Review setup' : 'Review Minecraft EULA'}<ChevronRight size={15}/></button>
        : !starting && <button onClick={open}><FileJson2 size={15}/>View a snapshot</button>}
      <button onClick={studio}><PenTool size={15}/>Open design studio</button>
      </div>
    </div>
  </section>;
}

export function App() {
  const m = useMonitor();
  const [page, navigate] = useState<Page>('Overview');
  const [planning,setPlanning] = useState(false);
  const [target,setTarget] = useState<{scope:string;plot:StudioPlot}>();
  // A Studio design saved to the blueprint library, waiting for Projects to request its preview.
  const [studioFile, sendStudio] = useState<string>();
  function go(next:Page) {
    navigate(next);
    setPlanning(false);
  }
  // The owner's own designs. They are saved on this computer and outlive a restart.
  const [book, edit, kept] = useWork('book', initialBook, restoreBook, bookRecord);
  const [base, editBase] = useWork('base', initialBase, restoreBase, baseRecord);
  const houseRequest = useRef(false);
  const studio = page === 'Design studio';
  const [who, inspect] = useState('');
  const [chat, select] = useState<{ who: string; purpose: Purpose }>({ who: '', purpose: 'talk' });
  const converse: StartChat = (who, purpose) => {
    inspect(''); select({ who, purpose }); go('Messages');
    document.querySelector('main')?.scrollTo(0, 0);
  };
  const [timeline, showTimeline] = useState(false);
  const [request, ask] = useState<Request | null>(null);
  const input = useRef<HTMLInputElement>(null);
  const open = () => input.current?.click();
  const d = m.data;
  const mapKey = worldScope(d) + (m.file ? '/' + m.file.timestamp : '/live');
  const plot = target?.scope===mapKey ? target.plot : {span:drawnSpan(book)??suggestedSize};
  const editPlot = (plot:StudioPlot) => setTarget({scope:mapKey,plot});
  const desk = useDesk(m,{book,edit,base,editBase,scale:span=>editPlot({...plot,span})});
  const openStudio = () => { go('Design studio'); document.querySelector('main')?.scrollTo(0,0); };
  function designHouse(text:string) {
    const brief=description.safeParse(text);
    if (!brief.success) throw Error('Write a plain brief of up to 2,000 characters.');
    const {reason}=studioDesigners(m,book.slot);
    if (reason) throw Error(reason);
    edit({...rememberView(book,plot.span),text:brief.data});
    editPlot({...plot,span:plot.span??plot.anchor?.size??suggestedSize});
    houseRequest.current=true;
    if (base.open) editBase(({open:_,...rest})=>rest);
    openStudio();
  }
  const canResume = m.canSend && d?.stopped;
  const agent: Profile | undefined = m.agents.find(a => a.alias === who);
  const join = d?.agents.filter(a => a.online).length ?? 0;
  const [night, date] = d ? [d.time >= 12_000, 'Day ' + (d.day + 1) + ' · ' + worldTime(d.time)] : [false, ''];
  const Clock = night ? Moon : Sun;
  const source = m.file ? 'Saved snapshot' : m.native ? 'Local server' : 'Local viewer';
  const setup = () => { go('Settings'); document.querySelector('main')?.scrollTo(0, 0); };
  const planAreas = () => { go('World'); setPlanning(true); document.querySelector('main')?.scrollTo(0,0); };
  const review = (file:string) => { sendStudio(file); go('Projects'); document.querySelector('main')?.scrollTo(0,0); };
  const haltStudio = m.canHalt ? () => canResume ? ask({type:'resume'}) : m.emergency() : undefined;
  return <div className="shell">
    <input type="file" ref={input} accept=".json,application/json" hidden onChange={event => {
      const file = event.target.files?.[0];
      event.target.value = '';
      if (file) void m.loadFile(file);
    }} />
    <aside>
      <div className="brand"><img alt="" width={31} height={29} src={logo} /><span>Olympus</span></div>
      <nav aria-label="Workspace">
        {navigation.map(([name, Icon], index) => <div key={name}>
          {(index === 0 || name === 'AI providers') && <span className="nav-heading">{index ? 'System' : 'Workspace'}</span>}
          <button aria-label={name} title={name} aria-current={name === page ? 'page' : undefined}
            onClick={() => { go(name); document.querySelector('main')?.scrollTo(0, 0); }}>
            <Icon size={17} /><span>{name}</span>
            {name === 'Agents' && d && <small>{join}</small>}
          </button>
        </div>)}
      </nav>
      <div className="rail-bottom">
        <button className="import" disabled={m.canStop || m.busy} onClick={open} aria-label="Open snapshot file"><FolderOpen size={16}/><span>Open snapshot</span></button>
        <div className="instance">
          <div className="row"><Server size={17} /><b>{source}</b></div>
          <span>{m.file ? dateTime(m.file.timestamp) : m.native ? '127.0.0.1' : 'Desktop controls offline'}</span>
        </div>
      </div>
    </aside>
    <main>
      <div className={studio ? 'content studio-page' : 'content'}>
        {!studio && <header>
          <div><div className="heading"><h1>{page}</h1><ServerState monitor={m} /></div>
            <div className="context">
              {d ? <><Globe2 size={14} /><b>{d.world}</b><span>·</span>{humanize(d.dimension)}<span>·</span><Clock size={14}/>{date}</>
                : <><HardDrive size={14}/>{source}</>}
            </div>
          </div>
          <div className="actions">
            {m.file && <button onClick={m.closeFile}><X size={15}/>{m.native ? 'Back to server' : 'Close snapshot'}</button>}
            {m.native && !m.file && <>
              {m.canHalt && <button className={canResume ? 'primary' : 'danger-btn'} onClick={() => canResume ? ask({ type: 'resume' }) : m.emergency()}>
                {canResume ? <Play size={14}/> : <OctagonX size={15}/>}{canResume ? 'Resume agents' : 'Stop all agents'}</button>}
              {m.canStop ? <button onClick={() => ask({ type: 'stopServer' })}><Power size={14} />Stop server</button>
                : m.needsSetup && page !== 'Settings' ? <button className="primary" onClick={setup}><Settings2 size={15}/>Complete setup</button>
                : <button className="primary" disabled={!m.canStart} onClick={() => ask({ type: 'startServer' })}><Play size={14} />Start server</button>}
            </>}
          </div>
        </header>}
        {studio && <Suspense fallback={<h1>Design studio</h1>}>
          {base.open ? <BaseStudio monitor={m} book={base} edit={editBase} desk={desk} go={go} slot={book.slot}
            choose={slot=>edit(old=>({...old,slot}))} warning={kept.warning||desk.warning}
            areas={planAreas} build={review} halt={haltStudio}
            pick={style=>{
              if (style==='base') return;
              editBase(({open:_,...rest})=>rest);
              const current=book.editions[book.index]!;
              if (style!=='plot') {
                editPlot({...plot,span:undefined});
                edit(old=>revise(old,{...current,mountain:style==='chalet'}));
              } else if (!plot.span) editPlot({...plot,span:plot.anchor?.size??suggestedSize});
            }}/>
          : <Studio monitor={m} book={book} edit={edit} go={go} plot={plot} mapKey={mapKey} houseRequest={houseRequest} desk={desk}
            openBase={()=>editBase(old=>({...old,open:true}))} warning={kept.warning||desk.warning}
            areas={planAreas} editPlot={editPlot} build={review} halt={haltStudio}/>}
        </Suspense>}
        {m.fault && !m.file && <div role="alert" className="alert"><AlertCircle size={15}/>{m.fault}</div>}
        {page === 'Overview' && !m.file && m.host?.prerequisiteError &&
          <div role="alert" className="alert"><AlertCircle size={15}/>{m.host.prerequisiteError}</div>}
        {d && !m.file && !m.active && <div className="alert"><Clock3 size={16}/>Last known state from {dateTime(d.timestamp)}. Waiting for a fresh update.</div>}
        {m.canSend && d?.stopped && <div className="alert"><OctagonX size={15}/>Agents are stopped. Existing players remain in survival.</div>}
        {(page === 'Overview' || page === 'Agents') && m.canSend && !d?.stopped && join < m.agents.length &&
          <section className="panel crew row spread wrap">
            <div><h2><UsersRound size={16}/>{join ? 'Add to the crew' : 'Bring your crew online'}</h2>
              <p>{join < 3 ? 'Three agents can start a house. Each new player joins in Civilization mode with melee defense.'
                : `Choose from ${m.agents.length} persistent players. New players start in Civilization mode with melee defense.`}</p></div>
            <button className="primary" onClick={() => ask({ type: 'join', agents: [] })}>Choose agents<ChevronRight size={15}/></button>
          </section>}
        {page === 'Overview' && <>
          {d ? <>
            <Metrics monitor={m}/>
            <DistrictBoard monitor={m} open={()=>go('Projects')}/>
            <div className="split overview">
              <section className="panel map-panel">
                <div className="panel-title"><h2>World map</h2><More onClick={() => go('World')}>Explore</More></div>
                <Atlas key={mapKey} data={d} inspect={inspect} liveAreas={!m.file} />
              </section>
              <section className="panel timeline">
                <div className="panel-title"><h2>Recent activity</h2>
                  {!!d.events.length && <More onClick={() => showTimeline(true)}>View all</More>}</div>
                <Activity compact events={d.events} />
              </section>
            </div>
          </> : <><Welcome monitor={m} open={open} settings={setup}
            studio={openStudio} />
            <Setup monitor={m} go={page => { go(page); document.querySelector('main')?.scrollTo(0, 0); }}/></>}
          {m.agents.length > 0 && <Roster monitor={m} inspect={inspect} more={() => go('Agents')} />}
          {!m.native && !d && <div className="viewer-info">
            <h2>Using the viewer</h2>
            <div><FileJson2 size={17}/><span>Choose <code>olympus-live.json</code> from the server’s run folder.</span></div>
            <div><Clock3 size={17}/><span>Each file captures one moment. Open a newer copy to see changes.</span></div>
            <div><Server size={17}/><span>Use the desktop app for live controls and backup management.</span></div>
          </div>}
        </>}
        {page === 'Agents' && <Roster monitor={m} inspect={inspect} all ask={ask} />}
        {page === 'Messages' && <Messages key={mapKey + m.host?.startedAt} monitor={m} {...chat} select={converse} go={go} ask={ask}/>}
        {page === 'Messages' && <PublicChat key={'chat' + mapKey + m.host?.startedAt} monitor={m}/>}
        {page === 'World' && <WorldMap key={mapKey} m={m} inspect={inspect} ask={ask} initiallyOpen={planning}
          design={point=>{editPlot(selectPlot(point));openStudio();}}/>}
        {page === 'Discoveries' && <Discoveries monitor={m} studio={openStudio}/>}
        {page === 'Projects' && <Projects monitor={m} inspect={inspect} ask={ask} design={designHouse}
          incoming={studioFile} received={()=>sendStudio(undefined)}
          areas={()=>{go('World');setPlanning(true);document.querySelector('main')?.scrollTo(0,0);}}
          studio={openStudio} />}
        {page === 'AI providers' && <Providers monitor={m} />}
        {page === 'Performance' && <Performance monitor={m} />}
        {page === 'Settings' && <Settings monitor={m} ask={ask} />}
        {d?.humans.length && page === 'Overview' ? <section className="panel padded">
          <h2>Connected players</h2><p>{d.humans.join(' · ')}</p></section> : null}
        {m.file && <footer><FileJson2 size={13}/>Read-only snapshot · {dateTime(m.file.timestamp)}
          <button className="more" onClick={open}>Replace file<ArrowUpRight size={13}/></button></footer>}
        {m.native && !m.file && (page !== 'Settings' || m.host?.eulaAccepted) &&
          <small className="notice-legal">NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.</small>}
      </div>
    </main>
    {agent && <ProfileDrawer profile={agent} monitor={m} ask={ask} converse={converse} close={() => inspect('')}/>}
    {timeline && <Timeline events={d?.events ?? []} close={() => showTimeline(false)}/>}
    {request && <Controls request={request} monitor={m} close={() => ask(null)}/>}
    {m.notice && <div role="status" className="notice">{m.notice}
      <button className="icon" onClick={m.dismiss} aria-label="Dismiss"><X/></button></div>}
  </div>;
}
