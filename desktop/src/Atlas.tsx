import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import type { Bounds, Trail } from './areas';
import { districtCells, ongoing } from './district';
import { Archive, Crosshair, Grid2X2, House, Minus, Plus, Scan, Shield, X } from 'lucide-react';
import { dateTime, humanize, position, type Agent, type Chest, type Snapshot } from './data';
import { colorOf, fit, labels, zoomAt, type Point, type View } from './mapMath';
import { row, surfaceAt, surfaceIndex, surfaceTexture } from './mapSurface';
import { hue, Mark, Mountain } from './ui';

interface Props {
  data: Snapshot | null;
  full?: boolean;
  inspect: (alias: string) => void;
  plan?:{
    panel:ReactNode; bounds:Bounds|undefined; house:Bounds|undefined; focus:Bounds|undefined; anchors:Point[];
    paths:Trail[]; active:Point[]; picking:boolean; choose:(point:Point)=>void;
  }|undefined;
}
function location(agent: Agent): agent is Agent & Point {
  return agent.online && agent.x !== undefined && agent.z !== undefined;
}

function ChestRecord({ chest, close }: { chest: Chest; close: () => void }) {
  const items = Object.entries(chest.items).sort(([a], [b]) => a.localeCompare(b));
  const reserved = Object.entries(chest.reserved ?? {});
  return <section className="chest-detail panel" aria-label="Storage record">
    <div className="row spread"><h3><Archive size={15}/>{humanize(chest.kind ?? 'chest')} <small className="mono">{position(chest)}</small></h3>
      <button className="icon" aria-label="Close storage record" onClick={close}><X/></button></div>
    <small>{chest.crew ? 'Crew' : 'Observed'} · {dateTime(chest.observedAt)}</small>
    {items.length || reserved.length ? <dl className="facts">{items.map(([name, count]) =>
      <div key={name}><dt>{humanize(name)}</dt><dd className="mono">{count}
        {!!chest.available?.[name] && <small> · {chest.available[name]} shared</small>}</dd></div>)}
      {reserved.map(([name, count]) =>
        <div key={'reserved:' + name}><dt>{humanize(name)}</dt><dd className="mono">{count} · reserved</dd></div>)}</dl>
      : <p>{chest.opened === false ? 'Awaiting first inspection.' : 'Empty at last observation.'}</p>}
    {chest.crew && chest.opened && !chest.fresh && <p>Contents need another check.</p>}
  </section>;
}

