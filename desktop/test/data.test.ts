import assert from 'node:assert/strict';
import { test } from 'node:test';
import { suggestedCrew, activityLabel, appendSample, bytes, fresh, humanize, LaunchSchema, lifecycle, LocalModels, MaintenanceSchema, matchModel,
  position, snapshot, worldScope, worldTime } from '../src/data.ts';
import { colorOf, fit, labels, zoomAt } from '../src/mapMath.ts';

const offline = {
  version: 1, timestamp: 1_500_000, online: false, stopped: true, world: 'test', dimension: 'minecraft:overworld',
  day: 0, time: 0, tps: 0, mspt: 0, heapMiB: 0, maxHeapMiB: 0, controller: 'off', humans: [], agents: [],
  protectedAreas: [], terrain: [], events: [],
};
const member = {
  id: '030a57f3-e588-329f-b735-798aacfb8ff1', slot: 'Atlas', alias: 'Atlas',
  online: false, state: 'offline', combat: false,
};

test('a snapshot can contain an offline profile without coordinates, vitals or equipment', () => {
  const data = snapshot({ ...offline, agents: [member] });
  assert.equal(data.agents[0]?.health, undefined);
  assert.equal(data.project, undefined);
  assert.equal(fresh(data, data.timestamp), false);
});

test('a central leader keeps an addressed player in range and leaves the final choice editable', () => {
  const participant = (alias:string,x:number) => ({alias,slot:alias,online:true,state:'idle',health:20,
    dimension:'minecraft:overworld',x,y:70,z:0});
  const crew = [participant('Atlas',0),participant('Apollo',80),participant('Athena',20),participant('Hermes',40)];
  assert.deepEqual(suggestedCrew(crew,'Atlas'),['Athena','Atlas','Hermes','Apollo']);
  assert.deepEqual(suggestedCrew([...crew,{...participant('Ares',1),state:'gathering'}]),suggestedCrew(crew));
});

test('a house can rally a surface crew without sending a miner or a wounded helper', () => {
  const participant = (alias:string,x:number,y=75,health=20) => ({alias,slot:alias,online:true,state:'idle',health,
    dimension:'minecraft:overworld',x,y,z:0});
  const crew = [participant('Hades',10,10), participant('Ares',1,75,3), participant('Apollo',150),
    participant('Atlas',-42), participant('Athena',0), participant('Hermes',36)];
  const order = suggestedCrew(crew, 'Atlas', undefined, true);
  assert.deepEqual(order.slice(0,3), ['Athena','Atlas','Hermes']);
  assert.equal(new Set(order).size,crew.length);
});

test('idle periods describe real subgoals, replans and completions without hiding offline status', () => {
  const goal = { objective:'Mine diamonds', steps:['Gather wood','Craft tools'], current:1, progress:'4 logs', waiting:'' };
  const profile = { ...member, online:true, state:'idle', goal };
  assert.equal(activityLabel(snapshot({...offline,agents:[profile]}).agents[0]!), 'Next · Craft tools');
  assert.equal(activityLabel({...profile, goal:{...goal,waiting:'Path blocked'}}), 'Replanning · Path blocked');
  assert.equal(activityLabel({...profile, goal:{...goal,current:2}}), 'Complete · Mine diamonds');
  assert.equal(activityLabel({...profile, online:false}), 'Offline');
  for (const invalid of [{current:-1},{current:3},{steps:[]},{steps:Array(25).fill('item')}]) {
    assert.throws(() => snapshot({...offline,agents:[{...profile,goal:{...goal,...invalid}}]}));
  }
});

test('bounded large models preserve high roof layers and every distinct placement receipt', () => {
  const blocks = Array.from({length:768},(_,i)=>({x:i%16, y:Math.floor(i/96), z:Math.floor(i/16)%6,
    role:'roof', item:'oak_planks'}));
  const project = { name:'Roof test', workers:[],status:'done',materials:{},blocks,total:768,completed:768,
    placedIndices:blocks.map((_,i)=>i) };
  assert.equal(snapshot({...offline,project}).project?.blocks.at(-1)?.y,7);
  for (const change of [{blocks:[...blocks,blocks[0]]},{placedIndices:[767,767]},{placedIndices:[768]}]) {
    assert.throws(() => snapshot({...offline,project:{...project,...change}}));
  }
});

