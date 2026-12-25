// From a request to a standing building without a provider. Run after npm test in controller, from a disposable checkout:
//   node controller/test/fixtures/astra-flow.mjs house [-PlabCrew=4 ...]
//   node controller/test/fixtures/astra-flow.mjs cancel        an order that is cancelled before the drawing arrives
//   node controller/test/fixtures/astra-flow.mjs studio cottage [-PlabRaw=clay:64 ...]
//   node controller/test/fixtures/astra-flow.mjs plan aurelia [...]
// A name stands for a file in controller/src/examples, a path for any other drawing or city. --check stops before the server.
// In every case the stand-in first answers with a drawing that cannot stand, so the repair round is part of the run.
// It answers inside this process. No profile, account, network provider or saved database. OLYMPUS_TEST_GRADLE names
// another way to start Gradle, for a machine that queues its test servers.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { copyFile, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import assert from 'node:assert/strict';
import { consoleId } from '../../build/src/contracts.js';
import { slots } from '../../build/src/profiles.js';
import { ChatPlan } from '../../build/src/plan-provider.js';
import { studioDraft } from '../../build/src/desktop-plan.js';
import { reviewDrawing } from '../../build/src/house-drawing.js';
import { OlympusEngine } from '../../build/src/engine.js';
import { listenBridge } from '../../build/src/bridge.js';
import { homestead } from './homestead.mjs';

const check=process.argv.includes('--check'), given=process.argv.slice(2).filter(a=>a!=='--check');
const [mode='house', ...rest]=given;
assert.ok(['house','cancel','studio','plan'].includes(mode),'Name house, cancel, studio or plan');
const folder=await mkdtemp(join(tmpdir(),'olympus-flow-'));
const want=join(folder,'want.json'), file=join(folder,'Studio-Flow.schem');
/** The cells as TypeScript reads them. The scene compares the world with this, not with the server's reading. */
const expect=({width,depth,height,cells,palette})=>writeFile(want,JSON.stringify({width,depth,height,
  // Ground that the drawing leaves alone. Everything else that is not named has to be air.
  ground:Array.from(cells.subarray(0,width*depth)).flatMap((v,i)=>v?[]:[i]),
  cells:Array.from(cells).flatMap((v,i)=>v>1?[[i%width,Math.floor(i/(width*depth)),Math.floor(i/width)%depth,palette[v]]]:[])}));
