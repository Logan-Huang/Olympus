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

export const Body = z.string().trim().min(1).max(512).refine(text =>
  !/[§\p{Cc}\p{Cf}\p{Cs}\u2028\u2029]/u.test(text) && !text.normalize('NFKC').trimStart().startsWith('/'));
const reply = z.object({
  nonce: z.uuid(), alias: z.string().regex(/^[a-zA-Z0-9_]{1,13}$/), purpose: z.enum(['design', 'talk']),
  status: z.enum(['pending', 'succeeded', 'failed', 'cancelled']), elapsedMs: z.int().min(0).max(120_000),
  text: z.string().max(4608).refine(text => !/[\p{Cc}\p{Cf}\p{Cs}]/u.test(text)),
  timestamp: z.int().nonnegative(), source: z.enum(['ollama', 'chatgpt', 'api', 'server', 'deterministic', 'fallback']),
}).refine(r=>r.text.length<=320||r.purpose==='design'&&r.status==='succeeded'&&r.source==='chatgpt'
  &&r.text.startsWith('Astra {'));
export type Reply = z.infer<typeof reply>;
const savedNote = z.strictObject({
  slot:z.string().regex(/^[a-zA-Z0-9_]{1,13}$/), alias:reply.shape.alias, nonce:z.uuid(), purpose:reply.shape.purpose,
  sentAt:z.int().nonnegative(), text:Body, reply:reply.optional(), unconfirmed:z.boolean().optional(),
}).refine(n=>!n.reply || (n.reply.nonce===n.nonce && n.reply.alias===n.alias && n.reply.purpose===n.purpose
  && n.reply.timestamp>=n.sentAt));

export function restoreThread(rows:unknown[], session:number|null|undefined, now:number):Note[] {
  const found=new Map<string,Note>();
  for (const raw of rows) {
    const parsed=savedNote.safeParse(raw);
    if (!parsed.success || parsed.data.sentAt>now+1000) continue;
    const note:Note={...parsed.data, ...(parsed.data.reply ? {reply:parsed.data.reply} : {})};
    if (pending(note) && (!session || note.sentAt<session || now-note.sentAt>50000)) note.unconfirmed=true;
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
    if (now - note.sentAt > 50_000) return { ...note, unconfirmed: true };
    return answer ? { ...note, reply: answer } : note;
  });
}
