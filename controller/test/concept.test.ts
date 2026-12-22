import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { test } from 'node:test';
import { OlympusEngine } from '../src/index.js';
import { conceptCode, parseConceptCode, type StudioConcept } from '../src/concept.js';
import { ArchitectureCommand, CommandSchema, Design } from '../src/contracts.js';
import { permitted } from '../src/policy.js';
import { parseBrief } from '../src/design.js';
import { consoleId } from '../src/launcher.js';
import { ChatPlan } from '../src/plan-provider.js';
import { draftOptions, studioDraft } from '../src/desktop-plan.js';
import { slotId, slots } from '../src/profiles.js';
import { parsePlan, prompt, type ReasoningInput } from '../src/reasoning.js';

const settings = ' · Current settings hearth right clock grand rose timber spruce panel stone_bricks tile mixed';
const envelope = 'Studio draft Custom 13x20 · A giant castle with stone brick walls as the main theme' + settings;
const concept = { archetype: 'castle', massing: 'courtyard', roof: 'flat', cap: 'cone', storeys: 3, towers: 4,
  windows: 'slit', ornament: 'ornate', features: ['battlements', 'gatehouse', 'banners'],
  palette: 'royal', floor: 'border', rooms: ['dining', 'library'] } satisfies StudioConcept;
const code = 'castle/courtyard/flat/cone/3/4/slit/ornate/battlements+gatehouse+banners/royal/border/dining+library';
const action = { type: 'design', style: 'hearth', width: 13, depth: 20, wood: 'spruce', turns: 0,
  studio: { facade: 'timber', skyline: 'grand', garden: 'meadow' }, finish: { panel: 'stone_bricks', tile: 'mixed' } };
const { finish: _, ...bare } = action;
const palette = { panels: ['stone_bricks'], tiles: ['cobblestone'], woods: ['spruce' as const] };

test('standalone Studio grants one validated concept without a server, world or player', async t => {
  const model = 'gpt-6.3-astra';
  const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), 1, async () => 'fixture', undefined, true);
  const instruction = envelope + ' · Concept';
  const opts = { id: 'b'.repeat(64), instruction, consent: true };
  assert.ok(draftOptions.safeParse(opts).success);
  for (const change of [{ instruction: envelope }, { instruction: 'build a house' }, { consent: false },
    { worldId: randomUUID() }, { instruction: envelope + 'x'.repeat(512) + ' · Concept' }])
    assert.ok(!draftOptions.safeParse({ ...opts, ...change }).success);
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async (_: string, req: RequestInit) => {
    calls++;
    const body = JSON.parse(String(req.body));
    assert.deepEqual(JSON.parse(body.input[0].content), { instruction, alias: 'Studio' });
    const message = { type: 'message', role: 'assistant', content: [{ type: 'output_text',
      text: JSON.stringify({ action: { ...action, concept } }) }] };
    const event = { type: 'response.completed', response: { status: 'completed', output: [message] } };
    return new Response('data: ' + JSON.stringify(event) + '\n\ndata: [DONE]\n\n', { headers: { 'content-type': 'text/event-stream' } });
  });
  await assert.rejects(studioDraft(plan, 'go mine diamonds'));
  assert.equal(await studioDraft(plan, instruction),
    'Studio · hearth · 13 × 20 · spruce · timber · grand · meadow · stone_bricks · mixed · concept ' + code + '. Draft only in Design studio.');
  assert.equal(calls, 1);
});

test('only a Studio draft can request a concept, and the marker never changes the fixed brief', () => {
  const plain = parseBrief(envelope);
  const asked = parseBrief(envelope + ' · Concept');
  const unlike = parseBrief(envelope + ' · Concept unlike cottage/l/gable/pyramid/1/0/paired/plain/none');
  assert.ok(plain?.studio && !plain.concept);
  assert.equal(asked?.concept, true);
  assert.equal(unlike?.concept, true);
  assert.deepEqual(asked?.fixed, plain.fixed);
  assert.deepEqual(asked?.local, plain.local);
  assert.equal(parseBrief(envelope.replace('Studio draft ', 'Studio ') + ' · Concept')?.concept, undefined);
  assert.equal(parseBrief(envelope + ' · Concept unlike ../../etc')?.concept, undefined);
  assert.equal(parseBrief(envelope + ' · Concept now')?.concept, undefined);
});

