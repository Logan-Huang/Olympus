import { z } from 'zod';

// A bounded architectural concept. Astra, the brief reader and the manual controls all
// produce this same closed vocabulary. Only the local composer turns it into blocks.
export const archetypes = ['castle','tower_house','cottage','manor','longhouse','chalet','courtyard'] as const;
export const massings = ['single','l','t','u','courtyard','cluster'] as const;
export const roofForms = ['gable','hip','cross_gable','gambrel','mansard','flat'] as const;
export const caps = ['cone','pyramid','spire','battlement'] as const;
export const windowStyles = ['slit','paired','tall','arched'] as const;
export const ornaments = ['plain','trimmed','ornate'] as const;
export const features = ['chimney','buttress','battlements','gatehouse','dormers','balcony','porch','bay',
  'arcade','banners','lanterns','ivy'] as const;
// Interiors: a palette, a floor pattern and up to three room kits. The composer guarantees a bedroom.
export const palettes = ['rustic','cottage','coastal','modern','royal'] as const;
export const floorPatterns = ['boards','checker','border','tiles','stripes'] as const;
export const roomKits = ['lounge','dining','bedroom','kitchen','library','bar','workshop','garden'] as const;
export type InteriorPalette = typeof palettes[number];
export type FloorPattern = typeof floorPatterns[number];
export type RoomKit = typeof roomKits[number];
export type Archetype = typeof archetypes[number];
export type Massing = typeof massings[number];
export type RoofForm = typeof roofForms[number];
export type Cap = typeof caps[number];
export type Feature = typeof features[number];

export const Concept = z.strictObject({
  archetype:z.enum(archetypes), massing:z.enum(massings), roof:z.enum(roofForms), cap:z.enum(caps),
  storeys:z.int().min(1).max(4), towers:z.int().min(0).max(6), windows:z.enum(windowStyles),
  ornament:z.enum(ornaments),
  features:z.array(z.enum(features)).max(5).refine(list=>new Set(list).size===list.length),
  palette:z.enum(palettes).optional(), floor:z.enum(floorPatterns).optional(),
  rooms:z.array(z.enum(roomKits)).max(3).refine(list=>new Set(list).size===list.length).optional(),
}).refine(c=>(c.palette===undefined)===(c.floor===undefined)&&(c.palette===undefined)===(c.rooms===undefined),
  'Palette, floor and rooms come together');
export type Concept = z.infer<typeof Concept>;

export const archetypeNames:Record<Archetype,string> = {
  castle:'Castle', tower_house:'Tower house', cottage:'Cottage', manor:'Manor', longhouse:'Longhouse',
  chalet:'Chalet', courtyard:'Courtyard house',
};
export const massingNames:Record<Massing,string> = {
  single:'Single block', l:'L-shaped', t:'T-shaped', u:'U-shaped', courtyard:'Courtyard', cluster:'Several buildings',
};
export const roofNames:Record<RoofForm,string> = {
  gable:'Gable', hip:'Hip', cross_gable:'Cross gable', gambrel:'Gambrel', mansard:'Mansard', flat:'Flat with parapet',
};
export const capNames:Record<Cap,string> = { cone:'Conical', pyramid:'Pyramid', spire:'Spire', battlement:'Battlements' };
export const paletteNames:Record<InteriorPalette,string> = {
  rustic:'Rustic timber', cottage:'Cottage pastel', coastal:'Coastal white and blue', modern:'Modern colour', royal:'Royal dark and gold',
};
export const floorNames:Record<FloorPattern,string> = { boards:'Inlaid boards', checker:'Checkerboard', border:'Bordered', tiles:'Grid tiles', stripes:'Stripes' };

/** The exterior part of the code. Layout randomness keys on it, so changing only the interior keeps the building. */
export function shellCode(c:Concept) {
  return [c.archetype,c.massing,c.roof,c.cap,c.storeys,c.towers,c.windows,c.ornament,
    c.features.length?c.features.join('+'):'none'].join('/');
}
/** Canonical receipt token. The server writes the same order and separators. */
export function conceptCode(c:Concept) {
  return c.palette===undefined?shellCode(c):[shellCode(c),c.palette,c.floor,c.rooms?.length?c.rooms.join('+'):'none'].join('/');
}
export const maxConceptCode=160;
export function parseConceptCode(code:string):Concept|undefined {
  if(code.length>maxConceptCode||!/^[a-z_0-9/+]+$/.test(code)) return;
  const parts=code.split('/');
  if(parts.length!==9&&parts.length!==12) return;
  const [archetype,massing,roof,cap,storeys,towers,windows,ornament,list,palette,floor,rooms]=parts;
  if(!/^\d$/.test(storeys!)||!/^\d$/.test(towers!)) return;
  return Concept.safeParse({archetype,massing,roof,cap,storeys:Number(storeys),towers:Number(towers),windows,ornament,
    features:list==='none'?[]:list!.split('+'),
    ...(parts.length===12?{palette,floor,rooms:rooms==='none'?[]:rooms!.split('+')}:{})}).data;
}

