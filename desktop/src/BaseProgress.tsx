import { useEffect, useMemo, useState } from 'react';
import { ArrowUpToLine, Hammer, Pause } from 'lucide-react';
import { humanize, type SiteSection } from './data';
import { sectionOrder, sectionTone, type Site } from './construction';
import { MaterialTable } from './MaterialTable';
import { siteRows } from './materials';
import type { Monitor } from './monitor';
import { StateTag } from './ui';
import { phaseNames } from './studio/phases';
import './studio/phases.css';
import './baseProgress.css';

const percent=({completed,total}:{completed:number;total:number})=>total?Math.floor(100*completed/total):0;

/** The base from above, north up. Each section fills with its share of verified blocks. */
function Footprint({sections,selected,select}:{sections:readonly SiteSection[];selected:number|undefined;select:(index:number)=>void}) {
  const west=Math.min(...sections.map(s=>s.x)),north=Math.min(...sections.map(s=>s.z));
  const width=Math.max(...sections.map(s=>s.x+s.width))-west,depth=Math.max(...sections.map(s=>s.z+s.depth))-north;
  const line=Math.max(width,depth)/180;
  return <svg className="base-foot" viewBox={[-line,-line,width+2*line,depth+2*line].join(' ')} role="group" aria-label={'Footprint, '+width+' by '+depth+' blocks, north up'}>
    {sections.map(s=>{
      const share=s.total?s.completed/s.total:0;
      return <g key={s.index} className={'phase-'+s.phase+' '+s.status} aria-hidden="true" onClick={()=>select(s.index)}>
        <title>{s.name+' · '+humanize(s.status)+' · '+percent(s)+'%'}</title>
        <rect x={s.x-west} y={s.z-north} width={s.width} height={s.depth} className="base-rest"/>
        <rect x={s.x-west} y={s.z-north+s.depth*(1-share)} width={s.width} height={s.depth*share} className="base-done"/>
        <rect x={s.x-west} y={s.z-north} width={s.width} height={s.depth} className="base-line" strokeWidth={selected===s.index?3*line:line}/>
      </g>;
    })}
  </svg>;
}

function Orders({monitor:m,site,section}:{monitor:Monitor;site:Site;section:SiteSection}) {
  const [sent,wait]=useState(false),[error,fail]=useState('');
  useEffect(()=>{wait(false);fail('');},[section.status,site.status]);
  useEffect(()=>{
    if(!sent) return;
    const id=window.setTimeout(()=>{wait(false);fail('No change reported yet. Check server activity before retrying.');},12_000);
    return ()=>window.clearTimeout(id);
  },[sent]);
  if(!m.managed||m.file||section.status==='complete') return null;
  const give=(action:'start'|'stop'|'first')=>{
    const order=sectionOrder(site,section,action);
    if(!order) return;
    fail('');wait(true);
    void m.perform(order).catch(reason=>{wait(false);fail(reason instanceof Error?reason.message:'Could not contact the server.');});
  };
  const held=section.status==='paused',disabled=!m.canSend||sent;
  return <div className="row wrap">
    {held?<button disabled={disabled||!!m.data?.stopped} onClick={()=>give('start')}><Hammer size={13}/>Build this section</button>
      :<button disabled={disabled} onClick={()=>give('stop')}><Pause size={13}/>Pause this section</button>}
    {!held&&section.status!=='building'&&<button disabled={disabled||!!m.data?.stopped} onClick={()=>give('first')}><ArrowUpToLine size={13}/>Build next</button>}
    {error&&<small role="alert" className="danger">{error}</small>}
  </div>;
}

/** Every section of a megabase under construction: where it lies, how far it is, who is on it and what holds it up. */
export function BaseProgress({monitor,site,inspect}:{monitor:Monitor;site:Site;inspect?:((agent:string)=>void)|undefined}) {
  const [open,select]=useState<number>();
  const sections=site.sections??[];
  const bill=useMemo(()=>site.materials&&siteRows(site.materials,monitor.data),[site.materials,monitor.data]);
  const missing=bill?.reduce((n,row)=>n+row.left,0);
  if(!sections.length) return null;
  const done=sections.filter(s=>s.status==='complete').length;
  const flip=(index:number)=>select(open===index?undefined:index);
  return <div className="base-progress"><div className="base-parts">
    <div className="base-now"><Footprint sections={sections} selected={open} select={flip}/>
      <div>{site.phase!=null&&<strong>Phase {site.phase} · {phaseNames[site.phase-1]}</strong>}
        <small>{done} of {sections.length} sections complete</small></div></div>
    <ol>{sections.map(s=>{
      const share=percent(s),panel='site-part-'+site.fingerprint+'-'+s.index;
      return <li key={s.index} className={open===s.index?'open':''}>
        <button className="base-row" aria-expanded={open===s.index} aria-controls={panel} onClick={()=>flip(s.index)}>
          <i className={'phase-'+s.phase} title={'Phase '+s.phase+' · '+phaseNames[s.phase-1]}>{s.phase}</i>
          <span>{s.name}<small>{s.detail||humanize(s.kind)}</small>
            <span className="bar wide" role="progressbar" aria-label={s.name} aria-valuenow={s.completed} aria-valuemax={s.total}><i style={{width:share+'%'}}/></span></span>
          <span className="base-share"><StateTag text={humanize(s.status)} tone={sectionTone(s.status)}/><small className="mono">{share}%</small></span>
        </button>
        {open===s.index&&<div id={panel} className="base-part">
          <small className="mono">{s.completed.toLocaleString()} / {s.total.toLocaleString()} blocks · {[s.x,s.y,s.z].filter(v=>v!=null).join(', ')} · {s.width} × {s.depth}</small>
          <div className="row wrap">{s.workers?.length?s.workers.map(name=>inspect
            ?<button key={name} className="more" onClick={()=>inspect(name)}>{name}</button>:<small key={name}>{name}</small>):<small>No crew right now</small>}</div>
          <Orders monitor={monitor} site={site} section={s}/>
        </div>}
      </li>;
    })}</ol></div>
    {!!bill?.length&&<details className="base-bill">
      <summary>Shared materials · {missing?missing.toLocaleString()+' items still to get':'everything in stock'}</summary>
      <MaterialTable rows={bill}/></details>}
  </div>;
}
