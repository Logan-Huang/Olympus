import { Blocks, MapPin, MessagesSquare } from 'lucide-react';
import { humanize, position } from './data';
import type { Monitor } from './monitor';
import { BaseProgress } from './BaseProgress';
import { ConstructionControl } from './ConstructionControl';
import { verifiedWork } from './construction';
import { projectRows } from './district';
import { StateTag } from './ui';
import './district.css';

type Props={monitor:Monitor; open?:()=>void; inspect?:(agent:string)=>void};
export function DistrictBoard({monitor,open,inspect}:Props) {
  const data=monitor.data;
  if(!data || (!data.projects?.length && !data.construction?.length)) return null;
  const rows=projectRows(data), active=rows.filter(row=>row.active);
  const visible=open?rows.filter(row=>row.active||'fingerprint' in row&&row.fingerprint).slice(0,3):rows;
  if(!visible.length) return null;
  return <section className={'district-board panel'+(open?' compact':'')} aria-label="Settlement projects">
    <div className="panel-title"><h2><Blocks size={16}/>Settlement projects</h2>
      <small>{active.length} open{rows.length>active.length?' · '+(rows.length-active.length)+' inactive':''}</small>
      {open&&<button className="more" onClick={open}>View projects</button>}</div>
    <div className="district-list">
      {visible.map(row=>{
        const percent=row.total?Math.min(100,100*row.completed/row.total):0;
        const site='fingerprint' in row?row:undefined;
        const tone=row.status==='complete'?'good':row.status==='blocked'||row.status==='stopped'||row.status==='paused'?'danger':'amber';
        const base=!open&&!!site?.sections?.length;
        return <article key={row.key} className={base?'base-site':undefined}>
          <div className="row spread"><h3 title={row.name}>{row.name}</h3><StateTag text={humanize(row.status)} tone={tone}/></div>
          <div className="row spread"><small>{humanize(row.kind)}</small>
            <small className="mono">{row.total?row.completed.toLocaleString()+' / '+row.total.toLocaleString():'Awaiting estimate'}</small></div>
          {!!row.total&&<span className="bar wide" role="progressbar" aria-label={row.name}
            aria-valuemax={row.total} aria-valuenow={row.completed}><i style={{width:percent+'%'}}/></span>}
          {site?.fingerprint&&<>
            <small>{verifiedWork(site).summary}</small>
            {open&&position(site)!=='—'&&<small className="mono">{position(site)}</small>}
            <ConstructionControl monitor={monitor} site={site}/>
            {base&&<BaseProgress monitor={monitor} site={site} inspect={inspect}/>}
          </>}
          {!open&&<>
            {row.detail&&<p>{row.detail}</p>}
            {position(row)!=='—'&&<small className="row mono"><MapPin size={13}/>{position(row)}
              {'direction' in row&&row.direction&&row.length?' · '+row.direction+' × '+row.length:''}</small>}
            <div className="row wrap">{site?.status==='stopped'||site?.status==='paused'?<small>Crew released</small>:row.workers.length?row.workers.map(name=>
              inspect&&data.agents.some(a=>a.alias===name)?
                <button key={name} className="more" onClick={()=>inspect(name)}>{name}</button>:<small key={name}>{name}</small>)
              :<small>No crew assigned</small>}</div>
          </>}
        </article>;
      })}
    </div>
  </section>;
}

export function DistrictGuide() {
  return <details className="district-guide">
    <summary><MessagesSquare size={15}/>Plan a district with Astra in game</summary>
    <p>With Astra enabled, stand at the site and type a request in Minecraft chat. For a bridge, stand on the bank and look across the gap.</p>
    <ul>
      <li>Plan a town here</li><li>Connect these two buildings</li><li>Build some town walls</li>
      <li>Build a bridge where I am</li><li>Add some detail to the house I'm standing at</li>
    </ul>
    <p>Check a job with <strong>town progress</strong> or cancel district work with <strong>stop town work</strong>.
      To lay out your own route, open <strong>Plan an area</strong>. You can assign separate phases to free builders while a house is underway.</p>
  </details>;
}
