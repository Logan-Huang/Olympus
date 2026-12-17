import { useState, type FormEvent } from 'react';
import { AlertTriangle, ArrowRight } from 'lucide-react';
import type { Control, Monitor } from './monitor';
import { activeProject, BlueprintFile, dateTime, HouseSchema, humanize, ModeSchema, modelFor, previewSignature, PrioritySchema,
  Expansion, ShelterSchema, Styles, Woods, worldScope } from './data';
import { Mark, Modal } from './ui';
import { SiteWork } from './SiteWork';
import { LodgeMark } from './LodgeMark';

export type Request = Exclude<Control, { type: 'profile' | 'inbox' }> | { type: 'assignment'; agent: string };
export type Ask = (action: Request) => void;
type StandardRequest = Exclude<Request, { type: 'works' }>;
const labels: Record<StandardRequest['type'], string> = {
  startServer: 'Start server', stopServer: 'Stop server', stopAll: 'Stop all agents', resume: 'Resume agents',
  backup: 'Create backup', restore: 'Restore backup', spawn: 'Bring online', remove: 'Disconnect agent',
  stop: 'Stop agent', inspect: 'Inspect agent', gather: 'Gather logs', craft: 'Craft item', follow: 'Follow player',
  assignment: 'Assign task', combat: 'Change defense', base: 'Build starter base', list: 'List agents', status: 'Check status',
  mode: 'Change mode', priority: 'Change priority', home: 'Return home', setHome: 'Set home', resumeAgent: 'Resume agent',
  design: 'Design shelter', preview: 'Preview blueprint', build: 'Build preview',
  house: 'Design house', join: 'Bring agents online', equip: 'Equip gear',
  expand: 'Set house queue', group: 'Group order',
};

export function Controls({ monitor: m, request, close }: { monitor: Monitor; request: Request; close: () => void }) {
  if (request.type === 'works') return <SiteWork monitor={m} request={request} close={close}/>;
  return <Order monitor={m} request={request} close={close}/>;
}

