import { useEffect, useMemo, useRef, useState } from 'react';
import { landscape } from './landscape';
import { Maximize, Minimize, Minus, Orbit, Pause, Plus, RotateCcw } from 'lucide-react';
import type { StudioPlan } from './types.ts';
import { home, scene, type Camera } from './studioRender';
import './scene.css';

const clamp=(v:number,min:number,max:number)=>Math.min(max,Math.max(min,v));
type Pointer={id:number; x:number; y:number; pan:boolean; start:Camera};
type Control={draw:()=>void; rotate:(on:boolean)=>void};
const help='Drag to rotate · Shift-drag to pan · Scroll to zoom · Double-click to reset';

type Assets=ReturnType<typeof scene>['assets'];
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

export function StudioScene({plan,front,cutaway=false,custom=false,patch}:{plan:StudioPlan;front?:number;cutaway?:boolean;custom?:boolean;patch?:string|undefined}) {
  const site=useMemo(()=>custom?landscape(plan,patch):undefined,[plan,patch,custom]);
  const [showSite,setShowSite]=useState(true);
  const ground=showSite?site?.blocks:undefined;
  const mapped=!!ground;
  const canvas=useRef<HTMLCanvasElement>(null),shell=useRef<HTMLDialogElement>(null);
  const bearing=front??(Math.max(plan.width,plan.depth)<32?0:null);
  const initial=()=>bearing==null ? home() : {...home(), yaw:bearing+(cutaway?.22:.45),
    pitch:cutaway?1.17:mapped?.49:.29,zoom:mapped?.76:1};
  const camera=useRef(initial()),pointer=useRef<Pointer|null>(null),controls=useRef<Control|null>(null);
  const lastView=useRef({bearing,cutaway,mapped});
  const [large,maximize]=useState(false), [orbit,spin]=useState(false);
  const [failure,fail]=useState(''), [loading,load]=useState(true);
  const [assets,setAssets]=useState<Assets>();
  const [version,retry]=useState(0);
  const move=(next:Camera)=>{camera.current=next;controls.current?.draw();};
  const rotate=(on:boolean)=>{spin(on);controls.current?.rotate(on);};
  const reset=()=>{rotate(false);move(initial());};
  const zoom=(amount:number)=>{
    const old=camera.current;
    move({...old,zoom:clamp(old.zoom*Math.exp(amount),.57,3.6)});
  };
  const expand=(full:boolean)=>{
    const el=shell.current;
    if(!el)return;
    el.close();
    if(full)el.showModal();else el.show();
    maximize(full);
  };
  useEffect(()=>{
    if(lastView.current.bearing!==bearing || lastView.current.cutaway!==cutaway || lastView.current.mapped!==mapped) {
      camera.current=initial();
      lastView.current={bearing,cutaway,mapped};
    }
    const el=canvas.current!;
    let drawing:ReturnType<typeof scene>|undefined,frame=0,last=0,running=false,visible=true,blocked=false;
    const schedule=()=>{if(!frame&&visible&&!document.hidden&&!blocked)frame=requestAnimationFrame(draw);};
    const draw=(now:number)=>{
      frame=0;
      if(!visible||document.hidden||blocked)return;
      if(!drawing){
        try {
          // The studio landscape clips geometry below Y 1.9. Custom layouts
          // start at the paid floor, unlike preset scenes with two terrain layers.
          const view=custom?{...plan,height:plan.height+2,blocks:plan.blocks.map(b=>({...b,y:b.y+2}))}:plan;
          drawing=scene(el,view,front,ground);
          setAssets(drawing.assets);
        }
        catch(error){
          blocked=true;
          fail(error instanceof Error && /^(WebGL 2|Plan exceeds|Material count exceeds)/.test(error.message) ? error.message :
            'The graphics renderer could not draw this plan. Reopen the studio to try again.');
          return;
        }
        load(false);
      }
      if(running && last) camera.current.yaw+=.000195*Math.min(64,now-last);
      last=now;
      drawing.render(camera.current);
      if(running)schedule();
    };
    const lost=(e:Event)=>{
      e.preventDefault();cancelAnimationFrame(frame);frame=0;blocked=true;
      drawing?.dispose();drawing=undefined;running=false;spin(false);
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
    const size=new ResizeObserver(schedule);
    const view=new IntersectionObserver(entries=>{visible=entries.some(item=>item.isIntersecting);if(visible)schedule();});
    size.observe(el);view.observe(el);
    controls.current={draw:schedule,rotate:on=>{running=on;last=0;schedule();}};
    load(true);fail('');spin(false);schedule();
    return ()=>{
      size.disconnect();view.disconnect();
      document.removeEventListener('visibilitychange',visibility);
      el.removeEventListener('wheel',wheel);
      el.removeEventListener('webglcontextlost',lost);
      el.removeEventListener('webglcontextrestored',restored);
      controls.current=null;cancelAnimationFrame(frame);drawing?.dispose();
    };
  },[plan,version,front,bearing,cutaway,custom,ground,mapped]);
  return <dialog className="villa-view" ref={shell} open role={large?'dialog':'region'} aria-label={plan.name+' in 3D'}
    onCancel={e=>{e.preventDefault();expand(false);}}
    onKeyDown={e=>{
      const old=camera.current;
      if(e.key==='Home')reset();
      else if(e.key==='+'||e.key==='=')zoom(.14);
      else if(e.key==='-')zoom(-.14);
      else if(['ArrowLeft','ArrowRight','ArrowUp','ArrowDown'].includes(e.key)) {
        rotate(false);
        move({...old,yaw:old.yaw+(e.key==='ArrowLeft'?-.11:e.key==='ArrowRight'?.11:0),
          pitch:clamp(old.pitch+(e.key==='ArrowDown'?-.09:e.key==='ArrowUp'?.09:0),-.174,1.54)});
      } else return;
      e.preventDefault();
    }}>
    <canvas ref={canvas} role="img" aria-label={plan.name+' perspective. '+help+'. Arrow keys rotate. Plus and minus zoom.'}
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
        if(drag.pan)move({...start,panX:clamp(start.panX-dx*ratio,-28,28),panY:clamp(start.panY+dy*ratio,-15,21)});
        else move({...start,yaw:start.yaw-dx*.006,pitch:clamp(start.pitch+dy*.004,-.174,1.54)});
      }}
      onLostPointerCapture={e=>{if(pointer.current?.id===e.pointerId)pointer.current=null;}}
    />
    {failure||loading?<div className="villa-loading" role="status">{failure||<div>Preparing the model…<progress aria-label="Rendering preview"/></div>}</div>
      :assets&&<TextureInfo assets={assets}/>}
    {site&&<div className="villa-site" role="group" aria-label="Preview surroundings"
      title={'Surveyed surface · '+site.covered+'/'+site.area+' plot columns mapped · Floor Y '+site.y+' · Materials approximated from map colours'}>
      <button aria-pressed={mapped} onClick={()=>setShowSite(true)}>On terrain</button>
      <button aria-pressed={!mapped} onClick={()=>setShowSite(false)}>House only</button>
    </div>}
    <div className="villa-controls" role="group" aria-label="View controls">
      {!failure && <>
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
