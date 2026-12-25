import { studioTile } from '../localTiles.ts';
/** Row 0 is the bottom. Use original local artwork for unsupported and missing tiles. */
export const tileSize = 32;
const palette: Record<string,number> = {
  ice:0x90bbed, lava:0xef6318,
  spruce:0x855132, oak:0xc48a46, dark_oak:0x583328, birch:0xe3bc7e, mangrove:0x9a3c31,
  cherry:0xe99d91, acacia:0xbb562d, jungle:0xaf7052, pale_oak:0xe4e0d9, poplar:0xcbb672,
  crimson:0x7b304c, warped:0x1e726c, stone:0x898689, stone_bricks:0x918e8f, cobblestone:0x7b787e,
  andesite:0x9e9d9c, tuff:0x636963, deepslate:0x383746, deepslate_tiles:0x2e2d41,
  deepslate_bricks:0x403e52, cobbled_deepslate:0x4a4553, polished_deepslate:0x494759,
  blackstone:0x352f3b, polished_blackstone_bricks:0x403443, basalt:0x393546,
  calcite:0xeee3d4, smooth_sandstone:0xffdfa5, sandstone:0xe8cb8e, cut_sandstone:0xe6c68f,
  smooth_quartz:0xfff7e9, quartz_block:0xf9ecdb, white_terracotta:0xefd2b7, mushroom_stem:0xe3ceb1,
  orange_terracotta:0xd66a30, terracotta:0xb76740, magenta_terracotta:0xaf537c,
  dark_prismarine:0x136763, prismarine:0x5caaa1, prismarine_bricks:0x4a9d96, oxidized_cut_copper:0x349d88,
  exposed_cut_copper:0xb16d4b, cut_copper:0xe5834f, weathered_cut_copper:0x62a280,
  red_nether_bricks:0x7e2030, nether_bricks:0x501e29, bricks:0xbb5038, mud_bricks:0x98704e,
  purpur_block:0xb469c6, amethyst_block:0x9051d7, gold_block:0xffbf38, iron_block:0x8c8c91,
  moss_block:0x659534, grass_block:0x789f46, coarse_dirt:0x7e4c31, dirt:0x895738,
  rooted_dirt:0x79432d, dirt_path:0xcd9d57, gravel:0x9d8b84, sand:0xe9c78a,
  water:0x39a8c0, oak_leaves:0x467e33, dark_oak_leaves:0x38742b, spruce_leaves:0x1c653d,
  birch_leaves:0x6f9a34, cherry_leaves:0xfba5bd, azalea_leaves:0x608e3c, flowering_azalea_leaves:0x4e893b,
  azalea:0x6e9c2a, flowering_azalea:0x7eb33f, vine:0x589127, lily_pad:0x3b8437, bamboo:0xb7c039,
  iron:0x392f36, brass:0xd59236, rope:0xddbc78, chain:0x392a29, shroomlight:0xffad48,
  lantern:0xffb341, soul_lantern:0x34edff, flame:0xffbe2d, embers:0xff6124, shelf:0x81512c,
  ladder:0xbb8045, fern:0x459135, short_grass:0x72a543, bookshelf:0xbb7846, clay:0x9da7b0, flower_pot:0xb4462b, polished_andesite:0xa8a4a0, granite:0xac7065,
  chiseled_stone_bricks:0x8e8c8d, podzol:0x96633f, furnace:0x696866, cartography_table:0xad7745,
  honeycomb_block:0xe0972a, purple_terracotta:0x80446a, yellow_terracotta:0xe49920, red_mushroom:0xda3420, brown_mushroom:0xb28056, torch:0xffbf31,
  blue_orchid:0x55deff, allium:0xd78aff, poppy:0xf32325, cornflower:0x4674ff, oxeye_daisy:0xfff9de,
  red_tulip:0xfa1924, pink_tulip:0xff8db4, white_tulip:0xfff6f4, orange_tulip:0xff722b,
  dandelion:0xffd015, peony:0xf580a4, lilac:0xca79ff, rose_bush:0xe51f30, sunflower:0xffc417,
  azure_bluet:0xfeffed, lily_of_the_valley:0xf8fefa, pink_petals:0xf795be, torchflower:0xf77322,
  smooth_stone:0xa1a1a3, diorite:0xc3c3c5, clear:0x68adc2, polished_blackstone:0x37323d, gilded_blackstone:0x4a3a30,
  quartz_bricks:0xf1e6dc, quartz_pillar:0xf4eade, purpur_pillar:0xba75cb, polished_basalt:0x5a5961, smooth_basalt:0x4a4a52,
  tuff_bricks:0x626b61, polished_tuff:0x636c66, polished_calcite:0xe6e4dd, polished_calcite_bricks:0xe0ded6, calcite_pillar:0xe8e5dc,
  packed_mud:0x8e6b50, mud:0x3d3a3e, red_sand:0xbe6621, red_sandstone:0xba631d, cut_red_sandstone:0xbe6621, smooth_red_sandstone:0xb5601c,
  snow:0xf9fefe, snow_block:0xf6fcfd, snow_bricks:0xe9f3f6, packed_ice:0x8fb4f7, packed_ice_bricks:0x86acef, blue_ice:0x74a7fd,
  end_stone:0xdbdf9e, end_stone_bricks:0xdae0a2, netherrack:0x622626, soul_sand:0x513e32, soul_soil:0x4b392e, magma_block:0x8f3f1f,
  nether_wart_block:0x730302, warped_wart_block:0x167879, crimson_nylium:0x831f1f, warped_nylium:0x2b7265, glowstone:0xf0c274,
  sea_lantern:0xd6e8e0, ochre_froglight:0xfaf0c4, verdant_froglight:0xe1f5de, pearlescent_froglight:0xf5e7ee, end_rod:0xf4eee6, end_rod_light:0xfff3e4,
  sulfur:0xd9cf62, polished_sulfur:0xe0d671, sulfur_bricks:0xd1c65a, cinnabar:0xa23a33, polished_cinnabar:0xb0433a, cinnabar_bricks:0x98352f,
  resin_block:0xe06a16, resin_bricks:0xcf5a16, slime_block:0x70bf5b, honey_block:0xfbb934, dripstone_block:0x866c5c, bone_block:0xe5e1cf,
  hay_block:0xc5a01b, straw_bed:0xd0ad3a, wheat:0xc9a94a, carrots:0xe58a24, potatoes:0x9bb04a, beetroots:0xa14a55, farmland:0x6f4a2b,
  pumpkin:0xc87417, carved_pumpkin:0xc87417, jack_o_lantern:0xe8912a, melon:0x6f9a24, cactus:0x55822f, dried_kelp_block:0x333b25,
  coal_block:0x141414, raw_iron_block:0xa6886c, raw_copper_block:0x9a6a4f, raw_gold_block:0xdda92f, redstone_block:0xb01a07, lapis_block:0x1f438c,
  diamond_block:0x63ece4, obsidian:0x14101e, crying_obsidian:0x2b0f42, mycelium:0x706367, mushroom_block:0x95705a, brown_mushroom_block:0x95705a, red_mushroom_block:0xc82e2d,
  mangrove_roots:0x4b3b26, muddy_mangrove_roots:0x443a33, bamboo_mosaic:0xc2ac54, pale_moss:0x6b7169, moss:0x659534,
  copper:0xc1694f, exposed_copper:0xa27e68, weathered_copper:0x6d9471, oxidized_copper:0x53a486, copper_metal:0xc1694f,
  loom:0xa98a63, smoker:0x57524a, blast_furnace:0x515052, fletching_table:0xc7b484, smithing_table:0x3b3c47, dispenser:0x7a7a7a, dropper:0x7a7a7a,
  note_block:0x5b3a28, jukebox:0x5e3f2d, target:0xe5b3a4, redstone_lamp:0x7a4a2a, bee_nest:0xcaa04b, beehive:0xb48f58, chiseled_bookshelf:0xb1905a,
  anvil:0x484848, hopper:0x45464a, cauldron:0x4a494a, lectern:0xad8a53, candle_wax:0xeadcb4, soul_flame:0x34edff, amethyst_cluster:0xa67fd0, spore_blossom:0xcf619e,
  dead_tube_coral_block:0x827b78, dead_brain_coral_block:0x7c7572, dead_bubble_coral_block:0x837b78, dead_fire_coral_block:0x857d78, dead_horn_coral_block:0x867e79,
  open_eyeblossom:0xe58a3f, closed_eyeblossom:0x8b8f8c, golden_dandelion:0xffc933, red_shrub:0xa8402f, bush:0x6f9a34, firefly_bush:0x5f7d3d,
  pitcher_plant:0x7585c4, wildflowers:0xf3d94a, leaf_litter:0x9a5f33, dead_bush:0x8f6a35, short_dry_grass:0xb59a58, tall_dry_grass:0xb59a58, cactus_flower:0xe46fa0,
  big_dripleaf:0x6f9133, small_dripleaf:0x6f9133, hanging_roots:0xa1735c, bamboo_leaves:0x6f9a34, large_fern:0x459135, tall_grass:0x72a543,
  crimson_fungus:0xa52c25, crimson_roots:0x7e082b, warped_fungus:0x4a8a7a, warped_roots:0x149c8f, nether_sprouts:0x149c8f, shelf_mushroom:0xc98a55,
  jungle_leaves:0x4f9a2b, acacia_leaves:0x6f9330, mangrove_leaves:0x5a8f2e, pale_oak_leaves:0x8b9487, red_poplar_leaves:0xb8432b, orange_poplar_leaves:0xd97b28,
  yellow_poplar_leaves:0xe2b63a, composter:0x8a5f35, decorated_pot:0x9b5540, shulker_box:0x8b618b,
};
const dye:Record<string,number> = {
  white:0xfff6e6, light_gray:0xa49995, gray:0x625c67, black:0x272132,
  red:0xc31b2b, orange:0xff7c21, yellow:0xffc921, brown:0x78402e,
  pink:0xf692ac, magenta:0xdf3cab, purple:0x873dd4, blue:0x364ecc,
  light_blue:0x60b9ee, cyan:0x229ba8, green:0x5a8516, lime:0x70d328,
};
const glass:Record<string,number>={
  white:0xfffbdb, light_gray:0xb3b1b4, gray:0x635777, black:0x251938,
  red:0xee1530, orange:0xff8934, yellow:0xffcf51, brown:0xb25327,
  pink:0xff6997, magenta:0xe628ae, purple:0x8520ea, blue:0x2754e5,
  light_blue:0x3acbff, cyan:0x19b6ca, green:0x47922d, lime:0x98e440,
};
const aliases:Record<string,string> = {
  deepslate_tile:'deepslate_tiles', deepslate_brick:'deepslate_bricks',stone_brick:'stone_bricks',
  nether_brick:'nether_bricks',red_nether_brick:'red_nether_bricks',brick:'bricks',mud_brick:'mud_bricks',
  polished_blackstone_brick:'polished_blackstone_bricks', quartz:'smooth_quartz', purpur:'purpur_block',
  copper_block:'cut_copper', exposed_copper:'exposed_cut_copper',oxidized_copper:'oxidized_cut_copper',
  weathered_copper:'weathered_cut_copper', moss_carpet:'moss_block', barrel:'spruce',
  crafting_table:'oak', composter:'spruce', chest:'oak', dark_oak_sign:'dark_oak', bamboo_block:'bamboo',
};
const shape=/_(stairs|slab|wall|planks|fence_gate|fence|trapdoor|door|log|wood|stem|hyphae|button|pressure_plate|shelf|wall_hanging_sign|hanging_sign|wall_sign|sign|sapling)$/;
const paint=/_(wool|concrete_powder|concrete|wall_banner|banner|carpet|bed|glazed_terracotta|terracotta|candle|shulker_box)$/;
const parts=/_(bars|chain|grate|bulb|chest|lantern|torch|wall_torch|lightning_rod)$/;
function known(name:string):number|undefined {
  const own=palette[name]??palette[aliases[name]??''];
  if(own!==undefined||/^(?:stone|quartz)$/.test(name)) return own;
  return dye[name.replace(paint,'')];
}
/** The base colour of generated artwork. Unknown names fall back step by step: the shape, the treatment,
 * then the material itself, so a new variant looks like its family. */
