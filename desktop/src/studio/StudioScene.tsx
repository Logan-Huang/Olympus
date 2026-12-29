import { landscape, terrainView } from './landscape';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Layers, Maximize, Minimize, Minus, Orbit, Pause, Plus, RotateCcw } from 'lucide-react';
import type { StudioPlan } from './types.ts';
import { bearings, type Dir } from './blocks';
import { carve } from './carve';
import { assetsOf, kept } from './mesh';
import { pack } from './model';
import { home, scene, type Camera } from './studioRender';
import './scene.css';

const clamp=(v:number,min:number,max:number)=>Math.min(max,Math.max(min,v));
type Pointer={id:number; x:number; y:number; pan:boolean; start:Camera};
type Control={draw:()=>void; rotate:(on:boolean)=>void; section:(s:Section)=>void};
/** Layers above `top` and the first `depth` rows from one side are hidden. */
type Section={top:number;from?:Dir|undefined;depth:number};
const whole=(plan:StudioPlan):Section=>({top:plan.height,depth:Math.max(1,Math.floor(Math.min(plan.width,plan.depth)/2))});
const help='Drag to rotate · Shift-drag to pan · Scroll to zoom · Double-click to reset';

type Assets=ReturnType<typeof assetsOf>;
function TextureInfo({assets}:{assets:Assets}) {
  const {total,fallback,simplified}=assets;
  const used=total-fallback.length;
  return <details className="villa-textures">
    <summary>{used ? `Java textures · ${used}/${total} layers` : 'Client textures unavailable'}
      {!!used && !!fallback.length && ' · '+fallback.length+' fallback'}</summary>
    <p>{used?'Studio uses installed Java Edition tiles. Plant colors use a fixed tint.'
      :'Using generated materials. The desktop app looks for an installed Minecraft Java 26.4 client.'}</p>
    {!!fallback.length&&<p><strong>Generated surfaces</strong> · {fallback.join(', ')}</p>}
    {!!simplified.length&&<p><strong>Simplified models</strong> · {simplified.join(', ')}</p>}
    <p>Lighting, terrain and block shapes are rendered by Studio. Animated and entity artwork may differ in game.</p>
  </details>;
}

/** Look inside without changing the design: up to one layer, or cut open from one side. */
function SectionPanel({plan,section,change}:{plan:StudioPlan;section:Section;change:(s:Section)=>void}) {
  const {top,from,depth}=section;
  const most=(from==='east'||from==='west'?plan.width:plan.depth)-1;
  return <div className="villa-section" role="group" aria-label="Section view">
    <label><span>Layers</span>
      <input type="range" min={1} max={plan.height} value={top} aria-valuetext={`Through layer ${top} of ${plan.height}`}
        onChange={e=>change({...section,top:e.currentTarget.valueAsNumber})}/>
      <output>{top} / {plan.height}</output>
    </label>
    <div role="group" aria-label="Cut open from"><span>Cut</span>
      {([undefined,...bearings] as const).map(side=><button key={side??'none'} aria-pressed={from===side}
        onClick={()=>change({...section,from:side,depth:Math.max(1,Math.floor((side==='east'||side==='west'?plan.width:plan.depth)/2))})}>
        {side?side[0]!.toUpperCase()+side.slice(1):'None'}</button>)}
    </div>
    {from&&most>0&&<label><span>Depth</span>
      <input type="range" min={1} max={most} value={Math.min(most,depth)} aria-valuetext={`${depth} blocks from the ${from}`}
        onChange={e=>change({...section,depth:e.currentTarget.valueAsNumber})}/>
      <output>{Math.min(most,depth)} / {most}</output>
    </label>}
  </div>;
}

/** `custom` plans start at their floor and stand on the grass. A drawing's first layer lies flush in the ground
 * instead. A base with cellars is lifted out of the ground as a whole. */
