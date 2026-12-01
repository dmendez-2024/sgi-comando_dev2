import {PHOTO_FAILURE_RETRY_MS} from '../../../ui/timing';
import {api,getUser} from '../../../api';

/**
 * Fotos de colaboradores (DHO vía backend). Antes cada avatar pedía su foto al montarse y la liberaba al desmontarse:
 * una página de 100 personas eran 100 llamadas a DHO, y cada scroll o re-montaje las repetía.
 * Ahora: una sola petición por colaborador en la sesión, máximo MAX_CONCURRENT en paralelo, y los fallos se reintentan
 * solo después de PHOTO_FAILURE_RETRY_MS para no saturar DHO. La clave incluye el usuario: el backend decide qué fotos puede ver
 * cada persona y la caché no debe saltarse ese control al cambiar de usuario.
 */
const MAX_CONCURRENT=4;
const loaded=new Map<string,string>();
const failedAt=new Map<string,number>();
const pending=new Map<string,Promise<string|null>>();
const queue:Array<()=>void>=[];
let active=0;

function runNext(){
  while(active<MAX_CONCURRENT&&queue.length){const job=queue.shift()!;active++;job()}
}

const keyOf=(employeeId:string)=>`${getUser()}|${employeeId}`;

export function cachedPhoto(employeeId:string){return loaded.get(keyOf(employeeId))??null}

export function loadPhoto(employeeId:string):Promise<string|null>{
  const key=keyOf(employeeId);
  const ready=loaded.get(key);if(ready)return Promise.resolve(ready);
  const failed=failedAt.get(key);if(failed&&Date.now()-failed<PHOTO_FAILURE_RETRY_MS)return Promise.resolve(null);
  const inFlight=pending.get(key);if(inFlight)return inFlight;
  const promise=new Promise<string|null>(resolve=>{
    queue.push(()=>{
      api.assignmentEmployeePhoto(employeeId)
        .then(blob=>{const url=URL.createObjectURL(blob);loaded.set(key,url);failedAt.delete(key);resolve(url)})
        .catch(()=>{failedAt.set(key,Date.now());resolve(null)})
        .finally(()=>{pending.delete(key);active--;runNext()});
    });
    runNext();
  });
  pending.set(key,promise);
  return promise;
}