export function pigment(name:string) {
  if(name.startsWith('potted_')) return palette.flower_pot!;
  const key=name.replace(/^waxed_|^mossy_|^cracked_|^stripped_/,'').replace(shape,'');
  if (name.includes('glass')) return glass[name.split('_stained_')[0]!]??(name==='tinted_glass'?0x2c2533:0x68adc2);
  if (name==='lightning_rod'||name==='waxed_lightning_rod') return 0xb67542;
  if (/^heavy_/.test(name)) return palette.iron_block!;
  if (/^light_weighted/.test(name)) return palette.gold_block!;
  const found=known(name)??known(key);
  if(found!==undefined) return found;
  const metal=/^(?:waxed_)?(?:(exposed|weathered|oxidized)_)?(?:chiseled_)?(?:copper|lightning_rod)(?:_|$)/.exec(name);
  if(metal) return palette[metal[1]?metal[1]+'_copper':'copper']!;
  if(/^(?:iron|soul_|redstone_|wall_torch|lever)/.test(name)) return palette[/torch/.test(name)?name.startsWith('soul')?'soul_lantern':'torch':'iron']!;
  const base=key.replace(/^(?:chiseled|polished|smooth|cut)_/,'').replace(parts,'');
  return known(base)??known(base+'s')??known(base+'_block')??known(base.replace(/_(?:bricks?|tiles?|pillar|block|carpet)$/,''))??0x998078;
}
export function hash(x:number,y:number,z=0) {
  let k=Math.imul(x,374761393)^Math.imul(y,668265263)^Math.imul(z,2246822519);
  k=Math.imul(k^(k>>>13),1274126177);
  return ((k^(k>>>16))>>>0)/4294967296;
}
const books = [0x4d8057,0x8a3332,0xc48330,0x34507b,0xac624f,0x517575,0x6d334b];
// A wrapping grid of jittered stone centres gives cobble a rough joint pattern
// that remains distinct from dressed stone even on a half-height riser.
const cobbleRelief=Float32Array.from({length:256},(_,i)=>{
  const x=i%16,y=i>>4;
  let nearest=Infinity,second=Infinity,shade=0;
  for(let dx=-1;dx<=1;dx++)for(let dy=-1;dy<=1;dy++){
    const col=(x>>2)+dx,row=(y>>2)+dy;
    const u=x-4*col-.5-2*hash(col&3,row&3,11);
    const v=y-4*row-.5-2*hash(col&3,row&3,12);
    const d=u*u+v*v;
    if(d<nearest) {
      second=nearest;nearest=d;shade=.98+.21*(hash(col&3,row&3,13)-.5)+.042*(v-u);
    } else second=Math.min(second,d);
  }
  return shade*(second-nearest<2.8?.65:second-nearest<4.5?1.10:1);
});
export type Finish = 'face'|'front'|'top'|'side'|'bottom'|'lit'|'bark'|'end'|'wood'|'board'|'iron'|'flower'|'upper'|'lower'|'foliage'|'vine'|'grass'|'ground'|'glass'|'soil'|'flame'|'door'|'upperDoor'|'hatch';
export function texture(id:string,finish:Finish) {
  const installed=studioTile(id,finish);
  if(installed) return installed;
  const upper=finish==='upperDoor';
  if(upper) finish='door';
  const pixels=new Uint8ClampedArray(tileSize*tileSize*4);
  const base=pigment(id.replace(/^stripped_/,''));
  const lamp=/froglight|sea_lantern|glowstone|redstone_lamp|_bulb$/.test(id);
  const stagger=/brick|tile|cut_copper|purpur|dark_prismarine/.test(id);
  const mottled=/stone|cobble|dirt|gravel|andesite|calcite|deepslate|amethyst|diorite|granite|tuff|mud|sulfur|cinnabar|nylium|netherrack|soul_|mycelium|podzol|obsidian|basalt/.test(id)&&!/^(?:smooth_stone|glowstone|redstone)/.test(id);
  const chunky=/cobble|gravel/.test(id);
  const plant=/peony|rose_bush|lilac|sunflower/.test(id);
  for(let v=0;v<32;v++) for(let u=0;u<32;u++){
    const x=u>>1, y=v>>1, a=hash(x,y), b=hash(x>>1,y>>1,2), c=hash(u,v,8);
    const noise=(a-.5)*.12+(b-.5)*.09+(c-.5)*.036;
    let light=1+noise, col=base, alpha=255;
    if(finish==='bark' || finish==='wood' || finish==='end') {
      const stripped=/stripped/.test(id);
      if (finish==='end') {
        const ring=Math.max(Math.abs(x-7.5),Math.abs(y-7.5));
        light=(ring>6?.55:1.2-.2*(Math.floor(ring)%2))+noise;
      } else if(!stripped && finish==='bark' && /^birch_/.test(id)) {
        col=0xe0dfd3;
        const mark=hash((x+Math.floor(hash(4,y)*3))>>2,y>>1,7);
        if(mark>.85)light*=y%2===0?.19:.52;
      } else {
        light=(stripped?1.1:finish==='bark'?.59:.88)+noise+(hash(x,9)-.5)*(stripped?.14:.32)+(hash(x,y>>2)-.5)*.18;
        if(finish==='bark' && id.startsWith('spruce_'))light*=.86;
        if(x===0||x===15) light*=.8;
      }
    } else if(finish==='board'||finish==='door'||finish==='hatch') {
      const vertical=finish!=='board', h=vertical?x:y, w=vertical?y:x;
      light=.99+noise+(hash(w>>2,h)-.5)*.14+(hash(h>>2,8)-.5)*.10;
      if(h%4===0 || !vertical && w===(h>>2)%2*8) light*=.78;
      if(h%4===1) light+=.075;
      if(finish==='door' && upper && /^(oak|birch|cherry|pale_oak)_/.test(id)) {
        if(x>2&&x<13&&y>2&&y<13) {
          if(x!==7&&x!==8&&y!==7&&y!==8)alpha=0;
          else light*=.82;
        }
      } else if(finish==='door') {
        if(x===2||x===13||y===3||y===11)light*=.62;
        if(x>2&&x<13&&y>3&&y<11)light*=1.09;
      }
      if(vertical && (y===1 || y===13)) {col=0x4e3828;light=x===1||x===14?2.3:1;}
    } else if(finish==='glass') {
      const frame=x===0||x===15||y===0||y===15;
      const line=u===15||u===16||v===15||v===16;
      const glint=(u-v+32)%32;
      const clear=id==='glass'||id==='glass_pane';
      if(frame||(!clear&&line)) { col=clear?0xc7dee2:0x553a30;light=frame?1.06:.73; }
      else {
        col=base;
        light=.78+y*.021+noise*.35+((glint>3&&glint<6)||glint===10?.22:0);
        if(y<2||y>13) light*=.76;
        if(clear)alpha=(glint>3&&glint<6)||glint===10?148:74;
      }
    } else if(finish==='ground'||finish==='soil') {
      if(finish==='ground'&&id==='grass_block')col=0x648434;
      if(finish==='soil' && y<13-Math.round(hash(x,8)*3)) col=0x855132;
      light=1+noise*1.4+(b-.5)*.16;
      if(a>.93) light+=.12;
    } else if(finish==='foliage'||finish==='vine') {
      const petal=/flowering/.test(id) && hash((x+1)>>2,(y+1)>>2,6)>.78 && (x+1)%4<3 && (y+1)%4<3;
      if(petal) col=0xff7bba;
      light=.97+(a-.5)*.39+(b-.5)*.29+(hash((x+1)>>1,y>>2,3)-.5)*.16;
      if(!petal && (finish==='vine' ? y<hash(x>>1,4)*12||b<.28||a<.18 : a<.12 && b<.75)) alpha=0;
    } else if(finish==='flower'||finish==='grass'||finish==='lower'||finish==='upper') {
      alpha=0;
      const stalk=7+Math.round(Math.sin(y*.37));
      if (finish==='grass') {
        if(y<=3+hash(Math.floor(x*.75),5)*12 && a>.11) { col=id.includes('fern')?0x459135:0x72a543; light=.68+.037*y+noise; alpha=255; }
      } else {
        if((x===stalk||x===stalk+1||plant&&x===5)&&y<=11 || y<=9 && Math.abs(x-stalk)<6 && (x+y)%5<=1) {
          col=0x419331;light=.82+.03*y+noise;alpha=255;
        }
        const centers=plant?[[5,7],[11,9],[8,13]]:[[8,11]];
        for(const [px,py] of centers) {
          const r=(x-px!)**2+(y-py!)**2;
          if(r>9 || finish==='lower' && py!>8) continue;
          alpha=255;col=base;light=.85+(y-py!)*.09+noise;
          if(r<=1.5 && /daisy|bluet|sunflower|poppy/.test(id)) col=0xffaa00;
        }
      }
    } else if(finish==='flame') {
      if(Math.abs(x-7.5)>6.8-y*.38 || y>7+hash(x>>1,4)*9) alpha=0;
      col=y>8?0xff6517:y>4?0xffb315:0xffef7f;
    } else if (id==='bookshelf' && finish!=='top') {
      const spine=x>>1;
      col=y%8===0||y%8===7?0x89542b:books[(spine+(y>>3)*4)%books.length]!;
      if(u%4===0) light*=.57;
      if(y%8===2) light*=1.45;
    } else if(id==='crafting_table') {
      if(finish==='top') {
        col=0xae683c;
        if(x===0||y===0||x===15||y===15||((x-2)%4===0||(y-2)%4===0)&&x>=2&&x<=14&&y>=2&&y<=14)light*=.4;
      } else {
        if(x<2||x>13||y>12||y%4===0)light*=.58;
        if(y>5&&y<13&&(x===4||x===10))col=0x6a4031;
        if(y>9&&y<13&&x>=3&&x<=6)col=0x9b9da4;
      }
    } else if(id==='furnace') {
      if(x===0||x===15||y===0||y===15)light*=.65;
      if(finish==='face'&&x>=2&&x<=13&&((y>=2&&y<=6)||(y>=10&&y<=12)))col=0x251f24;
    } else if(finish==='front'&&/^(?:carved_pumpkin|jack_o_lantern)$/.test(id)) {
      const face=y>7&&y<12&&(x>2&&x<6||x>9&&x<13)||y>2&&y<6&&x>2&&x<13&&!(y===5&&x%4===3);
      if(face)col=id==='jack_o_lantern'?0xfff09a:0x3b2208;else light*=x%5===0?.82:1;
    } else if(lamp) {
      const frame=x===0||y===0||x===15||y===15,ring=Math.max(Math.abs(x-7.5),Math.abs(y-7.5));
      light=frame?.72:.95+(7-ring)*.03+noise;
    } else if(/^(?:pumpkin|carved_pumpkin|jack_o_lantern|melon|hay_block|dried_kelp_block)$/.test(id)) {
      light=(x%5===0?.8:1.02)+noise;
      if(id==='hay_block'&&(y===4||y===11))col=0x9b3f26;
    } else if(/_grate$/.test(id)) {
      if((x%4===1||x%4===2)&&(y%4===1||y%4===2))alpha=0;else light=.95+noise+(x%4===0||y%4===0?-.14:0);
    } else if(id==='mangrove_roots') {
      if(b<.42&&a<.8)alpha=0;
    } else if(/_shulker_box$|^shulker_box$|glazed_terracotta$/.test(id)) {
      const ring=Math.max(Math.abs(x-7.5),Math.abs(y-7.5));
      light=(ring>6.6?.78:id.includes('glazed')&&(x+y)%5<2?1.18:1)+noise;
    } else if(/^chiseled_/.test(id)) {
      const ring=Math.floor(Math.max(Math.abs(x-7.5),Math.abs(y-7.5)));
      light=(ring===7||ring===4?.76:ring===5?1.08:1)+noise;
    } else if(finish==='side'&&/_pillar$|^(?:polished_)?basalt$|^bone_block$/.test(id)) {
      light=(x%4===0?.8:x%4===1?1.07:1)+noise;
    } else if (stagger) {
      const small=/deepslate_tile|nether_brick|^brick/.test(id);
      const copper=/copper|purpur|prismarine/.test(id);
      const size=copper?8:small?4:8, offset=copper?0:(Math.floor(y/size)%2)*8;
      const w=copper?8:16;
      const left=(x+offset)%w, bottom=y%size;
      light=1+noise+(hash(Math.floor((x+offset)/w),Math.floor(y/size))-.5)*.13;
      if(left===0 || bottom===0) light*=id==='bricks'?1.18:.7;
      else if(left===1||bottom===size-1) light+=.07;
      if(copper && a<.15) light*=.86;
    } else if(mottled) {
      light=1+noise*1.45+(hash((x+1)>>2,(y+1)>>2,4)-.5)*.16;
      if(chunky)light*=cobbleRelief[x+y*16]!;
    } else if (id==='water') {
      light=.97+noise*.6+(hash(x>>2,y,6)>.85?.18:0);
    } else if (/gold|amethyst|shroomlight|lantern/.test(id)) {
      light=.91+.013*y+noise+(x===0||y===0?-.13:0);
    }
    if(id.startsWith('mossy') && b*.75+a*.25>.59) col=0x638039;
    const index=4*(v*32+u);
    pixels[index]=(col>>16)*light;pixels[index+1]=((col>>8)&255)*light;pixels[index+2]=(col&255)*light;pixels[index+3]=alpha;
  }
  return pixels;
}
