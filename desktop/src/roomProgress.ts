import type { Project } from './data.ts';

const labels={floor:'Flooring',furniture:'Room fittings',trim:'Porch and window boxes',garden:'Path and planting'};
type Phase=keyof typeof labels;

// Standard Studio receipts arrive after the shell. Custom jobs pay for flooring
// and furniture in the same placement ledger as the roof and walls.
export function roomProgress(plan:Project) {
  if(!plan.custom&&!plan.targets&&!plan.room)return;
  const counts={floor:0,furniture:0,garden:0,trim:0};
  const targets={...counts,...(plan.custom?undefined:plan.targets)};
  const remaining=new Map<string,number>();
  if(plan.custom) {
    const verified=new Set(plan.placedIndices);
    plan.blocks.forEach(({item,role},index)=>{
      if(role!=='floor'&&role!=='furniture')return;
      targets[role]++;
      if(verified.has(index)) counts[role]++;
      else remaining.set(item,(remaining.get(item)??0)+1);
    });
  } else {
    for(const {role} of plan.finishes??[]) counts[role==='hedge'||role==='path'||role==='flower'?'garden':role]++;
  }
  // Server room totals count furniture only. A stool at the wrong coordinate,
  // or an unverified floor under a fully fitted room, cannot finish the house.
  if(plan.room) {
    if(plan.custom) counts.furniture=Math.min(plan.room.installed,counts.furniture);
    else {
      targets.furniture=plan.room.planned;
      counts.furniture=plan.room.installed;
    }
  }
  const phases=(Object.keys(labels) as Phase[]).filter(key=>targets[key]>0).map(key=>({
    key,label:labels[key],total:targets[key],placed:Math.min(counts[key],targets[key]),
  }));
  const room={
    planned:targets.floor+targets.furniture,
    installed:Math.min(counts.floor,targets.floor)+Math.min(counts.furniture,targets.furniture),
  };
  const left=room.planned-room.installed;
  const grounds=phases.some(p=>(p.key==='garden'||p.key==='trim')&&p.placed<p.total);
  if(!phases.length&&!room.planned)return;
  return {phases,room,left,grounds,remaining:Array.from(remaining).sort((a,b)=>b[1]-a[1])};
}

// Only the indexed survival placements belong in the live view. The full
// planned scene remains available separately, including during a survey.
export function placedBlocks(plan:Project) {
  const indices=plan.placedIndices;
  if(!plan.custom||!indices?.length||indices.length!==plan.completed||plan.status.startsWith('preview'))return;
  const paid=new Set(indices);
  if(paid.size!==indices.length)return;
  const blocks=plan.blocks.filter((_,i)=>paid.has(i));
  if(blocks.length!==indices.length)return;
  return blocks;
}