export function Atlas({ data, full = false, inspect, plan }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const drag = useRef<{ x: number; y: number; view: View } | null>(null);
  const [size, resize] = useState({ width: 500, height: 320 });
  const [manual, move] = useState<View | null>(null);
  const [pointer, hover] = useState<Point | null>(null);
  const [zones, showZones] = useState(full);
  const [chunks, showChunks] = useState(false);
  const [structures, showStructures] = useState(true);
  const [chosen, choose] = useState('');
  const [filter, search] = useState('');
  const { width, height } = size;
  const centerOn=plan?.focus;
  useEffect(()=>{
    if(centerOn) move(fit([centerOn.a,centerOn.b],width,height));
  },[centerOn,width,height]);
  const agents = useMemo(() => data?.agents.filter(location)
    .filter(agent => agent.dimension === undefined || agent.dimension === data.dimension) ?? [], [data]);
  const cells = useMemo(() => new Map(data?.terrain.map(cell => [cell.x + '/' + cell.z, cell])), [data]);
  const tiles = useMemo(() => surfaceIndex(data?.surface), [data?.surface]);
  const texture = useMemo(() => surfaceTexture(tiles, data?.surface?.colors ?? []), [tiles, data?.surface]);
  const extent = useMemo(() => tiles.size ? Array.from(tiles.values()).flatMap(t =>
    [t, { x: t.x + 15, z: t.z + 15 }]) : data?.terrain ?? [], [tiles, data]);
  const markers = useMemo(() => [...cells.values()].filter(c => /chest|furnace|crafting_table|barrel|_ore$/.test(c.block)), [cells]);
  const areas = data?.protectedAreas.filter(a => a.dimension === data.dimension) ?? [];
  const chests = full ? data?.storage?.filter(c => c.dimension === data.dimension) ?? [] : [];
  const selected = chests.find(c => position(c) === chosen);
  const matches = filter.trim() ? chests.filter(c => [...Object.keys(c.items), ...Object.keys(c.reserved ?? {})].some(item =>
    humanize(item).toLowerCase().includes(filter.trim().toLowerCase().replaceAll('_', ' ')))) : chests;
  const buildings = data?.buildings ?? [];
  const jobs=useMemo(()=>data?.projects?.filter(job=>ongoing(job)||job.status==='blocked')
    .map(job=>({job,points:districtCells(job)}))??[],[data?.projects]);
  const available = extent.length > 0 || agents.length > 0 || chests.length > 0 || buildings.length > 0 || !!jobs.length;
  const bounds = structures && full || !cells.size && !agents.length && !chests.length
    ? buildings.flatMap(b => [b, { x: b.x + b.width, z: b.z + b.depth }]) : [];
  const view = manual ?? fit([...extent, ...agents, ...chests, ...bounds, ...jobs.map(({job})=>job)], width, height);
  const { x, z, zoom } = view;
  const px = (coordinate: number) => (coordinate - x) * zoom + width / 2;
  const pz = (coordinate: number) => (coordinate - z) * zoom + height / 2;
  const pins = agents.map(agent => ({ x: px(agent.x), y: pz(agent.z), alias: agent.alias, agent }))
    .filter(pin => pin.x > 0 && pin.x < width && pin.y > 0 && pin.y < height);
  const tags = labels(pins, width, height);
  const sight = pointer && cells.get(pointer.x + '/' + pointer.z);
  const top = pointer && surfaceAt(tiles, pointer);
  const at = !texture || top && sight?.y === top.y ? sight : top;
  const over = pointer && structures && buildings.findLast(b =>
    pointer.x >= b.x && pointer.x < b.x + b.width && pointer.z >= b.z && pointer.z < b.z + b.depth);

  useEffect(() => {
    const observer = new ResizeObserver(([entry]) => {
      if (entry) resize({ width: entry.contentRect.width, height: entry.contentRect.height });
    });
    observer.observe(box.current!);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    const element = canvas.current;
    if (!element) return;
    const ctx = element.getContext('2d');
    if (!ctx) return;
    const factor = Math.min(window.devicePixelRatio || 1, 2);
    element.width = Math.round(width * factor);
    element.height = Math.round(height * factor);
    ctx.scale(factor, factor);
    ctx.fillStyle = '#151a1c';
    ctx.fillRect(0, 0, width, height);
    if (texture) {
      // Round shared edges once in physical pixels so fractional zoom and
      // Windows display scaling cannot leave a crack between adjacent chunks.
      ctx.save();
      ctx.resetTransform();
      ctx.imageSmoothingEnabled = false;
      for (const { x, z, slot } of tiles.values()) {
        const left = Math.round(px(x) * factor), right = Math.round(px(x + 16) * factor);
        const top = Math.round(pz(z) * factor), bottom = Math.round(pz(z + 16) * factor);
        if (right <= 0 || left >= element.width || bottom <= 0 || top >= element.height) continue;
        ctx.drawImage(texture, slot % row * 16, Math.floor(slot / row) * 16, 16, 16,
          left, top, right - left, bottom - top);
      }
      ctx.restore();
    } else for (const c of cells.values()) {
      const left = Math.floor(px(c.x)), top = Math.floor(pz(c.z));
      if (left < -zoom || left > width || top < -zoom || top > height) continue;
      const w = Math.ceil(px(c.x + 1)) - left, h = Math.ceil(pz(c.z + 1)) - top;
      ctx.fillStyle = colorOf(c.block);
      ctx.fillRect(left, top, w, h);
      const north = cells.get(c.x + '/' + (c.z - 1));
      const slope = north ? c.y - north.y : 0;
      const shade = Math.max(-.28, Math.min(.19, slope * .12 + Math.sin(13 * c.x + 83 * c.z) * .04));
      ctx.fillStyle = shade > 0 ? 'rgba(255,246,218,' + shade + ')' : 'rgba(7,12,20,' + -shade + ')';
      ctx.fillRect(left, top, w, h);
    }
    const grid = zoom * (chunks ? 16 : 2 ** Math.ceil(Math.log2(42 / zoom)));
    ctx.fillStyle = chunks ? '#e2edf533' : '#c5cfce13';
    for (let u = px(0) % grid; u < width; u += grid) ctx.fillRect(Math.round(u), 0, 1, height);
    for (let v = pz(0) % grid; v < height; v += grid) ctx.fillRect(0, Math.round(v), width, 1);
    if (structures) for (const b of data?.buildings ?? []) {
      const rect = [px(b.x), pz(b.z), b.width * zoom, b.depth * zoom] as const;
      ctx.fillStyle = b === over ? '#f1ce9060' : '#e8bc772c';
      ctx.fillRect(...rect);
      ctx.strokeStyle = '#f2d09b'; ctx.lineWidth = b === over ? 2.5 : 1.5;
      ctx.strokeRect(...rect);
    }
    const project = data?.project;
    if (project && !project.status.startsWith('built ') && project.x != null && project.z != null && project.blocks.length) {
      const w = 1 + Math.max(...project.blocks.map(block => block.x));
      const d = 1 + Math.max(...project.blocks.map(block => block.z));
      ctx.fillStyle = '#e5af6830';
      ctx.strokeStyle = '#f8d4a0';
      ctx.lineWidth = 1.5;
      ctx.setLineDash([4, 2]);
      ctx.fillRect(px(project.x), pz(project.z), w * zoom, d * zoom);
      ctx.strokeRect(px(project.x), pz(project.z), w * zoom, d * zoom);
    }
    if (zones) {
      for (const area of data?.protectedAreas ?? []) {
        if (area.dimension !== data?.dimension) continue;
        const rect = [px(area.minX), pz(area.minZ), (area.maxX - area.minX + 1) * zoom, (area.maxZ - area.minZ + 1) * zoom] as const;
        ctx.fillStyle = '#e5af680d'; ctx.fillRect(...rect);
        ctx.strokeStyle = '#eabe78'; ctx.lineWidth = 1.3;
        ctx.setLineDash([5, 4]); ctx.strokeRect(...rect);
      }
    }
    if (plan) {
      ctx.setLineDash([]);
      if(plan.bounds) {
        const {a,b}=plan.bounds;
        const rect=[px(a.x),pz(a.z),(b.x-a.x+1)*zoom,(b.z-a.z+1)*zoom] as const;
        ctx.fillStyle='#80e1d41f';ctx.fillRect(...rect);
        ctx.lineWidth=2;ctx.strokeStyle='#80e1d4';ctx.strokeRect(...rect);
      }
      if(plan.house) {
        const {a,b}=plan.house;
        const left=px(a.x),top=pz(a.z),w=(b.x-a.x+1)*zoom,h=(b.z-a.z+1)*zoom;
        ctx.fillStyle='#ffc26c45';ctx.fillRect(left,top,w,h);
        ctx.strokeStyle='#ffda93';ctx.lineWidth=2;ctx.strokeRect(left+1,top+1,w-2,h-2);
        ctx.fillStyle='#ffda93';ctx.fillRect(left+w/2-6,top-3,12,6);
      }
      const mark=(p:Point,color:string,size:number)=>{
        const d=Math.max(zoom,size);
        ctx.fillStyle=color;ctx.fillRect(px(p.x+.5)-d/2,pz(p.z+.5)-d/2,d,d);
      };
      for(const path of plan.paths) {
        const done=new Set(path.checked);
        path.points.forEach((p,i)=>mark(p,done.has(i)?'#82979b':path.kind==='road'?'#ffc178':path.kind==='bridge'?'#7cddff':'#ab9dff',2));
      }
      for(const p of plan.active) mark(p,'#fffce8',4);
      for(const p of plan.anchors) {
        ctx.beginPath();ctx.arc(px(p.x+.5),pz(p.z+.5),Math.max(5,zoom/2),0,2*Math.PI);
        ctx.lineWidth=5;ctx.strokeStyle='#163436';ctx.stroke();
        ctx.lineWidth=2;ctx.strokeStyle='#8efff1';ctx.stroke();
      }
    }
    ctx.setLineDash([]);
    if(full&&structures) for(const {job,points} of jobs) {
      const start=points[0]!,end=points.at(-1)!;
      ctx.lineWidth=2;
      ctx.strokeStyle=job.status==='blocked'?'#ff9481':'#75e2b4';
      const w=Math.max(6,zoom*(1+Math.abs(start.x-end.x))),h=Math.max(6,zoom*(1+Math.abs(start.z-end.z)));
      ctx.strokeRect(px((start.x+end.x+1)/2)-w/2,pz((start.z+end.z+1)/2)-h/2,w,h);
    }
    if (at) { ctx.setLineDash([]); ctx.strokeStyle = '#ffdfa1'; ctx.strokeRect(px(at.x), pz(at.z), zoom, zoom); }
  }, [cells, tiles, texture, data, width, height, x, z, zoom, zones, structures, chunks, at, over, available,plan,jobs,full]);

  useEffect(() => {
    const surface = canvas.current;
    if (!surface) return;
    function wheel(event: WheelEvent) {
      event.preventDefault();
      const rect = surface!.getBoundingClientRect();
      move(zoomAt(view, Math.exp(-event.deltaY * .002), event.clientX - rect.left - width / 2, event.clientY - rect.top - height / 2));
    }
    surface.addEventListener('wheel', wheel, { passive: false });
    return () => surface.removeEventListener('wheel', wheel);
  }, [view, available, width, height]);

  const focus = (p: Point) => move({ x: p.x, z: p.z, zoom: Math.max(16, zoom) });
  function showChest(c: Chest) {
    choose(position(c));
    focus({ x: c.x + .5, z: c.z + .5 });
  }

  return <div className={full ? 'atlas-layout'+(plan?' planning':'')+(plan?.picking?' picking':'') : ''}>
    <div ref={box} className={'atlas' + (full ? ' full' : '')}>
      {!available ? <><Mountain /><div className="atlas-caption"><strong>No surveyed terrain</strong>
        <span>{data ? 'No visible ground or agent positions in this update.' : 'The map fills in as agents explore.'}</span></div></>
        : <>
        <canvas ref={canvas} tabIndex={0} aria-label={'Terrain map. Drag or use arrow keys to pan. Use plus and minus to zoom.'+
          (plan?.picking?' Click a block or press Enter to select the center.':'')}
          onPointerDown={event => {
            drag.current = { x: event.clientX, y: event.clientY, view };
            event.currentTarget.setPointerCapture(event.pointerId);
          }}
          onPointerUp={event => {
            const start=drag.current;drag.current=null;
            if(plan?.picking && start && event.button===0 && Math.hypot(event.clientX-start.x,event.clientY-start.y)<4) {
              const r=event.currentTarget.getBoundingClientRect();
              // The sidebar can resize the canvas one frame before ResizeObserver delivers the new size.
              plan.choose({ x:Math.floor(start.view.x+((start.x-r.left)/r.width-.5)*width/start.view.zoom),
                z:Math.floor(start.view.z+((start.y-r.top)/r.height-.5)*height/start.view.zoom) });
            }
          }}
          onPointerCancel={() => { drag.current = null; }}
          onPointerLeave={() => hover(null)}
          onPointerMove={event => {
            const from = drag.current;
            if (from) {
              move({ zoom: from.view.zoom, x: from.view.x - (event.clientX - from.x) / from.view.zoom,
                z: from.view.z - (event.clientY - from.y) / from.view.zoom });
            } else {
              hover({ x: Math.floor(x + (event.nativeEvent.offsetX - width / 2) / zoom), z: Math.floor(z + (event.nativeEvent.offsetY - height / 2) / zoom) });
            }
          }}
          onKeyDown={event => {
            if(plan?.picking && event.key==='Enter') {event.preventDefault();plan.choose({x:Math.floor(x),z:Math.floor(z)});}
            const dx = Number(event.key === 'ArrowRight') - Number(event.key === 'ArrowLeft');
            const dz = Number(event.key === 'ArrowDown') - Number(event.key === 'ArrowUp');
            if (dx || dz) { event.preventDefault(); move({ ...view, x: x + dx * 50 / zoom, z: z + dz * 50 / zoom }); }
            if (['+', '='].includes(event.key)) move(zoomAt(view, 1.4));
            if (event.key === '-') move(zoomAt(view, 1 / 1.4));
          }} />
        <svg className="pin-lines" width={width} height={height} aria-hidden="true">
          {pins.map(({ agent, x, y }, i) => <g key={agent.alias} stroke="#121315">
            <path d={`M${x},${y} L${tags[i]!.x},${tags[i]!.y}`} strokeWidth="1.2" />
            <circle cx={x} cy={y} r="4.5" fill={hue(agent.slot)} strokeWidth="1.6"/>
          </g>)}
        </svg>
        {!plan&&matches.map(c => {
          const left = px(c.x + .5), top = pz(c.z + .5);
          if (left < 0 || left > width || top < 0 || top > height) return null;
          return <button className="chest-pin" key={position(c)} style={{ left, top }}
            aria-label={'Inspect ' + (c.kind ?? 'chest') + ' at ' + position(c)} aria-pressed={selected === c} onClick={() => showChest(c)}>
            <Archive size={13}/>
          </button>;
        })}
        {!plan&&pins.map(({ agent }, i) => <button key={agent.alias} className="pin" onClick={() => inspect(agent.alias)}
          title={agent.alias + ' · ' + position(agent)}
          style={{ left: tags[i]!.x, top: tags[i]!.y, color: hue(agent.slot) }}>{agent.alias}</button>)}
        <div className="north"><span>N</span><svg width="18" height="19" viewBox="0 0 18 19" aria-hidden="true">
          <path fill="#ece2c9" d="M9 1l7 16-7-4-7 4z" /><path fill="#9d8c69" d="M9 1l7 16-7-4z"/></svg></div>
        <div className="tools">
          <button className="icon" aria-label="Zoom in" onClick={() => move(zoomAt(view, 1.4))} disabled={zoom >= 96}><Plus /></button>
          <button className="icon" aria-label="Zoom out" onClick={() => move(zoomAt(view, 1 / 1.4))} disabled={zoom <= .125}><Minus /></button>
          <button className="icon" aria-label="Fit map" onClick={() => move(null)}><Scan /></button>
        </div>
        <div className="map-readout">{over && over.name + ' · '}{at ? humanize(at.block) + ' · ' + position(at) : 'X ' + Math.floor(pointer?.x ?? x) + '   Z ' + Math.floor(pointer?.z ?? z)}
          {chunks && pointer && ' · Chunk ' + (pointer.x >> 4) + ', ' + (pointer.z >> 4)}</div>
        {!plan&&selected && <ChestRecord chest={selected} close={() => choose('')}/>}
      </>}
    </div>
    {full && <div className="map-index">
      {plan?plan.panel:<>
      <h3>Map layers</h3>
      <div className="legend">{['Grass', 'Leaves', 'Stone', 'Water', 'Sand', 'Log'].map(name =>
        <span key={name}><i style={{ backgroundColor: colorOf(name.toLowerCase()) }} />{name}</span>)}</div>
      {texture && <label className="row"><Grid2X2 size={16}/>Chunk borders
        <input type="checkbox" checked={chunks} onChange={() => showChunks(!chunks)} /></label>}
      <label className="row"><Shield size={16} />Protected areas ({areas.length})
        <input type="checkbox" checked={zones} onChange={() => showZones(!zones)} /></label>
      {!!areas.length && areas.map((a, i) => <button key={i} className="location" onClick={() =>
        move(fit([{ x: a.minX, z: a.minZ }, { x: a.maxX, z: a.maxZ }], width, height))}>
        <span>Area {i + 1}</span><small>{a.minX}, {a.minZ}</small><Crosshair size={14} /></button>)}
      {data?.project && !data.project.status.startsWith('built ') && data.project.x != null && data.project.z != null &&
        <button className="location" onClick={() => focus({ x: data.project!.x!, z: data.project!.z! })}>
          <span>{data.project.name} plan</span><Crosshair size={14} /></button>}
      {!!buildings.length && <>
        <label className="row"><House size={16}/>Buildings ({buildings.length})
          <input type="checkbox" checked={structures} onChange={() => showStructures(!structures)}/></label>
        {buildings.map((b,i) => <button key={i} className="location"
          title={b.blocks + ' blocks · ' + b.workers.join(', ')}
          onClick={() => { showStructures(true); focus({ x: b.x + b.width / 2, z: b.z + b.depth / 2 }); }}>
          <span>{b.name}</span><small>{b.x}, {b.z}</small><Crosshair size={14}/></button>)}
        <p>Recorded at completion. Later changes may affect the building.</p>
      </>}
      {!!jobs.length&&<><h3>Open and blocked · {jobs.length}</h3>
        {jobs.map(({job,points})=><button key={job.id} className="location" title={job.detail||job.status}
          onClick={()=>{showStructures(true);move(fit(points,width,height));}}>
          <span>{job.name}</span><small>{job.status==='blocked'?'Blocked':job.completed+' / '+job.total}</small><Crosshair size={14}/></button>)}</>}
      <h3>Agents · {agents.length}</h3>
      {agents.map(agent => <button key={agent.alias} className="location" onClick={() => focus(agent)}>
        <Mark slot={agent.slot} /><span>{agent.alias}</span><Crosshair size={14} /></button>)}
      {!!chests.length && <>
        <h3>Storage · {matches.length}</h3>
        <input type="search" placeholder="Find stored item" aria-label="Find stored item"
          value={filter} onChange={e => { search(e.currentTarget.value); choose(''); }}/>
        {!matches.length && <p>No matching items.</p>}
        {matches.map(c => <button key={position(c)} className="location" aria-pressed={selected === c} onClick={() => showChest(c)}>
          <Archive size={14}/><span className="mono">{position(c)}</span><small>{humanize(c.kind ?? 'chest')}</small><Crosshair size={14}/>
        </button>)}
        <p>Contents can change after an observation.</p>
      </>}
      <h3>Discoveries · {markers.length}</h3>
      {markers.slice(0, 80).map(c => <button key={position(c)} className="location" onClick={() => focus({ x: c.x + .5, z: c.z + .5 })}>
        <span>{humanize(c.block)}</span><small>{position(c)}</small><Crosshair size={14} /></button>)}
      <p>{markers.length > 80 ? 'Showing the first 80 locations. ' : ''}{texture
        ? 'The map shows the last known surface of explored chunks. Discoveries come from direct sightings and may be underground.'
        : 'Only observed terrain appears here. Unsurveyed areas stay dark.'}</p>
      </>}
    </div>}
  </div>;
}
