import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { mkdtempDisposableSync, readFileSync, writeFileSync } from 'node:fs';
import { get } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test, type TestContext } from 'node:test';
import { OlympusEngine, type OwnerCommand } from '../src/index.js';
import { Site, StudioStyle } from '../src/contracts.js';
import { manageAccount, planLaunch, studioDraft } from '../src/desktop-plan.js';
import { consoleId } from '../src/launcher.js';
import { accessToken, signIn, signOut } from '../src/plan-identity.js';
import { issuer, resource } from '../src/plan-login.js';
import { ChatPlan, catalog } from '../src/plan-provider.js';
import { PlanStore } from '../src/plan-storage.js';
import { slotId, slots } from '../src/profiles.js';
import { parsePlan, prompt, type ReasoningInput } from '../src/reasoning.js';

function vault() {
  let key: string | null = null;
  return { async getPassword() { return key; }, async setPassword(value: string) { key = value; } };
}
const fixture = () => mkdtempDisposableSync(join(tmpdir(), 'olympus-plan-'));

test('encrypted plan registrations survive restart and reject corruption, missing keys or concurrent writes', async () => {
  using dir = fixture();
  const secret = vault();
  let host: string;
  {
    await using store = await PlanStore.open(dir.path, secret);
    host = store.data.host;
    store.data.accounts.push({ clientId: 'oaiapp_a', sub: 'only-person', email: 'test@example.com' });
    store.save();
    await assert.rejects(PlanStore.open(dir.path, secret));
  }
  const file = join(dir.path, 'plan', 'accounts.bin');
  const ciphertext = readFileSync(file);
  assert.equal(ciphertext.includes('only-person'), false);
  {
    await using store = await PlanStore.open(dir.path, secret);
    assert.equal(store.data.host, host);
    assert.equal(store.data.accounts[0]?.sub, 'only-person');
  }
  await assert.rejects(PlanStore.open(dir.path, vault()));
  ciphertext.writeUInt8(ciphertext.readUInt8(29) ^ 1, 29);
  writeFileSync(file, ciphertext);
  await assert.rejects(PlanStore.open(dir.path, secret));
});

function loopback(url: string) {
  assert.match(url, /^http:\/\/127\.0\.0\.1:\d+\//u);
  return new Promise<{ location?: string | undefined; status?: number | undefined }>((resolve, reject) => {
    get(url, { agent: false }, response => {
      response.resume();
      resolve({ status: response.statusCode, location: response.headers.location });
    }).once('error', reject);
  });
}

const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const encoded = (value: unknown) => Buffer.from(JSON.stringify(value)).toString('base64url');
const scopes = 'openid email profile offline_access chatgpt.tokens.use.direct resource.invoke';

function identity(t: TestContext, store: PlanStore) {
  const setup = { code: 'code', id: 'oaiapp_a', nonce: '', sub: 'subject', issuer, scopes,
    audience: 'oaiapp_a', badSignature: false, returning: false, saved: false, expires: 1 };
  let params = new URLSearchParams();
  let exchanges = 0, refreshes = 0, revokes = 0;
  const browser = async (address: string) => {
    const start = await loopback(address);
    assert.equal(start.status, 302);
    const url = new URL(start.location ?? '');
    assert.equal(url.origin + url.pathname, issuer + '/api/accounts/authorize');
    params = url.searchParams;
    assert.equal(params.get('client_id'), setup.returning ? 'oaiapp_a' : 'dynamic_agent_client');
    assert.equal(params.get('agent_name_hint'), setup.returning ? null : 'Olympus');
    assert.equal(params.has('id_token_hint'), setup.saved);
    assert.equal(params.get('resource'), resource);
    assert.equal(params.get('ext_agent_host_id'), store.data.host);
    assert.equal(params.get('code_challenge_method'), 'S256');
    const callback = params.get('redirect_uri');
    assert.ok(callback);
    assert.equal((await loopback(callback + '?error=access_denied&state=bogus')).status, 400);
    await loopback(callback + '?' + new URLSearchParams({
      state: params.get('state') ?? '', code: setup.code, ...(setup.id ? { client_id: setup.id } : {}),
    }));
  };
  t.mock.method(globalThis, 'fetch', async (url: string, request: RequestInit) => {
    assert.equal(request.redirect, 'error');
    if (url === issuer + '/.well-known/jwks.json') {
      return Response.json({ keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'key' }] });
    }
    assert.ok(request.body instanceof URLSearchParams);
    const body = request.body;
    assert.equal(body.get('client_id'), 'oaiapp_a');
    if (url === issuer + '/api/accounts/oauth/revoke') {
      revokes++;
      assert.equal(body.get('token_type_hint'), 'refresh_token');
      assert.equal(body.get('token'), 'rotated');
      return new Response(null, { status: revokes === 1 ? 503 : 200 });
    }
    assert.equal(url, issuer + '/api/accounts/oauth/token');
    assert.equal(body.get('resource'), resource);
    if (body.get('grant_type') === 'refresh_token') {
      refreshes++;
      assert.equal(body.has('scope'), false);
      assert.equal(body.get('refresh_token'), 'original');
      return Response.json({ token_type: 'Bearer', access_token: 'new', refresh_token: 'rotated', expires_in: 3600 });
    }
    exchanges++;
    assert.equal(body.get('code'), 'code');
    assert.equal(body.get('redirect_uri'), params.get('redirect_uri'));
    assert.equal(createHash('sha256').update(body.get('code_verifier') ?? '').digest('base64url'), params.get('code_challenge'));
    const signed = encoded({ alg: 'RS256', kid: 'key' }) + '.' + encoded({
      iss: setup.issuer, sub: setup.sub, aud: setup.audience, nonce: setup.nonce || params.get('nonce'),
      email: 'test@example.com', exp: Math.floor(Date.now() / 1000) + 180,
    });
    const signature = sign('RSA-SHA256', Buffer.from(signed), privateKey).toString('base64url');
    return Response.json({ token_type: 'Bearer', access_token: 'first', refresh_token: 'original', scope: setup.scopes,
      id_token: signed + '.' + (setup.badSignature ? 'invalid' : signature), expires_in: setup.expires });
  });
  return { browser, setup, calls: () => ({ exchanges, refreshes, revokes }) };
}

