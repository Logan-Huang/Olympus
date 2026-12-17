import { useEffect, useRef, useState } from 'react';
import { Body, pending, updateThread, type Note, type Purpose } from './inboxData';
import { readInbox, sendAction } from './runtime';

function nonce() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6]! & 15) | 64;
  bytes[8] = (bytes[8]! & 63) | 128;
  const hex = Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

export function useInbox(world: string | undefined, session: number | null | undefined, enabled: boolean) {
  const key = session == null || !world ? '' : session + '/' + world;
  const [thread, change] = useState<{ key: string; notes: Note[] }>({ key, notes: [] });
  const sending = useRef(false);
  const notes = thread.key === key && world ? thread.notes : [];
  const started = notes.find(pending)?.sentAt;
  useEffect(() => {
    if (!key && session != null && thread.key.startsWith(session + '/')) return;
    if (thread.key !== key) change({ key, notes: [] });
  }, [key, thread.key, session]);
  useEffect(() => {
    if (!world || started == null) return;
    let closed = false;
    let timer: number;
    async function poll() {
      const inbox = await readInbox(world!).catch(() => null);
      if (closed) return;
      const now = Date.now();
      change(current => current.key === key ?
        { key, notes: updateThread(current.notes, inbox, world!, now) } : current);
      timer = window.setTimeout(() => void poll(), now - started! < 5_000 ? 240 : 600);
    }
    timer = window.setTimeout(() => void poll(), 150);
    return () => { closed = true; clearTimeout(timer); };
  }, [world, key, started]);

  async function post(alias: string, purpose: Purpose, input: string) {
    if (!enabled || !world || !session) throw new Error('Wait for a fresh controller connection.');
    if (sending.current || notes.some(n => n.alias === alias && pending(n))) throw new Error('Wait for a reply before sending again.');
    const parsed = Body.safeParse(input);
    if (!parsed.success) throw new Error('Use a plain message of up to 512 characters. Slash commands and formatting codes are disabled.');
    const note: Note = { alias, text: parsed.data, nonce: nonce(), purpose, sentAt: Date.now() };
    sending.current = true;
    try {
      await sendAction({ type: 'inbox', agent: alias, text: note.text, world, nonce: note.nonce, purpose });
      change(current => {
        if (current.key !== key) return current;
        const rows = [...current.notes, note];
        if (rows.length > 40) rows.splice(rows.findIndex(n => !pending(n)), 1);
        return { key, notes: rows };
      });
    } finally {
      sending.current = false;
    }
  }
  return { notes, post };
}
