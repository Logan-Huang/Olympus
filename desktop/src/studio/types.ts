/** Blocks use vanilla Java IDs without the minecraft: prefix, e.g. spruce_stairs[facing=east,half=bottom]. */
export type StudioBlock = {x: number; y: number; z: number; state: string; role: 'roof'|'wall'|'detail'|'site'|'interior'|'foundation'};
export type StudioPlan = {name: string; width: number; height: number; depth: number; blocks: StudioBlock[]};
export const themes = ['hearth','tide','briar'] as const;
export type StudioBrief = {theme: typeof themes[number]; tower: 'left'|'right'; garden: 'rose'|'meadow'|'lavender'; seed: number; facade?: 'clock'|'rose'|'timber'; skyline?: 'grand'|'twin'|'country'; finish?:{panel:string;tile:string}};
