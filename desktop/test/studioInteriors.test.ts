import assert from 'node:assert/strict';
import { test } from 'node:test';
import { archetypes, Concept, conceptCode, designConcept, floorPatterns, maxConceptCode, palettes, parseConceptCode, readConcept,
  roomKits, shellCode, type Archetype } from '../src/studio/concept.ts';
import { checkedConcept, composeConcept, conceptHouse, DesignCheckError } from '../src/studio/designer.ts';
import { auditPlan } from '../src/studio/audit.ts';
import type { StudioBrief, StudioPlan } from '../src/studio/types.ts';

const themes=['hearth','tide','briar'] as const;
const sizes=[[7,7],[9,9],[13,13],[13,20],[20,13],[18,26],[24,24],[28,40]] as const;
const brief=(theme:StudioBrief['theme'],seed:number):StudioBrief=>({theme,tower:seed%2?'left':'right',garden:'rose',seed});
const forced=(archetype:Archetype,w:number,d:number,seed:number)=>Concept.parse({...designConcept('A '+archetype.replace('_',' ')+' home',w,d,seed),archetype});
// Every design the tests compose, once: archetype × size × theme × two seeds.
const designs=archetypes.flatMap(archetype=>sizes.flatMap(([w,d])=>themes.flatMap(theme=>[5,29].map(seed=>{
  const concept=forced(archetype,w,d,seed);
  return {label:conceptCode(concept)+' '+w+'x'+d+' '+theme+' '+seed,concept,w,d,...composeConcept(concept,brief(theme,seed),w,d,'spruce')};
}))));
const survival=/^(?:[a-z_]+_(?:planks|log|wood|stem|hyphae|block|slab|stairs|fence|fence_gate|trapdoor|door|carpet|bed|banner|wall_banner|wall|concrete|terracotta|pressure_plate|bricks)|bookshelf|barrel|chest|crafting_table|cartography_table|furnace|smoker|composter|campfire|lantern|iron_chain|wall_torch|ladder|moss_block|flowering_azalea|azalea|fern|poppy|allium|oxeye_daisy|cornflower|lily_pad|water|smooth_quartz|polished_[a-z_]+|prismarine_bricks|bricks|potted_[a-z_]+|white_terracotta|terracotta)$/;

test('every composed design has a reachable bed, clear doors and a walk from the street to every door and doorway', () => {
  assert.ok(designs.length>=300);
  for(const d of designs) {
    assert.deepEqual(d.audit.problems,[],d.label);
    assert.ok(d.audit.reachableBeds>=1,d.label+' bed');
    assert.ok(d.facts.entrance.length>=1,d.label+' entrance');
    assert.equal(d.audit.blocked.length,0,d.label);
    assert.equal(d.audit.unreachable.length,0,d.label);
    // Both halves of every bed rest on a floor.
    for(const b of d.plan.blocks) if(b.state.includes('_bed[')) assert.ok(d.plan.blocks.some(o=>o.x===b.x&&o.z===b.z&&o.y===b.y-1),d.label+' bed floor');
  }
});