test('desktop returns only account labels, validates explicit caps and revokes by stable handle', async t => {
  using dir = fixture();
  await using store = await PlanStore.open(dir.path, vault());
  const f = identity(t, store);
  const data = await manageAccount(store, { type: 'login' }, f.browser);
  assert.deepEqual(Object.keys(data.accounts[0]!).sort(), ['connected','email','id']);
  assert.equal(data.welcome, true);
  assert.equal((await manageAccount(store, { type: 'welcome' })).welcome, false);
  const id = data.selected!;
  const options = { id, model:'a', slots:['Atlas'], cap:10, consent:true };
  assert.ok(planLaunch.safeParse(options).success);
  for (const change of [{ cap:0 }, { cap:101 }, { slots:['Atlas','Atlas'] }, { consent:false }, { token:'bad' }]) {
    assert.equal(planLaunch.safeParse({ ...options, ...change }).success, false);
  }
  await assert.rejects(manageAccount(store, { type: 'logout', id: '0'.repeat(64) }));
  const result = await manageAccount(store, { type:'logout', id });
  assert.equal(result.accounts[0]?.connected, false);
});

test('loopback PKCE uses issued client ID, serializes refreshes, revokes and reuses registration', async t => {
  using dir = fixture();
  await using store = await PlanStore.open(dir.path, vault());
  const f = identity(t, store);
  const account = await signIn(store, undefined, f.browser);
  const access = accessToken(store, account);
  const signal = new AbortController().signal;
  assert.deepEqual(await Promise.all([access(signal), access(signal)]), ['new', 'new']);
  assert.equal(await signOut(store, account), true);
  assert.equal(account.credentials, undefined);
  await assert.rejects(access(signal));
  Object.assign(f.setup, { id: '', returning: true });
  await signIn(store, account, f.browser);
  assert.equal(store.data.accounts.length, 1);
  assert.deepEqual(f.calls(), { exchanges: 2, refreshes: 1, revokes: 2 });
});

test('rejects callback and account substitution, missing grants, wrong issuer, audience, nonce or signature', async t => {
  using dir = fixture();
  await using store = await PlanStore.open(dir.path, vault());
  const f = identity(t, store);
  const initial = { ...f.setup };
  for (const fields of [{ id: '' }, { id: 'dynamic_agent_client' }, { issuer: 'unknown' }, { scopes: 'openid' },
    { nonce: 'different' }, { audience: 'other' }, { badSignature: true }]) {
    Object.assign(f.setup, initial, fields);
    await assert.rejects(signIn(store, undefined, f.browser));
    assert.deepEqual(store.data.accounts, []);
  }
  Object.assign(f.setup, initial);
  const account = await signIn(store, undefined, f.browser);
  Object.assign(f.setup, { id: 'oaiapp_other', returning: true, saved: true });
  await assert.rejects(signIn(store, account, f.browser));
  Object.assign(f.setup, { id: '', sub: 'someone-else' });
  await assert.rejects(signIn(store, account, f.browser));
  assert.equal(account.sub, 'subject');
  assert.equal(f.calls().exchanges, 7);
});

const request = (slot: string): OwnerCommand => ({
  requestId: randomUUID(), ownerId: consoleId, instruction: 'Hi',
  observation: { agentId: slotId(slot), worldId: randomUUID(), alias: slot, health: 20, food: 20,
    allowedActions: ['wait', 'speak', 'collect_logs', 'design'], inventory: { apple: 3 },
    team: [{ alias: 'Atlas', task: 'craft' }, { alias: 'Hermes', task: 'idle' }] },
});
const reply = { type: 'speak', text: 'Hello!' };
function schematicText(action:unknown) {
  const data=action as {type?:string;width:number;depth:number;strokes:string[]};
  return data?.type==='drawing'?['SCHEM '+data.width+' '+data.depth+' Harbor Reach',...data.strokes,'END'].join('\n'):JSON.stringify({action});
}

