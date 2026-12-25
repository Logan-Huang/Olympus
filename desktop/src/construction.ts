import { worldScope, type Project, type SiteSection, type Snapshot } from './data.ts';
import type { Action } from './runtime.ts';

/** The server's current review and each live placement are independent choices.
 * Selection never sends a preview command or changes a crew's current order. */
export function buildPreviews(data:Snapshot|null) {
  const choices=new Map<string,Project>();
  const scope=worldScope(data);
  for(const plan of [data?.project,...(data?.construction??[]).map(s=>s.preview)]) {
    if(!plan) continue;
    const id=JSON.stringify([scope,plan.status.startsWith('preview'),plan.schematic?.fingerprint??plan.name,
      plan.x,plan.y,plan.z]);
    if(!choices.has(id)) choices.set(id,plan);
  }
  return Array.from(choices,([id,plan])=>({id,plan}));
}

export type Site = NonNullable<Snapshot['construction']>[number];
type Order = Extract<Action, {type:'construction'}>;

export function activeSite(site:Pick<Site,'status'>) {
  return !['stopped','paused','complete','built'].includes(site.status);
}

/** Match the exact placement. The same design may be built at several sites. */
export function projectSite(data:Snapshot|null, plan:Project) {
  if (!plan.schematic || plan.status.startsWith('preview') || plan.x==null || plan.y==null || plan.z==null) return;
  return data?.construction?.find(site=>site.fingerprint===plan.schematic!.fingerprint
    && site.x===plan.x && site.y===plan.y && site.z===plan.z);
}

/** `build` is a single building, the others belong to a base of several sections. */
const running=['build','waiting','building','loading'],resting=['stopped','paused'];
export function constructionOrder(site:Site):Order|undefined {
  const {fingerprint,x,y,z,status}=site;
  if (!fingerprint || !/^[0-9a-f]{16}$/.test(fingerprint) || x==null || y==null || z==null
    || ![x,y,z].every(Number.isInteger) || Math.abs(x)>=30_000_000 || Math.abs(z)>=30_000_000
    || y< -64 || y>319 || ![...running,...resting].includes(status)) return;
  return {type:'construction',action:resting.includes(status)?'start':'stop',x,y,z,fingerprint};
}
/** The same exact placement, for one of its sections. */
export function sectionOrder(site:Site,{index}:Pick<SiteSection,'index'>,action:Order['action']):Order|undefined {
  const order=constructionOrder(site);
  return order&&index<128?{...order,action,section:index}:undefined;
}
export const sectionTone=(status:SiteSection['status'])=>status==='complete'?'good':status==='blocked'?'danger'
  :status==='building'||status==='supplying'||status==='surveying'?'amber':'';

// The server counts pre-existing matches in completed. Never add them a second time.
export function verifiedWork({completed,total,prefilled}:Pick<Site,'completed'|'total'|'prefilled'>) {
  const remaining=total-completed;
  const percent=total ? Math.floor(completed*100/total) : 0;
  const details=[completed.toLocaleString()+' verified'];
  if (prefilled!=null && prefilled>0) details.push(prefilled.toLocaleString()+' already in place');
  details.push(remaining.toLocaleString()+' left');
  return {percent,remaining,summary:details.join(' · ')};
}
