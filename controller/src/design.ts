import { z } from 'zod';
import { Design, Style, Wood } from './contracts.js';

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
const palette: Record<Design['style'], Design['wood']> = {
  lodge: 'spruce', watchtower: 'oak', medieval: 'oak', nordic: 'spruce', rustic: 'oak', japanese: 'cherry',
  modern: 'birch', greek: 'pale_oak', gothic: 'dark_oak', fantasy: 'cherry',
};
const woodPattern = new RegExp('\\b(?:' + [...Wood.options].sort((a, b) => b.length - a.length)
  .map(name => name.replaceAll('_', ' ')).join('|') + ')\\b', 'gu');
const cardinals = ['north', 'east', 'south', 'west'];
const houses = /\b(shelter|home|hut|temple|house|lodge|base|hall|villa|tavern|longhouse|castle|keep|fort|shrine|pagoda|cottage|cabin|farmhouse|barn|refuge|retreat|outpost)\b/u;
const fields = z.strictObject({
  style: Style.optional(), wood: Wood.optional(), width: Design.shape.width.optional(),
  depth: Design.shape.depth.optional(), turns: Design.shape.turns.optional(),
});
export type DesignFields = z.output<typeof fields>;
export type Brief = { fixed: DesignFields; local: Design };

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
  a an the please i we us our me my want need can you would could like to for on by from in at of and with as is it any
  your that this some myself something make design preview create craft build sketch draft show suggest recommend propose
  plan choose pick surprise imagine generate use using made style styled themed inspired type wood wooden timber planks
  material materials features details accents footprint size blocks block wide tall deep long width depth architecture
  small compact big large grand spacious cozy cosy elegant beautiful pretty detailed high quality lovely creative unique
  super great very really intricate stunning gorgeous impressive custom personalized charming neat fine tall short simple
  cool nice good best awesome cute simple quiet warm welcoming practical safe starter survival tiny bright dark minimal
  stylish homey sturdy roomy open light flat steep watch lookout guard view windows roof garden path forest hill river
  mountain village cliff valley water lake shore beach players friends family team crew explorers new nearby
  mountains hills trees plains fields slopes sea cliffs coast near along beside among nestled overlooking
  woodland gabled gables detail
  terrain aware based aligned adaptive adapt fit fits match suits best slope site align alignment auto automatic automatically
  face facing faces entrance towards toward door front orientation orient oriented direction rotation rotate clockwise
  quarter turns turn by x have let decide map ground landscape available local surroundings around choose suitable
`.trim().split(/\s+/u));
function recognized(text: string) {
  const words = text.replace(woodPattern, ' ').replace(/[^\p{L}]+/gu, ' ').trim().split(/\s+/u);
  return words.every(word => !word || vocabulary.has(word) || Style.options.some(style => style === word)
    || houses.test(word) || Object.values(aliases).some(pattern => pattern.test(word)));
}

export function parseBrief(instruction: string): Brief | null {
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
  const woods = new Set([...rest.matchAll(woodPattern)].map(m => m[0].replaceAll(' ', '_')));
  const styles = new Set(Style.options.filter(style => new RegExp('\\b' + style + '\\b', 'u').test(rest)
    || aliases[style].test(rest)));
  if (styles.size === 0) {
    if (/\b(longhouse)\b/u.test(rest)) styles.add('nordic');
    if (/\b(castle|keep|fort)\b/u.test(rest)) styles.add('medieval');
    if (/\b(shrine|pagoda)\b/u.test(rest)) styles.add('japanese');
    if (/\b(cabin|cottage|barn|farmhouse)\b/u.test(rest)) styles.add('rustic');
  }
  if (styles.has('watchtower')) { widths.add(7); depths.add(7); }
  if (styles.has('lodge') || widths.has(15) || depths.has(9)) {
    styles.add('lodge'); widths.add(15); depths.add(9);
  }
  if (/\d/u.test(rest) || [styles, woods, widths, depths, turns].some(values => values.size > 1)) return null;
  if (!styles.size && !widths.size && !depths.size && !houses.test(rest)
      && !/\b(design|preview|plan|surprise|architecture)\b/u.test(rest)) return null;
  if (!recognized(rest) || !turns.size && /\b(rotate|rotation|turns?|facing|face|orientation)\b/u.test(rest)) return null;
  const parsed = fields.safeParse({
    ...(styles.size && { style: [...styles][0] }), ...(woods.size && { wood: [...woods][0] }),
    ...(widths.size && { width: [...widths][0] }), ...(depths.size && { depth: [...depths][0] }),
    ...(turns.size && { turns: [...turns][0] }),
  });
  if (!parsed.success) return null;
  const fixed = parsed.data;
  const style = fixed.style ?? 'rustic';
  const large = /\b(grand|large|wide|big|spacious)\b/u.test(text);
  const local = Design.safeParse({ type: 'design', style, wood: fixed.wood ?? palette[style],
    width: fixed.width ?? (large ? 7 : 5), depth: fixed.depth ?? (large || /\b(long|longhouse)\b/u.test(text) ? 7 : 5),
    turns: fixed.turns ?? -1 });
  return local.success ? { fixed, local: local.data } : null;
}

export function respectsBrief(result: Design, fixed: DesignFields): boolean {
  return Object.entries(fixed).every(([key, value]) => result[key as keyof DesignFields] === value);
}
