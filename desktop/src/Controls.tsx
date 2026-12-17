import { useState, type FormEvent } from 'react';
import { AlertTriangle, ArrowRight } from 'lucide-react';
import type { Control, Monitor } from './monitor';
import { activeProject, BlueprintFile, dateTime, humanize, ModeSchema, previewSignature, PrioritySchema,
  ShelterSchema, Woods, worldScope } from './data';
import { Modal } from './ui';

export type Request = Exclude<Control, { type: 'profile' }> | { type: 'assignment'; agent: string };
export type Ask = (action: Request) => void;
const labels: Record<Request['type'], string> = {
  startServer: 'Start server', stopServer: 'Stop server', stopAll: 'Stop all agents', resume: 'Resume agents',
  backup: 'Create backup', restore: 'Restore backup', spawn: 'Bring online', remove: 'Disconnect agent',
  stop: 'Stop agent', inspect: 'Inspect agent', gather: 'Gather logs', craft: 'Craft item', follow: 'Follow player',
  assignment: 'Assign task', combat: 'Change defense', base: 'Build starter base', list: 'List agents', status: 'Check status',
  mode: 'Change mode', priority: 'Change priority', home: 'Return home', setHome: 'Set home', resumeAgent: 'Resume agent',
  design: 'Design shelter', preview: 'Preview blueprint', build: 'Build preview',
};

export function Controls({ monitor: m, request, close }: { monitor: Monitor; request: Request; close: () => void }) {
  const [error, fail] = useState('');
  const [task, choose] = useState('gather');
  const [consent, confirm] = useState(false);
  const [world] = useState(() => worldScope(m.data));
  const [approved] = useState(() => request.type === 'build' ? previewSignature(m.data?.project) : null);
  const agent = 'agent' in request ? request.agent : '';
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
    remove: 'Disconnect ' + agent + ' and save its position and inventory. This cancels its current task.',
    stop: 'Cancel the current task for ' + agent + '. This player stays in the world and can still take damage.',
    combat: request.type === 'combat' && request.allowed ? 'Allow ' + agent + ' to defend itself in melee combat.' : 'Disable melee defense for ' + agent + '.',
    assignment: 'A new task replaces the current task for ' + agent + '. The server checks materials, visibility and reach.',
    base: 'Choose three different idle agents on solid ground in the Overworld, within 24 blocks of the leader.',
    build: 'Build the selected preview with three different idle agents on solid ground in the Overworld, within 24 blocks of the leader.',
    design: 'Create a shelter preview with two-block walls, one door and an interior torch. This replaces the current preview.',
    preview: 'Replace the current preview with a server-side file. The server validates the shelter before making it available.',
    mode: 'Choose how independently ' + agent + ' may act during this server session. Autonomous modes can start tasks without a new instruction.',
    priority: 'Choose which supplies ' + agent + ' should prioritize for this session.',
    home: 'Ask ' + agent + ' to walk to its saved home. Travel can fail if the route is blocked.',
    setHome: 'Save the current position of ' + agent + ' as its home in this world. This replaces the previous home.',
    resumeAgent: 'Allow ' + agent + ' to act again. Cancelled tasks stay cancelled.',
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
    if (request.type === 'assignment') {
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
      {request.type === 'startServer' && m.host?.launch && <dl className="facts">
        <div><dt>Server profile</dt><dd>{humanize(m.host.launch.performance)}</dd></div>
        <div><dt>Interpreter</dt><dd>{m.host.launch.model ? 'Ollama · ' + m.host.launch.model : 'Direct instructions'}</dd></div>
        {m.host.launch.model && <div><dt>Inference profile</dt><dd>{humanize(m.host.launch.profile)}</dd></div>}
      </dl>}
      {request.type === 'mode' && <label>Decision mode<select name="mode" defaultValue={request.mode}>
        {ModeSchema.options.map(mode => <option key={mode} value={mode}>{humanize(mode)}</option>)}
      </select></label>}
      {request.type === 'priority' && <label>Supply priority<select name="priority" defaultValue={request.priority}>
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
      {error && <div className="alert" role="alert"><AlertTriangle size={15} />{error}</div>}
      <div className="actions"><button type="button" disabled={m.busy} onClick={close}>Cancel</button>
        <button className={remove ? 'destructive' : 'primary'} disabled={m.busy || (restore && (!consent || !saved))} type="submit">
          {m.busy ? 'Working…' : labels[request.type]}<ArrowRight size={14} /></button></div>
    </form>
  </Modal>;
}
