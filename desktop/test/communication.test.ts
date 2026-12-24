import assert from 'node:assert/strict';
import { test } from 'node:test';
import { AgentSlots, HouseSchema, LaunchSchema, modelFor, slotLabel, Styles } from '../src/data.ts';
import { Body, pending, updateThread, type Note } from '../src/inboxData.ts';

const world = '099f59aa-b213-3acf-a8b9-2b42de59e123';
const note: Note = { nonce: '9516b90b-b1b5-4fcc-9b7e-dc085af7fb03', alias: 'Atlas',
  purpose: 'talk', sentAt: 1000, text: 'How are you doing?' };
const response = { nonce: note.nonce, alias: note.alias, purpose: note.purpose, status: 'succeeded',
  source: 'ollama', elapsedMs: 100, timestamp: 1100, text: 'Doing well.' };
const answer = (reply: unknown, worldId = world) => ({ version: 1, timestamp: 1100, worldId, replies: [reply] });

test('model overrides follow canonical slots and distinguish inheritance from direct instructions', () => {
  const config = { model: 'default:latest', profile: 'balanced', performance: 'auto' };
  const launch = LaunchSchema.parse({ ...config, models: { Atlas: 'small:1b', Hermes: null } });
  assert.equal(modelFor(launch, 'Atlas'), 'small:1b');
  assert.equal(modelFor(launch, 'Hermes'), null);
  assert.equal(modelFor(launch, 'Athena'), 'default:latest');
  assert.equal(AgentSlots.options.length, 25);
  assert.deepEqual(AgentSlots.options.map(slotLabel),Array.from({length:25},(_,i)=>'bot'+(i+1)));
  const roster = LaunchSchema.parse({ ...config, models: Object.fromEntries(AgentSlots.options.map(s => [s, 'tiny:1b'])) });
  for (const slot of AgentSlots.options) assert.equal(modelFor(roster, slot), 'tiny:1b');
  for (const models of [{ Zeus: 'small:1b' }, { atlas: 'small' }, { Atlas: 'host:cloud' }, { Athena: 'x\nstop' }]) {
    assert.throws(() => LaunchSchema.parse({ ...config, models }));
  }
});

test('architecture accepts only buildable sizes, known styles and valid orientations', () => {
  const plan = { style: 'greek', width: 7, depth: 5, turns: -1, wood: 'pale_oak' };
  for (const style of Styles.options) assert.equal(HouseSchema.parse({ ...plan, style, width:style === 'lodge'?15:7, depth:style === 'lodge'?9:7 }).style, style);
  assert.throws(() => HouseSchema.parse({ ...plan, style: 'watchtower' }));
  for (const style of Styles.options) {
    const gallery = { ...plan, style, width: 11, depth: 7 };
    assert.equal(HouseSchema.safeParse(gallery).success, !['watchtower', 'lodge'].includes(style));
    assert.throws(() => HouseSchema.parse({ ...gallery, depth: 6 }));
  }
  const lodge = {...plan, style:'lodge', width:15, depth:9};
  for (const style of ['hearth','hearthwest','tide','tidewest','briar','briarwest']) {
    assert.equal(HouseSchema.parse({...lodge,style}).width,15);
    assert.throws(()=>HouseSchema.parse({...lodge,style,depth:7}));
    assert.throws(()=>HouseSchema.parse({...plan,style}));
  }
  for (const turns of [-1,0,1,2,3]) HouseSchema.parse({...lodge,turns});
  for (const invalid of [{width:9,depth:15}, {width:7,depth:7}, {style:'greek'}, {turns:4}]) {
    assert.throws(() => HouseSchema.parse({...lodge,...invalid}));
  }
  for (const overrides of [{ width: 6 }, { depth: 4 }, { style: 'script' }, { turns: -2 }, { wood:'unknown' }]) {
    assert.throws(() => HouseSchema.parse({ ...plan, ...overrides }));
  }
});

test('inbox only accepts plain single-line text and normalizes command prefixes for rejection', () => {
  assert.equal(Body.parse('  A 5 × 7 house in spruce  '), 'A 5 × 7 house in spruce');
  for (const raw of [' ', 'a\nstop', '/stop', ' ／stop', '§2test', 'test\u202e', 'x'.repeat(8001)]) {
    assert.throws(() => Body.parse(raw));
  }
});

test('private replies match world, player, intent, nonce and timestamps', () => {
  const apply = (frame: unknown) => updateThread([note], frame, world, 1200)[0]!;
  assert.deepEqual(apply(answer(response)).reply, response);
  assert.equal(pending(apply(answer(response))), false);
  for (const change of [{ alias:'Hermes' }, { purpose:'design' }, { nonce:world }, { timestamp:999 },
    { elapsedMs:300001 }, { text:'bad\nvalue' }, { status:'unknown' }]) {
    assert.equal(apply(answer({ ...response, ...change })).reply, undefined);
  }
  assert.equal(apply(answer(response, note.nonce)).reply, undefined);
  assert.equal(apply(answer({ ...response, status:'pending', text:'' })).reply?.status, 'pending');
});

test('missing replies expire without dropping a completed answer', () => {
  const rows = updateThread([note, { ...note, reply: { ...response, purpose: 'talk', status: 'succeeded', source:'ollama' } }],
    null, world, 60_000);
  assert.equal(rows[0]!.unconfirmed, true);
  assert.equal(pending(rows[0]!), false);
  assert.equal(rows[1]!.reply?.status, 'succeeded');
});
