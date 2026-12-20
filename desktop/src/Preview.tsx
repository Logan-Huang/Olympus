import { tileImage } from './localTiles';
import { lazy, Suspense, useId, useMemo, useRef, useState } from 'react';
import { Box, Boxes, Layers, PanelsTopLeft, RotateCcw, RotateCw } from 'lucide-react';
import { ModelView } from './ModelView';
import { humanize, type Cell, type Project } from './data';
import { previewGeometry, woodTone } from './building';
import { colorOf } from './mapMath';
import { Empty } from './ui';
import './projectScene.css';
import { placedBlocks } from './roomProgress';

const StudioProjectScene = lazy(() => import('./studio/ProjectScene').then(module => ({ default: module.StudioProjectScene })));
type Piece = ReturnType<typeof previewGeometry>['pieces'][number];
const point = (x: number, z: number, y: number) => (x-z)*20 + ',' + (12 + (x+z)*10 - y*22);

function TilePatterns({ id, item }: { id:string; item:string }) {
  const side=tileImage(item);
  if(!side) return null;
  const top=tileImage(item,'end')??side;
  return <>{(['top','left','right'] as const).map(face=>{
    const h=face==='top'?20:22;
    const matrix=face==='top'?'1 .5 -1 .5 0 -10':face==='left'?'1 .5 0 1 -20 0':'1 -.5 0 1 0 10';
    return <pattern id={id+face} key={face} width={20} height={h} patternUnits="userSpaceOnUse"
      patternTransform={'matrix('+matrix+')'}>
      <image href={face==='top'?top:side} width={20} height={h} preserveAspectRatio="none" style={{imageRendering:'pixelated'}}/>
    </pattern>;
  })}</>;
}

function Timber({ tile, x = 0, z = 0, base = 0, width = 1, depth = 1, height = 1 }: {
  tile?: string; x?: number; z?: number; base?: number; width?: number; depth?: number; height?: number;
}) {
  const X = x+width, Z = z+depth, y = base+height;
  const a = point(x,z,y), b = point(X,z,y), c = point(X,Z,y), d = point(x,Z,y);
  const e = point(X,z,base), f = point(X,Z,base), g = point(x,Z,base);
  const left = [d,c,f,g].join(' '), right = [b,c,f,e].join(' ');
  return <>
    <polygon points={[a,b,c,d].join(' ')} fill={tile && 'url(#'+tile+'top)'}/>
    <polygon points={left} fill={tile && 'url(#'+tile+'left)'}/>
    <polygon points={right} fill={tile && 'url(#'+tile+'right)'}/>
    <polygon points={left} fill="#34190b" opacity=".27"/><polygon points={right} fill="#251205" opacity=".47"/>
  </>;
}

