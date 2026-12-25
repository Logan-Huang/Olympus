import test from 'node:test';
import assert from 'node:assert/strict';
import { gunzipSync } from 'node:zlib';
import { astraSchematic, maxSchematicChars } from '../src/astra-schematic.js';
import { DrawingValidation, type DrawingIssue } from '../src/house-drawing.js';
import { prompt, type ReasoningInput } from '../src/reasoning.js';

const fixed={width:7,depth:7};
const cabin=['SCHEM 7 7 The Gatehouse','S=stone','S 0 0 0 6 3 6','air 1 1 1 5 2 5','air 2 1 0 2 2 0'];
const data=(...extras:string[])=>[...cabin,...extras,'END'].join('\n');
const rejected=(issue:DrawingIssue)=>(e:unknown)=>e instanceof DrawingValidation&&e.issue===issue;

test('a named 97 by 97 file can exceed the old height, cell and stroke limits',()=>{
  const file=astraSchematic([
    'SCHEM 97 97 Lantern Court','S=stone_bricks','P=spruce_log[axis=y]',
    'S 0 0 0 96 3 96','air 1 1 1 95 2 95','air 47 1 0 48 2 0',
    'stone 4 4 4 92 6 92',
    ...Array.from({length:110},(_,i)=>'lantern '+(5+i%55)+' 7 '+(5+Math.floor(i/55))),
    '@ 1 4 1 93 4 1 1 4 93 93 4 93','P 0 0 0 2 45 2','END',
  ].join('\r\n'),{width:97,depth:97});
  assert.equal(file.type,'schematic');
  const bytes=gunzipSync(Buffer.from(file.file,'base64'));
  assert.equal(bytes[0],10);
  for(const name of ['Schematic','Lantern Court','minecraft:spruce_log[axis=y]','minecraft:lantern'])
    assert.ok(bytes.includes(name));
  assert.ok(bytes.length>97*97*50);
});

test('matching doors open a room and state properties do not bypass supply accounting',()=>{
  const door=data('spruce_door[half=lower,facing=north] 2 1 0','spruce_door[half=upper,facing=north] 2 2 0');
  assert.equal(astraSchematic(door,fixed).type,'schematic');
  assert.throws(()=>astraSchematic(door.replace('half=upper','half=lower'),fixed),rejected('ENTRY'));
  const stock=new Map([['stone',Infinity],['spruce_log',1]]);
  const log='spruce_log[axis=x] 0 3 0';
  assert.equal(astraSchematic(data(log),fixed,undefined,stock).type,'schematic');
  assert.throws(()=>astraSchematic(data(log,'spruce_log[axis=y] 1 3 0'),fixed,undefined,stock),rejected('STOCK'));
  assert.throws(()=>astraSchematic(data(log),fixed,undefined,new Map([['stone',Infinity]])),rejected('MATERIAL'));
});

test('Studio accepts detailed greenhouse states and only offers the site materials for a mapped design',()=>{
  const details=['farmland[moisture=7]','water[level=0]','spruce_log[axis=y]','spruce_slab[type=top]',
    'wheat[age=7]','hopper[facing=down]','observer[facing=north]','redstone_wire[north=side,power=0]',
    'stone_brick_wall[east=low,up=true]','orange_bed[part=head,facing=north]','orange_bed[part=foot,facing=north]'];
  const file=astraSchematic(data(...details.map((id,i)=>id+' '+i%4+' 4 '+Math.floor(i/4))),fixed);
  const bytes=gunzipSync(Buffer.from(file.file,'base64'));
  for(const state of details) assert.ok(bytes.includes('minecraft:'+state));
  const input:ReasoningInput={task:'architecture',context:'{}',memories:[],studio:true,drawing:true,fixed};
  assert.match(prompt(input).system,/redstone_wire/);
  const mapped=(list:string)=>({...input,remoteContext:JSON.stringify({
    instruction:'Studio draft Custom 7x7 · House · Map 123 · Allowed '+list+' · Drawing',
  })});
  assert.doesNotMatch(prompt(mapped('stone spruce_stairs=2')).system,/redstone_wire/);
  assert.throws(()=>prompt(mapped('stone command_block')));
  assert.throws(()=>prompt(mapped('stone stone=1')));
});

test('rejects partial files, legacy JSON, unsafe text, invalid states and unbuildable files',()=>{
  for(const invalid of [data().slice(0,-4),JSON.stringify({type:'drawing',strokes:cabin}),
    data('S=sand'),data('import os'),data('/give @a diamond'),data('S -1 0 0'),data('END','../../plan')])
    assert.throws(()=>astraSchematic(invalid,fixed),rejected('FORMAT'));
  assert.throws(()=>astraSchematic(data('stone[axis=y] 1 1 1'),fixed),rejected('MATERIAL'));
  assert.throws(()=>astraSchematic(data('command_block 1 1 1'),fixed),rejected('MATERIAL'));
  assert.throws(()=>astraSchematic(data('@ 0 0 0 6 0 0','S 1 1 1'),fixed),rejected('BOUNDS'));
  assert.throws(()=>astraSchematic(data('S 1 6 1'),fixed),rejected('FLOATING'));
  assert.throws(()=>astraSchematic(data(),{...fixed,width:8}),rejected('SIZE'));
  assert.throws(()=>astraSchematic('SCHEM 97 97 Bad\nstone 0 0 0 96 5 96\nEND',{width:97,depth:97}),rejected('BUDGET'));
  assert.throws(()=>astraSchematic(' '.repeat(maxSchematicChars+1),fixed),rejected('BUDGET'));
});
