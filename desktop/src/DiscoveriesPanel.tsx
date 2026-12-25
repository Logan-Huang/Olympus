import { useMemo, useState, type ReactNode } from 'react';
import { Check, Compass, Footprints, Lock, Search, Sparkles } from 'lucide-react';
import { dateTime, humanize } from './data';
import { discoveryPage, eraGroups, findText, type Milestone } from './discoveries';
import { materialRows, stateNames } from './materials';
import type { Monitor } from './monitor';
import { Swatch } from './Swatch';
import { Empty } from './ui';
import './materials.css';
import './discoveries.css';

type Show='all'|'found'|'open';
const words=(m:Milestone)=>[m.name,m.milestone,m.clue??'',m.find?.by??'',...m.items.map(i=>i.replaceAll('_',' '))];

function Preview({milestone:m,most=8}:{milestone:Milestone;most?:number}) {
  return <span className="find-blocks" aria-hidden="true">{m.items.slice(0,most).map(item=><Swatch key={item} item={item} size={16}/>)}
    {m.items.length>most&&<small>+{m.items.length-most}</small>}</span>;
}

function Card({milestone:m,data}:{milestone:Milestone;data:Monitor['data']}) {
  const [open,show]=useState(false);
  const rows=useMemo(()=>open?materialRows(m.items.map(item=>[item,0] as const),data).sort((a,b)=>a.item.localeCompare(b.item)):[],[open,m.items,data]);
  const Icon=m.state==='found'?Check:m.state==='clue'?Footprints:Lock;
  return <li className={'find '+m.state}>
    <details onToggle={e=>show(e.currentTarget.open)}>
      <summary>
        <span className="find-icon"><Icon size={15} role="img" aria-label={m.state==='found'?'Found':m.state==='clue'?'First clue':'Not found'}/></span>
        <span className="find-name"><strong>{m.name}</strong>
          <small>{m.state==='found'?findText(m):m.clue??m.milestone}</small></span>
        <span className="find-side">{m.find?.day!=null&&<small className="mono" title={m.find.at?dateTime(m.find.at):undefined}>Day {m.find.day+1}</small>}
          <Preview milestone={m} most={4}/></span>
      </summary>
      {open&&<div className="find-open">
        {m.state!=='found'&&<p>{m.milestone} to unlock {m.items.length===1?'this block':'these '+m.items.length+' blocks'} for Astra.</p>}
        <ul>{rows.map(row=><li key={row.item} title={row.reason||undefined}><Swatch item={row.item}/><span>{humanize(row.item)}</span>
          {m.state==='found'&&row.state!=='unknown'&&<small className={row.state==='in_stock'?'good':row.state==='obtainable'?'amber':''}>
            {row.state==='in_stock'?row.stock.toLocaleString()+' in stock':stateNames[row.state]}</small>}</li>)}</ul>
      </div>}
    </details>
  </li>;
}

/** What the civilization has found so far, by whom, and what comes next. */
export function Discoveries({monitor:m,studio}:{monitor:Monitor;studio:()=>void}) {
  const page=useMemo(()=>discoveryPage(m.data),[m.data]);
  const [text,search]=useState('');
  const [filter,choose]=useState<Show>('all');
  const query=text.trim().toLowerCase().replaceAll('_',' ');
  const visible=page.milestones.filter(row=>(filter==='all'||(filter==='found')===(row.state==='found'))
    &&(!query||words(row).some(w=>w.toLowerCase().includes(query))));
  if(page.missing) return <section className="panel blank"><Empty icon={Compass} title="No discoveries to show yet">
    {page.missing==='stopped'?'Start the server to see what your residents have found and what comes next.'
      :'This world was reported by an older server that keeps no shared discoveries. Update and restart the server. What the residents already know is taken over.'}
  </Empty></section>;
  const share=Math.floor(100*page.found/page.total);
  const facts:[string,string,string][]=[
    ['Milestones',String(page.found),'of '+page.total],
    ['Blocks for new designs',page.blocks.toLocaleString(),'of '+page.allBlocks.toLocaleString()],
    ['Latest find',page.recent[0]?.name??'None yet',page.recent[0]?findText(page.recent[0]):'since the first day'],
  ];
  const chips:[Show,ReactNode][]=[['all','All'],['found','Found'],['open','Still to find']];
  return <>
    <div className="metrics finds">{facts.map(([label,value,unit])=><div key={label}><div className="row">{label}</div>
      <strong>{value}</strong><small title={unit}>{unit}</small></div>)}</div>
    <span className="bar wide finds-bar" role="progressbar" aria-label="Milestones found" aria-valuenow={page.found} aria-valuemax={page.total}><i style={{width:share+'%'}}/></span>
    {!!page.next.length&&<section className="panel padded" aria-label="What comes next">
      <h2><Footprints size={16}/>What comes next</h2>
      <ul className="next-finds">{page.next.slice(0,4).map(row=><li key={row.id}>
        <small>{row.state==='clue'?'On the trail':row.milestone}</small><strong>{row.name}</strong>
        {row.clue&&<p>{row.clue}</p>}
        <div className="row"><Preview milestone={row} most={6}/></div><small>Unlocks {row.items.length} {row.items.length===1?'block':'blocks'}</small></li>)}</ul>
    </section>}
    <section className="panel padded finds-list" aria-label="Milestones">
      <div className="row spread wrap"><h2><Sparkles size={16}/>Milestones</h2>
        <button className="more" onClick={studio}>Design with what you know</button></div>
      <div className="material-tools"><label className="search"><Search size={15}/><input type="search" value={text} aria-label="Find a milestone, block or resident"
        placeholder="Find a milestone, block or resident" onChange={e=>search(e.target.value)}/></label>
        <div className="chips" role="group" aria-label="Show milestones">{chips.map(([key,label])=>
          <button key={key} aria-pressed={filter===key} onClick={()=>choose(key)}>{label}</button>)}</div></div>
      {eraGroups(visible).filter(era=>era.rows.length).map(era=>{
        const all=page.milestones.filter(row=>row.era===era.era);
        return <div key={era.era}><h3>{era.name}<small>{all.filter(row=>row.state==='found').length} of {all.length} found</small></h3>
          <ul className="finds-grid">{era.rows.map(row=><Card key={row.id} milestone={row} data={m.data}/>)}</ul></div>;
      })}
      {!visible.length&&<p>No matching milestones.</p>}
    </section>
  </>;
}
