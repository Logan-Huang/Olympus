import table from '../../controller/src/families.json' with { type: 'json' };
import { blockIds, blockInfo } from './studio/catalog.ts';

export type Family={id:string;name:string;milestone:string;era:number;start:boolean};
/** Materials that belong together, in the order in which a civilization usually reaches them. */
export const families:readonly Family[]=table;
export const eras=['Settlement','Metal and stone depths','The Nether','Oceans and islands','The End'] as const;

const byId=new Map(families.map(f=>[f.id,f]));
export const familyOf=(id:string)=>byId.get(id);

const blocks=new Map<string,string[]>(families.map(f=>[f.id,[]]));
const homes=new Map<string,string>();
for(const id of blockIds) {
  const {item,family}=blockInfo(id)!;
  const list=blocks.get(family);
  // A wall torch and a torch are one thing to carry, so an item appears once.
  if(!list||homes.has(item)) continue;
  homes.set(item,family);
  list.push(item);
}
/** What a family adds to a design, as items a crew carries. */
export const familyItems=(id:string):readonly string[]=>blocks.get(id)??[];
export const familyOfItem=(item:string)=>homes.get(item)??blockInfo(item)?.family;
