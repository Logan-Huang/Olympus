import { useState, type FormEvent } from 'react';
import { ArrowRight, Crosshair, MoveDownRight, PackageOpen } from 'lucide-react';
import type { Monitor } from './monitor';
import { districtBuilders, occupiedBy } from './district';
import type { Action } from './runtime';
import { Bearing, humanize, position, WorkKind, WorkPlan, worldScope, type SiteOrder } from './data';
import { descriptions, location, materials, sitePlan, type Piece } from './works';
import { Modal } from './ui';

const palette = {
  shovel:'#bbbfc8', hoe:'#bbbfc8', wheat_seeds:'#a4c179', log:'#a67550', planks:'#e6b779', torch:'#f2ba5c',
  path:'#b38c57', lane:'#7cbcaf', bank:'#92ab78', chest:'#d89841', crafting_table:'#c08659',
  cobblestone:'#9ea4ae', stairs:'#d3ae7b', ladder:'#e0ae67', fence:'#bb874c', dirt:'#936853',
} as const;

// A local axonometric view. Horizontal travel runs left to right, depth runs toward the viewer.
const project = (x:number, d:number, y:number) => [32*x-14*d, 5*x+14*d-26*y] as const;
const point = (x:number,d:number,y:number) => project(x,d,y).join(',');
function Block({ x=0,d=0,y=0,w=1,h=1,l=1 }: { x?:number;d?:number;y?:number;w?:number;h?:number;l?:number }) {
  const a=point(x,d,y+h), b=point(x+w,d,y+h), c=point(x+w,d+l,y+h), f=point(x,d+l,y+h);
  const front=[f,c,point(x+w,d+l,y),point(x,d+l,y)].join(' ');
  const side=[b,c,point(x+w,d+l,y),point(x+w,d,y)].join(' ');
  return <><polygon points={[a,b,c,f].join(' ')}/><polygon points={front}/><polygon points={side}/>
    <polygon points={front} fill="#261307" opacity=".21"/><polygon points={side} fill="#261307" opacity=".52"/></>;
}

function Tile({ cell }: { cell: Piece }) {
  const { item, right }=cell;
  if (item==='lane') return <path d="M0 0L32 5L18 19L-14 14Z" fill="#78bdac23" stroke="#74b9a8" strokeDasharray="3 2"/>;
  if (item==='fence') return <>
    <Block x={.36} d={.36} w={.28} l={.28}/>
    {[.32,.7].map(y => right === 1 ? <Block key={y} x={.44} w={.12} h={.16} y={y}/>
      : <Block key={y} d={.44} l={.12} h={.16} y={y}/>)}
  </>;
  if (item==='ladder') return <path d="M6 1V-25M26 4V-22M6 -6L26 -3M6 -15L26 -12M6 -24L26 -21"
    fill="none" stroke={palette.ladder} strokeWidth="3"/>;
  if (item==='stairs') return <><Block h={.5}/><Block y={.5} h={.5} l={.5}/></>;
  if (item==='torch') return <><path d="M9 9V-5" stroke="#bd8752" strokeWidth="4"/>
    <circle cx={9} cy={-6} r={7} opacity=".32"/><circle cx={9} cy={-6} r={3} fill="#ffdc8a"/></>;
  if (cell.y<0) return <>
    <g fill={item==='wheat_seeds'?'#885838':palette[item]}><Block h={.36} y={.64}/></g>
    {item==='wheat_seeds' && <path d="M8 10L4 2M8 10L15 3M8 10V0" stroke="#a5c971" strokeWidth="2.8"/>}
  </>;
  return <>
    <Block/>
    {item==='chest' && <path d="M-14 -4L18 1L32 -13M1 -3V3" fill="none" strokeWidth="2"/>}
    {item==='crafting_table' && <path d="M-9 -17L22 -12M-5 -22L27 -17M-3 -10L11 -24M7 -9L21 -23" fill="none"/>}
    {item==='log' && <path d="M4 -22L23 -19L14 -11L-5 -14ZM-8 -10V14M-2 -9V15M13 -6V18" fill="none" opacity=".75"/>}
    {item==='planks' && <path d="M-14 -4L18 1L32 -13M-14 5L18 10L32 -4" fill="none" opacity=".55"/>}
  </>;
}

