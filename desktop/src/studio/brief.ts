import { z } from 'zod';
import { LocalModel } from '../data.ts';
import { studioSize, type StudioPlot, type StudioSize } from '../houseSize.ts';
import type { Example } from './exampleDesigns.ts';
import { stateCounts } from './grid.ts';
import { themes, type StudioBrief, type StudioPlan } from './types.ts';
import { conceptCode, parseConceptCode, type Concept } from './concept.ts';
import { DrawingReceipt, requestLimits, type Drawing } from './receipt.ts';

export const gardens = ['rose','meadow','lavender'] as const;
export const facades = ['clock','rose','timber'] as const;
export const skylines = ['grand','twin','country'] as const;
export const maxSeed = 9_999_999;
export const Seed = z.int().min(1).max(maxSeed);
export const Palette = z.strictObject({ theme:z.enum(themes), tower:z.enum(['left','right']), garden:z.enum(gardens),
  facade:z.enum(facades),skyline:z.enum(skylines) });
export const StudioAnswer = z.strictObject({
  model:LocalModel, design:Palette, elapsedMs:z.int().nonnegative().max(60_000),
});
export const description = z.string().transform(text=>text.replace(/[\r\n\t]+/gu,' '))
  .pipe(z.string().trim().min(1).max(requestLimits.brief).refine(value => !/[\p{Cc}\p{Cf}]/u.test(value)));
export type Choices = z.infer<typeof Palette>;
/** `concept` composes a preview-only plot design. `frame` shows the survival frame the crew can build instead. */
export type Edition = { brief:StudioBrief; mountain?:boolean; source:string; detail?:string; wood?:string;
  concept?:Concept; frame?:boolean; drawing?:Drawing; compact?:Required<Pick<StudioPlan,'width'|'depth'|'height'|'grid'>>; title?:string };
type SavedView = { text:string; span:StudioSize|undefined };
type History = { editions:(Edition & {view?:SavedView})[]; index:number; slot:string; text:string };
export type Book = History & { returnTo?:{book:History; plot:StudioPlot; scope:string} };
export const initialBook: Book = {
  editions:[{ brief:{theme:'tide',tower:'right',garden:'rose',seed:827,facade:'clock',skyline:'grand'}, source:'Studio preset' }],
  index:0, slot:'', text:'',
};

/** Browse one temporary example at a time. Even a full undo/redo history stays intact. */
export function previewHouse(book:Book, plot:StudioPlot, scope:string, example:Extract<Example,{kind:'house'}>) {
  const returnTo=book.returnTo??{book,plot,scope};
  const {drawing,title}=example;
  const entry:Edition={brief:{...book.editions[book.index]!.brief,fit:undefined},drawing,title,
    source:'Example · '+title,detail:drawing.strokes.length+' strokes'};
  return {book:{editions:[entry],index:0,slot:book.slot,text:example.brief,returnTo},
    plot:{span:studioSize({width:drawing.width,depth:drawing.depth})}};
}

function ownWork(book:Book):History {
  return book.returnTo?{...book.returnTo.book,slot:book.slot}:book;
}

export function leaveExample(book:Book, scope:string) {
  const original=ownWork(book);
  const plot=book.returnTo?.scope===scope?book.returnTo.plot:{span:drawnSpan(original)??book.returnTo?.plot.span};
  return {book:original,plot};
}

export function revise(current: Book, change: Edition): Book {
  const book=ownWork(current);
  const editions = [...book.editions.slice(0,book.index+1),change].slice(-24);
  return { ...book, editions, index:editions.length - 1 };
}

/** Adds a design that took its time. Whatever was changed meanwhile stays one step behind it. */
export function append(current:Book, made:Edition, prompt?:string):Book {
  const book=current.returnTo
    ? {...rememberView(ownWork(current),current.returnTo.plot.span),text:prompt??current.returnTo.book.text}
    : current;
  const editions=[...book.editions,made].slice(-24);
  return {...book,editions,index:editions.length-1};
}

// A Projects prompt replaces both editor fields. Remember them on the inactive
// edition for undo/redo, keeping map coordinates under the current world's control.
export function rememberView(book:Book, span:StudioSize|undefined):Book {
  const editions=book.editions.slice();
  editions[book.index]={...editions[book.index]!,view:{text:book.text,span}};
  return {...book,editions};
}

export function moveDesign(book:Book, span:StudioSize|undefined, index:number) {
  const {view,...edition}=book.editions[index]!;
  if (!view) {
    const next={...book,index};
    return {book:next,span:drawnSpan(next)??span};
  }
  const saved=rememberView(book,span);
  saved.editions[index]=edition;
  return {book:{...saved,index,text:view.text},span:view.span};
}

const signals = {
  theme: {
    hearth:/\b(?:hearth|terracotta|brick|warm|rust|red|orange|autumn|foxglove|ember)\b/,
    tide:/\b(?:tide|verdigris|cyan|teal|turquoise|ocean|coastal|blue|marine|sea|aquamarine|prismarine)\b/,
    briar:/\b(?:briar|plum|amethyst|magenta|purple|violet|wisteria|lilac|mauve)\b/,
  },
  tower:{ left:/\bleft\b/, right:/\bright\b/ },
  garden:{
    rose:/\broses?\b/, meadow:/\b(?:meadow|wildflowers?|grassland)\b/, lavender:/\blavender\b/,
  },
  facade:{
    clock:/\bclock(?:work)?\b/,rose:/\b(?:rosette|rose[ -](?:window|glass|facade|gable)|stained[ -]glass)\b/,
    timber:/\b(?:timber|crossed[ -](?:braces|beams))\b/,
  },
  skyline:{
    grand:/\b(?:grand|tall[ -]spires?|soaring)\b/, twin:/\b(?:twin|matching[ -](?:turrets|towers))\b/,
    country:/\b(?:country|chimney|cottage|shorter|low[ -]roofs?)\b/,
  },
};

