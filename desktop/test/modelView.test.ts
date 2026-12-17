import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Project } from '../src/data.ts';
import { grain, modelGeometry } from '../src/modelGeometry.ts';
import { camera, prepare } from '../src/modelRender.ts';

const plan: Project = {
  name:'Forest lodge', status:'preview ready', completed:0, total:8, materials:{}, workers:[],
  blocks:[
    { x:0,y:0,z:0,item:'spruce_door',role:'door' },
    { x:-2,y:2,z:0,item:'spruce_stairs',role:'roof' },
    { x:2,y:2,z:0,item:'spruce_stairs',role:'roof' },
    { x:0,y:3,z:0,item:'spruce_slab',role:'roof' },
    { x:0,y:0,z:2,item:'oak_planks',role:'wall' },
    { x:1,y:0,z:2,item:'oak_fence',role:'window' },
    { x:2,y:0,z:2,item:'oak_log',role:'post' },
    { x:2,y:1,z:2,item:'torch',role:'light' },
  ],
};

test('the model uses actual materials, occupied rail neighbors, elevated ridge and torch positions', () => {
  const model=modelGeometry(plan);
  assert.deepEqual([model.width, model.depth, model.height, model.front],[5,3,3.5,0]);
  assert.deepEqual(model.lights,[[2,1.67,1]]);
  assert.equal(model.boxes.filter(b=>b.item==='oak_fence').length,5);
  assert.equal(model.boxes.find(b=>b.item==='oak_log')?.finish,'log');
  assert.equal(model.boxes.filter(b=>b.finish==='brass').length,1);
  const peaks=model.boxes.filter(b=>b.item==='spruce_stairs' && b.low[1]===2.5);
  assert.deepEqual(peaks.map(b=>[b.low[0],b.high[0]]),[[-2,-1.5],[1.5,2]]);
  const cutaway=modelGeometry(plan,false);
  assert.ok(cutaway.boxes.every(b=>!b.item.endsWith('_stairs')&&!b.item.endsWith('_slab')));
  assert.deepEqual(cutaway.lights,model.lights);
  const turned=modelGeometry({...plan,blocks:plan.blocks.map(b=>({...b,x:-b.z,z:b.x}))});
  assert.equal(turned.front,Math.PI/2);
});

test('perspective stays in frame, including the roof and front door at every camera elevation', () => {
  const model=modelGeometry(plan);
  const scene=prepare(model);
  assert.ok(scene.faces.length>0 && scene.faces.length<model.boxes.length*6);
  assert.ok(scene.faces.every(f=>f.corners.every(c=>c.light.every(v=>Number.isFinite(v) && v>=0))));
  for (const yaw of [0,.35,1.5,3.14,5,6.28]) for (const pitch of [.065,.242,1.48]) {
    for (const w of [450,1220,2560]) {
      const {project}=camera(model,{yaw,pitch,zoom:1},w,680);
      for (const face of scene.faces) for (const {p} of face.corners) {
        const {x,y,q}=project(p);
        assert.ok(q>0 && x>=.074*w && x<=.926*w && y>75 && y<570);
      }
    }
  }
});

test('untrusted dimensions fail closed and texture generation stays local and repeatable', () => {
  assert.throws(()=>modelGeometry({...plan,blocks:[]}),/bounds/);
  for (const coord of ['x','y','z']) {
    const blocks=plan.blocks.map((b,i)=>i===0?{...b,[coord]:1000}:b);
    assert.throws(()=>modelGeometry({...plan,blocks}),/bounds/);
  }
  const oak=grain('oak_log','log',2);
  assert.equal(oak.length,16*16*3);
  assert.deepEqual(oak,grain('oak_log','log',2));
  assert.notDeepEqual(oak,grain('oak_log','end',2));
  assert.notDeepEqual(oak,grain('birch_log','log',2));
});