function Shape({ part: p, tile }: { part: Piece; tile?:string }) {
  if (p.role === 'terrain') return <g fill={colorOf(p.item)} opacity=".72" stroke="#131716">
    <Timber height={.26} base={.74}/>
  </g>;
  if (p.role === 'light') return <>
    <path d="M0 22V13" stroke="#a05d30" strokeWidth="3.8"/>
    <circle r="8" cy="12" fill="#ffb145" opacity=".26" stroke="none"/>
    <path d="M0 6Q6 14 0 16Q-6 14 0 6Z" fill="#ffc652" stroke="#aa5420"/>
    <circle r="1.7" cy="13" fill="#fff2b2" stroke="none"/>
  </>;
  if (p.role === 'door' || p.role === 'ladder') {
    const door = p.alongX ? p.near ? '1 .5 0 1 -20 -22' : '1 .5 0 1 0 -32'
      : p.near ? '1 -.5 0 1 0 -12' : '1 -.5 0 1 -20 -22';
    if (p.role === 'ladder') return <g transform={`matrix(${door}) translate(0 22)`} stroke="#c99855" strokeWidth="2.3">
      <path d="M3 0V22M17 0V22M1 3H19M1 10H19M1 17H19"/>
    </g>;
    const upper=tileImage(p.item,'upperDoor'), lower=tileImage(p.item,'lowerDoor');
    if(upper && lower) return <g transform={`matrix(${door})`} style={{imageRendering:'pixelated'}}>
      <image href={upper} width="20" height="22" preserveAspectRatio="none"/>
      <image href={lower} y="22" width="20" height="22" preserveAspectRatio="none"/>
    </g>;
    return <g transform={`matrix(${door})`}>
      <rect width="20" height="44"/><rect width="20" height="44" fill="#23170f" opacity=".57"/>
      <rect x="3" y="4" width="14" height="15" fill="#dbbd82"/>
      <path d="M10 4v15M3 12h14M3 23H17V41H3Z" strokeWidth="1.4" fill="none"/>
      <circle cx="16" cy="26" r="1.4" fill="#e9c489"/>
    </g>;
  }
  if (p.item.includes('glass')) return <g opacity=".78" stroke="#d2f2f5" strokeWidth=".45">
    {p.pane ? <>
      {p.pane.across && <Timber z={.4375} depth={.125}/>}
      {p.pane.along && <Timber x={.4375} width={.125}/>}
      {!p.pane.along && !p.pane.across && <Timber x={.4375} width={.125} z={.4375} depth={.125}/>}
    </> : <Timber/>}
    <path d="M-4 11l5 -8m-2 13l5 -8" fill="none" strokeWidth="1.2"/>
  </g>;
  if (p.rails) return <>
    <Timber x={.375} z={.375} width={.25} depth={.25}/>
    {[.36,.72].map(y => <g key={y}>
      {p.rails?.west && <Timber z={.44} width={.375} base={y} depth={.12} height={.15}/>}
      {p.rails?.east && <Timber x={.625} z={.44} width={.375} base={y} depth={.12} height={.15}/>}
      {p.rails?.north && <Timber x={.44} base={y} width={.12} depth={.375} height={.15}/>}
      {p.rails?.south && <Timber x={.44} z={.625} base={y} width={.12} depth={.375} height={.15}/>}
    </g>)}
  </>;
  if (p.item.endsWith('_slab')) return <><Timber tile={tile} height={.5}/>
    <path d="M-20 17 0 27 20 17M-12 -3 8 7M-6 -6 14 4" fill="none" strokeOpacity=".36"/></>;
  if (p.item.endsWith('_stairs')) {
    const across = p.step === 'west' || p.step === 'east';
    return <>
      <Timber tile={tile} height={.5}/>
      <Timber tile={tile} width={across ? .5 : 1} depth={across ? 1 : .5} base={.5} height={.5}
        x={p.step === 'east' ? .5 : 0} z={p.step === 'south' ? .5 : 0}/>
    </>;
  }
  if (tile) return <Timber tile={tile}/>;
  return <>
    <Timber/>
    {p.role === 'post' || /_(log|stem)$/.test(p.item) || p.item === 'bamboo_block' ? <>
      <path d="M-20 0 0 10 20 0 20 22 0 32 -20 22Z" fill="#241609" opacity=".5"/>
      <path d="M-13 0 0 -6 13 0 0 6ZM-7 0 0 -3 7 0 0 3Z" fill="none" strokeOpacity=".7"/>
      <path d="M-15 3v21m5-18v21m5-18v20m10 0v-20m5 18v-21m5 18v-21" fill="none" strokeOpacity=".64"/>
    </> : <path d="M-20 7 0 17 20 7M-20 15 0 25 20 15M-13 -3 7 7M-7 -7 13 3" strokeOpacity=".34" fill="none"/>}
  </>;
}

type PreviewProps = { project: Project; terrain: Cell[] };

export function Preview({ project, terrain }: PreviewProps) {
  const [diagram, setDiagram] = useState(false);
  const [roof, cover] = useState(true);
  const [observed, showObserved] = useState(false);
  const paid=project.custom&&observed&&!diagram?placedBlocks(project):undefined;
  const model=paid?{...project,blocks:paid}:project;
  if (!project.blocks.length) return <Empty icon={Boxes} title="No blueprint available">The plan will appear after the site survey.</Empty>;
  return <>
    <div className="project-views">
      <div className="project-switch" role="group" aria-label="Project view">
        <button aria-pressed={!diagram} onClick={() => setDiagram(false)}><Box size={15}/>Studio 3D</button>
        <button aria-pressed={diagram} onClick={() => setDiagram(true)}><PanelsTopLeft size={15}/>Isometric</button>
      </div>
      {!diagram && project.custom && !project.status.startsWith('preview') && <>
        <small>{paid?paid.length+' placed blocks':'Full plan'}</small>
        <button disabled={!project.completed||project.placedIndices?.length!==project.completed}
          aria-pressed={!!paid} onClick={()=>showObserved(!paid)}>
          {paid?'Show full plan':'Show placed blocks'}</button>
      </>}
      {!diagram && !project.custom && project.targets && <button aria-pressed={observed} onClick={()=>showObserved(!observed)}>
        {observed?'Show planned finishes':'Show verified finishes'}</button>}
      {!diagram && project.blocks.some(b => b.role.toLowerCase() === 'roof') &&
        <button aria-pressed={!roof} onClick={() => cover(!roof)}><Layers size={15}/>{roof ? 'Hide roof' : 'Show roof'}</button>}
    </div>
    {diagram ? <Diagram project={project} terrain={terrain}/> :
      <Suspense fallback={<div className="project-scene" role="status">Preparing the model…</div>}>
        <StudioProjectScene project={model} roof={roof} observed={observed}/>
      </Suspense>}
  </>;
}

