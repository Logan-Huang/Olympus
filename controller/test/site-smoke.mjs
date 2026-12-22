// Run explicitly after npm run build. No account, player save, shared memory or external requests.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import assert from 'node:assert/strict';
const isolated = process.argv.includes('--isolated');
const src = isolated ? '../.work/district-build/src/' : '../build/src/';
const { listenBridge, OlympusEngine } = await import(src + 'index.js');
const { consoleId, childEnvironment } = await import(src + 'launcher.js');
const { ChatPlan } = await import(src + 'plan-provider.js');
const { slots } = await import(src + 'profiles.js');

const model = 'gpt-6.3-astra';
const studio = process.argv.includes('--studio');
const district = process.argv.includes('--district');
assert.ok(!studio || !district, 'Choose one smoke scenario at a time');
const plan = new ChatPlan(consoleId, new Map(slots.map(s => [s, model])), studio ? 4 : 1, async () => 'fixture', undefined, true);
const engine = new OlympusEngine({ database: ':memory:', ownerIds: [consoleId], requireAstra: true }, undefined, plan);
const bridge = await listenBridge(engine);
let calls = 0;
let selected = false;
let built = false;
const attempts = [];
if (district) {
  const record = engine.experience.bind(engine);
  engine.experience = event => {
    record(event);
    if (event.skill === 'districtwork') attempts.push(event);
  };
}
function answer(action) {
  calls++;
  const event = { type: 'response.completed', response: { status: 'completed', output: [
    { type: 'message', role: 'assistant', content: [{ type: 'output_text', text: JSON.stringify({ action }) }] },
  ] } };
  return new Response('data: ' + JSON.stringify(event) + '\n\ndata: [DONE]\n\n', { headers: { 'content-type': 'text/event-stream' } });
}
globalThis.fetch = async (_, req) => {
  const request = JSON.parse(req.body);
  assert.equal(request.model, model);
  const s = JSON.parse(request.input[0].content);
  assert.ok(Buffer.byteLength(request.input[0].content) <= 4096);
  if (district) {
    assert.equal(s.focus, 'bridge');
    assert.deepEqual(s.homes, []);
    assert.deepEqual(Object.keys(s).filter(k => k !== 'surroundings').sort(),
      ['boards', 'candidates', 'focus', 'homes', 'stage', 'stone', 'wood']);
    const crossing = s.candidates.find(([group, kind]) => group === 0 && kind === 'bridge');
    assert.ok(crossing, 'Expected a surveyed crossing in group 0');
    const [, , east, , south, endEast, endSouth] = crossing;
    assert.ok(east === endEast || south === endSouth);
    assert.equal(Math.abs(endEast - east) + Math.abs(endSouth - south) + 1, 3);
    console.log('OFFLINE DISTRICT bridge length=3 homes=0 group=0');
    return answer({ type:'design', style:'tide', wood:s.wood, width:7, depth:7, turns:-1, district:[0] });
  }
  if (studio && calls===0) {
    assert.deepEqual(Object.keys(s).sort(), ['alias', 'instruction']);
    assert.equal(s.alias, 'Atlas');
    assert.match(s.instruction, /^Studio draft Custom 13x20 · Build a gorgeous house/);
    assert.match(request.instructions, /"concept"/);
    return answer({ type:'design', style:'hearth', wood:'spruce', width:13, depth:20, turns:0,
      studio:{facade:'timber',skyline:'grand',garden:'meadow'}, finish:{panel:'stone_bricks',tile:'mixed'},
      concept:{archetype:'castle',massing:'courtyard',roof:'flat',cap:'cone',storeys:3,towers:4,windows:'slit',
        ornament:'ornate',features:['battlements','gatehouse','banners'],palette:'royal',floor:'border',rooms:['dining','library']} });
  }
  if (studio && calls===3) {
    assert.ok(s.instruction.startsWith('Studio draft Manor ·'));
    return answer({type:'design',style:'briarwest',wood:'birch',width:15,depth:9,turns:-1,
      studio:{facade:'timber',skyline:'twin',garden:'meadow'}});
  }
  if (studio && calls===1) {
    assert.ok(s.instruction.startsWith('Studio Gallery · Give the timber portico'));
    assert.match(request.instructions,/tidewest/);
    assert.match(request.instructions,/cobbled_deepslate/);
    assert.match(request.instructions,/sandstone/);
    assert.doesNotMatch(request.instructions,/netherite_block|beacon/);
    return answer({type:'design',style:'tide',wood:'spruce',width:11,depth:7,turns:0,
      finish:{panel:'stone_bricks',tile:'mixed'},
      studio:{facade:'clock',skyline:'grand',garden:'rose'}});
  }
  assert.equal(s.surroundings?.length, 13);
  assert.ok(s.surroundings.every(row => /^[0-9a-zWLT?]{13}$/.test(row)));
  assert.ok(s.surroundings.some(row => /[0-9a-z]/.test(row)));
  console.log('OFFLINE SURROUNDINGS', s.surroundings.join(' '));
  if (studio) {
    assert.deepEqual(s.styles,['tide']);
    return answer({type:'design',style:'tide',wood:'spruce',width:11,depth:7,turns:0,plot:0});
  }
  const rows = s.plots[0].rows;
  assert.deepEqual(rows.slice(-2), ['2'.repeat(11), '3'.repeat(11)]);
  assert.equal(rows.join('').split('F').length - 1, 1);
  assert.equal(rows[3][1], 'T');
  assert.equal(s.plots[1].rows[3][1], 'F');
  assert.equal(s.turns, 0);
  assert.deepEqual(s.styles, ['rustic']);
  const action = { type: 'design', style: 'rustic', wood: 'spruce', width: 11, depth: 7, turns: 0, plot: 1 };
  console.log('OFFLINE SITE', rows.join(' '));
  return answer(action);
};

