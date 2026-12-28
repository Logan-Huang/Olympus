import { activeProject, type DistrictProject, type Profile, type SiteOrder, type Snapshot } from './data.ts';
import type { Point } from './mapMath.ts';
import { location, sitePlan } from './works.ts';
import { activeSite } from './construction.ts';

export function ongoing(job:DistrictProject) {
  return job.status==='working'||job.status==='resupplying'||job.status==='queued';
}
export function districtCells(job:DistrictProject):Point[] {
  if(!job.direction||!job.length) return [{x:job.x,z:job.z}];
  const step={north:[0,-1],east:[1,0],south:[0,1],west:[-1,0]} as const;
  const [dx,dz]=step[job.direction];
  return Array.from({length:job.length},(_,i)=>({x:job.x+i*dx,z:job.z+i*dz}));
}
export function districtBuilders(data:Snapshot|null,profiles:Profile[]) {
  const house=data?.project;
  const assigned=new Set(data?.projects?.filter(ongoing).flatMap(job=>job.workers));
  for(const job of data?.construction??[]) if(activeSite(job)) for(const name of job.workers) assigned.add(name);
  if(house&&activeProject(house)) for(const name of house.workers) assigned.add(name);
  return profiles.filter(p=>p.online&&(p.state==='idle'||p.canRegroup)&&!assigned.has(p.alias));
}

export function houseVolunteers(profiles:Profile[],near?:[number,number,number]) {
  return profiles.filter(a=>a.online && a.dimension==='minecraft:overworld' && (a.health??0)>6 &&
    (a.state==='idle'||a.canRegroup) && (!near || Math.hypot(a.x!-near[0],a.y!-near[1],a.z!-near[2])<=96))
    .sort((a,b)=>Number(a.state!=='idle')-Number(b.state!=='idle')).map(a=>a.alias);
}
/** Every live resident can be explicitly dispatched. Distance affects suggestions only. */
export function constructionCrew(data:Snapshot|null,profiles:Profile[],near?:[number,number,number],preferred?:string) {
  const assigned=new Set(data?.construction?.filter(activeSite).flatMap(job=>job.workers));
  for(const job of data?.projects??[]) if(ongoing(job)) for(const name of job.workers) assigned.add(name);
  const rank=(a:Profile)=>Number(assigned.has(a.alias))*8 + Number(a.dimension!=='minecraft:overworld')*4
    + Number(a.state!=='idle')*2 + Number((a.health??20)<=6);
  const distance=(a:Profile)=>near&&a.x!=null&&a.z!=null?Math.hypot(a.x-near[0],a.z-near[2]):0;
  return profiles.filter(a=>a.online&&a.state!=='stopped')
    .sort((a,b)=>Number(b.alias===preferred)-Number(a.alias===preferred)||rank(a)-rank(b)||distance(a)-distance(b))
    .map(a=>a.alias);
}
export function occupiedBy(data:Snapshot|null,order:SiteOrder) {
  const positions=new Set<string>();
  for(const step of sitePlan(order).cells) {
    const {x,z}=location(order,step.along,step.right);
    positions.add(x+'/'+z);
  }
  return data?.projects?.find(job=>ongoing(job)&&districtCells(job).some(p=>positions.has(p.x+'/'+p.z)));
}
export function projectRows(data:Snapshot) {
  const p=data.project;
  const rank={working:0,resupplying:1,queued:2,blocked:3,stopped:4,complete:5};
  const jobs=(data.projects??[]).toSorted((a,b)=>rank[a.status]-rank[b.status]);
  const rows=jobs.map(job=>({...job,active:ongoing(job),key:'job/'+job.id}));
  if(data.construction) {
    const sites=data.construction.map((site,i)=>({...site,active:activeSite(site),
      key:site.fingerprint ? ['scheme',site.fingerprint,site.x,site.y,site.z].join('/') : 'construction/'+i,
      kind:site.kind==='megabase'?'Megabase':site.fingerprint?'Schematic':'Construction',detail:site.note??undefined}));
    return [...sites.filter(s=>s.active),...rows.filter(r=>r.active),
      ...sites.filter(s=>!s.active),...rows.filter(r=>!r.active)];
  }
  if(!p||!activeProject(p)) return rows;
  return [{...p,active:true,key:'house',kind:'House',detail:undefined}, ...rows];
}
