// Drafts of the owner on this device, so that a restart loses nothing. Separate from messages, telemetry and the provider vault.
let opening:Promise<IDBDatabase>|undefined;
function database() {
  opening??=new Promise<IDBDatabase>((resolve,reject)=>{
    const request=indexedDB.open('olympus-studio',1);
    request.onupgradeneeded=()=>{request.result.createObjectStore('work');};
    request.onsuccess=()=>{
      const db=request.result;
      db.onversionchange=()=>{db.close();opening=undefined;};
      resolve(db);
    };
    request.onerror=()=>{opening=undefined;reject(request.error);};
  });
  return opening;
}
export async function readWork(key:string):Promise<unknown> {
  const db=await database();
  return new Promise((resolve,reject)=>{
    const request=db.transaction('work').objectStore('work').get(key);
    request.onsuccess=()=>resolve(request.result);
    request.onerror=()=>reject(request.error);
  });
}
export async function saveWork(key:string,value:unknown) {
  const db=await database();
  return new Promise<void>((resolve,reject)=>{
    const tx=db.transaction('work','readwrite');
    tx.objectStore('work').put(value,key);
    tx.oncomplete=()=>resolve();
    tx.onabort=()=>reject(tx.error);
  });
}