function unambiguous<T extends string>(choices:Record<T,RegExp>, text:string): T | undefined {
  const keys = (Object.keys(choices) as T[]).filter(name => choices[name].test(text));
  return keys.length === 1 ? keys[0] : undefined;
}

/** Preserve direct requests. Let the model resolve conflicting or unspecified details. */
export function readPreferences(brief:string) {
  const text = brief.toLowerCase().replace(/\b(?:not|without|no)\s+(?:the |a )?\w+/g,'');
  const seedMatch = /\bseed\s*[:=#]?\s*(-?\d+(?:\.\d+)?)\b/.exec(text);
  const requested = seedMatch ? Seed.safeParse(Number(seedMatch[1])) : undefined;
  if (requested && !requested.success) throw new Error('Use a whole seed from 1 to 9,999,999.');
  const seed = requested?.data;
  const theme = unambiguous(signals.theme,text);
  const tower = unambiguous(signals.tower,text);
  const garden = unambiguous(signals.garden,text.replace(/\brose[ -](?:window|glass|facade|gable)\b/g,''));
  const facade = unambiguous(signals.facade,text);
  const skyline = unambiguous(signals.skyline,text);
  return {theme,tower,garden,seed,facade,skyline};
}

export function interpret(brief:string, current:StudioBrief, design?:Choices): StudioBrief {
  const fields = readPreferences(brief);
  const fallback = design ?? current;
  return {
    theme:fields.theme ?? fallback.theme, tower:fields.tower ?? fallback.tower,
    garden:fields.garden ?? fallback.garden, seed:fields.seed ?? current.seed,
    facade:fields.facade ?? fallback.facade ?? 'clock', skyline:fields.skyline ?? fallback.skyline ?? 'grand',
  };
}

export function reroll(seed:number) {
  const random = crypto.getRandomValues(new Uint32Array(1))[0]!;
  return 1 + ((seed + random % (maxSeed - 1)) % maxSeed);
}

/** Counts occupied schematic cells by base block ID. No recipe or survival cost assumptions. */
export function materialsOf(plan:StudioPlan) {
  const totals = new Map<string,number>();
  for (const [state,count] of stateCounts(plan)) {
    const key = state.split('[')[0]!.replace(/^minecraft:/,'');
    if (key === 'air' || key === 'cave_air' || key === 'void_air' || key === 'structure_void') continue;
    totals.set(key,(totals.get(key) ?? 0) + count);
  }
  return [...totals].sort(([a,n],[b,m]) => m-n || a.localeCompare(b));
}

const whole=z.int().min(0).max(256);
export const savedEdition=z.object({
  brief:z.object({ theme:Palette.shape.theme, tower:Palette.shape.tower, garden:Palette.shape.garden, seed:Seed,
    facade:Palette.shape.facade.optional(), skyline:Palette.shape.skyline.optional(),
    finish:z.object({panel:z.string().max(64),tile:z.string().max(64)}).optional(),
    amenities:z.object({portal:z.boolean(),enchanting:z.boolean(),storage:whole}).optional(),
    fit:z.object({width:whole,depth:whole,left:whole,front:whole,across:whole,back:whole}).optional() }),
  mountain:z.boolean().optional(), source:z.string().max(120), detail:z.string().max(320).optional(),
  wood:z.string().max(32).optional(), concept:z.string().max(200).optional(), frame:z.boolean().optional(),
  compact:z.object({
    width:z.int().min(5).max(120),depth:z.int().min(5).max(120),height:z.int().positive().max(118),
    grid:z.object({cells:z.instanceof(Uint16Array),blocks:z.int().positive().max(50_000),
      palette:z.array(z.string().min(1).max(256)).min(3).max(4098)}),
  }).refine(({width,depth,height,grid})=>grid.cells.length===width*depth*height
    && grid.cells.every(n=>n<grid.palette.length) && grid.cells.reduce((n,v)=>n+Number(v>1),0)===grid.blocks).optional(),
  drawing:DrawingReceipt.optional(), title:z.string().max(80).optional(),
});
const savedBook=z.object({ version:z.literal(1), editions:z.array(savedEdition).min(1).max(24), index:z.int().min(0),
  slot:z.string().max(16), text:z.string().max(requestLimits.brief) })
  .refine(b=>b.index<b.editions.length);

/** Everything the owner drew here. Map coordinates belong to a world and are left out. */
export function bookRecord(current:Book) {
  const book=ownWork(current);
  return { version:1, index:book.index, slot:book.slot, text:book.text,
    editions:book.editions.map(({view:_,concept,...edition})=>({...edition,...(concept&&{concept:conceptCode(concept)})})) };
}
/** The plot a drawing was made for, so that it opens again as it was. */
export const drawnSpan=(book:Book)=>{
  const edition=book.editions[book.index], drawing=edition?.drawing??edition?.compact;
  return drawing&&studioSize({width:drawing.width,depth:drawing.depth});
};
/** Undefined when nothing usable was saved. */
export function restoreBook(value:unknown):Book|undefined {
  const parsed=savedBook.safeParse(value);
  if (!parsed.success) return;
  const {editions,index,slot,text}=parsed.data;
  const clean=<T extends object>(row:T)=>Object.fromEntries(Object.entries(row).filter(([,v])=>v!==undefined));
  return { index,slot,text,editions:editions.map(({concept,...edition})=>{
    const known=concept===undefined?undefined:parseConceptCode(concept);
    return {...clean(edition),...(known&&{concept:known})} as Edition;
  }) };
}
