import assert from 'node:assert/strict';
import { test } from 'node:test';
import { observed, readAreas, writeAreas } from '../src/areas.ts';
import { snapshot, type Project } from '../src/data.ts';
import { constructionSites } from '../src/mapSites.ts';

const dimension='minecraft:overworld';
const first={name:'Hall',status:'build',x:-41,y:96,z:3,width:20,depth:14,workers:['Athena'],completed:362,total:1497};
const second={...first,name:'Cabin',x:2,z:0,width:7,depth:7,completed:0,status:'grade'};
const project:Project={...first,blocks:[],materials:{},schematic:{
  name:'Hall',format:'schem',width:20,height:20,length:14,blocks:1500,targets:1497,buildable:1497,supplied:0,
  unsupported:3,impossible:0,temporary:0,entities:0,blockEntities:0,regions:1,effortTicks:0,
  fingerprint:'0123456789abcdef',materials:[],skipped:[],notes:[],
}};

test('saved areas coexist, and actual building origins take precedence over a Studio preview',()=>{
  const plans=[{name:'River',a:{x:-50,z:3},b:{x:-20,z:25},focus:{x:-34,z:10},trails:[]},
    {name:'East',a:{x:0,z:-8},b:{x:16,z:10},focus:{x:6,z:2},trails:[]}];
  assert.deepEqual(readAreas(writeAreas(plans)),plans);
  const sites=constructionSites({dimension,project:{...project,status:'preview ready'},
    construction:[first,second,{...second,name:'Survey',status:'survey',x:undefined,z:undefined,total:0}]});
  assert.deepEqual(sites.map(s=>s.name),['Hall','Cabin','Survey']);
  assert.deepEqual(sites.map(s=>s.bounds),[
    {a:{x:-41,z:3},b:{x:-22,z:16}}, {a:{x:2,z:0},b:{x:8,z:6}}, undefined]);
  assert.deepEqual(sites.map(s=>s.percent),['24%','0%',undefined]);
  assert.deepEqual(constructionSites({dimension,project,construction:[]}),[]);
  assert.deepEqual(constructionSites({dimension:'minecraft:the_nether',construction:[first]}),[]);
});

test('older servers can locate active schematics with no block list and ordinary projects by occupied span',()=>{
  assert.deepEqual(constructionSites({dimension,project})[0]?.bounds,{a:{x:-41,z:3},b:{x:-22,z:16}});
  const small={...project,schematic:null,status:'waiting',blocks:[{x:8,y:0,z:3,role:'floor',item:'oak_planks'}]};
  assert.deepEqual(constructionSites({dimension,project:small})[0]?.bounds,{a:{x:-41,z:3},b:{x:-33,z:6}});
  for (const status of ['preview ready','built','built without lighting','stopped'])
    assert.deepEqual(constructionSites({dimension,project:{...project,status}}),[]);
});

test('plans keep routes clear of the entire active footprint, even before placement',()=>{
  const base=snapshot({
    version:1,timestamp:1,online:false,stopped:true,world:'map',dimension,day:0,time:0,tps:0,mspt:0,heapMiB:0,
    maxHeapMiB:0,controller:'off',humans:[],agents:[],events:[],protectedAreas:[],
    terrain:[-22,-21,1,2,8,9].map(x=>({x,y:80,z:6,block:'dirt'})),
  });
  const frame=snapshot({...base,construction:[first,second]});
  assert.equal(frame.construction?.length,2);
  assert.throws(()=>snapshot({...base,construction:[{...first,width:0}]}));
  assert.throws(()=>snapshot({...base,construction:[{...second,completed:second.total+1}]}));
  const ground=observed(frame);
  for(const x of [-22,2,8]) assert.equal(ground({x,z:6})?.blocked,true);
  for(const x of [-21,1,9]) assert.equal(ground({x,z:6})?.blocked,false);
});
