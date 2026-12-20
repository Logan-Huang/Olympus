import { Blocks, MapPin, MessagesSquare } from 'lucide-react';
import { humanize, position, type Snapshot } from './data';
import { projectRows } from './district';
import { StateTag } from './ui';
import './district.css';

type Props={data:Snapshot|null; open?:()=>void; inspect?:(agent:string)=>void};
export function DistrictBoard({data,open,inspect}:Props) {
  if(!data?.projects?.length) return null;
  const rows=projectRows(data), active=rows.filter(row=>row.active);
  const visible=open?active.slice(0,3):rows;
  if(!visible.length) return null;
  return <section className={'district-board panel'+(open?' compact':'')} aria-label="Settlement projects">
    <div className="panel-title"><h2><Blocks size={16}/>Settlement projects</h2>
      <small>{active.length} open{rows.length>active.length?' · '+(rows.length-active.length)+' closed':''}</small>
      {open&&<button className="more" onClick={open}>View projects</button>}</div>
    <div className="district-list">
      {visible.map(row=>{
        const percent=row.total?Math.min(100,100*row.completed/row.total):0;
        const tone=row.status==='complete'?'good':row.status==='blocked'||row.status==='stopped'?'danger':'amber';
        return <article key={row.key}>
          <div className="row spread"><h3 title={row.name}>{row.name}</h3><StateTag text={humanize(row.status)} tone={tone}/></div>
          <div className="row spread"><small>{humanize(row.kind)}</small>
            <small className="mono">{row.total?row.completed+' / '+row.total:'Awaiting estimate'}</small></div>
          {!!row.total&&<span className="bar wide" role="progressbar" aria-label={row.name}
            aria-valuemax={row.total} aria-valuenow={row.completed}><i style={{width:percent+'%'}}/></span>}
          {!open&&<>
            {row.detail&&<p>{row.detail}</p>}
            {position(row)!=='—'&&<small className="row mono"><MapPin size={13}/>{position(row)}
              {'direction' in row&&row.direction&&row.length?' · '+row.direction+' × '+row.length:''}</small>}
            <div className="row wrap">{row.workers.length?row.workers.map(name=>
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
