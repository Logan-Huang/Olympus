import { useEffect, useState } from 'react';
import { Hammer, Square } from 'lucide-react';
import { constructionOrder, type Site } from './construction';
import type { Monitor } from './monitor';

export function ConstructionControl({monitor:m,site}:{monitor:Monitor;site:Site}) {
  const order=constructionOrder(site);
  const [pending,wait]=useState(false);
  const [error,fail]=useState('');
  useEffect(()=>{
    wait(false);fail('');
  },[site.fingerprint,site.x,site.y,site.z,order?.action]);
  useEffect(()=>{
    if(!pending) return;
    const id=window.setTimeout(()=>{
      wait(false);
      fail('No change reported yet. Check server activity before retrying.');
    },12_000);
    return ()=>window.clearTimeout(id);
  },[pending]);
  if(!order || !m.managed || m.file) return null;
  const stop=order.action==='stop';
  const label=stop?'Stop construction':site.completed?'Resume construction':'Start construction';
  const reason=stop?'':m.data?.stopped?'Resume the agents first.'
    :m.agents.filter(a=>a.online && a.state!=='stopped').length<3?'Bring three builders online.':'';
  return <div className="row wrap">
    <button className={stop?'danger-btn':'primary'} disabled={!m.canSend||!!reason||pending}
      title={stop?'Keep the build in place and release the crew':'Assign online workers to this exact site'}
      aria-label={label+' · '+site.name+' · '+[order.x,order.y,order.z].join(', ')}
      onClick={()=>{
        fail('');wait(true);
        void m.perform(order).catch(reason=>{
          wait(false);
          fail(reason instanceof Error?reason.message:'Could not contact the server.');
        });
      }}>
      {stop?<Square size={13}/>:<Hammer size={15}/>}
      {pending?(stop?'Stopping…':'Starting…'):label}
    </button>
    {error?<small role="alert" className="danger">{error}</small>:reason&&<small>{reason}</small>}
  </div>;
}
