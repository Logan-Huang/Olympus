import { terrainView } from '../src/studio/landscape.ts';
import assert from 'node:assert/strict';
import {test} from 'node:test';
import {landscape,plotOrigin,siteTiles} from '../src/studio/landscape.ts';
import type {StudioPlan} from '../src/studio/types.ts';
import {mesh} from '../src/studio/mesh.ts';

const plan:StudioPlan={name:'Workshop',width:26,depth:13,height:2,
  blocks:[{x:0,y:0,z:0,state:'spruce_planks',role:'foundation'},{x:1,y:1,z:0,state:'glass_pane',role:'wall'}]};
function tile(x:number,z:number,values:number[]){
  const pixels=Buffer.alloc(512);
  values.forEach((v,i)=>pixels.writeUInt16BE(v,i*2));
  return {x,z,pixels:pixels.toString('base64').slice(0,-1)};
}
const origin={x:-16,y:71,z:-16};
const surface={colors:[],tiles:[tile(-1,-1,[(8<<9)+65+73,(8<<9)+65+70,(5<<9)+65+62,0,(12<<9)+65+62])]};

test('mapped previews use the NW floor, even centre and negative chunks without duplicating paid cells',()=>{
  assert.deepEqual(plotOrigin(plan,[498,71,657]),{x:486,y:71,z:651});
  const before=structuredClone(plan);
  const site=landscape(plan,siteTiles(surface,origin,plan))!;
  assert.equal(site.covered,4);
  assert.equal(site.area,338);
  assert.ok(!site.blocks.some(b=>b.x===0||b.x===3));
  assert.deepEqual(site.blocks.slice(0,3),[{x:1,y:1,z:0,state:'snow_block'},
    {x:2,y:-7,z:0,state:'ice'},{x:4,y:-7,z:0,state:'water'}]);
  const view={...plan,height:4,blocks:plan.blocks.map(b=>({...b,y:b.y+2}))};
  assert.ok(mesh(terrainView(plan,site.blocks)!.model,2).quads>mesh(view).quads);
  assert.deepEqual(plan,before);
});
test('only a shallow, observed dry bank rises to meet the paid floor',()=>{
  const materials=[8,2,1,5,12,0,8,8];
  const tiles=[tile(-1,-1,materials.map((m,i)=>m?(m<<9)+65+(i===6?65:68):0))];
  const floor={...plan,blocks:materials.slice(0,7).map((_,x)=>({...plan.blocks[0]!,x}))};
  const bank=landscape(floor,siteTiles({colors:[],tiles},origin,plan))!;
  assert.deepEqual(bank.blocks.filter(b=>b.y===1).map(b=>[b.x,b.state]),
    [[0,'snow_block'],[1,'sand'],[2,'dirt']]);
  // The existing cliff can have side faces below the mapped top.
  assert.equal(Math.max(...bank.blocks.filter(b=>b.x===7).map(b=>b.y)),-1);
  assert.equal(floor.blocks.length,7);
});
test('feather the open edge of a floor by one step with local materials, preserving the shore',()=>{
  const tiles=[tile(-1,-1,[8,8,1,2,5,12,8,8].map(m=>(m<<9)+65+69))];
  const blocks=[0,2,6].map(x=>({...plan.blocks[0]!,x}));
  const view=landscape({...plan,width:7,blocks},siteTiles({colors:[],tiles},origin,plan))!;
  const top=(x:number)=>view.blocks.find(b=>b.x===x);
  assert.deepEqual([1,3,4,5,7].map(x=>[top(x)?.state,top(x)?.y]),
    [['snow_block',1],['sand',1],['ice',0],['water',0],['snow_block',0]]);
});
test('unknown sites fall back to house alone and distant updates do not reset the model',()=>{
  const patch=siteTiles(surface,origin,plan);
  assert.equal(siteTiles({...surface,tiles:[...surface.tiles,tile(21,9,[1])]},origin,plan),patch);
  assert.equal(siteTiles(undefined,origin,plan),undefined);
  assert.equal(siteTiles(surface,undefined,plan),undefined);
  assert.equal(landscape(plan,siteTiles(surface,{...origin,x:0},plan)),undefined);
  assert.equal(landscape(plan,siteTiles(surface,{...origin,z:0},plan)),undefined);
});

test('older plant pixels do not become one- and two-block dirt pillars beside the house',()=>{
  const values=[(1<<9)+65+69,(7<<9)+65+70,(1<<9)+65+69,(7<<9)+65+71,(1<<9)+65+69,(1<<9)+65+71];
  const view={...plan,blocks:[]};
  const preview=landscape(view,siteTiles({colors:[],tiles:[tile(-1,-1,values)]},origin,view))!;
  assert.equal(preview.drop,0);
  assert.deepEqual(preview.blocks.slice(0,6).map(p=>p.y),[0,0,0,0,0,2]);
});

test('steep ground under the paid floor stays at the mapped height and reports its drop',()=>{
  const patch=(color:number,y:number)=>siteTiles({colors:[],tiles:[tile(-1,-1,[(color<<9)+65+y])]},origin,plan);
  const hill=landscape(plan,patch(1,63))!;
  assert.equal(hill.drop,7);
  assert.equal(hill.blocks[0]?.y,-6);
  assert.equal(landscape(plan,patch(7,71))?.blocks[0]?.y,1);
  assert.equal(landscape(plan,patch(12,62))?.drop,0);
});
