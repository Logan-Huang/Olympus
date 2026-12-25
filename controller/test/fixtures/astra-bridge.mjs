// Run after npm test from a disposable Gradle checkout. No profile, network provider or persistent database.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import assert from 'node:assert/strict';
import { consoleId } from '../../build/src/contracts.js';
import { slots } from '../../build/src/profiles.js';
import { ChatPlan } from '../../build/src/plan-provider.js';
import { OlympusEngine } from '../../build/src/engine.js';
import { listenBridge } from '../../build/src/bridge.js';

let calls=0;
globalThis.fetch=async (_url,req)=>{
  calls++;
  const body=JSON.parse(req.body);
  const site=JSON.parse(body.input[0].content);
  assert.equal(body.model,'gpt-6.3-astra');
  assert.equal(body.reasoning.effort,'xhigh');
  assert.ok(site.surroundings.length===13 && site.resources.columns>0 && !site.styles);
  if (site.offer) {
    assert.ok(site.offer.some(line=>/\bsandstone\b/.test(line)));
    assert.ok(site.offer.some(line=>/\bglass\b/.test(line)));
  } else assert.ok(site.stock.sandstone>=97 && site.materials.includes('glass'));
  const action={type:'drawing',width:6,depth:5,strokes:['sandstone 0 0 0 5 3 4','air 1 1 1 4 2 3',
    'air 1 1 0 1 2 0','glass 3 2 0 4 2 0','sandstone 0 4 2 2 4 2']};
  const output=[{type:'message',role:'assistant',content:[{type:'output_text',text:['SCHEM 6 5 Dune House',...action.strokes,'END'].join('\n')}]}];
  const data={type:'response.completed',response:{status:'completed',output}};
  return new Response('data: '+JSON.stringify(data)+'\n\n',{headers:{'content-type':'text/event-stream'}});
};
const plan=new ChatPlan(consoleId,new Map(slots.map(s=>[s,'gpt-6.3-astra'])),1,async()=>'fixture',undefined,true);
const engine=new OlympusEngine({database:':memory:',ownerIds:[consoleId]},undefined,plan);
const bridge=await listenBridge(engine);
try {
  const env={...process.env, OLYMPUS_BRIDGE_PORT:String(bridge.port), OLYMPUS_BRIDGE_TOKEN:bridge.token,
    OLYMPUS_ASTRA_HOUSES:'1', OLYMPUS_TEST_DRAWING:process.argv.includes('--founding')?'founding':'mock'};
  delete env.OLYMPUS_INSTANCE_DIR;
  const win=process.platform==='win32';
  const args=['--offline','--console=plain','--max-workers=3',':server:smokeSchematic','-PschematicHands=astraBridge'];
  const child=spawn(win?'cmd.exe':'./gradlew',win?['/d','/c','gradlew.bat',...args]:args,
    {env,stdio:'inherit',windowsHide:true});
  const [code]=await once(child,'exit');
  assert.equal(code,0);
  assert.equal(calls,1);
} finally {
  await bridge.close();
  engine.close();
}