function Layout({ order, plan }: { order:SiteOrder; plan:ReturnType<typeof sitePlan> }) {
  const cells=plan.cells.map(c=>({ ...c, at:project(c.along,c.right,Math.max(0,c.y)) }))
    .sort((a,b) => a.along+a.right-b.along-b.right || a.y-b.y);
  const left=Math.min(...cells.map(c=>c.at[0]))-28, top=Math.min(...cells.map(c=>c.at[1]))-34;
  const width=Math.max(...cells.map(c=>c.at[0]))+42-left, height=Math.max(...cells.map(c=>c.at[1]))+40-top;
  return <div className="site-layout">
    <div className="row spread"><strong>{humanize(order.kind)} · {order.length} × {order.kind === 'balcony' ? 3 : 1}</strong>
      <small className="row">{humanize(order.direction)} <ArrowRight size={14}/></small></div>
    <svg role="img" aria-label={humanize(order.kind)+' layout, starting on the left and heading '+order.direction}
      viewBox={[left,top,width,height].join(' ')} stroke="#2f231a" strokeWidth=".85" strokeLinejoin="round">
      {cells.map((c,i) => <g key={i} transform={'translate('+c.at.join(' ')+')'} fill={palette[c.item]}
        opacity={c.item==='dirt' ? .56 : 1}>
        <title>{humanize(c.item)} · {position(location(order,c.along,c.right,c.y))}</title>
        <Tile cell={c}/>
      </g>)}
    </svg>
    <div className="row spread"><small>Start on the left</small><small className="row lane">
      {order.kind==='bridge' ? 'Level banks at both ends' : <><MoveDownRight size={13}/>Access · {humanize(plan.right)}</>}</small></div>
  </div>;
}

