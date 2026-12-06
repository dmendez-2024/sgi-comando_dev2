import {PHOTO_FAILURE_RETRY_MS} from '../ui/timing';
import { getUser } from '../api';
import { communicationApi } from './communicationApi';

/**
 * Fotos de agentes y supervisores para Comunicación (DHO vía GET /api/communication/employees/{id}/photo).
 * Mismo criterio que pages/assignments/lib/photoCache.ts: una petición por persona en la sesión, máximo
 * MAX_CONCURRENT en paralelo y sin reintentar un fallo antes de PHOTO_FAILURE_RETRY_MS. La clave incluye el usuario porque
 * el backend decide qué fotos puede ver cada uno. La foto exige token: se pide con binaryRequest y se muestra con un
 * objectURL que no se revoca (sirve de caché mientras dure la sesión).
 */
const MAX_CONCURRENT = 4;
const loaded = new Map<string, string>();
const failedAt = new Map<string, number>();
const pending = new Map<string, Promise<string | null>>();
const queue: Array<() => void> = [];
let active = 0;

function runNext() {
  while (active < MAX_CONCURRENT && queue.length) { const job = queue.shift()!; active++; job(); }
}

const keyOf = (employeeId: string) => `${getUser()}|${employeeId}`;

export function cachedCommunicationPhoto(employeeId: string): string | null { return loaded.get(keyOf(employeeId)) ?? null; }

export function loadCommunicationPhoto(employeeId: string, photoUrl: string): Promise<string | null> {
  const key = keyOf(employeeId);
  const ready = loaded.get(key); if (ready) return Promise.resolve(ready);
  const failed = failedAt.get(key); if (failed && Date.now() - failed < PHOTO_FAILURE_RETRY_MS) return Promise.resolve(null);
  const inFlight = pending.get(key); if (inFlight) return inFlight;
  const promise = new Promise<string | null>(resolve => {
    queue.push(() => {
      communicationApi.photo(photoUrl)
        .then(blob => { const url = URL.createObjectURL(blob); loaded.set(key, url); failedAt.delete(key); resolve(url); })
        .catch(() => { failedAt.set(key, Date.now()); resolve(null); })
        .finally(() => { pending.delete(key); active--; runNext(); });
    });
    runNext();
  });
  pending.set(key, promise);
  return promise;
}
