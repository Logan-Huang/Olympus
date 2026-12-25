import { Goal } from './Goal';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { ArrowUp, Box, LockKeyhole, MessageCircle, PenTool, UsersRound } from 'lucide-react';
import type { Monitor, Page } from './monitor';
import { activityLabel, activeProject, humanize, timeOf } from './data';
import {constructionCrew} from './district';
import { pending, studioExchange, type Note, type Purpose } from './inboxData';
import { Choices } from './Profiles';
import { Empty, Mark, StateTag } from './ui';
import { UsageLink } from './ChatGPT';
import { jobRequest } from './jobRequest';
import { houseContinuation, houseProgress } from './houseContinuation';
import type { Ask } from './Controls';

export type StartChat = (who: string, purpose: Purpose) => void;

function Exchange({ note, go }: { note: Note; go: (page: Page) => void }) {
  const response = note.reply;
  const success = response?.status === 'succeeded';
  const studio = studioExchange(note);
  return <div className="exchange">
    <div className="sent">
      <small>{studio ? 'Design studio · '+studio.size : note.purpose === 'design' ? 'Design request' : 'You'} · <time>{timeOf(note.sentAt)}</time></small>
      <p>{studio?.brief ?? note.text}</p>
    </div>
    <div className="received">
      <small>{studio ? 'Astra via '+note.alias : note.alias}{response && !pending(note) && !note.unconfirmed &&
        (studio ? <> · {(response.elapsedMs/1000).toFixed(1)} s</> :
          <> · {humanize(response.source)} · {response.elapsedMs.toLocaleString()} ms</>)}</small>
      {note.unconfirmed ? <p>Reply unconfirmed. Check the server before trying again.</p>
        : !response || pending(note) ? <p className="waiting">Waiting for {studio ? 'Astra' : note.alias}…</p>
        : studio ? <><p className={success ? '' : 'failed'}>{studio.drawn ? 'Astra returned a design for Studio.' : response.text || humanize(response.status)}</p>
          <button onClick={()=>go('Design studio')}><PenTool size={14}/>Open Design studio</button></>
        : <><p className={success ? '' : 'failed'}>{response.text || humanize(response.status)}</p>
          {success && note.purpose === 'design' &&
            <button onClick={()=>go('Projects')}><Box size={14}/>See current plan</button>}</>}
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
  const contacts = [...online,...m.agents.filter(a=>!a.online && m.inbox.notes.some(n=>n.slot===a.slot))];
  const agent = contacts.find(a => a.alias === who) ?? contacts[0];
  const name = agent?.alias ?? '';
  const field = (m.data?.worldId??'') + '/' + agent?.slot + '/' + purpose;
  const input = draft[field] ?? '';
  const notes = m.inbox.notes.filter(n => n.slot === agent?.slot);
  const waiting = notes.some(pending);
  const design = purpose === 'design';
  const job = design ? undefined : jobRequest(input);
  const plan = m.data?.project;
  const finish = job?.type === 'continueGallery';
  const continuation = finish ? houseContinuation(plan, m.agents, m.canSend, !!m.data?.stopped) : undefined;
  const status = finish && plan && !plan.status.startsWith('preview') && plan.total > 0
    ? houseProgress(plan) + '. ' : '';
  const disabled = !m.inbox.ready || !agent?.online || sending || waiting || !m.canSend || !m.data?.worldId || m.data.controller !== 'ready'
    || m.data.stopped || agent?.state === 'stopped';
  const set = (value: string) => write(prev => ({ ...prev, [field]: value }));
  useEffect(() => {
    if (log.current) log.current.scrollTop = log.current.scrollHeight;
  }, [name, notes.length, waiting]);
  function open(alias: string, mode: Purpose) { fail(''); select(alias, mode); }
  const preview = m.data?.project?.status === 'preview ready';
  function build(type:'base'|'build') {
    const plan = m.data?.project;
    const workers = constructionCrew(m.data,online,m.studioArea?.near,name);
    if (type === 'build' && !preview) return fail('Request a design first. Only a ready preview can be built.');
    if (type==='build' && (plan?.custom || plan?.schematic)) {
      const team=workers.slice(0,3);
      if (team.length<3) return fail('Bring at least three builders online.');
      return ask({type:'hallCrew',agents:team});
    }
    if (workers.length < 3) return fail('This plan needs three workers to start. Other residents can join as work opens up.');
    ask({type,leader:workers[0]!,left:workers[1]!,right:workers[2]!});
  }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled || !input.trim()) return;
    fail('');
    if (continuation?.action) {
      ask(continuation.action);
      set('');
      return;
    }
    if (job?.type === 'work') {
      ask({type: 'assignment', agent: name, job: job.job});
      set('');
      return;
    }
    if (job?.type === 'gather') {
      ask({type:'assignment',agent:name,logs:job.count});
      set('');
      return;
    }
    if (job?.type === 'build' || job?.type === 'base') { build(job.type); return; }
    send(true);
    try {
      await m.inbox.post(agent!.slot,name, job?.type === 'design' ? 'design' : purpose, input);
      set('');
    } catch (reason) {
      fail(reason instanceof Error ? reason.message : typeof reason === 'string' ? reason : 'Could not deliver the message.');
    } finally {
      send(false);
    }
  }
  if (!agent || !m.managed && !notes.length) return <section className="panel blank">
    <Empty icon={MessageCircle} title={m.managed ? 'No agents online' : 'Conversations need a local server'}>
      {m.managed ? 'Bring an agent online to talk or ask for a house design.' :
        'Private messages are available only while this app manages the server. They stay out of imported snapshots.'}
      {m.canSend && !m.data?.stopped && <div><button onClick={() => ask({ type: 'join', agents: [] })}>
        <UsersRound size={15}/>Bring agents online</button></div>}
    </Empty>
  </section>;
  const stats = agent.id ? m.memory?.agents[agent.id]?.inference : null;
  const lastWork = m.data?.events.findLast(e=>e.agent===name && ['succeeded','failed','cancelled'].includes(e.status));
  const isDesign = design || job?.type === 'design';
  const usesPlan = m.host?.plan?.slots.includes(agent.slot) && (!m.host.plan.designOnly || isDesign);
  const prompt = design ? 'Design an 11 by 7 Nordic house in birch with covered porches.' : 'How are you doing?';
  return <section className="panel messages">
    <div className="contacts">
      <h3>{online.length ? 'Online' : 'Saved'} <small>{online.length || contacts.length}</small></h3>
      {contacts.map(a => {
        const last = m.inbox.notes.findLast(n => n.slot === a.slot);
        return <button key={a.slot} aria-pressed={a.slot === agent.slot} onClick={() => open(a.alias, purpose)}>
          <Mark slot={a.slot}/>
          <div><strong>{a.alias}</strong><small>{last && pending(last) ? 'Waiting for reply' : a.online ? activityLabel(a) : 'Saved · offline'}</small></div>
        </button>;
      })}
    </div>
    <div className="thread">
      <div>
      <div className="panel-title">
        <h2><Mark slot={agent.slot}/>{name} <small>{agent.online ? humanize(agent.mode ?? 'manual') + ' · ' + activityLabel(agent) : 'Saved · offline'}</small></h2>
        {isDesign && m.host?.requireAstra ? <small>{usesPlan ? 'GPT-6.3 Astra · Design' : 'Design paused · Launch with Astra'}</small> : stats && <div className="row"><small title={stats.model ?? ''}>{stats.model ?? 'Direct instructions'}</small>
          <StateTag text={humanize(stats.health)} tone={stats.health === 'ready' ? 'good' : ''}/></div>}
      </div>
      {agent.online && agent.goal && <Goal key={agent.slot} compact goal={agent.goal}/>}
      </div>
      <div className="conversation" ref={log} role="log" aria-label={'Private conversation with ' + name}>
        {notes.length ? notes.map(n => <Exchange key={n.nonce} note={n} go={go}/>) :
          <div className="prompt">
            {design ? <PenTool size={26}/> : <MessageCircle size={26}/>}
            <h2>{design ? 'Describe a house for ' + name : 'Talk with ' + name}</h2>
            <p>{design ? 'Ask for a style, footprint or wood. Review the plan before choosing a crew.'
              : 'Try “gather 8 logs” to review a job or “build a giant house” to request a plan.'}</p>
            <button disabled={disabled} onClick={() => set(prompt)}>{prompt}</button>
          </div>}
      </div>
      {!agent.online ? <div className="compose"><small>Saved on this computer. Bring {name} online to continue.</small></div> : <form className="compose" onSubmit={event => void submit(event)}>
        {m.inbox.warning && <small role="alert">{m.inbox.warning}</small>}
        <div className="row spread wrap">
          <Choices label="Message type" options={['talk','design'] as const} selected={purpose}
            choose={mode => open(name, mode)} disabled={sending}/>
          <div className="row wrap">
            {agent.mode==='manual' && <button type="button" disabled={!m.canSend}
              onClick={()=>ask({type:'mode',agent:name,mode:'civilization'})}>Enable civilization</button>}
            <button type="button" disabled={!m.canSend} onClick={()=>ask({type:'assignment',agent:name})}>Assign task</button>
            {preview && <button type="button" className="primary" disabled={!m.canSend} onClick={()=>build('build')}>Build preview</button>}
          </div>
        </div>
        <small role="status">{isDesign ? 'Makes a preview. Choose Build preview to start construction.'
          : continuation?.action ? status + 'Review the saved house and confirm before construction resumes.'
          : finish ? status + (continuation?.detail ?? (activeProject(plan) ? 'Work is underway.' : 'No continuation is available.')) + ' Send to ask for an update.'
          : job?.type === 'work' ? 'Review this survival task before starting it.'
          : job?.type === 'gather' ? 'Review a log gathering job before sending.' :
          'Chat alone keeps the current task. Use Assign task to send a job.'}</small>
        {lastWork && agent.state==='idle' && <small role="status">Last job · {timeOf(lastWork.timestamp)} · {humanize(lastWork.status)} · {lastWork.detail}</small>}
        {m.data?.controller !== 'ready' ? <small>Waiting for the local controller.</small>
          : m.data.stopped ? <small>Resume agents to send messages.</small>
          : agent.state === 'stopped' && <small>Resume {name} in Agents to send a message.</small>}
        {error && <div role="alert" className="alert">{error}</div>}
        <div className="composer">
          <input aria-label={design ? 'Describe your design' : 'Private message'} value={input} maxLength={512} disabled={sending}
            onChange={e => set(e.currentTarget.value)} placeholder={design ? 'Describe a house…' : 'Message ' + name + '…'}/>
          <small>{input.length} / 512</small>
          <button className="primary" aria-label={continuation?.action ? 'Review house continuation' : 'Send message'} type="submit" disabled={disabled || !input.trim()}><ArrowUp size={16}/></button>
        </div>
        <small className="row">{continuation?.action ? <><LockKeyhole size={12}/>Opens a local review. No message is sent.</>
          : usesPlan ? <>ChatGPT plan · {isDesign ? 'Brief and alias' : 'Messages and team context'} go to OpenAI. <UsageLink/></>
          : <><LockKeyhole size={12}/>Saved on this computer for this world and agent.</>}</small>
      </form>}
    </div>
  </section>;
}
