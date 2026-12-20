import { z } from 'zod';
import { Design, Style, Wood } from './contracts.js';
import { conceptMarker } from './concept.js';

const aliases = {
  medieval: /\b(tudor|fortified)\b/u,
  nordic: /\b(viking|norse|scandinavian|alpine)\b/u,
  rustic: /\b(countryside|country)\b/u,
  japanese: /\b(zen|kyoto)\b/u,
  modern: /\b(contemporary|minimalist|flat roof)\b/u,
  greek: /\b(hellenic|olympian|classical)\b/u,
  gothic: /\b(cathedral|dark castle)\b/u,
  fantasy: /\b(elven|fairy|wizard|magical)\b/u,
  watchtower: /\b(watch ?tower|lookout ?tower|guard ?tower|tower)\b/u,
  lodge: /\b(mansion|manor|(?:forest|woodland) ?house|(?:grand )?gabled hall)\b/u,
} as const;
const palette: Record<z.infer<typeof Style>, Design['wood']> = {
  lodge: 'spruce', watchtower: 'oak', medieval: 'oak', nordic: 'spruce', rustic: 'oak', japanese: 'cherry',
  modern: 'birch', greek: 'pale_oak', gothic: 'dark_oak', fantasy: 'cherry',
};
const woodPattern = new RegExp('\\b(?:' + [...Wood.options].sort((a, b) => b.length - a.length)
  .map(name => name.replaceAll('_', ' ')).join('|') + ')\\b', 'gu');
const cardinals = ['north', 'east', 'south', 'west'];
const houses = /\b(shelter|home|hut|temple|house|lodge|base|hall|villa|tavern|longhouse|castle|keep|fort|shrine|pagoda|cottage|cabin|farmhouse|barn|refuge|retreat|outpost)\b/u;
const fields = z.strictObject({
  style: Style.optional(), wood: Wood.optional(), width: Design.shape.width.optional(),
  depth: Design.shape.depth.optional(), turns: Design.shape.turns.optional(), roof: Design.shape.roof,
});
export type DesignFields = z.output<typeof fields> & {finish?:Partial<NonNullable<Design['finish']>>};
export type Brief = { fixed: DesignFields; local: Design; studio?: boolean; concept?: boolean };

function orientation(text: string, values: Set<number>) {
  let result = text.replace(/\b(?:turns?|rotation|orientation)\s*[:=]?\s*(-1|[0-3])\b(?!\s*(?:°|degrees?))/gu,
    (_, n: string) => { values.add(Number(n)); return ' '; });
  result = result.replace(/\b([0-3])\s*(?:quarter[ -])?turns?\b/gu, (_, n: string) => {
    values.add(Number(n)); return ' ';
  });
  result = result.replace(/\b(?:rotate[d]?|turn|rotation)\s*(?:by\s*)?(\d+)\s*(?:°|degrees?)?|\b(\d+)\s*(?:°|degrees?)/gu,
    (_, a: string, b: string) => { values.add(Number(a ?? b) / 90); return ' '; });
  result = result.replace(/\b(?:no rotation|unrotated)\b/gu, () => { values.add(0); return ' '; });
  result = result.replace(/\b(north|east|south|west)\b/gu, d => { values.add(cardinals.indexOf(d)); return ' '; });
  if (/\b(?:auto|automatic|automatically|terrain|site[ -]based)\b/u.test(result)) values.add(-1);
  return result;
}

// The brief is a small design language. Reject unknown styles or materials
// instead of silently dropping unfamiliar adjectives and changing the request.
const vocabulary = new Set(`
  a an the go all everyone giant please i we us our me my want need can you would could like to for on by from in at of and with as is it any
  your that this some myself something make design preview create craft build sketch draft show suggest recommend propose
  plan choose pick surprise imagine generate use using made style styled themed inspired type wood wooden timber planks
  material materials features details accents footprint size blocks block wide tall deep long width depth architecture
  small compact big large grand spacious cozy cosy elegant beautiful pretty detailed high quality lovely creative unique
  super great very really intricate stunning gorgeous impressive custom personalized charming neat fine tall short simple
  cool nice good best awesome cute simple quiet warm welcoming practical safe starter survival tiny bright dark minimal
  stylish homey sturdy roomy open light flat steep watch lookout guard view windows roof garden path forest hill river
  mountain village cliff valley water lake shore beach players friends family team crew explorers new nearby
  early beginner middle mid late game timbered framing pitched gable eaves beams framed flue chimney
  bay bays cupboards shelves shelving cabinet cabinets hearth pane panes glass checker rug runner lit pantry
  walkway aisle boarded floor flooring snug reading nook alcove counter trusses loft lights lantern lanterns
  mountains hills trees plains fields slopes sea cliffs coast near along beside among nestled overlooking
  furnished decorated interior interiors bedroom bed beds storage workbench furnace furnaces functional workshop kitchen
  woodland gabled gables detail gallery galleries porch porches covered projecting hall recessed shared community communal
  village district group larger bigger huge spacious railings balconies balcony overhang ridge lamps veranda verandas
  terrain aware based aligned adaptive adapt fit fits match suits best slope site align alignment auto automatic automatically
  face facing faces entrance towards toward door front orientation orient oriented direction rotation rotate clockwise
  quarter turns turn by x have let decide map ground landscape available local surroundings around choose suitable
`.trim().split(/\s+/u));
function recognized(text: string) {
  const words = text.replace(woodPattern, ' ').replace(/[^\p{L}]+/gu, ' ').trim().split(/\s+/u);
  return words.every(word => !word || vocabulary.has(word) || Style.options.some(style => style === word)
    || houses.test(word) || Object.values(aliases).some(pattern => pattern.test(word)));
}

