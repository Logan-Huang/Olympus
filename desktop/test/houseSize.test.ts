import {test} from 'node:test';
import assert from 'node:assert/strict';
import {Area,bounds,readAreas,writeAreas} from '../src/areas.ts';
import {HouseSchema,snapshot,worldScope,type Project} from '../src/data.ts';
import {areaCenter,areaSize,composedSide,containsPlot,dimensions,fieldsFor,footprint,matchingArea,modelSize,parseSize,
  previewBounds,selectPlot,studioSize,type PreviewArea} from '../src/houseSize.ts';
import {designRequest,studioReceipt} from '../src/studio/architect.ts';
import {placedBlocks,roomProgress} from '../src/roomProgress.ts';
import {customHouse} from '../src/studio/custom.ts';
import {schematicBytes} from '../src/studio/schematic.ts';
import {projectScene} from '../src/studio/projectPlan.ts';

const frame={
  version:1,timestamp:1,online:true,stopped:false,world:'Test',dimension:'minecraft:overworld',
  day:0,time:0,tps:0,mspt:0,heapMiB:0,maxHeapMiB:0,controller:'off',humans:[],agents:[],events:[],
  terrain:[],protectedAreas:[],
};
const brief={theme:'tide',tower:'right',garden:'rose',seed:827,facade:'clock',skyline:'grand',
  finish:{panel:'stone_bricks',tile:'cobblestone'}} as const;
const shapes=[{width:19,depth:34},{width:34,depth:19},{width:64,depth:64},{width:7,depth:8}];

test('saved districts preserve both axes of a custom house, including even spans across zero',()=>{
  for(const size of shapes) {
    const region=bounds({x:-28,z:-16},{x:-29+size.width,z:-17+size.depth});
    const focus=areaCenter(region);
    assert.deepEqual(footprint(focus,size),region);
    assert.deepEqual(areaSize(region),size);
    const town=Area.parse({...region,name:'Orchard',focus,plot:size,trails:[]});
    assert.deepEqual(readAreas(writeAreas([town])),[town]);
    const selected=selectPlot({...focus,size,name:town.name,area:region});
    assert.deepEqual(selected.span,size);
    assert.deepEqual(selected.center,{x:String(focus.x),z:String(focus.z)});
    assert.equal(containsPlot(region,footprint({...focus,z:focus.z+1},size)),false);
    assert.equal(Area.safeParse({...town,focus:{...focus,x:focus.x-1}}).success,false);
    assert.deepEqual(parseSize(fieldsFor(size)),size);
    assert.deepEqual(studioSize(size),size);
    const order={style:'tide',wood:'spruce',turns:0,...size};
    assert.equal(HouseSchema.safeParse(order).success,true);
    assert.equal(HouseSchema.safeParse({...order,turns:-1}).success,false);
  }
  // Astra draws up to 128 a side. Houses the server composes itself stay at 64.
  assert.deepEqual(parseSize({width:'128',depth:'96'}),{width:128,depth:96});
  assert.equal(parseSize({width:'128',depth:'96'},composedSide),undefined);
  assert.equal(HouseSchema.safeParse({style:'tide',wood:'spruce',turns:0,width:128,depth:96}).success,false);
  for(const span of [7,11,15] as const)assert.equal(studioSize(dimensions(span)),span);
  for(const invalid of ['6','129','-11','11.1','1e1','',' ']) {
    assert.equal(parseSize({width:invalid,depth:'12'}),undefined);
    assert.equal(parseSize({width:'12',depth:invalid}),undefined);
  }
});

test('custom plans and drafts keep timber, stone choices, size, and exact map center in their envelopes',()=>{
  for(const size of shapes) for(const draft of [true,false]) {
    const rows=Array(13).fill('0'.repeat(13));
    const envelope=designRequest(size,brief,'A bright hall',rows,draft,'spruce');
    assert.equal(envelope.message,'Studio '+(draft?'draft ':'')+'Custom '+size.width+'x'+size.depth+
      ' · A bright hall · Current settings tide right clock grand rose timber spruce panel stone_bricks tile cobblestone · Map '+rows.join(' '));
    assert.ok(envelope.remaining>0);
    const answer='Studio · tide · '+size.width+' × '+size.depth+' · spruce · clock · grand · rose · stone_bricks · cobblestone'+
      (draft?'. Draft only in Design studio.':'. Review the survival preview in Projects.');
    assert.equal(studioReceipt(answer,size,draft)?.wood,'spruce');
    assert.equal(studioReceipt(answer,size,!draft),undefined);
    assert.equal(studioReceipt(answer,{...size,depth:size.depth-1},draft),undefined);
  }
});

