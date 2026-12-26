import { MAX_PALETTE, MAX_VOLUME, vanilla } from './schematic.ts';
import { gridPlan } from './grid.ts';
import { limits } from './model.ts';
import type { StudioPlan } from './types.ts';

const invalid = 'This file is not a complete Sponge v3 house schematic.';
const maximum = 20 * 1024 * 1024;
type Tags = Map<string, number | string | Uint8Array | Tags | null>;

// Read the bounded subset produced by Studio. Ignore offsets and metadata other
// than the display name and bounded grading statistics. Never interpret entities, commands or external assets.
function readTags(bytes:Uint8Array) {
  const data=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);
  const decoder=new TextDecoder();
  let at=0, remaining=MAX_PALETTE+128;
  function take(count:number) {
    if (count<0 || at+count>bytes.length) throw Error(invalid);
    const start=at;
    at+=count;
    return start;
  }
  const byte=()=>data.getUint8(take(1));
  const short=()=>data.getUint16(take(2));
  const int=()=>data.getInt32(take(4));
  const array=(size:number)=>{
    const start=take(size);
    return bytes.subarray(start,at);
  };
  const text=()=>decoder.decode(array(short()));
  function compound(depth:number):Tags {
    if (depth>6) throw Error(invalid);
    const fields:Tags=new Map();
    for (let tag=byte();tag!==0;tag=byte()) {
      const key=text();
      if (--remaining<0 || fields.has(key)) throw Error(invalid);
      switch (tag) {
        case 1: fields.set(key,byte()); break;
        case 2: fields.set(key,short()); break;
        case 3: fields.set(key,int()); break;
        case 4: take(8); fields.set(key,null); break; // optional Metadata.Date
        case 7: fields.set(key,array(int())); break;
        case 8: fields.set(key,text()); break;
        case 9:
          byte();
          if (int()!==0) throw Error('Local 3D preview supports Studio files without entities or nonempty NBT lists.');
          fields.set(key,null);
          break;
        case 10: fields.set(key,compound(depth+1)); break;
        case 11: take(int()*4); fields.set(key,null); break;
        default: throw Error(invalid);
      }
    }
    return fields;
  }
  if (byte()!==10) throw Error(invalid);
  const root=text();
  const tags=compound(0);
  const schematic=root==='Schematic'?tags:tags.get('Schematic');
  if (at!==bytes.length || !(schematic instanceof Map) || schematic.get('Version')!==3) throw Error(invalid);
  return schematic;
}

function decode(bytes:Uint8Array, file:string):StudioPlan {
  const tags=readTags(bytes);
  const axis=(name:string,max:number)=>{
    const n=tags.get(name);
    if (typeof n!=='number' || n<1 || n>max) throw Error('3D previews support up to '+limits.side+' × '+limits.side+' blocks and '+limits.height+' blocks in height.');
    return n;
  };
  const width=axis('Width',limits.side),depth=axis('Length',limits.side),height=axis('Height',limits.height);
  const volume=width*depth*height;
  const group=tags.get('Blocks');
  if (volume>MAX_VOLUME || !(group instanceof Map)) throw Error(invalid);
  const entries=group.get('Palette'), data=group.get('Data');
  if (!(entries instanceof Map) || entries.size>MAX_PALETTE || !(data instanceof Uint8Array)) throw Error(invalid);
  // 0 stays free for untouched ground and 1 for cleared cells, as in a drawing.
  const palette=['structure_void','air'],numbers=new Int32Array(MAX_PALETTE).fill(-1);
  for (const [state,id] of entries) {
    if (typeof id!=='number' || id<0 || id>=MAX_PALETTE || numbers[id]!>=0) throw Error(invalid);
    const name=vanilla(state).slice('minecraft:'.length);
    if (name==='structure_void') numbers[id]=0;
    else if (name==='air' || name==='cave_air' || name==='void_air') numbers[id]=1;
    else numbers[id]=palette.push(name)-1;
  }
  const cells=new Uint16Array(volume);
  let at=0,blocks=0;
  // Sponge uses X first, then Z, then Y. Each occupied cell already includes
  // its full state, even the second halves of doors and beds.
  for (let pos=0;pos<volume;pos++) {
    let id=data[at++];
    if (id===undefined) throw Error(invalid);
    if (id>=128) {
      const high=data[at++];
      if (!high || high>31) throw Error(invalid);
      id=(id&127)|(high<<7);
    }
    const cell=numbers[id]??-1;
    if (cell<0) throw Error(invalid);
    cells[pos]=cell;
    // Neither cleared nor untouched cells have any geometry.
    if (cell>1 && ++blocks>limits.blocks) throw Error('This design exceeds the '+limits.blocks.toLocaleString('en')+'-block 3D preview limit.');
  }
  if (at!==data.length || !blocks) throw Error(invalid);
  const metadata=tags.get('Metadata');
  const title=metadata instanceof Map && metadata.get('Name');
  const name=typeof title==='string' && title.trim() && title.length<=128 && !/[\p{Cc}\p{Cf}\uFFFD]/u.test(title)
    ? title : file.replace(/\.schem$/i,'');
  const floor=metadata instanceof Map&&metadata.get('OlympusSiteFloor');
  const cut=metadata instanceof Map&&metadata.get('OlympusSiteCut');
  const fill=metadata instanceof Map&&metadata.get('OlympusSiteFill');
  const site=typeof floor==='number'&&floor>=0&&floor<height&&typeof cut==='number'&&cut>=0&&cut<=volume
    &&typeof fill==='number'&&fill>=0&&fill<=blocks?{earthwork:{floor,cut,fill}}:{};
  return gridPlan(name,{width,depth,height},{palette,cells,blocks},site);
}

export async function readSchematic(file:File):Promise<StudioPlan> {
  if (!/\.schem$/i.test(file.name) || !file.size || file.size>8*1024*1024)
    throw Error('Choose a .schem file up to 8 MiB.');
  const reader=file.stream().pipeThrough(new DecompressionStream('gzip')).getReader();
  const bytes=new Uint8Array(maximum);
  let length=0;
  try {
    for (;;) {
      const {done,value}=await reader.read();
      if (done) break;
      if (length+value.length>maximum) {
        await reader.cancel();
        throw Error('The unpacked schematic exceeds the 20 MiB local preview limit.');
      }
      bytes.set(value,length);
      length+=value.length;
    }
  } catch (error) {
    if (error instanceof TypeError) throw Error('Could not open this compressed schematic. Check that it is a complete .schem file.');
    throw error;
  }
  return decode(bytes.subarray(0,length),file.name);
}
