import { Kit, stairs } from './blocks.ts';
import type { StudioBrief, StudioPlan } from './types.ts';

export const spans = [7,11,15] as const;
export type Span = typeof spans[number];
export const studioStyles = ['hearth','hearthwest','tide','tidewest','briar','briarwest'] as const;
export type StudioStyle = typeof studioStyles[number];
export const tierName = (span:Span) => span===7?'Cottage':span===11?'Gallery':'Manor';
export const depthOf = (span:Span) => span===15?9:7;
export const styleOf = (brief:StudioBrief):StudioStyle =>
  (brief.theme+(brief.tower==='left'?'west':'')) as StudioStyle;
export function timber(brief:StudioBrief) {
  return brief.theme==='tide'?'spruce':brief.theme==='briar'?'birch':'oak';
}
export function accent(wood:string) {
  return ['birch','oak','cherry','pale_oak','bamboo','poplar'].includes(wood)?'spruce':'oak';
}

// One symbol per paid placement. The upper door is supplied by the lower half.
// The compact format is shared with the mod, never parsed from an agent reply.
export const codes = {
  P:'post', W:'wall', B:'trim', T:'trim', R:'roof', A:'roof', D:'door',
  G:'window', J:'window', F:'railing', L:'light', s:'roof', S:'roof', h:'roof', H:'roof',
  C:'wall', M:'trim', u:'roof', U:'roof', v:'roof', V:'roof',
} as const;
export type Code = keyof typeof codes;
type Place = (x:number,y:number,z:number,code:Code)=>void;

function cut(material:string) {
  if(material==='quartz_block')return 'quartz';
  if(material==='purpur_block')return 'purpur';
  return material.replace(/(brick|tile)s$/,'$1');
}