export function describe(c:Concept) {
  const parts=[archetypeNames[c.archetype],massingNames[c.massing].toLowerCase(),roofNames[c.roof].toLowerCase()+' roof',
    c.storeys+(c.storeys===1?' storey':' storeys')];
  if(c.towers) parts.push(c.towers+(c.towers===1?' tower':' towers')+' · '+capNames[c.cap].toLowerCase()+' caps');
  if(c.features.length) parts.push(c.features.join(', '));
  if(c.palette) parts.push(paletteNames[c.palette].toLowerCase()+' interior'+(c.rooms?.length?' with '+c.rooms.join(', '):''));
  return parts.join(' · ');
}

// Small deterministic generator. Equal seeds and concepts give equal designs.
export function random(seed:number, salt='') {
  let h=seed>>>0;
  for(const ch of salt) h=Math.imul(h^ch.charCodeAt(0),0x01000193)>>>0;
  let a=(h^0x9e3779b9)>>>0;
  const next=()=>{
    a=(a+0x6d2b79f5)>>>0;
    let t=a;
    t=Math.imul(t^(t>>>15),t|1);
    t^=t+Math.imul(t^(t>>>7),t|61);
    return ((t^(t>>>14))>>>0)/4294967296;
  };
  return {
    next,
    int:(lo:number,hi:number)=>lo+Math.floor(next()*(hi-lo+1)),
    pick:<T,>(list:readonly T[])=>list[Math.floor(next()*list.length)]!,
    chance:(p:number)=>next()<p,
  };
}
export type Random = ReturnType<typeof random>;

