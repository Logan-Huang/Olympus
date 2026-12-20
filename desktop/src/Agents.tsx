import { tileImage } from './localTiles';
import { activityLabel } from './data';
import { Goal } from './Goal';
import { useState } from 'react';
import { Backpack, ChevronRight, Drumstick, Heart, History, LogOut, Play, Plus, Search, Shield, Square, UserRound, Users } from 'lucide-react';
import type { Ask } from './Controls';
import type { StartChat } from './Messages';
import { dateTime, humanize, position, timeOf, type Biography, type Profile, type WorldEvent } from './data';
import type { Monitor } from './monitor';
import { AgentStatus, Empty, EventIcon, Mark, Modal, More, StateTag } from './ui';

export function Activity({ events, compact = false }: { events: WorldEvent[]; compact?: boolean }) {
  if (!events.length) return <Empty icon={History} title="No events recorded">Agent joins and task updates will appear here.</Empty>;
  return <ul className={'activity' + (compact ? ' compact' : '')}>
    {events.toReversed().slice(0, compact ? 5 : 60).map((event, index) =>
      <li key={event.timestamp + event.agent + index}>
        <EventIcon {...event} /><div><strong>{event.agent}</strong> <span className="status-word">{humanize(event.status)}</span>
          <p title={event.detail}>{humanize(event.detail)}</p></div>
        <time>{timeOf(event.timestamp)}</time>
      </li>)}
  </ul>;
}

function Vital({ value, food = false }: { value?: number; food?: boolean }) {
  const Icon = food ? Drumstick : Heart;
  return value == null ? <span className="dim">—</span> : <div className={'vital' + (food ? ' food' : '')}>
    <Icon size={13} /><span className="bar"><i style={{ width: Math.min(100, value * 5) + '%' }} /></span>
    <small>{Math.round(value)}</small>
  </div>;
}

export function Roster({ monitor: m, inspect, all, more, ask }: { monitor: Monitor; inspect: (id: string) => void; all?: boolean; more?: () => void; ask?: Ask }) {
  const [term, setTerm] = useState('');
  const [filter, setFilter] = useState('All');
  const [packs, showPacks] = useState(false);
  const query = term.trim().toLowerCase().replaceAll('_',' ');
  const agents: Profile[] = m.agents;
  const sorted = agents.toSorted((a, b) => Number(Boolean(b.online)) - Number(Boolean(a.online)));
  const rows = all || packs ? sorted.filter(agent => (filter === 'All' || agent.online === (filter === 'Online')) &&
    ((agent.alias + ' ' + agent.slot).toLowerCase().replaceAll('_',' ').includes(query)
      || (packs && (agent.inventory?.some(stack => matchesItem(stack.item,query)) ||
        Object.values(agent.equipment??{}).some(id => matchesItem(id,query)))))) : sorted.slice(0, 5);
  return <section className="panel roster">
    <div className="panel-title">
      <h2>{all ? 'Agent roster' : 'Agents'} <small className="count">{agents.length}</small>
        <button className="packs-toggle" aria-pressed={packs} onClick={()=>{showPacks(!packs);setTerm('');setFilter('All');}}>
          <Backpack size={14}/>Inventories</button></h2>
      {more && <More onClick={more}>All agents</More>}
      {(all || packs) && <div className="row">
        {ask && m.managed && !m.data?.stopped && m.agents.some(a => a.online) && <button
          disabled={!m.canSend} onClick={() => ask({ type: 'group', task: { type: 'resume' } })}>
          <Users size={14}/>Group order</button>}
        {ask && m.managed && !m.data?.stopped && m.agents.some(a => a.online && a.mode !== 'civilization') &&
          <button disabled={!m.canSend} onClick={() => ask({type:'group',task:{type:'mode', mode:'civilization'}})}>Enable civilization</button>}
        <label className="search"><Search size={14} />
        <input placeholder={packs?'Find agent or item':'Find an agent'} aria-label={packs?'Find agent or item':'Find an agent'} value={term} onChange={e => setTerm(e.target.value)} /></label>
        <select aria-label="Agent status" value={filter} onChange={e => setFilter(e.target.value)}>
          {['All', 'Online', 'Offline'].map(f => <option key={f}>{f}</option>)}</select></div>}
    </div>
    {packs && rows.length ? <CrewPacks rows={rows} query={query} inspect={inspect}/> : rows.length ? <div className="table-scroll"><table>
      <thead><tr><th>Agent</th><th>Status</th><th>Health</th><th>Hunger</th><th>Current task</th><th>Position</th><th /></tr></thead>
      <tbody>{rows.map(a => <tr key={a.slot} onClick={() => inspect(a.alias)}>
        <td><button className="agent-link"><Mark slot={a.slot} />{a.alias}</button></td><td><AgentStatus profile={a} /></td>
        <td><Vital value={a.health} /></td><td><Vital value={a.food} food /></td>
        <td className="clipped" title={activityLabel(a)}>{a.online && a.state ? activityLabel(a) : '—'}</td>
        <td className="mono dim">{position(a)}</td><td><ChevronRight size={15}/></td>
      </tr>)}</tbody>
    </table></div> : <Empty icon={Users} title={agents.length ? 'No matching agents' : 'No roster available'}>
      {agents.length ? 'Change the status filter or search by name.' : 'Connect to a server or open a recorded snapshot.'}
    </Empty>}
  </section>;
}

