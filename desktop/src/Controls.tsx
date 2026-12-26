import { siteStamp } from './studio/earthworks';
import { useState, type FormEvent } from 'react';
import { AlertTriangle, ArrowRight } from 'lucide-react';
import type { Control, Monitor } from './monitor';
import { activeProject, BlueprintFile, dateTime, HouseSchema, humanize, ModeSchema, modelFor, previewSignature, PrioritySchema,
  Expansion, ShelterSchema, slotLabel, studioStyles, Styles, Woods, worldScope } from './data';
import { Mark, Modal } from './ui';
import { UsageLink } from './ChatGPT';
import { SiteWork } from './SiteWork';
import { isJob, jobs, type Job } from './jobRequest';
import { LodgeMark } from './LodgeMark';
import { houseContinuation, houseProgress } from './houseContinuation';
import { HouseSizeEditor } from './HouseSizeEditor';
import { fieldsFor, footprint, modelSize, parseSize, plotText, sizeName, sizeText, studioSize, composedSide } from './houseSize';
import { projectCenter } from './studio/architect';
import { activeSite } from './construction';

export type Request = Exclude<Control, { type: 'profile' | 'inbox' | 'work' | 'construction' }> | { type: 'assignment'; agent: string; logs?: number; job?: Job };
export type Ask = (action: Request) => void;
type StandardRequest = Exclude<Request, { type: 'works' }>;
const labels: Record<StandardRequest['type'], string> = {
  startServer: 'Start server', stopServer: 'Stop server', stopAll: 'Stop all agents', resume: 'Resume agents',
  backup: 'Create backup', restore: 'Restore backup', spawn: 'Bring online', remove: 'Disconnect agent',
  stop: 'Stop agent', inspect: 'Inspect agent', gather: 'Gather logs', craft: 'Craft item', follow: 'Follow player',
  assignment: 'Assign task', combat: 'Change defense', base: 'Build starter base', list: 'List agents', status: 'Check status',
  mode: 'Change mode', priority: 'Change priority', home: 'Return home', setHome: 'Set home', resumeAgent: 'Resume agent',
  design: 'Design shelter', preview: 'Preview blueprint', build: 'Build preview', hallCrew: 'Choose builders',
  house: 'Design house', join: 'Bring agents online', equip: 'Equip gear', finishRoof: 'Finish roof',
  expand: 'Set house queue', group: 'Group order', continueGallery: 'Continue house',
  technical: 'Preview technical build', technicalApprove: 'Approve technical build', technicalClear: 'Clear technical build',
  technicalKill: 'Work the kill window', replaceProject: 'Replace project',
};

export function Controls({ monitor: m, request, close }: { monitor: Monitor; request: Request; close: () => void }) {
  if (request.type === 'works') return <SiteWork monitor={m} request={request} close={close}/>;
  return <Order monitor={m} request={request} close={close}/>;
}

