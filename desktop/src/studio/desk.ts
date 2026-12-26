import { z } from 'zod';
import type { HouseSize } from '../houseSize.ts';
import { description, savedEdition } from './brief.ts';
import { patience, pending, type Note } from '../inboxData.ts';

const size=z.object({width:z.int().min(3).max(256),depth:z.int().min(3).max(256)});
/** What was asked for. The answer belongs to exactly this and never to whatever is open when it arrives. */
export const Order=z.discriminatedUnion('kind',[
  z.object({kind:z.literal('house'),size,settings:savedEdition,prompt:description.optional()}),
  z.object({kind:z.literal('plan'),size}),
  z.object({kind:z.literal('section'),plan:z.string().max(8),section:z.string().max(24)}),
]);
export type Order=z.infer<typeof Order>;
export type HouseOrder=Extract<Order,{kind:'house'}>&{size:HouseSize};
const job=z.object({id:z.string().max(40),world:z.string().max(200),alias:z.string().max(16),since:z.int().nonnegative(),order:Order});
/** `standalone` designs run in this window and end with it. The others live in the inbox of the server. */
export type Job=z.infer<typeof job>&{standalone?:boolean};
export type Notice={msg:string;bad?:boolean};

export const slotOf=(order:Order)=>order.kind==='section'?'section '+order.section:order.kind;
export const busySections=(jobs:readonly Job[])=>new Set(jobs.flatMap(j=>j.order.kind==='section'?[j.order.section]:[]));

/** Designs still under way when the app closed. */
export function restoreJobs(value:unknown):Job[] {
  const rows=z.array(z.unknown()).max(64).safeParse(value);
  return rows.success?rows.data.flatMap(row=>{const one=job.safeParse(row);return one.success?[one.data]:[];}):[];
}
export const jobRecord=(jobs:readonly Job[])=>jobs.filter(j=>!j.standalone).map(j=>job.parse(j));

/**
 * The end of a job from the inbox: its answer, the reason why there is none, or undefined while it is still open.
 * `world` is missing while nobody knows which world runs.
 */
export function outcome(job:Job,notes:readonly Note[],world:string|undefined,ready:boolean,now:number):{text:string}|{reason:string}|undefined {
  if(world!==undefined&&world!==job.world) return {reason:'The session changed before Astra replied. Nothing else was lost, so you can ask again.'};
  const note=notes.find(n=>n.nonce===job.id);
  if(note?.unconfirmed) return {reason:'No answer from Astra in time. You can ask again.'};
  if(!note) return ready&&now-job.since>15_000||now-job.since>patience('design')?{reason:'No answer from Astra in time. You can ask again.'}:undefined;
  if(pending(note)||!note.reply) return;
  if(note.reply.status!=='succeeded') return {reason:note.reply.text||'Astra could not finish this design.'};
  return note.reply.source==='chatgpt'?{text:note.reply.text}:{reason:'This answer did not come from Astra.'};
}
