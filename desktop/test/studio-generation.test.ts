import assert from 'node:assert/strict';
import { test } from 'node:test';
import { generate } from '../src/studio/generate.ts';
import type { StudioBrief, StudioPlan } from '../src/studio/types.ts';

const hall = {theme:'tide', tower:'right', garden:'rose', seed:827, facade:'clock', skyline:'grand'} as const;
const samples:StudioBrief[] = [
  hall,
  {theme:'briar', tower:'left', garden:'lavender', seed:3289, facade:'rose', skyline:'twin'},
  {theme:'hearth', tower:'right', garden:'meadow', seed:7155, facade:'timber', skyline:'country'},
];
const key = (x:number,y:number,z:number) => x + 100*z + 10000*y;
function index(plan:StudioPlan) {
  const map = new Map(plan.blocks.map(b=>[key(b.x,b.y,b.z),b.state]));
  assert.equal(map.size,plan.blocks.length);
  return (x:number,y:number,z:number) => map.get(key(x,y,z)) ?? '';
}

test('controls change the actual structure and seed deterministically',()=>{
  const p=generate(hall);
  assert.deepEqual(generate(hall),p);
  assert.notDeepEqual(generate({...hall,seed:401}).blocks,p.blocks);
  assert.throws(()=>generate({...hall,skyline:'broken'} as unknown as StudioBrief));
  assert.throws(()=>generate({...hall,seed:-1}));
  const twin=generate({...hall,skyline:'twin'});
  const country=generate({...hall,skyline:'country'});
  const flags=(p:StudioPlan)=>p.blocks.filter(b=>b.state.endsWith('_wool')).length;
  assert.ok(flags(p)>0);
  assert.equal(flags(twin),flags(p)*2);
  assert.equal(flags(country),0);
  assert.ok(country.height<p.height);
  assert.equal(index(p)(26,16,9),'black_concrete');
  assert.equal(index(generate({...hall,facade:'rose'}))(26,16,9),'gold_block');
  assert.equal(index(generate({...hall,facade:'timber'}))(26,16,9),'orange_stained_glass');
});

test('reflection swaps every handed state while preserving elevation, spacing and cost',()=>{
  const p=generate(hall);
  const other=generate({...hall,tower:'left'});
  assert.equal(other.blocks.length,p.blocks.length);
  const get=index(other);
  for(const b of p.blocks) {
    const mirrored=b.state.replace(/west|east/g,d=>d==='west'?'east':'west')
      .replace(/hinge=(left|right)/g,(_,d:string)=>'hinge='+(d==='left'?'right':'left'));
    assert.equal(get(p.width-1-b.x,b.y,b.z),mirrored);
  }
});

for (const brief of samples) test(brief.theme+' has connected construction and usable circulation',()=>{
  const p=generate(brief),get=index(p);
  assert.ok(p.blocks.length>15_000);
  const positions=new Set<number>();
  const names=new Set<string>();
  for(const {x,y,z,state} of p.blocks) {
    assert.ok(x>=0&&y>=0&&z>=0&&x<p.width&&y<p.height&&z<p.depth);
    positions.add(key(x,y,z));
    names.add(state.split('[')[0]!);
    if (state.startsWith('ladder')) assert.match(get(x+(state.includes('east')?-1:1),y,z),/_log/);
    if (state.startsWith('lantern')) assert.ok(get(x,y+(state==='lantern'?-1:1),z));
    if (state.includes('_bed[part=foot')) assert.equal(get(x,y,z-1),state.replace('foot','head'));
    if (state==='lily_pad') assert.equal(get(x,y-1,z),'water');
  }
  const pending=[0];
  positions.delete(0);
  for(const from of pending) for(const step of [1,-1,100,-100,10000,-10000])
    if(positions.delete(from+step)) pending.push(from+step);
  assert.equal(positions.size,0);
  for(const feature of ['barrel','bookshelf','cartography_table','crafting_table','furnace','water','lantern'])
    assert.ok(names.has(feature),feature);
  const front=brief.theme==='briar'?12:11;
  for(let x=25;x<=27;x++) for(let z=front-3;z<=21;z++) {
    assert.ok(get(x,3,z));
    for(const y of [4,5]) {
      const block=get(x,y,z);
      if(z===front) assert.ok(block.includes('door[facing=south,half='+(y===4?'lower':'upper')));
      else assert.match(block,/^(?:.*_carpet)?$/);
    }
  }
  for(let i=0;i<6;i++) {
    const x=brief.tower==='left'?22+i:30-i;
    assert.match(get(x,4+i,29),/spruce_stairs/);
    for(const h of [1,2]) assert.equal(get(x,4+i+h,29),'');
  }
  for(let z=18;z<=30;z++) for(let x=12;x<=40;x++) {
    let covered=false;
    for(let y=12;y<p.height;y++) if(/planks|log|stone|tile|brick|stairs|copper|purpur|terracotta|prismarine|sandstone|slab|shroomlight/.test(get(x,y,z))) {
      covered=true;
      break;
    }
    assert.ok(covered,'open to sky at '+x+','+z);
  }
});
