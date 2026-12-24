import { failed, pieces, type Order, type Report } from './carve.ts';
import { Mesher } from './mesh.ts';

// The DOM typings describe the window. Only these two members of a worker are needed.
const scope=self as unknown as {onmessage:(e:MessageEvent<Order>)=>void;postMessage:(r:Report,transfer:Transferable[])=>void};
const post=(r:Report)=>scope.postMessage(r,'chunk' in r&&r.chunk?[r.chunk.vertices]:[]);
let mesher:Mesher|undefined;
scope.onmessage=({data})=>{
  try {
    if('cut' in data) post({kind:'cap',chunk:mesher?.cap(data.cut)});
    else {
      mesher=new Mesher(data.model,data.layers);
      for(const r of pieces(mesher)) post(r);
    }
  } catch(error){post(failed(error));}
};
