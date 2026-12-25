import { test } from 'node:test';
import assert from 'node:assert/strict';
import { designTitle, matchingReview, reviewedShape, studioHandoff, type StudioReview } from '../src/studioHandoff.ts';
import {constructionCrew,houseVolunteers} from '../src/district.ts';
import type {Profile} from '../src/data.ts';
import { previewOutcome } from '../src/blueprintImport.ts';
import { modelSize } from '../src/houseSize.ts';
import type { Project } from '../src/data.ts';

const project = (status: string, name = 'Hearth house') =>
  ({ name, status, workers: ['Atlas'], completed: 7, total: 188, blocks: [], materials: {} }) as unknown as Project;

test('Frostridge Hall keeps its exact schematic and location in Projects', () => {
  const file='Studio-Frostridge-Hall.schem', name='Frostridge Hall';
  const plan={name,width:20,height:20,depth:14,blocks:[{x:0,y:0,z:0,state:'stone',role:'wall' as const}]};
  const area:StudioReview['area']={world:'town',name,size:{width:20,depth:14},near:[-32,96,9],district:'Big House'};
  const request={file,world:'town',session:1,plan,area};
  const report={name:file,width:20,length:14,height:20,blocks:1};
  const hall={...project('preview ready',name),schematic:report} as Project;
  assert.equal(matchingReview(request,hall,'town',1)?.area,area);
  assert.deepEqual(modelSize(hall),area.size);
  assert.equal(matchingReview(request,project('preview ready','Tide house'),'town',1),undefined);
  assert.equal(matchingReview(request,hall,'town',2),undefined);
  assert.equal(matchingReview(request,hall,'other',1),undefined);
  assert.equal(matchingReview({...request,file:'Other.schem'},hall,'town',1),undefined);
  assert.equal(previewOutcome({file,since:1,session:1},{project:hall,timestamp:2,events:[]},1,3)?.kind,'ready');
});

test('Studio files read as the design name', () => {
  assert.equal(designTitle('Studio-Emberridge-Cottage.schem'), 'Emberridge Cottage');
  assert.equal(designTitle('Studio-Astra-Winter-Spruce-House.schem'), 'Winter Spruce House');
  assert.equal(designTitle('Tower.litematic'), 'Tower');
  assert.equal(designTitle('Studio-.schem'), 'Studio-.schem');
});

test('Reopened server previews decode states in XZY order even with no placement list',()=>{
  const drawing={palette:['stone','oak_door[half=upper]'],cells:[0,0,5599,1]};
  const schematic={drawing,width:20,length:14,height:20,blocks:2};
  const p={...project('preview ready','Frostridge Hall'),schematic} as Project;
  assert.deepEqual(reviewedShape(p)?.blocks[1],{x:19,y:19,z:13,state:drawing.palette[1],role:'detail'});
  drawing.cells[2]=5600;
  assert.equal(reviewedShape(p),undefined);
});
test('House invitations include every available local resident',()=>{
  const profiles=Array.from({length:15},(_,x)=>({alias:'Agent'+x,online:true,dimension:'minecraft:overworld',
    health:20,state:'idle',x,y:90,z:0} as Profile));
  assert.equal(houseVolunteers(profiles,[4,90,0]).length,15);
  assert.equal(houseVolunteers(profiles,[110,90,0]).length,1);
});

test('Build in survival previews at once when nothing is being built', () => {
  assert.deepEqual(studioHandoff(null, true, false), { kind: 'preview' });
  assert.deepEqual(studioHandoff(project('halted by Apollo failed'), true, false), { kind: 'preview' });
  assert.deepEqual(studioHandoff(project('preview ready'), true, false), { kind: 'preview' });
});

test('A new preview preserves the active project and its receipt count', () => {
  const active=project('build');
  assert.deepEqual(studioHandoff(active,true,false),{kind:'preview'});
  assert.equal(active.name,'Hearth house');
  assert.equal(active.completed,7);
});

test('An owner can select distant, busy or assigned residents while suggestions prefer free hands',()=>{
  const profiles=['Atlas','Hera','Orion','Iris','Apollo','Ares'].map((alias,i)=>({
    alias,online:i!==5,state:i===4?'stopped':i===0?'mining':'idle',x:i===0?1200:i,y:90,z:0,
    dimension:i===3?'minecraft:the_nether':'minecraft:overworld'
  } as Profile));
  const data={construction:[{workers:['Hera']}]} as unknown as import('../src/data.ts').Snapshot;
  assert.deepEqual(constructionCrew(data,profiles,[0,90,0]),['Orion','Atlas','Iris','Hera']);
  assert.equal(constructionCrew(data,profiles,undefined,'Hera')[0],'Hera');
});

test('A stopped server or pending check waits', () => {
  assert.equal(studioHandoff(project('build'), false, false).kind, 'wait');
  assert.equal(studioHandoff(null, true, true).kind, 'wait');
});
