import type { Project, TechnicalPreview } from './data';

// Owner choices for function-verified technical builds. Java owns the grammar (TechBuild.java),
// regenerates every block from the code and refuses anything else. This only composes the code.
export type Facing = 'north' | 'east' | 'south' | 'west';
export const facings: Facing[] = ['north', 'east', 'south', 'west'];
export type TechnicalChoice =
  | { kind: 'creeper_farm'; arm: number; layers: number; drop: number; collect: Facing }
  | { kind: 'spawner_xp'; mob: 'skeleton' | 'zombie'; facing: Facing; fall: number; spawner: 'latest' | [number, number, number] }
  | { kind: 'cane_farm'; length: number; facing: Facing }
  | { kind: 'cobble_generator'; facing: Facing };
export type TechnicalKind = TechnicalChoice['kind'];

export const technicalKinds: { kind: TechnicalKind; title: string; detail: string }[] = [
  { kind: 'creeper_farm', title: 'Creeper farm', detail: 'Dark trapdoor platforms high above a hopper and chest. Only creepers fit.' },
  { kind: 'spawner_xp', title: 'Spawner XP farm', detail: 'Water sweeps a witnessed dungeon spawner into a shaft. Finish weakened mobs for experience.' },
  { kind: 'cane_farm', title: 'Sugar cane farm', detail: 'One observer fires a row of pistons when the first cane grows.' },
  { kind: 'cobble_generator', title: 'Cobblestone generator', detail: 'Lava meets water over a hopper, so every drop reaches the chest.' },
];

export const bounds = { arm: [3, 7], layers: [1, 3], drop: [23, 40], fall: [6, 11], length: [3, 7] } as const;

export function defaultChoice(kind: TechnicalKind): TechnicalChoice {
  switch (kind) {
    case 'creeper_farm': return { kind, arm: 7, layers: 2, drop: 24, collect: 'south' };
    case 'spawner_xp': return { kind, mob: 'skeleton', facing: 'south', fall: 11, spawner: 'latest' };
    case 'cane_farm': return { kind, length: 7, facing: 'south' };
    case 'cobble_generator': return { kind, facing: 'south' };
  }
}

const clamp = (value: number, [min, max]: readonly [number, number]) =>
  Math.min(max, Math.max(min, Number.isInteger(value) ? value : min));

export function technicalCode(choice: TechnicalChoice): string {
  switch (choice.kind) {
    case 'creeper_farm':
      return `creeper_farm/${clamp(choice.arm, bounds.arm)}/${clamp(choice.layers, bounds.layers)}/${clamp(choice.drop, bounds.drop)}/${choice.collect}`;
    case 'spawner_xp':
      return `spawner_xp/${choice.mob}/${choice.facing}/${clamp(choice.fall, bounds.fall)}/${
        choice.spawner === 'latest' ? 'latest' : choice.spawner.map(n => Math.trunc(n)).join(',')}`;
    case 'cane_farm': return `cane_farm/${clamp(choice.length, bounds.length)}/${choice.facing}`;
    case 'cobble_generator': return `cobble_generator/${choice.facing}`;
  }
}

/** The server's technical preview, shaped for the shared 3D and isometric project viewer. */
export function technicalProject(preview: TechnicalPreview): Project {
  return {
    name: preview.title, status: 'preview ready', workers: [], completed: 0, total: preview.blocks.length,
    materials: preview.materials, custom: true,
    blocks: preview.blocks.map(b => ({ x: b.x, y: b.y, z: b.z, item: b.item, role: b.role, state: b.state ?? null })),
  };
}
