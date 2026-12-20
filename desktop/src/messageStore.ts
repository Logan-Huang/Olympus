import type {Note} from './inboxData';

// Separate from server telemetry, exports and the provider vault. Updating a nonce never replays a request.
let opening:Promise<IDBDatabase>|undefined;
function database() {
  opening ??= new Promise<IDBDatabase>((resolve,reject)=>{
    const request=indexedDB.open('olympus-private-messages',1);
    request.onupgradeneeded=()=>{
      const store=request.result.createObjectStore('messages',{keyPath:['world','nonce']});
      store.createIndex('byWorld','world');
      request.result.createObjectStore('settings');
    };
    request.onsuccess=()=>{
      const db=request.result;
      db.onversionchange=()=>{db.close();opening=undefined;};
      resolve(db);
    };
    request.onerror=()=>{opening=undefined;reject(request.error);};
  });
  return opening;
}
export async function readHistory(world:string | undefined):Promise<unknown[]> {
  const db=await database();
  return new Promise((resolve,reject)=>{
    const tx=db.transaction(['messages','settings']);
    const settings=tx.objectStore('settings').get('last');
    const notes:unknown[]=[];
    settings.onsuccess=()=>{
      const selected=world??settings.result;
      if(typeof selected!=='string')return;
      const cursor=tx.objectStore('messages').index('byWorld').openCursor(IDBKeyRange.only(selected));
      cursor.onsuccess=()=>{
        const row=cursor.result;
        if(row) {
          const {world:owner,...note}=row.value;
          if(owner===selected) notes.push(note);
          row.continue();
        }
      };
    };
    tx.oncomplete=()=>resolve(notes);
    tx.onabort=()=>reject(tx.error);
  });
}
export async function saveHistory(world:string,notes:Note[]) {
  const db=await database();
  return new Promise<void>((resolve,reject)=>{
    const tx=db.transaction(['messages','settings'],'readwrite');
    tx.objectStore('settings').put(world,'last');
    for(const note of notes) tx.objectStore('messages').put({...note,world});
    tx.oncomplete=()=>resolve();
    tx.onabort=()=>reject(tx.error);
  });
}
