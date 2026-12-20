import assert from 'node:assert/strict';
import { test } from 'node:test';
import { archetypes, Concept, conceptCode, designConcept, parseConceptCode, readConcept, type Archetype } from '../src/studio/concept.ts';
import { composeConcept, conceptHouse } from '../src/studio/designer.ts';
import { designRequest, studioReceipt } from '../src/studio/architect.ts';
import { mesh } from '../src/studio/mesh.ts';
import { schematicBytes } from '../src/studio/schematic.ts';
import type { StudioBrief, StudioPlan } from '../src/studio/types.ts';

const base:StudioBrief={theme:'hearth',tower:'right',garden:'meadow',seed:1,facade:'clock',skyline:'grand'};
const castle='A giant castle with stone brick walls as the main theme';
const sizes=[[7,7],[9,9],[13,20],[20,13],[15,15],[11,24],[28,60],[60,28],[64,64]] as const;
const state=/^[a-z0-9_]+(?:\[[a-z0-9_]+=[a-z0-9_]+(?:,[a-z0-9_]+=[a-z0-9_]+)*\])?$/;
const passable=/^(?:[a-z_]*_door|[a-z_]*_fence_gate|[a-z_]*_carpet|short_grass|tall_grass|fern|large_fern|[a-z_]*_tulip|poppy|dandelion|allium|azure_bluet|oxeye_daisy|cornflower|lily_of_the_valley|peony|rose_bush|lilac|sunflower|torch|wall_torch|lantern|[a-z_]*_banner|[a-z_]*_wall_banner|[a-z_]*_pressure_plate|[a-z_]*_sapling|vine|pink_petals|wildflowers|leaf_litter|sweet_berry_bush|bush|firefly_bush|dead_bush|[a-z_]*_button|ladder|flower_pot|potted_[a-z_]+|moss_carpet|lily_pad)(?:\[|$)/;

function check(plan:StudioPlan, door:{x:number;y:number;z:number;w:number}, label:string) {
  const cells=new Map<string,string>();
  const key=(x:number,y:number,z:number)=>x+','+y+','+z;
  for(const b of plan.blocks) {
    assert.ok(b.x>=0&&b.y>=0&&b.z>=0&&b.x<plan.width&&b.y<plan.height&&b.z<plan.depth,label+' out of bounds');
    assert.match(b.state,state,label);
    assert.ok(!cells.has(key(b.x,b.y,b.z)),label+' duplicate cell');
    cells.set(key(b.x,b.y,b.z),b.state);
  }
  const get=(x:number,y:number,z:number)=>cells.get(key(x,y,z));
  // Everything rests on the ground through face-adjacent blocks.
  const seen=new Set<string>(), queue:[number,number,number][]=[];
  for(const b of plan.blocks) if(b.y===0) { seen.add(key(b.x,0,b.z)); queue.push([b.x,0,b.z]); }
  while(queue.length) {
    const [x,y,z]=queue.pop()!;
    for(const [dx,dy,dz] of [[1,0,0],[-1,0,0],[0,1,0],[0,-1,0],[0,0,1],[0,0,-1]] as const) {
      const k=key(x+dx,y+dy,z+dz);
      if(!seen.has(k)&&cells.has(k)) { seen.add(k); queue.push([x+dx,y+dy,z+dz]); }
    }
  }
  assert.equal(seen.size,cells.size,label+' has floating blocks');
  // Structural sanity: a real building, not just landscape.
  const walls=plan.blocks.filter(b=>b.role==='wall').length, roofs=plan.blocks.filter(b=>b.role==='roof').length;
  assert.ok(walls>=40,label+' walls '+walls);
  assert.ok(roofs>=4,label+' needs a roof or deck');
  assert.ok(plan.height>=5,label+' too low');
  // Support for hanging and standing details.
  for(const b of plan.blocks) {
    if(/^(?:soul_)?lantern\[/.test(b.state)) assert.ok(get(b.x,b.y+(b.state.includes('hanging=true')?1:-1),b.z),label+' unsupported lantern');
    if(b.state.includes('_bed[')&&b.state.includes('part=foot')) {
      const facing=/facing=(north|south|east|west)/.exec(b.state)![1]!;
      const [dx,dz]=({north:[0,-1],south:[0,1],east:[1,0],west:[-1,0]} as Record<string,[number,number]>)[facing]!;
      assert.equal(get(b.x+dx,b.y,b.z+dz),b.state.replace('part=foot','part=head'),label+' bed');
    }
    if(b.state.includes('_door[')&&b.state.includes('half=lower'))
      assert.equal(get(b.x,b.y+1,b.z),b.state.replace('half=lower','half=upper'),label+' door');
  }
  // The entrance is a door and someone can walk from it to the edge of the plot.
  assert.match(get(door.x,door.y,door.z)??'',/_door\[.*half=lower/,label+' entrance');
  const free=(x:number,y:number,z:number)=>{ const s=get(x,y,z); return !s||passable.test(s); };
  const stand=(x:number,z:number,near:number)=>{
    for(const y of [near,near-1,near+1]) if(y>=1&&free(x,y,z)&&free(x,y+1,z)&&!free(x,y-1,z)) return y;
    return undefined;
  };
  const start:[number,number,number]=[door.x,door.y,door.z];
  const walked=new Set([start[0]+','+start[2]]), open=[start];
  let reached=false;
  while(open.length&&!reached) {
    const [x,y,z]=open.shift()!;
    if(x===0||z===0||x===plan.width-1||z===plan.depth-1) reached=true;
    for(const [dx,dz] of [[0,-1],[1,0],[-1,0],[0,1]] as const) {
      const nx=x+dx, nz=z+dz;
      if(nx<0||nz<0||nx>=plan.width||nz>=plan.depth||walked.has(nx+','+nz)) continue;
      // Leave the house through the front of the door, never back through the wall it sits in.
      if(x===door.x&&z===door.z&&dz!==-1) continue;
      const ny=stand(nx,nz,y);
      if(ny===undefined) continue;
      walked.add(nx+','+nz); open.push([nx,ny,nz]);
    }
  }
  assert.ok(reached,label+' entrance is blocked');
  return cells;
}

test('the brief chooses the archetype, and a castle brief always makes a castle', () => {
  const cues:[string,Archetype][]=[[castle,'castle'],['A fortress with ramparts','castle'],['A stone keep on the hill','castle'],
    ['A wizard tower with a spire','tower_house'],['A cozy cottage','cottage'],['A grand manor','manor'],
    ['A Viking longhouse','longhouse'],['An alpine chalet','chalet'],['A courtyard house with an arcade','courtyard']];
  for(const [brief,archetype] of cues) assert.equal(readConcept(brief).archetype,archetype,brief);
  assert.equal(readConcept('not a castle, a cottage').archetype,'cottage');
  for(let seed=1;seed<=24;seed++) {
    const c=designConcept(castle,13,20,seed);
    assert.equal(c.archetype,'castle');
    assert.ok(c.features.includes('battlements'));
    assert.equal(c.ornament,'ornate');
  }
  const towers=designConcept('A castle with four round towers and a gatehouse',28,60,5);
  assert.equal(towers.towers,4);
  assert.ok(towers.features.includes('gatehouse'));
});

test('every archetype composes a valid, grounded, enterable and exportable design on every plot size', async () => {
  let checked=0;
  for(const [width,depth] of sizes) for(const archetype of archetypes) for(const seed of [3,41]) {
    const concept=designConcept('A '+archetype.replace('_',' ')+' home',width,depth,seed);
    const forced=Concept.parse({...concept,archetype});
    const label=archetype+' '+width+'x'+depth+' seed '+seed;
    const {plan,door}=composeConcept(forced,{...base,seed},width,depth,'spruce');
    assert.equal(plan.width,width);
    assert.equal(plan.depth,depth);
    check(plan,door,label);
    if(seed===3) assert.ok(mesh(plan).quads>0,label);
    checked++;
  }
  assert.equal(checked,sizes.length*archetypes.length*2);
  const large=conceptHouse(designConcept(castle,28,60,12),base,28,60,'spruce');
  const bytes=await schematicBytes(large);
  assert.ok(bytes.length>1000);
});

test('Generate varies structure, not only colour, and the same seed reproduces a design', () => {
  for(const [brief,width,depth] of [[castle,13,20],['A beautiful house',28,60],[castle,28,60],['A house',13,20]] as const) {
    const codes=new Set<string>(), footprints=new Set<string>(), palettes=new Set<string>(), roofs=new Set<string>(), kinds=new Set<string>();
    let previous:Concept|undefined;
    for(let seed=100;seed<112;seed++) {
      const concept=designConcept(brief,width,depth,seed,previous);
      if(previous) assert.notEqual(conceptCode(concept),conceptCode(previous),'consecutive repeat');
      previous=concept;
      const plan=conceptHouse(concept,{...base,seed},width,depth,'oak');
      codes.add(conceptCode(concept)); roofs.add(concept.roof); kinds.add(concept.archetype);
      footprints.add(plan.blocks.filter(b=>b.role!=='site'&&b.y===1).map(b=>b.x+':'+b.z).sort().join(' '));
      palettes.add([...new Set(plan.blocks.map(b=>b.state.split('[')[0]))].sort().join(' '));
    }
    const label=brief+' '+width+'x'+depth;
    assert.ok(codes.size>=8,label+' concepts '+codes.size);
    assert.ok(footprints.size>=10,label+' footprints '+footprints.size);
    assert.ok(palettes.size>=6,label+' block sets '+palettes.size);
    assert.ok(roofs.size>=3,label+' roofs '+roofs.size);
    if(brief.includes('castle')) assert.deepEqual([...kinds],['castle']);
    else assert.ok(kinds.size>=3,label+' archetypes '+[...kinds]);
  }
  const concept=designConcept(castle,13,20,7);
  assert.deepEqual(designConcept(castle,13,20,7),concept);
  assert.deepEqual(conceptHouse(concept,{...base,seed:7},13,20,'spruce'),conceptHouse(concept,{...base,seed:7},13,20,'spruce'));
  assert.notDeepEqual(conceptHouse(concept,{...base,seed:8},13,20,'spruce').blocks,conceptHouse(concept,{...base,seed:7},13,20,'spruce').blocks);
  assert.throws(()=>conceptHouse(concept,base,6,20,'spruce'),RangeError);
  assert.throws(()=>conceptHouse(concept,{...base,seed:1.5},13,20,'spruce'),RangeError);
});

test('large plots break into composed masses and named finishes win', () => {
  const plan=conceptHouse(designConcept(castle,28,60,12),base,28,60,'spruce');
  const walls=plan.blocks.filter(b=>b.role==='wall');
  const tallest=new Map<string,number>();
  for(const b of walls) tallest.set(b.x+':'+b.z,Math.max(tallest.get(b.x+':'+b.z)??0,b.y));
  assert.ok(new Set(tallest.values()).size>=4,'castle masses should differ in height');
  const brick=designConcept('A manor with stone brick walls',28,60,3);
  const finished=conceptHouse(brick,{...base,finish:{panel:'stone_bricks',tile:'mixed'}},28,60,'oak');
  assert.ok(finished.blocks.filter(b=>b.state.startsWith('stone_brick')).length>200);
});

test('facades have depth, masonry keeps stone roofs and large plots become designed grounds', () => {
  const wood=/^(?:oak|spruce|birch|jungle|acacia|dark_oak|mangrove|cherry|pale_oak|bamboo|crimson|warped)_(?:stairs|slab)/;
  for(const theme of ['hearth','tide','briar'] as const) for(const seed of [1,2,3,4]) {
    for(const text of [castle,'A wizard tower house']) {
      const plan=conceptHouse(designConcept(text,20,28,seed),{...base,theme,seed},20,28,'oak');
      assert.deepEqual(plan.blocks.filter(b=>b.role==='roof'&&wood.test(b.state)).map(b=>b.state),[],text+' '+theme+' '+seed);
    }
  }
  const manor=parseConceptCode('manor/single/gable/cone/3/0/tall/ornate/chimney')!;
  const plan=conceptHouse(manor,base,28,60,'oak');
  // A projecting plinth course, string courses between storeys and hoods over the windows.
  assert.ok(plan.blocks.some(b=>b.y===1&&b.role==='foundation'&&b.state.includes('_stairs')),'plinth course');
  assert.ok(plan.blocks.filter(b=>b.role==='detail'&&/_stairs\[.*half=top/.test(b.state)).length>=20,'string courses and hoods');
  // The front elevation steps in and out instead of standing in one plane.
  const front=new Map<string,number>();
  for(const b of plan.blocks) if(b.y>=2&&(b.role==='wall'||b.role==='detail')) front.set(b.x+':'+b.y,Math.min(front.get(b.x+':'+b.y)??99,b.z));
  assert.ok(new Set(front.values()).size>=4,'front planes');
  const lawn=/^(?:short_grass|poppy|.*_tulip|oxeye_daisy|dandelion|allium|cornflower|azure_bluet|blue_orchid)$/;
  for(const [w,d] of [[28,60],[40,40]] as const) for(const seed of [1,2,3]) {
    const big=conceptHouse(designConcept('A massive house',w,d,seed),{...base,seed},w,d,'oak');
    const columns=new Map<string,string[]>();
    for(const b of big.blocks) { const k=b.x+':'+b.z; const c=columns.get(k)??[]; c[b.y]=b.state.split('[')[0]!; columns.set(k,c); }
    const designed=[...columns.values()].filter(c=>c[0]!=='grass_block'||c.slice(1).some(s=>s&&!lawn.test(s))).length;
    assert.ok(designed>=.5*w*d,w+'x'+d+' seed '+seed+' designs '+designed+' of '+w*d);
  }
});

test('concept codes, the Astra envelope and the draft receipt stay closed', () => {
  const concept=designConcept(castle,13,20,9);
  const code=conceptCode(concept);
  assert.deepEqual(parseConceptCode(code),concept);
  for(const bad of [code+'/x',code.replace('castle','palace'),code.toUpperCase(),code.replace(/\/\d\//,'/9/'),'','castle'])
    assert.equal(parseConceptCode(bad),undefined,bad);
  const brief={...base,finish:{panel:'stone_bricks',tile:'mixed'}};
  const request=designRequest({width:13,depth:20},brief,castle,undefined,true,'spruce',{unlike:concept});
  assert.ok(request.message.startsWith('Studio draft Custom 13x20 · A giant castle'));
  assert.ok(request.message.endsWith(' · Current settings hearth right clock grand meadow timber spruce panel stone_bricks tile mixed · Concept unlike '+code));
  assert.ok(request.remaining>0);
  assert.doesNotMatch(request.message,/Map|\d{3,}/);
  assert.throws(()=>designRequest({width:13,depth:20},brief,castle,undefined,false,'spruce',{}));
  const receipt='Studio · briarwest · 13 × 20 · spruce · timber · twin · lavender · stone_bricks · mixed · concept '+code+'. Draft only in Design studio.';
  const parsed=studioReceipt(receipt,{width:13,depth:20},true);
  assert.deepEqual(parsed?.concept,concept);
  assert.equal(parsed?.theme,'briar');
  assert.equal(parsed?.tower,'left');
  assert.equal(studioReceipt(receipt.replace('. Draft only in Design studio.','. Review the survival preview in Projects.'),{width:13,depth:20}),undefined);
  assert.equal(studioReceipt(receipt.replace(code,code.replace('castle','palace')),{width:13,depth:20},true),undefined);
  assert.equal(studioReceipt(receipt.replace('13 × 20','20 × 13'),{width:13,depth:20},true),undefined);
  assert.equal(studioReceipt(receipt.replace(' · concept '+code,''),{width:13,depth:20},true)?.concept,undefined);
});

test('the largest plot designs stay well inside the 8 MiB blueprint library limit', async () => {
  for (const archetype of archetypes) {
    const concept={...designConcept(castle,64,64,11),archetype};
    const bytes=await schematicBytes(conceptHouse(concept,base,64,64,'spruce'));
    assert.ok(bytes.length<8*1024*1024,archetype+' '+bytes.length);
  }
});