function completed(action: unknown, extra: unknown[] = []) {
  const message = { type: 'message', role: 'assistant', content: [{ type: 'output_text', text: schematicText(action) }] };
  const event = { type: 'response.completed', response: { status: 'completed', output: [message, ...extra] } };
  return new Response('data: ' + JSON.stringify(event) + '\r\n\r\ndata: [DONE]\n\n',
    { headers: { 'content-type': 'text/event-stream' } });
}

test('uncapped Astra accepts over 100 design calls but grants no chat or partial roster', async t => {
  const model = 'gpt-6.3-astra';
  const options = { id: 'a'.repeat(64), model, designOnly: true, cap: 0, consent: true, slots: [...slots] };
  assert.ok(planLaunch.safeParse(options).success);
  for (const change of [{designOnly:false}, {slots:slots.slice(1)}, {model:'other'}, {consent:false}])
    assert.ok(!planLaunch.safeParse({...options,...change}).success);
  const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), 0, async () => 'fixture', undefined, true);
  const p = plan.provider(model);
  const design = { type:'design', style:'rustic', width:5, depth:5, wood:'birch', turns:0 };
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async () => { calls++; return completed(design); });
  const signal = new AbortController().signal;
  const input = {context:'house',remoteContext:'house',memories:[]};
  await assert.rejects(p.generateStructuredPlan({...input,task:'dialogue'},signal));
  for(let i=0;i<101;i++) await p.generateStructuredPlan({...input,task:'architecture'},signal);
  assert.equal(calls,101);
  assert.equal(p.getUsageStatus().requestsRemaining,undefined);
  assert.ok(await p.checkAvailability());
});

test('Astra designs cover every agent, including fixed briefs, and never charge chat or substitute a local preview', async t => {
  const model = 'gpt-6.3-astra';
  const options = { id: 'a'.repeat(64), model, designOnly: true, cap: 100, consent: true, slots: [...slots] };
  assert.ok(planLaunch.safeParse(options).success);
  assert.ok(!planLaunch.safeParse({ ...options, model: 'other' }).success);
  assert.ok(!planLaunch.safeParse({ ...options, slots: slots.slice(1) }).success);
  const brief = (slot: string) => ({ ...request(slot), instruction: 'Design a 5x5 rustic birch house facing north' });
  const design = { type: 'design', style: 'rustic', width: 5, depth: 5, wood: 'birch', turns: 0 };
  const local = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId], requireAstra: true });
  t.after(() => local.close());
  assert.equal((await local.designArchitecture(brief('Atlas'))).action.type, 'wait');
  const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), slots.length + 1,
    async () => 'synthetic', undefined, true);
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId], requireAstra: true,
    queue: { minIntervalMs: 0 } }, undefined, plan);
  t.after(() => engine.close());
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async (url: string, req: RequestInit) => {
    assert.equal(url, resource + '/responses');
    const data = JSON.parse(String(req.body));
    assert.equal(data.model, model);
    assert.deepEqual(Object.keys(JSON.parse(data.input[0].content)).sort(), ['alias', 'instruction']);
    return completed(++calls > slots.length ? { ...design, turns: 3 } : design);
  });
  assert.equal((await engine.generateDialogue(request('Atlas'))).source, 'deterministic');
  assert.equal(calls, 0);
  for (const slot of slots) {
    const proposal = await engine.designArchitecture(brief(slot));
    assert.equal(proposal.source, 'chatgpt');
    assert.deepEqual(proposal.action, design);
  }
  assert.equal((await engine.designArchitecture(brief('Atlas'))).action.type, 'wait');
  assert.equal((await engine.designArchitecture(brief('Atlas'))).action.type, 'wait');
  assert.equal(calls, slots.length + 1);
  assert.equal(plan.provider(model).getUsageStatus().requestsRemaining, 0);
});

test('largest site and its optional surface chart fit the existing request budget', () => {
  const site = {
    width: 15, depth: 9, turns: 3, wood: 'mangrove', styles: [...StudioStyle.options],
    stage: 'middle', earth: 4096, boards: 4096, stone: 4096, district: false,
    plots: Array.from({ length: 4 }, (_, i) => ({
      east: -1, up: -1, south: 1, effort: 4096 - i, overlap: 1228, blocks: 4096,
      rows: Array<string>(12).fill('3'.repeat(15)),
    })),
  };
  assert.ok(Site.safeParse(site).success);
  const review = Site.parse({ ...site, portal: true, surroundings: Array<string>(13).fill('0WLT?1234az9h'),
    resources: { columns: 4096, sand: 1100, redSand: 1200, rock: 1200, trees: 596, timber: 'mangrove' } });
  assert.ok(Buffer.byteLength(JSON.stringify(review)) <= 4096);
  assert.ok(!Site.safeParse({ ...review, x: 10, z: -10 }).success);
  assert.ok(!Site.safeParse({ ...review, portal: false }).success);
});