test('only a recent, online server can supply live data', () => {
  const data = snapshot({ ...offline, online: true });
  assert.equal(fresh(null, data.timestamp), false);
  assert.equal(fresh(data, data.timestamp + 12_000), true);
  assert.equal(fresh(data, data.timestamp + 12_001), false);
  assert.equal(fresh(data, data.timestamp - 60_000), false);
});

test('performance fields keep auto distinct from the effective profile and accept old snapshots', () => {
  assert.equal(snapshot(offline).activeTasks, undefined);
  const workload = { profile: 'auto', effectiveProfile: 'eco', loadedChunks: 234, activeTasks: 0, pathMillis: 8.23 };
  assert.deepEqual(snapshot({ ...offline, ...workload }), { ...offline, ...workload });
  for (const changes of [{ profile: 'script' }, { effectiveProfile: 'auto' }, { pathMillis: Infinity },
    { activeTasks: -1 }, { loadedChunks: 1.5 }]) {
    assert.throws(() => snapshot({ ...offline, ...changes }));
  }
});

test('local launch preferences exclude arbitrary routes, billing flags and invalid model selectors', () => {
  const defaults = { model: null, profile: 'balanced', performance: 'auto' };
  assert.deepEqual(LaunchSchema.parse(defaults), defaults);
  for (const model of ['small:latest', 'team/model-2.1:4b', 'installed_model']) {
    assert.equal(LaunchSchema.parse({ ...defaults, model }).model, model);
  }
  for (const model of ['', 'model-CLOUD', 'name:local', 'host/x/y', 'https://example', 'x\nstop', 'a'.repeat(129)]) {
    assert.throws(() => LaunchSchema.parse({ ...defaults, model }));
  }
  for (const changes of [{ provider: 'api' }, { acceptBilling: true }, { profile: 'auto' }, { performance: 3 }]) {
    assert.throws(() => LaunchSchema.parse({ ...defaults, ...changes }));
  }
});

test('local model lists use exact tags or implicit latest and enforce size bounds', () => {
  const models = LocalModels.parse(['small:latest', 'medium:4b']);
  assert.equal(matchModel(models, 'small'), 'small:latest');
  assert.equal(matchModel(models, 'medium'), undefined);
  assert.equal(matchModel(models, 'medium:4b'), 'medium:4b');
  assert.equal(matchModel(null, 'small'), undefined);
  for (const tags of [null, ['wrong:cloud'], Array(257).fill('installed:4b')]) {
    assert.throws(() => LocalModels.parse(tags));
  }
});

test('allows only known profile settings and bounded inventory', () => {
  const home = { x: 7, y: 20, z: 15, dimension: 'minecraft:overworld' };
  const result = snapshot({ ...offline, agents: [{ ...member, mode: 'assisted', priority: 'wood', home }] });
  assert.deepEqual(result.agents[0]?.home, home);
  for (const changes of [{ mode: 'auto' }, { priority: 'priority' }, { home: {} }, { alias: '/op' },
    { food: 21 }, { inventory: [{ slot: 3, count: -1, item: 'torch' }] }, { equipment: { feet: 'untrusted input' } }]) {
    assert.throws(() => snapshot({ ...offline, agents: [{ ...member, ...changes }] }));
  }
});

test('inventory slots, roster slots, and player IDs are unambiguous', () => {
  const torch = { item: 'torch', count: 2, slot: 35 };
  const read = (inventory: unknown) => snapshot({ ...offline, agents: [{ ...member, inventory }] });
  assert.equal(read([torch]).agents[0]?.inventory?.[0]?.slot, 35);
  assert.throws(() => read([{ ...torch, slot: 36 }]));
  assert.throws(() => read([torch, { ...torch, item: 'stone' }]));
  const other = { ...member, id: 'd8607d60-e8c9-3c92-b8cb-81f11076a976', slot: 'Athena', alias: 'Athena' };
  assert.throws(() => snapshot({ ...offline, agents: [member, { ...other, id: member.id }] }));
  assert.throws(() => snapshot({ ...offline, agents: [member, { ...other, slot: member.slot }] }));
});

