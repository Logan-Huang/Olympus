import {test} from 'node:test';
import assert from 'node:assert/strict';
import {designRequest,projectCenter,studioDesigners,studioReceipt,surroundings} from '../src/studio/architect.ts';
import {initialBook} from '../src/studio/brief.ts';
import {generate} from '../src/studio/generate.ts';
import {spans} from '../src/studio/survival.ts';
import {designGrant,designProfile} from '../src/astra.ts';

test('saved Astra profile supports standalone Studio and a full design-only startup grant',()=>{
  const primary={id:'first',email:'first@example.test',connected:true};
  const secondary={...primary,id:'second'};
  const accounts=[primary,secondary];
  assert.equal(designProfile(accounts,null),primary);
  assert.equal(designProfile(accounts,secondary.id),secondary);
  assert.equal(designProfile([primary,{...secondary,connected:false}],secondary.id),undefined);
  const grant=designGrant(primary.id);
  assert.equal(grant.designOnly,true);
  assert.equal(grant.cap,0);
  assert.equal(new Set(grant.slots).size,25);
  const idle={agents:[],canSend:false,data:null,inbox:{ready:false,notes:[]},host:{plan:null},memory:null,profile:primary};
  const standalone=studioDesigners(idle,undefined);
  assert.equal(standalone.granted,true);
  assert.equal(standalone.standalone,primary.id);
  assert.equal(standalone.reason,'');
  const running=studioDesigners({...idle,host:{plan:grant}},undefined);
  assert.equal(running.standalone,undefined);
  assert.ok(running.reason);
});

test('Studio uses the launch grant before any resident joins and reports actual blockers',()=>{
  const agents=['Athena','Atlas','Hermes'].map(slot=>({slot,alias:slot,online:false,state:'offline'}));
  const session={agents,canSend:true,data:{stopped:false,controller:'ready'},inbox:{ready:true,notes:[]},
    host:{plan:{model:'gpt-6.3-astra',slots:['Atlas','Hermes']}},memory:null};
  assert.equal(studioDesigners(session,'Hermes').designer?.alias,'Hermes');
  const selected=studioDesigners(session,'Athena');
  assert.equal(selected.reason,'');
  assert.equal(selected.designer?.slot,'Atlas');
  assert.deepEqual(selected.assigned.map(a=>a.slot),['Atlas','Hermes']);
  const reason=(change:Partial<Parameters<typeof studioDesigners>[0]>)=>studioDesigners({...session,...change},'Atlas').reason;
  assert.match(reason({data:{...session.data,stopped:true}}),/Resume/);
  assert.match(reason({data:{...session.data,controller:'connecting'}}),/controller/);
  assert.match(reason({canSend:false}),/connection/);
  assert.match(reason({inbox:{ready:false,notes:[]}}),/inbox/);
  assert.match(reason({memory:{providers:{chatgpt_1:{requestsRemaining:0}}}}),/used all/);
  assert.match(reason({agents:agents.map(a=>({...a,state:'stopped'}))}),/unpaused/);
  assert.match(reason({host:null}),/grant/);
  assert.match(reason({host:{plan:{model:'other',slots:['Atlas']}}}),/grant/);
  const waiting=(alias:string)=>({purpose:'design' as const,alias,sentAt:1,nonce:alias,text:'design'});
  // Two designs may run side by side, each with its own designer.
  const second=studioDesigners({...session,inbox:{ready:true,notes:[waiting('Hermes')]}},'Hermes');
  assert.deepEqual([second.reason,second.designer?.alias,second.free.length],['','Atlas',1]);
  assert.match(reason({inbox:{ready:true,notes:[waiting('Hermes'),waiting('Atlas')]}}),/previous/);
  assert.match(reason({host:{plan:{model:'gpt-6.3-astra',slots:['Atlas']}},inbox:{ready:true,notes:[waiting('Atlas')]}}),/previous/);
  const receipt='Studio · hearth · 13 × 20 · spruce · timber · grand · meadow · stone_bricks · mixed · concept '
    +'castle/courtyard/flat/cone/3/4/slit/ornate/battlements+gatehouse+banners/royal/border/dining+library. Draft only in Design studio.';
  const size={width:13,depth:20};
  assert.equal(studioReceipt(receipt,size,true)?.concept?.archetype,'castle');
  assert.equal(studioReceipt(receipt,size,false),undefined);
});

