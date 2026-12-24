import { useMemo, useState, type Dispatch, type SetStateAction } from 'react';
import { ArrowRight, Bot, Castle, ChevronRight, Download, Hammer, Layers, LoaderCircle, OctagonX, Play, RotateCcw, Sparkles, Square } from 'lucide-react';
import { areaKey, readAreas, widthOf, depthOf } from '../areas';
import { UsageLink } from '../ChatGPT';
import { humanize, worldScope } from '../data';
import { areaCenter, sizeText } from '../houseSize';
import { MaterialTable } from '../MaterialTable';
import { materialRows, planBill } from '../materials';
import type { Monitor, Page } from '../monitor';
import { designTitle } from '../studioHandoff';
import { Empty, Modal, StateTag } from '../ui';
import { surroundings } from './architect';
import { aboveGround, doorways, enclosed, BaseSize, mergeBase, noteLimit, ordered, parseBaseSize, planKey, reviewSection, sectionTitle, stateOf,
  swapBack, takeBack, tally, withNote, type BaseBook, type Design, type MasterPlan, type PlanSection } from './base';
import type { Notice } from './desk';
import { BaseMap } from './BaseMap';
import { description } from './brief';
import { DrawingNotes } from './DrawingNotes';
import { Examples } from './Examples';
import { countBlocks } from './grid';
import { requestLimits } from './receipt';
import { blueprintName, exportSchematic, schematicBytes } from './schematic';
import { StudioScene } from './StudioScene';
import { costText, type Desk } from './useDesk';
import { phaseNames } from './phases';
import './studio.css';
import './phases.css';
import './base.css';

type Props={monitor:Monitor;book:BaseBook;edit:Dispatch<SetStateAction<BaseBook>>;desk:Desk;go:(page:Page)=>void;halt?:(()=>void)|undefined;
  areas:()=>void;build:(file:string)=>void;pick:(style:string)=>void;slot:string;choose:(slot:string)=>void;warning:string};
const tones={open:'',drawing:'amber',drawn:'good',failed:'danger'} as const;
const names={open:'Not drawn',drawing:'Drawing…',drawn:'Drawn',failed:'Try again'} as const;

function SizeFields({size,change}:{size:BaseSize;change:(size:BaseSize)=>void}) {
  const [typed,set]=useState({width:String(size.width),depth:String(size.depth)});
  const own=parseBaseSize(typed.width,typed.depth);
  // An area from the map or an example may have set another size since.
  const fields=own&&(own.width!==size.width||own.depth!==size.depth)?{width:String(size.width),depth:String(size.depth)}:typed;
  const parsed=parseBaseSize(fields.width,fields.depth);
  const update=(patch:Partial<typeof fields>)=>{
    const next={...fields,...patch},value=parseBaseSize(next.width,next.depth);
    set(next);
    if(value) change(value);
  };
  return <><div className="studio-coords">
    {(['width','depth'] as const).map(key=><label key={key}>{humanize(key)}
      <input type="number" min={32} max={256} value={fields[key]} aria-invalid={!parsed} onChange={e=>update({[key]:e.target.value})}/></label>)}
  </div>{!parsed&&<small className="danger" role="alert">Use whole numbers from 32 to 256 on both sides.</small>}</>;
}

function Told({notice}:{notice:Notice|undefined}) {
  return notice&&<small className="studio-feedback" role={notice.bad?'alert':'status'}>{notice.msg}</small>;
}

/** Looks at the side of the plot where people arrive. */
function frontOf(plan:MasterPlan) {
  const s=plan.sections.find(s=>s.id===plan.entrance)!;
  const gaps=[s.z,plan.width-s.x-s.width,plan.depth-s.z-s.depth,s.x];
  return gaps.indexOf(Math.min(...gaps))*Math.PI/2;
}

