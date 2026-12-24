import { test } from 'node:test';
import assert from 'node:assert/strict';
import { snapshot } from '../src/data.ts';
import { discoveryPage,eraGroups,findText } from '../src/discoveries.ts';
import { families,familyOfItem } from '../src/families.ts';
import { billSummary,costOf,materialGroups,materialRows,matching,siteRows } from '../src/materials.ts';
import { containerPlace } from '../src/stock.ts';
import { supplySteps } from '../src/schematicFeasibility.ts';
import { constructionOrder,sectionOrder,activeSite } from '../src/construction.ts';
import { constructionSites } from '../src/mapSites.ts';
import { projectRows } from '../src/district.ts';

const base={version:1,timestamp:1_500_000,online:true,stopped:false,world:'test',dimension:'minecraft:overworld',
  day:3,time:0,tps:20,mspt:9,heapMiB:900,maxHeapMiB:4096,controller:'ready',humans:[],agents:[],protectedAreas:[],terrain:[],events:[]};
const discoveries={families:[{id:'iron',how:'held',via:'minecraft:iron_ingot',by:'Atlas',at:1_400_000,day:2},
  {id:'cherry',how:'seen',via:'minecraft:cherry_log',at:1_300_000,day:1}],progress:[{id:'quartz',note:'The Nether is open'}]};

test('A material shows its state, what is missing and why',()=>{
  const data=snapshot({...base,discoveries,access:[
    {item:'iron_block',state:'obtainable',stock:3},{item:'cobblestone',state:'in_stock',stock:900},
    {item:'mycelium',state:'discovered',stock:0,reason:'Needs a tool with Silk Touch'},{item:'gold_block',state:'in_stock',stock:2,limited:true}]});
  const rows=materialRows([['iron_block',10],['cobblestone',400],['mycelium',5],['gold_block',4],['spruce_planks',64]],data);
  const row=(item:string)=>rows.find(r=>r.item===item)!;
  assert.deepEqual([row('iron_block').state,row('iron_block').left,row('iron_block').stuck],['obtainable',7,false]);
  assert.deepEqual([row('cobblestone').left,row('cobblestone').reason],[0,'']);
  assert.deepEqual([row('mycelium').stuck,row('mycelium').reason],[true,'Needs a tool with Silk Touch']);
  assert.deepEqual([row('gold_block').left,row('gold_block').stuck],[2,true]);
  assert.deepEqual([row('spruce_planks').state,row('spruce_planks').reason],['undiscovered','Not discovered yet: find a spruce tree']);
  assert.deepEqual(billSummary(rows),{items:483,held:405,left:78,stuck:3,kinds:5,judged:true});
  assert.deepEqual(matching(rows,'silk touch','all').map(r=>r.item),['mycelium']);
  assert.deepEqual(matching(rows,'spruce','stuck').map(r=>r.item),['spruce_planks']);
  const order=families.map(f=>f.id),groups=materialGroups(rows).map(g=>order.indexOf(g.id));
  assert.deepEqual(groups,groups.toSorted((a,b)=>a-b));
});

test('Without a judgement from the server nothing is claimed',()=>{
  const old=snapshot({...base,storage:[{x:1,y:2,z:3,dimension:'minecraft:overworld',observedAt:1_400_000,items:{'minecraft:dirt':40}}]});
  for(const data of [null,old]) {
    const [row]=materialRows([['stone',50]],data);
    assert.deepEqual([row!.state,row!.stuck,row!.reason],['unknown',false,'']);
    assert.equal(billSummary([row!]).judged,false);
  }
});

test('Doors, beds, double slabs and pots cost what a player pays for them',()=>{
  assert.deepEqual(costOf('oak_door[half=upper]'),[]);
  assert.deepEqual(costOf('minecraft:red_bed[part=foot]'),[['red_bed',1]]);
  assert.deepEqual(costOf('stone_slab[type=double]'),[['stone_slab',2]]);
  assert.deepEqual(costOf('white_candle[candles=3]'),[['white_candle',3]]);
  assert.deepEqual(costOf('potted_poppy'),[['poppy',1],['flower_pot',1]]);
  assert.deepEqual(costOf('wall_torch[facing=east]'),[['torch',1]]);
  assert.deepEqual([costOf('air'),costOf('minecraft:structure_void')],[[],[]]);
});