test('desert reviews describe measured sources and constrain both designs to a sandstone shell', () => {
  const resources = { columns: 82, sand: 74, redSand: 0, rock: 2, trees: 0 };
  const site = Site.parse({ width: 7, depth: 7, turns: 0, wood: 'oak', styles: ['modern', 'greek'], stage: 'early',
    boards: 0, stone: 0, earth: 0, district: false, resources, shell: 'sandstone',
    plots: [{ east: 0, up: 0, south: 0, effort: 12, overlap: 0, blocks: 96, rows: Array<string>(10).fill('.......') }] });
  const input: ReasoningInput = { task: 'architecture', context: JSON.stringify(site), memories: [], site };
  assert.match(prompt(input).system, /sandstone crafted from four/);
  const vote = { type: 'design', width: 7, depth: 7, wood: 'oak', turns: 0, style: 'greek', plot: 0 };
  assert.deepEqual(parsePlan(input, { action: vote }), vote);
  assert.throws(() => parsePlan(input, { action: { ...vote, style: 'rustic' } }), /invalid_response/);
  for (const extra of [{ sand: -1 }, { trees: 10 }, { x: 10 }, { timber: 'unknown' }])
    assert.ok(!Site.safeParse({ ...site, resources: { ...resources, ...extra } }).success);
  assert.ok(!Site.safeParse({ ...site, shell: 'diamond_block' }).success);
});

test('a portal beside the house is only voted on when the survey offers one', () => {
  const plot = { east: 0, up: 0, south: 0, effort: 12, overlap: 1, blocks: 181, rows: Array<string>(10).fill('.......') };
  const site = Site.parse({ width: 7, depth: 7, turns: 0, wood: 'oak', styles: ['rustic'], stage: 'middle',
    boards: 2, stone: 7, earth: 1, district: false, plots: [plot] });
  const plain: ReasoningInput = { task: 'architecture', context: '{}', memories: [], site };
  const offered: ReasoningInput = { ...plain, site: Site.parse({ ...site, portal: true }) };
  const vote = { type: 'design', width: 7, depth: 7, wood: 'oak', turns: 0, style: 'rustic', plot: 0 };
  const fields = (input: ReasoningInput) => JSON.parse(JSON.stringify(prompt(input).format)).properties.action;
  assert.ok(fields(offered).required.includes('portal'));
  assert.ok(!('portal' in fields(plain).properties));
  assert.match(prompt(offered).system, /Nether portal/);
  assert.doesNotMatch(prompt(plain).system, /Nether portal/);
  for (const portal of [true, false]) {
    assert.deepEqual(parsePlan(offered, { action: { ...vote, portal } }), { ...vote, portal });
    assert.throws(() => parsePlan(plain, { action: { ...vote, portal } }), /invalid_response/);
  }
  assert.throws(() => parsePlan(offered, { action: { ...vote, portal: 'yes' } }), /invalid_response/);
  const { plot: _, ...plotless } = vote;
  assert.throws(() => parsePlan({ task: 'architecture', context: '{}', memories: [] }, { action: { ...plotless, portal: true } }), /invalid_response/);
});

test('mapped lighthouse reports the failed check, keeps valid geometry and never retries a paid request',async t=>{
  const model='gpt-6.3-astra';
  const grant=new ChatPlan(consoleId,new Map(slots.map(s=>[s,model])),11,async ()=>'fixture',undefined,true);
  const engine=new OlympusEngine({database:':memory:',ownerIds:[consoleId],queue:{minIntervalMs:0}},undefined,grant);
  t.after(()=>engine.close());
  const instruction='Studio draft Custom 10x10 · Create a beautiful lighthouse overlooking the water · Map 0123 · Allowed stone_bricks spruce_planks glass=1 · Drawing';
  const draft=()=>engine.designArchitecture({...request('Atlas'),instruction});
  const base=['minecraft:stone_bricks  8 8 8 1 0 1','air 2 1 2 7 7 7','air 4 1 1 4 2 1','glass 4 7 1 4 7 1'];
  const draw=(extra:string[]=[])=>({type:'drawing',width:10,depth:10,strokes:[...base,...extra]});
  const failures=[
    ['MATERIAL',draw(['lantern 4 9 4 4 9 4'])],
    ['MATERIAL',draw(['oak_log 4 9 4 4 9 4'])],
    ['STOCK',draw(['glass 5 7 1 5 7 1'])],
    ['ENTRY',draw(['stone_bricks 4 1 1 4 2 1'])],
    ['FLOATING',draw(['stone_bricks 4 17 4 4 17 4'])],
    ['BOUNDS',draw(['stone_bricks 10 0 1 9 0 1'])],
    ['SIZE',{...draw(),width:11}],
    ['FORMAT',draw(['stone_bricks 1 1 1 2 2 2 /say rejected'])],
  ] as const;
  const responses=[...failures.map(([,action])=>action),draw()];
  let calls=0;
  t.mock.method(globalThis,'fetch',async (_url:string,req:RequestInit)=>{
    const body=JSON.parse(String(req.body));
    assert.match(body.instructions,/ONLY air.*stone_bricks, spruce_planks, glass=1/);
    assert.doesNotMatch(body.instructions,/Create a beautiful/);
    if (calls===0 || calls===8 || calls===10) assert.doesNotMatch(body.instructions,/Previous validation result/);
    if (calls===5) assert.match(body.instructions,/Previous validation result. A component floated/);
    if (calls===9) assert.match(body.instructions,/Previous validation result. The drawing format failed/);
    return completed(responses[calls++]);
  });
  for(const [issue] of failures) {
    const result=await draft();
    assert.equal(result.drawingIssue,issue);
    assert.equal(result.source,'fallback');
    assert.deepEqual(result.action,{type:'wait'});
    assert.equal(grant.provider(model).getUsageStatus().lastDrawing?.issue,issue);
    assert.doesNotMatch(JSON.stringify(result),/say rejected/);
  }
  assert.equal((await engine.designArchitecture({...request('Atlas'),instruction:instruction.replace('lighthouse','tower')})).source,'chatgpt');
  responses.push(draw());
  const accepted=await draft();
  assert.equal(accepted.action.type,'schematic');
  assert.equal(accepted.action.width,10);
  assert.match(accepted.action.file,/^H4sI/);
  assert.equal(accepted.drawingIssue,undefined);
  assert.equal(calls,failures.length+2);
  responses.push(draw());
  assert.equal((await draft()).source,'chatgpt');
});

