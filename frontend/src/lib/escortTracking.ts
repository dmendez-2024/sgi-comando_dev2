/** Seguimiento de escoltas: tipos del backend y cálculos del recorrido (avance, distancia, señal). */
export type EscortMapConfig = {provider: 'OSM' | 'GOOGLE'; googleKey: string | null; tileUrl: string; attribution: string; pollSeconds: number; staleSeconds: number};
export type EscortStatus = 'RUNNING' | 'SUSPENDED' | 'IDLE';
export type Escort = {employeeId: string; fullName: string; roleCode: string; roleLabel: string; status: EscortStatus; runId: string | null; routeId: string | null;
  routeName: string | null; startedAt: string | null; lastPositionAt: string | null; latitude: number | null; longitude: number | null; routeCount: number};
export type EscortList = {roles: {code: string; label: string; count: number}[]; escorts: Escort[]};
export type EscortPoint = {pointId: string; kind: 'START' | 'WAYPOINT' | 'FINISH'; order: number; name: string; description: string; latitude: number; longitude: number; photoAvailable: boolean};
export type EscortRoute = {routeId: string; name: string; status: 'DRAFT' | 'READY'; revision: number; updatedAt: string; openRunId: string | null; points: EscortPoint[]};
export type EscortRunStatus = 'ACTIVE' | 'SUSPENDED' | 'FINISHED';
export type EscortRun = {runId: string; routeId: string; routeName: string; status: EscortRunStatus; startedAt: string; finishedAt: string | null;
  pausedSeconds: number; completed: boolean | null; observation: string | null};
export type EscortPosition = {capturedAt: string; latitude: number; longitude: number; accuracyMeters: number};
export type EscortPause = {suspendedAt: string; resumedAt: string | null; reason: string | null};
export type EscortRunTrack = {run: EscortRun; suspendedAt: string | null; employeeName: string; points: EscortPoint[]; positions: EscortPosition[]; truncated: boolean;
  pauses?: EscortPause[]};
/** Fila del buscador de recorridos de la compañía. */
export type EscortRunRow = EscortRun & {employeeId: string; employeeName: string; roleLabel: string; clientName: string | null; pointName: string | null;
  waypoints: number; pauses: number; lastPositionAt: string | null};
export type EscortRunPage = {items: EscortRunRow[]; total: number; page: number; size: number};
export type EscortRunStatusFilter = '' | 'ACTIVE' | 'SUSPENDED' | 'FINISHED' | 'INCOMPLETE';

/** Mismo radio de llegada que usa SGI Operador para marcar un hito alcanzado. */
export const ARRIVAL_RADIUS_METERS = 40;

export function distanceMeters(a: {latitude: number; longitude: number}, b: {latitude: number; longitude: number}) {
  const rad = Math.PI / 180, dLat = (b.latitude - a.latitude) * rad, dLng = (b.longitude - a.longitude) * rad;
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.latitude * rad) * Math.cos(b.latitude * rad) * Math.sin(dLng / 2) ** 2;
  return 6_371_000 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
}

export function traveledMeters(positions: EscortPosition[]) {
  let total = 0;
  for (let i = 1; i < positions.length; i++) total += distanceMeters(positions[i - 1], positions[i]);
  return total;
}

/** Hitos alcanzados en orden: un punto cuenta cuando alguna muestra posterior a la anterior llegada pasó a menos de 40 m. */
export function reachedPointIds(points: EscortPoint[], positions: EscortPosition[]) {
  const reached = new Set<string>();
  let from = 0;
  for (const point of points.filter(p => p.kind !== 'START')) {
    const hit = positions.findIndex((p, i) => i >= from && distanceMeters(p, point) <= ARRIVAL_RADIUS_METERS);
    if (hit < 0) break;
    reached.add(point.pointId); from = hit;
  }
  return reached;
}

/** Tiempo en ruta sin pausas, en segundos. */
export function elapsedSeconds(run: EscortRun, suspendedAt: string | null, now: number) {
  const end = run.finishedAt ? Date.parse(run.finishedAt) : suspendedAt ? Date.parse(suspendedAt) : now;
  return Math.max(0, Math.round((end - Date.parse(run.startedAt)) / 1000) - run.pausedSeconds);
}

export function durationText(seconds: number) {
  const h = Math.floor(seconds / 3600), m = Math.floor((seconds % 3600) / 60);
  return h ? `${h} h ${m} min` : `${m} min`;
}

export function agoText(iso: string | null, now: number) {
  if (!iso) return 'sin datos';
  const s = Math.max(0, Math.round((now - Date.parse(iso)) / 1000));
  if (s < 60) return `hace ${s} s`;
  if (s < 3600) return `hace ${Math.floor(s / 60)} min`;
  return `hace ${Math.floor(s / 3600)} h`;
}

export function isStale(iso: string | null, staleSeconds: number, now: number) {
  return !iso || now - Date.parse(iso) > staleSeconds * 1000;
}
