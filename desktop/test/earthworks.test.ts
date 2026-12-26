import assert from 'node:assert/strict';
import {test} from 'node:test';
import {gradeSite,siteStamp} from '../src/studio/earthworks.ts';
import {gridPlan} from '../src/studio/grid.ts';
import {landscape,plotOrigin,siteTiles,terrainView} from '../src/studio/landscape.ts';
import {readSchematic} from '../src/studio/readSchematic.ts';
import {schematicBytes,blueprintName} from '../src/studio/schematic.ts';

const size={width:15,depth:15},center={x:7,z:7};
function map(height:(x:number,z:number)=>number,kind=(_x:number,_z:number)=>1) {
  const pixels=Buffer.alloc(512);
  for(let i=0;i<256;i++){
    const x=i%16,z=i>>4;
    pixels.writeUInt16BE((kind(x,z)<<9)+65+height(x,z),2*i);
  }
  return {colors:[],tiles:[{x:0,z:0,pixels:pixels.toString('base64')}]};
}
function home() {
  const cells=new Uint16Array(7*8*3).fill(1);
  for(let x=1;x<=5;x++)for(let z=1;z<=6;z++)cells[x+7*z]=2;
  cells[56+8]=3;
  return gridPlan('Hearth',{width:7,depth:8,height:3},
    {cells,palette:['structure_void','air','spruce_planks','chest[facing=north]'],blocks:31});
}
const slope=(x:number)=>Math.min(74,Math.max(66,77-x));
test('mapped grading exports the exact cut, paid fill and intact house shown in Studio',async()=>{
  const house=home(),before=house.grid!.cells.slice();
  const surface=map(slope),result=gradeSite(house,surface,center,size);
  assert.ok(result&&'plan' in result);
  const {plan,near,cut,fill,floor}=result;
  assert.ok(cut>0&&fill>0&&floor>66&&floor<74);
  assert.deepEqual(house.grid!.cells,before);
  const filename=blueprintName(plan.name);
  assert.match(filename,/^Studio-Site-/);
  const saved=await readSchematic(new File([await schematicBytes(plan)],filename));
  assert.deepEqual(saved.earthwork,plan.earthwork);
  assert.equal(gradeSite(saved,surface,center,size),undefined);
  const stamp=siteStamp(surface,plan,center);
  assert.ok(stamp);
  assert.notEqual(stamp,siteStamp(map(x=>x===7?73:slope(x)),plan,center));
  assert.equal(stamp,siteStamp(map((x,z)=>x===15&&z===15?62:slope(x)),plan,center));
  const {cells,palette}=saved.grid!;
  assert.deepEqual(Array.from(cells,v=>palette[v]),Array.from(plan.grid!.cells,v=>plan.grid!.palette[v]));
  assert.ok(cells.includes(0)&&cells.includes(1));
  assert.ok(palette.includes('grass_block')&&palette.includes('dirt'));
  const origin=plotOrigin(plan,near),start=plotOrigin(house,[center.x,floor,center.z]);
  for(const b of house.blocks){
    const index=b.x+start.x-origin.x+plan.width*(b.z+start.z-origin.z+plan.depth*(floor-near[1]+b.y));
    assert.equal(palette[cells[index]!],b.state);
  }
  const ground=landscape(plan,siteTiles(surface,origin,plan))!;
  assert.equal(ground.drop,0);
  const scene=terrainView(plan,ground.blocks)!;
  // Compare the rendered profile with replaying the exported air, keep and
  // block cells on the observed heights. A preview-only skirt fails here.
  const tops:number[]=[];
  for(let x=0;x<15;x++){
    let top=slope(x);
    for(let y=plan.height-1;y>=0;y--){
      const cell=cells[x+15*(7+15*y)]!;
      if(cell===1&&top>=y+near[1])top=y+near[1]-1;
      if(cell>1){top=Math.max(top,y+near[1]);break;}
    }
    const shown=Math.max(...scene.model.blocks.filter(b=>b.x===x+scene.margin&&b.z===7+scene.margin).map(b=>b.y-scene.up+near[1]));
    assert.equal(shown,top);
    tops.push(top);
  }
  assert.ok(tops.every((y,i)=>!i||Math.abs(y-tops[i-1]!)<=2));
});
test('water and unknown margins stay untouched, while a wet foundation or cliff is refused',()=>{
  const surface=map(slope,x=>x===3?12:1);
  const site=gradeSite(home(),surface,center,size);
  assert.ok(site&&'plan' in site);
  assert.ok(site.plan.grid!.cells.every((v,i)=>i%15>3||v===0));
  for(const kind of [12,13,4,65]){
    const refused=gradeSite(home(),map(slope,x=>x===7?kind:1),center,size);
    assert.ok(refused&&'error' in refused);
  }
  const cliff=gradeSite(home(),map(x=>x<8?90:60),center,size);
  assert.ok(cliff&&'error' in cliff);
  assert.equal(gradeSite(home(),map(()=>64),center,size),undefined);
  assert.equal(gradeSite(home(),undefined,center,size),undefined);
});
test('the shoulder surface follows the local snow or sand, without importing grass',()=>{
  for(const [kind,material] of [[8,'snow_block'],[2,'sand']] as const){
    const site=gradeSite(home(),map(slope,()=>kind),center,size);
    assert.ok(site&&'plan' in site);
    assert.ok(site.plan.grid!.palette.includes(material));
    assert.ok(!site.plan.grid!.palette.includes('grass_block'));
  }
});
