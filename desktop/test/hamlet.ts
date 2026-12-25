// A very small base with everything the file format can say: three sections, a floor below the turf, storage, turned blocks.
// Run it to write the file the server's own scene reads: node desktop/test/hamlet.ts server/src/smoke/resources/designs/hamlet.schem
import { writeFile } from 'node:fs/promises';
import { mergeBase, planKey, reviewSection, type Design, type MasterPlan } from '../src/studio/base.ts';
import { schematicBytes } from '../src/studio/schematic.ts';

const plan: MasterPlan = { type: 'masterplan', name: 'Hamlet', style: 'Oak and cobblestone', width: 32, depth: 32, entrance: 'gate',
  palette: ['cobblestone', 'oak_planks', 'oak_log'], sections: [
    { id: 'gate', kind: 'gate', x: 14, y: 0, z: 18, width: 9, depth: 5, height: 7, phase: 3, purpose: 'Way in', connects: ['hall'] },
    { id: 'hall', kind: 'hall', x: 14, y: 0, z: 9, width: 9, depth: 9, height: 7, phase: 3, purpose: 'Common hall', connects: ['store'] },
    { id: 'store', kind: 'storage', x: 5, y: -3, z: 9, width: 9, depth: 9, height: 9, phase: 2, purpose: 'Sunk storehouse', connects: [] },
  ] };
const drawings: Record<string, string[]> = {
  gate: ['cobblestone 0 0 0 8 0 4', 'cobblestone 0 1 0 1 4 4', 'repeat 1 7 0 0', 'oak_log[axis=x] 0 5 0 8 5 4', 'torch 1 6 4 1 6 4', 'torch 7 6 4 7 6 4'],
  hall: ['oak_planks 0 0 0 8 0 8', 'walls cobblestone 0 1 0 8 4 8', 'oak_log 0 1 0 0 4 0', 'repeat 1 8 0 0', 'repeat 1 0 0 8',
    'oak_planks 0 5 0 8 5 8', 'clear 0 1 4 0 2 5', 'clear 4 1 8 5 2 8', 'glass 8 2 3 8 3 5', 'torch 4 1 2 4 1 2', 'crafting_table 7 1 1 7 1 1',
    'oak_stairs[facing=south] 2 1 7 2 1 7'],
  store: ['cobblestone 0 0 0 8 0 8', 'walls cobblestone 0 1 0 8 7 8', 'oak_planks 0 8 0 8 8 8', 'clear 8 4 4 8 5 5',
    'stairs_up east cobblestone_stairs 5 1 4 7 3 5', 'chest[facing=south] 1 1 1 2 1 1', 'torch 4 1 1 4 1 1'],
};
export const hamlet: Design = { plan, work: Object.fromEntries(plan.sections.map(({ id, width, depth }) =>
  [id, { drawing: { type: 'drawing' as const, width, depth, strokes: drawings[id]! } }])) };

const [, script, file] = process.argv;
if (file && script?.endsWith('hamlet.ts')) {
  for (const s of plan.sections) for (const issue of reviewSection(plan, s, hamlet.work[s.id]!.drawing!).issues) console.error(s.id, issue.text);
  await writeFile(file, await schematicBytes(mergeBase(hamlet)!));
  console.log('hamlet', planKey(plan));
}
