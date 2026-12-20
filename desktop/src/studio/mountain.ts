import { Kit, bearings, leaves, log, stairs, type Dir } from './blocks.ts';
import type { Grade } from './grade.ts';
import type { StudioBrief, StudioPlan } from './types.ts';

export const chaletSize={width:19,depth:19,height:14};

export function sampleSlope():Grade {
  const surface=Int16Array.from({length:361},(_,i)=>{
    const x=i%19,z=Math.floor(i/19);
    if(z===18&&Math.abs(x-9)<=1) return 78;
    return 70+Math.max(0,Math.floor(z*.47+Math.sin(x*.4+z*.2)*.65+Math.abs(x-9)*.06));
  });
  return {x:0,z:0,width:19,depth:19,low:Math.min(...surface),high:Math.max(...surface),
    observed:0,known:new Uint8Array(361),surface};
}

function rotate(x:number,z:number,n:number):[number,number] {
  for(let i=0;i<n;i++) [x,z]=[18-z,x];
  return [x,z];
}
function index(x:number,z:number,n:number) {
  const [a,b]=rotate(x,z,n);
  return a+b*19;
}
function facing(state:string,n:number) {
  const turned=state.replace(/\b(north|east|south|west)\b/g,d=>bearings[(bearings.indexOf(d as Dir)+n)%4]!);
  return n%2?turned.replace(/axis=([xz])/g,(_,axis:string)=>axis==='x'?'axis=z':'axis=x'):turned;
}

// Walk from the door toward the trail. Look ahead so a later bump never forces a jump.
function trail(g:Grade,n:number) {
  const levels:number[]=[];
  let level=g.high;
  for(let z=15;z<=18;z++) {
    level--;
    for(let row=z;row<=18;row++) for(let x=8;x<=10;x++)
      level=Math.max(level,g.surface[index(x,row,n)]!);
    levels.push(level-g.low);
  }
  return levels;
}

/** Front balcony overlooks the valley. Only the back trail needs a walkable landing. */
export function slopeDirection(g:Grade) {
  if(g.width!==19||g.depth!==19||g.high-g.low<2||g.high-g.low>12||g.high+chaletSize.height>319)
    throw Error('Choose a hillside rising 2–12 blocks with room above the roof.');
  let best=-1,score=0;
  for(let n=0;n<4;n++) {
    const band=(start:number)=>{
      let sum=0,count=0;
      for(let z=start;z<start+5;z++) for(let x=2;x<=16;x++) {
        const i=index(x,z,n);
        if(!g.observed||g.known[i]) { sum+=g.surface[i]!; count++; }
      }
      return count>=4?sum/count:NaN;
    };
    const rise=band(14)-band(0);
    const exit=g.surface[index(9,18,n)]!;
    if(rise>=1 && rise>score && g.high-exit<=3 && trail(g,n)[3]===exit-g.low) { best=n;score=rise; }
  }
  if(best<0) throw Error('Find a clearer slope with ground sightings on both sides and a high trail entrance.');
  return best;
}

