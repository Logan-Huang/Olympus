import { localTile } from './localTiles.ts';
import type { Project } from './data';
import { previewGeometry, woodTone } from './building.ts';

export type Vec = [number, number, number];
export type Box = { low: Vec; high: Vec; item: string; finish: string; index: number };
export type Model = ReturnType<typeof modelGeometry>;

/** Every solid comes from a project placement. Fixtures and unseen terrain are never synthesized here. */
export function modelGeometry(project: Project, roof = true) {
  const { pieces, width, depth } = previewGeometry(project, [], 0);
  const boxes: Box[] = [], lights: Vec[] = [];
  if (!pieces.length || width > 64 || depth > 64) throw new Error('Model outside preview bounds');
  const originX = Math.min(...pieces.map(p => p.x)) + width/2;
  const originZ = Math.min(...pieces.map(p => p.z)) + depth/2;
  const base = Math.min(...pieces.map(p => p.y));
  const height = Math.max(...pieces.map(p => p.y + (p.item.endsWith('_slab') ? .5 : p.role === 'door' ? 2 : 1))) - base;
  if (height > 64) throw new Error('Model outside preview bounds');
  const entrance = pieces.find(p => p.role === 'door');
  const front = !entrance ? 0 : entrance.alongX ? entrance.near ? Math.PI : 0 : entrance.near ? Math.PI/2 : -Math.PI/2;
  pieces.forEach((p, index) => {
    if (!roof && p.overhead) return;
    const X = p.x-originX, Y = p.y-base, Z = p.z-originZ;
    const add = (x:number,y:number,z:number,w:number,h:number,d:number,finish='plank') => {
      boxes.push({ low: [X+x,Y+y,Z+z], high: [X+x+w,Y+y+h,Z+z+d], item:p.item, finish, index });
    };
    const panel = (x:number,y:number,z:number,w:number,h:number,d:number,finish='frame') => {
      const inset = p.near ? 1-z-d : z;
      if (p.alongX) add(x,y,inset,w,h,d,finish); else add(inset,y,x,d,h,w,finish);
    };
    if (p.role === 'light' || p.item === 'torch') {
      add(.44,0,.44,.12,.59,.12,'frame');
      add(.414,.55,.414,.172,.21,.172,'fire');
      add(.462,.76,.462,.076,.084,.076,'ember');
      lights.push([X+.5,Y+.67,Z+.5]);
    } else if (p.role === 'ladder') {
      for (const side of [.12,.79]) panel(side,0,.08,.09,1,.09);
      for (const y of [.08,.41,.74]) panel(.07,y,.03,.86,.065,.07);
    } else if (p.role === 'door' && localTile(p.item,'upperDoor') && localTile(p.item,'lowerDoor')) {
      panel(0,0,0,1,1,.1875,'lowerDoor');
      panel(0,1,0,1,1,.1875,'upperDoor');
    } else if (p.role === 'door') {
      for (const x of [.02,.86]) panel(x,0,.04,.12,2,.15);
      for (const y of [0,.93,1.84]) panel(.14,y,.04,.72,.14,.15);
      panel(.14,.14,.08,.72,.79,.1,'door');
      for (const x of [.36,.60]) panel(x,1.07,.07,.05,.77,.08);
      panel(.14,1.43,.07,.72,.05,.08);
      panel(.76,.87,-.025,.09,.11,.11,'brass');
      for (const y of [.26,1.65]) panel(.02,y,.02,.22,.065,.04,'iron');
    } else if (p.pane) {
      if (p.pane.across) add(0,0,.4375,1,1,.125,'glass');
      if (p.pane.along) add(.4375,0,0,.125,1,1,'glass');
      if (!p.pane.across && !p.pane.along) add(.4375,0,.4375,.125,1,.125,'glass');
    } else if (p.rails) {
      add(.375,0,.375,.25,1,.25,'frame');
      for (const y of [.36,.75]) {
        if (p.rails.west) add(0,y,.44,.375,.145,.12,'frame');
        if (p.rails.east) add(.625,y,.44,.375,.145,.12,'frame');
        if (p.rails.north) add(.44,y,0,.12,.145,.375,'frame');
        if (p.rails.south) add(.44,y,.625,.12,.145,.375,'frame');
      }
    } else if (p.item.endsWith('_stairs')) {
      const across = p.step === 'west' || p.step === 'east';
      add(0,0,0,1,.5,1);
      add(p.step==='east'?.5:0,.5,p.step==='south'?.5:0,across?.5:1,.5,across?1:.5);
    } else if (p.item.endsWith('_slab')) add(0,0,0,1,.5,1);
    else add(0,0,0,1,1,1,/_(log|stem)$/.test(p.item) || p.item==='bamboo_block' ? 'log' : 'plank');
  });
  return { boxes, lights, width, depth, height, front };
}

// Original 16×16 grains. Offset seams run continuously across neighboring planks.
export function grain(item: string, finish: string, seed: number) {
  const colors: Record<string,string> = { fire:'#fff7c4', ember:'#ffb138', brass:'#fcb34e', iron:'#514538' };
  const color = parseInt((colors[finish] ?? woodTone(item)).slice(1),16);
  const rgb = [color>>16, (color>>8)&255, color&255];
  const pixels = new Uint8Array(16*16*3);
  const random = (x:number,y:number) => {
    let k = Math.imul(x+9381*seed,374761393) + Math.imul(y,668265263);
    k = Math.imul(k ^ (k >>> 13),1274126177);
    return ((k ^ (k >>> 16)) >>> 0) / 4294967296;
  };
  for (let v=0;v<16;v++) for (let u=0;u<16;u++) {
    const vertical = finish==='log' || finish==='door' || finish==='frame';
    const x = vertical?v:u, y = vertical?u:v;
    const noise = random(x,y)-.5, streak = random((x+(y*7)%6)>>2,y)-.5;
    let value = 1;
    if (finish==='end') {
      const ring = Math.max(Math.abs(u-7.5),Math.abs(v-7.5));
      value = (ring>6?.46:Math.floor(ring)%2===0?.99:.84) + noise*.1;
    } else if (item.includes('glass')) {
      value = u === 0 || u === 15 || v === 0 || v === 15 ? 1.15 :
        (u+v===10 || u+v===14) && u>3 && u<12 ? 1.25 : .87 + noise*.02;
    } else if (/stone|brick|granite|diorite|andesite|deepslate|concrete|terracotta|quartz/.test(item)) {
      const joint = /brick|tile/.test(item) && (v%8 === 0 || (u + (v<8 ? 8 : 0))%16 === 0);
      value = joint ? .63 : .94 + noise*.13 + (random(u>>2,v>>2)-.5)*.07;
    } else if (finish==='log') {
      value = .53 + (random(0,y)-.5)*.21 + streak*.14 + noise*.07;
      if (u===0 || u===15) value *= .76;
    } else if (finish==='frame') value = .68 + streak*.1 + noise*.11;
    else if (!colors[finish]) {
      const board = y>>2;
      value = .94 + (random(board,3)-.5)*.13 + streak*.11 + noise*.08;
      if (y%4===0) value *= .78;
      if (y%4===1) value += .055;
      if (x===((board%2)*8)) value *= .79;
    }
    for (let c=0;c<3;c++) pixels[(v*16+u)*3+c] = Math.min(255, Math.round(rgb[c]!*value));
  }
  return pixels;
}
