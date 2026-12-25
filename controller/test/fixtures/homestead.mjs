/**
 * A small first house in the old cuboid language, drawn from what the request offers. The stand-in for Astra answers with it.
 * The offer comes as text lines, "obtainable spruce: spruce_log spruce_planks" or "in_stock glass (at most 12): glass".
 */
export function homestead({materials,offer=[]}) {
  materials??=offer.flatMap(line=>line.slice(line.indexOf(':')+1).trim().split(' '));
  const has=id=>materials.includes(id);
  const planks=materials.find(id=>id.endsWith('_planks')), log=materials.find(id=>id.endsWith('_log'));
  const stone=has('cobblestone')?'cobblestone':has('sandstone')?'sandstone':planks;
  const wall=planks??stone, post=log??stone, pane=has('glass')?'glass':'air';
  return {type:'drawing',width:9,depth:7,strokes:[
    `${stone} 1 0 1 7 0 5`,`${wall} 1 1 1 7 3 5`,'air 2 1 2 6 3 4',
    ...[[1,1],[7,1],[1,5],[7,5]].map(([x,z])=>`${post} ${x} 1 ${z} ${x} 3 ${z}`),
    'air 4 1 5 4 2 5',`${stone} 4 0 6 4 0 6`,
    `${pane} 2 2 5 2 2 5`,`${pane} 6 2 5 6 2 5`,`${pane} 3 2 1 5 2 1`,`${pane} 1 2 3 1 2 3`,
    `${wall} 0 4 0 8 4 6`,`${wall} 0 5 1 8 5 5`,`${wall} 1 6 2 7 6 4`,
    ...(has('crafting_table')?['crafting_table 2 1 2 2 1 2']:[]),
  ]};
}
