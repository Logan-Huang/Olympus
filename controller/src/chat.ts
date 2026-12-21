import type { AgentProfile } from './engine.js';
import type { ValidatedObservation } from './contracts.js';

/**
 * Conversation helpers that need no model. Everything here only produces words: a reply can point a player at the
 * exact phrase that starts work, but it never starts, promises or reports work itself.
 */
const LIMIT = 160;

/** Lower case, plain apostrophes, no closing punctuation and no "hey Atlas" in front. */
function clean(text: string, alias: string) {
  return text.normalize('NFKC').toLowerCase().replaceAll('’', "'").replace(/\s+/gu, ' ').trim()
    .replace(new RegExp('^(?:hey |ok |okay |yo )?@?(?:ai\\.)?' + alias.toLowerCase() + '[,:]? +', 'u'), '')
    .replace(/[\s.!?,]+$/u, '');
}

/** Stable for one message and different across messages, crew members and turns. */
function pick<T>(choices: readonly [T, ...T[]], seed: string): T {
  let hash = 7;
  for (const char of seed) hash = (hash * 31 + (char.codePointAt(0) ?? 0)) >>> 0;
  return choices[hash % choices.length] ?? choices[0];
}

const ASK = new RegExp('^(?:(?:can|could|will|would) (?:you|u|someone|somebody|anyone|we) |please |pls |plz )*'
  + '(?:(?:give|get|bring|fetch|grab|hand|pass|toss|throw|find|make|craft|forge|lend|send)(?: (?:me|us))?'
  + '|gimme|(?:i|we) (?:really |just |still )?(?:need|want|could use|would like)'
  + '|(?:can|could|may) (?:i|we) (?:please )?(?:have|get|borrow)|need|do you have|have you got|got) (.+)$', 'u');
const SET = /^(?:.* )?(armor|armour|gear|tools|kit|equipment)$/u;

const LEAD = new RegExp('^(?:an?|some|any|the|your|my|our|more|of|full|complete|set|suit|spare|extra|new|\\d+|one|two|three|four'
  + '|five|six|seven|eight|nine|ten|dozen|couple|few|stacks?) ', 'u');

function wanted(text: string) {
  let phrase = ASK.exec(text)?.[1]?.replace(/ (?:please|pls|plz|now|on you|for .+|to .+)$/u, '').trim();
  // Peel "a full set of", "four", "some of your" and similar words off the front, one at a time.
  for (let i = 0; phrase && i < 5; i++) phrase = phrase.replace(LEAD, '').trim();
  return phrase;
}

/** Carried items whose name matches the words the player used. Exact names win over a shared last word. */
function carried(phrase: string, inventory: Record<string, number>) {
  const singular = (word: string) => word.length > 3 && word.endsWith('s') && !word.endsWith('ss') ? word.slice(0, -1) : word;
  const name = phrase.split(' ').map(singular).join(' ');
  const rows = Object.entries(inventory).filter(([, count]) => count > 0)
    .map(([id, count]) => ({ name: id.replaceAll('_', ' '), count }));
  return rows.find(row => singular(row.name) === name)
    ?? rows.find(row => row.name.split(' ').map(singular).at(-1) === name);
}

