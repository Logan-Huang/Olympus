// Local, bottom-up RGBA. Available only for the lifetime of this desktop session.
const tiles = new Map<string, Uint8Array>();
const previews = new Map<string, string>();
const wood = /^(?:oak|birch|dark_oak|pale_oak|poplar|spruce|jungle|mangrove|acacia|cherry|bamboo|crimson|warped)$/;
const shapes = /_(stairs|slab|wall|fence_gate|fence|button|pressure_plate|sign|hanging_sign)$/;
const aliases:Record<string,string> = {
  stone_brick:'stone_bricks',mossy_stone_brick:'mossy_stone_bricks',brick:'bricks',mud_brick:'mud_bricks',
  deepslate_brick:'deepslate_bricks',deepslate_tile:'deepslate_tiles',nether_brick:'nether_bricks',
  polished_blackstone_brick:'polished_blackstone_bricks',red_nether_brick:'red_nether_bricks',
  prismarine_brick:'prismarine_bricks',quartz:'quartz_block_side',end_stone_brick:'end_stone_bricks',resin_brick:'resin_bricks',
  snow_brick:'snow_bricks',packed_ice_brick:'packed_ice_bricks',polished_calcite_brick:'polished_calcite_bricks',
  sulfur_brick:'sulfur_bricks',cinnabar_brick:'cinnabar_bricks',cut_red_sandstone:'cut_red_sandstone',polished_tuff:'polished_tuff',tuff_brick:'tuff_bricks',
  crafting_table:'crafting_table_front',barrel:'barrel_side',bookshelf:'bookshelf',
  smooth_stone:'smooth_stone',grass_block:'grass_block_side',dirt_path:'dirt_path_top',glass_pane:'glass',
  smooth_quartz:'quartz_block_bottom',purpur:'purpur_block',smooth_sandstone:'sandstone_top',
  smooth_red_sandstone:'red_sandstone_top',moss_carpet:'moss_block',heavy_weighted:'iron_block',light_weighted:'gold_block',
};
/** Client names for blocks whose sides differ. The first one that is installed wins. */
function sided(id:string,finish:string):string[] {
  const base=id==='smooth_quartz'?'quartz_block_bottom':id;
  switch(finish) {
    case 'ground': return [base+'_top',base];
    case 'soil': return [base+'_side',base];
    case 'front': return [base+'_front',base+'_occupied',base];
    case 'end': return [base+'_top',base+'_end',base];
    case 'top': return [base+'_top',base+'_end',base];
    case 'bottom': return /_nylium$/.test(base)?['netherrack']:base==='mycelium'||base==='podzol'?['dirt']:[base+'_bottom',base+'_top',base+'_end',base];
    case 'side': return [base+'_side',base+'_side1',base];
    default: return [];
  }
}
const special=/^(?:mycelium|podzol|farmland|melon|pumpkin|carved_pumpkin|jack_o_lantern|target|jukebox|dried_kelp_block|smithing_table|fletching_table|loom|beehive|bee_nest|dispenser|dropper|chiseled_bookshelf|deepslate|bone_block|hay_block|muddy_mangrove_roots|chiseled_quartz_block|composter|tnt)$|_nylium$|_pillar$|basalt$|_froglight$|^(?:chiseled_|cut_)(?:red_)?sandstone$/;
export function tileKey(item:string,finish='face') {
  const id=item.replace(/^minecraft:/,'').replace(/^waxed_/,'');
  if (!/^[a-z0-9_]{1,64}$/.test(id)) return '';
  if (special.test(id) && finish!=='inventory') {
    // Pumpkins share their top and sides, hives and bee nests their ends.
    const from=/^(?:carved_pumpkin|jack_o_lantern)$/.test(id)?finish==='front'||finish==='face'?id:'pumpkin':
      /^(?:chiseled_|cut_)(?:red_)?sandstone$/.test(id)&&(finish==='top'||finish==='bottom')?id.replace(/^(?:chiseled|cut)_/,''):id;
    const names=sided(from,finish==='face'?'side':finish==='wood'?'side':finish);
    if(finish==='front'&&from===id&&/pumpkin|lantern/.test(id)) names.unshift(id);
    return names.find(name=>tiles.has(name))??names[0]??id;
  }
  if (id==='snow') return 'snow';
  if (id==='snow_block') return 'snow';
  if (finish==='inventory' && tiles.has('item/'+id)) return 'item/'+id;
  if (finish==='upper'||finish==='lower') return id+(finish==='upper'?'_top':'_bottom');
  if (finish==='grass' && id==='tall_grass') return 'tall_grass_bottom';
  if (id.endsWith('_door')) return id+(finish==='upperDoor'?'_top':'_bottom');
  if (id==='furnace'||id==='smoker'||id==='blast_furnace') {
    if (finish==='top'||finish==='side'||(id==='smoker'&&finish==='bottom')) return id+'_'+finish;
    return id+(finish==='lit'?'_front_on':'_front');
  }
  if ((id==='crafting_table'||id==='barrel') && (finish==='top'||finish==='side')) return id+'_'+finish;
  if (id==='cactus') return 'cactus_'+(finish==='top'||finish==='bottom'?finish:'side');
  if (id==='potted_azalea_bush'||id==='potted_flowering_azalea_bush')
    return id+(finish==='top'?'_top':finish==='flower'?'_plant':'_side');
  if (id==='grass_block' && finish==='ground') return 'grass_block_top';
  if (id==='grass_block' && finish==='bottom') return 'dirt';
  if (id==='dirt_path') return finish==='side'?'dirt_path_side':finish==='bottom'?'dirt':'dirt_path_top';
  if (id==='bookshelf' && finish==='top') return 'oak_planks';
  if (id==='barrel' && finish==='bottom') return 'barrel_bottom';
  if (id==='azalea'||id==='flowering_azalea') return id+(finish==='top'?'_top':'_side');
  if (id.endsWith('_carpet') && id!=='moss_carpet') return id.slice(0,-7)+'_wool';
  if (/^(?:red_)?sandstone$|^quartz_block$/.test(id) && (finish==='top'||finish==='bottom')) return id+'_'+finish;
  if (id==='quartz_block') return 'quartz_block_side';
  if (id.endsWith('_pane')) return id.slice(0,-5);
  const base=id.replace(shapes,'').replace(/_wood$/,'_log').replace(/_hyphae$/,'_stem');
  if (finish==='end' && /(_log|_stem|bamboo_block)$/.test(base)) return base+'_top';
  if (wood.test(base)) return base+'_planks';
  return Object.hasOwn(aliases,base) ? aliases[base]! : base;
}

