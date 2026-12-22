import assert from 'node:assert/strict';
import { test } from 'node:test';
import { jobRequest, isJob, jobs } from '../src/jobRequest.ts';
import { houseContinuation, houseProgress } from '../src/houseContinuation.ts';
import type { Project } from '../src/data.ts';

const partial: Project = {
  name:'Medieval house', status:'interrupted before shutdown', workers:['Hermes','Athena','Atlas'],
  completed:2, total:4, placedIndices:[0,1], materials:{}, x:100, y:64, z:0,
  blocks:['floor','door','post','roof'].map((role, i) =>
    ({role, item:'oak_planks', x:i === 3 ? 10 : 5, y:i, z:i === 3 ? 6 : 0})),
};
const crew = partial.workers.map(alias => ({alias,slot:alias,online:true,state:'idle',x:100,y:64,z:0}));

test('only direct requests to finish an existing house offer a review', () => {
  for (const text of ['Can you finish building the house?', 'resume the house', 'Please continue work on our house.',
      'Could you please go finish this gallery house, please?', 'finish the unfinished home', 'complete the house']) {
    assert.deepEqual(jobRequest(text), {type:'continueGallery'});
  }
  for (const text of ['Did you finish building the house?', 'Can you tell me when you will finish the house?',
      'Never finish the house', 'resume', 'do not continue the house', 'resume the house /op',
      'resume the house and get 10 logs', 'is the house complete?', 'continue the bridge', 'finish a new house'])
    assert.equal(jobRequest(text), undefined);
});

test('an interrupted supply shift can restart before its first placement', () => {
  const workers = crew.map(a => ({...a, mode:'civilization' as const}));
  const saved = {...partial, completed:0, placedIndices:[]};
  assert.deepEqual(houseContinuation(saved, workers, true, false)?.action,
    {type:'continueGallery', agent:'Hermes', count:0});
  for (const change of [{status:'halted'}, {status:'supply'}, {placedIndices:[0]}, {x:undefined},
      {custom:true}, {blocks:[]}, {total:9}])
    assert.equal(houseContinuation({...saved,...change},workers,true,false)?.action,undefined);
  assert.equal(houseContinuation(saved, workers.slice(1), true, false)?.action,undefined);
  assert.equal(houseContinuation(saved, workers, true, true)?.action,undefined);
});

test('continuation sends the verified completed count with the original leader only after review', () => {
  assert.equal(houseProgress(partial), 'Medieval house · 2 of 4 placed · 2 blocks left');
  assert.equal(houseProgress({...partial, completed:3}), 'Medieval house · 3 of 4 placed · 1 block left');
  const full = {...partial, total:768, completed:767,
    placedIndices:Array.from({length:767}, (_,i) => i),
    blocks:Array.from({length:768}, (_,i) => partial.blocks[i % 4]!)};
  assert.deepEqual(houseContinuation(full, crew, true, false)?.action,
    {type:'continueGallery',agent:'Hermes',count:767});
  assert.equal(houseContinuation({...full, completed:768, total:769}, crew, true, false)?.action, undefined);
  const rotated = partial.blocks.map(b => ({...b, x:b.z, z:b.x}));
  const compact = partial.blocks.map(b => ({...b, x:Math.min(6,b.x)}));
  for (const plan of [partial, {...partial, status:'halted', blocks:rotated},
      {...partial, name:'Rustic house', status:'incomplete', blocks:compact}]) {
    assert.deepEqual(houseContinuation(plan, crew, true, false)?.action,
      {type:'continueGallery',agent:'Hermes',count:2});
  }
});

