import { test } from 'node:test';
import assert from 'node:assert/strict';
import { jobRecord,outcome,restoreJobs,type Job } from '../src/studio/desk.ts';
import { append,bookRecord,drawnSpan,initialBook,restoreBook,revise } from '../src/studio/brief.ts';
import { noteText,Body,bodyLimit,restoreThread,updateThread,type Note } from '../src/inboxData.ts';

const nonce='099f59aa-b213-4acf-a8b9-2b42de59e123',world='town/overworld';
const job:Job={id:nonce,world,alias:'Atlas',since:1000,order:{kind:'section',plan:'0123abcd',section:'gate'}};
const note=(extra:Partial<Note>={}):Note=>({nonce,alias:'Atlas',slot:'Atlas',purpose:'design',text:'Studio draft',sentAt:1000,...extra});
const reply={nonce,alias:'Atlas',purpose:'design',status:'succeeded',elapsedMs:90_000,text:'Astra {}',timestamp:91_000,source:'chatgpt'} as const;

test('An answer finds its order wherever the owner is, and every failure keeps a plain reason',()=>{
  assert.equal(outcome(job,[note()],world,true,30_000),undefined);
  assert.equal(outcome(job,[],undefined,false,30_000),undefined);
  assert.deepEqual(outcome(job,[note({reply})],world,true,92_000),{text:'Astra {}'});
  assert.deepEqual(outcome(job,[note({reply:{...reply,status:'failed',text:'Refused after 3 tries: Floating blocks at 3 9 4'}})],world,true,92_000),
    {reason:'Refused after 3 tries: Floating blocks at 3 9 4'});
  for(const end of [outcome(job,[note()],'other',true,2000),outcome(job,[note({unconfirmed:true})],world,true,2000),
    outcome(job,[],world,true,20_000),outcome(job,[note({reply:{...reply,source:'fallback'}})],world,true,2000)])
    assert.ok(end&&'reason' in end&&end.reason);
});

test('Orders under way are remembered, those of this window are not',()=>{
  const rows=jobRecord([job,{...job,id:'x',standalone:true}]);
  assert.deepEqual(restoreJobs(structuredClone(rows)),[job]);
  assert.deepEqual(restoreJobs([{id:1},...rows]),[job]);
  assert.deepEqual(restoreJobs('nothing'),[]);
});

test('A design may take fifteen minutes, talk may not, and only a design may be long',()=>{
  assert.ok(Body.safeParse('x'.repeat(8000)).success);
  assert.equal(bodyLimit('talk'),512);
  const poll=(now:number,purpose:Note['purpose'])=>updateThread([note({purpose})],null,'w',now)[0]!.unconfirmed;
  assert.equal(poll(240_000,'design'),undefined);
  assert.equal(poll(300_000,'design'),undefined);
  assert.equal(poll(900_000,'design'),undefined);
  assert.equal(poll(912_000,'design'),true);
  assert.equal(outcome(job,[],undefined,false,900_000),undefined);
  assert.ok(outcome(job,[],undefined,false,912_000)?.hasOwnProperty('reason'));
  const late={...reply,elapsedMs:898_000,timestamp:899_000};
  const page={version:1,worldId:nonce,timestamp:900_000,replies:[late]};
  assert.deepEqual(updateThread([note()],page,nonce,900_000)[0]?.reply,late);
  assert.equal(restoreThread([note({reply:late})],900,900_000)[0]?.reply?.elapsedMs,898_000);
  assert.equal(poll(52_000,'talk'),true);
  const long={...note({text:'x'.repeat(4000)})};
  assert.equal(restoreThread([long,{...long,purpose:'talk'}],1,2000).length,1);
});

test('Conversations show the wish and the result, not the measured site or the strokes',()=>{
  assert.equal(noteText('Studio draft Custom 48x40 · A hall · with a dome · Map '+'0'.repeat(180)+' · Local samples sand 3 · Drawing'),
    'Design 48 × 40 · A hall · with a dome');
  assert.equal(noteText('Studio draft Custom 9x9 · Section {"base":"Aurelia","section":{"id":"gate_house"}} · Drawing'),'Design 9 × 9 · Section gate house');
  assert.equal(noteText('Studio master plan 128x128 · A city · Plan'),'Master plan 128 × 128 · A city');
  assert.equal(noteText('Astra {"type":"drawing","width":9,"depth":8,"strokes":["a","b"]}'),'Drew 9 × 8 blocks in 2 strokes.');
  assert.equal(noteText('Astra {"type":"masterplan","name":"Aurelia","sections":[1,2,3]}'),'Planned Aurelia with 3 sections.');
  assert.equal(noteText('Astra {broken'),'Astra {broken');
  assert.equal(noteText('How are you?'),'How are you?');
});

test('Drawings outlive a restart, and a late one never replaces newer work',()=>{
  const drawing={type:'drawing' as const,width:128,depth:96,strokes:['stone 0 0 0 9 0 9']};
  const made={brief:initialBook.editions[0]!.brief,drawing,title:'Great hall',source:'GPT-6.3 Astra'};
  let book=revise({...initialBook,text:'A hall'},{...made,source:'Direct settings'});
  book=append({...book,index:0},made);
  assert.deepEqual([book.editions.length,book.index],[3,2]);
  assert.deepEqual(drawnSpan(book),{width:128,depth:96});
  assert.deepEqual(restoreBook(structuredClone(bookRecord(book))),book);
  assert.equal(restoreBook({version:1,editions:[],index:0,slot:'',text:''}),undefined);
  assert.equal(restoreBook({...bookRecord(book),index:9}),undefined);
});