test('large Studio streams still require a single valid, tool-free, supported drawing', async t => {
  const model='gpt-6.3-astra';
  const grant=new ChatPlan(consoleId,new Map(slots.map(s=>[s,model])),5,async ()=>'fixture',undefined,true);
  const provider=grant.provider(model);
  const brief='Studio draft Custom 26x13 · A spruce house with stone bricks, a chimney, a side workshop and storage · Drawing';
  const action={type:'drawing',width:26,depth:13,strokes:['spruce_planks 0 0 0 25 4 12',
    'air 1 1 1 24 3 11','air 2 1 0 2 2 0','stone_bricks 10 0 10 11 6 11',
    'crafting_table 1 1 10 1 1 10','chest 4 1 10 8 1 10']};
  const deltas=('data: '+JSON.stringify({type:'response.output_text.delta',delta:'x',item_id:'a'.repeat(162)})+'\n\n').repeat(2500);
  assert.ok(deltas.length>512*1024);
  const stream=await completed(action).text();
  const streams=[deltas+stream, deltas+await completed(action,[{type:'function_call'}]).text(),
    deltas+stream+stream, deltas.repeat(48)+stream, deltas+await completed({...action,width:27}).text()];
  t.mock.method(globalThis,'fetch',async ()=>new Response(streams.shift(),{headers:{'content-type':'text/event-stream'}}));
  assert.match(await studioDraft(grant,brief),/^Schem H4sI/);
  assert.deepEqual(provider.getUsageStatus().lastDrawing,
    {stage:'accepted',bytes:Buffer.byteLength(deltas+stream),characters:schematicText(action).length});
  for (const stage of ['completion','completion','stream','validation']) {
    await assert.rejects(studioDraft(grant,brief));
    assert.equal(provider.getUsageStatus().lastDrawing?.stage,stage);
  }
  assert.equal(provider.getUsageStatus().requests,5);
});

test('a single Studio drawing can finish after four minutes and still respects the total queue deadline', async t => {
  t.mock.timers.enable({apis:['setTimeout']});
  const deadlines:number[]=[];
  t.mock.method(AbortSignal,'timeout',(ms:number)=>{
    deadlines.push(ms);
    const controller=new AbortController();
    setTimeout(()=>controller.abort(),ms);
    return controller.signal;
  });
  const model='gpt-6.3-astra';
  const grant=new ChatPlan(consoleId,new Map(slots.map(s=>[s,model])),2,async ()=>'fixture',undefined,true);
  const engine=new OlympusEngine({database:':memory:',ownerIds:[consoleId],queue:{minIntervalMs:0}},undefined,grant);
  t.after(()=>engine.close());
  const brief='Studio draft Custom 26x13 · A spruce house with stone bricks, a chimney, and a workshop to the left. · Drawing';
  const draw=()=>engine.designArchitecture({...request('Hades'),instruction:brief});
  const drawing={type:'drawing',width:26,depth:13,strokes:['spruce_planks 0 0 0 25 4 12',
    'air 1 1 1 24 3 11','air 2 1 0 2 2 0','stone_bricks 4 1 4 4 6 4']};
  let pending=Promise.withResolvers<Response>();
  let started=Promise.withResolvers<AbortSignal>();
  const fetch=t.mock.method(globalThis,'fetch',async(_:string,req:RequestInit)=>{
    started.resolve(req.signal!);
    return pending.promise;
  });
  const first=draw();
  const live=await started.promise;
  t.mock.timers.tick(240_000);
  assert.equal(live.aborted,false);
  pending.resolve(completed(drawing));
  assert.equal((await first).action.type,'schematic');
  assert.equal(fetch.mock.callCount(),1);
  pending=Promise.withResolvers<Response>();
  started=Promise.withResolvers<AbortSignal>();
  const second=draw();
  const slow=await started.promise;
  t.mock.timers.tick(301_000);
  assert.equal(slow.aborted,true);
  pending.reject(new Error('late'));
  assert.equal((await second).action.type,'wait');
  assert.deepEqual(deadlines,[295_000,295_000]);
  assert.equal(fetch.mock.callCount(),2);
});