test('The milestone table shows finds, clues and an honest gap',()=>{
  const page=discoveryPage(snapshot({...base,discoveries}));
  const starts=families.filter(f=>f.start).length;
  assert.deepEqual([page.missing,page.found,page.total],[undefined,starts+2,families.length]);
  assert.equal(page.next[0]?.id,'quartz');
  assert.deepEqual(page.recent.map(m=>m.id),['iron','cherry']);
  assert.deepEqual(page.recent.map(findText),['Atlas obtained iron ingot','Somebody came across cherry log']);
  assert.equal(eraGroups(page.milestones).reduce((n,e)=>n+e.rows.length,0),families.length);
  assert.equal(discoveryPage(null).missing,'stopped');
  const older=discoveryPage(snapshot(base));
  assert.deepEqual([older.missing,older.found],['older',0]);
  assert.equal(familyOfItem('cherry_stairs'),'cherry');
});

test('Damaged new fields never take the rest of a snapshot down',()=>{
  const data=snapshot({...base,discoveries:{families:'all'},access:[{item:'x'}],supply:{project:7}});
  assert.deepEqual([data.discoveries,data.access,data.supply,data.world],[undefined,undefined,undefined,'test']);
});

const chest={x:1,y:2,z:3,dimension:'minecraft:overworld',observedAt:1_400_000,items:{},kind:'chest',crew:true};
test('A container names its building, a leftover outside says so',()=>{
  const [inside,outside,plain]=snapshot({...base,storage:[{...chest,home:'Northwind Cottage'},{...chest,x:9,tidy:true},{...chest,x:12}]}).storage!;
  assert.equal(containerPlace(inside!)?.text,'In Northwind Cottage');
  assert.equal(containerPlace(outside!)?.text,'Outside, will be tidied up');
  assert.equal(containerPlace(plain!),undefined);
});

test('The supply order reads as steps that can run side by side',()=>{
  const view=supplySteps({project:'0123456789abcdef',order:{jobs:[{step:1,work:'craft',item:'stone_bricks',count:64,ticks:60},
    {step:0,work:'mine',item:'cobblestone',count:80,ticks:2400},{step:0,work:'stock',item:'oak_log',count:4,ticks:0}],gaps:[],more:2,ticks:2460}});
  assert.deepEqual(view.steps.map(s=>s.map(j=>j.label+' '+j.item)),[['Mine cobblestone','Take from storage oak_log'],['Craft stone_bricks']]);
  assert.equal(view.minutes,3);
});

const part={index:1,name:'Storage hall',kind:'storage',phase:3,status:'building',detail:'Laying the floor',completed:40,total:100,workers:['Atlas'],
  x:10,y:70,z:20,width:20,height:12,depth:16};
const mega={name:'Aurelia',status:'building',workers:['Atlas'],completed:140,total:600,x:0,y:70,z:0,width:121,depth:121,
  fingerprint:'0123456789abcdef',kind:'megabase',phase:3,materials:[{item:'quartz_bricks',needed:300,stock:20}],
  sections:[{...part,index:0,name:'Gate',status:'complete',completed:100,x:40},part]};
test('A base under construction reports, shows and steers its sections',()=>{
  const data=snapshot({...base,construction:[mega],discoveries});
  const [site]=data.construction!;
  assert.deepEqual(constructionOrder(site!),{type:'construction',action:'stop',x:0,y:70,z:0,fingerprint:mega.fingerprint});
  assert.equal(constructionOrder({...site!,status:'paused'})?.action,'start');
  assert.deepEqual([activeSite({status:'paused'}),activeSite({status:'building'})],[false,true]);
  assert.deepEqual(sectionOrder(site!,site!.sections![1]!,'first'),
    {type:'construction',action:'first',x:0,y:70,z:0,fingerprint:mega.fingerprint,section:1});
  const [pin]=constructionSites(data);
  assert.deepEqual(pin!.sections.map(s=>[s.name,s.share,s.bounds.a.x,s.bounds.b.z]),[['Gate',1,40,35],['Storage hall',.4,10,35]]);
  assert.equal(projectRows(data)[0]!.kind,'Megabase');
  const [row]=siteRows(site!.materials!,data);
  assert.deepEqual([row!.stock,row!.left],[20,280]);
  // One row nobody can read costs its sections, never the view of the whole world.
  const odd=snapshot({...base,construction:[{...mega,sections:[{...part,completed:101}]}],storage:[{...chest,home:'x'.repeat(200)}]});
  assert.deepEqual([odd.construction![0]!.name,odd.construction![0]!.sections,odd.storage![0]!.home,odd.storage!.length],[mega.name,undefined,undefined,1]);
});
