import { useState } from 'react';
import { BookOpen } from 'lucide-react';
import { exampleList, loadExample, type Example } from './exampleDesigns';

/** Finished designs that ship with the app. Opening one uses no request. */
export function Examples({kind,open}:{kind:Example['kind'];open:(example:Example)=>void}) {
  const [error,fail]=useState('');
  const rows=exampleList.filter(e=>e.kind===kind);
  return <div className="studio-examples" role="group" aria-label="Finished examples">
    <small><BookOpen size={13}/>Open a finished example</small>
    <div className="chips">{rows.map(({id,title})=><button key={id} onClick={()=>{
      fail('');
      void loadExample(id).then(open).catch(()=>fail('This example could not be opened.'));
    }}>{title}</button>)}</div>
    {error&&<small role="alert" className="studio-feedback">{error}</small>}
  </div>;
}
