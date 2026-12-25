import { Mesher, type Chunk, type Cut, type Lamp, type Material } from './mesh.ts';
import type { Model } from './model.ts';

export type Order={model:Model;layers:number}|{cut:Cut};
export type Report={kind:'materials';materials:Material[];lamps:Lamp[];simplified:string[]}
  |{kind:'chunk';chunk?:Chunk|undefined;done:number;steps:number}
  |{kind:'cap';chunk?:Chunk|undefined}
  |{kind:'error';message:string};

/** The whole job in small pieces. The worker runs them in a row, a window without workers a few at a time. */
export function* pieces(mesher:Mesher):Generator<Report> {
  yield {kind:'materials',materials:mesher.materials,lamps:mesher.lamps,simplified:[...mesher.simplified].sort()};
  const {steps}=mesher;
  for(let i=0;i<steps;i++) yield {kind:'chunk',chunk:mesher.step(i),done:i+1,steps};
}
export const failed=(error:unknown):Report=>({kind:'error',message:error instanceof Error?error.message:'The model could not be prepared.'});

/** Meshes one design away from the window and answers cuts for as long as the view is open. */
export function carve(model:Model,layers:number,report:(r:Report)=>void) {
  let stopped=false, busy=false, next:Cut|undefined;
  let send:(cut:Cut)=>void, stop=()=>{};
  const listen=(r:Report)=>{
    if(stopped) return;
    if(r.kind==='cap'){busy=false;if(next){const cut=next;next=undefined;ask(cut);}}
    report(r);
  };
  // One cut at a time. While a slider moves, only its latest position is worth computing.
  const ask=(cut:Cut)=>{if(busy){next=cut;return;}busy=true;send(cut);};
  const local=()=>{
    // Web views without workers still get a responsive window, in slices of twelve milliseconds.
    let timer=0,mesher:Mesher|undefined,work:Generator<Report>|undefined;
    const run=()=>{
      const until=performance.now()+12;
      try {
        mesher??=new Mesher(model,layers);work??=pieces(mesher);
        do {
          const {value,done}=work.next();
          if(done) return;
          listen(value);
        } while(performance.now()<until);
        timer=window.setTimeout(run);
      } catch(error){listen(failed(error));}
    };
    send=cut=>{timer=window.setTimeout(()=>listen(mesher?{kind:'cap',chunk:mesher.cap(cut)}:{kind:'cap'}));};
    stop=()=>window.clearTimeout(timer);
    timer=window.setTimeout(run);
  };
  try {
    const worker=new Worker(new URL('./mesh.worker.ts',import.meta.url),{type:'module'});
    let heard=false;
    worker.onmessage=({data}:MessageEvent<Report>)=>{heard=true;listen(data);};
    worker.onerror=()=>{
      worker.terminate();
      if(stopped) return;
      if(heard) listen(failed(undefined)); else local();
    };
    send=cut=>worker.postMessage({cut} satisfies Order);
    stop=()=>worker.terminate();
    worker.postMessage({model,layers} satisfies Order);
  } catch { local(); }
  return {cut:ask,dispose:()=>{stopped=true;stop();}};
}