function Section({design,section,desk,open,toggle,edit}:{design:Design;section:PlanSection;desk:Desk;open:boolean;toggle:()=>void;
  edit:Dispatch<SetStateAction<BaseBook>>}) {
  const {plan}=design,work=design.work[section.id],busy=desk.sections.has(section.id),state=stateOf(work,busy),key=planKey(plan);
  const review=work?.drawing&&reviewSection(plan,section,work.drawing);
  const wish=(words:string)=>edit(old=>{
    const now=old.design?.work[section.id]?.note??'';
    return now.includes(words)?old:withNote(old,key,section.id,now?now+' '+words:words);
  });
  const ways=doorways(plan,section.id).map(d=>d.to);
  const panel='base-part-'+section.id,reason=desk.designers.reason;
  return <li className={open?'open':''}>
    <button className="base-row" aria-expanded={open} aria-controls={panel} onClick={toggle}>
      <i className={'phase-'+section.phase} title={'Phase '+section.phase+' · '+phaseNames[section.phase-1]}>{section.phase}</i>
      <span>{sectionTitle(section.id)}<small>{humanize(section.kind)} · {section.width} × {section.depth}{review?' · '+review.blocks.toLocaleString()+' blocks':''}</small></span>
      <StateTag text={names[state]} tone={tones[state]}/>
    </button>
    {open&&<div id={panel} className="base-part">
      <p>{section.purpose}</p>
      <small>Up to {section.height} layers · floor {section.y===0?'at ground level':Math.abs(section.y)+' '+(section.y>0?'above':'below')+' the ground'}
        {ways.length?' · leads to '+ways.map(sectionTitle).join(', '):''}</small>
      {work?.error&&<small className="studio-feedback" role="alert">{work.error}</small>}
      <label>Your wish for this section
        <textarea key={work?.note??''} rows={2} maxLength={noteLimit} defaultValue={work?.note??''} placeholder="Round windows, a balcony to the south…"
          onBlur={e=>{const words=e.target.value.trim();if(words!==(work?.note??'')) edit(old=>withNote(old,key,section.id,words));}}/></label>
      <div className="row wrap">
        <button className={work?.drawing?'':'primary'} disabled={busy||!!reason} title={reason||costText}
          onClick={()=>void desk.draw(section.id)}>{busy?<LoaderCircle size={14}/>:<Sparkles size={14}/>}
          {busy?'Drawing…':work?.error?'Try again':work?.drawing?'Draw again':'Draw this section'}</button>
        {work?.previous&&!busy&&<button onClick={()=>edit(old=>swapBack(old,key,section.id))}><RotateCcw size={14}/>
          {work.drawing?'Previous version':'Restore drawing'}</button>}
      </div>
      {review&&<DrawingNotes review={review} open={!enclosed(section.kind)} joined wish={wish}/>}
    </div>}
  </li>;
}