export function edition(brief:StudioBrief, width:Span, wood:string=timber(brief)) {
  const depth=depthOf(width), mid=width>>1, kit=new Kit(brief), dark=accent(wood);
  const log=wood+(wood==='bamboo'?'_block':wood==='crimson'||wood==='warped'?'_stem':'_log');
  const board=wood+'_planks', frame=dark+'_planks';
  const panel=brief.finish?.panel, tile=brief.finish?.tile;
  const rows=Array.from({length:12},()=>Array.from({length:depth},()=>Array<string>(width).fill('.')));
  function put(x:number,y:number,z:number,c:Code) {
    const dir=x<mid?'east':'west';
    let state={P:log,W:board,B:board,T:frame,R:board,A:frame,
      C:'cobblestone',M:panel&&panel!=='mixed'?panel:'stone_bricks',G:wood+'_fence',J:'glass_pane',F:wood+'_fence',L:'torch',
      D:wood+'_door[facing=south,half=lower,hinge=left]',
      u:stairs('cobblestone',dir),U:stairs('stone_brick',dir),v:'cobblestone_slab[type=bottom]',V:'stone_brick_slab[type=bottom]',
      s:stairs(wood,dir),S:stairs(dark,dir),h:wood+'_slab[type=bottom]',H:dark+'_slab[type=bottom]'}[c];
    if(tile&&tile!=='mixed'&&codes[c]==='roof'&&/_(stairs|slab)\[/.test(state))
      state=cut(tile)+state.slice(state.lastIndexOf('_',state.indexOf('[')));
    const col=brief.tower==='left'?width-1-x:x;
    if(rows[y]![z]![col]!=='.') throw Error('Overlapping Studio placements');
    rows[y]![z]![col]=c;
    if(c==='L'&&y===0) return; // The freestanding lamp rests on the surveyed floor.
    kit.set(x,y,z,state,codes[c]==='roof'?'roof':c==='L'||c==='F'||c==='T'||c==='B'||c==='M'?'detail':'wall');
    if(c==='D') kit.set(x,y+1,z,state.replace('lower','upper'),'wall');
  }
  arcade(put,width,depth);
  skyline(put,width,depth,brief.theme);
  const plan:StudioPlan=kit.finish(width,depth,kit.style.name+' · '+tierName(width));
  if(width>7)plan.blocks.push({x:mid,y:0,z:depth-3,state:'torch',role:'detail'});
  return {plan, layers:rows.filter(layer=>layer.some(row=>row.some(c=>c!=='.'))).map(layer=>layer.map(row=>row.join('')).join('/'))};
}

// Keep the porch within the surveyed rectangle. Recess the window bays behind the
// colonnade and carry the tower piers down to separate stone plinths.
function arcade(put:Place, width:Span, depth:number) {
  const mid=width>>1, last=depth-1, porch=width>7;
  for(let x=0;x<width;x++) for(let z=0;z<depth;z++) {
    const edge=Math.min(x,width-1-x), gap=Math.abs(x-mid);
    const recess=x>mid?1:width===15?3:2;
    const setback=porch&&gap>1?recess:0;
    const front=z===setback, back=z===last, side=edge===0;
    const pier=width===15&&edge===3, flank=porch&&gap===1&&z<=recess;
    const post=side&&(front||back||z===0||z===Math.ceil(depth/2))
      || gap===1&&(z===0||back||flank&&z===recess) || pier&&(back||front||z===0);
    if(x===mid&&z===0) {
      put(x,0,z,'D');put(x,2,z,'T');
    } else if(post) {
      put(x,0,z,porch&&gap>1?'C':'P');put(x,1,z,'P');put(x,2,z,'P');
    } else if(front||back||side&&z>=setback||flank) {
      put(x,0,z,gap===0?'W':'C');
      put(x,1,z,gap===0||flank?'B':porch?'J':'G');
      put(x,2,z,gap===0||side||gap===1?'T':'M');
    } else if(z===0) {
      if(gap===2) {put(x,0,z,'C');put(x,1,z,'L');}
      else put(x,0,z,'F');
      put(x,2,z,'T');
    } else if(side||z<setback) put(x,2,z,'T');
    else if(porch&&x===mid&&z===last-2) put(x,0,z,'L');
  }
}

// From the low outer eaves to the main ridge. Each step is built from the
// previous, paid course. The tip of each turret is reached from the shoulder.
function skyline(put:Place, width:Span, depth:number, theme:StudioBrief['theme']) {
  const mid=width>>1, manor=width===15, cottage=width===7;
  const tide=theme==='tide', briar=theme==='briar';
  for(let x=0;x<width;x++) for(let z=0;z<depth;z++) {
    const edge=Math.min(x,width-1-x), gap=mid-edge;
    const front=z===0, end=front||z===depth-1;
    const bay=manor&&edge>=3&&edge<=5&&z<3;
    const spire=bay&&edge===4, cheek=bay&&!spire;
    if(edge===0) {
      if(!front)put(x,3,z,cottage?'H':z===1||end?'V':'v');
      continue;
    }
    const eave=gap===0&&front?cottage?'G':'J':end&&gap===1?'P':end&&bay?'M':end||edge===1?'T':'R';
    put(x,3,z,eave);
    const flue=width===11&&edge===2&&x<mid&&z===depth-1;
    let top=3+edge;
    if(manor) {
      top=[3,4,5,6,6,6,7,8][edge]!;
      if(bay) top=spire?(z===1?(x>mid||briar?10:9):8):7;
      if(edge===2&&z===1)top=6;
    } else if(flue) top=6;
    else if(width===11&&edge===3&&z>=3&&!end) top=5;
    else if(width===11&&edge===4&&z>=3&&!end) top=6;

    for(let y=4;y<top;y++) {
      let code:Code='R';
      if(flue) code=y===4?'C':'M';
      else if(bay) {
        if(cheek) code=y===6?'M':z!==1?'P':'A';
        else if(z!==1) code=y===4?'J':y===5?'B':y===6?'T':'M';
        else code=y<=6?'R':y===7?'M':y===8?'P':'A';
      } else if(end) {
        if(gap===0) code=y===4?'B':y===5&&!cottage?'J':'T';
        else if(gap===1) code=y===4?'P':y===5?'M':'T';
        else if(y===top-1) code='T';
        else code=y===4?'M':'B';
      } else if(manor&&edge===2&&z===1) code='M';
      put(x,y,z,code);
    }
    let cap:Code;
    if(spire&&z===1) cap='F';
    else if(spire) cap='V';
    else if(cheek) cap=z===1?'M':briar?'H':'U';
    else if(manor&&edge===2&&z===1) cap='M';
    else if(flue) cap='V';
    else if(width===11&&edge===3&&top===5) cap='T';
    else if(gap===0) cap=front&&tide?'F':'H';
    else if(cottage) cap=end?'u':edge===1?'S':'s';
    else if(end) cap=gap===1||edge===1?'U':'u';
    else if(edge===1) cap='S';
    else if(manor&&edge===4) cap='v';
    else if(manor&&edge===3) cap='H';
    else cap=tide?'u':briar?'S':'s';
    put(x,top,z,cap);
  }
}