export function installTiles(data: unknown) {
  if (!data || typeof data!=='object' || Array.isArray(data)) return;
  for (const [key,raw] of Object.entries(data).slice(0,3072)) {
    if (!/^(?:item\/)?[a-z0-9_]{1,64}$/.test(key) || typeof raw!=='string' || raw.length!==1368) continue;
    try {
      const binary=atob(raw);
      if(binary.length===1024) tiles.set(key,Uint8Array.from(binary,c=>c.charCodeAt(0)));
    } catch { /* Missing or malformed tiles keep their procedural fallback. */ }
  }
  previews.clear();
}
export function localTile(item:string,finish='face') { return tiles.get(tileKey(item,finish)); }
export function studioTile(item:string,finish:string) {
  const src=localTile(item,finish);
  if (!src) return;
  // Client grass, vines and many leaves are grayscale masks. Studio has no
  // biome data, so tint those masks locally and preserve the original alpha.
  const tint=item==='spruce_leaves'?[97,153,97]:item==='birch_leaves'?[128,167,85]:
    /^(?:oak_leaves|dark_oak_leaves|acacia_leaves|jungle_leaves|mangrove_leaves|vine|lily_pad)$/.test(item)?[101,168,61]:
    finish==='ground'||finish==='grass'||item==='fern'||item==='tall_grass'?[140,190,80]:undefined;
  const out=new Uint8ClampedArray(32*32*4);
  for(let i=0;i<32*32;i++) {
    const from=((i>>6)*16+((i%32)>>1))*4;
    out.set(src.subarray(from,from+4),i*4);
    if (tint) for (let c=0;c<3;c++) out[i*4+c]=src[from+c]!*tint[c]!/255;
  }
  return out;
}

// A single data URL per material for SVG elevation views and material swatches.
export function tileImage(item:string,finish='face') {
  const key=tileKey(item,finish);
  const src=tiles.get(key);
  if (!src || typeof document==='undefined') return;
  if (!previews.has(key)) {
    const canvas=document.createElement('canvas');
    canvas.width=canvas.height=16;
    const context=canvas.getContext('2d');
    if(!context) return;
    const image=context.createImageData(16,16);
    for(let row=0;row<16;row++) image.data.set(src.subarray(row*64,row*64+64),(15-row)*64);
    context.putImageData(image,0,0);
    previews.set(key,canvas.toDataURL());
  }
  return previews.get(key);
}