export default function BaseStudio({monitor:m,book,edit,desk,go,halt,areas,build,pick,slot,choose,warning}:Props) {
  const {design,size,brief}=book,plan=design?.plan;
  const [view,show]=useState<'plan'|'model'>('plan');
  const [cellars,lift]=useState(false);
  const [selected,select]=useState('');
  const [materials,showMaterials]=useState(false);
  const [working,work]=useState('');
  const {designers,notices,auto}=desk;
  const planning=desk.busy('plan'),reason=designers.reason;
  const sums=useMemo(()=>design&&tally(design),[design]);
  const merged=useMemo(()=>{
    try { return design?{plan:mergeBase(design)}:{}; }
    catch(e) { return {error:e instanceof Error?e.message:'This base cannot be put together.'}; }
  },[design]);
  const model=useMemo(()=>merged.plan&&(cellars?merged.plan:aboveGround(merged.plan)),[merged,cellars]);
  const rows=useMemo(()=>merged.plan?materialRows(planBill(merged.plan),m.data):[],[merged,m.data]);
  const catalog=m.data&&!m.file?areaKey(m.data):null;
  const plots=useMemo(()=>{
    try { return readAreas(catalog?localStorage.getItem(catalog):null).flatMap(area=>{
      const fits=BaseSize.safeParse({width:widthOf(area),depth:depthOf(area)});
      return fits.success?[{name:area.name,size:fits.data,center:areaCenter(area)}]:[];
    }); } catch { return []; }
  },[catalog]);
  const site=desk.site,chosen=plots.findIndex(p=>site&&p.center.x===site.x&&p.center.z===site.z&&p.size.width===size.width&&p.size.depth===size.depth);
  const fresh=!plan||plan.width===size.width&&plan.depth===size.depth;
  const report=(msg?:string,bad=false)=>desk.report('base',msg?{msg,bad}:undefined);
  const flip=(id:string)=>select(selected===id?'':id);
  const ready=!!merged.plan&&!!sums&&!sums.failed&&sums.drawn===sums.total;
  const sendable=!!merged.plan&&m.canImport&&m.canSend&&m.previewResult?.kind!=='pending';
  const open=sums?sums.total-sums.drawn-sums.failed:0;

  function generate() {
    const words=description.safeParse(brief);
    if(!words.success) return desk.report('plan',{msg:'Write a plain brief of up to '+requestLimits.brief.toLocaleString()+' characters.',bad:true});
    void desk.planBase();
  }
  async function save() {
    if(!merged.plan) return;
    work('save');report();
    try { report((m.native?'Saved to ':'Download requested for ')+await exportSchematic(merged.plan)); }
    catch(e) { report(typeof e==='string'?e:'Could not export this base. Check the download folder and try again.',true); }
    finally { work(''); }
  }
  async function send() {
    if(!merged.plan||!sendable) return;
    work('send');report();
    try {
      const near=site&&surroundings(m.data?.surface,site.x,site.z,size).near;
      if(site&&!near) throw Error('The middle of this area is water, a tree or not mapped yet. Move the area or remove it.');
      const file=await m.copyBlueprint(new File([await schematicBytes(merged.plan)],blueprintName(merged.plan.name)));
      const world=worldScope(m.data);
      m.reviewStudio({file,plan:merged.plan,world,session:m.host?.startedAt,
        area:near?{world,name:designTitle(file),size,near}:undefined});
      build(file);
    } catch(e) { report(e instanceof Error&&e.message?e.message:typeof e==='string'?e:'Could not send this base to the blueprint library.',true); }
    finally { work(''); }
  }
  const architect=<div className="studio-agent">
          <h2><Bot size={17}/>Architect</h2>
          <div className="studio-plot">
            <div className="row spread"><label htmlFor="base-plot">Build area</label>
              {m.data&&<button className="more" onClick={areas}>Select on map<ChevronRight size={13}/></button>}</div>
            <select id="base-plot" value={chosen<0?'free':chosen} onChange={e=>{
              const area=plots[Number(e.target.value)];
              desk.setSite(area?.center);
              if(area) edit(old=>({...old,size:area.size}));
            }}>
              <option value="free">Custom dimensions</option>
              {plots.map((p,i)=><option key={i} value={i}>{p.name} · {sizeText(p.size)}</option>)}
            </select>
            {chosen<0&&<SizeFields size={size} change={next=>{desk.setSite(undefined);edit(old=>({...old,size:next}));}}/>}
            <small>{sizeText(size)} blocks{site?' · Center '+site.x+', '+site.z:' · Mark an area of 32 to 256 blocks on the map to fit the base to the land.'}</small>
          </div>
          <div className="row spread"><label htmlFor="base-prompt">Creative brief</label></div>
          <textarea id="base-prompt" rows={4} maxLength={requestLimits.brief} value={brief}
            placeholder="A walled city of quartz and copper with a palace, a storage hall, workshops and a Nether hub…"
            onChange={e=>edit(old=>({...old,brief:e.target.value}))}
            onKeyDown={e=>{if(e.key==='Enter'&&(e.ctrlKey||e.metaKey)){e.preventDefault();generate();}}}/>
          <button className="studio-generate" disabled={planning||!brief.trim()||!!reason} aria-busy={planning} onClick={generate}>
            {planning?<><LoaderCircle size={15}/>Planning with GPT-6.3 Astra…</>:<><Sparkles size={15}/>{plan?'Plan again':'Generate master plan'}<ArrowRight size={14}/></>}</button>
          {planning&&<progress aria-label="Generating master plan"/>}
          {brief.length>requestLimits.brief*.8&&<small>{brief.length.toLocaleString()} of {requestLimits.brief.toLocaleString()} characters</small>}
          {designers.assigned.length>1&&<label className="base-designer">Designer
            <select value={slot} onChange={e=>choose(e.target.value)}><option value="">First free designer</option>
              {designers.assigned.map(a=><option key={a.slot} value={a.slot}>{a.alias}</option>)}</select></label>}
          <small>{costText} {designers.granted&&<UsageLink/>}</small>
          {!fresh&&<small className="studio-feedback">The current plan is {sizeText(plan)}. A new plan uses {sizeText(size)}.</small>}
          {reason&&!planning&&!desk.sections.size&&<small>{reason}</small>}
          <Told notice={notices['plan']}/>{!plan&&<Told notice={notices['base']}/>}
          {warning&&<small className="studio-feedback" role="alert">{warning}</small>}
          <Examples kind="base" open={next=>{
            if(next.kind!=='base') return;
            edit(old=>({...old,size:{width:next.design.plan.width,depth:next.design.plan.depth},brief:next.brief,design:next.design,
              ...(old.design&&Object.values(old.design.work).some(w=>w.drawing)&&{before:old.design})}));
            desk.setAuto(false);select('');report('“'+next.title+'” is a finished example. No request was used.');
          }}/>
        </div>;
  // With a plan at hand its sections come first. A new plan is asked for less often.
  const parts=design&&plan&&sums&&<div className="base-sections">
          <div className="row spread"><h2>Sections</h2><small>{sums.drawn} / {sums.total}{sums.failed?' · '+sums.failed+' to retry':''}</small></div>
          <span className="bar wide" role="progressbar" aria-label="Sections drawn" aria-valuenow={sums.drawn} aria-valuemax={sums.total}>
            <i style={{width:100*sums.drawn/sums.total+'%'}}/></span>
          <Told notice={notices['base']}/>
          {auto?<><button onClick={()=>desk.setAuto(false)}><Square size={13}/>Stop after the current {desk.sections.size>1?'sections':'section'}</button>
              <small role="status">Drawing {[...desk.sections].map(sectionTitle).join(' and ')||'the next section'}. You can leave this page or close a section, nothing gets lost.</small></>
            :open>0&&<><button className={sums.drawn?'':'primary'} disabled={!!reason&&!desk.sections.size} onClick={()=>{report();desk.setAuto(true);}}>
              <Sparkles size={14}/>Draw {open===sums.total?'all '+open:'the remaining '+open} sections</button>
              <small>Up to {3*open} requests in all. Parts are drawn from the entrance outward, so each one fits its neighbours.</small></>}
          <ol>{ordered(plan).map(section=><Section key={planKey(plan)+section.id} design={design} section={section} desk={desk} edit={edit}
            open={selected===section.id} toggle={()=>flip(section.id)}/>)}</ol>
        </div>;
  return <>
    <header className="studio-head">
      <div><h1>Design studio</h1><div className="context">Megabase <span>·</span>
        <button className="more" onClick={()=>{go('Projects');document.querySelector('main')?.scrollTo(0,0);}}>Survival builds in Projects<ChevronRight size={14}/></button></div></div>
      <div className="actions wrap">
        {halt&&<button className={m.data?.stopped?'':'danger-btn'} onClick={halt}>
          {m.data?.stopped?<><Play size={14}/>Resume agents</>:<><OctagonX size={14}/>Stop all agents</>}</button>}
        <select aria-label="Schematic style" value="base" onChange={e=>pick(e.target.value)}>
          <option value="plot">Survival house</option><option value="base">Megabase</option>
          <optgroup label="Manual export examples"><option value="manor">Manor estate</option><option value="chalet">Mountain chalet</option></optgroup>
        </select>
        <button disabled={!merged.plan} onClick={()=>showMaterials(true)}><Layers size={15}/>Materials</button>
        <button disabled={!merged.plan||!!working} onClick={()=>void save()}><Download size={16}/>{working==='save'?'Exporting…':'Export .schem'}</button>
        <button className="primary" disabled={!sendable||!!working} onClick={()=>void send()}
          title={!merged.plan?'Draw at least one section first.':!m.native?'Open the desktop app to send designs to a crew.'
            :!m.canSend?'Start the server from this dashboard to build designs.':ready?'Check survival feasibility, then choose a crew in Projects.'
            :'Sends the drawn sections. The rest can follow as a base of its own.'}>
          <Hammer size={16}/>{working==='send'?'Sending…':ready||!merged.plan?'Review survival build':'Review '+sums?.drawn+' drawn sections'}</button>
      </div>
    </header>
    <div className="studio-grid">
      <section className="studio-stage panel" aria-label="Current base">
        <div className="studio-canvas">
          {!design||!plan?<div className="empty">{planning?<><LoaderCircle size={22}/>Astra is laying out the base…</>:
            <Empty icon={Castle} title="Plan a base of many buildings">Astra first draws a master plan: up to 24 sections with their size, their phase and the
              ways between them. Then each section becomes a design of its own, and all of them share one list of materials.</Empty>}</div>
          :view==='model'&&model?<StudioScene plan={model} front={frontOf(design.plan)} custom/>
          :<BaseMap design={design} busy={desk.sections} selected={selected} select={flip}/>}
          {plan&&<div className="base-views" role="group" aria-label="View">
            <button aria-pressed={view==='plan'} onClick={()=>show('plan')}>Plan</button>
            <button aria-pressed={view==='model'} disabled={!model} title={model?'':'Draw a section first'} onClick={()=>show('model')}>Model</button>
            {view==='model'&&!!merged.plan?.ground&&<button aria-pressed={cellars} onClick={()=>lift(!cellars)}>Cellars</button>}
          </div>}
        </div>
        <div className="studio-caption row spread">
          {plan&&sums?<div><h2>{plan.name}</h2><small title="Width × depth">{plan.width} × {plan.depth}
            {merged.plan?' × '+merged.plan.height:''}<i>·</i>{sums.drawn} of {sums.total} sections<i>·</i>{(merged.plan?countBlocks(merged.plan):0).toLocaleString()} blocks</small>
            <p>{plan.style}</p>
            {!!merged.plan?.ground&&merged.plan.ground>6&&<small className="studio-feedback">The deepest floor lies {merged.plan.ground} blocks down. Digging that deep is new to the crews.</small>}
            {merged.error&&<small className="studio-feedback" role="alert">{merged.error}</small>}</div>
            :<div><h2>New base</h2><small>{sizeText(size)}</small></div>}
          <div className="actions">{book.before&&<button disabled={planning} onClick={()=>{edit(takeBack);desk.setAuto(false);select('');}}>
            <RotateCcw size={14}/>Previous plan</button>}</div>
        </div>
      </section>
      <section className="panel studio-tools" aria-label="Base controls">
        {parts}{architect}
      </section>
    </div>
    {materials&&merged.plan&&<Modal drawer title="Materials" close={()=>showMaterials(false)}><div className="studio-materials">
      <h2>{merged.plan.name}</h2><p>{sums?.drawn} of {sums?.total} sections share this list. Counts are the items the crews have to carry.</p>
      <MaterialTable rows={rows}/></div></Modal>}
  </>;
}