test('Studio sends a north up relative height map from observed chunks only',()=>{
  const tile=(x:number,z:number,h:number,kind:number)=>({x,z,
    pixels:Buffer.from(String.fromCharCode((kind<<1)|((65+h)>>8),(h+65)&255).repeat(256),'binary').toString('base64').slice(0,-1)});
  const grid=surroundings({tiles:[tile(-1,-1,99,1),tile(0,-1,101,1),tile(-1,0,46,12)],colors:[]},0,0);
  assert.equal(grid.rows.length,13);
  assert.equal(grid.rows[0],'0000002222222');
  assert.equal(grid.rows[12],'WWWWWW???????');
  assert.equal(grid.observed,120);
  assert.equal(grid.near,undefined);
  assert.deepEqual(surroundings({tiles:[tile(-1,-1,99,1)],colors:[]},-2,-3).near,[-2,100,-3]);
  assert.equal(surroundings({tiles:[tile(-1,-1,99,12)],colors:[]},-2,-3).near,undefined);
  assert.equal(surroundings(undefined,9000,9000).observed,0);
  const map={tiles:[tile(-2,0,95,1),tile(0,0,95,1),tile(-1,0,95,12)],colors:[]};
  assert.deepEqual(projectCenter(map,'-32','9'),[-32,96,9]);
  for (const x of ['','0.1','0e1','-1','-33']) assert.equal(projectCenter(map,x,'9'),undefined);
  const request=designRequest(15,initialBook.editions[0]!.brief,'Teal roof',grid.rows);
  assert.match(request.message,/^Studio Manor · Teal roof/);
  assert.doesNotMatch(request.message,/\b(99|101|46)\b/);
  assert.ok(request.remaining>0&&request.message.length+request.remaining===512);
});

test('Only a matching Studio receipt can update the estate settings',()=>{
  const receipt='Studio · tidewest · 15 × 9 · dark_oak · clock · grand · rose. Review the survival preview in Projects.';
  const result=studioReceipt(receipt,15);
  assert.deepEqual(studioReceipt(receipt.replace('rose.', 'rose · calcite · cobbled_deepslate.'),15)?.finish,
    {panel:'calcite',tile:'cobbled_deepslate'});
  assert.deepEqual(result,{theme:'tide',tower:'left',facade:'clock',skyline:'grand',garden:'rose',wood:'dark_oak'});
  assert.equal(studioReceipt(receipt,7),undefined);
  assert.equal(studioReceipt(receipt.replace('tidewest','unknown'),15),undefined);
  assert.equal(studioReceipt(receipt+' Continue.',15),undefined);
  const draft=receipt.replace('Review the survival preview in Projects.', 'Draft only in Design studio.');
  assert.deepEqual(studioReceipt(draft,15,true),result);
  assert.equal(studioReceipt(receipt,15,true),undefined);
  assert.equal(studioReceipt(draft,15),undefined);
  assert.match(designRequest(15,initialBook.editions[0]!.brief,'A porch',undefined,true).message,/^Studio draft Manor · A porch/);
  for(const span of spans){
    const plan=generate(initialBook.editions[0]!.brief,span,result!.wood);
    const upgraded=generate({...initialBook.editions[0]!.brief,
      finish:{panel:'sandstone',tile:'deepslate_tiles'}},span,'spruce');
    const tiles=upgraded.blocks.filter(p=>p.role==='roof'&&/_(stairs|slab)\[/.test(p.state));
    assert.ok(tiles.length>10&&tiles.every(p=>p.state.startsWith('deepslate_tile_')));
    assert.ok(upgraded.blocks.some(p=>p.state==='sandstone'));
    assert.equal(upgraded.blocks.filter(b=>b.state==='dirt_path').length,3);
    assert.equal(upgraded.blocks.filter(b=>b.role==='interior'&&b.y===1).length,span===7?25:span===11?33:67);
    assert.ok(upgraded.blocks.some(b=>b.state.includes('part=head')));
    assert.ok(upgraded.blocks.some(b=>b.state.startsWith('chest[')));
    assert.ok(upgraded.blocks.some(b=>b.state.startsWith('furnace[')));
    assert.ok(plan.blocks.some(b=>b.state==='dark_oak_log'));
  }
});
