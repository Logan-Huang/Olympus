import { readFileSync, writeFileSync } from 'node:fs';
import { edition, spans, styleOf } from '../desktop/src/studio/survival.ts';
import { themes } from '../desktop/src/studio/types.ts';
import { generate } from '../desktop/src/studio/generate.ts';

// Node is required only to update this checked-in resource. Java validates a closed
// catalogue. No code, script or downloaded block data runs on the Minecraft host.
const path=new URL('../server/src/main/resources/olympus-studio.txt', import.meta.url);
const plans=[];
const details=[];
const fitPath=new URL('./olympus-fittings.txt',path);
for (const width of spans) for (const theme of themes) for(const tower of ['left','right']) {
  const brief={theme,tower,seed:827,garden:'rose'};
  const {layers,plan}=edition(brief,width);
  const paid=layers.join('').replace(/[./]/g,'').length;
  if (plan.blocks.length!==paid+1) throw Error('Mismatched Studio plan');
  plans.push([styleOf(brief),width,...layers].join(' '));
  const finished=generate(brief,width);
  const order=[];
  for(const {x,y,z,state,role} of finished.blocks) {
    const item=state.split('[')[0];
    if(role==='site'&&item==='grass_block'||state.includes('part=head'))continue;
    const job=role==='interior'?(y===1?'floor':item.endsWith('_bed')?'bed':item.endsWith('_slab')?'shelf':item):
      role==='site'?(item==='dirt_path'?'path':item.endsWith('_leaves')?'hedge':'flower'):
      role==='detail'&&z<3?(item.endsWith('_leaves')?'box':item.endsWith('_fence')?'brace':item==='cobblestone'?'base':'hood'):null;
    if(job) order.push([job,x-(width>>1),y-2,z-3].join(','));
  }
  if(!order.some(s=>s.startsWith('floor,'))||!order.some(s=>s.startsWith('flower,')))throw Error('Incomplete design');
  details.push([styleOf(brief),width,...order].join(' '));
}
for(const [file,lines] of [[path,plans],[fitPath,details]]){
  const text=lines.join('\n')+'\n';
  if(process.argv.includes('--check')) {
    if(readFileSync(file,'utf8').replaceAll('\r\n','\n')!==text) throw Error('Run node scripts/compile-studio.mjs');
  } else writeFileSync(file,text);
}
console.log(plans.length+' Studio survival plans verified');
