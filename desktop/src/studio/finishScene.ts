import type { Project } from '../data.ts';
import { bearings, connects, id, steps, type Dir } from './blocks.ts';
import { compose } from './generate.ts';
import type { StudioBlock, StudioBrief, StudioPlan } from './types.ts';

const key = ({x,y,z}:StudioBlock) => x + ',' + y + ',' + z;
const turn = (dir:Dir, n:number) => bearings[(bearings.indexOf(dir)+n)%4]!;
function rotate(x:number, z:number, n:number) {
  for(let i=0;i<n;i++) [x,z]=[-z,x];
  return {x,z};
}
function orient(state:string, n:number) {
  if(!n)return state;
  // Rotate both values (facing) and property names (rails and pane arms).
  return state.replace(/\b(north|east|south|west)\b/g, d => turn(d as Dir,n))
    .replace(/axis=([xz])/, (_,d:string) => 'axis='+(n%2 ? d==='x'?'z':'x' : d));
}
function worldPlan(plan:StudioPlan, n:number) {
  const width=n%2 ? plan.depth : plan.width, depth=n%2 ? plan.width : plan.depth;
  const blocks=plan.blocks.map(p=>{
    const {x,z}=rotate(p.x,p.z,n);
    return {...p,x:x+(n===1||n===2?width-1:0),z:z+(n>=2?depth-1:0),state:orient(p.state,n)};
  });
  return {...plan,width,depth,blocks};
}

/** Absolute receipts override the concept at the actual world location. A bed is
 * one action in Java, but its head and foot have distinct rendered states. */
function applyFinishes(project:Project, cells:Map<string,StudioBlock>, door:StudioBlock,
                       width:number, depth:number, inverse:number) {
  if(project.x==null || project.y==null || project.z==null)return;
  const mid=width>>1;
  const inside=(x:number,z:number)=>x>=0 && x<width && z>=0 && z<depth;
  const additions:StudioBlock[]=[];
  for(const entry of project.finishes??[]) {
    const point=rotate(entry.x-project.x-door.x,entry.z-project.z-door.z,inverse);
    const x=point.x+mid, z=point.z+3, y=entry.y-project.y-door.y+2;
    if(!inside(x,z) || y<0 || y>14)continue;
    const facing=entry.facing ? turn(entry.facing,inverse) : undefined;
    const role=entry.role==='trim'?'detail':entry.role==='furniture'||entry.role==='floor'?'interior':'site';
    const item=entry.item.replace(/^minecraft:/,'');
    let state=item;
    if(item.endsWith('_bed')) {
      if(!facing)continue;
      const [dx,dz]=steps[facing];
      if(!inside(x+dx,z+dz))continue;
      additions.push({x:x+dx,y,z:z+dz,state:item+'[facing='+facing+',part=head]',role});
      state+='[facing='+facing+',part=foot]';
    } else if(item.endsWith('_slab')) state+='[type=top]';
    else if(item.endsWith('_leaves'))state+='[persistent=true]';
    else if(facing)state+='[facing='+facing+']';
    additions.push({x,y,z,role,state});
  }
  for(const p of additions)cells.set(key(p),p);
  if(!additions.length)return;
  for(const p of cells.values()){
    const name=id(p.state);
    if(!/(?:_fence|_wall|_pane|iron_bars)$/.test(name))continue;
    const links=bearings.map(dir=>{
      const [dx,dz]=steps[dir];
      const other=cells.get(key({...p,x:p.x+dx,z:p.z+dz}));
      const linked=connects(name,dir,other?.state??'');
      return dir+'='+(name.endsWith('_wall') ? linked?'low':'none' : String(linked));
    });
    p.state=name+'['+links.join(',')+']';
  }
}

/** A north-facing frame is the shared input to all four Studio passes. The
 * approved shell is already rotated and may contain real material swaps. */
export function finishScene(project:Project, shell:StudioBlock[], turnCount:number,
                            worldWidth:number, worldDepth:number, roof:boolean, observed:boolean):StudioPlan|null {
  const match=/^(hearth|tide|briar)(west)? house$/i.exec(project.name);
  const width=turnCount%2 ? worldDepth : worldWidth, depth=turnCount%2 ? worldWidth : worldDepth;
  if(!match || !(width===15 ? depth===9 : (width===7||width===11)&&depth===7))return null;
  const door=shell.find(p=>p.state.includes('_door[')&&p.state.includes('half=lower'));
  if(!door)return null;
  const inverse=(4-turnCount)%4, mid=width>>1;
  const blocks:StudioBlock[]=[];
  for(const p of shell) {
    const local=rotate(p.x-door.x,p.z-door.z,inverse);
    const x=local.x+mid,y=p.y-door.y,z=local.z;
    if(x<0 || x>=width || z<0 || z>=depth || y>11)return null;
    if(y < -2) continue; // entirely below the Studio ground plane
    const state=orient(p.state,inverse);
    blocks.push({...p,x,y,z,state:state.includes('_door[')&&!state.includes('hinge=')
      ? state.slice(0,-1)+',hinge='+(match[2]?'right':'left')+']' : state});
  }
  const brief:StudioBrief={theme:match[1]!.toLowerCase() as StudioBrief['theme'],
    tower:match[2]?'left':'right',seed:827,facade:'clock',skyline:'grand',garden:'rose',...project.decor};
  const frame={width,depth,name:project.name,blocks,height:Math.max(...blocks.map(p=>p.y+1))};
  const staged=observed ? blocks.map(p=>({...p,y:p.y+2,z:p.z+3}))
    : compose(brief,frame,id(door.state).replace(/_door$/,'')).blocks;
  const cells=new Map(staged.map(p=>[key(p),p]));
  applyFinishes(project,cells,door,width,depth+3,inverse);
  const shown=[...cells.values()].filter(p=>roof || p.role==='interior' || (p.role!=='roof' && p.y<5));
  if(!shown.length)return null;
  return worldPlan({name:project.name,width,depth:depth+3,blocks:shown,height:Math.max(...shown.map(p=>p.y+1))},turnCount);
}