test('Astra authors the blocks for both surveyed houses and standalone Studio with no template fallback', async t => {
  const model='gpt-6.3-astra';
  const grant=()=>new ChatPlan(consoleId,new Map(slots.map(s=>[s,model])),10,async ()=>'fixture',undefined,true);
  const opts={database:':memory:',ownerIds:[consoleId],queue:{minIntervalMs:0,retries:0}};
  const engine=new OlympusEngine(opts,undefined,grant());
  const local=new OlympusEngine(opts);
  t.after(()=>{ engine.close(); local.close(); });
  const house={resources:{columns:40,sand:35,redSand:0,rock:0,trees:0},stock:{},homes:0,portal:false,
    materials:['sandstone'],gatherable:['sandstone'],surroundings:Array<string>(13).fill('01234W6L89a?T')};
  const draw=()=>({...request('Athena'),instruction:'Draw a survival house',house});
  const plan={type:'drawing',width:7,depth:7,strokes:['sandstone 0 0 0 6 3 6','air 1 1 1 5 2 5',
    'air 2 1 0 2 2 0','sandstone 0 4 1 1 4 4']};
  const brief='Studio draft Custom 7x7 · Build a sandstone home · Drawing';
  const replies=[plan,plan,{...plan,strokes:[...plan.strokes,'oak_log 4 4 4 4 4 4']},
    {type:'design',style:'rustic',width:7,depth:7,wood:'oak',turns:-1},plan,plan];
  const sent:unknown[]=[];
  t.mock.method(globalThis,'fetch',async(_:string,req:RequestInit)=>{
    const body=JSON.parse(String(req.body));
    assert.deepEqual(body.reasoning,{effort:'xhigh'});
    assert.match(body.instructions,/SCHEM width depth/);
    assert.doesNotMatch(body.instructions,/compact JSON|96 strokes/);
    sent.push({model:body.model,input:JSON.parse(body.input[0].content),instructions:body.instructions});
    return completed(replies.shift());
  });
  await assert.rejects(local.designArchitecture(draw()));
  await assert.rejects(engine.designArchitecture({...draw(),ownerName:'Human'}));
  const withCoordinate={...house,x:90};
  await assert.rejects(engine.designArchitecture({...draw(),house:withCoordinate}));
  await assert.rejects(engine.designArchitecture({...draw(),house:{...house,surroundings:[]}}));
  const file=(await engine.designArchitecture(draw())).action;
  assert.equal(file.type,'schematic');
  assert.equal(file.depth,7);
  const preview={...draw(),preview:true as const,instruction:'Make a desert house'};
  assert.deepEqual((await engine.designArchitecture(preview)).action,file);
  for(let i=0;i<2;i++) assert.equal((await engine.designArchitecture(draw())).action.type,'wait');
  assert.equal((await engine.designArchitecture({...draw(),house:{...house,gatherable:[],stock:{sandstone:3}}})).action.type,'wait');
  const receipt=await studioDraft(grant(),brief);
  assert.equal(receipt,'Schem '+file.file);
  assert.equal(sent.length,6);
  for(const [index,data] of sent.entries()) {
    const request=data as {model:string;input:unknown;instructions:string};
    assert.equal(request.model,model);
    assert.match(request.instructions,/from scratch/);
    assert.match(request.instructions,/hollow roof/);
    assert.match(request.instructions,/isolated adjacent pairs/);
    if(index===1) assert.deepEqual(request.input,{...house,brief:preview.instruction});
    else if(index<4) assert.deepEqual(request.input,house);
  }
});