function Experience({ bio, roster }: { bio: Biography; roster: Profile[] }) {
  const crew = bio.teammates.flatMap(t => {
    const worker = roster.find(a => a.id === t.teammate);
    return worker ? [{ ...t, worker }] : [];
  });
  return <div className="experience">
    <dl className="facts">
      <div><dt>Specialty</dt><dd>{humanize(bio.specialty)}</dd></div>
      <div><dt>Mood</dt><dd>{humanize(bio.mood)}</dd></div>
      {!!bio.traits.length && <div><dt>Traits</dt><dd>{bio.traits.map(humanize).join(' · ')}</dd></div>}
    </dl>
    {!!bio.goals.length && <><h3>Goals</h3>
      <ul className="goals">{bio.goals.map((goal, i) => <li key={i}>{goal}</li>)}</ul></>}
    {!!bio.skills.length && <>
      <h3>Skills <small>Successes / attempts</small></h3>
      <dl className="facts">{bio.skills.map(row => <div key={row.skill}><dt>{humanize(row.skill)}</dt>
        <dd className="mono">{row.successes} / {row.attempts}</dd></div>)}</dl>
    </>}
    {!!crew.length && <>
      <h3>Teammate trust <small>Shared projects</small></h3>
      <dl className="facts">{crew.map(({worker, successes, attempts, trust}) =>
        <div key={worker.slot}>
          <dt className="row"><Mark slot={worker.slot}/>{worker.alias}</dt>
          <dd className="row"><small>{successes} / {attempts} completed</small><strong>{Math.round(trust * 100)}%</strong></dd>
        </div>)}</dl>
      <p>Trust starts at 50% and changes with shared outcomes.</p>
    </>}
    {!!bio.recent.length && <>
      <h3>Recent observations</h3>
      <ul className="activity">{bio.recent.toSorted((a, b) => b.timestamp - a.timestamp).map((entry, i) =>
        <li key={entry.timestamp + '/' + i}><EventIcon {...entry} />
          <div><strong>{humanize(entry.skill)}</strong> <span className="status-word">{humanize(entry.status)}</span>
            <p>{humanize(entry.detail)}</p><time>{dateTime(entry.timestamp)}</time></div>
        </li>)}</ul>
    </>}
  </div>;
}

function matchesItem(item:string, query:string) {
  return item.replaceAll('_',' ').includes(query);
}

function Slots({ items, query = '' }: { items: NonNullable<Profile['inventory']>; query?: string }) {
  const bySlot = new Map(items.map(entry=>[entry.slot,entry]));
  return <div className="inventory">{Array.from({ length: 36 }, (_, slot) => {
    const stack = bySlot.get(slot);
    const label = stack ? humanize(stack.item) + ' × ' + stack.count : 'Empty slot ' + (slot + 1);
    return <span role="img" aria-label={label} key={slot} title={label}
      className={stack ? query && matchesItem(stack.item,query) ? 'filled match' : 'filled' : ''}>
      {stack && <InventoryIcon item={stack.item}/>}
      {stack && stack.count > 1 && <b>{stack.count}</b>}
    </span>;
  })}</div>;
}

