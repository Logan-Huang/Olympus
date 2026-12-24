import { bearings, connects, flip, steps, type Dir } from './blocks.ts';
import { blockInfo, plain } from './catalog.ts';
import type { Model } from './model.ts';

type Props=Record<string,string>;
type Look=(x:number,y:number,z:number)=>string;
type Block={id:string;props:Props;kind:'stairs'|'arms'|'wall'|'gate'|'door'|'bed'|'flower'|undefined};
const tall=/^(?:sunflower|lilac|rose_bush|peony|tall_grass|large_fern|pitcher_plant)$/;

/** Split a state once and note whether the game would still shape it. */
function read(state:string):Block {
  const id=plain(state),props:Props={},at=state.indexOf('[');
  if(at>=0) for(const token of state.slice(at+1,-1).split(',')) {
    const eq=token.indexOf('=');
    if(eq>0) props[token.slice(0,eq)]=token.slice(eq+1);
  }
  const bare=!bearings.some(dir=>props[dir]);
  const kind=id.endsWith('_stairs')?props.shape?undefined:'stairs':
    id.endsWith('_wall')?bare?'wall':undefined:
    /(?:_fence|_pane|_bars)$/.test(id)?bare?'arms':undefined:
    id.endsWith('_fence_gate')?props.in_wall?undefined:'gate':
    id.endsWith('_door')?props.half==='upper'?undefined:'door':
    id.endsWith('_bed')?props.part==='head'?undefined:'bed':
    tall.test(id)&&props.half!=='upper'?'flower':undefined;
  return {id,props,kind};
}
const known=new Map<string,Block>();
function parse(state:string) {
  let block=known.get(state);
  if(!block) {
    // Bounded, because a session may open many foreign schematics.
    if(known.size>=16384) known.clear();
    block=read(state);known.set(state,block);
  }
  return block;
}
const write=(id:string,props:Props)=>id+'['+Object.entries(props).map(([k,v])=>k+'='+v).join(',')+']';
const left=(dir:Dir)=>bearings[(bearings.indexOf(dir)+3)%4]!;
const sideways=(dir:Dir)=>dir==='east'||dir==='west';
const facingOf=({props}:Block)=>(props.facing??'north') as Dir;

/** The game shapes stair corners, wall posts and the arms of fences and panes when a block is placed, so a
 * drawing leaves them out. The preview applies the same rules. States that already name their shape, as every
 * exported schematic does, stay as they are. */
function shaped(state:string,x:number,y:number,z:number,at:Look):string {
  const block=parse(state),{id,props,kind}=block;
  const near=(dir:Dir)=>at(x+steps[dir][0],y,z+steps[dir][1]);
  if(kind==='stairs') {
    const stair=(state:string)=>{
      if(!state.includes('_stairs')) return;
      const other=parse(state);
      return {facing:facingOf(other),half:other.props.half??'bottom'};
    };
    const facing=facingOf(block),half=props.half??'bottom';
    // A step of the same line keeps its straight side.
    const free=(dir:Dir)=>{const o=stair(near(dir));return !o||o.facing!==facing||o.half!==half;};
    const behind=stair(near(facing)),front=stair(near(flip[facing]));
    if(behind?.half===half&&sideways(behind.facing)!==sideways(facing)&&free(flip[behind.facing]))
      return write(id,{facing,half,...props,shape:behind.facing===left(facing)?'outer_left':'outer_right'});
    if(front?.half===half&&sideways(front.facing)!==sideways(facing)&&free(front.facing))
      return write(id,{facing,half,...props,shape:front.facing===left(facing)?'inner_left':'inner_right'});
    return state;
  }
  if(kind==='arms') return write(id,{...props,...Object.fromEntries(bearings.map(dir=>[dir,String(connects(id,dir,near(dir)))]))});
  if(kind==='wall') {
    const links=Object.fromEntries(bearings.map(dir=>[dir,connects(id,dir,near(dir))])) as Record<Dir,boolean>;
    const above=at(x,y+1,z),top=above&&plain(above),wall=top.endsWith('_wall');
    const full=!!top&&(/^(?:cube|column)$/.test(blockInfo(top)?.shape??'')||top.endsWith('_slab')&&!above.includes('type=top'));
    const joined=(dir:Dir)=>wall&&connects(top,dir,at(x+steps[dir][0],y+1,z+steps[dir][1]));
    const height=(dir:Dir)=>!links[dir]?'none':full||joined(dir)?'tall':'low';
    const straight=links.north===links.south&&links.east===links.west&&links.north!==links.east;
    const flush=straight&&(height('north')==='tall'&&height('south')==='tall'||height('east')==='tall'&&height('west')==='tall');
    const post=!straight||!flush&&(full||/torch|lantern|_sign$|_banner$|_plate$|_fence$|_wall$/.test(top));
    return write(id,{...props,...Object.fromEntries(bearings.map(dir=>[dir,height(dir)])),up:String(post)});
  }
  if(kind==='gate') {
    const sides:Dir[]=sideways(facingOf(block))?['north','south']:['east','west'];
    if(sides.some(dir=>{const s=near(dir);return !!s&&plain(s).endsWith('_wall');})) return write(id,{...props,in_wall:'true'});
  }
  return state;
}

