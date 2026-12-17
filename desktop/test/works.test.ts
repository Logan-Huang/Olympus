import assert from 'node:assert/strict';
import { test } from 'node:test';
import { Bearing, WorkPlan, type Profile, type SiteOrder, type Work } from '../src/data.ts';
import { location, sitePlan } from '../src/works.ts';

const order: SiteOrder = { agent:'Atlas', kind:'balcony', x:-5, y:68, z:11, length:5, direction:'north' };

function estimate(kind: Work, length: number) {
  const work = WorkPlan.parse({ ...order, kind, length });
  const { requirements, cells } = sitePlan(work);
  const occupied = cells.map(({along,right,y}) => [along,right,y].join('/'));
  assert.equal(occupied.length, new Set(occupied).size);
  return Object.fromEntries(requirements.map(({item,required}) => [item,required]));
}

test('site estimates match all nine layouts including staggered walls and spaced lamps', () => {
  for (let n=1;n<=12;n++) {
    assert.deepEqual(estimate('road',n), {shovel:1});
    assert.deepEqual(estimate('garden',n), {hoe:1,wheat_seeds:n});
    assert.deepEqual(estimate('bridge',n), {planks:n});
    assert.deepEqual(estimate('bench',n), {stairs:n});
    assert.deepEqual(estimate('wall',n), {cobblestone:Math.ceil(n*2.5)});
    const posts = Math.ceil(n/4);
    assert.deepEqual(estimate('lamps',n), {log:posts*2,torch:posts});
    if (n===3) assert.deepEqual(estimate('workshop',n), {crafting_table:1,planks:1,chest:1,torch:1});
    else assert.throws(() => estimate('workshop',n));
    if (n===5 || n===7) {
      assert.deepEqual(estimate('porch',n), {log:4,planks:n+2,torch:2});
      assert.deepEqual(estimate('balcony',n), {log:5,planks:3*n,fence:2*n+1,ladder:2,dirt:1});
    } else {
      assert.throws(() => estimate('porch',n));
      assert.throws(() => estimate('balcony',n));
    }
  }
});

test('the ladder aligns with the central opening on the right in all four bearings', () => {
  const ladder = [[-2,9],[-3,14],[-8,13],[-7,8]];
  for (const [i,direction] of Bearing.options.entries()) {
    const w = { ...order, direction };
    const plan = sitePlan(w);
    assert.equal(plan.right, ['east','south','west','north'][i]);
    assert.deepEqual(plan.entrance, { x:ladder[i]![0],z:ladder[i]![1],y:68 });
    assert.deepEqual(plan.cells.filter(c=>c.item==='ladder').map(c => location(w,c.along,c.right,c.y)),
      [{...plan.entrance,y:69},plan.entrance]);
    assert.deepEqual(plan.cells.filter(c=>c.item==='dirt'), [{item:'dirt',along:0,right:1,y:0}]);
    assert.equal(plan.cells.some(c=>c.item==='fence' && c.right===2 && c.along===2),false);
    assert.equal(plan.cells.filter(c=>c.item==='lane' && (c.right===3 || c.right===4)).length,10);
  }
});

test('wood counts combine ordinary stacks by family and distinguish unknown inventory from empty', () => {
  const inventory: Profile['inventory'] = ['oak_log','crimson_stem','bamboo_block','stripped_oak_log','test:oak_log',
    'minecraft:warped_planks','spruce_planks','oak_fence','spruce_fence_gate','ladder','dirt','cobblestone']
    .map((item,slot) => ({item,slot,count:2}));
  const plan=sitePlan(order, inventory);
  assert.deepEqual(Object.fromEntries(plan.requirements.map(r=>[r.item,r.carried])),
    {log:6,planks:4,fence:2,ladder:2,dirt:2});
  assert.ok(sitePlan(order).requirements.every(r=>r.carried===undefined));
  assert.ok(sitePlan(order,[]).requirements.every(r=>r.carried===0));
});
