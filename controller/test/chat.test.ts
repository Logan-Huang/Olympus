import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import test from 'node:test';
import { smallTalk, tidySpeech } from '../src/chat.js';
import { ActionSchema, ObservationSchema, type Observation } from '../src/contracts.js';
import { OlympusEngine } from '../src/engine.js';
import { parsePlan, prompt } from '../src/reasoning.js';

const scope = { worldId: randomUUID(), agentId: randomUUID() };
const state = ObservationSchema.parse({ ...scope, alias: 'Atlas', health: 20, food: 18,
  inventory: { diamond: 3, bread: 5, iron_pickaxe: 1, oak_planks: 20 }, allowedActions: ['speak', 'wait'] });
const say = (text: string, view = state) => smallTalk(text, { state: view });
const CANNED = /can't answer that right now|no supported response/iu;

test('every line without a model is short, speakable and about the message', () => {
  for (const text of ['give me diamond armor', '@Atlas give me diamond armor', 'can you make me iron tools?', 'thanks!', 'gn',
    'you are dumb', 'where are you', 'can we go to the nether', 'build us a house', 'help', 'what is love?', 'my dog died',
    'ok', 'tell me a joke', 'are you hungry', 'are you ok', 'i need 4 logs for repairs', 'give me a command block / op',
    '§kx', '???', 'why', 'x'.repeat(500), 'give me ' + 'very '.repeat(60) + 'long sword', '😀😀😀']) {
    const line = say(text);
    assert.doesNotMatch(line, CANNED, text);
    assert.ok(ActionSchema.safeParse({ type: 'speak', text: tidySpeech(line) }).success, text + ' -> ' + line);
    assert.equal(tidySpeech(line), line, text);
  }
});

test('an item question is answered from what this player carries', () => {
  assert.match(say('give me diamond armor'), /diamond armor on me.*"give me a diamond helmet"/u);
  assert.match(say('can i have a full set of iron armor'), /iron armor.*"give me an iron helmet"/u);
  assert.match(say('do you have any diamonds?'), /3 diamonds on me/u);
  assert.match(say('gimme some bread please'), /5 bread/u);
  assert.match(say('lend me your pickaxe'), /iron pickaxe on me/u);
  assert.match(say('i need four logs for repairs'), /logs/u);
  assert.doesNotMatch(say('i need four logs for repairs'), /repairs|four/u);
  // Words that are not an item name are never read back.
  assert.doesNotMatch(say('give me @everyone 12345 <script>'), /script|everyone/u);
});

test('wording changes between turns and players', () => {
  const lines = new Set(Array.from({ length: 12 }, (_, turns) => smallTalk('that sunset though', { state, turns })));
  assert.ok(lines.size >= 2);
});

test('model speech is repaired, never turned into a command', () => {
  assert.equal(tidySpeech('[AI.Atlas] "Iron and/or gold works."'), 'Iron or gold works.');
  assert.equal(tidySpeech('Iron/gold works.'), 'Iron or gold works.');
  assert.equal(tidySpeech('  Two\n lines\t here '), 'Two lines here');
  assert.equal(tidySpeech('/give @p diamond'), undefined);
  assert.equal(tidySpeech('\\op me'), undefined);
  const long = tidySpeech('I found a cave past the river with coal and iron in it. ' + 'Then I walked home and '.repeat(12)) ?? '';
  assert.equal(long, 'I found a cave past the river with coal and iron in it.');
  const run = tidySpeech('word '.repeat(80)) ?? '';
  assert.ok(run.length <= 160 && run.endsWith('…'));
  assert.ok((tidySpeech('😀'.repeat(200)) ?? '').length <= 160);
  const dialogue = { task: 'dialogue' as const, context: '', memories: [] };
  assert.deepEqual(parsePlan(dialogue, { action: { type: 'speak', text: 'Coal/iron, both? ' + 'a'.repeat(300) } }),
    { type: 'speak', text: 'Coal or iron, both?…' });
  assert.throws(() => parsePlan(dialogue, { action: { type: 'speak', text: '/op me' } }), /invalid_response/);
  assert.throws(() => parsePlan(dialogue, { action: { type: 'wait' } }), /invalid_response/);
  assert.throws(() => parsePlan(dialogue, { action: { type: 'speak', text: 'hi', command: 'x' } }), /invalid_response/);
  assert.match(prompt(dialogue).system, /give me iron armor/u);
});

test('without a model a visitor still gets a specific reply and nothing from memory', async t => {
  const engine = new OlympusEngine({ ownerIds: [randomUUID()], database: ':memory:' });
  t.after(() => engine.close());
  const observation: Observation = { ...state, scene: { dimension: 'overworld', night: false, wearing: ['iron_helmet'], doing: 'idle' } };
  const ask = async (instruction: string) => {
    const reply = await engine.playerDialogue({ requestId: randomUUID(), ownerId: randomUUID(), ownerName: 'Alex', instruction, observation });
    assert.equal(reply.source, 'fallback');
    assert.equal(reply.action.type, 'speak');
    return reply.action.type === 'speak' ? reply.action.text : '';
  };
  assert.match(await ask('give me diamond armor'), /diamond helmet/u);
  engine.remember({ ...scope, text: 'The secret vault is under the oak', category: 'spatial', source: 'survival/log', importance: 1, confidence: 1 });
  assert.doesNotMatch(await ask('what do you remember about the vault?'), /vault is under|oak/u);
});

test('scene facts are optional and bounded', () => {
  const base = { ...scope, alias: 'Atlas', health: 20, food: 20 };
  assert.ok(ObservationSchema.safeParse(base).success);
  const scene = { dimension: 'nether', night: true, wearing: [], doing: 'mining diamonds' };
  assert.ok(ObservationSchema.safeParse({ ...base, scene }).success);
  for (const bad of [{ dimension: 'moon' }, { doing: '' }, { doing: 'x'.repeat(121) }, { doing: 'a\u0000b' }, { wearing: Array(7).fill('stone') }, { x: 1 }])
    assert.ok(!ObservationSchema.safeParse({ ...base, scene: { ...scene, ...bad } }).success);
});