// Parse only the Studio envelope and its final generated settings. Numbers or
// settings quoted in the owner's creative brief cannot override the selection.
function studioMaterials(text: string): Pick<DesignFields,'wood'|'finish'> | null {
  const marker = ' · Current settings ';
  const index = text.lastIndexOf(marker);
  if (index < 0) return {};
  const settings = text.slice(index + marker.length).split(' · Map ')[0]!;
  const choice = /^(?:hearth|tide|briar) (?:left|right) (?:(?:clock|rose|timber) )?(?:(?:grand|twin|country) )?(?:rose|meadow|lavender) (?:timber (\S+) )?panel (\S+) tile (\S+)$/u.exec(settings);
  if (!choice) return /\b(?:panel|tile)\b/u.test(settings) ? null : {};
  const wood = Wood.optional().safeParse(choice[1]);
  const finish = Design.shape.finish.unwrap().safeParse({panel:choice[2],tile:choice[3]});
  if (!wood.success || !finish.success) return null;
  const {panel,tile} = finish.data;
  return {
    ...(wood.data && {wood:wood.data}),
    ...((panel !== 'mixed' || tile !== 'mixed') && {finish:{
      ...(panel !== 'mixed' && {panel}), ...(tile !== 'mixed' && {tile}),
    }}),
  };
}