/** The second half of a door, bed or tall flower. Plans may list only the first. */
function partner(state:string,x:number,y:number,z:number) {
  const block=parse(state),{id,props,kind}=block;
  if(kind==='door'||kind==='flower') return {x,y:y+1,z,state:write(id,{...props,half:'upper'})};
  if(kind==='bed') {
    const [dx,dz]=steps[facingOf(block)];
    return {x:x+dx,y,z:z+dz,state:write(id,{...props,part:'head'})};
  }
  return;
}

export function settle<T extends {x:number;y:number;z:number;state:string}>(cells:readonly T[],width:number,depth:number):T[] {
  const grid=new Map<number,string>(),inside=(x:number,z:number)=>x>=0&&z>=0&&x<width&&z<depth;
  const key=(x:number,y:number,z:number)=>x+width*(z+depth*y);
  for(const c of cells) grid.set(key(c.x,c.y,c.z),c.state);
  const at:Look=(x,y,z)=>inside(x,z)?grid.get(key(x,y,z))??'':'';
  const result:T[]=[];
  for(const cell of cells) {
    const {x,y,z,state}=cell;
    if(!parse(state).kind){result.push(cell);continue;}
    const next=shaped(state,x,y,z,at);
    result.push(next===state?cell:{...cell,state:next});
    const half=partner(state,x,y,z);
    if(half&&inside(half.x,half.z)&&!at(half.x,half.y,half.z)){grid.set(key(half.x,half.y,half.z),half.state);result.push({...cell,...half});}
  }
  return result;
}

/** The same for a packed grid. Only cells whose state still needs a shape are visited closely. */
export function settleModel(model:Model):Model {
  const {width,height,depth,cells}=model,palette=[...model.palette];
  const open=palette.map(state=>!!parse(state).kind);
  if(!open.some(Boolean)) return model;
  const out=cells.slice(),index=new Map(palette.map((state,i)=>[state,i+1]));
  const put=(state:string)=>{
    let i=index.get(state);
    if(i===undefined){i=palette.push(state);index.set(state,i);}
    return i;
  };
  const at:Look=(x,y,z)=>{
    if(x<0||y<0||z<0||x>=width||y>=height||z>=depth) return '';
    const i=cells[x+width*(z+depth*y)]!;
    return i?palette[i-1]!:'';
  };
  for(let y=0,i=0;y<height;y++)for(let z=0;z<depth;z++)for(let x=0;x<width;x++,i++) {
    const id=cells[i]!;
    if(!id||!open[id-1]) continue;
    const state=palette[id-1]!;
    out[i]=put(shaped(state,x,y,z,at));
    const half=partner(state,x,y,z);
    if(!half||half.x<0||half.z<0||half.x>=width||half.z>=depth||half.y>=height) continue;
    const other=half.x+width*(half.z+depth*half.y);
    if(!cells[other]) out[other]=put(half.state);
  }
  return {...model,palette,cells:out};
}