// Ordered: named building types first, then weaker words such as "hall", "tower" or "cozy".
const kinds:[Archetype,RegExp][] = [
  ['castle',/\b(?:castles?|fortress(?:es)?|forts?|citadel|stronghold|bastion|fortified|ramparts?)\b|\b(?:a|the|stone|great|old|tall|central|round|square|inner) keep\b/],
  ['courtyard',/\b(?:courtyard (?:house|home|villa)|cloisters?|atrium|riad|hacienda|monastery|abbey|caravanserai|quadrangle)\b/],
  ['tower_house',/\b(?:tower ?house|wizard'?s? tower|mage tower|watch ?tower|lighthouse|spire house|tall tower|tower home)\b/],
  ['chalet',/\b(?:chalet|alpine|ski lodge|swiss|mountain (?:lodge|house|home|cabin))\b/],
  ['manor',/\b(?:manor|mansion|estate|villa|palace|chateau|château|stately|georgian|victorian|grand house)\b/],
  ['cottage',/\b(?:cottage|cabin|hut|bungalow|farmhouse|hobbit|croft|tiny house)\b/],
  ['longhouse',/\b(?:long ?house|viking|norse|mead ?hall|great hall|barn|nordic|lodge|hall)\b/],
  ['courtyard',/\bcourtyard\b/],
  ['tower_house',/\btower\b/],
  ['cottage',/\b(?:cozy|cosy|starter|small|little|quaint)\b/],
];
const cues = {
  massing:{
    l:/\bl[ -]?shaped\b|\bl shape\b/, t:/\bt[ -]?shaped\b/, u:/\bu[ -]?shaped\b|\b(?:two|twin|side) wings\b/,
    courtyard:/\b(?:inner )?courtyard\b|\bquadrangle\b/,
    cluster:/\b(?:compound|cluster|outbuildings?|several buildings|annex(?:es)?|stables?|workshop and|barn and)\b/,
    single:/\b(?:single block|compact|simple box|one building)\b/,
  } as Record<Massing,RegExp>,
  roof:{
    cross_gable:/\bcross[ -]?gabled?\b/, gambrel:/\b(?:gambrel|barn roof|dutch roof)\b/, mansard:/\bmansard\b/,
    flat:/\b(?:flat[ -]roof(?:ed)?|parapets?|roof ?terrace|modern)\b/, hip:/\bhip(?:ped)?\b/,
    gable:/\b(?:gable[ds]?|pitched|a[ -]frame|steep roofs?)\b/,
  } as Record<RoofForm,RegExp>,
  cap:{
    spire:/\b(?:spires?|steeples?|pinnacles?|needle)\b/, cone:/\b(?:conical|cones?|witch(?:'?s)? hats?|pointy|turrets?)\b/,
    pyramid:/\bpyramid(?:al)?\b/, battlement:/\b(?:battlements?|crenell?at\w*|crenels?|merlons?|ramparts?)\b/,
  } as Record<Cap,RegExp>,
  windows:{
    slit:/\b(?:arrow ?slits?|slit windows?|narrow windows?|loopholes?)\b/, arched:/\b(?:arch(?:ed|es)?|gothic|romanesque)\b/,
    tall:/\b(?:tall|large|big|floor[ -]to[ -]ceiling) windows?\b/, paired:/\b(?:paired|double|twin) windows?\b|\bshutters?\b/,
  },
  feature:{
    chimney:/\b(?:chimneys?|fireplaces?|hearths?)\b/, buttress:/\bbuttress(?:es|ed)?\b/,
    battlements:/\b(?:battlements?|crenell?at\w*|crenels?|merlons?|ramparts?)\b/,
    gatehouse:/\b(?:gate ?house|portcullis|drawbridge|grand gate|main gate|gates?)\b/, dormers:/\bdormers?\b/,
    balcony:/\bbalcon(?:y|ies)\b/, porch:/\b(?:porch(?:es)?|verandas?|portico|stoop)\b/, bay:/\b(?:bay windows?|oriels?)\b/,
    arcade:/\b(?:arcades?|colonnades?|cloisters?|columns|pillars)\b/, banners:/\b(?:banners?|flags?|pennants?|heraldry)\b/,
    lanterns:/\b(?:lanterns?|lamps?|lights|lit)\b/, ivy:/\b(?:ivy|vines?|overgrown|mossy|moss)\b/,
  } as Record<Feature,RegExp>,
  palette:{
    modern:/\b(?:modern|contemporary|colou?rful|vibrant|bright|minimalist|sleek|neon|pop)\b/,
    coastal:/\b(?:coastal|beach|seaside|ocean|nautical|harbou?r|lake ?house|marine)\b/,
    royal:/\b(?:royal|regal|palatial|luxur\w*|opulent|throne|noble|gilded)\b/,
    cottage:/\b(?:pastel|floral|cottagecore|quaint|whimsical|fairy ?tale)\b/,
    rustic:/\b(?:rustic|farm\w*|log cabin|cabin|viking|norse|medieval|timber)\b/,
  } as Record<InteriorPalette,RegExp>,
  floor:{
    checker:/\b(?:checker\w*|chequer\w*|chess ?board)\b/, tiles:/\b(?:tiled?|tiles|mosaic)\b/, stripes:/\b(?:stripe[sd]?|striped)\b/,
    border:/\b(?:bordered|inlaid|inlay|border)\b/, boards:/\b(?:parquet|floorboards?|planked)\b/,
  } as Record<FloorPattern,RegExp>,
  room:{
    lounge:/\b(?:lounge|living ?room|sitting ?room|den|parlou?r|sofas?|couch)\b/, dining:/\b(?:dining|banquet|feast\w*|dinner)\b/,
    bedroom:/\b(?:bed ?rooms?|bedchambers?|master suite)\b/, kitchen:/\b(?:kitchens?|cook\w*|bakery)\b/,
    library:/\b(?:library|study|books?|reading)\b/, bar:/\b(?:bars?|tavern|pub|inn|saloon)\b/,
    workshop:/\b(?:workshop|forge|smithy|craft\w*|workbench)\b/, garden:/\b(?:indoor garden|conservatory|greenhouse|garden room|planters?|pool)\b/,
  } as Record<RoomKit,RegExp>,
};
const numbers:Record<string,number>={one:1,single:1,two:2,double:2,twin:2,three:3,triple:3,four:4,five:5,six:6};

function first<T extends string>(table:Record<T,RegExp>, text:string):T|undefined {
  return (Object.keys(table) as T[]).find(key=>table[key].test(text));
}

/** Requirements stated in the brief. Unmentioned details stay open for variation. */
export function readConcept(brief:string) {
  const text=brief.toLowerCase().replace(/[_-]/g,' ').replace(/\b(?:not|without|no)\s+(?:a |an |the )?\w+(?: \w+)?/g,' ');
  const archetype=kinds.find(([,cue])=>cue.test(text))?.[0];
  const massing=first(cues.massing,text);
  const roof=first(cues.roof,text);
  const cap=first(cues.cap,text);
  const windows=first(cues.windows,text);
  const storey=/\b(one|single|two|double|three|triple|four|[1-4])[ -]?(?:storey|story|stories|storeys|floors?|levels?)\b/.exec(text);
  const tower=/\b(one|two|twin|three|four|five|six|[1-6]|corner|many)\s+(?:round |square |tall )?(?:towers?|turrets?)\b/.exec(text);
  const towers=tower ? tower[1]==='corner'?4:tower[1]==='many'?6:numbers[tower[1]!]??Number(tower[1]) :
    /\b(?:towers?|turrets?)\b/.test(text)?-1:undefined;
  const ornament=/\b(?:ornate|gorgeous|fancy|grand|elaborate|decorated|beautiful|fantastic|stunning|majestic|royal|regal|giant|huge|massive|epic|magnificent)\b/.test(text)
    ?'ornate':/\b(?:plain|simple|humble|minimal|rustic|modest)\b/.test(text)?'plain':undefined;
  const big=/\b(?:giant|huge|massive|enormous|grand|tall|towering|epic|large)\b/.test(text);
  const wanted=(Object.keys(cues.feature) as Feature[]).filter(f=>cues.feature[f].test(text));
  const rooms=(Object.keys(cues.room) as RoomKit[]).filter(k=>cues.room[k].test(text)).slice(0,3);
  return {archetype,massing,roof,cap,windows,ornament,big,towers,
    storeys:storey?numbers[storey[1]!]??Number(storey[1]):undefined, features:wanted,
    palette:first(cues.palette,text), floor:first(cues.floor,text), rooms};
}

type Profile = {massing:readonly Massing[];roof:readonly RoofForm[];cap:readonly Cap[];windows:readonly (typeof windowStyles[number])[];
  storeys:[number,number];towers:[number,number];features:readonly Feature[];always:readonly Feature[]};
/** Interior palettes and room kits that suit each archetype when the brief names none. */
export const interiorProfiles:Record<Archetype,{palette:readonly InteriorPalette[];rooms:readonly RoomKit[]}> = {
  castle:{palette:['royal','royal','rustic','modern'],rooms:['dining','library','bar','workshop','kitchen']},
  tower_house:{palette:['royal','rustic','modern','coastal'],rooms:['library','lounge','workshop','bar']},
  cottage:{palette:['cottage','rustic','cottage','coastal','modern'],rooms:['lounge','kitchen','library','garden','dining']},
  manor:{palette:['royal','modern','coastal','cottage','modern'],rooms:['lounge','dining','library','bar','garden']},
  longhouse:{palette:['rustic','rustic','royal'],rooms:['dining','kitchen','workshop','bar']},
  chalet:{palette:['rustic','cottage','modern','coastal'],rooms:['lounge','kitchen','library','bar']},
  courtyard:{palette:['coastal','modern','royal','cottage'],rooms:['dining','lounge','garden','library','bar']},
};
export const profiles:Record<Archetype,Profile> = {
  castle:{massing:['courtyard','courtyard','single','u','cluster'],roof:['flat','hip','gable','cross_gable'],cap:['battlement','cone','cone','pyramid','spire'],
    windows:['slit','arched'],storeys:[2,4],towers:[2,6],features:['buttress','banners','lanterns','ivy','gatehouse'],always:['battlements']},
  tower_house:{massing:['single','l','l','cluster'],roof:['hip','gable','flat','cross_gable'],cap:['cone','pyramid','spire','battlement'],
    windows:['slit','tall','arched'],storeys:[3,4],towers:[1,3],features:['buttress','banners','lanterns','ivy','chimney','balcony'],always:[]},
  cottage:{massing:['single','l','t','cluster','single'],roof:['gable','cross_gable','hip','gambrel','gable'],cap:['pyramid','cone'],
    windows:['paired','tall','paired'],storeys:[1,2],towers:[0,1],features:['chimney','dormers','porch','ivy','lanterns','bay'],always:[]},
  manor:{massing:['u','t','l','single','u'],roof:['hip','mansard','cross_gable','gable'],cap:['pyramid','cone','spire'],
    windows:['tall','arched','paired'],storeys:[2,3],towers:[0,2],features:['chimney','dormers','porch','bay','balcony','lanterns'],always:[]},
  longhouse:{massing:['single','cluster','l'],roof:['gable','gable','gambrel','hip'],cap:['pyramid','cone'],
    windows:['slit','paired'],storeys:[1,2],towers:[0,0],features:['chimney','porch','banners','lanterns','buttress'],always:[]},
  chalet:{massing:['single','l','t'],roof:['gable','cross_gable','gambrel'],cap:['pyramid','cone'],
    windows:['paired','tall'],storeys:[2,3],towers:[0,1],features:['chimney','porch','lanterns','dormers','ivy'],always:['balcony']},
  courtyard:{massing:['courtyard','courtyard','u'],roof:['hip','gable','flat','mansard'],cap:['pyramid','cone','battlement'],
    windows:['arched','tall','paired'],storeys:[1,3],towers:[0,4],features:['arcade','gatehouse','lanterns','chimney','banners'],always:[]},
};

/** Which archetypes fit a plot when the brief names none. A big brief favours large compositions. */
function fitting(width:number,depth:number,big=false):Archetype[] {
  const small=Math.min(width,depth), large=Math.max(width,depth);
  if(small<9) return ['cottage','tower_house','chalet','cottage'];
  if(small<13) return big?['manor','tower_house','longhouse','chalet']:['cottage','chalet','tower_house','longhouse','manor'];
  if(large>=2.2*small) return ['longhouse','castle','manor','courtyard',...(big?[]:['cottage'] as const)];
  if(small>=20) return big?['manor','castle','courtyard','manor','longhouse']:['manor','castle','courtyard','chalet','longhouse','manor'];
  return ['manor','castle','courtyard','chalet',...(big?[]:['cottage','tower_house'] as const),'longhouse'];
}

/** One complete concept from brief cues, the plot and a seed. Avoids repeating `previous` when possible. */
export function designConcept(brief:string, width:number, depth:number, seed:number, previous?:Concept):Concept {
  const cue=readConcept(brief);
  let best:Concept|undefined;
  for(let attempt=0;attempt<8;attempt++) {
    const r=random(seed+attempt*7919,'concept');
    const archetype=cue.archetype??r.pick(fitting(width,depth,cue.big));
    const p=profiles[archetype];
    const roof=cue.roof??r.pick(p.roof);
    const cap=cue.cap??r.pick(p.cap);
    const [lo,hi]=p.storeys;
    const storeys=Math.max(1,Math.min(4,cue.storeys??Math.min(hi,r.int(lo,hi)+(cue.big&&r.chance(.6)?1:0))));
    const towerRange=p.towers;
    const towers=Math.max(0,Math.min(6,cue.towers===undefined?r.int(towerRange[0],towerRange[1])
      :cue.towers<0?Math.max(1,r.int(towerRange[0],towerRange[1])):cue.towers));
    const optional=p.features.filter(f=>!p.always.includes(f));
    const extra=[...optional];
    for(let i=extra.length-1;i>0;i--) { const j=r.int(0,i); [extra[i],extra[j]]=[extra[j]!,extra[i]!]; }
    extra.length=Math.min(extra.length,r.int(1,3));
    const list=[...new Set<Feature>([...cue.features,...p.always,...extra])].slice(0,5);
    if(cap==='battlement'&&!list.includes('battlements')&&list.length<5) list.push('battlements');
    // Interior choices draw from their own stream, so they never change the building itself.
    const ri=random(seed+attempt*7919,'interior'), ip=interiorProfiles[archetype];
    const rooms=[...cue.rooms];
    const pool=ip.rooms.filter(k=>!rooms.includes(k));
    while(rooms.length<Math.min(3,ri.int(2,3))&&pool.length) rooms.push(pool.splice(ri.int(0,pool.length-1),1)[0]!);
    const concept=Concept.parse({
      archetype, massing:cue.massing??r.pick(p.massing), roof, cap, storeys, towers,
      windows:cue.windows??r.pick(p.windows), ornament:cue.ornament??r.pick(['trimmed','ornate','trimmed','plain'] as const),
      features:list, palette:cue.palette??ri.pick(ip.palette), floor:cue.floor??ri.pick(floorPatterns), rooms,
    });
    best??=concept;
    if(!previous||conceptCode(concept)!==conceptCode(previous)) return concept;
  }
  return best!;
}