export function StudioScene({plan:design,sitePlan,front,cutaway=false,custom=false,patch}:{plan:StudioPlan;sitePlan?:StudioPlan|undefined;patch?:string|undefined;front?:number;cutaway?:boolean;custom?:boolean}) {
  const canvas=useRef<HTMLCanvasElement>(null),shell=useRef<HTMLDialogElement>(null);
  const [showSite,setShowSite]=useState(true);
  const surveyed=sitePlan??design;
  const survey=useMemo(()=>custom?landscape(surveyed,patch):undefined,[custom,surveyed,patch]);
  const mapped=useMemo(()=>survey?terrainView(surveyed,survey.blocks):undefined,[survey,surveyed]);
  const plan=showSite&&mapped?surveyed:design;
  const site=showSite?mapped:undefined;
  const bearing=front??(Math.max(plan.width,plan.depth)<32?0:null);
  const initial=()=>bearing==null ? home() : {...home(), yaw:bearing+(cutaway?.22:.45), pitch:cutaway?1.17:.29};
  const camera=useRef(initial()),pointer=useRef<Pointer|null>(null),controls=useRef<Control|null>(null);
  const lastView=useRef({bearing,cutaway}),size=useRef('');
  const [large,maximize]=useState(false), [orbit,spin]=useState(false);
  const [failure,fail]=useState(''), [loading,load]=useState(true);
  const [assets,setAssets]=useState<Assets>();
  const [version,retry]=useState(0);
  const [progress,advance]=useState<number>();
  const [inspect,setInspect]=useState(false);
  const [section,cutTo]=useState(()=>whole(plan)),sections=useRef(section);
  const slice=(next:Section)=>{
    const old=sections.current;
    // Looking down shows the rooms on the first cut. Later cuts leave the camera alone.
    if(old.top===plan.height&&next.top<plan.height&&camera.current.pitch<.7)camera.current={...camera.current,pitch:.95};
    sections.current=next;cutTo(next);controls.current?.section(next);
  };
  const extent=Math.max(plan.width,plan.height,plan.depth);
  const move=(next:Camera)=>{camera.current=next;controls.current?.draw();};
  const rotate=(on:boolean)=>{spin(on);controls.current?.rotate(on);};
  const reset=()=>{rotate(false);move(initial());};
  const zoom=(amount:number)=>{
    const old=camera.current;
    move({...old,zoom:clamp(old.zoom*Math.exp(amount),.57,Math.max(3.6,extent/9))});
  };
  const expand=(full:boolean)=>{
    const el=shell.current;
    if(!el)return;
    el.close();
    if(full)el.showModal();else el.show();
    maximize(full);
  };
  useEffect(()=>{
    if(lastView.current.bearing!==bearing || lastView.current.cutaway!==cutaway) {
      camera.current=initial();
      lastView.current={bearing,cutaway};
    }
    const el=canvas.current!, lift=site?2:plan.grid?plan.ground?2:1:custom?2:0;
    // Another design starts whole again. A design that only changed keeps the current view.
    const before=size.current;
    size.current=[plan.width,plan.height,plan.depth].join('x');
    if(before!==size.current){sections.current=whole(plan);cutTo(sections.current);}
    let drawing:ReturnType<typeof scene>|undefined,job:ReturnType<typeof carve>|undefined;
    let frame=0,last=0,running=false,visible=true,blocked=false,built=false;
    const schedule=()=>{if(!frame&&visible&&!document.hidden&&!blocked)frame=requestAnimationFrame(draw);};
    const problem=(error:unknown)=>{
      blocked=true;job?.dispose();
      fail(error instanceof Error && /^(WebGL 2|Plan exceeds|Material count exceeds)/.test(error.message) ? error.message :
        'The graphics renderer could not draw this plan. Reopen the studio to try again.');
    };
    const cut=({top,from,depth}:Section)=>{
      if(!drawing||!built)return;
      const view={top:top<plan.height?top+(site?.up??0):undefined,side:from&&{from,depth:depth+(site?.margin??0)}};
      drawing.cut(...kept(view,site?.model??plan));
      if(view.top!==undefined||view.side)job?.cut(view);
      else drawing.open(undefined);
      schedule();
    };
    const begin=()=>{
      try {
        // The studio landscape clips geometry below Y 1.9. Custom layouts
        // start at the paid floor, unlike preset scenes with two terrain layers.
        const view=drawing=scene(el,site?.model??plan,front,lift,site);
        job=carve(pack(site?.model??plan,lift),view.layers,r=>{
          try {
            if(r.kind==='materials'){view.materials(r.materials,r.lamps);setAssets(assetsOf(r));}
            else if(r.kind==='chunk') {
              if(r.chunk)view.add(r.chunk);
              advance(r.done/r.steps);
              if(r.done<r.steps)return;
              view.finish();built=true;load(false);cut(sections.current);schedule();
            } else if(r.kind==='cap'){
              const {top,from}=sections.current;
              if(top<plan.height||from)view.open(r.chunk);
              schedule();
            } else throw Error(r.message);
          } catch(error){problem(error);}
        });
      } catch(error){problem(error);}
    };
    const draw=(now:number)=>{
      frame=0;
      if(!visible||document.hidden||blocked)return;
      if(!drawing)begin();
      if(!built||!drawing)return;
      if(running && last) camera.current.yaw+=.000195*Math.min(64,now-last);
      last=now;
      drawing.render(camera.current);
      if(running)schedule();
    };
    const lost=(e:Event)=>{
      e.preventDefault();cancelAnimationFrame(frame);frame=0;blocked=true;
      job?.dispose();drawing?.dispose();drawing=undefined;built=false;running=false;spin(false);
      fail('The graphics connection was interrupted. Waiting to reconnect…');
    };
    const restored=()=>retry(n=>n+1);
    const visibility=()=>{if(!document.hidden)schedule();};
    const wheel=(e:WheelEvent)=>{
      if(e.ctrlKey||e.metaKey)return;
      e.preventDefault();zoom(clamp(-e.deltaY*(e.deltaMode===0?.0014:.052),-.21,.21));
    };
    el.addEventListener('wheel',wheel,{passive:false});
    el.addEventListener('webglcontextlost',lost);
    el.addEventListener('webglcontextrestored',restored);
    document.addEventListener('visibilitychange',visibility);
    const resized=new ResizeObserver(schedule);
    const view=new IntersectionObserver(entries=>{visible=entries.some(item=>item.isIntersecting);if(visible)schedule();});
    resized.observe(el);view.observe(el);
    controls.current={draw:schedule,rotate:on=>{running=on;last=0;schedule();},section:cut};
    load(true);advance(undefined);fail('');spin(false);schedule();
    return ()=>{
      resized.disconnect();view.disconnect();
      document.removeEventListener('visibilitychange',visibility);
      el.removeEventListener('wheel',wheel);
      el.removeEventListener('webglcontextlost',lost);
      el.removeEventListener('webglcontextrestored',restored);
      controls.current=null;cancelAnimationFrame(frame);blocked=true;job?.dispose();drawing?.dispose();
    };
  },[plan,version,front,bearing,cutaway,custom,site]);
  return <dialog className="villa-view" ref={shell} open role={large?'dialog':'region'} aria-label={plan.name+' in 3D'}
    onCancel={e=>{e.preventDefault();expand(false);}}
    onKeyDown={e=>{
      // The sliders keep their own arrow, Home and Page keys.
      if(e.target instanceof HTMLInputElement)return;
      const old=camera.current;
      if(e.key==='Home')reset();
      else if(e.key==='PageUp'||e.key==='PageDown') {
        setInspect(true);
        slice({...sections.current,top:clamp(sections.current.top+(e.key==='PageUp'?1:-1),1,plan.height)});
      }
      else if(e.key==='+'||e.key==='=')zoom(.14);
      else if(e.key==='-')zoom(-.14);
      else if(['ArrowLeft','ArrowRight','ArrowUp','ArrowDown'].includes(e.key)) {
        rotate(false);
        move({...old,yaw:old.yaw+(e.key==='ArrowLeft'?-.11:e.key==='ArrowRight'?.11:0),
          pitch:clamp(old.pitch+(e.key==='ArrowDown'?-.09:e.key==='ArrowUp'?.09:0),-.174,1.54)});
      } else return;
      e.preventDefault();
    }}>
    {mapped&&survey&&<div className="villa-site" title={'Surveyed surface · '+survey.covered+'/'+survey.area+' columns · Floor Y '+(survey.y+(surveyed.earthwork?.floor??0))}>
      <button aria-pressed={showSite} onClick={()=>setShowSite(true)}>On terrain</button>
      <button aria-pressed={!showSite} onClick={()=>setShowSite(false)}>House only</button>
      {showSite&&plan.earthwork&&<span className="villa-drop" title="Estimated excavation and fill in the reviewed schematic">
        {plan.earthwork.cut.toLocaleString()} cut · {plan.earthwork.fill.toLocaleString()} fill
      </span>}
      {showSite&&survey.drop>3&&<span className="villa-drop" title="This slope exceeds the three-block allowance for a shallow foundation. The drawing stays level.">
        Ground drops {survey.drop} blocks
      </span>}
    </div>}
    <canvas ref={canvas} role="img" aria-label={plan.name+' perspective. '+help+'. Arrow keys rotate. Plus and minus zoom. Page Down and Page Up walk through the layers.'}
      tabIndex={0} onDoubleClick={reset} onContextMenu={e=>e.preventDefault()}
      onPointerDown={e=>{
        if(pointer.current)return;
        e.currentTarget.setPointerCapture(e.pointerId);
        pointer.current={id:e.pointerId,x:e.clientX,y:e.clientY,pan:e.shiftKey||e.button>0,start:{...camera.current}};
        rotate(false);
      }}
      onPointerMove={e=>{
        const drag=pointer.current;
        if(!drag||drag.id!==e.pointerId)return;
        const dx=e.clientX-drag.x,dy=e.clientY-drag.y, start=drag.start;
        const scale=Math.max(plan.width,plan.height,plan.depth);
        const ratio=scale/Math.min(e.currentTarget.clientWidth,e.currentTarget.clientHeight)/start.zoom;
        if(drag.pan)move({...start,panX:clamp(start.panX-dx*ratio,-Math.max(28,extent*.6),Math.max(28,extent*.6)),panY:clamp(start.panY+dy*ratio,-Math.max(15,extent*.4),Math.max(21,extent*.4))});
        else move({...start,yaw:start.yaw-dx*.006,pitch:clamp(start.pitch+dy*.004,-.174,1.54)});
      }}
      onLostPointerCapture={e=>{if(pointer.current?.id===e.pointerId)pointer.current=null;}}
    />
    {failure||loading?<div className="villa-loading" role="status">{failure||<div>Preparing the model…<progress aria-label="Rendering preview" {...(progress!==undefined&&{value:progress,max:1})}/></div>}</div>
      :assets&&<TextureInfo assets={assets}/>}
    {!failure&&!loading&&inspect&&<SectionPanel plan={plan} section={section} change={slice}/>}
    <div className="villa-controls" role="group" aria-label="View controls">
      {!failure && <>
        <button onClick={()=>{if(inspect)slice(whole(plan));setInspect(!inspect);}} aria-pressed={inspect}
          title={inspect?'Show the whole building':'Look inside, layer by layer or cut open'}><Layers size={15}/><span>Section</span></button>
        <button onClick={()=>rotate(!orbit)} title={orbit?'Pause':help} aria-pressed={orbit}>
          {orbit?<Pause size={15}/>:<Orbit size={16}/>}<span>{orbit?'Pause':'Orbit'}</span>
        </button>
        <i/>
        <button onClick={()=>zoom(-.17)} title="Zoom out (−)" aria-label="Zoom out"><Minus size={17}/></button>
        <button onClick={()=>zoom(.17)} title="Zoom in (+)" aria-label="Zoom in"><Plus size={17}/></button>
        <i/>
        <button onClick={reset} title="Reset camera (Home)" aria-label="Reset camera"><RotateCcw size={15}/></button>
      </>}
      <button onClick={()=>expand(!large)} title={large?'Exit full view (Esc)':'Full view'} aria-label={large?'Exit full view':'Full view'}>
        {large?<Minimize size={16}/>:<Maximize size={16}/>}
      </button>
    </div>
  </dialog>;
}