function Order({ monitor: m, request, close }: { monitor: Monitor; request: StandardRequest; close: () => void }) {
  const [error, fail] = useState('');
  const [task, choose] = useState(request.type === 'group' ? request.task.type === 'mode' ? 'mode' : 'priority'
    : request.type === 'assignment' && request.job ? request.job : 'gather');
  const [mode, selectMode] = useState<string>(request.type === 'mode' ? request.mode
    : request.type === 'group' && request.task.type === 'mode' ? request.task.mode : 'manual');
  const [style, design] = useState(request.type === 'house' ? request.style : 'rustic');
  const lodge = style === 'lodge';
  const tower = style === 'watchtower';
  const studio = studioStyles.some(s=>s===style);
  const [span, resize] = useState<number>(request.type === 'house' ? request.width : 11);
  const [shape, editShape] = useState(()=>fieldsFor(request.type==='house' && request.width>=7 && request.depth>=7
    ? {width:request.width,depth:request.depth}:11));
  const chosenSize=parseSize(shape,composedSide);
  const custom=studio&&chosenSize&&typeof studioSize(chosenSize)==='object';
  const widths = lodge ? [15] : tower ? [7] : [5,7,11];
  const width = widths.includes(span) ? span : widths.includes(11) ? 11 : widths[0]!;
  const gallery = !studio && !lodge && width === 11;
  const [consent, confirm] = useState(false);
  const [world] = useState(() => worldScope(m.data));
  const offline = m.agents.filter(a => a.online === false && a.state !== 'joining');
  const [team, chooseTeam] = useState(() => {
    if (request.type==='hallCrew') return request.agents;
    const ordered = offline.toSorted((a, b) => Number(b.slot === 'Hermes') - Number(a.slot === 'Hermes'));
    return ordered.slice(0, Math.max(1, 3 - m.agents.filter(a => a.online).length)).map(a => a.alias);
  });
  const buildingPreview=request.type==='build'||request.type==='hallCrew';
  const [approved] = useState(() => buildingPreview ? previewSignature(m.data?.project) : null);
  const [area] = useState(()=>buildingPreview?m.studioArea:undefined);
  const [useArea,focusArea]=useState(!!area);
  const [center,setCenter]=useState({x:String(area?.near[0]??''),z:String(area?.near[2]??'')});
  const changed=area && (center.x!==String(area.near[0]) || center.z!==String(area.near[2]));
  const near=area&&!changed ? area.near : request.type==='hallCrew'&&useArea
    ? projectCenter(m.data?.surface,center.x,center.z) : undefined;
  const builders=(m.data?.agents??[]).filter(a=>a.online && a.state!=='stopped');
  const sites=m.data?.construction?.filter(activeSite)??[];
  const reserved=sites.reduce((n,site)=>n+Math.min(3,site.workers.length),0);
  const shortage=Math.max(0,reserved+Math.max(3,team.length)-builders.length);
  const siteFor=(alias:string)=>sites.find(site=>site.workers.includes(alias))?.name;
  const online = m.agents.filter(a => a.online);
  const crewIds = JSON.stringify(online.map(a => a.id));
  const [recipients] = useState(crewIds);
  const agent = 'agent' in request ? request.agent : '';
  const plan = m.data?.project;
  const [receipt] = useState(() => request.type === 'finishRoof' || request.type === 'continueGallery' ? JSON.stringify(plan) : '');
  const continuation = request.type === 'continueGallery'
    ? houseContinuation(plan, m.agents, m.canSend, !!m.data?.stopped) : undefined;
  const changedHouse = request.type === 'continueGallery' && (JSON.stringify(plan) !== receipt
    || plan?.completed !== request.count || plan.workers[0] !== agent);
  const changingMode = request.type === 'mode' || (request.type === 'group' && task === 'mode');
  const disrupts = !(changingMode && mode === 'civilization') && (request.type === 'group'
    ? ['mode','home','follow'].includes(task)
    : (!!plan?.workers.includes(agent)||!!siteFor(agent)) && ['assignment','mode','equip','remove','stop','home'].includes(request.type));
  const affected=sites.filter(site=>request.type==='group'||site.workers.includes(agent));
  const interruption = disrupts && (activeProject(plan)||affected?.length)
    ? JSON.stringify([plan?.name,plan?.workers,plan?.status,affected?.map(s=>[s.name,s.workers]),task,mode]) : '';
  const [acceptedRisk, acknowledge] = useState('');
  const targets = [...(m.data?.humans ?? []), ...(m.data?.agents.filter(a => a.online && a.alias !== agent).map(a => 'AI.' + a.alias) ?? [])];
  const saved = request.type === 'restore' ? m.host?.backups.find(b => b.id === request.id) : null;
  const remove = ['restore', 'remove', 'stopServer', 'stopAll'].includes(request.type);
  const restore = request.type === 'restore';
  const description: Partial<Record<Request['type'], string>> = {
    replaceProject: 'Stop ' + (plan?.name ?? 'the active project') + ' now. Its placed blocks and receipts stay, and "finish the house" in chat sends a crew back later. Your design is checked for survival next.',
    continueGallery: !plan || changedHouse ? 'The project changed. Open Projects and review the current house again.'
      : houseProgress(plan) + '. ' + (continuation?.action
      ? (plan.completed ? 'Builders will return to the recorded entrance with their own supplies. ' : '') + continuation.detail
      : continuation?.detail ?? 'The project changed. Check Projects for its current status.'),
    stopAll: 'Cancel all running tasks and pending joins immediately. Players remain in survival and can still take damage.',
    resume: 'Allow agents to work again. Cancelled tasks stay cancelled.',
    startServer: 'Launch the authenticated local server on this computer. Only loopback connections are accepted.',
    stopServer: 'Disconnect players and save the world before the local server shuts down.' +
      (m.host?.maintenance?.backupOnStop ? ' An automatic backup is requested after a clean stop. It includes controller memories for all worlds when present.' : ''),
    backup: 'Save the stopped world and the controller memory database, when present. That database contains private memories for all worlds.',
    restore: 'Replace the stopped world with the backup' + (saved ? ' from ' + dateTime(saved.createdAt) : '') + '. ' +
      (saved?.includesMemory ? 'This also replaces the entire controller database, including memories for ALL worlds. ' : 'This copy has no controller database. ') +
      'A complete world gets a verified rollback copy. If level.dat is missing, any remaining data is kept separately for recovery.',
    spawn: 'Connect ' + agent + ' as a survival player using its saved profile.',
    join: 'Pick a crew. Each agent keeps its own inventory and identity. You can change model assignments in AI providers while the server is stopped.',
    finishRoof: agent + ' will use the original plan and carried materials for the remaining roof blocks. The builder can craft and install three ladders on a front corner for permanent roof access.',
    equip: 'Ask ' + agent + ' to fill empty armor slots and an empty offhand with eligible gear. Existing equipment stays in place. This replaces the current task.',
    house: 'Choose a style and timber for the preview. The crew needs each wood species shown in the layout.',
    remove: 'Disconnect ' + agent + ' and save its position and inventory. This cancels its current task.',
    stop: 'Cancel the current task for ' + agent + '. This player stays in the world and can still take damage.',
    combat: request.type === 'combat' && request.allowed ? 'Allow ' + agent + ' to defend itself in melee combat.' : 'Disable melee defense for ' + agent + '.',
    assignment: isJob(task) ? agent + ' needs to be free and on safe ground. Track progress and any missing supplies under Agents.'
      : 'A new task replaces the current task for ' + agent + '. The server checks materials, visibility and reach.',
    base: 'Choose three residents. They leave their tasks and meet the leader in the Overworld.',
    hallCrew: 'Choose at least three builders. They leave their current tasks and travel to the site. If you move a builder from another crew, a replacement must be available.',
    build: 'Choose three builders. This takes priority over their current tasks. Survival emergencies come first.',
    design: 'Create a shelter preview with two-block walls, one door and an interior torch. This replaces the current preview.',
    preview: 'Check the selected blueprint on the local server. This replaces the current preview. You can review the geometry and materials before confirming construction.',
    mode: mode === 'civilization'
      ? 'An active build continues. Other tasks end and ' + agent + ' can start independent settlement work this session.'
      : 'Changing mode cancels current work for ' + agent + '. Autonomous mode allows new tasks this session.',
    priority: 'Choose which supplies ' + agent + ' should prioritize for this session.',
    home: 'Ask ' + agent + ' to walk to its saved home. Travel can fail if the route is blocked.',
    setHome: 'Save the current position of ' + agent + ' as its home in this world. This replaces the previous home.',
    resumeAgent: 'Allow ' + agent + ' to act again. Cancelled tasks stay cancelled.',
    expand: 'Replace the number of pending houses for this session. Three civilization agents choose sites and styles. Restarting the server or stopping all agents clears the queue.',
  };
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    fail('');
    if (worldScope(m.data) !== world && !['stopAll', 'stopServer'].includes(request.type)) {
      fail('The active world changed. Close this window and review the current server before continuing.');
      return;
    }
    if (request.type === 'continueGallery' && (!continuation?.action || changedHouse)) {
      fail('The site or crew changed. Check Projects and review the current house again.'); return;
    }
    if (request.type === 'finishRoof' && (!plan || JSON.stringify(plan) !== receipt || !plan.workers.includes(agent)
        || !online.some(a=>a.alias===agent && a.state==='idle'))) {
      fail('The project or builder changed. Check the roof and choose an idle crew member.'); return;
    }
    const form = new FormData(event.currentTarget);
    const field = (key: string) => String(form.get(key) ?? '');
    let action: Control;
    if (interruption && acceptedRisk !== interruption) {
      fail('Review the effect on the current building project.'); return;
    }
    if (request.type === 'group') {
      if (!online.length || recipients !== crewIds || m.data?.stopped) {
        fail('The group changed. Reopen this window to review the current players.'); return;
      }
      if (task === 'mode') action = { type:'group', task:{ type:'mode', mode:ModeSchema.parse(field('mode')) } };
      else if (task === 'defend' || task === 'disarm') action = { type:'group', task:{ type:'combat', allowed: task === 'defend' } };
      else if (task === 'priority') action = { type:'group', task:{ type:'priority', priority:PrioritySchema.parse(field('priority')) } };
      else if (task === 'follow' && targets.includes(field('player')))
        action = { type:'group', task:{ type:'follow', player:field('player') } };
      else if (task === 'home' || task === 'resume') action = { type:'group', task:{ type:task } };
      else { fail('Choose an available order and player.'); return; }
    } else if (request.type === 'join') {
      if (!team.length || !team.every(alias => offline.some(a => a.alias === alias))) {
        fail('Select at least one offline agent. Reopen this window if the roster changed.'); return;
      }
      action = { type: 'join', agents: team };
    } else if (request.type === 'expand') {
      const count = Expansion.safeParse(Number(field('count')));
      if (!count.success || m.data?.expansion !== request.count) {
        fail('The queue changed. Close this window and review the pending houses.'); return;
      }
      action = { type: 'expand', count: count.data };
    } else if (request.type === 'house') {
      const plan = HouseSchema.safeParse({ style: field('style'), width: Number(field('width')), depth: Number(field('depth')),
        wood: field('wood'), turns: Number(field('turns')) });
      if (!plan.success || (studio&&!chosenSize)) {
        fail('Check the house settings before making a preview.'); return;
      }
      action = { type: 'house', ...plan.data };
    } else if (request.type === 'assignment') {
      const count = Number(field('count'));
      if (isJob(task)) {
        if (!online.some(a => a.alias === agent && a.state === 'idle')) {
          fail(agent + ' needs to be idle. Wait for the current job to finish.'); return;
        }
        action = { type: 'work', agent, job: task };
      } else if (task === 'craft') action = { type: 'craft', recipe: field('recipe'), times: count, agent };
      else if (task === 'follow') action = { type: 'follow', agent, player: field('player') };
      else action = { type: 'gather', count, agent };
    } else if (request.type === 'mode') {
      action = { type: 'mode', agent, mode: ModeSchema.parse(field('mode')) };
    } else if (request.type === 'priority') {
      action = { type: 'priority', agent, priority: PrioritySchema.parse(field('priority')) };
    } else if (request.type === 'design') {
      const result = ShelterSchema.safeParse({ width: Number(field('width')), depth: Number(field('depth')),
        wood: field('wood'), turns: Number(field('turns')) });
      if (!result.success) { fail('Use sides from 3 to 16 with at least two interior floor cells. A 3 × 3 design is too small.'); return; }
      action = { type: 'design', ...result.data };
    } else if (request.type === 'preview') {
      const selected = BlueprintFile.safeParse(field('file'));
      if (!selected.success || !m.host?.blueprintFiles.includes(selected.data)) { fail('Choose an available blueprint file.'); return; }
      action = { type: 'preview', file: selected.data };
    } else if (request.type === 'hallCrew') {
      if(area?.siteFloor!==undefined&&(!useArea||changed||!m.studioPlan||!area.stamp||
        area.stamp!==siteStamp(m.data?.surface,m.studioPlan,{x:area.near[0],z:area.near[2]}))){
        fail('The hillside changed. Review the site in Design studio before sending the crew.');return;
      }
      if (useArea&&!near) {fail('Choose a known dry center on the map.');return;}
      if (!approved || !(plan?.custom || plan?.schematic) || previewSignature(plan)!==approved || useArea && area!==m.studioArea) {
        fail('The plan or site changed. Review the preview again.'); return;
      }
      if (team.length<3 || !team.every(name=>builders.some(a=>a.alias===name))) {
        fail('Choose at least three online builders. Resume stopped agents first.'); return;
      }
      action={type:'hallCrew',agents:team,...(useArea && near ? {near} : {})};
    } else if (request.type === 'base' || request.type === 'build') {
      if (request.type === 'build' && (!approved || previewSignature(m.data?.project) !== approved || useArea&&area!==m.studioArea)) {
        fail('The server preview changed. Close this window and review the new plan.'); return;
      }
      const workers = [field('leader'), field('left'), field('right')];
      if (new Set(workers).size !== 3 || !workers.every(name =>
        builders.some(a => a.alias === name))) {
        fail('Choose three different available workers.'); return;
      }
      const crew={leader:workers[0]!, left:workers[1]!, right:workers[2]!};
      action = request.type==='build' && near && useArea ? {type:'build',...crew,near} : { type: request.type,...crew };
    } else action = request;
    try {
      await m.perform(action);
      close();
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : 'The server did not accept this request.');
    }
  }
  return <Modal title={labels[request.type]} busy={m.busy} close={close}>
    <form onSubmit={event => void submit(event)}>
      <p>{description[request.type]}</p>
      {request.type === 'startServer' && (m.profile ? <div className="stack">
        <label className="row"><input type="checkbox" checked={m.autoAstra} onChange={e=>m.enableAstra(e.target.checked)}/>
          Use GPT-6.3 Astra for designs on startup · {m.profile.email}</label>
        {m.autoAstra && <small>All agents can send briefs, relative terrain and material counts for house designs,
          including automatic builds. Chat stays local. No Olympus request cap. Uses ChatGPT plan usage or credits.
          {' '}<UsageLink/></small>}
      </div> : <small>Local launch. Select a connected profile in AI providers to enable automatic Astra designs.</small>)}
      {request.type === 'startServer' && m.host?.upgradePending && <div className="alert">
        This runtime has changed. Before launch, Olympus saves and verifies an upgrade backup of the world and all controller memories.
        If backup fails, the server stays stopped.
      </div>}
      {request.type === 'startServer' && m.host?.launch && <dl className="facts">
        <div><dt>Server profile</dt><dd>{humanize(m.host.launch.performance)}</dd></div>
        <div><dt>Default interpreter</dt><dd>{m.host.launch.model ? 'Ollama · ' + m.host.launch.model : 'Direct instructions'}</dd></div>
        {Object.entries(m.host.launch.models ?? {}).map(([slot, model]) =>
          <div key={slot}><dt>{m.agents.find(a => a.slot === slot)?.alias ?? slotLabel(slot)}</dt><dd>{model ?? 'Direct instructions'}</dd></div>)}
        <div><dt>Inference profile</dt><dd>{humanize(m.host.launch.profile)}</dd></div>
      </dl>}
      {request.type === 'join' && <>
        <div className="row spread crew-controls"><h3>{team.length} selected</h3>
          <button type="button" onClick={() => chooseTeam(team.length === offline.length ? [] : offline.map(a => a.alias))}>
            {team.length === offline.length ? 'Clear' : 'Select all'}</button></div>
        <div className="crew-grid">{offline.map(a => <label className="row" key={a.slot}>
          <input type="checkbox" checked={team.includes(a.alias)} onChange={() => chooseTeam(team.includes(a.alias) ?
            team.filter(name => name !== a.alias) : [...team, a.alias])}/>
          <Mark slot={a.slot}/><div>{a.alias}<small>{m.host && (modelFor(m.host.launch, a.slot) ?? 'Direct instructions')}</small></div>
        </label>)}</div>
      </>}
      {request.type === 'group' && <>
        <small className="form-help">Online · {online.map(a => a.alias).join(', ')}</small>
        <label>Group action<select value={task} onChange={event => choose(event.currentTarget.value)}>
          <option value="priority">Set priority</option>
          <option value="mode">Set decision mode</option>
          <option value="follow" disabled={!targets.length}>Follow a player</option>
          <option value="home">Go home</option>
          <option value="resume">Resume paused agents</option>
          <option value="defend">Enable melee defense</option>
          <option value="disarm">Disable melee defense</option>
        </select></label>
        {task === 'follow' && <label>Player<select name="player" required>
          {targets.map(name => <option key={name}>{name}</option>)}</select>
          <small>Agents must see the target. A player cannot follow itself.</small></label>}
        <small className="form-help">{task === 'mode'
          ? mode === 'civilization'
            ? 'The crew finishes active construction. Other tasks end and agents can start settlement work independently.'
            : 'Cancels current tasks, including active builds. Autonomous mode allows independent work.'
          : task === 'defend' ? 'Permit automatic strikes and jump attacks against approaching hostile mobs for this session. Agents may craft axes.'
          : task === 'disarm' ? 'Stop automatic melee attacks for the online crew. Agents may still retreat.'
          : task === 'priority' ? 'Sets supply priorities for future decisions. Current work continues.'
          : task === 'resume' ? 'Allows new work. Cancelled jobs stay cancelled.'
          : task === 'home' ? 'Replaces current tasks with a walk to each agent’s own saved home.'
          : 'Replaces current tasks with following the chosen player.'}</small>
      </>}
      {(request.type === 'mode' || request.type === 'group' && task === 'mode') && <label>Decision mode<select name="mode" value={mode} onChange={event => selectMode(event.target.value)}>
        {ModeSchema.options.map(mode => <option key={mode} value={mode}>{humanize(mode)}</option>)}
      </select></label>}
      {request.type === 'expand' && <label>Pending houses
        <select name="count" defaultValue={request.count}>
          <option value={0}>0 · Clear pending work</option>
          {[1,2,3,4,5].map(count => <option key={count}>{count}</option>)}
        </select>
        <small>Clearing the queue leaves any active project running.</small>
      </label>}
      {(request.type === 'priority' || request.type === 'group' && task === 'priority') && <label>Supply priority<select name="priority" defaultValue={request.type === 'priority' ? request.priority : 'balanced'}>
        {PrioritySchema.options.map(priority => <option key={priority} value={priority}>{humanize(priority)}</option>)}
      </select></label>}
      {request.type === 'assignment' && <>
        <label>Action<select value={task} onChange={event => choose(event.target.value)}>
          <option value="gather">Gather logs</option><option value="craft">Craft item</option>
          <option value="follow" disabled={!targets.length}>Follow a player</option>
          <optgroup label="Survival requests">
            {Object.entries(jobs).map(([id, [title]]) => <option value={id} key={id}>{title}</option>)}
          </optgroup>
        </select></label>
        {task === 'craft' && <label>Recipe ID<input name="recipe" required pattern="[a-z_]{1,48}" maxLength={48} defaultValue="planks" />
          <small>For example, sticks, crafting_table or wooden_pickaxe</small></label>}
        {isJob(task) ? <p>{jobs[task][1]}</p> : task === 'follow' ? <label>Player<select required name="player">{targets.map(t => <option key={t}>{t}</option>)}</select></label>
          : <label>{task === 'craft' ? 'Recipe executions' : 'Logs'}<input type="number" name="count" min="1" max="64" required defaultValue={task === 'gather' ? request.logs ?? 1 : 1} /></label>}
      </>}
      {request.type === 'house' && <>
        <label>Style<select name="style" value={style} onChange={event => design(event.target.value)}>
          {Styles.options.map(style => <option value={style} key={style}>{style === 'lodge' ? 'Forest lodge' : humanize(style.replace(/west$/, '_west'))}</option>)}
        </select></label>
        {lodge && <div className="lodge-choice">
          <LodgeMark/><div><strong>Forest lodge · 15 × 9</strong>
          <p>Three gables, a raised ridge and a recessed porch with timber railings. Lamps depend on the crew’s supplies.</p></div>
        </div>}
        {gallery && <div className="lodge-choice">
          <LodgeMark/><div><strong>Gallery house · 11 × 7</strong>
          <p>Covered porches flank the entrance. Builders use spare cobblestone or deepslate for the sills and rear chimney. Timber works on its own.</p></div>
        </div>}
        {studio && chosenSize && <p>Studio {sizeName(studioSize(chosenSize))} · {sizeText(chosenSize)}
          {custom?' · includes flooring and room details.':' · includes the floor, furnishings, porch and garden.'}</p>}
        {studio?<HouseSizeEditor value={shape} change={editShape} most={composedSide}/>:<div className="form-pair" key={style}>
          <label>Width<select name="width" value={width} onChange={event => resize(Number(event.target.value))}>
            {widths.map(n => <option key={n}>{n}</option>)}
          </select></label>
          <label>Depth<select key={width} name="depth" defaultValue={width===15 ? 9 : tower || gallery ? 7 : Math.min(request.depth,7)}>
            {(width===15 ? [9] : tower || gallery ? [7] : [5,6,7]).map(n => <option key={n}>{n}</option>)}
          </select></label>
        </div>}
        <div className="form-pair">
          <label>Timber<select name="wood" defaultValue={request.wood}>
            {Woods.options.map(wood => <option value={wood} key={wood}>{humanize(wood)}</option>)}
          </select></label>
          {custom?<label>Entrance<input type="hidden" name="turns" value={0}/><input readOnly value="North"/></label>
            :<label>Entrance<select name="turns" defaultValue={request.turns}>
            <option value="-1">Fit to terrain</option>
            {['North', 'East', 'South', 'West'].map((name, n) => <option value={n} key={n}>{name}</option>)}
          </select></label>}
        </div>
        <small className="form-help">{custom?'This footprint stays fixed. Choose a saved area in World to set its location. Every planned material is required.':
          'The crew needs a level work area and clear headroom. Fit to terrain lets the crew try nearby orientations.'}</small>
      </>}
      {request.type === 'design' && <>
        <div className="form-pair">
          <label>Width<input name="width" type="number" min={3} max={16} required defaultValue={request.width}/></label>
          <label>Depth<input name="depth" type="number" min={3} max={16} required defaultValue={request.depth}/></label>
        </div>
        <div className="form-pair">
          <label>Wood<select name="wood" defaultValue={request.wood}>
            {Woods.options.map(wood => <option value={wood} key={wood}>{humanize(wood)}</option>)}
          </select></label>
          <label>Entrance<select name="turns" defaultValue={request.turns}>
            {['North', 'East', 'South', 'West'].map((name, turns) => <option value={turns} key={name}>{name}</option>)}
          </select></label>
        </div>
        <small className="form-help">For construction, use a width of 3–7 and a depth of 4–7. The server checks materials and terrain when the crew starts work.</small>
      </>}
      {request.type === 'preview' && <label>Blueprint file
        <select name="file" required defaultValue={request.file}>
          {m.host?.blueprintFiles.filter(name => BlueprintFile.safeParse(name).success).map(name => <option key={name}>{name}</option>)}
        </select>
        <small>Private instance library · {m.host?.blueprintFiles.length ?? 0} saved</small>
      </label>}
      {(request.type === 'base' || request.type === 'build' || request.type==='hallCrew') && <>
        {buildingPreview && m.data?.project && <dl className="facts">
          <div><dt>Preview</dt><dd>{m.data.project.name}</dd></div>
          <div><dt>Placements</dt><dd>{m.data.project.total}</dd></div>
        </dl>}
        {request.type==='hallCrew' ? <>
          <label className="row"><input type="checkbox" disabled={area?.siteFloor!==undefined} checked={useArea} onChange={e=>focusArea(e.target.checked)}/>
            Build at a map location{area?.district&&!changed?' · '+area.district:''}</label>
          {useArea&&<>
            <div className="form-pair">{(['x','z'] as const).map(axis=>
              <label key={axis}>Center {axis.toUpperCase()}<input required readOnly={area?.siteFloor!==undefined} value={center[axis]}
                onChange={e=>setCenter({...center,[axis]:e.target.value})}/></label>)}</div>
            <small className="form-help" aria-live="polite">{plan&&near?
              plotText(footprint({x:near[0],z:near[2]},modelSize(plan)))+' · Floor Y '+(area?.siteFloor??near[1])+(area?.siteFloor!==undefined?'. Terraced for this site. Change the plot in Studio.':'. The crew walks there first.')
              :'Enter whole numbers at a known dry spot on the map.'}</small>
          </>}
        </> : area&&<label className="row"><input type="checkbox" checked={useArea} onChange={e=>focusArea(e.target.checked)}/>
          <span>Survey within 16 blocks of the Studio area at {area.near.join(', ')}. The crew walks there first.</span></label>}
        {request.type==='hallCrew' ? <>
          <div className="row spread crew-controls"><h3>{team.length} selected · 3 minimum</h3>
            <button type="button" onClick={()=>chooseTeam(team.length ? [] : builders.map(a=>a.alias))}>
              {team.length ? 'Clear' : 'Select all'}</button></div>
          {!!shortage && <small role="alert">Need {shortage} more online to keep three builders at each site.
            {team.length>3?' Select a smaller crew or bring more agents online.':' Bring more agents online.'}</small>}
          <div className="crew-grid">{m.agents.filter(a=>team.includes(a.alias)||builders.some(b=>b.alias===a.alias)).map(a=>
            <label className="row" key={a.slot}>
              <input type="checkbox" checked={team.includes(a.alias)} onChange={()=>chooseTeam(team.includes(a.alias)
                ? team.filter(name=>name!==a.alias) : [...team,a.alias])}/>
              <Mark slot={a.slot}/><div>{a.alias}<small>{!builders.some(b=>b.alias===a.alias)?'Unavailable':siteFor(a.alias)??(a.state==='idle'?'Ready':humanize(a.state??'busy'))}</small></div>
            </label>)}</div>
          <small className="form-help">{!useArea&&team.length>0&&`Center at ${team[0]}’s position. `}The crew gathers or crafts missing materials and keeps the exact design.</small>
        </> : (['leader', 'left', 'right'] as const).map((role, index) => <label key={role}>{['Leader', 'First helper', 'Second helper'][index]}
          <select name={role} required defaultValue={request[role]}>
            {builders.map(a => <option key={a.alias} value={a.alias}>{a.alias}{siteFor(a.alias) ? " · "+siteFor(a.alias) : ""}</option>)}
          </select></label>)}
      </>}
      {restore && <label className="row"><input type="checkbox" required checked={consent} onChange={event => confirm(event.currentTarget.checked)} />
        I understand which data will be replaced.</label>}
      {interruption && <label className="row alert">
        <input type="checkbox" required checked={acceptedRisk === interruption} onChange={event => acknowledge(event.currentTarget.checked ? interruption : '')}/>
        <span>This can interrupt {affected?.length ? affected.map(site=>site.name).join(', ') : plan?.name} and leave a partial build. Proceed anyway.</span>
      </label>}
      {error && <div className="alert" role="alert"><AlertTriangle size={15} />{error}</div>}
      <div className="actions"><button type="button" disabled={m.busy} onClick={close}>Cancel</button>
        <button className={remove ? 'destructive' : 'primary'} disabled={m.busy || (restore && (!consent || !saved))
          || request.type === 'continueGallery' && (!continuation?.action || changedHouse)
          || !!interruption && interruption !== acceptedRisk
          || request.type==='hallCrew' && (team.length<3 || shortage>0 || useArea&&!near)
          || (request.type === 'join' && !team.length)} type="submit">
          {m.busy ? 'Working…' : request.type==='startServer'&&m.profile&&m.autoAstra ?
            'Start server with Astra' : labels[request.type]}<ArrowRight size={14} /></button></div>
    </form>
  </Modal>;
}
