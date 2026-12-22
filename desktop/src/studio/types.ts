/** Blocks use vanilla Java IDs without the minecraft: prefix, e.g. spruce_stairs[facing=east,half=bottom]. */
export type StudioBlock = {x: number; y: number; z: number; state: string; role: 'roof'|'wall'|'detail'|'site'|'interior'|'foundation'};
export type StudioPlan = {name: string; width: number; height: number; depth: number; blocks: StudioBlock[]; preserveGround?: boolean; clearGround?: {x:number;z:number}[]};
export const themes = ['hearth','tide','briar'] as const;
export type Amenities = {portal:boolean; enchanting:boolean; storage:number};
export type PlotFit = {width:number;depth:number;left:number;front:number;across:number;back:number};
export type StudioBrief = {amenities?:Amenities; fit?:PlotFit; theme: typeof themes[number]; tower: 'left'|'right'; garden: 'rose'|'meadow'|'lavender'; seed: number; facade?: 'clock'|'rose'|'timber'; skyline?: 'grand'|'twin'|'country'; finish?:{panel:string;tile:string}};
