// Pure data shared with the Studio renderer. No provider, game or filesystem access.
export type Drawing = {type:'drawing'; width:number; depth:number; strokes:string[]};
export const drawingIssues = ['FORMAT','SIZE','MATERIAL','STOCK','BOUNDS','BUDGET','FLOATING','ENTRY','RESPONSE'] as const;
export type DrawingIssue = typeof drawingIssues[number];
export class DrawingValidation extends Error {
  readonly issue: DrawingIssue;
  constructor(issue: DrawingIssue, message: string) { super(message); this.issue=issue; }
}

// Normalize two corners of the same cuboid before the strict wire schema.
// Never substitute materials, clip coordinates or create extra design cells.
export function canonicalStroke(text:string) {
  if (text.length>96 || /[^a-z0-9_ :]/u.test(text)) return text;
  const normalized=text.trim().replace(/^minecraft:/u,'').replace(/ +/gu,' ');
  if (!strokePattern.test(normalized)) return text;
  const [item,...coords]=normalized.split(' ');
  const [x,y,z,u,v,t]=coords.map(Number) as [number,number,number,number,number,number];
  return [item,Math.min(x,u),Math.min(y,v),Math.min(z,t),Math.max(x,u),Math.max(y,v),Math.max(z,t)].join(' ');
}
export function drawingDraft(instruction:string) {
  const match=/^Studio draft Custom ([1-9]\d{0,2})x([1-9]\d{0,2}) · (.+) · Drawing$/u.exec(instruction);
  if (!match || instruction.length>512) return;
  const width=Number(match[1]),depth=Number(match[2]);
  if (width>=7&&width<=120&&depth>=7&&depth<=120) return {width,depth};
  return undefined;
}
export const strokePattern = /^[a-z][a-z_]{0,31}(?: (?:0|[1-9]\d?)){6}$/;
export const buildingBlock = /^(?:air|sandstone|red_sandstone|cobblestone|cobbled_deepslate|stone|stone_bricks|glass|glass_pane|bricks|dirt|crafting_table|bookshelf|chest|furnace|obsidian|enchanting_table|(?:oak|birch|spruce|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar)_(?:log|planks|slab|fence))$/;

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

// Only the generic editor gets the wider palette. Mapped sites use their observed materials.
export const studioPaletteGuide=[
  'Choose from air sandstone red_sandstone cobblestone cobbled_deepslate stone stone_bricks glass glass_pane bricks dirt crafting_table bookshelf chest furnace obsidian enchanting_table and '+[...details].join(' ')+'.',
  'Wood families (oak spruce birch jungle acacia dark_oak mangrove cherry pale_oak) allow logs, stripped logs, wood, planks, slabs, stairs, doors, trapdoors, leaves, fences, gates, buttons and pressure plates. Dyed families include wool, carpet, beds, stained glass and panes, terracotta and concrete.',
  'Use vanilla cut copper variants and standard stairs and slabs in stone, cobblestone, stone brick, bricks, sandstone, quartz, prismarine, polished andesite, deepslate or cut copper. Use actual block IDs, e.g. stone_brick_stairs. Avoid unsupported variants.',
].join(' ');

export function houseCells(d:Drawing, allowed?:readonly string[]) {
  const {width:w,depth:l,strokes}=d;
  const auto=!!allowed;
  if (d.type!=='drawing' || ![w,l].every(n=>Number.isInteger(n)&&n>=5&&n<=(auto?11:64))
    || !Array.isArray(strokes)||strokes.length<4||strokes.length>96) throw new DrawingValidation('SIZE','Invalid drawing size');
  const plane=w*l;
  const grid=new Map<number,string>();
  let work=0;
  for (const stroke of strokes) {
    if (typeof stroke!=='string'||!strokePattern.test(stroke)) throw new DrawingValidation('FORMAT','Invalid block coordinates');
    const [item,...numbers]=stroke.split(' ');
    if (!item||!buildingBlock.test(item)||allowed&&item!=='air'&&!allowed.includes(item)) throw new DrawingValidation('MATERIAL','Unavailable material');
    const [x,y,z,u,v,t]=numbers.map(Number) as [number,number,number,number,number,number];
    work+=(u-x+1)*(v-y+1)*(t-z+1);
    if (x>u||y>v||z>t||u>=w||t>=l||v>=(auto?9:32)) throw new DrawingValidation('BOUNDS','Outside the plot');
    if (work>(auto?6000:262144)) throw new DrawingValidation('BUDGET','Outside the construction budget');
    for (let j=y;j<=v;j++) for(let k=z;k<=t;k++) for(let i=x;i<=u;i++) {
      const cell=j*plane+k*w+i;
      if(item==='air') grid.delete(cell); else grid.set(cell,item);
    }
  }
  return checkedCells(w,l,auto?9:32,grid,auto?384:32768);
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
