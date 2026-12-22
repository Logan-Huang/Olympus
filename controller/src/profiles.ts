import { createHash } from 'node:crypto';
import type { AgentProfile } from './engine.js';

// Match Agent.id() in the server. Roles stay with a stable slot through display-name changes.
export function slotId(slot: string) {
  const bytes = createHash('md5').update('olympus:agent:v1:' + slot.toLowerCase()).digest();
  bytes[6] = (bytes.readUInt8(6) & 0x0f) | 0x30;
  bytes[8] = (bytes.readUInt8(8) & 0x3f) | 0x80;
  const hex = bytes.toString('hex');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

const roster = [
  ['Atlas', 'settlement planning', 'decisive', 'organized', 'Get everyone under cover before dusk'],
  ['Athena', 'architecture', 'inventive', 'precise', 'Design a welcoming settlement on safe ground'],
  ['Apollo', 'construction', 'practical', 'sociable', 'Connect shelters with reliable paths'],
  ['Hephaestus', 'crafting and equipment', 'methodical', 'generous', 'Keep useful tools in reserve'],
  ['Hades', 'mining', 'cautious', 'persistent', 'Secure an accessible supply of stone'],
  ['Demeter', 'farming', 'patient', 'observant', 'Maintain a renewable food supply'],
  ['Artemis', 'scouting', 'curious', 'independent', 'Scout resources and safe routes home'],
  ['Ares', 'defense', 'protective', 'disciplined', 'Help the group escape hostile mobs'],
  ['Hermes', 'logistics', 'efficient', 'outgoing', 'Get supplies to the people who need them'],
  ['Poseidon', 'coastal exploration', 'adventurous', 'watchful', 'Find safe shoreline routes'],
  ['Iris', 'supply delivery', 'resourceful', 'prompt', 'Bring lumber and supplies to active building crews'],
  ['Daedalus', 'carpentry and masonry', 'inventive', 'careful', 'Frame the houses and prepare stone for the roofs'],
  ['Persephone', 'provisions', 'patient', 'practical', 'Keep the community fed through the night'],
  ['Orion', 'cave mining', 'thorough', 'resolute', 'Find ore and keep a safe return route to town'],
  ['Hestia', 'household crafts', 'welcoming', 'attentive', 'Finish rooms and keep common storage accessible'],
  ['bot16', 'stonework', 'steady', 'precise', 'Keep building crews supplied with masonry'],
  ['bot17', 'forestry', 'careful', 'patient', 'Harvest timber and replant the forest'],
  ['bot18', 'excavation', 'thorough', 'cautious', 'Keep mine entrances navigable'],
  ['bot19', 'construction', 'practical', 'organized', 'Complete foundations near the work site'],
  ['bot20', 'supplies', 'helpful', 'prompt', 'Restock the building sites'],
  ['bot21', 'provisions', 'observant', 'patient', 'Maintain a reserve of meals'],
  ['bot22', 'repairs', 'steady', 'careful', 'Repair damage around town'],
  ['bot23', 'scouting', 'independent', 'curious', 'Find distant building materials'],
  ['bot24', 'crafting', 'efficient', 'generous', 'Make the fittings for new homes'],
  ['bot25', 'mining', 'persistent', 'cautious', 'Bring ore back to shared storage'],
] as const;

export const slots = roster.map(([slot]) => slot);

// These profiles control permission to request unattended model calls. Survival
// decisions run locally on the server even without that separate permission.
export function defaults(): Record<string, AgentProfile> {
  return Object.fromEntries(roster.map(([slot, specialty, a, b, goal]) =>
    [slotId(slot), { specialty, traits: [a, b], goals: [goal], autonomy: 'manual' }]));
}
