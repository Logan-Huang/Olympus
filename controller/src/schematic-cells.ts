import { buildingBlock } from './house-drawing.ts';

export const drawingIssues = ['FORMAT','SIZE','MATERIAL','STOCK','BOUNDS','BUDGET','FLOATING','ENTRY','RESPONSE'] as const;
export type DrawingIssue = typeof drawingIssues[number];
export class DrawingValidation extends Error {
  readonly issue: DrawingIssue;
  constructor(issue: DrawingIssue, message: string) { super(message); this.issue=issue; }
}

const wood='(?:oak|spruce|birch|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar)';
const carpentry=new RegExp('^(?:stripped_'+wood+'_log|'+wood+'_(?:stairs|door|trapdoor|leaves|fence_gate|button|pressure_plate|wood))$');
const masonry=/^(?:cobblestone|stone|stone_brick|sandstone|red_sandstone|smooth_sandstone|smooth_red_sandstone|brick|quartz|prismarine|prismarine_brick|dark_prismarine|polished_andesite|polished_deepslate|cobbled_deepslate|deepslate_tile|deepslate_brick|polished_blackstone_brick|(?:waxed_)?(?:(?:exposed|weathered|oxidized)_)?cut_copper)_(?:stairs|slab)$/;
const coloured=/^(?:white|light_gray|gray|black|brown|red|orange|yellow|lime|green|cyan|light_blue|blue|purple|magenta|pink)_(?:stained_glass|stained_glass_pane|terracotta|concrete|wool|carpet|bed)$/;
const details=new Set(('lantern soul_lantern glowstone sea_lantern shroomlight ochre_froglight verdant_froglight pearlescent_froglight '+
  'polished_andesite polished_diorite polished_granite polished_deepslate polished_basalt deepslate_tiles deepslate_bricks '+
  'polished_blackstone polished_blackstone_bricks smooth_stone smooth_stone_slab smooth_sandstone smooth_red_sandstone '+
  'cut_sandstone chiseled_sandstone chiseled_stone_bricks quartz_block smooth_quartz quartz_pillar prismarine dark_prismarine '+
  'prismarine_bricks mossy_stone_bricks mossy_cobblestone sand gravel grass_block coarse_dirt moss_block snow_block '+
  'terracotta packed_mud mud_bricks red_nether_bricks nether_bricks end_stone_bricks hay_block gold_block iron_block '+
  'barrel ladder stonecutter cartography_table smithing_table anvil cauldron composter hopper iron_bars ender_chest '+
  'blast_furnace smoker loom grindstone brewing_stand soul_sand farmland lectern water_cauldron carved_pumpkin '+
  'azalea_leaves flowering_azalea_leaves allium azure_bluet flower_pot lily_pad bamboo wheat potatoes carrots beetroots '+
  'nether_wart melon melon_stem pumpkin_stem pumpkin sugar_cane mud water lava pointed_dripstone dripstone_block '+
  'piston observer redstone_wire target iron_chain lightning_rod crying_obsidian stone_brick_wall amethyst_block '+
  'diorite andesite granite deepslate blackstone basalt quartz_bricks cobblestone_wall mossy_cobblestone_wall').split(' '));

export function studioBlock(id:string) {
  return buildingBlock.test(id)||details.has(id)||carpentry.test(id)||masonry.test(id)||coloured.test(id)
    ||/^(?:waxed_)?(?:(?:exposed|weathered|oxidized)_)?cut_copper$/.test(id);
}

export function checkedCells(w:number,l:number,height:number,grid:Map<number,string>,limit:number) {
  const plane=w*l;
  if (!grid.size||grid.size>limit) throw new DrawingValidation('BUDGET','Outside the construction budget');
  // Every mass must have a chain of clickable neighbours to ground.
  const supported=new Set([...grid.keys()].filter(i=>i<plane));
  const adjacent=(i:number)=>[i%w?i-1:-1,i%w<w-1?i+1:-1,i%plane>=w?i-w:-1,i%plane<plane-w?i+w:-1];
  for (const i of supported) for (const next of [...adjacent(i),i-plane,i+plane])
    if (grid.has(next)) supported.add(next);
  if (supported.size!==grid.size) throw new DrawingValidation('FLOATING','Floating blocks');
  const walkable=(i:number)=>{
    const feet=grid.get(i+plane), head=grid.get(i+2*plane);
    if (!feet&&!head) return true;
    // A matching two-block wooden door can be opened from either side.
    if (feet&&head) return feet.split('[')[0]===head.split('[')[0]
      && feet.includes('_door[')&&feet.includes('half=lower')&&head.includes('half=upper');
    return !head&&!!feet&&/_(?:carpet|fence_gate|pressure_plate)(?:\[|$)/.test(feet);
  };
  const entrance=new Set<number>();
  for(let i=0;i<plane;i++) if(adjacent(i).includes(-1)&&walkable(i)) entrance.add(i);
  let covered=0;
  for(const i of entrance) {
    for (const next of adjacent(i)) if(next>=0&&walkable(next)) entrance.add(next);
    if(grid.has(i)&&!adjacent(i).includes(-1)) for(let y=3;y<height;y++)
      if(grid.has(i+y*plane)){ covered++; break; }
  }
  if (covered<4) throw new DrawingValidation('ENTRY','No accessible covered interior');
  return [...grid].map(([i,item])=>({x:i%w,y:Math.floor(i/plane),z:Math.floor(i/w)%l,item}));
}
