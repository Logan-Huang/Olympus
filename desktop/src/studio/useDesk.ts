import { readDesign } from './drawing';
import { useEffect, useRef, useState, type Dispatch, type SetStateAction } from 'react';
import { worldScope } from '../data';
import type { Monitor } from '../monitor';
import { studioDraft } from '../runtime';
import { studioDesigners } from './architect';
import { baseRequest, nextSection, planKey, readPlan, readSection, sectionRequest, withDrawing, withError, withPlan,
  type BaseBook, type BaseSite } from './base';
import { append, type Book, type Edition } from './brief';
import { busySections, jobRecord, outcome, restoreJobs, slotOf, type Job, type Notice, type Order } from './desk';
import { planOf, readDrawing } from './drawing';
import { studioSize, type StudioSize } from '../houseSize';
import { readWork, saveWork } from './workStore';

/** State of the owner's own work. It is read once and written after every change. */
export function useWork<T>(key:string,first:T,read:(raw:unknown)=>T|undefined,record:(value:T)=>unknown) {
  const [value,set]=useState(first);
  const [ready,open]=useState(false);
  const [warning,warn]=useState('');
  const failed=()=>warn('Local design storage is unavailable. Export designs that you want to keep.');
  useEffect(()=>{
    let live=true;
    void readWork(key).then(raw=>{
      const saved=raw===undefined?undefined:read(raw);
      if(live&&saved) set(now=>now===first?saved:now);
    }).catch(()=>{if(live) failed();}).finally(()=>{if(live) open(true);});
    return ()=>{live=false;};
  },[]);
  useEffect(()=>{
    if(!ready||value===first) return;
    const id=window.setTimeout(()=>void saveWork(key,record(value)).catch(failed),250);
    return ()=>window.clearTimeout(id);
  },[value,ready]);
  return [value,set,{ready,warning}] as const;
}

type Work={book:Book;edit:Dispatch<SetStateAction<Book>>;base:BaseBook;editBase:Dispatch<SetStateAction<BaseBook>>;
  scale:(size:StudioSize)=>void};
/** One line above every design that may cost credits. */
export const costText='One design uses up to 3 requests of your ChatGPT plan: the drawing and up to two repairs of it.';

/**
 * All requests to Astra from the Studio. It lives above the pages, so an answer arrives wherever the owner is, and it only
 * ever adds: a drawing becomes a new edition or a section, and nothing that is already there is replaced by a failure.
 */
