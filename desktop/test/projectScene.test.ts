import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Project } from '../src/data.ts';
import { mesh } from '../src/studio/mesh.ts';
import { projectScene, sameProjectModel } from '../src/studio/projectPlan.ts';
import { framing, home } from '../src/studio/studioRender.ts';
import { edition, spans } from '../src/studio/survival.ts';
import { themes } from '../src/studio/types.ts';

const project: Project = {
  name: 'Oak gallery', status: 'active', completed: 0, total: 8, materials: {}, workers: [],
  blocks: [
    { x: 1, y: 0, z: 0, item: 'oak_door', role: 'door' },
    { x: 1, y: -1, z: 0, item: 'stone', role: 'foundation' },
    { x: 2, y: 2, z: 0, item: 'minecraft:oak_stairs', role: 'roof' },
    { x: 0, y: 1, z: 0, item: 'oak_log', role: 'post' },
    { x: 0, y: 1, z: 1, item: 'glass_pane', role: 'window' },
    { x: 0, y: 1, z: 2, item: 'spruce_planks', role: 'wall' },
    { x: 1, y: 1, z: 2, item: 'birch_fence', role: 'railing' },
    { x: 2, y: 0, z: 2, item: 'torch', role: 'light' },
  ],
};

test('Studio renders real materials, rotated stairs and doors, lamps and adjacent connections', () => {
  let sample = project;
  for (const [turn, slope] of ['west', 'north', 'east', 'south'].entries()) {
    const { plan, front } = projectScene(sample)!;
    assert.equal(front, turn * Math.PI / 2);
    assert.equal(plan.blocks.length, sample.total + 1);
    assert.equal(Math.min(...plan.blocks.map(b => b.y)), 2);
    assert.equal(plan.blocks.filter(b => b.state.startsWith('oak_door[')).length, 2);
    assert.ok(plan.blocks.some(b => b.state === 'oak_stairs[facing=' + slope + ',half=bottom]'));
    assert.equal(mesh(plan).lamps.length, 1);
    assert.ok(!projectScene(sample, false)!.plan.blocks.some(b => b.role === 'roof'));
    sample = { ...sample, blocks: sample.blocks.map(p => ({ ...p, x: -p.z, z: p.x })) };
  }
  const model = projectScene(project)!.plan;
  assert.ok(model.blocks.some(p => p.state === 'glass_pane[north=true,east=false,south=true,west=false]'));
  assert.ok(model.blocks.some(p => p.state === 'birch_fence[north=false,east=false,south=false,west=true]'));
  assert.equal(projectScene({ ...project, blocks: [] }), null);
  assert.equal(projectScene({ ...project, blocks: [...project.blocks, { ...project.blocks[0]!, x: 500 }] }), null);
});

test('telemetry polling leaves the GPU scene intact but a changed block refreshes it', () => {
  const next = structuredClone(project);
  next.completed = 1;
  next.placedIndices = [0];
  next.status = 'roofing';
  assert.ok(sameProjectModel(project, next));
  next.blocks[1]!.item = 'cobblestone';
  assert.ok(!sameProjectModel(project, next));
});

test('all survival editions fit a compact Projects panel with their complete skyline and entrance', () => {
  for (const theme of themes) for (const tower of ['left','right'] as const) for (const span of spans) {
    const source = edition({ theme, tower, seed: 827, garden: 'rose' }, span).plan;
    const blocks = source.blocks.filter(p => !p.state.includes('half=upper')).map(p => ({
      x: p.x, y: p.y, z: p.z, item: p.state.split('[')[0]!,
      role: p.state.includes('_door') ? 'door' : p.role,
    }));
    const { plan, front } = projectScene({ ...project, blocks })!;
    assert.equal(plan.blocks.length, source.blocks.length);
    assert.equal(plan.width, span);
    assert.equal(plan.depth, source.depth);
    const fit = framing(plan);
    for (const [w,h] of [[360,480],[800,420]] as const) {
      const {right,up,away,eye,shift,focal} = fit({ ...home(), yaw: front + .45, pitch: .29 }, w, h, 1);
      for (const p of plan.blocks) {
        for (const x of [p.x,p.x+1]) for (const z of [p.z,p.z+1]) for (const y of [p.y,p.y+1]) {
          const dot = (v:number[]) => (x-eye[0])*v[0]! + (y-eye[1])*v[1]! + (z-eye[2])*v[2]!;
          assert.ok(Math.abs(shift[0]-dot(right)*2*focal/(w*dot(away))) < .96);
          assert.ok(Math.abs(shift[1]-dot(up)*2*focal/(h*dot(away))) < .91);
        }
      }
    }
  }
});
