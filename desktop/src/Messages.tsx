import { useEffect, useRef, useState, type FormEvent } from 'react';
import { ArrowUp, Box, LockKeyhole, MessageCircle, PenTool, UsersRound } from 'lucide-react';
import type { Monitor, Page } from './monitor';
import { activeProject, humanize, timeOf } from './data';
import { pending, type Note, type Purpose } from './inboxData';
import { Choices } from './Profiles';
import { Empty, Mark, StateTag } from './ui';
import type { Ask } from './Controls';

export type StartChat = (who: string, purpose: Purpose) => void;

function Exchange({ note, projects }: { note: Note; projects: () => void }) {
  const response = note.reply;
  const success = response?.status === 'succeeded';
  return <div className="exchange">
    <div className="sent">
      <small>{note.purpose === 'design' ? 'Design request' : 'You'} · <time>{timeOf(note.sentAt)}</time></small>
      <p>{note.text}</p>
    </div>
    <div className="received">
      <small>{note.alias}{response && !pending(note) && !note.unconfirmed &&
        <> · {humanize(response.source)} · {response.elapsedMs.toLocaleString()} ms</>}</small>
      {note.unconfirmed ? <p>Reply unconfirmed. Check the server before trying again.</p>
        : !response || pending(note) ? <p className="waiting">Waiting for {note.alias}…</p>
        : <><p className={success ? '' : 'failed'}>{response.text || humanize(response.status)}</p>
          {success && note.purpose === 'design' &&
            <button onClick={projects}><Box size={14}/>See current plan</button>}</>}
    </div>
  </div>;
}

export function Messages({ monitor: m, who, purpose, select, go, ask }: {
  monitor: Monitor; who: string; purpose: Purpose; select: StartChat; go: (page: Page) => void; ask: Ask;
}) {
  const [draft, write] = useState<Record<string, string>>({});
  const [error, fail] = useState('');
  const [sending, send] = useState(false);
  const log = useRef<HTMLDivElement>(null);
  const online = m.agents.filter(a => a.online);
  const agent = online.find(a => a.alias === who) ?? online[0];
  const name = agent?.alias ?? '';
  const field = name + '/' + purpose;
  const input = draft[field] ?? '';
  const notes = m.inbox.notes.filter(n => n.alias === name);
  const waiting = notes.some(pending);
  const design = purpose === 'design';
  const disabled = sending || waiting || !m.canSend || !m.data?.worldId || m.data.controller !== 'ready'
    || m.data.stopped || agent?.state === 'stopped' || (design && activeProject(m.data.project));
  const set = (value: string) => write(prev => ({ ...prev, [field]: value }));
  useEffect(() => {
    if (log.current) log.current.scrollTop = log.current.scrollHeight;
  }, [name, notes.length, waiting]);
  function open(alias: string, mode: Purpose) { fail(''); select(alias, mode); }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled || !input.trim()) return;
    fail('');
    send(true);
    try {
      await m.inbox.post(name, purpose, input);
      set('');
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : typeof reason === 'string' ? reason : 'Could not deliver the message.');
    } finally {
      send(false);
    }
  }
  if (!m.managed || !agent) return <section className="panel blank">
    <Empty icon={MessageCircle} title={m.managed ? 'No agents online' : 'Conversations need a local server'}>
      {m.managed ? 'Bring an agent online to talk or ask for a house design.' :
        'Private messages are available only while this app manages the server. They stay out of imported snapshots.'}
      {m.canSend && !m.data?.stopped && <div><button onClick={() => ask({ type: 'join', agents: [] })}>
        <UsersRound size={15}/>Bring agents online</button></div>}
    </Empty>
  </section>;
  const stats = agent.id ? m.memory?.agents[agent.id]?.inference : null;
  const prompt = design ? 'Design a 5 by 7 Japanese house in dark oak.' : 'How are you doing?';
  return <section className="panel messages">
    <div className="contacts">
      <h3>Online <small>{online.length}</small></h3>
      {online.map(a => {
        const last = m.inbox.notes.findLast(n => n.alias === a.alias);
        return <button key={a.slot} aria-pressed={a.slot === agent.slot} onClick={() => open(a.alias, purpose)}>
          <Mark slot={a.slot}/>
          <div><strong>{a.alias}</strong><small>{last && pending(last) ? 'Waiting for reply' : humanize(a.state ?? 'Online')}</small></div>
        </button>;
      })}
    </div>
    <div className="thread">
      <div className="panel-title">
        <h2><Mark slot={agent.slot}/>{name}</h2>
        {stats && <div className="row"><small title={stats.model ?? ''}>{stats.model ?? 'Direct instructions'}</small>
          <StateTag text={humanize(stats.health)} tone={stats.health === 'ready' ? 'good' : ''}/></div>}
      </div>
      <div className="conversation" ref={log} role="log" aria-label={'Private conversation with ' + name}>
        {notes.length ? notes.map(n => <Exchange key={n.nonce} note={n} projects={() => go('Projects')}/>) :
          <div className="prompt">
            {design ? <PenTool size={26}/> : <MessageCircle size={26}/>}
            <h2>{design ? 'Describe a house for ' + name : 'Talk with ' + name}</h2>
            <p>{design ? 'Ask for a style, footprint or wood. Review the plan before choosing a crew.'
              : 'Talk without interrupting current work. Use Assign task on the agent profile for instructions.'}</p>
            <button disabled={disabled} onClick={() => set(prompt)}>{prompt}</button>
          </div>}
      </div>
      <form className="compose" onSubmit={event => void submit(event)}>
        <div className="row spread wrap">
          <Choices label="Message type" options={['talk','design'] as const} selected={purpose}
            choose={mode => open(name, mode)} disabled={sending}/>
          <small>{design ? 'Preview only · replaces the previous plan' : 'Keeps the current task running'}</small>
        </div>
        {m.data?.controller !== 'ready' ? <small>Waiting for the local controller.</small>
          : design && activeProject(m.data.project) ? <small>Finish the current build before requesting a new design.</small>
          : m.data.stopped ? <small>Resume agents to send messages.</small>
          : agent.state === 'stopped' && <small>Resume {name} in Agents to send a message.</small>}
        {error && <div role="alert" className="alert">{error}</div>}
        <div className="composer">
          <input aria-label={design ? 'Describe your design' : 'Private message'} value={input} maxLength={512} disabled={sending}
            onChange={e => set(e.currentTarget.value)} placeholder={design ? 'Describe a house…' : 'Message ' + name + '…'}/>
          <small>{input.length} / 512</small>
          <button className="primary" aria-label="Send message" type="submit" disabled={disabled || !input.trim()}><ArrowUp size={16}/></button>
        </div>
        <small className="row"><LockKeyhole size={12}/>Private to this installation. Controller memory may retain messages.</small>
      </form>
    </div>
  </section>;
}
