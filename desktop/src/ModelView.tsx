import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Box, ChevronDown, ChevronUp, CircleCheck, Layers, Minus, Orbit, Pause, Plus, RotateCcw, X } from 'lucide-react';
import type { Project } from './data';
import { modelGeometry } from './modelGeometry';
import { prepare, renderer, type View } from './modelRender';
import { localTile } from './localTiles';
import './modelView.css';

const initial = (front:number):View => ({ yaw:front+.35, pitch:.242, zoom:1 });
const clamp = (value:number,low:number,high:number) => Math.min(high,Math.max(low,value));

export function ModelView({project, onClose}: {project: Project; onClose: () => void}) {
  const dialog = useRef<HTMLDialogElement>(null), surface = useRef<HTMLCanvasElement>(null);
  const [roof, showRoof] = useState(true), [orbit, setOrbit] = useState(false);
  const [view, setView] = useState<View | null>(null);
  const [dragging, drag] = useState(false);
  const gesture = useRef<{ id:number;x:number;y:number;start:View } | null>(null);
  // A fresh live snapshot can arrive every second. Reuse the mesh and baked light
  // until actual geometry changes, preserving the owner's framing.
  const identity = JSON.stringify([project.name,project.blocks]);
  const canCut = project.blocks.some(b=>b.role.toLowerCase()==='roof')
    && project.blocks.some(b=>b.role.toLowerCase()!=='roof');
  const scene = useMemo(() => {
    try { return prepare(modelGeometry(project,roof || !canCut)); } catch { return null; }
  }, [identity,roof,canCut]);
  const render = useRef<ReturnType<typeof renderer> | null>(null);
  const camera = view ?? initial(scene?.model.front ?? 0);
  const current = useRef(camera);
  current.current = camera;
  const change = (f:(old:View)=>View) => {
    setOrbit(false);
    setView(f(current.current));
  };
  const zoom = (delta:number) => change(old=>({...old,zoom:clamp(old.zoom*Math.exp(delta),.6,2.3)}));
  const tilt = (delta:number) => change(old=>({...old,pitch:clamp(old.pitch+delta,.065,1.48)}));

  useLayoutEffect(() => {
    const el=dialog.current!;
    el.showModal();
    return () => el.close();
  },[]);
  useEffect(() => {
    const el=surface.current;
    if (!el || !scene) return;
    const draw=renderer(el,scene);
    render.current=draw;
    const resize = new ResizeObserver(()=>draw(current.current));
    resize.observe(el);
    const wheel = (e:WheelEvent) => {
      e.preventDefault();
      zoom(clamp(-e.deltaY*(e.deltaMode===0?.0018:.045),-.25,.25));
    };
    el.addEventListener('wheel',wheel,{passive:false});
    return ()=>{ render.current=null; resize.disconnect(); el.removeEventListener('wheel',wheel); };
  },[scene]);
  useEffect(() => {
    if (!orbit) return;
    let frame=0, last=performance.now();
    const step = (now:number) => {
      if (now-last>=32) {
        const old=current.current;
        setView({...old,yaw:old.yaw+Math.min(80,now-last)*.00022});
        last=now;
      }
      frame=requestAnimationFrame(step);
    };
    frame=requestAnimationFrame(step);
    return ()=>cancelAnimationFrame(frame);
  },[orbit]);
  useEffect(() => {
    let idle=0;
    const frame=requestAnimationFrame(()=>{
      render.current?.(current.current,true);
      if (!orbit && !dragging) idle=window.setTimeout(()=>render.current?.(current.current),120);
    });
    return ()=>{cancelAnimationFrame(frame);clearTimeout(idle);};
  },[view,orbit,dragging,scene]);
  const verified=project.placedIndices?.length === project.blocks.length && project.completed===project.total && project.total===project.blocks.length;
  return <dialog ref={dialog} className="model-view" aria-labelledby="model-title"
    onCancel={event=>{event.preventDefault();onClose();}}
    onKeyDown={event=>{
      if (event.key==='ArrowUp') tilt(.1);
      else if (event.key==='ArrowDown') tilt(-.1);
      else if (event.key==='ArrowLeft'||event.key==='ArrowRight') {
        change(old=>({...old,yaw:old.yaw+(event.key==='ArrowRight'?.13:-.13)}));
      } else if (event.key==='+'||event.key==='=') zoom(.1);
      else if (event.key==='-') zoom(-.1);
      else if (event.key==='Home') {setView(null);setOrbit(false);}
      else return;
      event.preventDefault();
    }}>
    <header>
      <div className="model-caption">
        <span className="model-icon"><Box size={20}/></span>
        <div><h2 id="model-title">{project.name}</h2>
          {scene && <span className="model-size">{scene.model.width} × {scene.model.depth} · {Math.ceil(scene.model.height)} blocks high{project.blocks.some(b=>localTile(b.item)) ? ' · Java Edition textures' : ''}</span>}
        </div>
      </div>
      <div className="model-caption">
        <span className="model-status">{verified && <CircleCheck size={14}/>}{verified ? project.completed+' verified placements' : project.total+' planned placements'}</span>
        <button className="model-close" aria-label="Close 3D view" title="Close (Esc)" onClick={onClose}><X size={20}/></button>
      </div>
    </header>
    {scene ? <>
      <canvas ref={surface} tabIndex={0} aria-label={project.name+' perspective model'} role="img" aria-describedby="model-help"
        onPointerDown={e=>{
          if (gesture.current || e.button!==0) return;
          e.currentTarget.setPointerCapture(e.pointerId);
          gesture.current={id:e.pointerId,x:e.clientX,y:e.clientY,start:camera};
          setOrbit(false); drag(true);
        }}
        onPointerMove={e=>{
          const g=gesture.current;
          if (!g || e.pointerId!==g.id) return;
          setView({...g.start,yaw:g.start.yaw-(e.clientX-g.x)*.007,
            pitch:clamp(g.start.pitch+(e.clientY-g.y)*.005,.065,1.48)});
        }}
        onLostPointerCapture={e=>{if (gesture.current?.id===e.pointerId){gesture.current=null;drag(false);}}}
        onDoubleClick={()=>{setView(null);setOrbit(false);}}
      />
      <div className="model-hint" id="model-help">Drag or use arrow keys to rotate · Scroll or press + / − to zoom</div>
      <div className="model-controls" role="group" aria-label="Model controls">
        <button onClick={()=>setOrbit(!orbit)} aria-pressed={orbit}>{orbit ? <Pause size={16}/> : <Orbit size={16}/>}{orbit?'Pause':'Orbit'}</button>
        {canCut &&
          <button onClick={()=>showRoof(!roof)} aria-pressed={!roof}><Layers size={16}/>{roof?'Hide roof':'Show roof'}</button>}
        <span className="model-divider"/>
        <button onClick={()=>tilt(-.12)} aria-label="Lower camera" title="Lower camera" disabled={camera.pitch<=.065}><ChevronDown size={18}/></button>
        <button onClick={()=>tilt(.12)} aria-label="Raise camera" title="Raise camera" disabled={camera.pitch>=1.48}><ChevronUp size={18}/></button>
        <span className="model-divider"/>
        <button onClick={()=>zoom(-.13)} aria-label="Zoom out" disabled={camera.zoom<=.6}><Minus size={16}/></button>
        <span className="model-percent">{Math.round(camera.zoom*100)}%</span>
        <button onClick={()=>zoom(.13)} aria-label="Zoom in" disabled={camera.zoom>=2.3}><Plus size={16}/></button>
        <span className="model-divider"/>
        <button onClick={()=>{setOrbit(false);setView(null);showRoof(true);}}><RotateCcw size={15}/>Reset</button>
      </div>
    </> : <p className="model-hint" role="status">This project exceeds the model viewer’s bounds.</p>}
  </dialog>;
}