function CrewPacks({ rows, query, inspect }: { rows: Profile[]; query: string; inspect: (alias: string)=>void }) {
  return <div className="crew-packs">{rows.map(a=>{
    const gear = Object.entries(a.equipment??{});
    const count = query && a.inventory?.reduce((n,s)=>n+(matchesItem(s.item,query)?s.count:0),0);
    return <article key={a.slot} aria-label={a.alias+' inventory'}>
      <header className="row spread">
        <button className="agent-link" onClick={()=>inspect(a.alias)}><Mark slot={a.slot}/>{a.alias}<ChevronRight size={13}/></button>
        {a.inventory && <small className={a.inventory.length===36?'amber mono':'mono'}>
          {!!count && count+' found · '}{a.inventory.length===36?'Full':a.inventory.length+' / 36'}</small>}
      </header>
      {a.inventory ? <Slots items={a.inventory} query={query}/> : <p>{a.online?'Waiting for inventory':'Offline'}</p>}
      {a.equipment && <div className="pack-gear"><Shield size={14}/>
        {gear.length ? gear.map(([slot,id])=>{
          const label = humanize(slot)+' · '+humanize(id);
          return <span key={slot} role="img" aria-label={label} title={label}
            className={query && matchesItem(id,query)?'match':''}><InventoryIcon item={id}/></span>;
        }) : <small>No equipment</small>}</div>}
    </article>;
  })}</div>;
}

function InventoryIcon({ item }: { item: string }) {
  const icon = tileImage(item, 'inventory');
  return icon ? <img className="inventory-icon" src={icon} alt=""/>
    : <span className="item-fallback" aria-hidden>{humanize(item).split(' ').map(word => word[0]).join('').slice(0, 3)}</span>;
}

