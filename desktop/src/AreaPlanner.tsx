import { useMemo, useState } from 'react';
import { Crosshair, Focus, MapPinned, Pencil, Plus, Trash2 } from 'lucide-react';
import { Atlas } from './Atlas';
import { Bearing, humanize, type SiteOrder } from './data';
import type { Monitor } from './monitor';
import type { Ask } from './Controls';
import type { Point } from './mapMath';
import { sitePlan } from './works';
import { districtBuilders, districtCells, ongoing } from './district';
import { areaCenter, areaSize, containsPlot, fieldsFor, footprint, HouseSize, parseSize, plotText,
  studioSize, type HouseAnchor } from './houseSize';
import { HouseSizeEditor } from './HouseSizeEditor';
import { approaches, besideWalls, crossings, footbridge, within } from './areas';
import { Area, areaKey, bounds, buildingAccess, connection, depthOf, inside, observed, perimeter,
  phaseOrder, phases, readAreas, reviewed, sideLimit, widthOf, writeAreas, type Bounds, type Trail } from './areas';
import './areas.css';

type Props = {m:Monitor; inspect:(alias:string)=>void; initiallyOpen:boolean; ask:Ask; design:(point:HouseAnchor)=>void};
type Mode = 'new'|'edit'|'plans'|'road'|'wall'|'bridge'|'studio';
const fields={a:'First corner',b:'Opposite corner',from:'From',to:'To',focus:'House center'};
type Field=keyof typeof fields;
type Pair={x:string;z:string};
const pair=(p?:Point):Pair=>({x:p?String(p.x):'',z:p?String(p.z):''});
const parse=({x,z}:Pair):Point|undefined=>[x,z].every(v=>/^-?\d{1,8}$/.test(v) && Math.abs(+v)<30_000_000)?{x:+x,z:+z}:undefined;
const coords=(p:Point)=>p.x+', '+p.z;
const size=(area:Bounds)=>widthOf(area)+' × '+depthOf(area);
function openCatalog(id:string|null) {
  try {return {items:readAreas(id?localStorage.getItem(id):null),failed:false};}
  catch {return {items:[],failed:true};}
}

