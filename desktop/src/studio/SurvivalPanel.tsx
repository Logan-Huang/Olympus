import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, MapPinned, Sparkles } from 'lucide-react';
import { activeProject, worldScope } from '../data';
import type { Monitor } from '../monitor';
import { gardens, skylines, facades, type Book, type Edition } from './brief';
import { designRequest, studioReceipt, surroundings } from './architect';
import { accent, styleOf, timber } from './survival';
import { containsPlot, dimensions, fieldsFor, footprint, parseSize, plotText, sizeName, sizeText, studioSize,
  suggestedSize, type StudioSize, type HouseAnchor } from '../houseSize';
import { HouseSizeEditor } from '../HouseSizeEditor';

type Props = {
  m:Monitor; book:Book; span:StudioSize|undefined; select:(span:StudioSize|undefined)=>void;
  apply:(edition:Edition)=>void; projects:()=>void; choose:(slot:string)=>void;
  origin?:{x:number;z:number}|undefined; lock:(value:boolean)=>void;
  anchor?:HouseAnchor|undefined;
  center:{x:string;z:string}|undefined; setCenter:(value:Props['center'])=>void;
};
type Request={world:string;nonce:string;edition:Edition;scale:StudioSize;alias:string;draftOnly:boolean;near:[number,number,number]|undefined};
const name=(style:string)=>style.charAt(0).toUpperCase()+style.slice(1)+' house';
export function SurvivalPanel({m, book,span,select,apply,projects,choose,origin,lock,anchor,center,setCenter}:Props) {
  const edition=book.editions[book.index]!, brief=edition.brief;
  const scale=span??anchor?.size??suggestedSize, project=m.data?.project, held=activeProject(project);
  const custom=typeof span==='object';
  const size=useMemo(()=>dimensions(scale),[scale]);
  const [shape,resize]=useState(()=>fieldsFor(scale));
  useEffect(()=>resize(fieldsFor(scale)),[scale]);
  const valid=!!parseSize(shape);
  const world=worldScope(m.data);
  const assigned=m.agents.filter(a=>a.online && m.host?.plan?.slots.includes(a.slot));
  const agent=assigned.find(a=>a.slot===book.slot)??assigned[0];
  const [error,report]=useState('');
  const [request,track]=useState<Request>();
  const [posting,send]=useState(false);
  const surface=m.data?.surface;
  const finish=brief.finish??{panel:'mixed',tile:'mixed'};
  const change=(key:'panel'|'tile',value:string)=>apply({...edition,source:'Material selection',
    brief:{...brief,finish:{...finish,[key]:value}}});
  function material(key:'panel'|'tile') {
    const id=finish[key];
    if(id==='mixed') return 0;
    const slot=surface?.materials?.indexOf(id)??-1;
    if(slot<0||!surface?.choices?.[key==='panel'?'panels':'tiles'].includes(id))
      throw Error('Select materials available in this world.');
    return slot+1;
  }
  const grid=useMemo(()=>center&&surroundings(surface,center.x.trim()?+center.x:NaN,center.z.trim()?+center.z:NaN,
    custom?size:undefined),[center,surface,custom,size]);
  const plot=center&&[center.x,center.z].every(v=>/^-?\d+$/.test(v))?footprint({x:+center.x,z:+center.z},size):undefined;
  const outside=!!(anchor&&plot&&!containsPlot(anchor.area,plot));
  const invalid=!!(span&&!valid||custom&&center&&(!grid?.near||outside||!plot));
  useEffect(()=>()=>lock(false),[lock]);
  const draft=designRequest(scale,brief,book.text,grid?.rows,held,edition.wood??timber(brief));
  const note=request&&m.inbox.notes.find(n=>n.nonce===request.nonce);
  const connected=m.canSend&&!m.data?.stopped;
  const ready=connected&&!held;
  useEffect(()=>{
    if(!request) return;
    const reply=note?.reply;
    if(world!==request.world || note?.unconfirmed) {
      report('The session changed or the request expired. Check Messages before retrying.');
    } else if (!reply || reply.status==='pending') return;
    else {
      const next=reply.status==='succeeded' && reply.source==='chatgpt' && studioReceipt(reply.text,request.scale,request.draftOnly);
      const selected=request.edition.brief.finish;
      if (!next || next.wood!==(request.edition.wood??timber(request.edition.brief))
        || (selected && (['panel','tile'] as const).some(k=>selected[k]!=='mixed'&&next.finish?.[k]!==selected[k])))
        report(reply.status==='succeeded'?'The Studio receipt did not match the requested dimensions or materials.':reply.text);
      else if (edition===request.edition) {
        const {wood,concept:_,...palette}=next;
        if(!request.draftOnly) m.suggestArea(request.near?{world,name:name(styleOf({...brief,...palette})),size:dimensions(request.scale),near:request.near,district:anchor?.name}:undefined);
        apply({brief:{...brief,...palette},wood,source:request.alias+' · GPT-6.3 Astra',
          detail:request.draftOnly?'Draft saved here. Preview it in Projects when the crew finishes.':
            'Updated the '+sizeName(request.scale)+' preview in Projects.'});
      }
    }
    track(undefined);lock(false);
  },[note,request,world,apply,brief,edition,lock,m.suggestArea,anchor?.name]);

  async function preview() {
    if(!ready || posting || request || !span || invalid) return;
    send(true);report('');
    try {
      await m.perform({type:'house',style:styleOf(brief),wood:edition.wood??timber(brief),...size,turns:custom?0:-1,
        finish:[material('panel'),material('tile')],decor:facades.indexOf(brief.facade??'clock')*9+
          skylines.indexOf(brief.skyline??'grand')*3+gardens.indexOf(brief.garden)});
      m.suggestArea(grid?.near?{world,name:name(styleOf(brief)),size,near:grid.near,district:anchor?.name}:undefined);
      projects();
    } catch(e) { report(e instanceof Error?e.message:'Could not send the plan.'); }
    finally { send(false); }
  }
  async function propose() {
    if(!connected || !agent || posting || request || invalid) return;
    send(true);report('');
    try {
      const nonce=await m.inbox.post(agent.slot,agent.alias,'design',draft.message);
      track({world,nonce,edition,scale,alias:agent.alias,draftOnly:held,near:grid?.near});lock(true);
    } catch(e){ report(e instanceof Error?e.message:'Could not send this design.'); }
    finally { send(false); }
  }
  return <div className="studio-survival">
    {span?<><div className="row spread"><h2>Footprint</h2><small>{sizeText(size)} blocks</small></div>
      <HouseSizeEditor value={shape} disabled={posting||!!request} change={value=>{
      resize(value);
      const next=parseSize(value);
      if(next) select(studioSize(next));
    }}/>
      {custom&&<small>{sizeText(size)} · North entrance. Swap X and Z to turn the footprint.</small>}
      {surface?.choices&&<>
      <div className="studio-options">
        <label>Timber<select value={edition.wood??timber(brief)} onChange={e=>apply({...edition,wood:e.target.value,source:'Material selection'})}>
          {[...new Set([edition.wood??timber(brief),...surface.choices.woods])].map(w=><option key={w} value={w}>{w.replaceAll('_',' ')}</option>)}
        </select></label>
        {(['panel','tile'] as const).map(key=><label key={key}>{key==='panel'?'Wall accents':'Roof tiles'}
          <select value={finish[key]} onChange={e=>change(key,e.target.value)}>
            <option value="mixed">{custom?(key==='panel'?'Auto · stone bricks':'Auto · cobblestone'):'Mixed masonry'}</option>
            {surface.choices![key==='panel'?'panels':'tiles'].map(v=><option key={v} value={v}>{v.replaceAll('_',' ')}</option>)}
          </select></label>)}
      </div>
      {!custom&&<small>{surface.materials?.length} known materials. This design calls for {(edition.wood??timber(brief)).replaceAll('_',' ')} with {accent(edition.wood??timber(brief)).replaceAll('_',' ')} trim. The crew needs the exact wood shown.</small>}</>}
      {custom&&<small>Exact materials · {(edition.wood??timber(brief)).replaceAll('_',' ')} timber, masonry and glass. Missing parts must be gathered or crafted.</small>}</>
      :<button onClick={()=>select(anchor?.size??suggestedSize)}>Design a survival house</button>}
      <button type="button" aria-pressed={!!center} disabled={!surface?.tiles.length&&!center}
        onClick={()=>setCenter(center?undefined:{x:String(Math.floor(anchor?.x??origin?.x??agent?.x??0)),z:String(Math.floor(anchor?.z??origin?.z??agent?.z??0))})}>
        <MapPinned size={15}/>{center?'Remove map area':'Include a map area'}</button>
      {center&&grid&&<>
        <div className="studio-coords">{(['x','z'] as const).map(axis=><label key={axis}>Center {axis.toUpperCase()}
          <input type="number" value={center[axis]} onChange={e=>setCenter({...center,[axis]:e.currentTarget.value})}/></label>)}</div>
        <div className="site-span">
          {anchor&&<strong>{anchor.name}</strong>}
          {custom&&plot&&<span className="mono">{plotText(plot)}</span>}
          <small>{grid.observed} of 169 samples · {custom?sizeText(size)+' plot and surroundings':'25 × 25 blocks'}. Astra sees relative terrain only.</small>
          {outside&&custom?<small role="alert">This footprint extends outside {anchor?.name}. Change the center or dimensions.</small>:
            !grid.near?<small role="alert">Select a known dry center or remove the map area.</small>:
            <small>{custom?'The floor starts above clear ground at center height. The crew checks this exact footprint and stops at obstacles without cutting into them.':'The crew may shift or rotate the house during the survey.'}</small>}
        </div>
      </>}
    {span&&<button className="primary" disabled={!ready||posting||!!request||invalid} onClick={()=>void preview()}>Preview in Projects<ArrowRight size={14}/></button>}
    {span&&(agent?<><div className="row spread"><label htmlFor="designer">GPT-6.3 Astra</label>
      <select id="designer" value={agent.slot} onChange={e=>choose(e.currentTarget.value)}>
        {assigned.map(a=><option key={a.id} value={a.slot}>{a.alias}</option>)}</select></div>
      <button className="studio-generate" disabled={!connected||posting||invalid||!m.inbox.ready||m.data?.controller!=='ready'||draft.remaining<0||grid?.observed===0}
        onClick={()=>void propose()}><Sparkles size={15}/>{request?'Designing…':(held?'Draft ':'Design ')+sizeName(scale)+' with Astra'}</button>
      {draft.remaining<0&&<small role="alert">Shorten the brief by {-draft.remaining} characters.</small>}
    </>:<small>Launch with Astra and bring a designer online for site-aware planning.</small>)}
    {span&&(held?<small>Drafts stay in Studio while the crew builds. Send a preview to Projects when they're done.</small>
      :ready&&<small>Replaces the Projects preview. Building needs a separate order.</small>)}
    {error&&<small role="alert">{error}</small>}
  </div>;
}