function Diagram({ project, terrain }: PreviewProps) {
  const id = useId().replace(/[^a-z0-9]/gi,'');
  const [turns, rotate] = useState(2);
  const [roof, cover] = useState(true);
  const [floor, slice] = useState<number | null>(null);
  const [site, show] = useState(true);
  const [verified, placed] = useState(false);
  const [expanded, view] = useState(false);
  const drag = useRef<number | null>(null);
  const { pieces, layers, hasGround } = useMemo(() => previewGeometry(project, terrain, turns), [project, terrain, turns]);
  const cut = floor != null && layers.includes(floor) ? floor : layers.at(-1) ?? 0;
  const extent = site ? pieces : pieces.filter(b => b.role !== 'terrain');
  const blocks = extent.filter(p => p.y <= cut && (roof || !p.overhead));
  const patterns=new Map<string,string>();
  for(const b of blocks) if(!patterns.has(b.item) && b.role!=='terrain' && tileImage(b.item)) patterns.set(b.item,id+'tile'+patterns.size);
  const left = Math.min(...extent.map(b => b.u)) - 37, right = Math.max(...extent.map(b => b.u)) + 37;
  const top = Math.min(...extent.map(b => b.v)) - 32, bottom = Math.max(...extent.map(b => b.v)) + 50;
  const showProgress = !!project.placedIndices && project.completed > 0 && project.completed < project.total;
  return <><div className="blueprint">
    <svg role="img" aria-label="Isometric planned structure" viewBox={[left, top, right-left, bottom-top].join(' ')}
      onPointerDown={e => { drag.current = e.clientX; e.currentTarget.setPointerCapture(e.pointerId); }}
      onPointerMove={e => {
        if (drag.current == null || Math.abs(e.clientX-drag.current) < 65) return;
        rotate((turns + (e.clientX > drag.current ? 1 : 3)) % 4);
        drag.current = e.clientX;
      }}
      onPointerUp={() => { drag.current = null; }} onLostPointerCapture={() => { drag.current = null; }}>
      <defs>{Array.from(patterns,([item,key])=><TilePatterns key={key} id={key} item={item}/>)}</defs>
      {blocks.map((part, i) => <g key={i} transform={`translate(${part.u} ${part.v})`}
        opacity={showProgress && verified && !part.verified ? .09 : 1}
        fill={woodTone(part.item)} stroke="#352216" strokeWidth=".65" strokeLinejoin="round">
        <title>{humanize(part.role)} · {humanize(part.item)} · Y {part.y}{part.verified ? ' · Confirmed' : ''}</title>
        <Shape part={part} tile={patterns.get(part.item)}/>
      </g>)}
    </svg>
    <div className="row wrap">
      <button onClick={() => view(true)}><Box size={15}/>Inspect blocks</button>
      <button aria-label="Rotate left" onClick={() => rotate((turns+3)%4)}><RotateCcw size={15}/></button>
      <button onClick={() => rotate((turns+1)%4)}><RotateCw size={15}/>Rotate</button>
      {pieces.some(b => b.role === 'roof') && <button aria-pressed={!roof} onClick={() => cover(!roof)}>
        <Layers size={15}/>{roof ? 'Hide roof' : 'Show roof'}</button>}
      {layers.length > 3 && <select aria-label="Top visible layer" value={cut} onChange={e => slice(Number(e.currentTarget.value))}>
        {layers.map((y,i) => <option key={y} value={y}>{i === layers.length - 1 ? 'All layers' : 'Through Y ' + y}</option>)}
      </select>}
      {hasGround && <button onClick={() => show(!site)}>{site ? 'Hide terrain' : 'Show terrain'}</button>}
      {showProgress && <button onClick={() => placed(!verified)}>{verified ? 'Full plan' : 'Highlight placed'}</button>}
    </div>
  </div>
  {expanded && <ModelView project={project} onClose={() => view(false)}/>}</>;
}
