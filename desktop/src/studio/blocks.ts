import type { StudioBlock, StudioBrief, StudioPlan } from './types.ts';
import { blockInfo } from './catalog.ts';

export type Role = StudioBlock['role'];
export type Dir = 'north'|'south'|'west'|'east';
export const bearings = ['north','east','south','west'] as const;
export const steps = {north:[0,-1], east:[1,0], south:[0,1], west:[-1,0]} as const;
export const flip = {north:'south',south:'north',west:'east',east:'west'} as const;
const sets = {
  tide: {name:'Verdigris Hall', tile:['dark_prismarine','warped_planks','oxidized_cut_copper','weathered_cut_copper'],
    stair:'dark_prismarine', edge:'deepslate_tiles', trim:'deepslate_tile', flag:'cyan', leaf:'oak'},
  hearth: {name:'Foxglove Keep', tile:['red_nether_bricks','mud_bricks','bricks','orange_terracotta'],
    stair:'brick', edge:'dark_oak_planks', trim:'dark_oak', flag:'red', leaf:'spruce'},
  briar: {name:'Wisteria Court', tile:['crimson_planks','purple_terracotta','magenta_terracotta','purpur_block'],
    stair:'purpur', edge:'polished_blackstone_bricks', trim:'polished_blackstone_brick', flag:'purple', leaf:'cherry'},
} as const;
const boxKey = (x:number,y:number,z:number) => x + 64*z + 4096*y;
export const stairs = (material:string, dir:Dir, top=false) => material+'_stairs[facing='+dir+',half='+(top?'top':'bottom')+']';
export const shutter = (material:string, dir:Dir) => material+'_trapdoor[facing='+dir+',open=true,half=bottom]';
export const log = (wood:string,axis:'x'|'y'|'z'='y') => wood+'_log[axis='+axis+']';
export const leaves = (wood:string) => wood+'_leaves[persistent=true]';
export const id = (state:string) => state.replace(/^minecraft:/,'').split('[')[0]!;
const boundary = (x:number,y:number,z:number)=> x>=0&&x<53&&z>=0&&z<43&&y>=0&&y<56;
const chain = (s:string)=> /(?:_fence|_pane|_wall|_bars)$/.test(s);
/** The game never joins an arm to these although they look solid. */
const loose = /^(?:carved_pumpkin|jack_o_lantern|melon|pumpkin|.*shulker_box|.*_leaves)$/;
const plants = /^(?:allium|azure_bluet|blue_orchid|lily_of_the_valley|dandelion|pink_petals|wildflowers|short_grass|flower_pot)$/;
const isSolid = (s:string)=> {
  const shape=blockInfo(s)?.shape;
  if(shape) return s==='composter'||/^(?:cube|column)$/.test(shape)&&!loose.test(s);
  return sturdy(s);
};
const sturdy = (s:string)=> !!s && !loose.test(s) && !plants.test(s) && !/(?:lantern|chain|torch|ladder|lightning_rod|campfire|_door|_trapdoor|_leaves|flower|daisy|tulip|lilac|tall_grass|fern|poppy|rose_bush|peony|water|vine|carpet|rail|_sapling|azalea|potted_.*|_bed|chest)$/.test(s);

/** Rails and panes attach to the full side of a stair, never to a half slab.
 * Keep the preview and the exported block state on the same rules. */
export function connects(name:string, dir:Dir, state:string) {
  const other=id(state);
  if (other.endsWith('_stairs')) return state.includes('facing='+flip[dir]) && !state.includes('shape=outer');
  if (other.endsWith('_slab')) return state.includes('type=double');
  if (other.endsWith('_fence_gate')) return !/(_pane|_bars)$/.test(name)
    && (dir==='east'||dir==='west')===/facing=(north|south)/.test(state);
  if (!chain(other)) return isSolid(other);
  if (name.endsWith('_wall')) return /(?:_wall|_pane|_bars)$/.test(other);
  if (name.endsWith('_fence')) return other.endsWith('_fence')
    && (name==='nether_brick_fence')===(other==='nether_brick_fence');
  return /(?:_pane|_bars|_wall)$/.test(other);
}

export class Kit {
  readonly brief: StudioBrief;
  readonly style: typeof sets[keyof typeof sets];
  readonly cells = new Map<number,StudioBlock>();
  constructor(brief: StudioBrief) { this.brief = brief; this.style = sets[brief.theme]; }

