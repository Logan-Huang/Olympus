import assert from 'node:assert/strict';
import {test} from 'node:test';
import {gunzipSync} from 'node:zlib';
import {initialBook} from '../src/studio/brief.ts';
import {designRequest,terrainFit} from '../src/studio/architect.ts';
import {localPlotDesign,requestedFeatures} from '../src/studio/plotBrief.ts';
import {conceptHouse} from '../src/studio/designer.ts';
import {schematicBytes} from '../src/studio/schematic.ts';

const size={width:32,depth:32};
const center={x:'4000',z:'-8000'};
const tile=(x:number,z:number,y:number,kind=1)=>({x,z,pixels:Buffer.from(String.fromCharCode(
  (kind<<1)|((65+y)>>8),(y+65)&255).repeat(256),'binary').toString('base64').slice(0,-1)});
const map={tiles:[tile(250,-500,80),tile(249,-500,93),tile(249,-501,93),tile(250,-501,80)],colors:[]};

test('attached plot keeps a ridge outside the build while Astra gets a bounded relative map',async()=>{
  const prompt='Manor with a library, seed 42';
  const {edition:e,rows,span}=localPlotDesign(prompt,initialBook.editions[0]!,{span:size,center},undefined,map);
  assert.equal(rows?.length,13);
  assert.ok(rows?.some(row=>row.includes('d')&&row.includes('0')));
  assert.ok(e.brief.fit);
  assert.equal(e.brief.fit.left,15);
  const draft=designRequest(span,e.brief,prompt+' near a mountain'.repeat(6),rows,true,e.wood,{unlike:e.concept});
  assert.ok(draft.remaining>=0);
  assert.ok(draft.message.includes(' · Map '+rows!.join(' ')));
  assert.ok(draft.message.endsWith(' · Concept'));
  assert.doesNotMatch(draft.message,/4000|8000|pixels/);
  const plan=conceptHouse(e.concept,e.brief,32,32,e.wood!);
  assert.equal(plan.width,32);
  assert.ok(plan.blocks.every(b=>b.x>=15));
  assert.ok(gunzipSync(await schematicBytes(plan)).includes('minecraft:structure_void'));
  assert.equal(terrainFit(map,undefined,size),undefined);
  assert.equal(terrainFit(map,{x:'',z:'0'},size),undefined);
  assert.equal(terrainFit(undefined,center,size),undefined);
  assert.throws(()=>terrainFit(map,center,{width:7,depth:7}),/steep ground/);
});

test('the three requested fittings survive composition and export with an open portal and shelf gap',async()=>{
  const prompt='Library with enchanting table, base with Nether portal and tons of storage, seed 1';
  const {edition:e}=localPlotDesign(prompt,initialBook.editions[0]!,{span:size});
  const plan=conceptHouse(e.concept,e.brief,32,32,e.wood!);
  const all=(state:string)=>plan.blocks.filter(b=>b.state.split('[')[0]===state);
  const at=(x:number,y:number,z:number)=>plan.blocks.find(b=>b.x===x&&b.y===y&&b.z===z)?.state;
  assert.ok(all('barrel').length>=24);
  const frame=all('obsidian');
  assert.equal(frame.length,14);
  const {x,y,z}=frame[0]!;
  const dx=frame[1]!.x-x,dz=frame[1]!.z-z;
  for(let i=0;i<4;i++)for(let j=0;j<5;j++)
    assert.equal(at(x+i*dx,y+j,z+i*dz),i===0||i===3||j===0||j===4?'obsidian':undefined);
  const t=all('enchanting_table')[0]!;
  assert.ok(t);
  for(let a=-1;a<=1;a++)for(let b=-1;b<=1;b++)if(a||b)for(let h=0;h<2;h++)
    assert.equal(at(t.x+a,t.y+h,t.z+b),undefined);
  assert.ok(all('bookshelf').filter(b=>Math.max(Math.abs(t.x-b.x),Math.abs(t.z-b.z))===2&&[t.y,t.y+1].includes(b.y)).length>=15);
  const bytes=gunzipSync(await schematicBytes(plan));
  for(const id of ['obsidian','enchanting_table','bookshelf','barrel']) assert.ok(bytes.includes('minecraft:'+id));
  assert.equal(requestedFeatures('no nether portal, without an enchanting table, no storage'),undefined);
  assert.throws(()=>conceptHouse(e.concept,e.brief,7,7,e.wood!),/larger plot/);
});

test('a landscape verge recedes unevenly without removing the street entrance',()=>{
  const {edition:e}=localPlotDesign('Spruce house seed 42',initialBook.editions[0]!,{span:size});
  const plan=conceptHouse(e.concept,e.brief,32,32,e.wood!);
  const floor=plan.blocks.filter(b=>b.y===0);
  assert.ok(floor.some(b=>b.z===0));
  assert.ok(floor.length<32*32-20);
  assert.ok(plan.clearGround?.length);
  const covered=new Set(plan.blocks.filter(b=>b.y===1).map(b=>b.z*32+b.x));
  assert.ok(floor.every(b=>b.state!=='grass_block'||covered.has(b.z*32+b.x)));
  const depths=new Set(Array.from({length:32},(_,x)=>Math.min(...floor.filter(b=>b.x===x).map(b=>b.z))));
  assert.ok(depths.size>=3);
});