export function SiteWork({monitor:m, request,close}: {
  monitor: Monitor;request:Extract<Action,{type:'works'}>;close:()=>void;
}) {
  const [world] = useState(()=>worldScope(m.data));
  const [error, fail] = useState('');
  const [draft, set] = useState({ agent:request.agent,kind:WorkKind.parse(request.kind),direction:Bearing.parse(request.direction),
    x:String(request.x), y:String(request.y), z:String(request.z), length:String(request.length) });
  const idle=districtBuilders(m.data,m.agents);
  const worker=idle.find(a=>a.alias===draft.agent);
  const fixed=draft.kind==='workshop';
  const wide=draft.kind==='porch'||draft.kind==='balcony';
  const valid=WorkPlan.safeParse({...draft,length:fixed ? 3 : Number(draft.length),
    x:Number(draft.x||NaN), y:Number(draft.y||NaN), z:Number(draft.z||NaN)});
  const order=valid.data;
  const plan=order && sitePlan(order,worker?.inventory);
  const conflict=order&&occupiedBy(m.data,order);
  const disabled=!order || !worker || !!conflict || !m.canSend || m.data?.stopped || worldScope(m.data)!==world;
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!order || disabled) return;
    fail('');
    try {await m.perform({type:'works',...order}); close();}
    catch(reason) {fail(reason instanceof Error ? reason.message : 'Could not deliver the order.');}
  }
  return <Modal title="Assign site work" busy={m.busy} close={close}>
    <form className="site-work" onSubmit={e=>void submit(e)}>
      <div className="site-fields">
        <div className="form-pair">
          <label>Builder<select value={draft.agent} onChange={e=>set({...draft,agent:e.target.value})}>
            {!worker && <option value={draft.agent} disabled>{draft.agent} · Unavailable</option>}
            {idle.map(a=><option key={a.alias} value={a.alias}>{a.alias}{a.state==='idle'?'':' · regroup'}</option>)}
          </select></label>
          <label>Work<select value={draft.kind} onChange={e=>{
            const kind=WorkKind.parse(e.target.value);
            const length=(kind==='porch'||kind==='balcony') && draft.length!=='7'?'5':draft.length;
            set({...draft,kind,length});
          }}>{WorkKind.options.map(k=><option key={k} value={k}>{humanize(k)}</option>)}</select></label>
        </div>
        <div className="form-pair">
          <label>Direction<select value={draft.direction} onChange={e=>set({...draft,direction:Bearing.parse(e.target.value)})}>
            {Bearing.options.map(b=><option value={b} key={b}>{humanize(b)}</option>)}</select></label>
          <label>Length · blocks{wide ? <select value={draft.length} onChange={e=>set({...draft,length:e.target.value})}>
            <option>5</option><option>7</option></select>
            : <input type="number" min={1} max={12} required readOnly={fixed} value={fixed?'3':draft.length}
              onChange={e=>set({...draft,length:e.target.value})}/>}</label>
        </div>
        <div className="site-origin row spread">
          <h3>Start · feet height</h3>
          <button type="button" className="more" disabled={worker?.x==null||worker.y==null||worker.z==null}
            onClick={()=>worker && set({...draft,x:String(Math.floor(worker.x!)),y:String(Math.floor(worker.y!)),z:String(Math.floor(worker.z!))})}>
            <Crosshair size={14}/>Use builder position</button>
        </div>
        <div className="work-point">{(['x','y','z'] as const).map(axis => <label key={axis}>{axis.toUpperCase()}
          <input type="number" value={draft[axis]} required onChange={e=>set({...draft,[axis]:e.target.value})}
            min={axis==='y'?-64:-29999999} max={axis==='y'?319:29999999}/></label>)}</div>
        <div className="site-access">
          <h3>Access</h3>
          <p>{descriptions[draft.kind]}</p>
          {order && plan && <>
            {order.kind==='balcony' ? <p>Include two clear lanes to the {plan.right}. The entire {order.length} × 5 site must be visible, level and clear from Y {order.y} to {order.y+3}.</p>
              : order.kind!=='bridge' && <p>Keep one clear lane to the {plan.right} of the work. The builder needs a visible starting surface.</p>}
            <div className="row spread"><small>Row end</small><code>{position(plan.end)}</code></div>
            {plan.entrance && <div className="row spread"><small>Ladder base</small><code>{position(plan.entrance)}</code></div>}
            {order.kind==='bridge' && <div className="row spread"><small>Far bank</small><code>{position(location(order,order.length,0))}</code></div>}
          </>}
        </div>
      </div>
      <div className="site-summary">
        {order && plan ? <>
          <Layout order={order} plan={plan}/>
          <div className="site-supplies">
            <h3><PackageOpen size={16}/>Estimated supplies</h3>
            <table><thead><tr><th>Item</th><th>Need</th><th>{draft.agent} has</th></tr></thead>
              <tbody>{plan.requirements.map(r=><tr key={r.item}>
                <td><i className="swatch" style={{background:palette[r.item]}}/>{materials[r.item]}</td>
                <td>{r.required}</td><td className={r.carried!=null && r.carried<r.required?'shortage':''}>{r.carried??'—'}</td>
              </tr>)}</tbody></table>
            <small>Counts use the last inventory report. The server checks item condition, access and protection.</small>
          </div>
        </> : <p role="alert">Enter valid whole coordinates and a supported length to view the layout.</p>}
      </div>
      {conflict&&<div role="alert" className="alert">This site overlaps {conflict.name}. Choose a different row or wait for the crew to finish.</div>}
      {(error || !worker) && <div className="alert" role="alert">{error || 'Choose a free builder or one who can regroup.'}</div>}
      <div className="actions"><button type="button" disabled={m.busy} onClick={close}>Cancel</button>
        <button type="submit" disabled={disabled} className="primary">Assign site work<ArrowRight size={14}/></button></div>
    </form>
  </Modal>;
}
