import assert from 'node:assert/strict';
import { test } from 'node:test';
import { LaunchSchema, MaintenanceSchema, previewSignature, RulesSchema, WorkKind, WorkPlan, type Project } from '../src/data.ts';
import { previewGeometry, woodTone, workGroups } from '../src/building.ts';

const plan: Project = { name: 'Oak test', status: 'build', completed: 2, total: 5, workers: [], materials: {}, placedIndices: [1,3],
  blocks: [
    { x: 1, y: 0, z: 0, role: 'door', item: 'dark_oak_door' },
    { x: 1, y: -1, z: 0, role: 'foundation', item: 'dark_oak_planks' },
    { x: 0, y: 2, z: 0, role: 'roof', item: 'dark_oak_stairs' },
    { x: 2, y: 2, z: 3, role: 'roof', item: 'dark_oak_stairs' },
    { x: 1, y: 3, z: 1, role: 'roof', item: 'dark_oak_slab' },
  ] };

test('roof slopes follow the entrance through a full turn, with wood, layer and verification preserved', () => {
  for (const [turn, step] of ['east','south','west','north'].entries()) {
    const geometry=previewGeometry(plan, [], turn);
    assert.equal(geometry.pieces.find(p => p.role === 'roof' && !p.verified && p.y === 2)?.step, step);
    assert.equal(geometry.pieces.filter(p => p.verified).length, 2);
    assert.deepEqual(geometry.layers, [-1,0,2,3]);
    assert.equal(geometry.width, turn % 2 ? 4 : 3);
  }
  assert.equal(woodTone('dark_oak_slab'), woodTone('minecraft:dark_oak_stairs'));
  assert.notEqual(woodTone('dark_oak_slab'), woodTone('oak_slab'));
  assert.deepEqual(workGroups(plan).map(g => [g.count,g.total]), [[1,1],[0,1],[1,3]]);
  assert.deepEqual(workGroups({...plan,placedIndices:undefined}).map(g => g.count), [undefined,undefined,undefined]);
  const preview = { ...plan, status:'preview ready' };
  assert.notEqual(previewSignature(preview), previewSignature({...preview, terrainRotation: true}));
});

test('only observed, nearby unoccupied terrain appears when construction has an origin', () => {
  const terrain = [
    { x:101, y:63, z:200, block:'stone' }, // occupied by the foundation
    { x:100, y:63, z:200, block:'grass_block' },
    { x:101, y:69, z:203, block:'oak_leaves' },
    { x:20, y:63, z:190, block:'sand' },
  ];
  assert.equal(previewGeometry(plan,terrain,0).hasGround,false);
  for (const turn of [0,1,2,3]) {
    const site=previewGeometry({...plan, x:100,y:64,z:200},terrain,turn);
    assert.deepEqual(site.pieces.filter(p => p.role === 'terrain').map(p => p.item),['grass_block']);
  }
});

test('lodge roof keeps a raised central ridge and freestanding finials through four turns', () => {
  const lodge = { ...plan,name:'Forest lodge',blocks:[
    {x:0,y:0,z:0,item:'spruce_log',role:'post'},
    {x:14,y:0,z:8,item:'spruce_log',role:'post'},
    {x:5,y:5,z:0,item:'spruce_stairs',role:'roof'},
    {x:7,y:7,z:0,item:'spruce_fence',role:'railing'},
    {x:7,y:7,z:1,item:'spruce_slab',role:'roof'},
  ] };
  for (const [turn,step] of ['east','south','west','north'].entries()) {
    const view = previewGeometry(lodge,[],turn);
    assert.equal(view.width,turn%2 ? 9 : 15);
    assert.equal(view.pieces.find(p=>p.y===5)?.step,step);
    assert.deepEqual(view.pieces.find(p=>p.role==='railing')?.rails,{east:false,west:false,north:false,south:false});
  }
});

test('gallery cutaway hides the gable and chimney cap but keeps windows and stone sills in all views', () => {
  const gallery = { ...plan, blocks: [
    {x:0,y:0,z:0,role:'post',item:'birch_log'}, {x:10,y:2,z:6,role:'trim',item:'spruce_planks'},
    {x:1,y:0,z:6,role:'trim',item:'cobblestone'}, {x:1,y:5,z:6,role:'trim',item:'cobblestone'},
    {x:5,y:4,z:0,role:'post',item:'birch_log'}, {x:3,y:1,z:1,role:'window',item:'birch_fence'},
  ] };
  for (let turn=0;turn<4;turn++) {
    const { pieces } = previewGeometry(gallery, [], turn);
    assert.deepEqual(pieces.filter(p => !p.overhead).map(p => p.item).sort(), ['birch_fence','birch_log','cobblestone']);
  }
});

test('single-worker projects require valid absolute coordinates and a fixed workshop span', () => {
  const row = { agent:'Atlas',kind:'road',x:-5,y:-64,z:12,length:3,direction:'north' };
  for (const kind of WorkKind.options) assert.equal(WorkPlan.parse({...row,kind,length:['porch','balcony'].includes(kind) ? 5 : 3}).kind,kind);
  WorkPlan.parse({...row,kind:'porch',length:7});
  assert.throws(() => WorkPlan.parse({...row,kind:'porch',length:6}));
  for (const change of [{kind:'workshop',length:2},{direction:'here'},{length:13},{length:1.2},{x:30_000_000},
    {y:320},{kind:'road\nstop'},{agent:'@p'}]) assert.throws(() => WorkPlan.parse({...row,...change}));
});

test('world seeds round-trip exactly without imprecise JS numbers', () => {
  const rules = { revision:'a'.repeat(43), seed:'', maxPlayers:20, viewDistance:6, simulationDistance:5 };
  for (const seed of [null, '', '-9223372036854775808','9223372036854775807']) {
    assert.equal(RulesSchema.parse({...rules,seed}).seed, seed);
  }
  for (const change of [{seed:'9223372036854775808'}, {seed:'-9223372036854775809'}, {seed:3}, {seed:'1\nfoo'},
    {maxPlayers:0}, {viewDistance:33}, {simulationDistance:1}, {revision:'short'}, {serverIp:'0.0.0.0'}]) {
    assert.throws(() => RulesSchema.parse({...rules,...change}));
  }
});

test('retention needs at least three automatic copies and a startup threshold must be 10–50 ms', () => {
  const prefs = { backupOnStop:true,background:false };
  for (const keepAutomatic of [0,3,100]) MaintenanceSchema.parse({...prefs,keepAutomatic});
  for (const keepAutomatic of [1,2,3.5,101]) assert.throws(() => MaintenanceSchema.parse({...prefs,keepAutomatic}));
  const config = {model:null,profile:'balanced',performance:'auto'};
  for (const targetMspt of [10,38,50]) LaunchSchema.parse({...config,targetMspt});
  for (const targetMspt of [9,10.1,51]) assert.throws(() => LaunchSchema.parse({...config,targetMspt}));
});
