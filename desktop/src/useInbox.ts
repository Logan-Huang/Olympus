import { useEffect, useRef, useState } from 'react';
import { Body, bodyLimit, pending, restoreThread, updateThread, type Note, type Purpose } from './inboxData';
import { readHistory, saveHistory } from './messageStore';
import { readInbox, sendAction } from './runtime';

function nonce() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6]! & 15) | 64;
  bytes[8] = (bytes[8]! & 63) | 128;
  const hex = Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

export function useInbox(world: string | undefined, session: number | null | undefined, enabled: boolean, offline:boolean) {
  const key = world && session != null ? session + '/' + world : offline ? 'offline' : '';
  const [warning,warn]=useState('');
  const storageError='Local message storage is unavailable. New messages may only last this session.';
  const [thread, change] = useState<{ key: string; notes: Note[] }>({ key:'', notes: [] });
  const sending = useRef(false);
  const notes = thread.key === key && (world || offline) ? thread.notes : [];
  const started = notes.find(pending)?.sentAt;
  useEffect(() => {
    if(!key) return;
    let closed=false;
    warn('');
    void readHistory(world).then(rows=>{
      if(!closed) change({key,notes:restoreThread(rows,session,Date.now())});
    }).catch(()=>{
      if(!closed) { warn(storageError);change({key,notes:[]}); }
    });
    return ()=>{closed=true;};
  }, [key,world,session]);
  useEffect(() => {
    if (!world || started == null) return;
    let closed = false;
    let timer: number;
    async function poll() {
      const inbox = await readInbox(world!).catch(() => null);
      if (closed) return;
      const now = Date.now();
      const updated=updateThread(notes,inbox,world!,now);
      const changed=updated.filter((note,i)=>note!==notes[i] && !pending(note));
      if(changed.length) {
        const byId=new Map(changed.map(note=>[note.nonce,note]));
        change(current=>current.key===key ? {key, notes:current.notes.map(n=>byId.get(n.nonce)??n)}:current);
        void saveHistory(world!,changed).catch(()=>warn(storageError));
      }
      timer = window.setTimeout(() => void poll(), now - started! < 5_000 ? 240 : 600);
    }
    timer = window.setTimeout(() => void poll(), 150);
    return () => { closed = true; clearTimeout(timer); };
  }, [world, key, started, notes]);

  async function post(slot:string, alias: string, purpose: Purpose, input: string) {
    if (thread.key!==key || !enabled || !world || !session) throw new Error('Wait for a fresh controller connection.');
    if (sending.current || notes.some(n => n.alias === alias && pending(n))) throw new Error('Wait for a reply before sending again.');
    const parsed = Body.safeParse(input);
    if (!parsed.success || parsed.data.length > bodyLimit(purpose))
      throw new Error('Use a plain message of up to ' + bodyLimit(purpose).toLocaleString('en') + ' characters. Slash commands and formatting codes are disabled.');
    const note: Note = { slot, alias, text: parsed.data, nonce: nonce(), purpose, sentAt: Date.now() };
    sending.current = true;
    try {
      await sendAction({ type: 'inbox', agent: alias, text: note.text, world, nonce: note.nonce, purpose });
      void saveHistory(world,[note]).catch(()=>warn(storageError));
      change(current => {
        if (current.key !== key) return current;
        const rows = [...current.notes, note];
        return { key, notes: rows };
      });
      return note.nonce;
    } finally {
      sending.current = false;
    }
  }
  return { notes, post, warning, ready:thread.key===key };
}