try {
  const windows = process.platform === 'win32';
  const args = district ? [':server:smokeWorks', '-Pdistrict=true', '--console=plain', '--max-workers=3'] :
    studio ? [':server:smokeBayHouse','-PfastProbe=true','-PgalleryStyle=tide','-PgalleryGable=true',
    '-PstudioRequest=true','--console=plain','--max-workers=3'] :
    [':server:smokeBayHouse', '-PfastProbe=true', '-PgalleryStyle=rustic', '-PgalleryGable=true',
    '-PgalleryTerrace=true', '-Pmeadow=true', '-PmeadowDip=true', '-PsiteVote=true', '--console=plain', '--max-workers=3'];
  if (isolated) args.push('--offline', '--project-cache-dir', '.work/district-gradle',
    '--init-script', 'controller/test/isolated.gradle');
  const env = childEnvironment(process.env);
  delete env.OLYMPUS_INSTANCE_DIR;
  const child = spawn(windows ? 'cmd.exe' : './gradlew', windows ? ['/d', '/c', 'gradlew.bat', ...args] : args,
    { cwd: new URL('../../', import.meta.url), windowsHide: true,
      env: { ...env, OLYMPUS_BRIDGE_PORT: String(bridge.port), OLYMPUS_BRIDGE_TOKEN: bridge.token },
      stdio: ['ignore', 'pipe', 'inherit'] });
  let tail = '';
  child.stdout.on('data', block => {
    process.stdout.write(block);
    tail = (tail + block).slice(-8192);
    selected ||= tail.includes(district ? 'event=district_approved' : 'event=site_review source=chatgpt plot='+(studio?0:1));
    built ||= tail.includes('DISTRICT_WORKS');
  });
  const [code] = await once(child, 'close');
  assert.equal(code, 0);
  assert.equal(calls, studio?4:1);
  assert.ok(selected, 'Server must execute a validated review, never fall through to the default silently');
  if (district) {
    assert.ok(built, 'Expected a verified material debit and completed bridge');
    assert.deepEqual(attempts.map(a => a.status), ['failed', 'succeeded']);
    assert.equal(attempts[0].agentId, attempts[1].agentId);
    assert.notEqual(attempts[0].eventId, attempts[1].eventId, 'A retry must report a new experience');
  }
} finally {
  await bridge.close();
  engine.close();
}