let calls=0, answer, broken;
globalThis.fetch=async (_url,req)=>{
  calls++;
  const body=JSON.parse(req.body);
  assert.equal(body.model,'gpt-6.3-astra');
  // The provider hides what goes wrong in a request, so the first broken promise is kept and shown at the end.
  let action;
  try { action=await answer(JSON.parse(body.input[0].content)); } catch(error) { broken??=error; throw error; }
  const output=[{type:'message',role:'assistant',content:[{type:'output_text',text:JSON.stringify({action})}]}];
  const data={type:'response.completed',response:{status:'completed',output}};
  return new Response('data: '+JSON.stringify(data)+'\n\n',{headers:{'content-type':'text/event-stream'}});
};
const plan=()=>new ChatPlan(consoleId,new Map(slots.map(s=>[s,'gpt-6.3-astra'])),0,async()=>'fixture',undefined,true);
/** The first answer names a block that does not exist. The request for a repair has to say so. */
let advice=0;
function withRepair(drawing,request) {
  if(!request.problems) return {...drawing,strokes:[...drawing.strokes,'marble_bricks 1 1 1 2 1 1']};
  // A sound drawing may come back once more with advice. The stand-in is sure of its design.
  if(!request.problems.some(p=>p.includes('marble_bricks'))) { advice++; console.log('ASTRA_FLOW advice '+request.problems.join(' | ')); }
  assert.ok(request.request&&request.yourLastAnswer,'A repair holds the request and the last answer');
  return drawing;
}
/** What a studio request brought back, or the reason in words. */
async function draft(message) {
  const receipt=await studioDraft(plan(),message);
  if(broken) throw broken;
  assert.ok(receipt.startsWith('Astra '),receipt);
  return receipt;
}
async function scene(args,env) {
  if(check) return;
  const win=process.platform==='win32', runner=process.env.OLYMPUS_TEST_GRADLE;
  const all=[':server:smokeSiteLab','-PsiteLab=AstraFlowProbe',`-PlabCase=${mode==='plan'?'studio':mode}`,`-PlabWant=${want}`,...args];
  const child=runner?spawn(runner,all,{env,stdio:'inherit'})
    :spawn(win?'cmd.exe':'./gradlew',[...(win?['/d','/c','gradlew.bat']:[]),'--offline','--console=plain',...all],{env,stdio:'inherit',windowsHide:true});
  const [code]=await once(child,'exit');
  assert.equal(code,0,'The scene failed');
}
const load=async name=>JSON.parse(await readFile(/[./\\]/.test(name)?name:new URL(`../../src/examples/${name}.json`,import.meta.url),'utf8'));
const drawingOf=({width,depth,strokes})=>({type:'drawing',width,depth,strokes});
try {
  const env={...process.env};
  delete env.OLYMPUS_INSTANCE_DIR;
  if (mode==='house'||mode==='cancel') {
    let drawing;
    answer=async request=>{
      if(mode==='cancel'&&!check) await new Promise(done=>setTimeout(done,5000));
      if(!drawing) {
        assert.equal(request.surroundings.length,13);
        assert.ok(request.resources.columns>0&&!request.styles);
        assert.ok(request.offer?.length,'The request offers materials');
        drawing=homestead(request);
        const review=reviewDrawing(drawing,{limits:'house'});
        assert.deepEqual(review.issues,[]);
        await expect(review);
        console.log('ASTRA_FLOW offer='+request.offer.join(' | ')+' strokes='+drawing.strokes.length);
      }
      return withRepair(drawing,request);
    };
    if(check) {
      await answer({surroundings:Array(13).fill(''),resources:{columns:1},offer:['obtainable spruce: spruce_log spruce_planks']});
      calls=2;
    } else {
      const engine=new OlympusEngine({database:':memory:',ownerIds:[consoleId]},undefined,plan());
      const bridge=await listenBridge(engine);
      try {
        await scene(rest,{...env,OLYMPUS_BRIDGE_PORT:String(bridge.port),OLYMPUS_BRIDGE_TOKEN:bridge.token,OLYMPUS_ASTRA_HOUSES:'1'});
      } finally { await bridge.close(); engine.close(); }
    }
    if(mode==='cancel'&&!check) assert.equal(calls,1,'One request and no repair after the cancel');
    else assert.equal(calls,2+advice,'One drawing and one repair');
  } else {
    const [name=mode==='plan'?'aurelia':'cottage',...args]=rest, example=await load(name);
    const { schematicBytes }=await import('../../../desktop/src/studio/schematic.ts');
    let design;
    if(mode==='studio') {
      // The same steps as Generate, Save and Build in the desktop: request, answer, receipt, checked plan, exported file.
      const { drawingRequest, planOf, readDrawing }=await import('../../../desktop/src/studio/drawing.ts');
      const drawing=drawingOf(example);
      answer=request=>withRepair(drawing,request);
      const { message, size }=drawingRequest(`${example.brief??'A fixture'} ${drawing.width}x${drawing.depth}`,{});
      const read=readDrawing(await draft(message),size);
      design=planOf(read.review,'Flow');
      assert.equal(calls,2+advice,'One drawing and one repair');
      await expect(read.review);
    } else {
      // The same steps as the megabase page: master plan, one request for each section with its neighbours, one file.
      const base=await import('../../../desktop/src/studio/base.ts');
      const size={width:example.plan.width,depth:example.plan.depth};
      answer=()=>example.plan;
      const key=base.planKey(example.plan);
      let book=base.withPlan({...base.initialBase,size},base.readPlan(await draft(base.baseRequest(example.brief,size)),size));
      for(let next; (next=base.nextSection(book.design,new Set())); ) {
        const { id, width, depth }=next, drawing={type:'drawing',width,depth,strokes:example.drawings[id]};
        answer=request=>{
          assert.deepEqual([request.width??request.request.width,request.depth??request.request.depth],[width,depth]);
          return withRepair(drawing,request);
        };
        book=base.withDrawing(book,key,id,base.readSection(book.design.plan,id,await draft(base.sectionRequest(book.design,id))));
      }
      assert.equal(calls,1+2*example.plan.sections.length+advice,'One plan, then a drawing and a repair for each section');
      design=base.mergeBase(book.design);
      const { height, grid }=design;
      await expect({...size,height,cells:grid.cells,palette:grid.palette});
    }
    await writeFile(file,await schematicBytes(design));
    // A place to keep the file for a look in the desktop or in another scene.
    if(process.env.FLOW_KEEP) { await copyFile(file,process.env.FLOW_KEEP); await copyFile(want,process.env.FLOW_KEEP+'.json'); }
    console.log('ASTRA_FLOW '+name+' answers='+calls+' blocks='+design.grid.blocks+' size='+[design.width,design.height,design.depth].join('x'));
    await scene([`-PlabFile=${file}`,...args],env);
  }
} finally { await rm(folder,{recursive:true,force:true}); }
