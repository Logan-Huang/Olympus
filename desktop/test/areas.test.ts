import assert from 'node:assert/strict';
import {test} from 'node:test';
import {Area, areaKey, bounds, buildingAccess, connection, depthOf, issue, observed, perimeter,
  phaseOrder, phases, readAreas, reviewed, widthOf, writeAreas, type Ground, type Trail} from '../src/areas.ts';
import {Bearing, snapshot, WorkPlan} from '../src/data.ts';
import {location} from '../src/works.ts';

const dimension='minecraft:overworld';
const worldId='a5a4d19b-8cd0-4b59-8bb1-c67a3d591ea2';
const open:Ground=()=>({y:65,block:'grass'});
const rect=bounds({x:14,z:-9},{x:-17,z:10});
const from={x:-15,z:0},to={x:12,z:0};
const path:Trail={name:'Riverbend',kind:'road',points:connection(rect,from,to,open),checked:[]};

test('local areas and progress are world-specific, normalized and validated on load and save',()=>{
  assert.equal(areaKey({dimension}),null);
  const key=areaKey({dimension,worldId});
  assert.notEqual(key,areaKey({dimension:'minecraft:the_nether',worldId}));
  assert.notEqual(key,areaKey({dimension,worldId:'a5a4d19b-8cd0-4b59-8bb1-c67a3d591ea0'}));
  const area=Area.parse({...rect,name:'Village',focus:from,trails:[path]});
  assert.equal(widthOf(area),32);assert.equal(depthOf(area),20);
  assert.deepEqual(readAreas(writeAreas([area])),[area]);
  assert.deepEqual(readAreas(null),[]);
  for(const invalid of [{...area,focus:{x:99,z:3}},{...area,name:''},{...area,b:{x:300,z:2}},
    {...area,trails:[{...path,checked:[-1]}]},{...area,trails:[{...path,points:[from,to]}]},
    {...area,trails:[{...path,action:'send'}]}]) {
    assert.throws(()=>readAreas(JSON.stringify([invalid])));
  }
  assert.throws(()=>writeAreas([{...area,a:{x:-300,z:0}}]));
});

test('all four town gates stay open with no duplicate corners or gaps between wall orders',()=>{
  for(const gate of Bearing.options) {
    const wall:Trail={name:gate,kind:'wall',points:perimeter(rect,gate),checked:[]};
    Area.parse({...rect,name:'Hamlet',focus:from,trails:[wall]});
    assert.equal(wall.points.length,2*(widthOf(rect)+depthOf(rect))-4-3);
    const first=wall.points[0]!,last=wall.points.at(-1)!;
    const horizontal=gate==='north'||gate==='south';
    assert.equal(first[horizontal?'z':'x'],{north:-9,south:10,west:-17,east:14}[gate]);
    assert.equal(Math.abs(last.x-first.x)+Math.abs(last.z-first.z),4);
    const cells=phases(wall,open).flatMap(run=>{
      const order=phaseOrder(run,'Atlas')!;
      assert.ok(WorkPlan.safeParse(order).success);
      return run.indices.map((_,i)=>{
        const {x,z}=location(order,i,0);
        return {x,z};
      });
    });
    assert.deepEqual(cells,wall.points);
  }
  assert.throws(()=>perimeter(bounds(from,to),'south'));
});

test('routes avoid known hazards, steep drops, unseen ground, storage and buildings',()=>{
  const terrain:Ground=p=>p.z===0&&p.x===-7?undefined:{
    block:p.z===0&&p.x===2?'lava':'dirt',y:p.z===0&&p.x===-2?72:65,blocked:p.x===5&&p.z===0,
  };
  const points=connection(rect,from,to,terrain);
  assert.equal(points.length,path.points.length+2);
  assert.deepEqual(points[0],from);assert.deepEqual(points.at(-1),to);
  assert.ok(points.every(p=>!issue(terrain(p),'road')&&terrain(p)?.y===65));
  assert.throws(()=>connection(rect,from,to,p=>p.x===1?undefined:open(p)),/No connected/);
  assert.throws(()=>connection(rect,from,to,()=>({block:'coarse_dirt',y:75})),/soil/);
  assert.throws(()=>connection(rect,to,to,open));
  const narrow:Ground=p=>p.x===0&&Math.abs(p.z)===1?undefined:open(p);
  const detour=connection(rect,from,to,narrow);
  assert.ok(detour.some(p=>Math.abs(p.z)>=2));
  assert.ok(phases({...path,points:detour},narrow).every(run=>!run.reason));
});

test('level phases choose a clear right lane and preserve exact marks across survey changes',()=>{
  const terrain:Ground=p=>p.z===1?undefined:{block:'dirt',y:p.x<0?65:66};
  const plan=phases(path,terrain);
  assert.deepEqual(plan.map(p=>p.indices.length),[12,3,12,1]);
  assert.deepEqual(plan.map(p=>p.order.y),[65,65,66,66]);
  assert.equal(plan[0]!.order.direction,'west');
  assert.equal(plan[0]!.order.x,-4);
  assert.equal(phaseOrder(plan[0]!,'/tp'),undefined);
  const marked=reviewed(path,plan[1]!);
  const regrouped=phases(marked,open);
  assert.equal(regrouped[1]!.checked,true);
  assert.equal(phaseOrder(regrouped[1]!,'Iris'),undefined);
  assert.deepEqual(reviewed(marked,regrouped[1]!),path);
  for (const g of [()=>undefined, (p:{z:number})=>p.z===0?{block:'dirt',y:65}:undefined]) {
    const blocked=phases(path,g)[0]!;
    assert.ok(blocked.reason);
    assert.equal(phaseOrder(blocked,'Iris'),undefined);
  }
});

test('building shortcuts use recorded doors, and surface heights take precedence over cave sightings',()=>{
  const raw=Buffer.alloc(512);
  for(let i=0;i<256;i++)raw.writeUInt16BE((1<<9)+65+67,i*2);
  const frame=snapshot({
    version:1,timestamp:1,online:false,stopped:true,world:'map',dimension,worldId,
    day:0,time:0,tps:0,mspt:0,heapMiB:0,maxHeapMiB:0,controller:'off',humans:[],agents:[],events:[],
    buildings:[{name:'Cottage',x:2,y:68,z:2,width:5,depth:6,workers:[],blocks:90,doorX:3,doorZ:7}],
    surface:{tiles:[{x:0,z:0,pixels:raw.toString('base64').slice(0,-1)}],colors:Array(64).fill(1)},
    terrain:[{x:3,z:8,y:-4,block:'stone'},{x:3,z:7,y:67,block:'grass_block'},{x:16,z:1,y:71,block:'dirt'}],
    protectedAreas:[{dimension,minX:8,minY:0,minZ:0,maxX:8,maxY:70,maxZ:9}],
    storage:[{dimension,x:7,z:1,y:68,observedAt:1,items:{}}],
  });
  const ground=observed(frame);
  assert.equal(ground({x:3,z:8})?.y,68);
  assert.equal(ground({x:16,z:1}),undefined);
  for(const p of [{x:3,z:7},{x:7,z:1},{x:8,z:1}]) assert.equal(ground(p)?.blocked,true);
  assert.deepEqual(buildingAccess(frame.buildings![0]!,rect,ground),{x:3,z:8});
});
