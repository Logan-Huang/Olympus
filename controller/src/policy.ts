import { ActionSchema, type Action, type StudioSlot, type ValidatedObservation } from './contracts.js';

// A final guard on proposals. Actual execution must recheck the live server state.
export function permitted(action: Action, observation: ValidatedObservation | StudioSlot, task = 'command'): boolean {
  if (action.type === 'wait') return true;
  if (action.type === 'refused') return task === 'architecture';
  if (action.type === 'schematic' || action.type === 'drawing' || action.type === 'masterplan') return task === 'architecture' && ('studioOnly' in observation
    || observation.health > 0 && observation.allowedActions.includes('design'));
  if ('studioOnly' in observation) return task === 'architecture' && action.type === 'design'
    && !!action.studio && action.plot === undefined && action.district === undefined;
  if (task === 'architecture' && action.type !== 'design' && action.type !== 'technical') return false;
  if (task === 'dialogue' && action.type !== 'speak') return false;
  // A technical build is a design preview: the same request permission, and never an order.
  const kind = action.type === 'technical' ? 'design' : action.type;
  if (!observation.allowedActions.includes(kind) || observation.health <= 0) return false;
  switch (action.type) {
    case 'design':
    case 'technical':
      return task === 'architecture';
    case 'follow':
      return action.player.toLowerCase() !== ('AI.' + observation.alias).toLowerCase()
        && observation.visiblePlayers.includes(action.player);
    case 'craft':
      return observation.recipes.includes(action.recipe);
    case 'place':
      return (observation.inventory[action.item] ?? 0) > 0 && observation.placements.some(p =>
        p.item === action.item && p.x === action.x && p.y === action.y && p.z === action.z);
    case 'collect_logs':
    case 'speak':
      return true;
  }
}

// Return null for a rejected match and undefined for unrecognized instructions. Only the latter can use a model.
export function directAction(instruction: string, state: ValidatedObservation, ownerName?: string): Action | null | undefined {
  const text = instruction.trim().replace(/^please\s+/iu, '');
  const request = text.replace(/[.!]$/u, '').trim();
  if (/^wait$/iu.test(request)) return { type: 'wait' };
  const follow = /^follow\s+(\S+)$/iu.exec(request);
  if (follow) {
    const name = follow[1]?.toLowerCase() === 'me' ? ownerName : follow[1];
    return checked({ type: 'follow', player: state.visiblePlayers.find(p => p.toLowerCase() === name?.toLowerCase()) });
  }
  const gather = /^(?:gather|collect|chop|get)\s+(?:(\d+)\s+)?(?:logs?|wood)$/iu.exec(request);
  if (gather) return checked({ type: 'collect_logs', count: Number(gather[1] ?? 1) });
  const craft = /^(?:craft|make)\s+(?:(\d+|a|an)\s+)?([a-z][a-z0-9_ ]*)$/iu.exec(request);
  if (craft?.[2]) {
    const recipe = craft[2].toLowerCase().replace(/ +/gu, '_');
    const times = craft[1] && /^\d+$/u.test(craft[1]) ? Number(craft[1]) : 1;
    return checked({ type: 'craft', recipe, times });
  }
  const place = /^place\s+([a-z][a-z0-9_ ]*)\s+at\s+(-?\d+)\s+(-?\d+)\s+(-?\d+)$/iu.exec(request);
  if (place?.[1]) return checked({
    type: 'place', item: place[1].toLowerCase().replace(/ +/gu, '_'),
    x: Number(place[2]), y: Number(place[3]), z: Number(place[4]),
  });
  const speak = /^(?:say|speak)\s+(.+)$/iu.exec(text);
  if (speak) return checked({ type: 'speak', text: speak[1] });
  return undefined;
}

function checked(candidate: unknown): Action | null {
  const action = ActionSchema.safeParse(candidate);
  return action.success ? action.data : null;
}
