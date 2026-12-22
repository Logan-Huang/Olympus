import type { Profile, Project } from './data';
import type { Action } from './runtime';

type Continue = Extract<Action, { type: 'continueGallery' }>;
type Review = { action?: Continue; detail: string };
const handoff = ' In Civilization, a fully supplied volunteer can take over an unstarted wing while the original builder looks for wood.';

export function houseProgress(plan: Project) {
  const remaining = plan.total - plan.completed;
  return `${plan.name} · ${plan.completed} of ${plan.total} placed · ${remaining} ${remaining === 1 ? 'block' : 'blocks'} left`;
}

/** The dialog and both entry points use the same live eligibility checks.
 * The server still checks each builder, the site and the materials on confirmation. */
export function houseContinuation(plan: Project | null | undefined, agents: readonly Profile[],
  canSend: boolean, stopped: boolean): Review | undefined {
  if (!plan || plan.custom || !/^(?:halted|interrupted|incomplete)\b/u.test(plan.status)
      || plan.completed < 0 || plan.completed >= plan.total) return;
  const width = Math.max(0, ...plan.blocks.map(b => b.x + 1));
  const depth = Math.max(0, ...plan.blocks.map(b => b.z + 1));
  const compact = width === 7 && depth === 7 && /^(?:Rustic|(?:Hearth|Tide|Briar)(?:west)?) house$/u.test(plan.name);
  if (!compact && !(Math.max(width, depth) === 11 && Math.min(width, depth) === 7)) return;
  if (plan.workers.length !== 3 || new Set(plan.workers).size !== 3)
    return { detail: 'The original three builders are missing from this record.' };
  if (plan.completed === 0) {
    if (plan.status !== 'interrupted before shutdown' || plan.placedIndices?.length !== 0
        || plan.x == null || plan.y == null || plan.z == null || plan.blocks.length !== plan.total
        || !plan.blocks.some(b => b.role.toLowerCase() === 'door')) return;
    if (stopped || !canSend) return { detail: 'Wait for the server and agents to be ready.' };
    if (agents.filter(a => a.online && a.mode === 'civilization').length < 3)
      return { detail: 'Bring three Civilization workers online to resume gathering.' };
    return {
      action: { type:'continueGallery', agent:plan.workers[0]!, count:0 },
      detail: 'The crew will gather materials for the saved site at ' + [plan.x, plan.y, plan.z].join(', ') + '.',
    };
  }
  if (plan.completed >= 768 || plan.placedIndices?.length !== plan.completed
      || !plan.placedIndices.some(i => plan.blocks[i]?.role.toLowerCase() === 'door'))
    return { detail: 'A verified entrance and matching placement record are required.' };
  if (stopped) return { detail: 'Resume the agents before continuing construction.' };
  if (!canSend) return { detail: 'Wait for the managed server to be ready.' };
  const required = plan.workers.filter((_,i) => i !== plan.paidSide);
  const canQueue = agents.filter(a=>a.online && a.mode==='civilization').length >= required.length;
  const queued:Review = {
    action:{type:'continueGallery',agent:plan.workers[0]!,count:plan.completed},
    detail:'The server will check the saved house and recruit available residents when they finish their current tasks.',
  };
  const volunteers = agents.filter(a=>!required.includes(a.alias) && a.online && a.mode==='civilization'
    && (a.state==='idle'||a.canRegroup) && (a.health??20)>=9 && (a.food??20)>=10
    && (!a.dimension||['minecraft:overworld','overworld'].includes(a.dimension))
    && (a.x==null||a.y==null||a.z==null||plan.x==null||plan.y==null||plan.z==null||
      Math.abs(a.y-plan.y)<=16 && Math.hypot(a.x-plan.x,a.y-plan.y,a.z-plan.z)<=64));
  const relieved:string[]=[];
  for (const name of required) {
    const worker = agents.find(a => a.alias === name);
    if (volunteers.length && (!worker?.online || worker.state!=='idle' && !worker.canRegroup
        || (worker.health??20)<9 || (worker.food??20)<7
        || worker.dimension && !['minecraft:overworld','overworld'].includes(worker.dimension)
        || worker.x!=null && worker.y!=null && worker.z!=null && plan.x!=null && plan.y!=null && plan.z!=null
          && (Math.abs(worker.y-plan.y)>16 || Math.hypot(worker.x-plan.x,worker.y-plan.y,worker.z-plan.z)>96))) {
      relieved.push(name);
      volunteers.pop();
      continue;
    }
    if (!worker?.online) return canQueue ? queued : { detail: `Bring ${name} online or free up a nearby resident.` };
    // Only the server can confirm that this empty-handed survey is independent.
    const surveying = compact && worker.mode === 'civilization'
      && /^(?:(?:scouting for wood|checking a shared timber site) )?gather 0\/[1-9]\d? SCAN$/u.test(worker.state ?? '');
    if (worker.state !== 'idle' && !surveying && !worker.canRegroup)
      return canQueue ? queued : { detail: `${name} is busy. A nearby free resident can take their place.` };
    if (worker.health != null && worker.health <= 6)
      return { detail: `Wait for ${name} to recover health.` };
    if (worker.dimension && !['minecraft:overworld', 'overworld'].includes(worker.dimension))
      return { detail: `${name} must return to the Overworld.` };
    if (worker.x != null && worker.y != null && worker.z != null && plan.x != null && plan.y != null && plan.z != null
        && Math.hypot(Math.floor(worker.x) - plan.x, Math.floor(worker.y) - plan.y, Math.floor(worker.z) - plan.z) > 96)
      return { detail: `${name} must be within 96 blocks of the site.` };
  }
  const lowBeam = compact && plan.placedIndices.some(i => {
    const b = plan.blocks[i];
    return b?.role.toLowerCase() === 'roof' && b.y === 2 && b.x === 3 && b.z === 3;
  });
  return {
    action: { type: 'continueGallery', agent: plan.workers[0]!, count: plan.completed },
    detail: (plan.paidSide ? 'One wing is finished. Only two positions need filling. ' : '') +
      (relieved.length ? `Available residents can cover for ${relieved.join(', ')}. ` : '') +
      (lowBeam ? 'The crew will remove five low ceiling boards, keep the supports and doorway, and gather wood for a taller roof. The placement count will change.' + handoff
      : compact ? 'The server checks the supports and entrance. The west wing can be complete or untouched. The east wing must be untouched.' + handoff
      : 'The server checks the saved entrance, supplies and available builders before work resumes.'),
  };
}
