import { useState } from 'react';
import { Info, MessagesSquare, Save, Tags } from 'lucide-react';
import type { Monitor } from './monitor';
import { matchModel, timeOf } from './data';
import type { Launch } from './runtime';
import { StateTag } from './ui';
import {
  categoryLabels, chatCategories, chatCounts, chatFilters, chatState, chip, filterChat, publicChat, reasonLabels,
  type ChatFilter,
} from './chatTriage';

const notice = 'Runs on the local Ollama model on this computer. It reads other players\u2019 public chat that no agent answered.';
const filterLabel = (filter: ChatFilter) => filter === 'all' ? 'All' : filter === 'pending' ? 'Pending'
  : filter === 'unclassified' ? 'Unclassified' : categoryLabels[filter];

/** Public chat that got no automatic response, with informational local categories. Nothing here acts. */
export function PublicChat({ monitor: m }: { monitor: Monitor }) {
  const [filter, choose] = useState<ChatFilter>('all');
  const chat = publicChat(m.host?.memory, m.memory);
  if (!chat) return null;
  const counts = chatCounts(chat.messages);
  const shown = filterChat(chat.messages, filter);
  const state = chatState(chat);
  return <section className="panel public-chat" aria-label="Unanswered public chat">
    <div className="panel-title wrap">
      <h2><MessagesSquare size={17}/>Unanswered public chat <span className="count">{chat.messages.length}</span></h2>
      <StateTag text={state} tone={chat.state === 'backoff' || chat.state === 'no_model' ? 'amber' : chat.enabled ? 'good' : ''}/>
    </div>
    <p className="chat-notice"><Info size={13}/>{notice} Categories are informational only and never start a job, command or build.</p>
    {!chat.enabled ? <p className="chat-notice">Chat categories are off. Turn them on in AI providers for the next launch.</p> : <>
      <div role="group" aria-label="Filter by category" className="choices chat-filters">
        {chatFilters.filter(option => option === 'all' || counts[option] > 0 || option === filter).map(option =>
          <button key={option} type="button" aria-pressed={option === filter} onClick={() => choose(option)}>
            {filterLabel(option)} <small>{counts[option]}</small></button>)}
      </div>
      {shown.length ? <ul className="chat-list">
        {shown.map(message => {
          const tag = chip(message);
          return <li key={message.id}>
            <div className="row spread wrap">
              <small><strong>{message.sender}</strong> · <time>{timeOf(message.sentAt)}</time> · {reasonLabels[message.reason]}</small>
              <span title={tag.title}><StateTag text={tag.text} tone={tag.tone}/></span>
            </div>
            <p>{message.text}</p>
            {message.label && <small className="chat-label"><Tags size={12}/>{message.label}</small>}
          </li>;
        })}
      </ul> : <p className="chat-notice">{chat.messages.length ? 'No messages in this category.'
        : 'Public chat that no agent answers appears here.'}</p>}
      {chat.skipped > 0 && <small className="chat-notice">{chat.skipped} {chat.skipped === 1 ? 'message was' : 'messages were'} skipped to keep the game and agents responsive.</small>}
    </>}
  </section>;
}

/** Owner switch for the next launch. Saved with the other launch settings while the server is stopped. */
export function ChatCategorySetting({ monitor: m, launch, tags }: { monitor: Monitor; launch: Launch; tags: string[] | null }) {
  const [enabled, toggle] = useState(launch.chatTriage ?? true);
  const [model, select] = useState(launch.triageModel ?? null);
  const [error, fail] = useState('');
  const editing = m.stopped;
  const disabled = !m.canConfigure || !editing;
  const changed = enabled !== (launch.chatTriage ?? true) || model !== (launch.triageModel ?? null);
  const valid = !model || model === launch.triageModel || !!matchModel(tags, model);
  async function save() {
    if (disabled || !changed || !valid) return;
    fail('');
    try { await m.configure({ ...launch, chatTriage: enabled, triageModel: model }); }
    catch (reason) { fail(reason instanceof Error ? reason.message : 'Could not save chat categories.'); }
  }
  return <section className="panel padded chat-setting">
    <div className="row spread wrap">
      <h2><Tags size={17}/>Chat categories</h2>
      <StateTag text={enabled ? 'On' : 'Off'} tone={enabled ? 'good' : ''}/>
    </div>
    <p>{notice} Only the message text is sent to the model. Results stay on this computer for up to 7 days or 500 messages.</p>
    <p>Categories ({chatCategories.map(category => categoryLabels[category]).join(', ')}) are informational only and never start a job, command or build.</p>
    <div className="row wrap">
      <label className="row"><input type="checkbox" checked={enabled} disabled={disabled} onChange={e => toggle(e.currentTarget.checked)}/>
        Categorize unanswered public chat</label>
      <select aria-label="Chat category model" disabled={disabled || !enabled} value={model ?? '#auto'}
        onChange={e => select(e.currentTarget.value === '#auto' ? null : e.currentTarget.value)}>
        <option value="#auto">Smallest assigned player model</option>
        {model && !tags?.includes(model) && <option value={model}>{model}</option>}
        {tags?.map(tag => <option key={tag} value={tag}>{tag}</option>)}
      </select>
      {editing && <button className="primary" disabled={disabled || !changed || !valid} onClick={() => void save()}>
        <Save size={14}/>Save for next launch</button>}
    </div>
    {!editing && <small>Stop the server to change this setting.</small>}
    {editing && !valid && <small role="alert">Check Ollama and choose an installed model.</small>}
    {error && <div role="alert" className="alert">{error}</div>}
  </section>;
}