test('Projects receives a full 19 × 34 plan above 768 placements and cannot apply an approval to a different site',()=>{
  const size=shapes[0]!;
  const blocks=Array.from({length:2*size.width*size.depth},(_,i)=>{
    const y=Math.floor(i/(size.width*size.depth));
    return {x:i%size.width,z:Math.floor(i/size.width)%size.depth,y,item:'spruce_planks',state:'spruce_planks',role:y?'roof':'floor'};
  });
  const project={custom:true,name:'Tide house',status:'preview ready',workers:[],completed:0,total:blocks.length,blocks,materials:{spruce_planks:blocks.length}};
  const data=snapshot({...frame,project});
  const area:PreviewArea={world:worldScope(data),district:'Orchard',name:project.name,size,near:[-15,67,-18]};
  assert.deepEqual(modelSize(data.project!),size);
  assert.equal(projectScene(data.project!)?.plan.blocks.length,blocks.length);
  assert.equal(matchingArea(area,data),area);
  assert.deepEqual(previewBounds(area),bounds({x:-24,z:-34},{x:-6,z:-1}));
  assert.equal(matchingArea(area,{...data,world:'New'}),undefined);
  assert.equal(matchingArea({...area,size:shapes[1]!},data),undefined);
  assert.equal(matchingArea(area,{...data,project:{...project,status:'build'}}),undefined);
  assert.throws(()=>snapshot({...frame,project:{...project,custom:false}}));
  assert.throws(()=>snapshot({...frame,project:{...project,placedIndices:[0]}}));
  assert.throws(()=>snapshot({...frame,project:{...project,blocks:[blocks[1],...blocks.slice(1)]}}));
});

test('custom rooms track placed blocks, standard homes retain separate pending room and garden receipts',()=>{
  const blocks=['floor','floor','wall','furniture','furniture'].map((role,x)=>({
    role,item:x<3?'oak_planks':'chest',x,y:0,z:0,
  }));
  const project:Project={custom:true,name:'Tide house',status:'build',workers:[],completed:3,total:5,placedIndices:[1,2,3],blocks,materials:{}};
  const progress=roomProgress(project)!;
  assert.equal(progress.left,2);
  assert.deepEqual(progress.remaining,[['oak_planks',1],['chest',1]]);
  assert.deepEqual(progress.phases.map(row=>row.placed),[1,1]);
  assert.equal(roomProgress({...project,custom:false}),undefined);
  const shell={...project,custom:false,completed:5,status:'built house',targets:{floor:2,furniture:2,garden:2,trim:1},
    finishes:[{x:0,y:1,z:2,item:'oak_planks',role:'floor' as const,facing:'' as const}]};
  assert.equal(roomProgress(shell)?.left,3);
  assert.equal(roomProgress({...shell,room:{planned:5,installed:1}})?.left,5);
  assert.equal(roomProgress({...shell,room:{planned:4,installed:4}})?.left,1);
  assert.equal(roomProgress({...shell,room:{planned:4,installed:4}})?.grounds,true);
  assert.equal(roomProgress({...project,room:{planned:2,installed:2}})?.left,2);
  assert.deepEqual(placedBlocks(project),blocks.slice(1,4));
  assert.equal(placedBlocks({...project,completed:4}),undefined);
  assert.equal(placedBlocks({...project,placedIndices:[1,1,2]}),undefined);
  assert.equal(placedBlocks({...project,placedIndices:[1,3,5]}),undefined);
  assert.equal(placedBlocks({...project,status:'preview ready'}),undefined);
});

test('custom survival exports include full floors and exact selected timber at both orientations and maximum size',async()=>{
  for(const {width,depth} of shapes) {
    const plan=customHouse(brief,width,depth,'dark_oak');
    assert.equal(plan.width,width);
    assert.equal(plan.depth,depth);
    assert.equal(plan.blocks.filter(b=>b.y===0).length,width*depth);
    assert.ok(plan.blocks.some(b=>b.state==='dark_oak_planks'));
    assert.ok(plan.blocks.some(b=>b.role==='interior'));
    assert.ok((await schematicBytes(plan)).length>0);
  }
});
