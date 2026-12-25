import { z } from 'zod';
import { MasterPlan } from '../../../controller/src/masterplan.ts';
import type { Design } from './base.ts';
import { DrawingReceipt, type Drawing } from './receipt.ts';

const strokes=DrawingReceipt.shape.strokes;
const text=z.string().max(2000);
const single=DrawingReceipt.omit({type:true}).extend({title:z.string().max(80),brief:text}).strip();
const base=z.object({title:z.string().max(80),brief:text,plan:MasterPlan,drawings:z.record(z.string().max(24),strokes)});
export type Example={kind:'house';title:string;brief:string;drawing:Drawing}|{kind:'base';title:string;brief:string;design:Design};

type ExampleId=keyof typeof import('./exampleFiles.ts').exampleFiles;
export const exampleList:{id:ExampleId;title:string;kind:Example['kind']}[]=[
  {id:'cottage',title:'Cottage',kind:'house'},{id:'lodge',title:'Mountain lodge',kind:'house'},{id:'teahouse',title:'Teahouse',kind:'house'},
  {id:'villa',title:'Villa',kind:'house'},{id:'baths',title:'Baths',kind:'house'},{id:'lighthouse',title:'Lighthouse',kind:'house'},
  {id:'keep',title:'Keep',kind:'house'},{id:'aurelia',title:'Aurelia, a walled city',kind:'base'},
];

export async function loadExample(id:ExampleId):Promise<Example> {
  const raw:unknown=(await import('./exampleFiles.ts')).exampleFiles[id];
  if(exampleList.find(e=>e.id===id)?.kind==='base') {
    const {title,brief,plan,drawings}=base.parse(raw);
    return {kind:'base',title,brief,design:{plan,work:Object.fromEntries(plan.sections.flatMap(s=>drawings[s.id]
      ?[[s.id,{drawing:{type:'drawing' as const,width:s.width,depth:s.depth,strokes:drawings[s.id]!}}]]:[]))}};
  }
  const {title,brief,width,depth,strokes}=single.parse(raw);
  return {kind:'house',title,brief,drawing:{type:'drawing',width,depth,strokes}};
}