test('only the all-Astra design launch can review anonymous plots, within cap and current offers', async t => {
  const model = 'gpt-6.3-astra';
  const plot = { east: 0, up: 0, south: 0, effort: 12, overlap: 1, blocks: 181,
    rows: ['.......', '.......', '..F....', 'T......', ...Array<string>(5).fill('.......'), '......1'] };
  const vote = { type: 'design', width: 7, depth: 7, wood: 'oak', turns: 0, style: 'rustic', plot: 1 };
  const surroundings = Array<string>(13).fill('01234W6L89a?T');
  const site = { width: 7, depth: 7, turns: 0, wood: 'oak', styles: ['medieval', 'rustic'], stage: 'early', surroundings,
    resources: { columns: 131, sand: 14, redSand: 0, rock: 10, trees: 32, timber: 'oak' },
    boards: 2, stone: 7, earth: 1, district: false, plots: [plot, { ...plot, east: 1 }] } as const;
  const review = () => ({ ...request('Athena'), instruction: 'Review surveyed house site',
    site: { ...site, styles: [...site.styles], plots: [...site.plots] } });
  const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), 4, async () => 'fixture', undefined, true);
  const opts = { database: ':memory:', ownerIds: [consoleId], queue: { minIntervalMs: 0 } };
  const engine = new OlympusEngine(opts, undefined, plan);
  const local = new OlympusEngine(opts);
  t.after(() => { engine.close(); local.close(); });
  const responses = [vote, { ...vote, style: 'fantasy' }, { ...vote, plot: 2 }, { ...vote, turns: 1 }];
  t.mock.method(globalThis, 'fetch', async (_: string, req: RequestInit) => {
    const data = JSON.parse(String(req.body));
    assert.equal(data.model, model);
    assert.deepEqual(JSON.parse(data.input[0].content), site);
    assert.match(data.instructions, /observed surface columns/);
    assert.match(data.instructions, /zero-based plot/);
    return completed(responses.shift());
  });
  await assert.rejects(local.designArchitecture(review()));
  await assert.rejects(engine.designArchitecture({ ...review(), ownerName: 'Human' }));
  await assert.rejects(engine.designArchitecture({ ...review(), instruction: 'dig here' }));
  await assert.rejects(engine.designArchitecture({ ...review(), site: { ...review().site,
    plots: [{ ...plot, rows: ['...!'] }] } }));
  for (const invalid of [surroundings.slice(1), [...surroundings, '0'.repeat(13)], ['bad', ...surroundings.slice(1)],
    ['-1,8,-1,9,-1,', ...surroundings.slice(1)], ['X'.repeat(13), ...surroundings.slice(1)]]) {
    await assert.rejects(engine.designArchitecture({ ...review(), site: { ...review().site, surroundings: invalid } }));
  }
  assert.deepEqual((await engine.designArchitecture(review())).action, vote);
  for (let i = 0; i < 4; i++) assert.equal((await engine.designArchitecture(review())).action.type, 'wait');
  assert.equal(responses.length, 0);
  assert.equal(plan.provider(model).getUsageStatus().requestsRemaining, 0);
});

test('only the console design grant can submit a district, once per request within the shared cap', async t => {
  const model = 'gpt-6.3-astra';
  const center = { east: 0, up: 1, south: 4 };
  const district = { stage: 'early' as const, wood: 'oak' as const, boards: 22, stone: 48, focus: 'path' as const,
    homes: [center], candidates: [{ kind: 'road' as const, ...center, endEast: -4, endSouth: 4, group: 0, effort: 5 }] };
  const action = { type: 'design', width: 7, depth: 7, wood: 'oak', turns: -1, style: 'hearth', district: [0] };
  const review = () => ({ ...request('Hestia'), instruction: 'Review surveyed district', district });
  const opts = { database: ':memory:', ownerIds: [consoleId], queue: { minIntervalMs: 0 } };
  const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), 2, async () => 'fixture', undefined, true);
  const engine = new OlympusEngine(opts, undefined, plan);
  const plain = new OlympusEngine(opts);
  const chat = new OlympusEngine(opts, undefined, new ChatPlan(consoleId, new Map([['Hestia', model]]),
    2, async () => 'fixture'));
  t.after(() => { engine.close(); plain.close(); chat.close(); });
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async (url: string, req: RequestInit) => {
    const data = JSON.parse(String(req.body));
    assert.equal(url, resource + '/responses');
    assert.equal(data.model, model);
    assert.equal(data.store, false);
    assert.deepEqual(JSON.parse(data.input[0].content), {
      stage: 'early', wood: 'oak', boards: 22, stone: 48, focus: 'path', homes: [[0, 1, 4]],
      candidates: [[0, 'road', 0, 1, 4, -4, 4, 5]],
    });
    assert.doesNotMatch(data.instructions, /Hestia|Hermes|Atlas|Visitor|apple/u);
    return completed(++calls === 1 ? action : { ...action, district: [1] });
  });
  await assert.rejects(plain.designArchitecture(review()));
  await assert.rejects(chat.designArchitecture(review()));
  await assert.rejects(engine.designArchitecture({ ...review(), instruction: 'Build whatever I type' }));
  await assert.rejects(engine.designArchitecture({ ...review(), ownerName: 'Visitor' }));
  await assert.rejects(engine.designArchitecture({ ...review(), ownerId: randomUUID() }));
  await assert.rejects(engine.designArchitecture({ ...review(), observation: { ...review().observation, agentId: randomUUID() } }));
  assert.equal(calls, 0);
  const first = review();
  const proposal = await engine.designArchitecture(first);
  assert.equal(proposal.source, 'chatgpt');
  assert.deepEqual(proposal.action, action);
  assert.deepEqual(await engine.designArchitecture(first), proposal);
  await assert.rejects(engine.designArchitecture({ ...first, district: { ...district, boards: 2 } }), /reused/);
  assert.equal(calls, 1);
  assert.equal((await engine.designArchitecture(review())).action.type, 'wait');
  assert.equal((await engine.designArchitecture(review())).action.type, 'wait');
  assert.equal(plan.provider(model).getUsageStatus().requestsRemaining, 0);
  assert.equal(calls, 2);
});