export function chalet(brief:StudioBrief,g:Grade):StudioPlan {
  const turn=slopeDirection(g);
  const ground=(x:number,z:number)=>g.surface[index(x,z,turn)]!-g.low;
  const floor=g.high-g.low;
  const k=new Kit({...brief,tower:'right'});
  const {set,line,stone,plaster,style}=k;
  const post=log('spruce'), beam=log('dark_oak','x'), rail='spruce_fence';
  const pier=(x:number,z:number,level:number)=>{
    const y0=ground(x,z);
    for(let y=y0;y<level;y++)
      set(x,y,z,y-y0<2?stone(x,y,z):post,'foundation');
  };
  // An open frame leaves the hillside and the space below the house intact.
  for(let x=3;x<=15;x++) for(let z=3;z<=14;z++) {
    const joist=[3,5,10,14].includes(z);
    set(x,floor,z,joist?beam:'spruce_planks','foundation');
    if(joist&&[3,7,11,15].includes(x)) pier(x,z,floor);
    if(joist&&ground(x,z)<floor-1&&[4,6,8,10,12,14].includes(x))
      set(x,floor-1,z,stairs('spruce',x===4||x===8||x===12?'west':'east',true),'foundation');
  }
  // A lower viewing terrace steps down independently of the full-height hall.
  let terrace=floor-2;
  for(let x=5;x<=13;x++) for(let z=0;z<=2;z++) terrace=Math.max(terrace,ground(x,z));
  for(let x=5;x<=13;x++) for(let z=0;z<=2;z++) {
    const level=Math.max(terrace,floor-3+z);
    if(z===0||z===2) {
      if(x===5||x===9||x===13) pier(x,z,level);
    }
    set(x,level,z,z===0?beam:'spruce_planks','foundation');
    if(z>0&&level===floor-3+z) {
      if(level>ground(x,z)) set(x,level-1,z,beam,'foundation');
      set(x,level,z,stairs('spruce','south'),'foundation');
    }
    if(z===0||x===5||x===13) set(x,level+1,z,rail);
  }
  for(const x of [5,13]) { set(x,terrace+1,0,post);set(x,terrace+2,0,'lantern'); }
  for(const x of [3,4,14,15]) set(x,floor+1,3,rail);
  for(const x of [3,15]) set(x,floor+1,4,rail);
  // Keep the trail above every measured column with at most one step per row.
  const approach=trail(g,turn);
  let previous=floor;
  for(let z=15;z<=18;z++) {
    const level=approach[z-15]!;
    for(let x=8;x<=10;x++) {
      pier(x,z,level);
      set(x,level,z,level<previous?stairs('stone_brick','north'):'stone_bricks','foundation');
      // Solid side curbs bridge diagonal steps even when both rest directly on rock.
      if(x!==9) set(x,level+1,z,'stone_bricks','foundation');
    }
    previous=level;
  }
  // Exposed trusses frame a two-storey window facing the drop.
  for(const z of [5,14]) for(let x=3;x<=15;x++) {
    const d=Math.abs(x-9);
    for(let y=1;y<=11-d;y++) {
      const wood=[3,6,12,15].includes(x)||x===9&&y>4;
      const glass=z===5 ? d<=4&&y<10-d || d===5&&y>=2&&y<=3 : d===4&&y>=2&&y<=3;
      set(x,floor+y,z,wood?post:y===4||y===8?beam:glass?'glass':plaster(x,y,z),'wall');
    }
    if(x===9) for(const half of ['upper','lower'])
      set(x,floor+(half==='lower'?1:2),z,'spruce_door[half='+half+',facing='+(z===5?'north':'south')+']','wall');
  }
  for(const x of [3,15]) for(let z=6;z<=13;z++) for(let y=1;y<=5;y++) {
    set(x,floor+y,z,z===10?post:y===4?log('dark_oak','z'):y>1&&y<4&&[7,8,11,12].includes(z)?
      'glass_pane':plaster(x,y,z),'wall');
  }
  for(const x of [3,6,12,15]) {
    line(x,floor+1,3,x,floor+4,3,post,'wall');
    line(x,floor+4,3,x,floor+4,5,log('spruce','z'),'wall');
  }
  line(3,floor+4,3,15,floor+4,3,beam,'wall');
  for(const x of [5,13]) set(x,floor+3,3,'lantern[hanging=true]');
  for(const x of [4,5,13,14]) {
    set(x,floor+1,4,'moss_block');
    set(x,floor+2,4,k.flower(x,floor+2,4));
    set(x,floor+1,3,leaves(style.leaf));
  }
  for(let x=1;x<=17;x++) {
    const y=floor+12-Math.abs(x-9);
    for(let z=3;z<=16;z++) {
      const edge=z<=4||z>=15;
      set(x,y-1,z,edge?log('dark_oak','z'):k.tile(x,y,z,(x-1)/16),'roof');
      set(x,y,z,x===9?style.edge:stairs(edge?style.trim:style.stair,x<9?'east':'west'),'roof');
      if(x===9) set(x,y+1,z,style.trim+'_slab','roof');
    }
  }
  // Hearth, reading nook, workbench and a loft beam with suspended lights.
  line(4,floor+5,10,14,floor+5,10,beam,'wall');
  for(const x of [7,11]) set(x,floor+4,10,'lantern[hanging=true]');
  line(4,floor+1,8,4,floor+2,10,'bookshelf','interior');
  line(6,floor+1,8,6,floor+1,11,stairs('spruce','west'),'interior');
  line(8,floor+1,7,10,floor+1,12,style.flag+'_carpet','interior');
  set(4,floor+1,12,'crafting_table','interior');
  for(let y=1;y<=11;y++) for(const z of [10,11]) set(13,floor+y,z,stone(13,y,z),'wall');
  set(13,floor+1,10,'furnace[facing=west]','interior');
  line(13,floor+12,10,13,floor+12,11,'stone_brick_slab','roof');
  const plan=k.finish(19,19,'Hightrail Chalet');
  return {...plan,blocks:plan.blocks.map(b=>{
    const [x,z]=rotate(b.x,b.z,turn);
    return {...b,x,z,state:facing(b.state,turn)};
  })};
}

/** Visual context only. Never include illustrative ground in the BOM or export. */
export function hillside(plan:StudioPlan,g:Grade):StudioPlan {
  const blocks=plan.blocks.map(b=>({...b,y:b.y+2}));
  for(let x=0;x<19;x++) for(let z=0;z<19;z++) {
    const top=g.surface[x+z*19]!-g.low+1;
    for(let y=0;y<=top;y++) blocks.push({x,y,z,role:'site',state:y===top?'grass_block':y===top-1?'dirt':'stone'});
  }
  return {...plan,height:plan.height+2,blocks};
}
