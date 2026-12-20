import { useMemo, useState } from 'react';
import { MountainSnow } from 'lucide-react';
import type { Snapshot } from '../data';
import { Modal } from '../ui';
import type { StudioPlan } from './types';
import { suggest, survey, type Grade } from './grade';

type Props={data:Snapshot;plan:Pick<StudioPlan,'width'|'depth'|'height'>;mountain:boolean;select:(fit:Grade)=>void;close:()=>void};

export function TerrainFit({data,plan,mountain,select,close}:Props) {
  const [frame]=useState(data);
  const initial=frame.agents.find(a=>a.online&&a.x!=null&&a.z!=null&&a.dimension===frame.dimension)
    ?? frame.terrain.at(-1) ?? {x:0,z:0};
  const [center]=useState(()=>suggest(frame,Math.floor(initial.x!),Math.floor(initial.z!),plan,mountain));
  const [x,setX]=useState(String(center.x)), [z,setZ]=useState(String(center.z));
  const result=useMemo(()=>{
    try { return survey(frame,Number(x||NaN),Number(z||NaN),plan,mountain); }
    catch(e) { return e instanceof Error?e.message:'Unavailable surface'; }
  },[frame,x,z,plan,mountain]);
  return <Modal title="Fit terrain" close={close}>
    <div className="padded studio-fit">
      {mountain?<p>Center the chalet on a 19 × 19 slope rising 2–12 blocks. The entrance faces uphill and the terrace looks downhill.</p>:<p>Use the crew’s last ground sightings to shape a stone foundation. Enter the center of a {plan.width} × {plan.depth} plot with room for up to eight steps to the north.</p>}
      <div className="row">
        <label>Center X<input type="number" value={x} onChange={e=>setX(e.target.value)}/></label>
        <label>Center Z<input type="number" value={z} onChange={e=>setZ(e.target.value)}/></label>
      </div>
      {typeof result==='string'?<p role="status">{result}</p>:<>
        <div className="row">
          <svg viewBox={'0 0 '+result.width+' '+result.depth} width="45%" shapeRendering="crispEdges" role="img" aria-label="Elevation map, north up">
            {Array.from(result.surface,(y,i)=><rect key={i} width="1" height="1" x={i%result.width} y={Math.floor(i/result.width)}
              fill={'hsl('+(160-(y-result.low)*20)+' 52% 63%)'} opacity={result.known[i]?1:.25}/>)}
          </svg>
          <div><strong>Y {result.low} – {result.high}</strong>
            <p>{result.observed} observed columns<br/>{result.surface.length-result.observed} estimated</p></div>
        </div>
        <p>Dim cells use the nearest measured height. {!mountain&&'The approach uses the front edge as an estimate.'} Verify gaps, clearance and obstructions on site. This is an export study only.</p>
        <button className="primary" onClick={()=>select(result)}><MountainSnow size={15}/>Fit foundation</button>
      </>}
    </div>
  </Modal>;
}