export function useDesk(m:Monitor,{book,edit,base,editBase,scale}:Work) {
  const [jobs,setJobs,saved]=useWork<Job[]>('jobs',none,restoreJobs,jobRecord);
  const [notices,note]=useState<Readonly<Record<string,Notice>>>({});
  /** Draws every open section one after another until none is left or the owner stops it. */
  const [auto,setAuto]=useState(false);
  const [site,setSite]=useState<BaseSite['center']>();
  const starting=useRef(new Set<string>()),settled=useRef(new Set<string>());
  /** Sections in a row that came to nothing. A broken connection must not use up the whole plan. */
  const misses=useRef(0);
  const world=m.data?worldScope(m.data):undefined;
  const designers=studioDesigners(m,book.slot);
  const report=(slot:string,notice?:Notice)=>note(old=>{
    const {[slot]:_,...rest}=old;
    return notice?{...rest,[slot]:notice}:rest;
  });

  async function receive({order,alias}:Job,text:string) {
    if(order.kind==='house') {
      const {concept:_,...settings}=order.settings,fit=settings.brief.fit;
      if(text.startsWith('Schem ')) {
        const plan=await readDesign(text,order.size);
        if(!plan?.grid || (fit&&!withinFit(plan,fit))) throw Error('The schematic does not fit this plot.');
        const {width,depth,height,grid}=plan;
        edit(old=>append(old,{...settings,compact:{width,depth,height,grid},title:plan.name,
          source:'GPT-6.3 Astra · xhigh',detail:grid.blocks.toLocaleString()+' blocks'},order.prompt));
        scale(studioSize(order.size));
        return 'Astra schematic ready for survival review.';
      }
      const {drawing,review}=readDrawing(text,order.size);
      if(fit&&!withinFit(planOf(review),fit)) throw Error('Astra drew into the steep or wet part of this plot. Generate it again or move the center.');
      const made={...settings,drawing,title:drawing.title??settings.title,source:(alias?alias+' · ':'')+'GPT-6.3 Astra · xhigh',
        detail:review.blocks.toLocaleString()+' blocks in '+drawing.strokes.length+' strokes'} as Edition;
      edit(old=>append(old,made,order.prompt));
      scale(studioSize(order.size));
      return 'Astra drawing ready for survival review.';
    }
    if(order.kind==='plan') {
      const plan=readPlan(text,order.size);
      editBase(old=>withPlan(old,plan));
      return plan.name+' has '+plan.sections.length+' sections. Draw them one by one or all in a row.';
    }
    const plan=base.design?.plan;
    if(!plan||planKey(plan)!==order.plan) throw Error('The master plan changed in the meantime.');
    const drawing=readSection(plan,order.section,text);
    editBase(old=>withDrawing(old,order.plan,order.section,drawing));
    misses.current=0;
    return '';
  }
  async function finish(job:Job,result:{text:string}|{reason:string}) {
    if(settled.current.has(job.id)) return;
    settled.current.add(job.id);
    const slot=slotOf(job.order);
    setJobs(old=>old.filter(j=>j.id!==job.id));
    try {
      if('reason' in result) throw Error(result.reason);
      const msg=await receive(job,result.text);
      report(slot,msg?{msg}:undefined);
    } catch(e) {
      const msg=e instanceof Error?e.message:typeof e==='string'?e:'Astra could not finish this design.';
      const {order}=job;
      if(order.kind==='section') {
        editBase(old=>withError(old,order.plan,order.section,msg));
        if(auto&&++misses.current>=3) {
          setAuto(false);misses.current=0;
          report('base',{msg:'Stopped after three sections in a row without a drawing. Last reason: '+msg,bad:true});
        }
      }
      else report(slot,{msg,bad:true});
    }
  }
  // Answers of a standalone design arrive in a later render than the one that asked.
  const done=useRef(finish);
  done.current=finish;
  useEffect(()=>{
    if(!saved.ready) return;
    const check=()=>{
      for(const job of jobs) {
        if(job.standalone) continue;
        const result=outcome(job,m.inbox.notes,world,m.inbox.ready,Date.now());
        if(result) done.current(job,result);
      }
    };
    check();
    if(!jobs.some(j=>!j.standalone)) return;
    const id=window.setInterval(check,5000);
    return ()=>window.clearInterval(id);
  },[jobs,m.inbox.notes,m.inbox.ready,world,saved.ready]);

  /** Sends one order. Throws the plain reason when that is not possible right now. */
  async function send(order:Order,message:string) {
    const slot=slotOf(order),{standalone,free,designer}=designers;
    if(starting.current.has(slot)||jobs.some(j=>slotOf(j.order)===slot)) return;
    if(designers.reason) throw Error(designers.reason);
    if(standalone&&(jobs.some(j=>j.standalone)||starting.current.size)) throw Error('Astra finishes the current design first.');
    starting.current.add(slot);
    report(slot);
    try {
      if(standalone) {
        m.selectProfile(standalone);
        const job:Job={id:crypto.randomUUID(),world:world??'',alias:'',since:Date.now(),order,standalone:true};
        setJobs(old=>[...old,job]);
        void studioDraft(standalone,message,3).then(text=>text.startsWith('Refused. ')?{reason:text.slice(9)}:{text},
          (e:unknown)=>({reason:typeof e==='string'?e:'Could not reach GPT-6.3 Astra.'})).then(result=>done.current(job,result));
      } else {
        const worker=free.find(a=>a.slot===designer?.slot)??free[0];
        if(!worker||world===undefined) throw Error('Every designer is busy. Wait for an answer first.');
        const id=await m.inbox.post(worker.slot,worker.alias,'design',message);
        setJobs(old=>[...old,{id,world,alias:worker.alias,since:Date.now(),order}]);
      }
    } finally { starting.current.delete(slot); }
  }
  const place=site&&{center:site,surface:m.data?.surface};
  // A running server adds the material offer itself.
  const access=designers.standalone?m.data?.access:undefined;
  async function draw(id:string) {
    const design=base.design;
    if(!design) return;
    const order:Order={kind:'section',plan:planKey(design.plan),section:id};
    try { await send(order,sectionRequest(design,id,place,access)); }
    catch(e) {
      setAuto(false);
      report('base',{msg:e instanceof Error?e.message:typeof e==='string'?e:'Could not reach GPT-6.3 Astra.',bad:true});
    }
  }
  async function planBase() {
    try { await send({kind:'plan',size:base.size},baseRequest(base.brief,base.size,place,access)); }
    catch(e) { report('plan',{msg:e instanceof Error?e.message:typeof e==='string'?e:'Could not reach GPT-6.3 Astra.',bad:true}); }
  }
  const sections=busySections(jobs);
  const room=designers.standalone?1:Math.min(2,designers.free.length+sections.size);
  useEffect(()=>{
    if(!auto||!base.design) return;
    const next=nextSection(base.design,sections);
    if(!next&&!sections.size) {setAuto(false);return;}
    if(next&&sections.size<room&&!starting.current.size&&!designers.reason) void draw(next.id);
  },[auto,base.design,jobs,room,designers.reason,m.inbox.notes]);
  return {jobs,notices,report,send,draw,planBase,auto,setAuto,site,setSite,sections,designers,warning:saved.warning,
    busy:(slot:string)=>jobs.some(j=>slotOf(j.order)===slot)};
}
const none:Job[]=[];
export type Desk=ReturnType<typeof useDesk>;

/** Nothing of a design may stand on ground that was kept out of its request. */
function withinFit({width,depth,grid}:ReturnType<typeof planOf>,{left,front,across,back}:{left:number;front:number;across:number;back:number}) {
  return !!grid&&grid.cells.every((cell,i)=>{
    if(cell<2) return true;
    const x=i%width,z=Math.floor(i/width)%depth;
    return x>=left&&x<left+across&&z>=front&&z<front+back;
  });
}
