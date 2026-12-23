// Pure data shared with the Studio renderer. No provider, game or filesystem access.
export type Drawing = {type:'drawing'; width:number; depth:number; strokes:string[]};
export function drawingDraft(instruction:string) {
  const match=/^Studio draft Custom ([1-9]\d?)x([1-9]\d?) · (.+) · Drawing$/u.exec(instruction);
  if (!match || instruction.length>512) return;
  const width=Number(match[1]),depth=Number(match[2]);
  if (width>=7&&width<=64&&depth>=7&&depth<=64) return {width,depth};
  return undefined;
}
export const strokePattern = /^[a-z][a-z_]{0,31}(?: (?:0|[1-9]\d?)){6}$/;
export const buildingBlock = /^(?:air|sandstone|red_sandstone|cobblestone|cobbled_deepslate|stone|stone_bricks|glass|bricks|dirt|crafting_table|bookshelf|chest|furnace|obsidian|enchanting_table|(?:oak|birch|spruce|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|poplar)_(?:log|planks))$/;

export function houseCells(d:Drawing, allowed?:readonly string[]) {
  const {width:w,depth:l,strokes}=d;
  const auto=!!allowed;
  if (d.type!=='drawing' || ![w,l].every(n=>Number.isInteger(n)&&n>=5&&n<=(auto?11:64))
    || !Array.isArray(strokes)||strokes.length<4||strokes.length>96) throw Error('Invalid drawing size');
  const plane=w*l;
  const grid=new Map<number,string>();
  let work=0;
  for (const stroke of strokes) {
    if (typeof stroke!=='string'||!strokePattern.test(stroke)) throw Error('Invalid block coordinates');
    const [item,...numbers]=stroke.split(' ');
    if (!item||!buildingBlock.test(item)||allowed&&item!=='air'&&!allowed.includes(item)) throw Error('Unavailable material');
    const [x,y,z,u,v,t]=numbers.map(Number) as [number,number,number,number,number,number];
    work+=(u-x+1)*(v-y+1)*(t-z+1);
    if (x>u||y>v||z>t||u>=w||t>=l||v>=(auto?9:32)||work>(auto?6000:262144)) throw Error('Outside the plot');
    for (let j=y;j<=v;j++) for(let k=z;k<=t;k++) for(let i=x;i<=u;i++) {
      const cell=j*plane+k*w+i;
      if(item==='air') grid.delete(cell); else grid.set(cell,item);
    }
  }
  if (!grid.size||grid.size>(auto?384:32768)) throw Error('Outside the construction budget');
  // Every mass must have a chain of clickable neighbours to ground.
  const supported=new Set([...grid.keys()].filter(i=>i<plane));
  const adjacent=(i:number)=>[i%w?i-1:-1,i%w<w-1?i+1:-1,i%plane>=w?i-w:-1,i%plane<plane-w?i+w:-1];
  for (const i of supported) for (const next of [...adjacent(i),i-plane,i+plane])
    if (grid.has(next)) supported.add(next);
  if (supported.size!==grid.size) throw Error('Floating blocks');
  const walkable=(i:number)=>!grid.has(i+plane)&&!grid.has(i+2*plane);
  const entrance=new Set<number>();
  for(let i=0;i<plane;i++) if(adjacent(i).includes(-1)&&walkable(i)) entrance.add(i);
  let covered=0;
  for(const i of entrance) {
    for (const next of adjacent(i)) if(next>=0&&walkable(next)) entrance.add(next);
    if(grid.has(i)&&!adjacent(i).includes(-1)) for(let y=3;y<(auto?9:32);y++)
      if(grid.has(i+y*plane)){ covered++; break; }
  }
  if (covered<4) throw Error('No accessible covered interior');
  return [...grid].map(([i,item])=>({x:i%w,y:Math.floor(i/plane),z:Math.floor(i/w)%l,item}));
}
