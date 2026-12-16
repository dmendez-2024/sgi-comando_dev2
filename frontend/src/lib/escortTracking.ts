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

/**
 * Mismas reglas de precisión que SGI Operador (EscortGps): radio de llegada de 25 m que se reduce al 45 % de la
 * distancia al punto vecino (mínimo 10 m), lecturas de ±20 m o mejor para llegar y de ±25 m o mejor para el trazado.
 */
export const ARRIVAL_RADIUS_METERS = 25;
const MIN_ARRIVAL_RADIUS_METERS = 10;
const ARRIVAL_ACCURACY_METERS = 20;
const TRACK_ACCURACY_METERS = 25;
/** Por debajo de esto el desplazamiento es ruido del GPS y no suma distancia. */
const MIN_SEGMENT_METERS = 5;
/** Tramos más largos (señal perdida o salto) no se suman a la distancia. */
const MAX_SEGMENT_METERS = 200;

export function distanceMeters(a: {latitude: number; longitude: number}, b: {latitude: number; longitude: number}) {
  const rad = Math.PI / 180, dLat = (b.latitude - a.latitude) * rad, dLng = (b.longitude - a.longitude) * rad;
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.latitude * rad) * Math.cos(b.latitude * rad) * Math.sin(dLng / 2) ** 2;
  return 6_371_000 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
}

/** Posiciones útiles para dibujar y medir: descarta las imprecisas (recorridos anteriores enviaban lecturas sin filtrar). */
export function trackPositions(positions: EscortPosition[]) {
  return positions.filter(p => !(p.accuracyMeters > TRACK_ACCURACY_METERS));
}

/** Distancia recorrida: los pasos cortos se acumulan desde la última posición sumada hasta superar el ruido del GPS. */
export function traveledMeters(positions: EscortPosition[]) {
  let total = 0;
  let anchor: EscortPosition | undefined;
  for (const p of positions) {
    if (!anchor) { anchor = p; continue; }
    const segment = distanceMeters(anchor, p);
    if (segment < MIN_SEGMENT_METERS) continue;
    if (segment <= MAX_SEGMENT_METERS) total += segment;
    anchor = p;
  }
  return total;
}

/** Radio de llegada del punto: 25 m, o menos si un vecino está cerca, para que los radios no se crucen. */
export function arrivalRadius(points: EscortPoint[], index: number) {
  const point = points[index];
  const near = [points[index - 1], points[index + 1]].filter(Boolean).map(p => distanceMeters(point, p));
  if (!near.length) return ARRIVAL_RADIUS_METERS;
  return Math.min(ARRIVAL_RADIUS_METERS, Math.max(MIN_ARRIVAL_RADIUS_METERS, Math.min(...near) * 0.45));
}

/** Hitos alcanzados en orden: un punto cuenta cuando una muestra precisa posterior a la anterior llegada entró en su radio. */
export function reachedPointIds(points: EscortPoint[], positions: EscortPosition[]) {
  const reached = new Set<string>();
  const ordered = [...points].sort((a, b) => a.order - b.order);
  let from = 0;
  for (let index = 1; index < ordered.length; index++) {
    const point = ordered[index], radius = arrivalRadius(ordered, index);
    const hit = positions.findIndex((p, i) => i >= from && !(p.accuracyMeters > ARRIVAL_ACCURACY_METERS) && distanceMeters(p, point) <= radius);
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