  // Stable coordinate noise keeps edits to one bay from reshuffling every other material.
  noise = (x:number,y:number,z:number) => {
    let n = Math.imul(x+117,0x2c1b3c6d) ^ Math.imul(y+793,0x297a2d39) ^ Math.imul(z+11,0x9e3779b9) ^ this.brief.seed;
    n = Math.imul(n ^ (n>>>16),0x7feb352d);
    n = Math.imul(n ^ (n>>>15),0x846ca68b);
    return ((n ^ (n>>>16))>>>0)/4294967296;
  };
  pick = (a:readonly string[],x:number,y:number,z:number) => a[Math.floor(this.noise(x,y,z)*a.length)]!;
  get = (x:number,y:number,z:number) => boundary(x,y,z) ? this.cells.get(boxKey(x,y,z))?.state ?? '' : '';
  set = (x:number,y:number,z:number,state:string,role:Role='detail') => {
    if (!boundary(x,y,z)) throw new RangeError('Block outside design '+[x,y,z]);
    const key = boxKey(x,y,z);
    if (state) this.cells.set(key,{x,y,z,state,role}); else this.cells.delete(key);
  };
  line = (x:number,y:number,z:number,X:number,Y:number,Z:number,state:string,role:Role='detail')=>{
    for (let i=Math.min(x,X);i<=Math.max(x,X);i++) for (let k=Math.min(z,Z);k<=Math.max(z,Z);k++)
      for (let j=Math.min(y,Y);j<=Math.max(y,Y);j++) this.set(i,j,k,state,role);
  };
  stone = (x:number,y:number,z:number) => {
    const t = this.noise(x,y,z) + .16*Math.min(4,y-1) + .14*Math.sin((x-z)*.5);
    return t<.1 ? 'mossy_cobblestone' : t<.36 ? 'cobblestone' : t<.5 ? 'mossy_stone_bricks'
      : t<.69 ? 'andesite' : t<1.35 ? 'stone_bricks' : t<1.49 ? 'cracked_stone_bricks' : 'stone';
  };
  plaster = (x:number,y:number,z:number) => {
    const t = this.noise(x,y,z)+.12*Math.cos(z+x*.4);
    return t<.06?'white_terracotta':t<.21?'sandstone':t<.38?'cut_sandstone':'smooth_sandstone';
  };
  tile = (x:number,y:number,z:number,slope:number) => {
    const t = Math.min(.999,Math.max(0,.61*slope + .38*this.noise(x,y,z)+.08*Math.sin(x*.6+z*.5)));
    return this.style.tile[Math.floor(t*4)]!;
  };
  flower = (x:number,y:number,z:number) => this.pick(
    this.brief.garden==='rose'? ['poppy','red_tulip','pink_tulip','oxeye_daisy']:
    this.brief.garden==='lavender'? ['allium','cornflower','azure_bluet','blue_orchid']:
    ['dandelion','orange_tulip','oxeye_daisy','cornflower'],x,y,z);

  /** Trim decorations whose supports were lost when a later wing joined the hall. */
  private settle() {
    for(const [key,{x,y,z,state}] of this.cells) {
      const below=this.get(x,y-1,z);
      if(/^(poppy|.*_tulip|oxeye_daisy|dandelion|allium|cornflower|azure_bluet|blue_orchid)$/.test(state)
         && !['grass_block','moss_block','podzol'].includes(below)) this.cells.delete(key);
      if(state==='dirt_path' && this.get(x,y+1,z)) this.set(x,y,z,'dirt','site');
      if(state==='lily_pad' && below!=='water') this.cells.delete(key);
      if(state==='lantern' && !below) this.cells.delete(key);
      if(state==='lantern[hanging=true]' && !this.get(x,y+1,z)) this.cells.delete(key);
      if(state==='vine[south=true]' && !/(?:bricks|stone|_planks|_log|_leaves|andesite|_copper|_terracotta|_tiles|_block)(?:$|\[)/.test(this.get(x,y,z+1))) this.cells.delete(key);
    }
    // Pier foundations can leave the origin empty. Trim isolated twigs at noisy canopy edges.
    const queue=[this.cells.has(0) ? 0 : this.cells.keys().next().value ?? 0];
    const visited=new Uint8Array(56*4096);
    visited[queue[0]!]=1;
    for(let i=0;i<queue.length;i++){
      const cell=queue[i]!;
      for(const delta of [1,-1,64,-64,4096,-4096]) {
        const n=cell+delta;
        if(visited[n] || !this.cells.has(n)) continue;
        visited[n]=1;
        queue.push(n);
      }
    }
    for(const [key,block] of this.cells) if(!visited[key]) {
      if(block.role!=='site') throw new Error('Disconnected '+block.state+' at '+key);
      this.cells.delete(key);
    }
  }

  finish(width=53,depth=43,name:string=this.style.name):StudioPlan {
    this.settle();
    const blocks:StudioBlock[]=[];
    let height=0;
    for (const cell of this.cells.values()) {
      const {x,y,z,role}=cell;
      let state=cell.state;
      const name=id(state);
      if (chain(name)) {
        const wall=name.endsWith('_wall');
        const links=bearings.map(dir=>{
          const [dx,dz]=steps[dir];
          const linked=connects(name,dir,this.get(x+dx,y,z+dz));
          return dir+'='+(wall?(linked?'low':'none'):String(linked));
        });
        state=name+'['+links.join(',')+']';
      }
      const left=this.brief.tower==='left';
      if(left) state=state.replace(/east|west/g,d=>d==='east'?'west':'east')
        .replace(/hinge=(right|left)/g,(_,h:string)=>'hinge='+(h==='right'?'left':'right'));
      height=Math.max(height,y+1);
      blocks.push({x:left?width-1-x:x,y,z,role,state});
    }
    return {width,depth,height,name,blocks};
  }
}
