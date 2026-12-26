/** Blocks use vanilla Java IDs without the minecraft: prefix, e.g. spruce_stairs[facing=east,half=bottom]. */
export type StudioBlock = {x: number; y: number; z: number; state: string; role: 'roof'|'wall'|'detail'|'site'|'interior'|'foundation'};
/** A design as one dense grid, X fastest, then Z, then Y. 0 is left as the world has it, 1 is cleared, the rest names a state. */
export type Grid = {palette: readonly string[]; cells: Uint16Array; blocks: number};
export type StudioPlan = {name: string; width: number; height: number; depth: number; blocks: StudioBlock[]; preserveGround?: boolean; clearGround?: {x:number;z:number}[];
  /** Large designs carry their grid. `blocks` is then only spelled out when somebody asks for it. */
  grid?: Grid;
  earthwork?: {cut:number;fill:number;floor:number};
  /** The parts of a megabase, written into the file so that crews can open them one after another. */
  sections?: readonly SectionTag[];
  /** The layer of a base that lies flush in the ground. Cellars are below it. */
  ground?: number};
/** `phase` is when a part opens: 1 site, 2 foundations, 3 shells, 4 roofs, 5 interiors, 6 light, 7 grounds. */
export type SectionTag = {name:string; kind:string; phase:number; x:number; y:number; z:number; width:number; height:number; depth:number; after?:string[]};
export const themes = ['hearth','tide','briar'] as const;
export type Amenities = {portal:boolean; enchanting:boolean; storage:number};
export type PlotFit = {width:number;depth:number;left:number;front:number;across:number;back:number};
export type StudioBrief = {amenities?:Amenities; fit?:PlotFit; theme: typeof themes[number]; tower: 'left'|'right'; garden: 'rose'|'meadow'|'lavender'; seed: number; facade?: 'clock'|'rose'|'timber'; skyline?: 'grand'|'twin'|'country'; finish?:{panel:string;tile:string}};
