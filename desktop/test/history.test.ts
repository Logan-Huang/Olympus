import 'fake-indexeddb/auto';
import {readHistory,saveHistory} from '../src/messageStore.ts';
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {restoreThread,pending} from '../src/inboxData.ts';

const note={slot:'Atlas',alias:'Oak',nonce:crypto.randomUUID(),purpose:'talk',text:'Hello',sentAt:100} as const;
const reply={alias:note.alias,nonce:note.nonce,purpose:note.purpose,status:'succeeded',timestamp:105,source:'ollama',elapsedMs:5,text:'Hello there'} as const;
test('saved messages survive relaunch and recover unfinished sends without replay',()=>{
  const second={...note,sentAt:200,nonce:crypto.randomUUID()};
  const rows=restoreThread([second,{...note,reply},{...note,reply}],300,400);
  assert.equal(rows.length,2);
  assert.equal(rows[0]?.reply?.text,'Hello there');
  assert.ok(rows[1]?.unconfirmed);
  assert.ok(!pending(rows[1]!));
  assert.ok(pending(restoreThread([second],150,400)[0]!));
  assert.ok(restoreThread([second],null,400)[0]?.unconfirmed);
});
test('history rejects mismatched replies, invalid text and future sends',()=>{
  assert.deepEqual(restoreThread([{...note,reply:{...reply,nonce:crypto.randomUUID()}},{...note,text:'/stop'},
    {...note,reply:{...reply,alias:'NotOak'}},{...note,sentAt:2000}],50,100),[]);
});
test('a long thread survives beyond the 40-reply live server window with no replay',async()=>{
  const world=crypto.randomUUID();
  const rows=Array.from({length:128},(_,i)=>{
    const nonce=crypto.randomUUID();
    const sentAt=1000+i*10;
    return {...note,nonce,sentAt,text:'Message '+i,reply:{...reply,nonce,timestamp:sentAt+5}};
  });
  await saveHistory(world,rows);
  const restored=restoreThread(await readHistory(world),4000,5000);
  assert.equal(restored.length,128);
  assert.equal(restored[0]?.text,'Message 0');
  assert.equal(restored.at(-1)?.text,'Message 127');
  assert.ok(!restored.some(pending));
});

test('IndexedDB overwrites the pending row, separates worlds and restores the last offline thread',async()=>{
  const first=crypto.randomUUID(), second=crypto.randomUUID();
  await saveHistory(first,[note]);
  await saveHistory(first,[{...note,reply}]);
  await saveHistory(second,[{...note,text:'Different world'}]);
  assert.deepEqual(await readHistory(first),[{...note,reply}]);
  assert.deepEqual(await readHistory(undefined),[{...note,text:'Different world'}]);
  assert.deepEqual(await readHistory(crypto.randomUUID()),[]);
});