export function ProfileDrawer({ profile, monitor: m, ask, close, converse }: {
  profile: Profile; monitor: Monitor; ask: Ask; close: () => void; converse: StartChat;
}) {
  const agent = profile.alias;
  const [history, show] = useState(false);
  const bio = profile.id ? m.memory?.agents[profile.id] : undefined;
  const entries = Object.entries(profile.equipment ?? {});
  const items = profile.inventory;
  const events = m.data?.events.filter(event => event.agent === agent) ?? [];
  return <Modal title="Agent profile" close={close} drawer>
    <div className="profile">
      <div className="row"><Mark large slot={profile.slot} /><div><h2>{agent}</h2><small>AI.{agent} · {profile.slot} slot</small></div>
        <AgentStatus profile={profile} /></div>
      {m.notice && <p role="status">{m.notice}</p>}
      {m.canSend && <div className="actions wrap">
        {profile.online ? <>
          {!m.data?.stopped && <>
            <button className="primary" onClick={() => ask({ type: 'assignment', agent })}><Plus size={15} />Assign task</button>
            <button onClick={() => converse(agent, 'talk')}>Message</button>
            <button onClick={() => ask({ type: 'equip', agent })}>Equip gear</button>
            {profile.state === 'stopped' ?
              <button onClick={() => ask({ type: 'resumeAgent', agent })}><Play size={13} />Resume</button> :
              <button onClick={() => ask({ type: 'stop', agent })}><Square size={13} />Stop</button>}
            <button onClick={() => ask({ type: 'combat', agent, allowed: !profile.combat })}><Shield size={15} />
              {profile.combat ? 'Disable' : 'Enable'} defense</button>
          </>}
          <button onClick={() => ask({ type: 'remove', agent })}><LogOut size={15} />Disconnect</button>
        </> : !m.data?.stopped && <button className="primary" disabled={profile.state === 'joining'} onClick={() => ask({ type: 'spawn', agent })}>
          <UserRound size={15} />{profile.state === 'joining' ? 'Joining…' : 'Bring online'}</button>}
      </div>}
      {bio && <div className="choices" role="group" aria-label="Agent details">
        <button aria-pressed={!history} onClick={() => show(false)}>Status</button>
        <button aria-pressed={history} onClick={() => show(true)}>Biography</button>
      </div>}
      {history && bio ? <Experience bio={bio} roster={m.agents}/> : <>
      {profile.online && profile.goal && <Goal goal={profile.goal}/>}
      {(profile.mode || profile.priority || profile.home) && <>
        <h3>Agent preferences</h3>
        <dl className="facts">
          {profile.mode && <div><dt>Decision mode</dt><dd>{humanize(profile.mode)}</dd></div>}
          {profile.priority && <div><dt>Supply priority</dt><dd>{humanize(profile.priority)}</dd></div>}
          {profile.home && <div><dt>Home</dt><dd>{humanize(profile.home.dimension)} · <code>{position(profile.home)}</code></dd></div>}
        </dl>
        {m.canSend && profile.online && !m.data?.stopped && <div className="actions wrap">
          {profile.mode && <button onClick={() => ask({ type: 'mode', agent, mode: profile.mode! })}>Change mode</button>}
          {profile.priority && <button onClick={() => ask({ type: 'priority', agent, priority: profile.priority! })}>Change priority</button>}
          <button onClick={() => ask({ type: 'setHome', agent })}>Set home</button>
          {profile.home && <button onClick={() => ask({ type: 'home', agent })}>Return home</button>}
        </div>}
        <p>Mode and priority last for this server session. The controller README explains agent profiles and autonomous decisions.</p>
      </>}
      {profile.online ? <>
        <dl className="facts">
          <div><dt>Task</dt><dd>{humanize(profile.state ?? 'Unknown')}</dd></div>
          {bio?.inference && <>
            <div><dt>Model</dt><dd>{bio.inference.model ?? 'Direct instructions'}</dd></div>
            <div><dt>Provider state</dt><dd>{humanize(bio.inference.health)}</dd></div>
            {bio.inference.lastElapsedMs != null && <div><dt>Last response</dt><dd>{bio.inference.lastElapsedMs} ms
              {bio.inference.lastSource && ' · ' + humanize(bio.inference.lastSource)}</dd></div>}
          </>}
          <div><dt>Position</dt><dd className="mono">{position(profile)}</dd></div>
          <div><dt>Dimension</dt><dd>{humanize(profile.dimension ?? 'Unknown')}</dd></div>
          <div><dt>Melee defense</dt><dd>{profile.combat ? 'Enabled' : 'Off'}</dd></div>
          <div><dt>Health</dt><dd><Vital value={profile.health} /></dd></div>
          <div><dt>Hunger</dt><dd><Vital value={profile.food} food /></dd></div>
        </dl>
        <h3><Backpack size={15} />Inventory {items && <small>{items.length} / 36 slots</small>}</h3>
        {items && <Slots items={items}/>}
        <dl className="facts">{items?.toSorted((a, b) => a.slot - b.slot).map(item =>
          <div key={item.slot}><dt>{item.slot + 1} &nbsp; {humanize(item.item)}</dt><dd className="mono">× {item.count}</dd></div>)}</dl>
        <h3>Equipment</h3>
        {entries.length ? <dl className="facts">{entries.map(([part, id]) => <div key={part}><dt>{humanize(part)}</dt>
          <dd className="equipped-item"><InventoryIcon item={id}/>{humanize(id)}</dd></div>)}</dl> : <p>{profile.equipment ? 'No equipment worn or held.' : 'Equipment unavailable.'}</p>}
      </> : <p>Inventory, equipment and vitals are visible while this player is connected.</p>}
      <h3>Recent activity</h3>
      <Activity events={events} />
      </>}
    </div>
  </Modal>;
}

export function Timeline({ events, close }: { events: WorldEvent[]; close: () => void }) {
  const [term, set] = useState('');
  const matches = events.filter(row => (row.agent + ' ' + row.detail + ' ' + row.status).toLowerCase().includes(term.toLowerCase()));
  return <Modal drawer close={close} title="Activity history">
    <div className="tools-line">
      <label className="search"><Search size={14} /><input aria-label="Filter activity" placeholder="Search events" value={term} onChange={e => set(e.target.value)} /></label>
      <StateTag text={matches.length + ' events'} />
    </div>
    <Activity events={matches} />
  </Modal>;
}
