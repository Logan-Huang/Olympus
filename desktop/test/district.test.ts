import {test} from 'node:test';
import assert from 'node:assert/strict';
import {Area, approaches, besideWalls, bounds, crossings, footbridge, perimeter, phaseOrder, phases, readAreas,
  reviewed, writeAreas, type Ground} from '../src/areas.ts';
import {districtBuilders,districtCells,occupiedBy,ongoing,projectRows} from '../src/district.ts';
import {Bearing,snapshot, type SiteOrder} from '../src/data.ts';
import {location,sitePlan} from '../src/works.ts';

const start={x:-3,z:5}, opposite={x:0,z:5};
const area={...bounds({x:-20,z:-20},{x:20,z:20}),name:'Mill town',focus:start};
const water={block:'water',y:63},land={block:'grass',y:65};
const gap:Ground=p=>p.x===-2||p.x===-1?water:land;
const frame={
  version:1,timestamp:1,online:true,stopped:false,world:'Test',dimension:'minecraft:overworld',
  day:0,time:0,tps:0,mspt:0,heapMiB:0,maxHeapMiB:0,controller:'off',humans:[],agents:[],events:[],
  terrain:[],protectedAreas:[],
};
const job={
  id:'west',name:'Mill crossing',kind:'bridge',x:-2,y:65,z:5,status:'working',completed:1,total:2,
  workers:['Hermes'],direction:'east',length:2,detail:'Laying planks',
};
const project={name:'Gallery',status:'build',workers:['Atlas'],completed:6,total:300,blocks:[],materials:{}};

test('bank selection quotes exactly the gap on every bearing and uses bank feet height',()=>{
  for(const direction of Bearing.options) for(const length of [1,2,12]) {
    const from:SiteOrder={agent:'Athena',kind:'bridge',...start,y:65,direction,length};
    const {x,z}=location(from,length+1,0);
    const cells=new Set(Array.from({length},(_,i)=>{
      const p=location(from,i+1,0);return p.x+'/'+p.z;
    }));
    const terrain:Ground=p=>cells.has(p.x+'/'+p.z)?water:land;
    assert.deepEqual(crossings(area,start,terrain),[{direction,end:{x,z},length}]);
    const trail=footbridge(area,start,{x,z},terrain,'Ford');
    assert.equal(trail.points.length,length);
    const [phase]=phases(trail,terrain);
    const order=phaseOrder(phase!,'Athena')!;
    assert.deepEqual(order,{...from,...location(from,1,0)});
    assert.deepEqual(location(order,-1,0),{...start,y:65});
    assert.deepEqual(location(order,length,0),{x,y:65,z});
    assert.equal(sitePlan(order).requirements[0]!.required,length);
    const checked=reviewed(trail,phase!);
    assert.equal(phaseOrder(phases(checked,terrain)[0]!,'Athena'),undefined);
    const district=Area.parse({...area,trails:[checked]});
    assert.deepEqual(readAreas(writeAreas([district])),[district]);
  }
});

test('bridges fail closed when observations, banks or clearance change',()=>{
  const trail=footbridge(area,start,opposite,gap,'Ford');
  assert.throws(()=>footbridge(area,start,{x:0,z:6},gap,'Ford'),/Align/);
  assert.throws(()=>footbridge(area,start,{x:11,z:5},gap,'Ford'),/1–12/);
  assert.throws(()=>footbridge(area,start,opposite,p=>p.x===0?{...land,y:67}:gap(p),'Ford'),/elevation/);
  assert.throws(()=>footbridge(area,start,opposite,p=>p.x===0?water:gap(p),'Ford'),/Unsafe/);
  for(const changed of [undefined,land,{...water,blocked:true},{...water,block:'lava'}]) {
    const run=phases(trail,p=>p.x===-1?changed:gap(p))[0]!;
    assert.ok(run.reason);
    assert.equal(phaseOrder(run,'Iris'),undefined);
  }
  for(const invalid of [{...trail,banks:undefined},{...trail,points:trail.points.slice(1)},{...trail,checked:[1]}])
    assert.equal(Area.safeParse({...area,trails:[invalid]}).success,false);
  assert.equal(Area.safeParse({...area,a:{x:-2,z:-20},trails:[trail]}).success,false);
});

test('later paths can pick either saved bank and reach the wall gate while respecting planned masonry',()=>{
  const bridge=footbridge(area,start,opposite,gap,'Ford');
  const wall={kind:'wall',name:'Palisade',checked:[],points:perimeter(area,'north')};
  const district=Area.parse({...area,trails:[bridge,wall]});
  assert.deepEqual(approaches(district).map(a=>a.access),[start,opposite,{x:0,z:-20}]);
  const planned=besideWalls(district,gap);
  assert.equal(planned({x:0,z:-20})?.blocked,undefined);
  assert.equal(planned({x:-2,z:-20})?.blocked,true);
});

test('a house, bridge and wall can appear together without sharing crews or conflicting rows',()=>{
  const projects=[job,{...job,id:'east',kind:'wall',name:'Wall',x:12,status:'queued',workers:[]},
    {...job,id:'old',status:'complete',workers:['Iris']},{...job,id:'rejected',status:'stopped',workers:['Athena']}];
  const agents=['Atlas','Iris','Hermes','Athena'].map((alias,i)=>({
    id:'030a57f3-e588-329f-b735-798aacfb8ff'+i,slot:alias,alias,online:true,combat:true,
    state:i===3?'gather':'idle',canRegroup:i===3,x:1,y:65,z:10,
  }));
  const data=snapshot({...frame,project,projects,agents});
  assert.deepEqual(projectRows(data).filter(r=>r.active).map(r=>r.name),['Gallery','Mill crossing','Wall']);
  assert.deepEqual(districtBuilders(data,data.agents).map(p=>p.alias),['Iris','Athena']);
  assert.deepEqual(districtCells(data.projects![0]!),[{x:-2,z:5},{x:-1,z:5}]);
  assert.equal(data.projects!.filter(ongoing).length,2);
  const order:SiteOrder={agent:'Iris',kind:'road',x:-1,y:65,z:7,direction:'north',length:3};
  assert.equal(occupiedBy(data,order)?.id,'west');
  assert.equal(occupiedBy(data,{...order,x:6}),undefined);
  const released=snapshot({...frame,projects:[...projects.slice(2),{...job,status:'blocked'}]});
  assert.equal(occupiedBy(released,order),undefined);
  assert.equal(districtBuilders(released,data.agents).length,4);
});

test('legacy snapshots still parse and malformed project rows cannot enter the board',()=>{
  assert.deepEqual(projectRows(snapshot(frame)),[]);
  for(const invalid of [[job,job],[{...job,completed:4}],[{...job,length:-1}],
    [{...job,direction:'out'}],[{...job,workers:['x','x']}],[{...job,status:'execute'}]])
    assert.throws(()=>snapshot({...frame,projects:invalid}),/Invalid Olympus snapshot/);
  assert.equal(snapshot({...frame,projects:[{...job,direction:null,length:null,detail:null}]}).projects?.length,1);
});

test('a new preview keeps both live footprints and the district queue visible',()=>{
  const site={name:'Gallery',workers:['Atlas','Hermes','Iris'],status:'building',x:1,y:79,z:5,
    width:9,depth:7,completed:7,total:57};
  const construction=[site,{...site,x:28,name:'Hall',workers:['Ares','Hades','Demeter']}];
  for(const status of ['preview ready','build']) {
    const data=snapshot({...frame,project:{...project,status},construction,projects:[job]});
    assert.deepEqual(projectRows(data).map(row=>row.name),['Gallery','Hall','Mill crossing']);
  }
});