test('snapshot history and map interactions follow world identity across refreshes', () => {
  const frame = snapshot({ ...offline, worldId: '099f59aa-b213-3acf-a8b9-2b42de59e123' });
  assert.equal(worldScope(frame), worldScope({ ...frame, timestamp: frame.timestamp + 1 }));
  assert.notEqual(worldScope(frame), worldScope({ ...frame, worldId: member.id }));
  assert.notEqual(worldScope(frame), worldScope({ ...frame, dimension: 'minecraft:the_end' }));
  assert.notEqual(worldScope(frame), worldScope(snapshot(offline)));
  assert.notEqual(worldScope(frame), worldScope(null));
});

test('declines malformed frames, duplicate profiles, pathological inputs and inverted protection boxes', () => {
  for (const candidate of [null, [], 'not json', { ...offline, version: 2 }, { ...offline, mspt: NaN },
    { ...offline, world: 'a\u0000b' }, { ...offline, time: 24_000 }, { ...offline, agents: [member, member] },
    { ...offline, terrain: Array(8193).fill({ x: 0, y: 0, z: 0, block: 'stone' }) },
    { ...offline, protectedAreas: [{ dimension: 'minecraft:overworld', minX: 1, maxX: 0, minY: 0, maxY: 0, minZ: 0, maxZ: 0 }] }]) {
    assert.throws(() => snapshot(candidate), /Invalid Olympus snapshot/);
  }
});

test('project rendering accepts only valid completion counts', () => {
  const project = { name: 'Shelter', status: 'survey', workers: ['Atlas'], completed: 0, total: 1,
    materials: { oak_door: 1 }, blocks: [{ x: 1, y: 0, z: 1, role: 'door', item: 'oak_door' }] };
  assert.equal(snapshot({ ...offline, project }).project?.blocks.length, 1);
  assert.throws(() => snapshot({ ...offline, project: { ...project, completed: 2 } }));
});

test('world clock uses the game’s 06:00 day boundary and block positions round down', () => {
  assert.equal(worldTime(0), '06:00');
  assert.equal(worldTime(6000), '12:00');
  assert.equal(worldTime(18_000), '00:00');
  assert.equal(worldTime(23_999), '05:59');
  assert.equal(position({ x: -1.25, y: 10.5, z: 7 }), '-2  10  7');
  assert.equal(position({}), '—');
  assert.equal(bytes(1024 ** 3), '1.0 GiB');
  assert.equal(bytes(1024 ** 4), '1.0 TiB');
  assert.equal(bytes(0), '0 B');
  assert.equal(humanize('minecraft:oak_planks'), 'Oak planks');
});

test('history rejects out-of-order values and drops readings beyond the current window', () => {
  const initial = [{ time: 15, tps: 20 }];
  assert.equal(appendSample(initial, { time: 15, tps: 12 }), initial);
  assert.equal(appendSample(initial, { time: 8 }), initial);
  assert.deepEqual(appendSample(initial, { time: 950_000, cpu: 10 }), [{ time: 950_000, cpu: 10 }]);
  const history = Array.from({ length: 900 }, (_, i) => ({ time: i }));
  assert.equal(appendSample(history, { time: 900 }).length, 900);
});

test('zoom preserves the cursor position, respects limits and handles empty views', () => {
  const view = fit([{ x: -9, z: 1 }, { x: 10, z: 9 }], 650, 350);
  const out = zoomAt(view, .5, 30, 52);
  assert.equal(view.x + 30 / view.zoom, out.x + 30 / out.zoom);
  assert.equal(view.z + 52 / view.zoom, out.z + 52 / out.zoom);
  assert.equal(zoomAt(view, 1e8).zoom, 96);
  assert.equal(zoomAt(view, 0).zoom, .125);
  assert.ok(fit([], 0, 0).zoom > 0);
  assert.equal(colorOf('water'), colorOf('minecraft:water'));
});

