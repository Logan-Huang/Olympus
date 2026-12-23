import { z } from 'zod';
import { LocalModel } from '../data.ts';
import type { StudioSize } from '../houseSize.ts';
import { themes, type StudioBrief, type StudioPlan } from './types.ts';
import type { Concept } from './concept.ts';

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
  .pipe(z.string().trim().min(1).max(512).refine(value => !/[\p{Cc}\p{Cf}]/u.test(value)));
export type Choices = z.infer<typeof Palette>;
/** `concept` composes a preview-only plot design. `frame` shows the survival frame the crew can build instead. */
export type Edition = { brief:StudioBrief; mountain?:boolean; source:string; detail?:string; wood?:string;
  concept?:Concept; frame?:boolean; drawing?:StudioPlan };
type SavedView = { text:string; span:StudioSize|undefined };
export type Book = { editions:(Edition & {view?:SavedView})[]; index:number; slot:string; text:string };
export const initialBook: Book = {
  editions:[{ brief:{theme:'tide',tower:'right',garden:'rose',seed:827,facade:'clock',skyline:'grand'}, source:'Studio preset' }],
  index:0, slot:'', text:'',
};

export function revise(book: Book, change: Edition): Book {
  const editions = [...book.editions.slice(0,book.index+1),change].slice(-24);
  return { ...book, editions, index:editions.length - 1 };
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
  if (!view) return {book:{...book,index},span};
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
  for (const block of plan.blocks) {
    const key = block.state.split('[')[0]!.replace(/^minecraft:/,'');
    if (key === 'air' || key === 'cave_air' || key === 'void_air' || key === 'structure_void') continue;
    totals.set(key,(totals.get(key) ?? 0) + 1);
  }
  return [...totals].sort(([a,n],[b,m]) => m-n || a.localeCompare(b));
}