function item(phrase: string, state: ValidatedObservation, seed: string) {
  const held = carried(phrase, state.inventory);
  if (held) {
    const label = held.count === 1 || held.name.endsWith('s') ? held.name : held.name + 's';
    return 'I have ' + held.count + ' ' + label + ' on me. Say "give me ' + held.count + ' ' + label + '" and it goes to you.';
  }
  const known = phrase.length <= 32 && /^[a-z][a-z' ]*$/u.test(phrase);
  const set = SET.exec(phrase);
  if (set) {
    const tier = /\b(iron|diamond|copper|gold|golden|leather)\b/u.exec(phrase)?.[1] ?? 'iron';
    const piece = set[1] === 'tools' || set[1] === 'kit' ? 'pickaxe' : 'helmet';
    return "I don't have " + (known ? phrase : 'that set') + ' on me. Ask the crew for a piece, like "give me '
      + (/^[aeiou]/u.test(tier) ? 'an ' : 'a ') + tier + ' ' + piece + '".';
  }
  return pick([
    "I'm not carrying " + (known ? 'any ' + phrase : 'that') + '. The crew can fetch things if you name an item and a number.',
    'No ' + (known ? phrase : 'luck') + ' on me right now. Try an item and a number, like "give me 16 torches".',
  ], seed);
}

export interface ChatView { state: ValidatedObservation; profile?: AgentProfile | undefined; turns?: number | undefined }

/** An in-character line for when no local model can answer. Always specific to the message, never a status code. */
export function smallTalk(instruction: string, { state, profile, turns = 0 }: ChatView): string {
  const text = clean(instruction, state.alias);
  const seed = state.alias + ':' + turns + ':' + text;
  const me = '@' + state.alias;
  const about = (pattern: RegExp) => pattern.test(text);
  if (about(/^(?:hi+|hello|hey+|yo+|sup|howdy|hiya|good (?:morning|evening|afternoon))\b/u))
    return pick(['Hey! Good to see you.', 'Hi there! What are we up to?', 'Hey! Need anything?'], seed);
  if (about(/\b(?:thanks|thank you|thx|ty|cheers)\b/u)) return pick(['Anytime!', 'No problem at all.', 'Happy to help.'], seed);
  if (about(/^(?:bye|goodbye|cya|see (?:you|ya)|good ?night|gn|later|gotta go)\b/u))
    return pick(['See you! Stay safe out there.', 'Later! I will keep an eye on things.', 'Night! Sleep well.'], seed);
  if (about(/\b(?:sorry|my bad|oops)\b/u)) return pick(['No worries.', 'All good!'], seed);
  if (about(/\b(?:dumb|stupid|useless|suck|sucks|idiot|trash|bad bot)\b/u))
    return pick(["Ouch, fair. Tell me what you were after and I'll try again.", 'I probably earned that. What did you need?'], seed);
  if (about(/^(?:nice|good job|well done|great|awesome|cool|gg|love it|amazing|sick|lets go|let's go)\b/u))
    return pick(['Thanks! Glad you like it.', 'Right? It is coming together.', 'Appreciate it!'], seed);
  if (about(/\bjoke\b/u)) return pick(["Why don't creepers get invited to parties? They always blow it.",
    'I asked an enderman for directions. He would not look at me.',
    'My pickaxe and I had a falling out. It was a real break up.'], seed);
  if (about(/^(?:where are you|where r u|where you at|where'd you go|come (?:here|to me|over)|follow me)\b/u))
    return 'Say "' + me + ' come here" to call me over, or "' + me + ' follow me" to bring me along.';
  if (about(/\b(?:nether|end portal|the end|stronghold|fortress|blaze|dragon)\b/u))
    return 'I like the ambition. Give it as an order and the crew plans it, like "' + me + ' go to the nether".';
  if (about(/\b(?:hungry|starving|eaten|eat)\b/u) && about(/\byou\b/u))
    return state.food <= 6 ? "Starving, honestly. I'd love some bread." : state.food <= 14 ? 'I could eat, but I am fine for now.'
      : "Nope, I'm well fed.";
  if (about(/\b(?:are you (?:ok|okay|alright|hurt|alive)|you (?:ok|okay|good|alright))\b/u))
    return state.health <= 8 ? "I've taken a beating. I need a minute to recover." : "I'm fine! Thanks for checking.";
  if (about(/\b(?:build|make|need|want)\b.*\b(?:house|home|base|shelter|cabin)\b/u))
    return 'Say "build a house near me" where you want it and the crew gets started.';
  if (about(/^(?:help|what can (?:you|we|i) do|what should (?:we|i) (?:do|ask)|what now|what next|commands?)\b/u))
    return 'Try "give me iron armor", "find diamonds", "build a house near me" or "' + me + ' go to the nether".';
  const thing = wanted(text);
  if (thing) return item(thing, state, seed);
  if (about(/^(?:yes|yeah|yep|yup|ok|okay|sure|k|alright|no|nope|nah|maybe)$/u)) return pick(['Alright!', 'Okay, got it.', 'Fair enough.'], seed);
  const focus = profile?.specialty;
  if (/\?\s*$/u.test(instruction) || about(/^(?:what|why|how|who|when|where|which|is|are|do|does|did|can|could|should|will|would)\b/u))
    return pick(["I'm honestly not sure about that one." + (focus ? ' Ask me about ' + focus + ' instead?' : ''),
      "Good question. I don't know enough to answer it.",
      "Hmm, you've got me there. What made you think of it?"], seed);
  return pick(["I hear you. Anything you'd like a hand with?", 'Go on, I am listening.',
    'Noted! What should we do next?'], seed);
}

/**
 * Keep a usable reply from a small local model instead of discarding it over punctuation or length. Only the text
 * is touched. Anything that opens like a command is refused, and the strict schema still checks the result.
 */
export function tidySpeech(raw: string, alias?: string): string | undefined {
  let text = raw.normalize('NFKC').replace(/[\p{Cc}\p{Zl}\p{Zp}]/gu, ' ').replace(/[\p{Cf}\p{Cs}§]/gu, '').trim();
  text = text.replace(/^\[(?:AI\.)?\w{1,13}\]\s*/u, '').replace(/^(["“])(.*)["”]$/u, '$2').trim();
  if (alias && text.toLowerCase().startsWith(alias.toLowerCase() + ':')) text = text.slice(alias.length + 1).trim();
  if (/^[/\\]/u.test(text)) return undefined;
  text = text.replace(/\band\s*\/\s*or\b/giu, 'or').replace(/(\p{L})\s*\/\s*(?=\p{L})/gu, '$1 or ').replace(/[/\\]/gu, ' ').replace(/\s+/gu, ' ').trim();
  if (text.length > LIMIT) {
    const head = text.slice(0, LIMIT);
    const stop = Math.max(head.lastIndexOf('. '), head.lastIndexOf('! '), head.lastIndexOf('? '));
    const space = head.slice(0, LIMIT - 1).lastIndexOf(' ');
    text = stop >= 40 ? head.slice(0, stop + 1) : head.slice(0, space > 0 ? space : LIMIT - 1).replace(/[\s,;:.-]+$/u, '') + '…';
    // Never leave half of a surrogate pair at the cut.
    text = text.replace(/[\uD800-\uDBFF](?![\uDC00-\uDFFF])/gu, '').trim();
  }
  return text || undefined;
}
