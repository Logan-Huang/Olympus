import { Lightbulb, Plus, Wand2 } from 'lucide-react';
import type { ReviewedDrawing } from '../../../controller/src/house-drawing.ts';
import { useHints } from './useHints';

const most=12;
const sentence=(text:string)=>text[0]!.toUpperCase()+text.slice(1);

/** What the check of a drawing put right by itself, and what could be better. `wish` hands a hint on to the next request. */
export function DrawingNotes({review,open,joined,wish}:{review:ReviewedDrawing;open?:boolean;joined?:boolean;wish?:(text:string)=>void}) {
  const {notes,advice}=review;
  const reached=review.storeys.reduce((n,s)=>n+s.reached,0);
  const better=[...new Set([...useHints(review,open,joined),...advice.map(a=>a.text)])];
  return <div className="studio-notes">
    {!!reached&&<small>{reached.toLocaleString()} floor cells can be walked from the entrance</small>}
    {!!better.length&&<details><summary><Lightbulb size={14}/>{better.length===1?'One idea':better.length+' ideas'} to make it better</summary>
      <ul>{better.slice(0,most).map(text=><li key={text}>{sentence(text)}
        {wish&&<button className="more" aria-label={'Add to the brief: '+sentence(text)} title="Add to the brief" onClick={()=>wish(sentence(text))}><Plus size={13}/></button>}</li>)}
        {better.length>most&&<li>{better.length-most} more</li>}</ul></details>}
    {!!notes.length&&<details><summary><Wand2 size={14}/>{notes.length} {notes.length===1?'detail':'details'} corrected</summary>
      <ul>{notes.slice(0,most).map((note,i)=><li key={i}>{sentence(note.text)}</li>)}
        {notes.length>most&&<li>{notes.length-most} more</li>}</ul></details>}
  </div>;
}
