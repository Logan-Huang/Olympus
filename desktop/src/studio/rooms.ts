import { Kit, log, stairs } from './blocks.ts';

export type Home = {width:number;depth:number;wood:string};

/** The front porch is three blocks deep. Flood from behind the closed door,
 * exactly as the floor installer does. Never send boards out into the yard. */
export function inside(k:Kit, {width,depth}:Home) {
  const seen=new Set<number>(), queue:[number,number][]=[[width>>1,4]];
  while(queue.length) {
    const [x,z]=queue.pop()!, key=x+64*z;
    const at=k.get(x,2,z);
    if(seen.has(key)||at&&at!=='torch') continue;
    if(x<=0||x>=width-1||z<=3||z>=depth+2)return [];
    seen.add(key);
    queue.push([x-1,z],[x+1,z],[x,z-1],[x,z+1]);
  }
  return [...seen].map(key=>({x:key%64,z:key>>6}));
}

function fittedRoom(k:Kit, home:Home) {
  const {width,depth,wood}=home;
  const mid=width>>1, span=width===7?2:width===11?3:4, rear=depth+1;
  for(const {x,z} of inside(k,home))if(!k.get(x,1,z))k.set(x,1,z,wood+'_planks','interior');
  const fit=(dx:number,row:number,y:number,state:string)=>{
    const x=mid+dx,z=rear-row;
    if(!k.get(x,2+y,z)&&k.get(x,1,z)) k.set(x,2+y,z,state,'interior');
  };
  fit(-span,0,0,'furnace[facing=east]');
  fit(-1,0,0,'chest[facing=east]');
  fit(-span,1,0,'barrel[facing=east]');
  if(width===7)fit(-span,2,0,'crafting_table');
  else fit(1-span,0,0,'crafting_table');
  fit(span-1,0,0,'white_bed[facing=east,part=foot]');
  fit(span,0,0,'white_bed[facing=east,part=head]');
  fit(span,1,0,'bookshelf');
  const shelf=wood+'_slab[type=top]';
  function mount(dx:number,row:number,y:number,state:string) {
    if(/_(?:log|planks|stem|block)$/.test(k.get(mid+dx+Math.sign(dx),y+2,rear-row))) fit(dx,row,y,state);
  }
  mount(-span,0,2,'barrel[facing=east]');
  for (const row of [0,1]) mount(span,row,2,shelf);
  if(width===7){mount(-span,2,2,shelf);mount(-span,3,0,shelf);}
}

export function rooms(k:Kit,home?:Home) {
  if(home) return fittedRoom(k,home);
  const {set,line}=k;
  // The axial passage stays clear from the entrance to the great hall.
  line(25,4,13,27,4,21,k.style.flag+'_carpet','interior');
  for(const x of [24,28]) line(x,4,13,x,4,21,'yellow_carpet','interior');
  for (const x of [16,23,31,36]) {
    for(const y of [4,10]){
      const z=23;
      line(x,y,z,x,y+3,z,log('stripped_spruce'),'interior');
      set(x,y+4,z,log('dark_oak','z'),'interior');
      line(x,y+4,19,x,y+4,28,log('dark_oak','z'),'interior');
      for (const end of [20,26]) set(x,y+3,end,'lantern[hanging=true]','interior');
    }
  }
  for(let t=0;t<6;t++){
    const x=30-t;
    line(x,4+t,28,x,9,29,'','interior');
    line(x,4+t,28,x,4+t,29,stairs('spruce','west'),'interior');
    if(t>0)line(x,4,28,x,3+t,29,'dark_oak_planks','interior');
    set(x,4+t,27,log('dark_oak'),'interior');
    set(x,5+t,27,'spruce_fence','interior');
  }
  for(const x of [12,16]){
    line(x,4,17,x,6,20,'bookshelf','interior');
    line(x,7,17,x,7,20,'dark_oak_slab[type=top]','interior');
    set(x,8,20,'lantern','interior');
    for(const z of [17,20])set(x,10,z,'barrel[facing=up]','interior');
  }
  for(let x=19;x<=29;x++){
    set(x,4,23,'spruce_planks','interior');
    if(x%2!==0) {
      set(x,4,22,stairs('dark_oak','north'),'interior');
      set(x,4,24,stairs('dark_oak','south'),'interior');
    }
    if(x%4===1)set(x,5,23,'lantern','interior');
  }
  for(const x of [20,27]) {
    line(x,10,25,x+3,10,25,'bookshelf','interior');
    set(x,11,25,'lantern','interior');
    set(x+1,11,25,'flower_pot','interior');
  }
  for(let x=32;x<=36;x++) {
    set(x,4,28,x===34?'crafting_table':x<34?'furnace[facing=north]':'barrel[facing=north]','interior');
    set(x,10,28,x===34?'cartography_table':'bookshelf','interior');
  }
  line(25,10,30,27,12,32,'');
  // Window seats, beds and reading lamps in the western gallery.
  const wall=k.brief.theme==='hearth'?10:13;
  for(const x of [10,16]) {
    const color=k.style.flag;
    const side=x<13?1:-1;
    set(x,10,wall+2,color+'_bed[part=head,facing=north]','interior');
    set(x,10,wall+3,color+'_bed[part=foot,facing=north]','interior');
    set(x+side,10,wall+2,'barrel[facing=up]','interior');
    set(x+side,11,wall+2,'lantern','interior');
    line(x,11,wall+2,x,12,wall+3,'');
  }
  // Keep both the gallery and balcony passable despite projecting window frames.
  line(12,10,wall-2,14,12,wall+1,'');
  if(k.brief.skyline==='country') line(38,10,10,40,12,14,'');

}
