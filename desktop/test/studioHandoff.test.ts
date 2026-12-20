import { test } from 'node:test';
import assert from 'node:assert/strict';
import { designTitle, studioHandoff } from '../src/studioHandoff.ts';
import type { Project } from '../src/data.ts';

const project = (status: string, name = 'Hearth house') =>
  ({ name, status, workers: ['Atlas'], completed: 7, total: 188, blocks: [], materials: {} }) as unknown as Project;

test('Studio files read as the design name', () => {
  assert.equal(designTitle('Studio-Emberridge-Cottage.schem'), 'Emberridge Cottage');
  assert.equal(designTitle('Tower.litematic'), 'Tower');
  assert.equal(designTitle('Studio-.schem'), 'Studio-.schem');
});

test('Build in survival previews at once when nothing is being built', () => {
  assert.deepEqual(studioHandoff(null, true, false), { kind: 'preview' });
  assert.deepEqual(studioHandoff(project('halted by Apollo failed'), true, false), { kind: 'preview' });
  assert.deepEqual(studioHandoff(project('preview ready'), true, false), { kind: 'preview' });
});

test('An active project is offered for replacement instead of silently dropping the design', () => {
  const handoff = studioHandoff(project('build'), true, false);
  assert.equal(handoff.kind, 'replace');
  assert.ok(handoff.kind === 'replace' && handoff.active === 'Hearth house' && handoff.detail.includes('7 of 188'));
});

test('A stopped server or pending check waits', () => {
  assert.equal(studioHandoff(project('build'), false, false).kind, 'wait');
  assert.equal(studioHandoff(null, true, true).kind, 'wait');
});
