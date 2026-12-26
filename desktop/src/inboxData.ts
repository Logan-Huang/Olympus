import { z } from 'zod';

export type Purpose = 'design' | 'talk';
export interface Note {
  slot?: string;
  alias: string;
  nonce: string;
  purpose: Purpose;
  text: string;
  sentAt: number;
  reply?: Reply;
  unconfirmed?: boolean;
}

/** A design request also carries the map and the offers of a whole site. Talk stays short. */
export const bodyLimit = (purpose: Purpose) => purpose === 'design' ? 8000 : 512;
/** A design may be drawn, checked and repaired twice before the answer is final. */
export const designMinutes = 15;
export const patience = (purpose: Purpose) => purpose === 'design' ? designMinutes * 60_000 + 10_000 : 50_000;
export const Body = z.string().trim().min(1).max(8000).refine(text =>
  !/[§\p{Cc}\p{Cf}\p{Cs}\u2028\u2029]/u.test(text) && !text.normalize('NFKC').trimStart().startsWith('/'));
const reply = z.object({
  nonce: z.uuid(), alias: z.string().regex(/^[a-zA-Z0-9_]{1,13}$/), purpose: z.enum(['design', 'talk']),
  status: z.enum(['pending', 'succeeded', 'failed', 'cancelled']), elapsedMs: z.int().min(0).max(patience('design')),
  text: z.string().max(48_064).refine(text => !/[\p{Cc}\p{Cf}\p{Cs}]/u.test(text)),
  timestamp: z.int().nonnegative(), source: z.enum(['ollama', 'chatgpt', 'api', 'server', 'deterministic', 'fallback']),
}).refine(r=>r.purpose==='design'||r.elapsedMs<=120_000).refine(r=>r.text.length<=320||r.purpose==='design'&&r.status==='succeeded'&&r.source==='chatgpt'
  &&(r.text.startsWith('Astra {') || r.text.length<=30_006&&/^Schem H4sI[A-Za-z0-9+/]+={0,2}$/.test(r.text)));
export type Reply = z.infer<typeof reply>;
const savedNote = z.strictObject({
  slot:z.string().regex(/^[a-zA-Z0-9_]{1,13}$/), alias:reply.shape.alias, nonce:z.uuid(), purpose:reply.shape.purpose,
  sentAt:z.int().nonnegative(), text:Body, reply:reply.optional(), unconfirmed:z.boolean().optional(),
}).refine(n=>n.text.length<=bodyLimit(n.purpose)).refine(n=>!n.reply || (n.reply.nonce===n.nonce && n.reply.alias===n.alias && n.reply.purpose===n.purpose
  && n.reply.timestamp>=n.sentAt));

export function restoreThread(rows:unknown[], session:number|null|undefined, now:number):Note[] {
  const found=new Map<string,Note>();
  for (const raw of rows) {
    const parsed=savedNote.safeParse(raw);
    if (!parsed.success || parsed.data.sentAt>now+1000) continue;
    const note:Note={...parsed.data, ...(parsed.data.reply ? {reply:parsed.data.reply} : {})};
    if (pending(note) && (!session || note.sentAt<session || now-note.sentAt>patience(note.purpose))) note.unconfirmed=true;
    found.set(note.nonce,note);
  }
  return [...found.values()].sort((a,b)=>a.sentAt-b.sentAt);
}

const page = z.object({
  version: z.literal(1), worldId: z.uuid(), timestamp: z.int().nonnegative(), replies: z.array(reply).max(40),
});

export const pending = (note: Note) => !note.unconfirmed && (!note.reply || note.reply.status === 'pending');

export function updateThread(notes: Note[], value: unknown, world: string, now: number): Note[] {
  const parsed = page.safeParse(value);
  const body = parsed.success && parsed.data.worldId === world ? parsed.data : null;
  return notes.map(note => {
    if (!pending(note)) return note;
    const answer = body?.replies.find(r => r.nonce === note.nonce && r.alias === note.alias && r.purpose === note.purpose
      && r.timestamp >= note.sentAt && r.timestamp <= now + 1000);
    if (answer && answer.status !== 'pending') return { ...note, reply: answer };
    if (now - note.sentAt > patience(note.purpose)) return { ...note, unconfirmed: true };
    return answer ? { ...note, reply: answer } : note;
  });
}

const measured=/^(?:Map|Local samples|Safe|Stock|Obtainable|Discovered|Allowed) |^(?:Drawing|Plan)$/;
/** What a person reads in a conversation. The measured site and the strokes of a drawing are for the machine. */
// Keep the wire request intact for matching and history. Its map and stock
// are survey data, and a successful receipt contains a compact file receipt.
export function studioExchange(note: Note) {
  if (note.purpose !== 'design') return;
  const match = /^Studio draft Custom (\d{1,3})x(\d{1,3}) · (.+) · Drawing$/u.exec(note.text);
  if (!match) return;
  const brief = match[3]!.replace(/ · Map [0-9a-zWLT? ]+ · Local samples .+$/u, '');
  const drawn = note.reply?.status === 'succeeded' && note.reply.source === 'chatgpt'
    && (note.reply.text.startsWith('Astra {')||note.reply.text.startsWith('Schem '));
  return { brief, size: match[1]+' × '+match[2], drawn };
}

export function noteText(text:string) {
  if(text.startsWith('Schem ')) return 'Astra returned a schematic for Studio.';
  const head=/^Studio (draft Custom|master plan) (\d+)x(\d+) · /.exec(text);
  if (head) {
    const words=text.slice(head[0].length).split(' · ').filter(part=>!measured.test(part))
      .map(part=>part.startsWith('Section {')?'Section '+(/"section":\{"id":"([a-z0-9_]+)"/.exec(part)?.[1]?.replaceAll('_',' ')??''):part);
    return [(head[1]==='master plan'?'Master plan ':'Design ')+head[2]+' × '+head[3],...words].join(' · ');
  }
  if (!text.startsWith('Astra {')) return text;
  try {
    const {type,name,width,depth,strokes,sections}=JSON.parse(text.slice(6)) as Record<string,unknown>;
    if (type==='masterplan'&&Array.isArray(sections)) return 'Planned '+String(name)+' with '+sections.length+' sections.';
    if (type==='drawing'&&Array.isArray(strokes)) return 'Drew '+String(width)+' × '+String(depth)+' blocks in '+strokes.length+' strokes.';
  } catch { /* An older or cut answer is shown as it came. */ }
  return text;
}
