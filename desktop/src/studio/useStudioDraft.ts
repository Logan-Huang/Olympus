import { useEffect, useRef, useState, type Dispatch, type SetStateAction } from 'react';
import { studioSize, type StudioPlot } from '../houseSize';
import type { Monitor } from '../monitor';
import { studioDraft } from '../runtime';
import { studioDesigners } from './architect';
import { description, revise, type Book } from './brief';
import { drawingRequest, readDesign } from './drawing';

type Notice = {msg:string; bad?:boolean};
type Job = {
  book:Book; plot:StudioPlot; scope:string; draft:ReturnType<typeof drawingRequest>;
  result?:{receipt:string} | {nonce:string; alias:string};
};

// Owned by App alongside the book. Navigating away can dispose the renderer
// without losing the request, its original survey, or a finished drawing.
export function useStudioDraft(m:Monitor, book:Book, edit:Dispatch<SetStateAction<Book>>,
    plot:StudioPlot, editPlot:(plot:StudioPlot)=>void, scope:string) {
  const [job,setJob]=useState<Job>();
  const [notice,report]=useState<Notice>();
  const active=useRef<Job | undefined>(undefined);
  const designers=studioDesigners(m,book.slot);

  async function propose() {
    if(active.current) return;
    const {reason,standalone,designer}=designers;
    if(reason) return report({msg:reason,bad:true});
    const message=description.safeParse(book.text);
    if(!message.success) return report({msg:'Write a plain brief of up to 512 characters.',bad:true});
    try {
      const draft=drawingRequest(message.data,plot,m.data?.surface,m.agents);
      const request={book,plot,scope,draft};
      active.current=request;
      setJob(request);
      report(undefined);
      let result:Job['result'];
      if(standalone) {
        m.selectProfile(standalone);
        result={receipt:await studioDraft(standalone,draft.message)};
      } else {
        if(!designer) throw Error('Choose an Astra designer first.');
        result={alias:designer.alias,nonce:await m.inbox.post(designer.slot,designer.alias,'design',draft.message)};
      }
      setJob({...request,result});
    } catch(e) {
      active.current=undefined;
      setJob(undefined);
      report({msg:e instanceof Error?e.message:typeof e==='string'?e:'Could not reach GPT-6.3 Astra.',bad:true});
    }
  }

  const ticket=job?.result;
  const note=ticket && 'nonce' in ticket
    ? m.inbox.notes.find(n=>n.nonce===ticket.nonce && n.alias===ticket.alias && n.purpose==='design') : undefined;
  useEffect(()=>{
    if(!job?.result || !active.current) return;
    const finish=(msg:string,bad=true)=>{
      active.current=undefined;
      setJob(undefined);
      report({msg,bad});
    };
    if(job.scope!==scope || job.book!==book || job.plot!==plot)
      return finish('The session or plot changed. Your current design was left untouched.');
    const {draft,result}=job;
    let receipt:string;
    if('nonce' in result) {
      if(!note || note.unconfirmed) return finish('No drawing arrived before the Studio request expired. Check the controller connection.');
      const reply=note.reply;
      if(!reply || reply.status==='pending') return;
      if(reply.status!=='succeeded') return finish(reply.text);
      if(reply.source!=='chatgpt') return finish('The controller did not return an Astra drawing.');
      receipt=reply.text;
    } else receipt=result.receipt;
    let current=true;
    void readDesign(receipt,draft.size,draft.supplies,job.plot.anchor?.name).then(drawing=>{
      if(!current || !active.current) return;
      if(!drawing) return finish('The schematic does not match the requested dimensions or available materials.');
      const fit=draft.fit;
      if(fit && drawing.blocks.some(b=>b.x<fit.left || b.x>=fit.left+fit.across
        || b.z<fit.front || b.z>=fit.front+fit.back))
        return finish('The drawing extends beyond safe ground. Choose a flatter area or reduce the footprint.');
      editPlot({...plot,span:studioSize(draft.size)});
      const brief={...book.editions[book.index]!.brief,fit};
      edit(revise(book,{brief,drawing,source:('alias' in result?result.alias+' · ':'')+'GPT-6.3 Astra · xhigh',
        detail:drawing.blocks.length+' blocks in the schematic'}));
      finish('Astra schematic ready for survival review.',false);
    }).catch(()=>{ if(current) finish('The schematic could not be opened or failed the survival checks.'); });
    return ()=>{current=false;};
  },[job,scope,book,plot,note,editPlot,edit]);

  return {working:!!job,notice,report,designers,propose};
}