test('fifteen colocated agents retain distinct, readable labels', () => {
  const pins = Array.from({ length: 15 }, (_, index) => ({ x: 255, y: 155, alias: 'Agent' + index }));
  const result = labels(pins, 510, 310);
  assert.equal(result.length, 15);
  for (const [i, label] of result.entries()) {
    assert.ok(label.x >= label.width / 2 && label.x <= 510 - label.width / 2);
    for (const other of result.slice(i + 1)) {
      assert.ok(Math.abs(other.y - label.y) >= 22 || Math.abs(other.x - label.x) >= label.width);
    }
  }
});

test('the native installation must be ready and accepted on its own before startup', () => {
  const ready = { phase: 'stopped', packaged: true, controllerBuilt: true, eulaAccepted: true, prerequisiteError: null };
  assert.equal(lifecycle(ready, false).canStart, true);
  assert.equal(lifecycle(ready, false).canAccept, false);
  for (const installation of [null, { ...ready, controllerBuilt: false }, { ...ready, eulaAccepted: false },
    { ...ready, phase: 'external' }, { ...ready, prerequisiteError: 'Missing dependency' }]) {
    assert.equal(lifecycle(installation, false).canStart, false);
  }
  assert.equal(lifecycle(ready, true).canStart, false);
});

test('consent is only available for a stopped unaccepted package', () => {
  const freshInstall = { phase: 'stopped', packaged: true, controllerBuilt: true, eulaAccepted: false, prerequisiteError: null };
  assert.equal(lifecycle(freshInstall, false).canAccept, true);
  assert.equal(lifecycle(freshInstall, false).needsSetup, true);
  assert.equal(lifecycle(freshInstall, true).canAccept, false);
  for (const overrides of [{ packaged: false }, { eulaAccepted: true }, { phase: 'running' }, { phase: 'external' }]) {
    assert.equal(lifecycle({ ...freshInstall, ...overrides }, false).canAccept, false);
  }
});

test('launch edits require a stopped server and no operation or imported file', () => {
  const installation = { phase: 'stopped', packaged: true, controllerBuilt: true, eulaAccepted: false, prerequisiteError: null };
  assert.equal(lifecycle(installation, false).canConfigure, true);
  assert.equal(lifecycle(installation, true).canConfigure, false);
  for (const phase of ['starting', 'running', 'external', 'stopping']) {
    assert.equal(lifecycle({ ...installation, phase }, false).canConfigure, false);
  }
});

test('telemetry faults preserve stop controls only for the managed process', () => {
  const host = { phase: 'running', packaged: true, controllerBuilt: true, eulaAccepted: true, prerequisiteError: null };
  const degraded = lifecycle(host, false, true);
  assert.ok(degraded.canStop && degraded.canHalt);
  assert.equal(lifecycle(host, true, true).canHalt, false);
  assert.equal(lifecycle({ ...host, phase: 'external' }, false, true).canStop, false);
  const stopped = lifecycle({ ...host, phase: 'stopped' }, false, true);
  assert.ok(!stopped.canHalt && !stopped.canStart && !stopped.canBackup && !stopped.canConfigure);
});

test('maintenance preferences require two explicit boolean values and exclude unrelated settings', () => {
  const settings = { backupOnStop: true, background: false };
  assert.deepEqual(MaintenanceSchema.parse(settings), settings);
  for (const value of [{}, { backupOnStop: true }, { ...settings, background: 1 },
    { ...settings, backupOnStop: 'true' }, { ...settings, eulaAccepted: true }]) {
    assert.throws(() => MaintenanceSchema.parse(value));
  }
});

test('settlement archive and pending queue are optional and bounded', () => {
  const building={ name:'Nordic house', x:-16, y:72, z:300, width:5, depth:7, workers:['Atlas','Athena','Hermes'],blocks:129 };
  const data=snapshot({...offline,buildings:[building],expansion:3});
  assert.deepEqual(data.buildings,[building]);
  assert.equal(data.expansion,3);
  for(const value of [{buildings:Array(33).fill(building)},{buildings:[{...building,width:-1}]},{expansion:6},{expansion:-1}]) {
    assert.throws(()=>snapshot({...offline,...value}));
  }
});