test('outbuildings face an open yard joined to the street, and the yard is paved to their door', () => {
  let annexes=0;
  for(const d of designs) {
    const cells=new Map(d.plan.blocks.map(b=>[b.x+','+b.y+','+b.z,b.state]));
    for(const b of d.plan.blocks) {
      if(!/_door\[.*half=lower/.test(b.state)||b.y!==1) continue;
      const f=/facing=(north|south|east|west)/.exec(b.state)![1]!;
      const [dx,dz]=({north:[0,-1],south:[0,1],east:[1,0],west:[-1,0]} as Record<string,[number,number]>)[f]!;
      for(const s of [1,-1]) for(const y of [1,2]) {
        const at=cells.get((b.x+dx*s)+','+y+','+(b.z+dz*s))??'';
        assert.ok(!at||/_carpet|_pressure_plate/.test(at),d.label+' door side '+at);
      }
    }
    if(d.concept.massing==='cluster') annexes++;
  }
  assert.ok(annexes>=20,'cluster designs '+annexes);
});

test('rooms are furnished from closed kits: measurable density, variety, patterned floors and a feature in every main room', () => {
  let rooms=0, area=0, furnished=0, mains=0;
  for(const d of designs) {
    const main=d.audit.rooms.filter(r=>r.main);
    assert.equal(main.length,1,d.label+' one main room');
    for(const r of d.audit.rooms) {
      if(r.kind==='hall') continue;
      rooms++; area+=r.area; furnished+=r.furnished;
      assert.ok(r.density>=0.15,d.label+' '+r.label+' density '+r.density.toFixed(2));
      assert.ok(r.types>=6,d.label+' '+r.label+' types '+r.types);
      assert.ok(r.lights>=1,d.label+' '+r.label+' unlit');
      const fact=d.facts.rooms.find(f=>f.label===r.label)!;
      if(r.area>=12&&Math.min(fact.x1-fact.x0,fact.z1-fact.z0)>=2) assert.ok(r.floors>=2,d.label+' '+r.label+' plain floor');
      if(r.main) { mains++; assert.ok(r.features.length>=1,d.label+' main room has no feature piece'); }
    }
  }
  assert.ok(furnished/area>=0.35,'furnished cells per room area '+(furnished/area).toFixed(3));
  assert.ok(rooms>=600&&mains===designs.length);
});

test('outside: window boxes, lit paths and a light at nearly every ground door', () => {
  let doors=0, lit=0, lights=0, decor=0;
  for(const d of designs) {
    doors+=d.audit.exterior.groundDoors; lit+=d.audit.exterior.doorLights;
    lights+=d.audit.exterior.lights; decor+=d.audit.exterior.decor;
    // The front door is always lit.
    const front=d.door;
    assert.ok(d.plan.blocks.some(b=>b.role!=='interior'&&/^(?:lantern|wall_torch)/.test(b.state)&&Math.abs(b.x-front.x)<=3&&Math.abs(b.z-front.z)<=3),d.label+' front door unlit');
  }
  assert.ok(lit/doors>=0.95,'lit ground doors '+lit+'/'+doors);
  assert.ok(lights/designs.length>=3,'outside lights per design '+(lights/designs.length).toFixed(1));
  assert.ok(decor/designs.length>=25,'outside decoration per design '+(decor/designs.length).toFixed(1));
});

test('projecting stonework has a foundation that survives grass decay', () => {
  for(const d of designs) {
    const lawn=new Set(d.plan.blocks.filter(b=>b.y===0&&b.state==='grass_block').map(b=>b.x+64*b.z));
    for(const b of d.plan.blocks) if(b.y===1&&/^(?:cobblestone|stone_bricks|bricks|\w+_planks)$/.test(b.state))
      assert.ok(!lawn.has(b.x+64*b.z),d.label+' grass below '+b.state);
  }
});

test('interiors use only survival blocks from the closed kits', () => {
  const seen=new Set<string>();
  for(const d of designs) for(const b of d.plan.blocks) if(b.role==='interior') seen.add(b.state.split('[')[0]!);
  for(const n of seen) assert.match(n,survival,n);
  // Slabs and stairs take the singular: brick_slab, never bricks_slab (checked against the 26.4 registry by VerifyStudio).
  for(const n of seen) assert.doesNotMatch(n,/(?:bricks|planks|tiles)_(?:slab|stairs|wall)$/,n);
  assert.ok(!seen.has('chain'),'chain was renamed iron_chain');
  for(const banned of ['barrier','light','structure_void','command_block','spawner','bedrock','petrified_oak_slab']) assert.ok(!seen.has(banned));
  assert.ok(seen.size>=40,'interior vocabulary '+seen.size);
});

test('interior choices are closed schema fields and never move the building', () => {
  const shell='manor/l/hip/pyramid/2/0/tall/trimmed/porch+lanterns';
  const a=parseConceptCode(shell+'/modern/checker/lounge+bar')!, b=parseConceptCode(shell+'/royal/border/library')!;
  assert.equal(shellCode(a),shellCode(b));
  const shape=(plan:StudioPlan)=>plan.blocks.filter(x=>x.role==='roof').map(x=>x.x+','+x.y+','+x.z+' '+x.state).sort();
  const pa=conceptHouse(a,brief('tide',4),24,24,'oak'), pb=conceptHouse(b,brief('tide',4),24,24,'oak');
  assert.deepEqual(shape(pa),shape(pb));
  assert.notDeepEqual(pa.blocks.filter(x=>x.role==='interior'),pb.blocks.filter(x=>x.role==='interior'));
  // Codes: twelve parts when the interior is chosen, nine for older saved designs. Partial or unknown choices fail.
  assert.equal(conceptCode(a),shell+'/modern/checker/lounge+bar');
  const old=parseConceptCode(shell)!;
  assert.equal(old.palette,undefined);
  assert.deepEqual(checkedConcept(old,brief('hearth',2),20,20,'spruce').audit.problems,[]);
  for(const bad of [shell+'/modern',shell+'/modern/checker',shell+'/gold/checker/bar',shell+'/modern/marble/bar',shell+'/modern/checker/bar+bar',
    shell+'/modern/checker/bar+lounge+dining+library',shell+'/modern/checker/spa'])
    assert.equal(parseConceptCode(bad),undefined,bad);
  assert.equal(Concept.safeParse({...a,floor:undefined}).success,false);
  // The longest possible code fits the receipt field.
  const longest=['tower_house','courtyard','cross_gable','battlement','4','6','paired','trimmed','battlements+gatehouse+dormers+balcony+buttress',
    'coastal','stripes','workshop+library+kitchen'].join('/');
  assert.ok(longest.length<=maxConceptCode,String(longest.length));
  assert.ok(parseConceptCode(longest));
  for(const p of palettes) for(const f of floorPatterns) assert.ok(parseConceptCode(shell+'/'+p+'/'+f+'/'+roomKits.slice(0,3).join('+')));
});

test('the brief picks the interior palette, floor pattern and rooms', () => {
  const cue=readConcept('A modern colourful villa with a checkerboard floor, a bar, a library and a big lounge');
  assert.equal(cue.palette,'modern');
  assert.equal(cue.floor,'checker');
  assert.deepEqual(cue.rooms,['lounge','library','bar']);
  const c=designConcept('A cozy seaside cottage with a kitchen',15,15,3);
  assert.equal(c.palette,'coastal');
  assert.ok(c.rooms?.includes('kitchen'));
  // A named room becomes a furnished room of that kind.
  const out=composeConcept(Concept.parse({...designConcept('A manor',24,24,6),archetype:'manor',palette:'modern',floor:'tiles',rooms:['bar','dining']}),
    brief('tide',6),24,24,'oak');
  const kinds=out.facts.rooms.map(r=>r.kind);
  assert.ok(kinds.includes('bar')&&kinds.includes('dining')&&kinds.includes('bedroom'),kinds.join(','));
});

test('a design that breaks the bed or door rules is refused with the reason', () => {
  const ok=composeConcept(forced('cottage',15,15,8),brief('hearth',8),15,15,'oak');
  assert.deepEqual(ok.audit.problems,[]);
  const noBed:StudioPlan={...ok.plan,blocks:ok.plan.blocks.filter(b=>!b.state.includes('_bed['))};
  assert.deepEqual(auditPlan(noBed,ok.facts).problems,['The design has no bed.']);
  // A fence across the outside of the front door.
  const d=ok.door;
  const fenced:StudioPlan={...ok.plan,blocks:[...ok.plan.blocks.filter(b=>!(b.x===d.x&&b.z===d.z-1&&b.y===1)),{x:d.x,y:1,z:d.z-1,state:'oak_fence',role:'site'}]};
  const problems=auditPlan(fenced,ok.facts).problems;
  assert.ok(problems.some(p=>p.startsWith('Blocked: Door '+d.x+',1,'+d.z)&&p.includes('oak_fence')),problems.join(' '));
  const error=new DesignCheckError(problems);
  assert.match(error.message,/failed its checks: Blocked: Door/);
});
