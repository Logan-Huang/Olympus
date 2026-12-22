import { lazy, Suspense, useMemo, useRef, useState } from 'react';
import { Box, FolderOpen } from 'lucide-react';
import { BlueprintFile } from './data';
import { readLibrarySchematic } from './runtime';
import type { StudioPlan } from './studio/types';
import { Modal } from './ui';

const StudioScene=lazy(async()=>({default:(await import('./studio/StudioScene')).StudioScene}));

function Layers({plan}:{plan:StudioPlan}) {
  const [top,setTop]=useState(plan.height);
  const cut=top<plan.height;
  const view=useMemo(()=>cut?{...plan,height:top,blocks:plan.blocks.filter(b=>b.y<top)}:plan,[plan,top,cut]);
  return <>
    <div className="project-scene">
      {!view.blocks.length ? <span>No blocks on these layers.</span> :
        <Suspense fallback={<span role="status">Preparing the model…</span>}>
          <StudioScene plan={view} front={0} custom cutaway={cut}/>
        </Suspense>}
    </div>
    <div className="row spread wrap saved-caption">
      <div><h3>{plan.name}</h3><small>{plan.width} × {plan.depth} × {plan.height} · {plan.blocks.length.toLocaleString()} blocks</small></div>
      <label className="row">Through layer {top} / {plan.height}
        <input type="range" min={1} max={plan.height} value={top} onChange={e=>setTop(e.currentTarget.valueAsNumber)}/>
      </label>
    </div>
  </>;
}

/** Inspection has no preview, replacement, import or construction actions. */
function Viewer({files,close}:{files:string[];close:()=>void}) {
  const input=useRef<HTMLInputElement>(null);
  const [selection,select]=useState<File|string>('');
  const name=typeof selection==='string'?selection:selection.name;
  const [plan,show]=useState<StudioPlan>();
  const [error,report]=useState('');
  const [loading,load]=useState(false);
  async function open(file:File|string) {
    select(file);
    show(undefined);report('');load(true);
    try {
      const {readSchematic}=await import('./studio/readSchematic');
      const source=typeof file==='string'?new File([await readLibrarySchematic(file)],file):file;
      show(await readSchematic(source));
    } catch (e) {
      report(e instanceof Error?e.message:typeof e==='string'?e:'Could not open this schematic.');
    } finally {load(false);}
  }
  return <Modal title="View schematic in 3D" close={close}>
    <div className="saved-design">
      <div className="row wrap saved-picker">
        {!!files.length&&<select aria-label="Saved schematic" disabled={loading} value={typeof selection==='string'?selection:''}
          onChange={e=>void open(e.currentTarget.value)}>
          <option value="" disabled>Choose from the library</option>
          {files.map(f=><option key={f} value={f}>{f}</option>)}
        </select>}
        <input ref={input} type="file" hidden accept=".schem" onChange={e=>{
          const file=e.currentTarget.files?.[0];
          e.currentTarget.value='';
          if (file) void open(file);
        }}/>
        <button disabled={loading} onClick={()=>input.current?.click()}><FolderOpen size={15}/>Open .schem file</button>
        <small>{name||'View a Studio export locally. This leaves the current project and server preview unchanged.'}</small>
      </div>
      {loading&&<p role="status">Reading blocks…</p>}
      {error&&<p role="alert" className="danger">{error}</p>}
      {plan&&<Layers plan={plan}/>}
    </div>
  </Modal>;
}

export function SavedDesign({files=[]}:{files?:string[]}) {
  const [open,setOpen]=useState(false);
  return <>
    <button className="more" onClick={()=>setOpen(true)}><Box size={14}/>View .schem</button>
    {open&&<Viewer files={files.filter(f=>f.endsWith('.schem')&&BlueprintFile.safeParse(f).success)}
      close={()=>setOpen(false)}/>}
  </>;
}
