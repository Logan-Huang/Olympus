import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, MapPinned } from 'lucide-react';
import type { Monitor } from '../monitor';
import type { Book, Edition } from './brief';
import { type studioDesigners, surroundings } from './architect';
import { accent, timber } from './survival';
import { containsPlot, dimensions, fieldsFor, footprint, parseSize, plotText, sizeText, studioSize,
  suggestedSize, type StudioSize, type HouseAnchor } from '../houseSize';
import { HouseSizeEditor } from '../HouseSizeEditor';

type Props = {
  designers:ReturnType<typeof studioDesigners>;
  m:Monitor; book:Book; span:StudioSize|undefined; select:(span:StudioSize|undefined)=>void;
  apply:(edition:Edition)=>void; preview:()=>Promise<void>; canPreview:boolean; sending:boolean; choose:(slot:string)=>void;
  origin?:{x:number;z:number}|undefined;
  anchor?:HouseAnchor|undefined;
  center:{x:string;z:string}|undefined; setCenter:(value:Props['center'])=>void;
};
export function SurvivalPanel({m, designers,book,span,select,apply,preview,canPreview,sending,choose,origin,anchor,center,setCenter}:Props) {
  const edition=book.editions[book.index]!, brief=edition.brief;
  const scale=span??anchor?.size??suggestedSize;
  const custom=typeof span==='object';
  const size=useMemo(()=>dimensions(scale),[scale]);
  const [shape,resize]=useState(()=>fieldsFor(scale));
  useEffect(()=>resize(fieldsFor(scale)),[scale]);
  const valid=!!parseSize(shape);
  const {assigned,designer:agent}=designers;
  const surface=m.data?.surface;
  const finish=brief.finish??{panel:'mixed',tile:'mixed'};
  const change=(key:'panel'|'tile',value:string)=>apply({...edition,source:'Material selection',
    brief:{...brief,finish:{...finish,[key]:value}}});
  const grid=useMemo(()=>center&&surroundings(surface,center.x.trim()?+center.x:NaN,center.z.trim()?+center.z:NaN,
    custom?size:undefined),[center,surface,custom,size]);
  const plot=center&&[center.x,center.z].every(v=>/^-?\d+$/.test(v))?footprint({x:+center.x,z:+center.z},size):undefined;
  const outside=!!(anchor&&plot&&!containsPlot(anchor.area,plot));
  const invalid=!!(span&&!valid||custom&&center&&(!grid?.near||outside||!plot));
  const ready=m.canSend&&!m.data?.stopped;
  return <div className="studio-survival">
    {span?<><div className="row spread"><h2>Footprint</h2><small>{sizeText(size)} blocks</small></div>
      <HouseSizeEditor value={shape} disabled={sending} change={value=>{
      resize(value);
      const next=parseSize(value);
      if(next) select(studioSize(next));
    }}/>
      {custom&&<small>{sizeText(size)} · Swap X and Z to turn the footprint.</small>}
      {edition.concept&&surface?.choices&&<>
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
      {edition.drawing&&<small>Projects checks the exact blocks in this drawing against the crew’s survival recipes.</small>}</>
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
          <small>{grid.observed} of 169 samples · {custom?sizeText(size)+' plot and surroundings':'25 × 25 blocks'}. Astra sees relative terrain and material observations.</small>
          {outside&&custom?<small role="alert">This footprint extends outside {anchor?.name}. Change the center or dimensions.</small>:
            !grid.near?<small role="alert">Select a known dry center or remove the map area.</small>:
            <small>The crew checks the exact footprint before placing blocks.</small>}
        </div>
      </>}
    {span&&<button className="primary" disabled={!canPreview||invalid} onClick={()=>void preview()}>{sending?'Sending design…':'Preview in Projects'}<ArrowRight size={14}/></button>}
    {span&&agent&&<><div className="row spread"><label htmlFor="designer">GPT-6.3 Astra</label>
      <select id="designer" value={agent.slot} onChange={e=>choose(e.currentTarget.value)}>
        {assigned.map(a=><option key={a.slot} value={a.slot}>{a.alias}</option>)}</select></div>
    </>}
    {span&&ready&&<small>Review the roof and furnishings before assigning a crew. Other builds keep running.</small>}
  </div>;
}
