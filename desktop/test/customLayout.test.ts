import {test} from 'node:test';
import assert from 'node:assert/strict';
import {customHouse} from '../src/studio/custom.ts';
import {projectScene} from '../src/studio/projectPlan.ts';
import type {Project} from '../src/data.ts';

test('Studio export agrees with the survival order including timber, orientation, furniture and floor',()=>{
  // The same cell sequence and checksums are asserted in CustomHouseTest.java.
  for (const [w,d,count,checksum,furniture] of [
    [19,34,3628,641266016,147],[34,19,3467,349023626,131],
    [64,64,21435,36843487,909],[8,7,343,-321439193,11]
  ] as const) {
    const plan=customHouse({theme:'tide',tower:'left',facade:'rose',skyline:'grand',garden:'rose',seed:827,
      finish:{panel:'sandstone',tile:'deepslate_tiles'}},w,d,'spruce');
    assert.equal(plan.width,w);
    assert.equal(plan.depth,d);
    assert.equal(new Set(plan.blocks.map(p=>[p.x,p.y,p.z].join(','))).size,plan.blocks.length);
    const paid=plan.blocks.filter(b=>!b.state.includes('half=upper')&&!b.state.includes('part=head'));
    assert.equal(paid.length,count);
    assert.equal(paid.filter(p=>p.role==='interior').length,furniture);
    assert.equal(paid.filter(p=>p.y===0).length,w*d);
    assert.equal(paid.filter(p=>p.state.startsWith('oak_')).length,0);
    let hash=0;
    const blocks=paid.map(b=>{
      const state=b.state.replace(/_fence\[.*$/,'_fence');
      for(const c of [b.x,b.y,b.z,state].join(',')+'\n')hash=(31*hash+c.charCodeAt(0))|0;
      const role=b.role==='foundation'?'floor':b.role==='interior'?'furniture':b.role;
      return {...b,role,state,item:state.split('[')[0]!};
    });
    assert.equal(hash,checksum);
    const project:Project={name:plan.name,workers:[],completed:0,total:count,materials:{},status:'preview ready',custom:true,blocks};
    assert.deepEqual(projectScene(project)?.plan,plan);
    const inside=projectScene(project,false)?.plan;
    assert.ok(inside?.blocks.some(p=>p.state==='chest'));
    assert.ok(!inside?.blocks.some(p=>p.role==='roof'));
  }
});
