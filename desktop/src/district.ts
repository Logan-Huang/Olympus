import { activeProject, type DistrictProject, type Profile, type SiteOrder, type Snapshot } from './data.ts';
import type { Point } from './mapMath.ts';
import { location, sitePlan } from './works.ts';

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
  if(house&&activeProject(house)) for(const name of house.workers) assigned.add(name);
  return profiles.filter(p=>p.online&&(p.state==='idle'||p.canRegroup)&&!assigned.has(p.alias));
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
  if(!p||!activeProject(p)) return rows;
  return [{...p,active:true,key:'house',kind:'House',detail:undefined}, ...rows];
}