function Order({ monitor: m, request, close }: { monitor: Monitor; request: StandardRequest; close: () => void }) {
  const [error, fail] = useState('');
  const [task, choose] = useState(request.type === 'group' ? 'priority' : 'gather');
  const [style, design] = useState(request.type === 'house' ? request.style : 'rustic');
  const lodge = style === 'lodge';
  const tower = style === 'watchtower';
  const [consent, confirm] = useState(false);
  const [world] = useState(() => worldScope(m.data));
  const offline = m.agents.filter(a => a.online === false && a.state !== 'joining');
  const [team, chooseTeam] = useState(() => {
    const ordered = offline.toSorted((a, b) => Number(b.slot === 'Hermes') - Number(a.slot === 'Hermes'));
    return ordered.slice(0, Math.max(1, 3 - m.agents.filter(a => a.online).length)).map(a => a.alias);
  });
  const [approved] = useState(() => request.type === 'build' ? previewSignature(m.data?.project) : null);
  const online = m.agents.filter(a => a.online);
  const crewIds = JSON.stringify(online.map(a => a.id));
  const [recipients] = useState(crewIds);
  const agent = 'agent' in request ? request.agent : '';
  const plan = m.data?.project;
  const disrupts = request.type === 'group' ? ['mode','home','follow'].includes(task)
    : !!plan?.workers.includes(agent) && ['assignment','mode','equip','remove','stop','home'].includes(request.type);
  const interruption = disrupts && activeProject(plan) ? JSON.stringify([plan?.name,plan?.workers,plan?.status, task]) : '';
  const [acceptedRisk, acknowledge] = useState('');
  const targets = [...(m.data?.humans ?? []), ...(m.data?.agents.filter(a => a.online && a.alias !== agent).map(a => 'AI.' + a.alias) ?? [])];
  const saved = request.type === 'restore' ? m.host?.backups.find(b => b.id === request.id) : null;
  const remove = ['restore', 'remove', 'stopServer', 'stopAll'].includes(request.type);
  const restore = request.type === 'restore';
  const description: Partial<Record<Request['type'], string>> = {
    stopAll: 'Cancel all running tasks and pending joins immediately. Players remain in survival and can still take damage.',
    resume: 'Allow agents to work again. Cancelled tasks stay cancelled.',
    startServer: 'Launch the authenticated local server on this computer. Only loopback connections are accepted.',
    stopServer: 'Disconnect players and save the world before the local server shuts down.' +
      (m.host?.maintenance?.backupOnStop ? ' An automatic backup is requested after a clean stop. It includes controller memories for all worlds when present.' : ''),
    backup: 'Save the stopped world and the controller memory database, when present. That database contains private memories for all worlds.',
    restore: 'Replace the stopped world with the backup' + (saved ? ' from ' + dateTime(saved.createdAt) : '') + '. ' +
      (saved?.includesMemory ? 'This also replaces the entire controller database, including memories for ALL worlds. ' : 'This copy has no controller database. ') +
      'A rollback copy is created before replacement.',
    spawn: 'Connect ' + agent + ' as a survival player using its saved profile.',
    join: 'Pick a crew. Each agent keeps its own inventory and identity. You can change model assignments in AI providers while the server is stopped.',
    equip: 'Ask ' + agent + ' to fill empty armor slots and an empty offhand with eligible gear. Existing equipment stays in place. This replaces the current task.',
    house: 'Choose an architectural style. The crew may substitute a different species of wood for the same type of block. This creates a preview for review.',
    remove: 'Disconnect ' + agent + ' and save its position and inventory. This cancels its current task.',
    stop: 'Cancel the current task for ' + agent + '. This player stays in the world and can still take damage.',
    combat: request.type === 'combat' && request.allowed ? 'Allow ' + agent + ' to defend itself in melee combat.' : 'Disable melee defense for ' + agent + '.',
    assignment: 'A new task replaces the current task for ' + agent + '. The server checks materials, visibility and reach.',
    base: 'Choose three different idle agents on solid ground in the Overworld, within 24 blocks of the leader.',
    build: 'Build the selected preview with three different idle agents on solid ground in the Overworld, within 24 blocks of the leader.',
    design: 'Create a shelter preview with two-block walls, one door and an interior torch. This replaces the current preview.',
    preview: 'Replace the current preview with a server-side file. The server validates the shelter before making it available.',
    mode: 'Changing mode cancels current work for ' + agent + '. Autonomous and Civilization modes allow new tasks without a fresh instruction this session.',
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
      if (!plan.success || activeProject(m.data?.project)) {
        fail('Check the house settings and finish the current project before making a preview.'); return;
      }
      action = { type: 'house', ...plan.data };
    } else if (request.type === 'assignment') {
      const count = Number(field('count'));
      if (task === 'craft') action = { type: 'craft', recipe: field('recipe'), times: count, agent };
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
      if (activeProject(m.data?.project)) { fail('Wait for the active project to finish.'); return; }
      action = { type: 'design', ...result.data };
    } else if (request.type === 'preview') {
      const selected = BlueprintFile.safeParse(field('file'));
      if (!selected.success || !m.host?.blueprintFiles.includes(selected.data)) { fail('Choose an available blueprint file.'); return; }
      if (activeProject(m.data?.project)) { fail('Wait for the active project to finish.'); return; }
      action = { type: 'preview', file: selected.data };
    } else if (request.type === 'base' || request.type === 'build') {
      if (request.type === 'build' && (!approved || previewSignature(m.data?.project) !== approved)) {
        fail('The server preview changed. Close this window and review the new plan.'); return;
      }
      const workers = [field('leader'), field('left'), field('right')];
      if (new Set(workers).size !== 3 || !workers.every(name =>
        m.data?.agents.some(a => a.alias === name && a.online && a.state === 'idle'))) {
        fail('Choose three distinct idle workers.'); return;
      }
      action = { type: request.type, leader: workers[0]!, left: workers[1]!, right: workers[2]! };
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
      {request.type === 'startServer' && m.host?.upgradePending && <div className="alert">
        This runtime has changed. Before launch, Olympus saves and verifies an upgrade backup of the world and all controller memories.
        If backup fails, the server stays stopped.
      </div>}
      {request.type === 'startServer' && m.host?.launch && <dl className="facts">
        <div><dt>Server profile</dt><dd>{humanize(m.host.launch.performance)}</dd></div>
        <div><dt>Default interpreter</dt><dd>{m.host.launch.model ? 'Ollama · ' + m.host.launch.model : 'Direct instructions'}</dd></div>
        {Object.entries(m.host.launch.models ?? {}).map(([slot, model]) =>
          <div key={slot}><dt>{m.agents.find(a => a.slot === slot)?.alias ?? slot}</dt><dd>{model ?? 'Direct instructions'}</dd></div>)}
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
        </select></label>
        {task === 'follow' && <label>Player<select name="player" required>
          {targets.map(name => <option key={name}>{name}</option>)}</select>
          <small>Agents must see the target. A player cannot follow itself.</small></label>}
        <small className="form-help">{task === 'mode'
          ? 'Cancels each agent’s current task. Civilization and Autonomous allow agents to begin work independently.'
          : task === 'priority' ? 'Sets supply priorities for future decisions. Current work continues.'
          : task === 'resume' ? 'Allows new work. Cancelled jobs stay cancelled.'
          : task === 'home' ? 'Replaces current tasks with a walk to each agent’s own saved home.'
          : 'Replaces current tasks with following the chosen player.'}</small>
      </>}
      {(request.type === 'mode' || request.type === 'group' && task === 'mode') && <label>Decision mode<select name="mode" defaultValue={request.type === 'mode' ? request.mode : 'manual'}>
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
        </select></label>
        {task === 'craft' && <label>Recipe ID<input name="recipe" required pattern="[a-z_]{1,48}" maxLength={48} defaultValue="planks" />
          <small>For example, sticks, crafting_table or wooden_pickaxe</small></label>}
        {task === 'follow' ? <label>Player<select required name="player">{targets.map(t => <option key={t}>{t}</option>)}</select></label>
          : <label>{task === 'craft' ? 'Recipe executions' : 'Logs'}<input type="number" name="count" min="1" max="64" required defaultValue="1" /></label>}
      </>}
      {request.type === 'house' && <>
        <label>Style<select name="style" value={style} onChange={event => design(event.target.value)}>
          {Styles.options.map(style => <option value={style} key={style}>{style === 'lodge' ? 'Forest lodge' : humanize(style)}</option>)}
        </select></label>
        {lodge && <div className="lodge-choice">
          <LodgeMark/><div><strong>Forest lodge · 15 × 9</strong>
          <p>Three gables, a raised ridge and a recessed porch with timber railings. Lamps depend on the crew’s supplies.</p></div>
        </div>}
        <div className="form-pair" key={style}>
          <label>Width<select name="width" defaultValue={lodge ? 15 : tower ? 7 : request.width === 7 ? 7 : 5}>{(lodge ? [15] : tower ? [7] : [5,7]).map(n => <option key={n}>{n}</option>)}</select></label>
          <label>Depth<select name="depth" defaultValue={lodge ? 9 : tower ? 7 : Math.min(request.depth,7)}>{(lodge ? [9] : tower ? [7] : [5,6,7]).map(n => <option key={n}>{n}</option>)}</select></label>
        </div>
        <div className="form-pair">
          <label>Preferred wood<select name="wood" defaultValue={request.wood}>
            {Woods.options.map(wood => <option value={wood} key={wood}>{humanize(wood)}</option>)}
          </select></label>
          <label>Entrance<select name="turns" defaultValue={request.turns}>
            <option value="-1">Fit to terrain</option>
            {['North', 'East', 'South', 'West'].map((name, n) => <option value={n} key={n}>{name}</option>)}
          </select></label>
        </div>
        <small className="form-help">Fit to terrain lets the crew choose a rotation after surveying the site.</small>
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
        <small className="wraptext">server/run/config/olympus-blueprints</small>
      </label>}
      {(request.type === 'base' || request.type === 'build') && <>
        {request.type === 'build' && m.data?.project && <dl className="facts">
          <div><dt>Preview</dt><dd>{m.data.project.name}</dd></div>
          <div><dt>Placements</dt><dd>{m.data.project.total}</dd></div>
        </dl>}
        {(['leader', 'left', 'right'] as const).map((role, index) => <label key={role}>{['Leader', 'First helper', 'Second helper'][index]}
          <select name={role} required defaultValue={request[role]}>
            {m.data?.agents.filter(a => a.online && a.state === 'idle').map(a => <option key={a.alias}>{a.alias}</option>)}
          </select></label>)}
      </>}
      {restore && <label className="row"><input type="checkbox" required checked={consent} onChange={event => confirm(event.currentTarget.checked)} />
        I understand which data will be replaced.</label>}
      {interruption && <label className="row alert">
        <input type="checkbox" required checked={acceptedRisk === interruption} onChange={event => acknowledge(event.currentTarget.checked ? interruption : '')}/>
        <span>This can interrupt {plan?.name} during {plan?.status} and leave a partial build. Proceed anyway.</span>
      </label>}
      {error && <div className="alert" role="alert"><AlertTriangle size={15} />{error}</div>}
      <div className="actions"><button type="button" disabled={m.busy} onClick={close}>Cancel</button>
        <button className={remove ? 'destructive' : 'primary'} disabled={m.busy || (restore && (!consent || !saved))
          || !!interruption && interruption !== acceptedRisk
          || (request.type === 'join' && !team.length)} type="submit">
          {m.busy ? 'Working…' : labels[request.type]}<ArrowRight size={14} /></button></div>
    </form>
  </Modal>;
}