test('headerless plan SSE requires a valid envelope, a completed message and no tools', async t => {
  const plan = new ChatPlan(consoleId, new Map([['Atlas', 'a']]), 6, async () => 'fixture');
  const input = { context: '', remoteContext: '{}', memories: [], task: 'dialogue' as const };
  const stream = await completed(reply).text();
  const raw = (s: string) => new Response(Buffer.from(s));
  const list = [
    raw('event: response.completed\n' + stream),
    raw('<html>\n\n' + stream),
    raw('data: {"type":"response.created"}\n\n'),
    raw(await completed(reply, [{ type: 'function_call' }]).text()),
    new Response(stream, { headers: { 'content-type': 'text/html' } }),
    raw(stream + stream),
  ];
  t.mock.method(globalThis, 'fetch', async () => list.shift());
  const invoke = () => plan.provider('a').generateStructuredPlan(input, new AbortController().signal);
  assert.deepEqual(await invoke(), reply);
  for (let i = 0; i < 5; i++) await assert.rejects(invoke());
  assert.equal(list.length, 0);
});

test('interactive plan uses a private allowlisted input, only chosen slots, console and tasks, with one shared launch cap', async t => {
  const extraOwner = randomUUID();
  const token = async () => 'synthetic';
  const plan = new ChatPlan(consoleId, new Map([['Atlas', 'a'], ['Hermes', 'b']]), 2, token);
  const engine = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId, extraOwner],
    queue: { minIntervalMs: 0 } }, undefined, plan);
  t.after(() => engine.close());
  const calls: string[] = [];
  const design = { type: 'design', style: 'watchtower', width: 7, depth: 7, wood: 'oak', turns: -1 };
  t.mock.method(globalThis, 'fetch', async (url: string, request: RequestInit) => {
    assert.equal(new Headers(request.headers).get('authorization'), 'Bearer synthetic');
    assert.equal(request.redirect, 'error');
    if (url === resource + '/models') {
      return Response.json({ models: [{ slug: 'a', display_name: 'Model A', visibility: 'list' },
        { slug: 'b', display_name: 'Model B', visibility: 'hidden' }] });
    }
    assert.equal(url, resource + '/responses');
    const data = JSON.parse(String(request.body));
    assert.deepEqual(Object.keys(data).sort(), ['input', 'instructions', 'model', 'store', 'stream']);
    assert.equal(data.stream, true);
    assert.equal(data.store, false);
    const facts = JSON.parse(data.input[0].content);
    assert.deepEqual(Object.keys(facts).sort(), data.model === 'a' ? ['alias', 'instruction', 'team'] : ['alias', 'instruction']);
    calls.push(data.model);
    return completed(data.model === 'a' ? reply : design);
  });
  assert.deepEqual((await catalog(token)).map(row => row.slug), ['a']);
  await assert.rejects(engine.generateDialogue({ ...request('Atlas'), ownerId: extraOwner }), /Unauthorized/);
  assert.equal((await engine.interpretCommand(request('Atlas'))).source, 'deterministic');
  assert.equal((await engine.generateDialogue(request('Ares'))).source, 'deterministic');
  assert.equal(engine.allowsSituation(slotId('Atlas')), false);
  const visitor = { ...request('Atlas'), instruction: 'tell a story', ownerId: randomUUID(), ownerName: 'Alex' };
  visitor.observation.allowedActions = ['speak', 'wait'];
  assert.equal((await engine.playerDialogue(visitor)).source, 'fallback');
  assert.equal(calls.length, 0);
  const dialogue = await engine.generateDialogue(request('Atlas'));
  assert.equal(dialogue.source, 'chatgpt');
  assert.deepEqual(dialogue.action, reply);
  assert.deepEqual((await engine.designArchitecture({ ...request('Hermes'), instruction: 'Design a watchtower' })).action, design);
  assert.equal((await engine.generateDialogue(request('Atlas'))).source, 'fallback');
  assert.deepEqual(calls, ['a', 'b']);
});

test('plan declines automation, tools, gameplay actions, excess output and HTTP error retries', async t => {
  let count = 0;
  const alerts: string[] = [];
  const plan = new ChatPlan(consoleId, new Map([['Atlas', 'a']]), 10, async () => 'fixture', issue => alerts.push(issue));
  assert.throws(() => plan.provider('unassigned'));
  const provider = plan.provider('a');
  const input = { context: '', remoteContext: '{}', memories: [], task: 'dialogue' as const };
  const signal = new AbortController().signal;
  t.mock.method(globalThis, 'fetch', async () => {
    count++;
    if (count === 1) return completed(reply, [{ type: 'function_call' }]);
    if (count === 2) return completed({ type: 'collect_logs', count: 10 });
    if (count === 3) return completed({ type: 'speak', text: 'x'.repeat(600_000) });
    return new Response('No more', { status: 429, headers: { 'retry-after': '120' } });
  });
  await assert.rejects(provider.generateStructuredPlan({ ...input, task: 'situation' }, signal));
  for (let n = 0; n < 5; n++) await assert.rejects(provider.generateStructuredPlan(input, signal));
  assert.equal(count, 4);
  assert.deepEqual(alerts, ['limit']);
  assert.ok((provider.getUsageStatus().cooldownMs ?? 0) > 119000);
  assert.equal(provider.getUsageStatus().completed, 0);
});