// App keys this component by world, dimension and file/live source.
export function WorldMap({m,inspect,initiallyOpen,ask,design}:Props) {
  const d=m.data, storage=d&&!m.file?areaKey(d):null;
  const [initial]=useState(()=>openCatalog(storage));
  const [items,setItems]=useState(initial.items);
  const [open,toggle]=useState(initiallyOpen);
  const [index,select]=useState(0);
  const selected=items[index];
  const [mode,setMode]=useState<Mode>(selected?'plans':'new');
  const [name,rename]=useState('');
  const [focus,fit]=useState<Bounds|undefined>(initiallyOpen?selected:undefined);
  const [positions,set]=useState({a:pair(),b:pair(),from:pair(),to:pair(),focus:pair()});
  const [shape,resize]=useState(()=>fieldsFor(7));
  const [pick,aim]=useState<Field|undefined>(selected?undefined:'a');
  const [gate,face]=useState<SiteOrder['direction']>('south');
  const [route,show]=useState(0);
  const [cursor,seek]=useState(0);
  const [error,fail]=useState('');
  const [deleting,confirm]=useState<'area'|'route'>();
  const path=selected?.trails[route];
  const survey=open&&(mode==='plans'||mode==='road'||mode==='wall'||mode==='bridge');
  const base=useMemo(()=>survey&&d?observed(d):undefined,[survey,d]);
  const kind=mode==='plans'?path?.kind:mode;
  const ground=useMemo(()=>base&&selected&&(kind==='road'||kind==='bridge')?
    besideWalls(selected,base):base,[base,selected,kind]);
  const edit=mode==='new'||mode==='edit';
  const a=parse(positions.a), b=parse(positions.b);
  const area=edit?(a&&b?bounds(a,b):undefined):selected;
  const plotSize=parseSize(shape), plotCenter=parse(positions.focus);
  const house=mode==='studio'&&plotCenter&&plotSize?footprint(plotCenter,plotSize):undefined;
  const fits=!!(selected&&house&&containsPlot(selected,house));
  const fullSize=selected&&HouseSize.safeParse(areaSize(selected)).data;
  const from=parse(positions.from),to=parse(positions.to);
  const points=edit?[a,b]:mode==='road'||mode==='bridge'?[from,to]:mode==='studio'?[parse(positions.focus)]:
    mode==='plans'?path?.banks??[]:[];
  const choices=mode==='bridge'&&selected&&ground&&from?crossings(selected,from,ground):[];
  const homes=selected && mode==='road' && ground ? (d?.buildings??[]).flatMap(b=>{
    const access=buildingAccess(b,selected,ground);
    return access?[{name:b.name,access}]:[];
  }):[];
  if(selected&&mode==='road') homes.push(...approaches(selected));
  const jobs=area&&!edit?d?.projects?.filter(job=>ongoing(job)&&districtCells(job).some(p=>inside(area,p)))??[]:[];
  const runs=useMemo(()=>path&&ground&&mode==='plans'?phases(path,ground):[],[path,ground,mode]);
  const current=Math.max(0,runs.findIndex(r=>r.indices.includes(cursor))), run=runs[current];
  const candidate=run&&districtBuilders(d,m.agents).flatMap(person=>{
    if(person.dimension!==d?.dimension) return [];
    const order=phaseOrder(run,person.alias);
    if(!order) return [];
    const len=Math.hypot((person.x??0)-order.x,(person.z??0)-order.z);
    const stocked=sitePlan(order,person.inventory).requirements.every(r=>(r.carried??0)>=r.required);
    return [{order,stocked,len}];
  }).sort((a,b)=>Number(b.stocked)-Number(a.stocked)||a.len-b.len)[0];
  const inProgress=run&&path&&jobs.find(job=>districtCells(job).some(p=>run.indices.some(i=>coords(p)===coords(path.points[i]!))));
  const unavailable=inProgress?'Assigned to '+inProgress.name+'.':!storage?'Live world required to send orders.':d?.dimension!=='minecraft:overworld'?'Site work requires the Overworld.':
    d.stopped?'Resume the agents to send orders.':!m.canSend?'Waiting for a live server connection.':
    !candidate?'Waiting for a free builder.':'';

  function save(next:Area[]) {
    try {
      const text=writeAreas(next);
      if(storage&&!initial.failed) localStorage.setItem(storage,text);
      setItems(next);fail('');confirm(undefined);return true;
    } catch {fail('Could not save this plan. Check the size, area limits and local storage.');return false;}
  }
  function change(updated:Area) {return save(items.map((item,i)=>i===index?updated:item));}
  function openArea(i:number,item:Area|undefined) {
    select(i);show(0);seek(0);fit(item?{...item}:undefined);confirm(undefined);fail('');
    setMode(item?'plans':'new');aim(item?undefined:'a');
    if(!item) {rename('');set({...positions,a:pair(),b:pair()});}
  }
  function start(next:Mode) {
    setMode(next);confirm(undefined);fail('');
    aim(next==='road'||next==='bridge'?'from':next==='new'?'a':undefined);
    if(next==='plans') return;
    rename(next==='edit'?selected?.name??'':'');
    if(next==='studio'&&selected) {
      resize(fieldsFor(selected.plot??fullSize??7));
      fit({...selected});
    }
    set({a:pair(next==='edit'?selected?.a:undefined),b:pair(next==='edit'?selected?.b:undefined),
      focus:pair(selected&&!selected.plot?areaCenter(selected):selected?.focus),from:pair(),to:pair()});
  }
  function storeArea() {
    if(!area||!name.trim()) return fail('Name the area and pick two corners.');
    if(widthOf(area)>sideLimit||depthOf(area)>sideLimit) return fail('Each side can span up to '+sideLimit+' blocks.');
    const old=mode==='edit'?selected:undefined;
    if(old?.trails.some(t=>!within(area,t))) return fail('Keep the saved routes and their banks inside the new boundary.');
    const plot=old?.plot&&containsPlot(area,footprint(old.focus,old.plot))?old.plot:undefined;
    const next={...area,name:name.trim(),trails:old?.trails??[],plot,focus:old&&plot?old.focus:areaCenter(area)};
    if(old?change(next):save([...items,next])) openArea(old?index:items.length,next);
  }
  function place(field:Field,p:Point) {
    set({...positions,[field]:pair(p)});aim(field==='a'?'b':field==='from'?'to':undefined);fail('');
  }
  function add(kind:Trail['kind']) {
    if(!selected||!ground) return;
    try {
      if(kind!=='wall' && (!from||!to)) return fail(kind==='bridge'?'Select both banks.':'Pick both ends of the path.');
      const label=kind==='wall'?'Town wall · '+gate+' gate':humanize(kind==='road'?'path':kind)+' '+coords(from!)+' → '+coords(to!);
      const trail:Trail=kind==='bridge'?footbridge(selected,from!,to!,ground,name.trim()||label):
        {kind,points:kind==='wall'?perimeter(selected,gate):connection(selected,from!,to!,ground),name:name.trim()||label,checked:[]};
      const line=trail.points;
      if(kind==='wall') {
        const footprint=new Set(line.map(coords));
        if(selected.trails.some(t=>t.kind!=='wall'&&[...t.points,...(t.banks??[])].some(p=>footprint.has(coords(p)))))
          return fail('This wall crosses a planned route. Move the gate or expand the area.');
      }
      if(selected.trails.some(t=>t.kind===kind&&t.points.length===line.length&&
        (t.points.every((p,i)=>coords(p)===coords(line[i]!))||t.points.every((p,i)=>coords(p)===coords(line.at(-1-i)!)))))
        return fail('This route is already saved. Open Routes to review it.');
      if(change({...selected,trails:[...selected.trails,trail]})) {
        show(selected.trails.length);seek(0);start('plans');
      }
    } catch(e) {fail(e instanceof Error?e.message:'Could not plot this route.');}
  }
  function remove() {
    if(!selected) return;
    if(deleting==='area') {
      const next=items.filter((_,i)=>i!==index);
      if(save(next)) openArea(0,next[0]);
    } else if(deleting==='route'&&change({...selected,trails:selected.trails.filter((_,i)=>i!==route)})) {
      show(0);seek(0);
    }
  }
  function mark() {
    if(!selected||!path||!run) return;
    const changed=reviewed(path,run);
    if(change({...selected,trails:selected.trails.map((t,i)=>i===route?changed:t)})&&!run.checked)
      seek(runs.slice(current+1).find(r=>!r.checked)?.indices[0]??runs.find(r=>r!==run&&!r.checked)?.indices[0]??0);
  }
  function field(id:Field) {
    const label=mode==='bridge'&&id==='from'?'Near bank':mode==='bridge'&&id==='to'?'Far bank':fields[id], raw=positions[id];
    return <div className="area-point">
      <div className="row spread"><b>{label}</b>
        <button title={'Pick '+label+' on map'} aria-pressed={pick===id} onClick={()=>aim(pick===id?undefined:id)}>
          <Crosshair size={13}/>{pick===id?'Picking…':'Pick on map'}</button></div>
      {!!homes.length&&(id==='from'||id==='to')&&<select aria-label={label+' building'} value=""
        onChange={e=>place(id,homes[+e.currentTarget.value]!.access)}>
        <option value="" disabled>Use an approach</option>
        {homes.map(({name,access},i)=><option key={i} value={i}>{name} · {coords(access)}</option>)}
      </select>}
      <div className="row">{(['x','z'] as const).map(axis=><label key={axis}>{axis.toUpperCase()}
        <input aria-label={label+' '+axis.toUpperCase()} type="number" value={raw[axis]} onChange={e=>{
          set({...positions,[id]:{...raw,[axis]:e.currentTarget.value}});aim(undefined);fail('');
        }}/></label>)}</div>
    </div>;
  }
  const title=<label>Name<input maxLength={64} placeholder={edit?'Riverbend':'Optional route name'} value={name} onChange={e=>rename(e.currentTarget.value)}/></label>;
  const panel=<div className="area-editor">
    <div className="row spread"><h3>Saved areas</h3><button disabled={mode==='new'} onClick={()=>start('new')}><Plus size={14}/>New</button></div>
    {initial.failed?<small role="alert">Saved data could not be opened. Changes stay in this view only.</small>:
      !storage?<small>Temporary preview. Open the live world to save areas.</small>:null}
    {!!items.length&&<select aria-label="Saved areas" value={mode==='new'?'':index} onChange={e=>openArea(+e.currentTarget.value,items[+e.currentTarget.value])}>
      {mode==='new'&&<option value="" disabled>New area</option>}
      {items.map((s,i)=><option value={i} key={i}>{s.name} · {coords(s.a)}</option>)}</select>}
    {pick&&<small role="status">Click the map for {fields[pick].toLowerCase()}. Drag to pan or enter X and Z.</small>}
    {edit?<>{title}{field('a')}{field('b')}
      <small>{area?size(area)+' blocks':'Up to '+sideLimit+' blocks per side'}. A saved area is a local plan. It does not reserve the land.</small>
      <div className="row"><button className="primary" onClick={storeArea}>Save area</button>
        {selected&&<button onClick={()=>start('plans')}>Cancel</button>}</div>
    </>:selected&&<>
      <div className="row spread"><small>{size(selected)} blocks</small>
        <button className="icon" aria-label="Center area" onClick={()=>fit({...selected})}><Focus/></button>
        <button className="icon" aria-label="Edit area" onClick={()=>start('edit')}><Pencil/></button>
        <button className="icon" aria-label="Forget area" onClick={()=>confirm('area')}><Trash2/></button></div>
      <div className="area-tabs">{(['plans','road','bridge','wall','studio'] as const).map((id,i)=>
        <button key={id} aria-pressed={mode===id} onClick={()=>start(id)}>{['Routes','Path','Bridge','Wall','House'][i]}</button>)}</div>
      {mode==='road'&&<>{title}{field('from')}{field('to')}
        <small>Follow explored soil around buildings. Climbs of one block are allowed.</small>
        <button className="primary" onClick={()=>add('road')}>Plot path</button></>}
      {mode==='bridge'&&<>{title}{field('from')}
        {!!choices.length&&<div className="row wrap">{choices.map(({direction,end,length})=>
          <button key={direction} onClick={()=>place('to',end)}>{humanize(direction)} · {length} planks</button>)}</div>}
        {field('to')}
        <small>Pick two dry banks at the same height. Leave a straight gap of 1–12 blocks over water or lower ground.</small>
        <button className="primary" onClick={()=>add('bridge')}>Plot bridge</button></>}
      {mode==='wall'&&<>{title}
        <label>Gate side<select value={gate} onChange={e=>face(Bearing.parse(e.currentTarget.value))}>
          {Bearing.options.map(o=><option key={o} value={o}>{humanize(o)}</option>)}</select></label>
        <small>Trace the boundary with cobblestone. Leave a three-block opening and clear space alongside for the crew.</small>
        <button className="primary" onClick={()=>add('wall')}>Plot town wall</button></>}
      {mode==='studio'&&<>
        <HouseSizeEditor value={shape} change={resize}/>
        <div className="row">
          <button disabled={!fullSize} onClick={()=>{if(fullSize)resize(fieldsFor(fullSize));place('focus',areaCenter(selected));}}>Use whole area</button>
          <button onClick={()=>place('focus',areaCenter(selected))}>Center</button>
        </div>
        {field('focus')}
        {house&&<small className="mono">{plotText(house)}</small>}
        {!fits?<small role="alert">Keep the house within the saved boundary. Resize the area if needed.</small>:
          plotSize&&typeof studioSize(plotSize)==='number'?<small>Standard houses use a nearby survey. The crew can rotate or shift the building.</small>:
          <small>North entrance · the gold rectangle is the exact footprint. The crew checks the ground before starting.</small>}
        <button className="primary" disabled={!fits} onClick={()=>{
          if(!plotCenter||!plotSize||!fits) return;
          if(change({...selected,focus:plotCenter,plot:plotSize})) design({...plotCenter,size:plotSize,
            name:selected.name,area:{a:selected.a,b:selected.b}});
        }}>Open Design studio</button></>}
      {mode==='plans'&&(!path||!run?<p>Connect two buildings with a path, outline a town wall or choose a spot for your next house.</p>:<>
        <label>Routes · {selected.trails.length}<select value={route} onChange={e=>{show(+e.currentTarget.value);seek(0);confirm(undefined);}}>
          {selected.trails.map((t,i)=><option key={i} value={i}>{t.name}</option>)}</select></label>
        <div className="row spread"><small>{path.checked.length} / {path.points.length} blocks marked</small>
          <button className="icon" aria-label="Forget route" onClick={()=>confirm('route')}><Trash2/></button></div>
        <label>Phase · highlighted in white<select value={current} onChange={e=>seek(runs[+e.currentTarget.value]!.indices[0]!)}>
          {runs.map((r,i)=><option key={i} value={i}>{i+1} / {runs.length} · {r.order.direction} × {r.order.length}{r.checked?' · marked':r.reason?' · blocked':''}</option>)}
        </select></label>
        <small className="mono">X {run.order.x} · Y {ground?.(path.banks?.[0]??run.order)?.y??'—'} · Z {run.order.z}</small>
        {path.banks&&<small>From {coords(path.banks[0])} to {coords(path.banks[1])} · {path.points.length} planks</small>}
        {!run.checked&&<><small>{inProgress?inProgress.name+' · '+humanize(inProgress.status)+' · '+inProgress.completed+' / '+inProgress.total:
          run.reason||unavailable||(candidate&&candidate.order.agent+
          (candidate.stocked?' has supplies.':' needs '+(path.kind==='road'?'a shovel.':path.kind==='bridge'?'planks.':'cobblestone.')))}</small>
          <button className="primary" disabled={!!unavailable||!candidate}
            onClick={()=>candidate&&ask({type:'works',...candidate.order})}>Review phase</button></>}
        <button onClick={mark}>{run.checked?'Undo check':'Mark phase done'}</button>
        <small>Check progress in game before marking. Marks stay on this map. Each phase requires a separate order.</small>
      </>)}
      {deleting&&<div role="alert"><p>Forget this {deleting}{deleting==='area'?' and all its routes':''}? Built blocks stay in the world.</p>
        <div className="row"><button onClick={remove}>Forget {deleting}</button><button onClick={()=>confirm(undefined)}>Cancel</button></div></div>}
      {!!jobs.length&&<div className="area-work"><h3>Open in this area · {jobs.length}</h3>
        {jobs.map(job=><button key={job.id} className="location" title={job.detail||job.status} onClick={()=>{
          const points=districtCells(job);fit(bounds(points[0]!,points.at(-1)!));
        }}><span>{job.name}</span><small>{job.completed} / {job.total}</small><Crosshair size={13}/></button>)}</div>}
    </>}
    {error&&<small role="alert">{error}</small>}
  </div>;
  return <section className="panel">
    <div className="panel-title"><h2>{d?humanize(d.dimension):'World map'}</h2><small>{d?.surface?.tiles.length
      ?d.surface.tiles.length.toLocaleString()+' chunks · '+(d.surface.tiles.length*256).toLocaleString()+' columns'
      :(d?.terrain.length.toLocaleString()??'—')+' observed columns'}</small>
      <button disabled={!d} aria-pressed={open} onClick={()=>{toggle(!open);if(!open&&selected)fit({...selected});}}>
        <MapPinned size={15}/>{open?'Map layers':'Plan area'+(items.length?' · '+items.length:'')}</button></div>
    <Atlas full data={d} inspect={inspect} plan={open?{panel,bounds:area,house,focus,picking:!!pick,choose:p=>pick&&place(pick,p),
      anchors:points.filter((p):p is Point=>!!p),paths:mode==='new'?[]:selected?.trails??[],
      active:run&&path?run.indices.map(i=>path.points[i]!):[]}:undefined}/>
  </section>;
}
