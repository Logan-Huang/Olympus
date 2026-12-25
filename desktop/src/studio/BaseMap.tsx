import { useMemo } from 'react';
import { humanize } from '../data';
import { doorways } from '../../../controller/src/masterplan.ts';
import type { ReviewedDrawing } from '../../../controller/src/house-drawing.ts';
import { reviewSection, sectionTitle, stateOf, type Design } from './base';
import { plain } from './catalog';
import { phaseNames } from './phases';
import { pigment } from './textures';

/** Seen from above: the top block of each column, lighter the higher it stands. */
function topView({width,depth,height,cells,palette}:ReviewedDrawing) {
  const canvas=document.createElement('canvas');
  canvas.width=width;canvas.height=depth;
  const context=canvas.getContext('2d'),plane=width*depth;
  if(!context) return '';
  const image=context.createImageData(width,depth),colors=palette.map((state,i)=>i<2?0:pigment(plain(state)));
  for(let column=0;column<plane;column++) for(let y=height-1;y>=0;y--) {
    const cell=cells[y*plane+column]!;
    if(cell<2) continue;
    const color=colors[cell]!,light=.72+.38*(y+1)/height,at=column*4;
    image.data[at]=(color>>16)*light;image.data[at+1]=(color>>8&255)*light;image.data[at+2]=(color&255)*light;image.data[at+3]=255;
    break;
  }
  context.putImageData(image,0,0);
  return canvas.toDataURL();
}

const stateText={open:'not drawn yet',drawing:'being drawn',drawn:'drawn',failed:'needs another try'} as const;

/** The master plan from above, north up. Drawn sections show their real blocks. */
export function BaseMap({design,busy,selected,select}:{design:Design;busy:ReadonlySet<string>;selected:string;select:(id:string)=>void}) {
  const {plan,work}=design,{width,depth}=plan;
  const views=useMemo(()=>new Map(plan.sections.flatMap(section=>{
    const drawing=work[section.id]?.drawing;
    return drawing?[[section.id,topView(reviewSection(plan,section,drawing))] as const]:[];
  })),[plan,work]);
  // Each opening once, from the section that comes first.
  const gates=useMemo(()=>plan.sections.flatMap((s,i)=>doorways(plan,s.id)
    .filter(d=>plan.sections.findIndex(o=>o.id===d.to)>i)
    .map(d=>({x:s.x+d.x,z:s.z+d.z,width:d.X-d.x+1,depth:d.Z-d.z+1,key:s.id+d.to}))),[plan]);
  const unit=Math.max(width,depth)/100,phases=[...new Set(plan.sections.map(s=>s.phase))].sort();
  return <div className="base-map">
    <svg viewBox={[-3*unit,-3*unit,width+6*unit,depth+6*unit].join(' ')} role="group" aria-label={'Master plan of '+plan.name+', '+width+' by '+depth+' blocks, north up'}>
      <defs><pattern id="base-grid" width="16" height="16" patternUnits="userSpaceOnUse">
        <path d="M16 0H0V16" fill="none" stroke="currentColor" strokeWidth={.12*unit}/></pattern></defs>
      <rect width={width} height={depth} className="base-plot"/><rect width={width} height={depth} fill="url(#base-grid)" className="base-lines"/>
      {plan.sections.map(s=>{
        const state=stateOf(work[s.id],busy.has(s.id)),view=views.get(s.id),title=sectionTitle(s.id);
        const long=s.depth>s.width*1.3,room=(long?s.depth:s.width)/unit;
        const size=Math.min(3.1,Math.max(1.7,1.55*room/title.length))*unit,shown=1.7*title.length*.6<=room&&Math.min(s.width,s.depth)>2.5*unit;
        return <g key={s.id} role="button" tabIndex={0} aria-pressed={selected===s.id} className={'base-section '+state+' phase-'+s.phase}
          aria-label={title+', '+humanize(s.kind)+', phase '+s.phase+' '+phaseNames[s.phase-1]+', '+stateText[state]}
          onClick={()=>select(s.id)} onKeyDown={e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();select(s.id);}}}>
          <title>{title+' · '+humanize(s.kind)+' · '+s.width+' × '+s.depth}</title>
          <rect x={s.x} y={s.z} width={s.width} height={s.depth} className="base-fill"/>
          {view&&<image href={view} x={s.x} y={s.z} width={s.width} height={s.depth} preserveAspectRatio="none"/>}
          <rect x={s.x+.2*unit} y={s.z+.2*unit} width={s.width-.4*unit} height={s.depth-.4*unit} className="base-edge" strokeWidth={.4*unit}/>
          {shown&&<text x={s.x+s.width/2} y={s.z+s.depth/2} fontSize={size} strokeWidth={.7*unit}
            transform={long?'rotate(-90 '+(s.x+s.width/2)+' '+(s.z+s.depth/2)+')':undefined}>{title}</text>}
          {plan.entrance===s.id&&<circle cx={s.x+s.width/2} cy={s.z+s.depth-1.6*unit} r={.9*unit} className="base-entry"/>}
        </g>;
      })}
      {gates.map(g=><rect key={g.key} x={g.x} y={g.z} width={g.width} height={g.depth} className="base-gate"/>)}
    </svg>
    <ul className="base-legend" aria-label="Building phases">
      {phases.map(phase=><li key={phase}><i className={'phase-'+phase}/>{phase} {phaseNames[phase-1]}</li>)}
      <li><i className="base-entry"/>Entrance</li></ul>
  </div>;
}
