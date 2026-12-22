import { test } from 'node:test';
import assert from 'node:assert/strict';
import { blueprintPayload, libraryName, previewOutcome } from '../src/blueprintImport.ts';
import { BlueprintFile } from '../src/data.ts';

test('imports UTF-8 display names using identifiers accepted by the host and server', () => {
  for (const [original, expected] of [
    ['Húsið – Käse #1.SCHEM', 'Husi-Kase-1.schem'],
    ['🏔️ 山の家.litematic', 'Blueprint.litematic'],
    ['Neat.roof.v2.NbT', 'Neat-roof-v2.nbt'],
    ['...cabin.json', 'cabin.json'],
    ['NUL.schem', 'Blueprint-NUL.schem'],
    ['cOm9.litematic', 'Blueprint-cOm9.litematic'],
    ['a'.repeat(70) + '.json', 'a'.repeat(48) + '.json'],
  ] as const) {
    assert.equal(libraryName(original), expected);
    assert.equal(BlueprintFile.parse(expected), expected);
  }
  for (const bad of ['.schem', 'no extension', 'a.json.exe', 'D:fake.schem', '../a.schem', 'x\\a.json',
    'a\nstop.json', 'a\u202es.safe.nbt', 'A.nbt\0.json']) assert.throws(() => libraryName(bad));
});

test('checks limits before reading and preserves every byte through the bridge', async () => {
  let read = false;
  const arrayBuffer = async () => { read = true; return new ArrayBuffer(0); };
  for (const [name, size] of [['a.schem', 0], ['a.schem', 8 * 1024 * 1024 + 1], ['a.json', 49153], ['a.txt', 4]] as const) {
    await assert.rejects(blueprintPayload({ name, size, arrayBuffer }));
    assert.equal(read, false);
  }
  const bytes = new Uint8Array(1024 * 1024).map((_, i) => i % 256);
  const payload = await blueprintPayload(new File([bytes], 'My Base.litematic'));
  assert.equal(payload.name, 'My-Base.litematic');
  assert.deepEqual(new Uint8Array(Buffer.from(payload.data, 'base64')), bytes);
  await assert.rejects(blueprintPayload({ name: 'a.schem', size: 4, arrayBuffer }), /changed/);
});

test('review feedback waits for the matching project and ignores earlier launch and unrelated events', () => {
  const req = { file: 'A.schem', since: 1000, session: 64 };
  const denial = { timestamp: 900, status: 'rejected', agent: 'Olympus', detail: 'Blueprint rejected. Invalid roof.' };
  const project = { name: req.file, status: 'preview ready', workers: [], total: 5, completed: 0,
    materials: {}, blocks: [] };
  const frame = { events: [denial], timestamp: 1001, project };
  assert.equal(previewOutcome(req, frame, 64, 1100)?.kind, 'ready');
  assert.equal(previewOutcome(req, frame, 65, 1100), null);
  assert.equal(previewOutcome(req, { ...frame, timestamp: 1000 }, 64, 1100)?.kind, 'pending');
  assert.equal(previewOutcome(req, { ...frame, project: { ...project, status: 'preview only' } }, 64, 1100)?.kind, 'unsupported');
  const other = { ...frame, project: { ...project, name: 'B.schem' } };
  assert.equal(previewOutcome(req, other, 64, 1100)?.kind, 'pending');
  assert.equal(previewOutcome(req, other, 64, 18000)?.kind, 'timeout');
  const building = { ...frame, project: { ...project, status: 'building' } };
  assert.equal(previewOutcome(req, building, 64, 1100)?.kind, 'pending');
  const events = [{ ...denial, timestamp: 1010 }];
  assert.equal(previewOutcome(req, { ...other, events }, 64, 1200)?.text, denial.detail);
  assert.equal(previewOutcome(req, { ...other, events: [{ ...events[0]!, agent: 'Atlas' }] }, 64, 1200)?.kind, 'pending');
});