export function parseBrief(instruction: string): Brief | null {
  const studio = /^studio (?:draft )?(cottage|gallery|manor|custom ([1-9]\d?)[x×]([1-9]\d?)) · (.+)$/iu.exec(instruction);
  if (studio) {
    // Only a draft may ask for a free-form concept. The desktop writes the marker after every owner field.
    const concept = /^studio draft /iu.test(instruction) && conceptMarker.test(instruction);
    if (concept) instruction = instruction.replace(conceptMarker, '');
    const scale = studio[1]!.toLowerCase();
    const custom = !!studio[2];
    const width = custom ? Number(studio[2]) : scale === 'cottage' ? 7 : scale === 'gallery' ? 11 : 15;
    const depth = custom ? Number(studio[3]) : width === 15 ? 9 : 7;
    if (custom && ((depth === 7 && [7,11].includes(width)) || (depth === 9 && width === 15))) return null;
    const materials = studioMaterials(instruction);
    if (!materials) return null;
    const local = Design.safeParse({
      type:'design', width, depth, style:'hearth', wood:materials.wood ?? 'oak', turns:custom ? 0 : -1,
      ...((custom || materials.finish) && {studio:{facade:'timber',skyline:'country',garden:'meadow'}}),
      ...(materials.finish && {finish:{panel:'mixed',tile:'mixed',...materials.finish}}),
    });
    if (!local.success) return null;
    return { studio:true, ...(concept && {concept:true}), fixed:{width,depth,...(custom && {turns:0}),...materials}, local:local.data };
  }
  const text = instruction.normalize('NFKC').toLowerCase().replaceAll('_', ' ');
  if (/(?:^|[\s:=×x])[-−]\s*\d/u.test(text.replace(/\b(?:turns?|rotation|orientation)\s*[:=]?\s*-1\b/gu, ' '))) return null;
  if (/\d[.,]\d|\b(?:counter[ -]?clockwise|anticlockwise|northeast|southeast|southwest|northwest)\b/u.test(text)) return null;
  const widths = new Set<number>(), depths = new Set<number>(), turns = new Set<number>();
  let rest = orientation(text, turns);
  if (rest.includes('−')) return null;
  rest = rest.replaceAll('-', ' ');
  rest = rest.replace(/\b(\d+)\s*(?:x|×|by)\s*(\d+)\b/gu, (_, w: string, d: string) => {
    widths.add(Number(w)); depths.add(Number(d)); return ' ';
  });
  rest = rest.replace(/\b(width|depth)\s*[:=]?\s*(\d+)\b/gu, (_, axis: string, n: string) => {
    (axis === 'width' ? widths : depths).add(Number(n)); return ' ';
  });
  rest = rest.replace(/\b(\d+)\s*(?:blocks?\s*)?(wide|deep|long)\b/gu, (_, n: string, axis: string) => {
    (axis === 'wide' ? widths : depths).add(Number(n)); return ' ';
  });
  const slate = /\b(?:cobbled )?deepslate\b/u.test(rest);
  const cobble = /\b(?:cobblestone|cobble)\b/u.test(rest);
  if (slate && cobble) return null;
  const roof = slate ? 'cobbled_deepslate' : cobble ? 'cobblestone' : undefined;
  if (roof) {
    widths.add(11); depths.add(7);
    rest = rest.replace(/\b(?:cobblestone|cobble|(?:cobbled )?deepslate)\b/gu, ' ');
  }
  const woods = new Set([...rest.matchAll(woodPattern)].map(m => m[0].replaceAll(' ', '_')));
  const styles = new Set(Style.options.filter(style => new RegExp('\\b' + style + '\\b', 'u').test(rest)
    || aliases[style].test(rest)));
  const large = /\b(giant|huge|grand|large|larger|bigger|wide|big|spacious|communal|shared|group|crew|everyone|all of us)\b/u.test(rest);
  const compact = /\b(small|starter|beginner|early|tiny|compact|hut)\b/u.test(rest);
  if (styles.size === 0) {
    if (large && !compact && !widths.size && !depths.size && /\b(house|home|villa|hall|base)\b/u.test(rest)) styles.add('lodge');
    if (/\b(longhouse)\b/u.test(rest)) styles.add('nordic');
    if (/\b(castle|keep|fort)\b/u.test(rest)) styles.add('medieval');
    if (/\b(shrine|pagoda)\b/u.test(rest)) styles.add('japanese');
    if (/\b(cabin|cottage|barn|farmhouse)\b/u.test(rest)) styles.add('rustic');
  }
  if (styles.has('watchtower')) { widths.add(7); depths.add(7); }
  if (styles.has('lodge') || widths.has(15) || depths.has(9)) {
    styles.add('lodge'); widths.add(15); depths.add(9);
  }
  // Reserve a full gallery by default. Explicit small footprints and survival shelters remain available.
  if (compact && !widths.size && !depths.size && !/\b(shelter|tiny)\b/u.test(rest) && houses.test(rest)) {
    widths.add(7); depths.add(7);
  }
  if (widths.has(11)) depths.add(7);
  if (!widths.size && !depths.size && !compact && (large || !/\bshelter\b/u.test(rest))
      && (houses.test(rest) || styles.size || /\b(design|preview|plan|surprise|architecture)\b/u.test(rest))) {
    widths.add(11); depths.add(7);
  }
  if (/\d/u.test(rest) || [styles, woods, widths, depths, turns].some(values => values.size > 1)) return null;
  if (!styles.size && !widths.size && !depths.size && !houses.test(rest)
      && !/\b(design|preview|plan|surprise|architecture)\b/u.test(rest)) return null;
  if (!recognized(rest) || !turns.size && /\b(rotate|rotation|turns?|facing|face|orientation)\b/u.test(rest)) return null;
  const parsed = fields.safeParse({
    ...(styles.size && { style: [...styles][0] }), ...(woods.size && { wood: [...woods][0] }),
    ...(widths.size && { width: [...widths][0] }), ...(depths.size && { depth: [...depths][0] }),
    ...(turns.size && { turns: [...turns][0] }), ...(roof && { roof }),
  });
  if (!parsed.success) return null;
  const fixed = parsed.data;
  const style = fixed.style ?? 'rustic';
  const local = Design.safeParse({ type: 'design', style, wood: fixed.wood ?? palette[style],
    width: fixed.width ?? (large ? 7 : 5), depth: fixed.depth ?? (large || /\b(long|longhouse)\b/u.test(text) ? 7 : 5),
    turns: fixed.turns ?? -1, ...(roof && { roof }) });
  return local.success ? { fixed, local: local.data } : null;
}

export function respectsBrief(result: Design, fixed: DesignFields): boolean {
  const {finish, ...rest} = fixed;
  return result.roof === fixed.roof && Object.entries(rest).every(([key, value]) => result[key as keyof typeof rest] === value)
    && (!finish?.panel || result.finish?.panel === finish.panel)
    && (!finish?.tile || result.finish?.tile === finish.tile);
}
