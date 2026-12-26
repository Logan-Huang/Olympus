import assert from 'node:assert/strict';
import test from 'node:test';
import { selectPlot } from '../src/houseSize.ts';
import { append, bookRecord, drawnSpan, initialBook, leaveExample, moveDesign, previewHouse, restoreBook,
  type Book, type Edition } from '../src/studio/brief.ts';
import { loadExample } from '../src/studio/exampleDesigns.ts';

const size={width:17,depth:18};
const plot=selectPlot({name:'Ridge',x:21,z:35,size,area:{a:{x:4,z:18},b:{x:38,z:52}}});
const cells=new Uint16Array(17*18*13);
cells.fill(2,0,1151);
const made:Edition={brief:initialBook.editions[0]!.brief,source:'GPT-6.3 Astra · xhigh',title:'Wrenstep Hearth',
  compact:{...size,height:13,grid:{cells,blocks:1151,palette:['minecraft:structure_void','minecraft:air','minecraft:spruce_planks']}}};
const original=append({...initialBook,text:'A home with a porch and sleeping loft'},made);

async function house(id:'keep'|'cottage') {
  const example=await loadExample(id);
  assert.equal(example.kind,'house');
  return example;
}

test('Browsing finished examples preserves the selected schematic, its plot and the whole history',async()=>{
  const cottage=await house('cottage'), keep=await house('keep');
  let history:Book=original;
  for(let i=0;i<22;i++) history=append(history,{...made,title:'Other '+i});
  history={...history,index:1};
  let preview=previewHouse(history,plot,'live',cottage);
  assert.equal(preview.book.text,cottage.brief);
  assert.deepEqual(drawnSpan(preview.book),preview.plot.span);
  assert.deepEqual(preview.plot.span,size);
  for(let i=0;i<31;i++) preview=previewHouse(preview.book,preview.plot,'live',i%2?cottage:keep);
  assert.equal(preview.book.editions[preview.book.index]?.title,keep.title);
  assert.notDeepEqual(preview.plot.span,size);
  assert.deepEqual(restoreBook(structuredClone(bookRecord(preview.book))),history);
  const back=leaveExample(preview.book,'live');
  assert.deepEqual(back,{book:history,plot});
  assert.equal(back.book.editions[back.book.index]?.compact,made.compact);
  assert.deepEqual(drawnSpan(back.book),size);
  assert.equal(moveDesign(back.book,size,2).book.editions[2]?.title,'Other 0');
  assert.deepEqual(leaveExample(preview.book,'another world').plot,{span:size});
});

test('Example browsing also protects unfinished briefs and accepts a newly arriving design',async()=>{
  const cottage=await house('cottage');
  const draft={...initialBook,text:'Unfinished brief'};
  const preview=previewHouse(draft,plot,'live',cottage);
  assert.deepEqual(leaveExample(preview.book,'live'),{book:draft,plot});
  assert.deepEqual(leaveExample(preview.book,'offline').plot,{span:size});
  const arrived=append(preview.book,made);
  assert.equal(arrived.returnTo,undefined);
  assert.equal(arrived.editions.length,2);
  assert.equal(arrived.editions[arrived.index],made);
  assert.equal(arrived.text,draft.text);
  assert.equal(moveDesign(arrived,size,0).book.text,draft.text);
  const requested=append(preview.book,made,'Another house');
  assert.equal(requested.text,'Another house');
  assert.equal(moveDesign(requested,size,0).book.text,draft.text);
});

test('Undo from an example saved by an older Studio recovers the generated footprint',async()=>{
  const {drawing,title}=await house('keep');
  const old=append(original,{brief:made.brief,drawing,source:'Example · '+title,title});
  const restored=restoreBook(structuredClone(bookRecord(old)))!;
  const back=moveDesign(restored,drawnSpan(restored),original.index);
  assert.deepEqual(back.span,size);
  assert.deepEqual(back.book.editions[back.book.index]?.compact,made.compact);
});