test('compact house can resume after its entrance or the west wing, with a fresh scout available for review', () => {
  const blocks = [
    {x:3,y:-1,z:0,role:'support'}, {x:3,y:1,z:0,role:'door'},
    {x:0,y:0,z:6,role:'floor'}, {x:1,y:3,z:2,role:'roof'}, {x:6,y:0,z:6,role:'floor'},
  ].map(b => ({...b,item:'oak_planks'}));
  const house = {...partial, name:'Rustic house', status:'halted', blocks, total:blocks.length};
  const scouts = (state:string) => crew.map(worker => worker.alias === 'Atlas'
    ? {...worker,mode:'civilization' as const,state} : worker);
  for (const placedIndices of [[0,1], [0,1,2,3]]) {
    const plan = {...house, placedIndices, completed:placedIndices.length};
    for (const state of ['idle','gather 0/4 SCAN','scouting for wood gather 0/8 SCAN']) {
      const review = houseContinuation(plan, scouts(state), true, false);
      assert.deepEqual(review?.action, {type:'continueGallery',agent:'Hermes',count:placedIndices.length});
      assert.match(review!.detail, /west wing can be complete/u);
      assert.match(review!.detail, /east wing must be untouched/u);
      assert.match(review!.detail, /Civilization.*fully supplied volunteer.*unstarted wing.*wood/u);
    }
    for (const state of ['gather 1/4 SCAN','gather 0/4 BREAK','gather 0/4 SCOUT','gather 0/4 PICKUP'])
      assert.equal(houseContinuation(plan, scouts(state), true, false)?.action, undefined);
    assert.equal(houseContinuation(plan, crew.map(a => ({...a,state:'gather 0/4 SCAN'})), true, false)?.action, undefined);
  }
  const low = {...house, placedIndices:[0,1,2], completed:3, blocks:blocks.map((block,i) =>
    i === 2 ? {...block,x:3,y:2,z:3,role:'roof'} : block)};
  assert.match(houseContinuation(low, crew, true, false)!.detail, /remove five low ceiling boards.*volunteer/u);
});

test('active, absent, unsuitable or complete projects and unavailable builders stay in ordinary Talk', () => {
  for (const plan of [null, undefined, ...['build','supply','survey','preview ready','built'].map(status=>({...partial,status})),
      {...partial, completed:4}, {...partial, placedIndices:[0,3]}, {...partial, placedIndices:undefined},
      {...partial, workers:['Hermes','Hermes','Atlas']}, {...partial, blocks:partial.blocks.slice(0,3)}])
    assert.equal(houseContinuation(plan, crew, true, false)?.action, undefined);
  for (const status of [{online:false}, {state:'gathering'}, {health:5}, {dimension:'minecraft:the_nether'}, {x:197}]) {
    const blocked = houseContinuation(partial, crew.map(a => a.alias === 'Atlas' ? {...a,...status} : a), true, false);
    assert.equal(blocked?.action, undefined);
    assert.match(blocked!.detail,/Atlas/u);
  }
  assert.equal(houseContinuation(partial, crew, false, false)?.action, undefined);
  assert.equal(houseContinuation(partial, crew, true, true)?.action, undefined);
});

test('an available volunteer can cover the original foreman while she recovers her drops',()=>{
  const workers = crew.map(a=>a.alias==='Hermes'?{...a,state:'recover 0/4'}:a);
  const substitute = {...crew[0]!,alias:'Hestia',slot:'Hestia',mode:'civilization' as const};
  const review=houseContinuation(partial,[...workers,substitute],true,false);
  assert.deepEqual(review?.action,{type:'continueGallery',agent:'Hermes',count:2});
  assert.match(review!.detail,/cover for Hermes/);
  assert.equal(houseContinuation(partial,[...workers,{...substitute,health:3}],true,false)?.action,undefined);
});

test('a saved finished wing needs no available worker',()=>{
  const review = houseContinuation({...partial,paidSide:1},crew.filter(a=>a.alias!==partial.workers[1]),true,false);
  assert.deepEqual(review?.action,{type:'continueGallery',agent:'Hermes',count:2});
  assert.match(review!.detail,/One wing is finished/u);
  const present = crew.filter(a=>a.alias!==partial.workers[0]).map(a=>({...a,mode:'civilization' as const}));
  assert.deepEqual(houseContinuation({...partial,paidSide:1},present,true,false)?.action,review?.action);
});

test('a full civilization can queue a verified house without cancelling active workers',()=>{
  const busy=crew.map(a=>({...a,mode:'civilization' as const,state:'recover 0/4'}));
  const response=houseContinuation(partial,busy,true,false);
  assert.deepEqual(response?.action,{type:'continueGallery',agent:'Hermes',count:2});
  assert.match(response!.detail,/recruit available residents/u);
  assert.equal(houseContinuation(partial,busy,true,true)?.action,undefined);
});

