// Offline contract check. Re-express the occupied cells of a local Studio file
// as a synthetic Astra completion and compare every returned block in Sponge order.
import assert from 'node:assert/strict';
import { readFileSync, statSync } from 'node:fs';
import { readSchematic } from '../../../desktop/src/studio/readSchematic.ts';
import { readDesign } from '../../../desktop/src/studio/drawing.ts';
import { studioDraft } from '../../build/src/desktop-plan.js';
import { consoleId } from '../../build/src/launcher.js';
import { ChatPlan } from '../../build/src/plan-provider.js';
import { slots } from '../../build/src/profiles.js';

const path=process.argv[2];
assert.ok(path?.endsWith('.schem')&&statSync(path).size<=8*1024*1024,'Supply a local Studio .schem file up to 8 MiB');
const original=await readSchematic(new File([readFileSync(path)],'Test.schem'));
const {width,depth,height,blocks,name}=original;
const area=width*depth;
const cells=new Map(blocks.map(b=>[b.x+b.z*width+b.y*area,b.state]));
const groups=new Map();
for(const [start,state] of cells) {
  const xyz=[start%width,Math.floor(start/area),Math.floor(start/width)%depth];
  const size=[0,0,0],keys=[start];
  // Greedily pack identical neighbours in X, then Z, then Y.
  for(const axis of [0,2,1]) {
    const slice=keys.slice(),stride=[1,area,width][axis];
    while(xyz[axis]+size[axis]+1<[width,height,depth][axis]) {
      const next=slice.map(k=>k+stride*(size[axis]+1));
      if(!next.every(k=>cells.get(k)===state)) break;
      size[axis]++;
      keys.push(...next);
    }
  }
  for(const key of keys) cells.delete(key);
  const group=[state,...size].join(' ');
  if(!groups.has(group)) groups.set(group,[]);
  groups.get(group).push(xyz);
}

const records=[],weight=new Map();
for(const [group,points] of groups) {
  const [state,...extent]=group.split(' '),size=extent.map(Number);
  for(let i=0;i<points.length;i+=64) {
    const positions=points.slice(i,i+64);
    const origin=positions.length===1?positions[0]:[0,0,0];
    if(positions.length>1) records.push(['@',...positions.flat()]);
    records.push([state,...origin,...(size.some(Boolean)?origin.map((v,j)=>v+size[j]):[])]);
    if(positions.length>1) records.push(['@',0,0,0]);
    weight.set(state,(weight.get(state)??0)+state.length);
  }
}
const palette=new Map([...weight].sort((a,b)=>b[1]-a[1]).slice(0,26).map(([id],i)=>[id,String.fromCharCode(65+i)]));
const text=['SCHEM '+width+' '+depth+' '+name,...[...palette].map(([id,key])=>key+'='+id),
  ...records.map(([id,...coords])=>[palette.get(id)??id,...coords].join(' ')),'END'].join('\n');

const model='gpt-6.3-astra';
const grant=new ChatPlan(consoleId,new Map(slots.map(s=>[s,model])),1,async()=>'fixture',undefined,true);
globalThis.fetch=async(_,options)=>{
  const body=JSON.parse(options.body);
  assert.equal(body.reasoning.effort,'xhigh');
  assert.equal(body.model,model);
  const output=[{type:'message',role:'assistant',content:[{type:'output_text',text}]}];
  return new Response('data: '+JSON.stringify({type:'response.completed',response:{status:'completed',output}})+'\n\n',
    {headers:{'content-type':'text/event-stream'}});
};
const receipt=await studioDraft(grant,'Studio draft Custom '+width+'x'+depth+' · File round trip · Drawing');
const result=await readDesign(receipt,{width,depth});
assert.equal(result.name,name);
assert.equal(result.height,height);
assert.equal(result.blocks.length,blocks.length);
for(const [i,{x,y,z,state}] of result.blocks.entries()) {
  const source=blocks[i];
  assert.ok(source.x===x&&source.y===y&&source.z===z&&state==='minecraft:'+source.state,'Changed cell '+i);
}
console.log('Offline .schem verified',width,depth,height,blocks.length,'occupied,',weight.size,'states');
