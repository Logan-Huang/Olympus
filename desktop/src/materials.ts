import type { AccessRow, Chest, Profile, Snapshot } from './data.ts';
import { families, familyOf, familyOfItem } from './families.ts';
import { sharedStock } from './stock.ts';
import { blockInfo, plain } from './studio/catalog.ts';
import { stateCounts } from './studio/grid.ts';
import type { StudioPlan } from './studio/types.ts';

/** `unknown` means that nobody told: the server is stopped or too old to judge materials. */
export type MaterialState='in_stock'|'obtainable'|'discovered'|'undiscovered'|'unknown';
export const stateNames:Record<MaterialState,string>={
  in_stock:'In stock',obtainable:'Obtainable',discovered:'Discovered',undiscovered:'Not discovered',unknown:'Not reported',
};
export type MaterialRow={item:string;family:string;needed:number;stock:number;left:number;state:MaterialState;
  /** Nobody can fetch what is missing right now. */
  stuck:boolean;reason:string};

const short=(item:string)=>item.replace(/^minecraft:/,'');
const amounts=['layers','candles','flower_amount','segment_amount','pickles','eggs'];

/** Items that one placed state costs. The second half of a door, bed or tall flower comes with the first. */
export function costOf(state:string):[item:string,count:number][] {
  const id=plain(state);
  if(/^(?:air|cave_air|void_air|structure_void)$/.test(id)) return [];
  const props=new Map((/\[(.*)\]/.exec(state)?.[1]??'').split(',').map(p=>p.split('=') as [string,string]));
  if(props.get('half')==='upper'||props.get('part')==='head') return [];
  const amount=amounts.find(key=>props.has(key));
  const count=props.get('type')==='double'?2:amount?Number(props.get(amount))||1:1;
  const item=blockInfo(id)?.item??id;
  return id.startsWith('potted_')?[[item,1],['flower_pot',1]]:[[item,count]];
}

export function planBill(plan:StudioPlan) {
  const bill=new Map<string,number>();
  for(const [state,times] of stateCounts(plan)) for(const [item,count] of costOf(state)) bill.set(item,(bill.get(item)??0)+count*times);
  return bill;
}

/** What the crew carries and what lies in verified shared storage. Used when the server sends no judgement of its own. */
function counted(storage:readonly Chest[],crew:readonly Profile[],dimension:string) {
  const stock=new Map<string,number>();
  const add=(item:string,count:number)=>stock.set(short(item),(stock.get(short(item))??0)+count);
  for(const [item,count] of sharedStock(storage,dimension)) add(item,count);
  for(const a of crew) if(a.online) for(const s of a.inventory??[]) add(s.item,s.count);
  return stock;
}

/** `held` is what the server itself counts for a running site. It wins over the general count. */
export function materialRows(bill:Iterable<readonly [string,number]>,data:Snapshot|null,held?:ReadonlyMap<string,number>):MaterialRow[] {
  const access=data?.access?.length?new Map<string,AccessRow>(data.access.map(row=>[short(row.item),row])):undefined;
  const stock=access||!data?new Map<string,number>():counted(data.storage??[],data.agents,data.dimension);
  const found=data?.discoveries&&new Set(data.discoveries.families.map(f=>f.id));
  const rows:MaterialRow[]=[];
  for(const [name,needed] of bill) {
    const item=short(name),row=access?.get(item),family=familyOfItem(item)??'other';
    const have=held?.get(item)??row?.stock??stock.get(item)??0;
    const known=familyOf(family);
    const state:MaterialState=row?row.state:!access?'unknown':'undiscovered';
    const left=Math.max(0,needed-have);
    const stuck=left>0&&(state==='undiscovered'||state==='discovered'||state==='in_stock'&&!!row?.limited);
    const reason=row?.reason??(state!=='undiscovered'?'':'Not discovered yet'+(known&&found&&!found.has(family)?': '+known.milestone.toLowerCase().replace(/^discover /,'find '):''));
    rows.push({item,family,needed,stock:have,left,state,stuck,reason:stuck&&!reason?'Nobody can bring more of it yet':reason});
  }
  return rows.sort((a,b)=>b.needed-a.needed||a.item.localeCompare(b.item));
}

/** The shared bill of a base under construction, with the stock its crews can reach. */
export function siteRows(materials:readonly {item:string;needed:number;stock:number}[],data:Snapshot|null) {
  return materialRows(materials.map(m=>[m.item,m.needed] as const),data,new Map(materials.map(m=>[short(m.item),m.stock])));
}

const order=new Map(families.map((f,i)=>[f.id,i]));
export type MaterialGroup={id:string;name:string;rows:MaterialRow[];needed:number;left:number;stuck:number};
/** Families in the order of the milestones, the largest need first within each. */
export function materialGroups(rows:readonly MaterialRow[]):MaterialGroup[] {
  const groups=new Map<string,MaterialGroup>();
  for(const row of rows) {
    const group=groups.get(row.family)??{id:row.family,name:familyOf(row.family)?.name??'Other blocks',rows:[],needed:0,left:0,stuck:0};
    group.rows.push(row);group.needed+=row.needed;group.left+=row.left;group.stuck+=Number(row.stuck);
    groups.set(row.family,group);
  }
  return [...groups.values()].sort((a,b)=>(order.get(a.id)??99)-(order.get(b.id)??99));
}

export type MaterialFilter='all'|'left'|'stuck';
export function matching(rows:readonly MaterialRow[],text:string,filter:MaterialFilter) {
  const words=text.trim().toLowerCase().replaceAll('_',' ').split(/\s+/).filter(Boolean);
  return rows.filter(row=>(filter==='all'||(filter==='left'?row.left>0:row.stuck))&&words.every(word=>
    [row.item.replaceAll('_',' '),familyOf(row.family)?.name??'',stateNames[row.state],row.reason].some(t=>t.toLowerCase().includes(word))));
}

export function billSummary(rows:readonly MaterialRow[]) {
  const sum=(pick:(row:MaterialRow)=>number)=>rows.reduce((n,row)=>n+pick(row),0);
  return {items:sum(r=>r.needed),held:sum(r=>Math.min(r.needed,r.stock)),left:sum(r=>r.left),
    stuck:rows.filter(r=>r.stuck).length,kinds:rows.length,judged:rows.every(r=>r.state!=='unknown')};
}
