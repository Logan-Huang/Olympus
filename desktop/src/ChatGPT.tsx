import { useState } from 'react';
import { ExternalLink } from 'lucide-react';
import { AgentSlots, slotLabel } from './data';
import type { Monitor } from './monitor';
import { openDependency, planAccount, type Accounts, type AccountAction } from './runtime';
import { Modal, StateTag } from './ui';

export function UsageLink() {
  const [error,fail]=useState(false);
  return <button type="button" onClick={()=>void openDependency('usage').catch(()=>fail(true))}>
    {error ? 'chatgpt.com/settings/usage' : 'Manage usage'} <ExternalLink size={13}/></button>;
}

export function ChatGPT({monitor:m}:{monitor:Monitor}) {
  const [data,update]=useState<Accounts>();
  const [id,select]=useState('');
  const [model,pick]=useState('');
  const [slots,choose]=useState<string[]>([]);
  const [cap,limit]=useState(10);
  const [designOnly,restrict]=useState(false);
  const nameOf=(s:string)=>m.agents.find(a=>a.slot===s)?.alias ?? slotLabel(s);
  const astra='gpt-6.3-astra';
  function designers(on:boolean) {
    restrict(on);
    pick(on?astra:data?.models[0]??'');
    choose(on?[...AgentSlots.options]:[]);
    limit(on?100:10);
  }
  const [busy,working]=useState('');
  const [error,fail]=useState('');
  const [dialog,show]=useState<'welcome'|'consent'|'logout'|null>(null);
  const active=m.host?.plan;
  const account=data?.accounts.find(a=>a.id===id);
  const remaining=m.memory?.providers?.chatgpt_1?.requestsRemaining;
  const event=m.host?.logs.findLast(line=>/ChatGPT/.test(line));
  const disabled=!!busy||m.busy||!!m.fault;
  async function run(action:AccountAction) {
    if(disabled) return;
    working(action.type);
    fail('');
    try {
      const next=await planAccount(action);
      update(next);
      select(next.selected ?? next.accounts.find(a=>a.id===id)?.id ?? next.accounts[0]?.id ?? '');
      if(action.type==='models'&&m.host?.requireAstra&&next.models.includes(astra)) designers(true);
      else {
        restrict(false); choose([]); limit(10); pick(next.models[0]??'');
        if(action.type==='models'&&m.host?.requireAstra) fail('GPT-6.3 Astra is unavailable. Agent designs are paused.');
      }
      show(next.welcome?'welcome':null);
      if(next.revoked===false) fail('Signed out locally. Remote revocation was unconfirmed. Disconnect Olympus in ChatGPT settings.');
      if(action.type==='models'&&!next.models.length) fail('No eligible models. Review workspace access and usage settings.');
    } catch(e) {
      show(null);
      fail(typeof e==='string'?e:'Could not complete this request. Check the local account and try again.');
    } finally {working('');}
  }
  async function start() {
    if(disabled||!m.canStart||!account?.connected||!slots.length||!model) return;
    show(null);
    fail('');
    try { await m.startWithPlan({id,model,slots,cap,consent:true,designOnly}); }
    catch(e) { fail(e instanceof Error?e.message:'Plan launch failed. Check account access.'); }
  }
  return <section className="panel padded stack">
    <div className="row spread wrap">
      <h2>ChatGPT <StateTag text={active?'Plan active':account?.connected?'Connected':'Optional'} tone={active?'good':''}/></h2>
      <div className="row wrap"><UsageLink/>
        {!active && <button disabled={disabled} style={{background:'#fff',color:'#111',borderRadius:24,padding:'10px 18px'}}
          onClick={()=>void run({type:'login'})}>Continue with ChatGPT</button>}
      </div>
    </div>
    {active ? <>
      <p>{active.designOnly?'Designs only · ':''}{active.model} · {active.slots.map(nameOf).join(', ')} · {remaining ?? active.cap} {remaining==null?'request cap':'requests left'} this launch.
        Stop the server to disconnect or change accounts.</p>
      {event&&<p role="status">{event}</p>}
    </> : <>
      <p>Sign in through your browser. Connecting alone uses no credits. Starting with ChatGPT can use shared plan usage or credits.
        Regular server starts stay local.</p>
      <div className="row wrap">
        <button disabled={disabled} onClick={()=>void run({type:'accounts'})}>Saved accounts</button>
        {!!data?.accounts.length && <select aria-label="ChatGPT account" disabled={disabled} value={id}
          onChange={e=>{select(e.target.value);pick('');choose([]);fail('');}}>
          {data.accounts.map((a,i)=><option key={a.id} value={a.id}>{i+1}. {a.email} · {a.connected?'Connected':'Signed out'}</option>)}
        </select>}
        {account && (account.connected ? <>
          <button disabled={disabled} onClick={()=>void run({type:'models',id})}>Load models</button>
          <button disabled={disabled} onClick={()=>show('logout')}>Sign out</button>
        </> : <button disabled={disabled} onClick={()=>void run({type:'login',id})}>Reconnect</button>)}
        {data && !data.accounts.length && <small>No saved accounts.</small>}
      </div>
      {busy && <small role="status">{busy==='login'?'Finish signing in through your browser. This expires in three minutes.':'Checking account…'}</small>}
      {m.host?.requireAstra && <small>All agent designs require GPT-6.3 Astra. A local launch pauses new design requests.</small>}
      {model && account?.connected && (!m.host?.requireAstra || designOnly) && <>
        {data?.models.includes(astra) && <label className="row">
          <input type="checkbox" checked={designOnly} disabled={!!m.host?.requireAstra} onChange={e=>designers(e.target.checked)}/>
          Use GPT-6.3 Astra for designs only · All {AgentSlots.options.length} agents · Talk stays local
        </label>}
        <div className="row wrap">
          <label>Model <select disabled={designOnly} value={model} onChange={e=>pick(e.target.value)}>{data?.models.map(s=><option key={s}>{s}</option>)}</select></label>
          <label>Requests this launch <input type="number" min="1" max="100" value={Number.isNaN(cap)?'':cap} onChange={e=>limit(e.target.valueAsNumber)}/></label>
        </div>
        <div className="row wrap">{AgentSlots.options.map(s=><label key={s} className="row">
          <input type="checkbox" disabled={designOnly} checked={slots.includes(s)} onChange={e=>choose(e.target.checked?[...slots,s]:slots.filter(v=>v!==s))}/>{nameOf(s)}
        </label>)}</div>
        <div className="row wrap">
          <button className="primary" disabled={disabled||!m.canStart||!slots.length||!Number.isInteger(cap)||cap<1||cap>100}
            onClick={()=>show('consent')}>Review plan launch</button>
          {!m.canStart && <small>Stop the server before starting a plan session.</small>}
        </div>
      </>}
    </>}
    {error && <div className="alert" role="alert">{error}</div>}
    {dialog && <Modal title={dialog==='welcome'?'ChatGPT connected':dialog==='logout'?'Sign out of ChatGPT?':'Use your ChatGPT plan?'}
      close={()=>show(null)} busy={!!busy}>
      <div className="padded stack">
        {dialog==='welcome'?<><p>Your ChatGPT plan is connected. Eligible requests share your plan usage or credits.
          You choose whether to use it each time you start Olympus.</p>
          <div className="row"><UsageLink/><button className="primary" disabled={disabled} onClick={()=>void run({type:'welcome'})}>Got it</button></div></>
        : dialog==='logout'?<><p>Revoke access for {account?.email} and clear the saved tokens on this computer?</p>
          <button disabled={disabled} onClick={()=>void run({type:'logout',id})}>Sign out</button></>
        : <><p>{account?.email} · {model} · {slots.map(nameOf).join(', ')}</p>
          {designOnly ? <p>Design previews send the brief and agent alias to OpenAI. Attached Studio plots include a relative map of explored ground. A new house can use one more request to review its site, including automatic settlement work. The review sends relative ground heights, foundation options, house details and material counts. Chat and absolute coordinates stay local. Without Astra, crews use the surveyed default and new previews pause.</p>
            : <p>For Talk and Design in Messages, Olympus sends your instruction and the agent’s alias to OpenAI. Talk also includes team aliases and current tasks.
            Minecraft player chat and independent work stay local.</p>}
          <p>Up to {cap} requests across these agents for this launch. This may consume shared plan usage or credits. The cap does not limit cost.</p>
          <div className="row wrap"><UsageLink/><button className="primary" disabled={disabled||!m.canStart} onClick={()=>void start()}>Authorize and start with ChatGPT</button></div></>}
      </div>
    </Modal>}
  </section>;
}
