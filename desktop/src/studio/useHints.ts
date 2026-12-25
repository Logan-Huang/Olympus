import { useEffect, useState } from 'react';
import type { ReviewedDrawing } from '../../../controller/src/house-drawing.ts';

export type GradeOrder={review:ReviewedDrawing;options:{open?:boolean;joined?:boolean}};
export type GradeReport=string[];
const known=new WeakMap<ReviewedDrawing,GradeReport>();

/** What would lift a drawing most, in a few words. Large plots take a moment, so this is worked out away from the window.
 * It is a bonus: without workers the drawing is just as good and simply comes without hints. */
export function useHints(review:ReviewedDrawing,open=false,joined=false) {
  const [,refresh]=useState(0);
  const hints=known.get(review);
  useEffect(()=>{
    if(known.has(review)) return;
    let worker:Worker;
    try { worker=new Worker(new URL('./grade.worker.ts',import.meta.url),{type:'module'}); }
    catch { return; }
    worker.onmessage=({data}:MessageEvent<GradeReport>)=>{known.set(review,data);refresh(n=>n+1);worker.terminate();};
    worker.onerror=()=>worker.terminate();
    worker.postMessage({review,options:{open,joined}} satisfies GradeOrder);
    return ()=>worker.terminate();
  },[review,open,joined]);
  return hints??[];
}