test('the concept code is canonical and closed', () => {
  assert.equal(conceptCode(concept), code);
  assert.deepEqual(parseConceptCode(code), concept);
  for (const bad of ['castle/courtyard/flat/cone/3/4/slit/ornate', code + '/x', code.replace('castle', 'palace'),
    code.replace('/3/', '/5/'), code.replace('/4/', '/7/'), code.replace('banners/', 'banners+banners/'),
    code.replace('banners/', 'banners+chimney+porch+bay/'), code.toUpperCase(), code + ' ', 'a'.repeat(161),
    'castle/courtyard/flat/cone/3/4/slit/ornate/battlements+gatehouse+banners', code.replace('royal', 'gold'),
    code.replace('border', 'marble'), code.replace('dining+library', 'dining+dining'), code.replace('dining+library', 'spa'),
    code.replace('dining+library', 'dining+library+bar+lounge')])
    assert.equal(parseConceptCode(bad), undefined, bad);
  assert.deepEqual(parseConceptCode(code.replace('dining+library', 'none'))?.rooms, []);
  assert.ok(Design.safeParse({ ...action, concept: code }).success);
  assert.ok(!Design.safeParse({ ...action, concept: code.replace('battlements+gatehouse+banners', 'banners+gatehouse+banners') }).success);
  assert.ok(!Design.safeParse({ ...action, studio: undefined, finish: undefined, concept: code }).success);
});

test('a requested concept is schema-bound, encoded as a code and required exactly when asked', () => {
  const brief = parseBrief(envelope + ' · Concept')!;
  const input: ReasoningInput = { task: 'architecture', context: '{}', memories: [], studio: true, concept: true,
    fixed: brief.fixed, palette };
  const built = prompt(input);
  const props = JSON.parse(JSON.stringify(built.format)).properties.action.properties;
  assert.deepEqual(props.concept.properties.archetype.enum,
    ['castle', 'tower_house', 'cottage', 'manor', 'longhouse', 'chalet', 'courtyard']);
  assert.equal(props.concept.properties.features.maxItems, 5);
  assert.deepEqual(props.concept.properties.palette.enum, ['rustic', 'cottage', 'coastal', 'modern', 'royal']);
  assert.equal(props.concept.properties.rooms.maxItems, 3);
  assert.ok(props.concept.required.includes('rooms') && props.concept.required.includes('floor'));
  assert.match(built.system, /castle archetype/);
  assert.match(built.system, /always adds a bedroom with a bed, joins buildings through open doorways/);
  assert.ok(built.output > prompt({ ...input, concept: false }).output);
  assert.deepEqual(parsePlan(input, { action: { ...action, concept } }), { ...action, concept: code });
  for (const change of [{ archetype: 'palace' }, { storeys: 9 }, { towers: -1 }, { features: ['moat'] },
    { features: ['ivy', 'ivy'] }, { extra: true }, { palette: 'neon' }, { floor: undefined }, { rooms: ['throne'] },
    { rooms: ['bar', 'bar'] }, { rooms: ['bar', 'lounge', 'dining', 'library'] }])
    assert.throws(() => parsePlan(input, { action: { ...action, concept: { ...concept, ...change } } }), /invalid_response/);
  assert.throws(() => parsePlan(input, { action }), /invalid_response/);
  assert.throws(() => parsePlan(input, { action: { ...action, concept: code } }), /invalid_response/);
  const ordinary = { ...input, concept: false };
  assert.throws(() => parsePlan(ordinary, { action: { ...action, concept: code } }), /invalid_response/);
  assert.deepEqual(parsePlan(ordinary, { action }), action);
});

