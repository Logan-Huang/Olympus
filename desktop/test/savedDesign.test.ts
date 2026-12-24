import assert from 'node:assert/strict';
import { test } from 'node:test';
import { gzipSync, gunzipSync } from 'node:zlib';
import type { Project } from '../src/data.ts';
import { installTiles, studioTile, tileKey } from '../src/localTiles.ts';
import { customHouse, customScene } from '../src/studio/custom.ts';
import { assetsOf, mesh } from '../src/studio/mesh.ts';
import { projectScene } from '../src/studio/projectPlan.ts';
import { readSchematic } from '../src/studio/readSchematic.ts';
import { schematicBytes } from '../src/studio/schematic.ts';
import type { StudioPlan } from '../src/studio/types.ts';

const load=(bytes:Uint8Array,name='fixture.schem')=>readSchematic(new File([Uint8Array.from(bytes)],name));
const cells=(plan:StudioPlan)=>new Map(plan.blocks.map(b=>[[b.x,b.y,b.z].join(','),b.state]));

test('a saved house keeps its actual footprint, sparse cells, connections and both halves of furniture',async()=>{
  const original=customHouse({theme:'briar',tower:'left',seed:42,garden:'rose'},17,13);
  const saved=await load(await schematicBytes(original));
  assert.equal(saved.name,original.name);
  assert.deepEqual([saved.width,saved.depth,saved.height],[17,13,original.height]);
  assert.equal(saved.blocks.length,original.blocks.length);
  assert.deepEqual(cells(saved),cells(original));
  assert.ok(saved.blocks.some(b=>b.state.includes('part=head')));
  assert.ok(saved.blocks.some(b=>b.state.includes('half=upper')));
  assert.ok(mesh(saved).quads>0);
});

test('an untouched slope does not render as a solid wall or count toward the preview limit',async()=>{
  const plan:StudioPlan={name:'Hillside',width:32,depth:32,height:50,preserveGround:true,
    clearGround:[{x:2,z:2}],blocks:[{x:15,y:0,z:16,role:'foundation',state:'cobblestone'}]};
  const saved=await load(await schematicBytes(plan));
  assert.deepEqual(cells(saved),cells(plan));
});

test('Sponge X/Z/Y order and multibyte palette indices survive a round trip',async()=>{
  const instruments=['harp','basedrum','snare','hat','bass','flute'];
  const plan:StudioPlan={name:'Music room',width:11,depth:7,height:2,
    blocks:Array.from({length:150},(_,i)=>({
      x:i%11,z:Math.floor(i/11)%7,y:Math.floor(i/77),role:'detail' as const,
      state:'note_block[instrument='+instruments[Math.floor(i/25)]+',note='+i%25+',powered=false]',
    })).reverse()};
  assert.deepEqual(cells(await load(await schematicBytes(plan))),cells(plan));
});

test('malformed, oversized and entity-bearing files fail before a model can be drawn',async()=>{
  const one:StudioPlan={name:'Test',width:1,height:1,depth:1,blocks:[{x:0,y:0,z:0,state:'stone',role:'wall'}]};
  const bytes=await schematicBytes(one);
  await assert.rejects(load(bytes,'other.nbt'),/Choose a .schem/);
  await assert.rejects(load(bytes.slice(0,-1)));
  await assert.rejects(load(new Uint8Array(8*1024*1024+1)),/8 MiB/);
  await assert.rejects(load(gzipSync(Buffer.alloc(20*1024*1024+1))),/20 MiB/);
  await assert.rejects(load(await schematicBytes({...one,height:193})),/192 blocks in height/);
  const raw=gunzipSync(bytes);
  await assert.rejects(load(gzipSync(Buffer.concat([raw,Buffer.from([0])]))),/complete Sponge/);
  const start=raw.indexOf(Buffer.from([7,0,4,...Buffer.from('Data')]));
  assert.ok(start>0);
  for(const invalid of [0,2,128,255]) {
    const bad=Buffer.from(raw);
    bad[start+11]=invalid;
    await assert.rejects(load(gzipSync(bad)),/complete Sponge/);
  }
  raw.writeInt32BE(1,raw.indexOf('BlockEntities')+'BlockEntities'.length+1);
  await assert.rejects(load(gzipSync(raw)),/entities/);
});

test('project states take priority over inferred roof slopes, log axes and automatic second halves',()=>{
  const blocks=[
    {x:0,y:0,z:0,item:'oak_door',state:'oak_door[facing=east,half=lower,hinge=right]',role:'door'},
    {x:0,y:1,z:0,item:'oak_door',state:'oak_door[facing=east,half=upper,hinge=right]',role:'door'},
    {x:1,y:2,z:0,item:'oak_stairs',state:'oak_stairs[facing=south,half=top,shape=inner_left]',role:'roof'},
    {x:1,y:1,z:0,item:'oak_log',state:'oak_log[axis=z]',role:'post'},
  ];
  const project:Project={name:'Test',status:'active',completed:0,total:4,materials:{},workers:[],blocks};
  const plan=projectScene(project)!.plan;
  assert.equal(plan.blocks.length,blocks.length);
  assert.deepEqual(cells(plan),new Map(blocks.map(b=>[[b.x,b.y+2,b.z].join(','),b.state])));
  const foot={x:1,y:0,z:1,state:'red_bed[facing=south,part=foot]',role:'furniture'};
  const head={...foot,z:2,state:'red_bed[facing=south,part=head]'};
  const full=customScene('Test',[...blocks,foot,head]);
  assert.equal(full.blocks.length,6);
  assert.deepEqual(customScene('Test',[...blocks,foot]),full);
});

test('the texture report counts visible client layers and names generated surfaces and simplified models',()=>{
  const sample:StudioPlan={name:'Test',width:7,height:3,depth:1,
    blocks:['furnace[facing=east,lit=true]','oak_leaves','water','barrel[facing=west]']
      .map((state,i)=>({x:i*2,y:2,z:0,state,role:'detail'}))};
  const none=assetsOf(mesh(sample));
  assert.equal(none.fallback.length,none.total);
  const tile=Buffer.alloc(1024,255);
  tile[3]=93;
  const fake=tile.toString('base64');
  installTiles({furnace_front_on:fake,oak_leaves:fake,barrel_top:fake,barrel_bottom:fake});
  assert.deepEqual([...studioTile('oak_leaves','foliage')!.slice(0,4)],[101,168,61,93]);
  assert.equal(tileKey('rose_bush','upper'),'rose_bush_top');
  assert.equal(tileKey('potted_flowering_azalea_bush','flower'),'potted_flowering_azalea_bush_plant');
  assert.equal(tileKey('cactus','top'),'cactus_top');
  assert.equal(tileKey('smoker','lit'),'smoker_front_on');
  assert.equal(tileKey('pink_carpet'),'pink_wool');
  const built=mesh(sample),assets=assetsOf(built),palette=built.materials.map(m=>m.id+':'+m.finish);
  assert.equal(assets.total-assets.fallback.length,4);
  assert.deepEqual(assets.simplified,['barrel']);
  assert.ok(assets.fallback.includes('water:face'));
  for(const layer of ['furnace:lit','oak_leaves:foliage','barrel:top','barrel:bottom']) {
    assert.ok(palette.includes(layer));
    assert.ok(!assets.fallback.includes(layer));
  }
});