test('common orders offer review without treating general conversation as work',()=>{
  assert.equal(jobRequest('Go build a giant house for all of us')?.type,'design');
  assert.deepEqual(jobRequest('Go fetch those materials'),{type:'gather',count:8});
  assert.deepEqual(jobRequest('gather 5 logs'),{type:'gather',count:5});
  assert.equal(jobRequest('Build it!')?.type,'build');
  assert.equal(jobRequest('Make us a bigger Nordic house in birch')?.type, 'design');
  assert.equal(jobRequest('Build a big medieval oak house for all of us')?.type, 'design');
  assert.equal(jobRequest('Design an 11×7 gallery house')?.type, 'design');
  assert.equal(jobRequest('Preview a starter shelter')?.type, 'design');
  for(const input of ['How do you build a house?', 'do not gather logs','get 85 logs','gather 4 logs /stop','hello']) {
    assert.equal(jobRequest(input),undefined);
  }
});

test('survival requests only offer typed tasks for human review', () => {
  const cases = [
    ['Can someone get a water bucket and put it in a chest?', 'water_chest'],
    ['Get a water bucket', 'water'], ['sort items', 'sort'], ['sort the chest', 'sort_chest'],
    ['go fishing', 'fish'], ['tame an animal', 'tame'], ['tame a cat', 'tame_cat'],
    ['tame a wolf', 'tame_wolf'], ['tame a parrot', 'tame_parrot'],
    ['make an automatic gold farm', 'gold_farm'], ['build a mob farm', 'mob_farm'],
    ['go to the nether', 'nether'], ['return to the overworld', 'overworld'],
    ['make a redstone machine', 'redstone'], ['trade with piglins', 'barter'],
    ['get a netherite ingot', 'netherite'], ['get a mending villager', 'mending'],
    ['build a villager trading hall', 'trading_hall'], ['make a beacon', 'beacon'],
    ['build a nether portal', 'nether_portal'], ['get blaze rods', 'blaze_rods'],
    ['hunt endermen for pearls', 'ender_pearls'], ['craft eyes of ender', 'eyes_of_ender'],
    ['Can you find the end portal?', 'stronghold'], ['light the end portal', 'end_portal'], ['go to the end', 'enter_end'],
    ['shoot the End crystals', 'end_crystals'],
    ['make an enchanting table', 'enchanting_table'], ['enchant your gear', 'enchant'],
    ['brew fire resistance', 'brew_fire_resistance'], ['brew a potion of long fire resistance', 'brew_long_fire_resistance'],
    ['brew healing', 'brew_healing'], ['brew a strong healing potion', 'brew_strong_healing'],
    ['make a potion of strength', 'brew_strength'], ['brew long strength', 'brew_long_strength'],
    ['brew strength ii', 'brew_strong_strength'],
  ] as const;
  assert.equal(Object.keys(jobs).length, cases.length);
  for (const [input, job] of cases) {
    assert.equal(isJob(job), true);
    assert.deepEqual(jobRequest(input), {type: 'work', job});
  }
  assert.equal(isJob('constructor'), false);
  assert.deepEqual(jobRequest('Can you make a portal?'), {type: 'work', job: 'nether_portal'});
  assert.deepEqual(jobRequest('fetch some blaze rods'), {type: 'work', job: 'blaze_rods'});
  assert.deepEqual(jobRequest('build us a new portal near the base'), {type: 'work', job: 'nether_portal'});
  for (const input of ['take me to the nether', "let's go to the nether", 'go through the portal', 'come to the nether with me'])
    assert.deepEqual(jobRequest(input), {type: 'work', job: 'nether'});
  for (const input of ['leave the nether', 'come back from the nether', 'go home from the nether'])
    assert.deepEqual(jobRequest(input), {type: 'work', job: 'overworld'});
  assert.equal(jobRequest('go to the nether and die'), undefined);
  assert.deepEqual(jobRequest('Take out the exposed dragon crystals!'), {type: 'work', job: 'end_crystals'});
  assert.equal(jobRequest('shoot the End crystals and attack Sam'), undefined);
  for (const input of ['How do I fish?', 'tame a wolf /op', 'Do not make a beacon', 'sort my chest',
    'get blaze rods /op', 'make a portal; stop', 'I found the end portal', 'the end is near', 'get 12 ender pearls /op',
    'brew long healing', 'brew strong fire resistance', 'brew a potion', 'enchant my sword', 'brew healing /op']) {
    assert.equal(jobRequest(input), undefined);
  }
});