test('the Astra design grant returns a concept code with the Studio draft and sends no coordinates', async t => {
  const model = 'gpt-6.3-astra';
  const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), 2, async () => 'fixture', undefined, true);
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId], queue: { minIntervalMs: 0 } }, undefined, plan);
  t.after(() => engine.close());
  const bodies: { instructions: string; input: { content: string }[] }[] = [];
  t.mock.method(globalThis, 'fetch', async (_: string, req: RequestInit) => {
    bodies.push(JSON.parse(String(req.body)));
    const message = { type: 'message', role: 'assistant', content: [{ type: 'output_text',
      text: JSON.stringify({ action: { ...bare, concept } }) }] };
    const event = { type: 'response.completed', response: { status: 'completed', output: [message] } };
    return new Response('data: ' + JSON.stringify(event) + '\n\ndata: [DONE]\n\n', { headers: { 'content-type': 'text/event-stream' } });
  });
  const instruction = envelope.replace(' panel stone_bricks tile mixed', '') + ' · Concept unlike cottage/l/gable/pyramid/1/0/paired/plain/none';
  const proposal = await engine.designArchitecture({ requestId: randomUUID(), ownerId: consoleId, instruction,
    observation: { agentId: slotId('Hestia'), worldId: randomUUID(), alias: 'Hestia', health: 20, food: 20,
      allowedActions: ['wait', 'design'], inventory: { cobblestone: 1200 } } });
  assert.equal(proposal.source, 'chatgpt');
  assert.deepEqual(proposal.action, { ...bare, concept: code });
  assert.equal(bodies.length, 1);
  const sent = bodies[0]!.input[0]!.content;
  assert.match(sent, /giant castle/);
  assert.match(sent, /Concept unlike cottage/);
  assert.deepEqual(Object.keys(JSON.parse(sent)).sort(), ['alias', 'instruction']);
  assert.doesNotMatch(sent, /1200|cobblestone/);
  assert.match(bodies[0]!.instructions, /"concept"/);

  const offline = { worldId: randomUUID(), agentId: slotId('Atlas'), alias: 'Atlas', studioOnly: true } as const;
  const draft = { requestId: randomUUID(), ownerId: consoleId, instruction, observation: offline };
  const result = await engine.designArchitecture(draft);
  assert.equal(result.source, 'chatgpt');
  assert.deepEqual(result.action, { ...bare, concept: code });
  assert.deepEqual(JSON.parse(bodies[1]!.input[0]!.content), { instruction, alias: 'Atlas' });
  assert.deepEqual(await engine.designArchitecture(draft), result);
  assert.equal((await engine.designArchitecture({ ...draft, requestId: randomUUID() })).source, 'fallback');
  assert.equal(bodies.length, 2, 'offline drafts share the grant cap and replay protection');
});

test('an offline Studio slot cannot authorize chat, game actions, another owner or an unassigned model', async t => {
  const observation = { worldId: randomUUID(), agentId: slotId('Atlas'), alias: 'Atlas', studioOnly: true } as const;
  const draft = { requestId: randomUUID(), ownerId: consoleId, instruction: envelope + ' · Concept', observation };
  assert.ok(!CommandSchema.safeParse(draft).success);
  assert.ok(!ArchitectureCommand.safeParse({ ...draft, observation: { ...observation, health: 20 } }).success);
  assert.ok(!permitted({ type: 'speak', text: 'hello' }, observation, 'dialogue'));
  assert.ok(!permitted({ type: 'collect_logs', count: 1 }, observation));
  assert.ok(!permitted(Design.parse(action), observation, 'command'));
  const other = randomUUID();
  const options = { database: ':memory:', ownerIds: [consoleId, other] };
  const plan = new ChatPlan(consoleId, new Map([['Atlas', 'gpt-6.3-astra']]), 2, async () => 'fixture');
  const engine = new OlympusEngine(options, undefined, plan);
  const local = new OlympusEngine(options);
  t.after(() => { engine.close(); local.close(); });
  const fetch = t.mock.method(globalThis, 'fetch', async () => { throw Error('unexpected network'); });
  await assert.rejects(local.designArchitecture(draft), { code: 'unauthorized' });
  for (const change of [{ ownerId: other }, { ownerName: 'Alice' }, { instruction: 'build me a house' },
    { observation: { ...observation, agentId: slotId('Athena') } }]) {
    await assert.rejects(engine.designArchitecture({ ...draft, ...change }), { code: 'unauthorized' });
  }
  assert.equal(fetch.mock.callCount(), 0);
});

test('a site-aware concept keeps its footprint, strict materials and terrain instructions',()=>{
  const grid=Array(13).fill('0000T??33WLa9').join(' ');
  const brief=parseBrief(envelope+' · Map '+grid+' · Concept');
  assert.ok(brief?.studio&&brief.concept);
  assert.deepEqual(brief.fixed,parseBrief(envelope+' · Concept')!.fixed);
  const request=prompt({task:'architecture',context:'{}',memories:[],studio:true,concept:true,fixed:brief.fixed,palette});
  assert.match(request.system,/ridges and water/);
  assert.match(request.system,/enchanting library/);
  assert.match(request.system,/\? unknown/);
});
