import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildPreviews, constructionOrder, projectSite, verifiedWork } from '../src/construction.ts';
import { snapshot, type Profile } from '../src/data.ts';
import { constructionCrew, districtBuilders, projectRows } from '../src/district.ts';
import { constructionSites } from '../src/mapSites.ts';

const frame={
  version:1,timestamp:1,online:true,stopped:false,world:'Test',dimension:'minecraft:overworld',
  day:0,time:0,tps:0,mspt:0,heapMiB:0,maxHeapMiB:0,controller:'off',humans:[],agents:[],events:[],
  terrain:[],protectedAreas:[],
};
const site={name:'Hall',status:'build',x:-41,y:96,z:0,width:20,depth:14,workers:['Athena'],completed:362,
  total:1497,prefilled:351,fingerprint:'0123456789abcdef'};
const paused={...site,status:'stopped',workers:['Hades']};
const project={...site,blocks:[],materials:{},schematic:{
  name:site.name,format:'schem',width:20,height:20,length:14,blocks:1500,targets:1497,buildable:1497,supplied:0,
  unsupported:3,impossible:0,temporary:0,entities:0,blockEntities:0,regions:1,effortTicks:0,
  fingerprint:site.fingerprint,prefilled:351,materials:[],skipped:[],notes:[],
}};

test('switching previews stays local to the selected placement through reordering and progress updates',()=>{
  const other={...site,x:12,completed:21,prefilled:0};
  const second={...project,...other,materials:{spruce_log:8}};
  const data=snapshot({...frame,project,construction:[site,{...other,preview:second}]});
  const choices=buildPreviews(data);
  assert.equal(choices.length,2);
  assert.notEqual(choices[0]!.id,choices[1]!.id);
  assert.equal(choices[1]!.plan.materials.spruce_log,8);
  assert.equal(constructionOrder(projectSite(data,choices[1]!.plan)!)?.x,12);
  const next=snapshot({...frame,project:{...second,completed:22},construction:[
    {...other,completed:22},{...site,preview:project}]});
  assert.equal(buildPreviews(next).find(c=>c.id===choices[1]!.id)?.plan.completed,22);
  assert.equal(buildPreviews(snapshot({...frame,project,construction:[site]})).length,1);
  assert.throws(()=>snapshot({...frame,project,construction:[{...other,preview:project}]}));
  const review=snapshot({...frame,project:{...project,status:'preview ready'},construction:[{...site,preview:project}]});
  assert.equal(buildPreviews(review).length,2);
  assert.equal(projectSite(review,buildPreviews(review)[0]!.plan),undefined);
});

test('start and stop target a specific placement even for identical names and duplicate designs',()=>{
  const data=snapshot({...frame,project,construction:[
    {...site,x:-21},{...site,y:95},{...site,z:27},{...site,fingerprint:'fedcba9876543210'},paused]});
  const current=projectSite(data,data.project!)!;
  assert.equal(data.project?.schematic?.prefilled,351);
  assert.deepEqual(current,paused);
  assert.equal(projectSite(data,{...data.project!,status:'preview ready'}),undefined);
  assert.equal(projectSite(data,{...data.project!,x:1}),undefined);
  const target={type:'construction',x:-41,y:96,z:0,fingerprint:site.fingerprint};
  assert.deepEqual(constructionOrder(current),{...target,action:'start'});
  assert.deepEqual(constructionOrder(site),{...target,action:'stop'});
  assert.deepEqual(constructionOrder({...site,status:'waiting'}),{...target,action:'stop'});
  for (const invalid of [{x:undefined},{z:1.1},{y:320},{y:-65},{x:-30_000_000},{z:30_000_000},
    {status:'built'},{status:'preview ready'},{fingerprint:undefined},{fingerprint:'0123456789abcdeF'}])
    assert.equal(constructionOrder({...site,...invalid}),undefined);
});

test('paused sites remain resumable on the board without reserving workers or a map footprint',()=>{
  const data=snapshot({...frame,construction:[paused,{...site,status:'waiting',x:2}]});
  const workers=['Athena','Hades'].map(alias=>({alias,online:true,state:'idle'} as Profile));
  assert.deepEqual(projectRows(data).map(row=>[row.x,row.active]),[[2,true],[-41,false]]);
  assert.deepEqual(constructionSites(data).map(s=>s.bounds?.a.x),[2]);
  assert.deepEqual(constructionCrew(data,workers),['Hades','Athena']);
  assert.deepEqual(districtBuilders(data,workers).map(a=>a.alias),['Hades']);
});

test('a stopped house with every block laid says on the board what is left of it',()=>{
  const note='Every block is laid. 1 temporary block is left at 12, -40, 10.';
  const data=snapshot({...frame,construction:[{...paused,completed:1497,note},{...paused,x:2}]});
  assert.deepEqual(projectRows(data).map(row=>row.detail),[note,undefined]);
});

test('prefilled blocks count once and unfinished work never rounds to 100 percent',()=>{
  const receipt=verifiedWork({completed:97,total:200,prefilled:80});
  assert.deepEqual(receipt,{percent:48,remaining:103,summary:'97 verified · 80 already in place · 103 left'});
  assert.equal(verifiedWork({completed:999,total:1000}).percent,99);
  assert.equal(verifiedWork({completed:0,total:0}).percent,0);
});

test('bounded archive and legacy construction snapshots retain typed optional fields',()=>{
  const construction=Array.from({length:79},(_,x)=>({...x<64?paused:site,x}));
  assert.equal(snapshot({...frame,construction}).construction?.length,79);
  const full=[...construction,...Array(10).fill(site)];
  assert.equal(snapshot({...frame,construction:full}).construction?.length,89);
  assert.throws(()=>snapshot({...frame,construction:[...full,site]}));
  for (const invalid of [{fingerprint:'start\nstop'},{prefilled:-1},{prefilled:1.5}])
    assert.throws(()=>snapshot({...frame,construction:[{...site,...invalid}]}));
  const legacy={...site,fingerprint:undefined,prefilled:undefined};
  assert.equal(snapshot({...frame,construction:[legacy]}).construction?.length,1);
});
