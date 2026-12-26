import { useLayoutEffect, useRef, useState } from 'react';
import { BookOpen } from 'lucide-react';
import { exampleList, loadExample, type Example } from './exampleDesigns';

/** Finished designs that ship with the app. Opening one uses no request. */
export function Examples({kind,open}:{kind:Example['kind'];open:(example:Example)=>void}) {
  const [error,fail]=useState('');
  // The gallery loads lazily. A design may arrive or the user may leave before it opens.
  const latest=useRef(open);
  const request=useRef(0);
  useLayoutEffect(()=>{latest.current=open;},[open]);
  useLayoutEffect(()=>()=>{request.current++;},[]);
  const rows=exampleList.filter(e=>e.kind===kind);
  return <div className="studio-examples" role="group" aria-label="Finished examples">
    <small><BookOpen size={13}/>Open a finished example</small>
    <div className="chips">{rows.map(({id,title})=><button key={id} onClick={()=>{
      fail('');
      const ticket=++request.current;
      void loadExample(id).then(example=>{
        if(ticket===request.current) latest.current(example);
      }).catch(()=>{if(ticket===request.current) fail('This example could not be opened.');});
    }}>{title}</button>)}</div>
    {error&&<small role="alert" className="studio-feedback">{error}</small>}
  </div>;
}
