import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { generate } from '../src/studio/generate.ts';
import { mesh, stride } from '../src/studio/mesh.ts';
import { sculpt, type V3 } from '../src/studio/sculpt.ts';
import { framing, home } from '../src/studio/studioRender.ts';
import { pigment, texture } from '../src/studio/textures.ts';
import type { StudioBrief, StudioPlan } from '../src/studio/types.ts';

const briefs: StudioBrief[]=[
  {theme:'tide',tower:'right',garden:'rose',seed:827,facade:'clock',skyline:'grand'},
  {theme:'briar',tower:'left',garden:'lavender',seed:3289,facade:'rose',skyline:'twin'},
  {theme:'hearth',tower:'right',garden:'meadow',seed:7155,facade:'timber',skyline:'country'},
];

test('the mesh drops internal faces and checks dimensions before allocating GPU data',()=>{
  const pair:StudioPlan={width:2,depth:1,height:4,name:'Two blocks',blocks:[
    {x:0,y:3,z:0,state:'dark_oak_planks',role:'wall'},
    {x:1,y:3,z:0,state:'dark_oak_planks',role:'wall'},
  ]};
  const data=mesh(pair);
  assert.equal(data.quads,10);
  assert.equal(data.vertices.length,10*4*stride);
  assert.equal(data.indices.length,10*6);
  assert.equal(data.layers.length,1);
  assert.throws(()=>mesh({...pair,width:1}),/bounds/);
  assert.throws(()=>mesh({...pair,height:256}),/bounds/);
  assert.throws(()=>mesh({...pair,blocks:[]}),/bounds/);
});

test('stair rises, hanging lights, shutters, fence connections and planter stems use the block state',()=>{
  const boxes: [V3,V3][]=[];
  const lights:number[]=[];
  const cross:number[]=[];
  const shape={box:(a:V3,b:V3)=>{boxes.push([a,b]);},lamp:(h:number)=>{lights.push(h);},cross:(h:number)=>{cross.push(h);}};
  sculpt('stone_brick_stairs',{facing:'south',half:'top'},shape);
  assert.deepEqual(boxes,[[[0,.5,0],[1,1,1]],[[0,0,.5],[1,.5,1]]]);
  boxes.length=0;
  sculpt('spruce_trapdoor',{facing:'north',open:'true'},shape);
  assert.deepEqual(boxes,[[[0,0,.8125],[1,1,1]]]);
  boxes.length=0;
  sculpt('oak_fence',{north:'true',east:'true',south:'false',west:'false'},shape);
  assert.equal(boxes.length,5);
  sculpt('lantern',{hanging:'true'},shape);
  sculpt('lantern',{hanging:'false'},shape);
  assert.ok(lights[0]!>lights[1]!);
  sculpt('potted_poppy',{},shape);
  assert.equal(cross.length,1);
  assert.ok(cross[0]!>0);
});

test('the rosette retains all its glass colors and foliage uses deterministic cutouts',()=>{
  const palette=['red','magenta','light_blue','purple','white','yellow','orange'];
  const colors=palette.map(name=>pigment(name+'_stained_glass'));
  assert.equal(new Set(colors).size,palette.length);
  const leaves=texture('flowering_azalea_leaves','foliage');
  assert.deepEqual(leaves,texture('flowering_azalea_leaves','foliage'));
  assert.ok(leaves.some((value,i)=>i%4===3 && value===0));
  assert.ok(leaves.some((value,i)=>i%4===3 && value===255));
});

test('all three export samples produce bounded batches with finite vertices and room for the complete garden',()=>{
  for(const brief of briefs){
    const plan=generate(brief);
    const data=mesh(plan);
    assert.ok(data.vertices.every(Number.isFinite));
    assert.ok(data.indices.every(v=>v<data.quads*4));
    assert.ok(data.layers.length<256 && data.layers.length>15);
    assert.ok(data.lamps.some(light=>light.power>=1));
    assert.ok(data.quads<plan.blocks.length*6);
    const fit=framing(plan);
    const points:V3[]=[];
    for(const x of [0,plan.width])for(const z of [0,plan.depth])points.push([x,1.9,z]);
    for(const {x,y,z} of plan.blocks)if(y>=plan.height-3)points.push([x,y+1,z],[x+1,y+1,z+1]);
    for(const [w,h] of [[450,590],[725,630],[1800,1388]] as const)for(const yaw of [-.292,0,.402,1.57,3.9])for(const pitch of [-.174,-.052,.43,1.45]){
      const {right,up,away,eye,shift,focal}=fit({...home(),yaw,pitch},w,h,1);
      for(const p of points) {
        const dot=(v:V3)=>(p[0]-eye[0])*v[0]+(p[1]-eye[1])*v[1]+(p[2]-eye[2])*v[2];
        const x=shift[0]-dot(right)*2*focal/(w*dot(away));
        const y=shift[1]-dot(up)*2*focal/(h*dot(away));
        assert.ok(Math.abs(x)<.96 && Math.abs(y)<.91);
      }
    }
  }
});
