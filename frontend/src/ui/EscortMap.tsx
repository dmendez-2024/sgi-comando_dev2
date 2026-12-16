/**
 * Mapa de calles del Seguimiento de escoltas (CAJ-STD-UI-001 §11, regla 8: el SVG vive en `ui/`).
 * Proveedor según la configuración del backend: teselas OpenStreetMap (por defecto, sin dependencias)
 * o Google Maps JavaScript API cuando SGI: Comando tiene una llave web. Las páginas solo pasan datos.
 */
import {useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent, type WheelEvent} from 'react';
import {Car, Crosshair, Maximize2, Minus, Plus} from 'lucide-react';
import {ESCORT_VEHICLE_ANIMATION_MS} from './timing';
import './EscortMap.css';

export type LatLng = {lat: number; lng: number};
export type MapStop = LatLng & {id: string; label: string; name: string; kind: 'START' | 'WAYPOINT' | 'FINISH'; reached?: boolean; next?: boolean};
export type MapProvider = {provider: 'OSM' | 'GOOGLE'; googleKey?: string | null; tileUrl: string; attribution: string};
export type EscortMapProps = {
  config: MapProvider;
  stops: MapStop[];
  track: LatLng[];
  vehicle?: (LatLng & {stale?: boolean; suspended?: boolean}) | null;
  /** Al cambiar, el mapa vuelve a encuadrar (p. ej. otro escolta, otra ruta). */
  fitKey: string;
  follow?: boolean;
  onFollowChange?: (follow: boolean) => void;
  label: string;
  onStopSelect?: (id: string) => void;
};

const TILE = 256, MIN_ZOOM = 3, MAX_ZOOM = 19, FIT_PAD = 56;
const clampLat = (lat: number) => Math.max(-85.05, Math.min(85.05, lat));
function project({lat, lng}: LatLng, zoom: number) {
  const size = TILE * 2 ** zoom, sin = Math.sin((clampLat(lat) * Math.PI) / 180);
  return {x: ((lng + 180) / 360) * size, y: (0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI)) * size};
}
function unproject(x: number, y: number, zoom: number): LatLng {
  const size = TILE * 2 ** zoom, n = Math.PI - (2 * Math.PI * y) / size;
  return {lat: (180 / Math.PI) * Math.atan(Math.sinh(n)), lng: (x / size) * 360 - 180};
}
function boundsOf(points: LatLng[]) {
  if (!points.length) return null;
  return points.reduce((b, p) => ({minLat: Math.min(b.minLat, p.lat), maxLat: Math.max(b.maxLat, p.lat), minLng: Math.min(b.minLng, p.lng), maxLng: Math.max(b.maxLng, p.lng)}),
    {minLat: points[0].lat, maxLat: points[0].lat, minLng: points[0].lng, maxLng: points[0].lng});
}
/** Encuadre: centro y zoom entero que contienen todos los puntos con margen. */
function fitView(points: LatLng[], width: number, height: number): {center: LatLng; zoom: number} {
  const b = boundsOf(points);
  if (!b) return {center: {lat: -1.83, lng: -78.18}, zoom: 6};
  const center = {lat: (b.minLat + b.maxLat) / 2, lng: (b.minLng + b.maxLng) / 2};
  for (let zoom = 17; zoom > MIN_ZOOM; zoom--) {
    const a = project({lat: b.maxLat, lng: b.minLng}, zoom), c = project({lat: b.minLat, lng: b.maxLng}, zoom);
    if (c.x - a.x <= width - FIT_PAD * 2 && c.y - a.y <= height - FIT_PAD * 2) return {center, zoom};
  }
  return {center, zoom: MIN_ZOOM};
}

/** Posición del vehículo animada entre muestras: se desliza en vez de saltar cada 20 s. */
function useAnimatedPosition(target: LatLng | null | undefined) {
  const [shown, setShown] = useState<LatLng | null>(target ?? null);
  const from = useRef<LatLng | null>(target ?? null);
  useEffect(() => {
    if (!target) { from.current = null; setShown(null); return; }
    const start = from.current;
    if (!start || (start.lat === target.lat && start.lng === target.lng)) { from.current = target; setShown(target); return; }
    let frame = 0; const began = performance.now();
    const step = (now: number) => {
      const t = Math.min(1, (now - began) / ESCORT_VEHICLE_ANIMATION_MS), e = t * (2 - t);
      const p = {lat: start.lat + (target.lat - start.lat) * e, lng: start.lng + (target.lng - start.lng) * e};
      from.current = p; setShown(p);
      if (t < 1) frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [target?.lat, target?.lng]);
  return shown;
}

export default function EscortMap(props: EscortMapProps) {
  return props.config.provider === 'GOOGLE' && props.config.googleKey ? <GoogleEscortMap {...props}/> : <TileEscortMap {...props}/>;
}

function MapControls({onZoomIn, onZoomOut, onFit, onFollow, follow, hasVehicle}: {onZoomIn: () => void; onZoomOut: () => void; onFit: () => void; onFollow: () => void; follow?: boolean; hasVehicle: boolean}) {
  return <div className="cj-escort-map__controls">
    <button type="button" className="cj-escort-map__control" onClick={onZoomIn} aria-label="Acercar" title="Acercar"><Plus size={16} aria-hidden="true"/></button>
    <button type="button" className="cj-escort-map__control" onClick={onZoomOut} aria-label="Alejar" title="Alejar"><Minus size={16} aria-hidden="true"/></button>
    <button type="button" className="cj-escort-map__control" onClick={onFit} aria-label="Ver toda la ruta" title="Ver toda la ruta"><Maximize2 size={16} aria-hidden="true"/></button>
    {hasVehicle && <button type="button" className={`cj-escort-map__control${follow ? ' cj-escort-map__control--on' : ''}`} onClick={onFollow}
      aria-pressed={!!follow} aria-label="Seguir al vehículo" title="Seguir al vehículo"><Crosshair size={16} aria-hidden="true"/></button>}
  </div>;
}

/* ── OpenStreetMap (teselas) ── */
function TileEscortMap({config, stops, track, vehicle, fitKey, follow, onFollowChange, label, onStopSelect}: EscortMapProps) {
  const box = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState({width: 0, height: 0});
  const [view, setView] = useState<{center: LatLng; zoom: number}>({center: {lat: -1.83, lng: -78.18}, zoom: 6});
  const drag = useRef<{x: number; y: number; center: {x: number; y: number}} | null>(null);
  const shownVehicle = useAnimatedPosition(vehicle);
  const all = useMemo(() => [...stops, ...track, ...(vehicle ? [vehicle] : [])], [stops, track, vehicle]);

  useLayoutEffect(() => {
    const el = box.current; if (!el) return;
    const observer = new ResizeObserver(([entry]) => setSize({width: entry.contentRect.width, height: entry.contentRect.height}));
    observer.observe(el); return () => observer.disconnect();
  }, []);
  const fit = useCallback(() => { if (size.width) setView(fitView(all, size.width, size.height)); }, [all, size.width, size.height]);
  useEffect(() => { fit(); }, [fitKey, size.width > 0]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { if (follow && shownVehicle) setView(v => ({...v, center: shownVehicle})); }, [follow, shownVehicle]);

  const zoomBy = (delta: number, anchor?: {x: number; y: number}) => setView(v => {
    const zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, v.zoom + delta));
    if (zoom === v.zoom || !anchor) return {...v, zoom};
    const c = project(v.center, v.zoom), p = {x: c.x + anchor.x - size.width / 2, y: c.y + anchor.y - size.height / 2};
    const at = unproject(p.x, p.y, v.zoom), q = project(at, zoom);
    return {zoom, center: unproject(q.x - (anchor.x - size.width / 2), q.y - (anchor.y - size.height / 2), zoom)};
  });
  const onWheel = (event: WheelEvent<HTMLDivElement>) => {
    const r = box.current?.getBoundingClientRect(); if (!r) return;
    zoomBy(event.deltaY < 0 ? 1 : -1, {x: event.clientX - r.left, y: event.clientY - r.top});
  };
  const onPointerDown = (event: ReactPointerEvent<HTMLDivElement>) => {
    if ((event.target as HTMLElement).closest('button')) return;
    event.currentTarget.setPointerCapture(event.pointerId);
    drag.current = {x: event.clientX, y: event.clientY, center: project(view.center, view.zoom)};
  };
  const onPointerMove = (event: ReactPointerEvent<HTMLDivElement>) => {
    const d = drag.current; if (!d) return;
    if (follow) onFollowChange?.(false);
    setView(v => ({...v, center: unproject(d.center.x - (event.clientX - d.x), d.center.y - (event.clientY - d.y), v.zoom)}));
  };
  const onPointerUp = () => { drag.current = null; };

  const origin = project(view.center, view.zoom);
  const toScreen = (p: LatLng) => { const q = project(p, view.zoom); return {x: q.x - origin.x + size.width / 2, y: q.y - origin.y + size.height / 2}; };
  const tiles: {key: string; src: string; left: number; top: number}[] = [];
  if (size.width) {
    const count = 2 ** view.zoom, x0 = Math.floor((origin.x - size.width / 2) / TILE), x1 = Math.floor((origin.x + size.width / 2) / TILE);
    const y0 = Math.max(0, Math.floor((origin.y - size.height / 2) / TILE)), y1 = Math.min(count - 1, Math.floor((origin.y + size.height / 2) / TILE));
    for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) {
      const wrapped = ((x % count) + count) % count;
      tiles.push({key: `${view.zoom}/${x}/${y}`, left: x * TILE - origin.x + size.width / 2, top: y * TILE - origin.y + size.height / 2,
        src: config.tileUrl.replace('{z}', String(view.zoom)).replace('{x}', String(wrapped)).replace('{y}', String(y))});
    }
  }
  const path = (points: LatLng[]) => points.map(p => { const s = toScreen(p); return `${Math.round(s.x)},${Math.round(s.y)}`; }).join(' ');
  const car = shownVehicle ? toScreen(shownVehicle) : null;

  return <div ref={box} className="cj-escort-map" role="region" aria-label={label} onWheel={onWheel}
    onPointerDown={onPointerDown} onPointerMove={onPointerMove} onPointerUp={onPointerUp} onPointerCancel={onPointerUp}>
    <div className="cj-escort-map__tiles" aria-hidden="true">
      {tiles.map(t => <img key={t.key} className="cj-escort-map__tile" src={t.src} alt="" draggable={false} style={{left: t.left, top: t.top}}/>)}
    </div>
    <svg className="cj-escort-map__overlay" width={size.width} height={size.height} aria-hidden="true">
      {stops.length > 1 && <polyline className="cj-escort-map__planned" points={path(stops)}/>}
      {track.length > 1 && <polyline className="cj-escort-map__track" points={path(track)}/>}
    </svg>
    {stops.map(s => { const p = toScreen(s); return <button key={s.id} type="button" title={s.name} aria-label={`${s.label}: ${s.name}`}
      className={`cj-escort-map__stop cj-escort-map__stop--${s.kind.toLowerCase()}${s.reached ? ' cj-escort-map__stop--reached' : ''}${s.next ? ' cj-escort-map__stop--next' : ''}`}
      style={{left: p.x, top: p.y}} onClick={() => onStopSelect?.(s.id)}>{s.label}</button>; })}
    {car && <span className={`cj-escort-map__vehicle${vehicle?.stale ? ' cj-escort-map__vehicle--stale' : ''}${vehicle?.suspended ? ' cj-escort-map__vehicle--suspended' : ''}`}
      style={{left: car.x, top: car.y}} role="img" aria-label="Vehículo del escolta"><Car size={16} aria-hidden="true"/></span>}
    <MapControls hasVehicle={!!vehicle} follow={follow} onZoomIn={() => zoomBy(1)} onZoomOut={() => zoomBy(-1)} onFit={() => { onFollowChange?.(false); fit(); }}
      onFollow={() => onFollowChange?.(!follow)}/>
    <span className="cj-escort-map__attribution">{config.attribution}</span>
  </div>;
}

/* ── Google Maps JavaScript API (solo con llave web configurada en el backend) ── */
type GoogleMaps = any; // eslint-disable-line @typescript-eslint/no-explicit-any
let googleLoader: Promise<GoogleMaps> | null = null;
function loadGoogle(key: string): Promise<GoogleMaps> {
  const w = window as unknown as {google?: {maps?: GoogleMaps}};
  if (w.google?.maps) return Promise.resolve(w.google.maps);
  googleLoader ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = `https://maps.googleapis.com/maps/api/js?key=${encodeURIComponent(key)}&v=weekly`;
    script.async = true;
    script.onload = () => w.google?.maps ? resolve(w.google.maps) : reject(new Error('Google Maps no disponible'));
    script.onerror = () => { googleLoader = null; reject(new Error('No se pudo cargar Google Maps')); };
    document.head.appendChild(script);
  });
  return googleLoader;
}
const token = (el: Element, name: string) => getComputedStyle(el).getPropertyValue(name).trim();

function GoogleEscortMap(props: EscortMapProps) {
  const {config, stops, track, vehicle, fitKey, follow, onFollowChange, label} = props;
  const box = useRef<HTMLDivElement>(null);
  const state = useRef<{maps?: GoogleMaps; map?: GoogleMaps; planned?: GoogleMaps; line?: GoogleMaps; car?: GoogleMaps; stops: GoogleMaps[]}>({stops: []});
  const [failed, setFailed] = useState(false);
  const shownVehicle = useAnimatedPosition(vehicle);

  useEffect(() => {
    let live = true;
    loadGoogle(config.googleKey ?? '').then(maps => {
      if (!live || !box.current) return;
      const map = new maps.Map(box.current, {center: {lat: -1.83, lng: -78.18}, zoom: 6, disableDefaultUI: true, clickableIcons: false, gestureHandling: 'greedy'});
      map.addListener('dragstart', () => onFollowChange?.(false));
      const el = box.current;
      state.current = {maps, map, stops: [],
        planned: new maps.Polyline({map, strokeOpacity: 0, icons: [{icon: {path: 'M 0,-1 0,1', strokeOpacity: 1, scale: 3, strokeColor: token(el, '--cj-info-solid')}, offset: '0', repeat: '14px'}]}),
        line: new maps.Polyline({map, strokeColor: token(el, '--cj-primary'), strokeWeight: 5}),
        car: new maps.Marker({map, visible: false, zIndex: 10})};
    }).catch(() => { if (live) setFailed(true); });
    return () => { live = false; };
  }, [config.googleKey]); // eslint-disable-line react-hooks/exhaustive-deps

  const fit = useCallback(() => {
    const {maps, map} = state.current; if (!maps || !map) return;
    const points = [...stops, ...track, ...(vehicle ? [vehicle] : [])];
    if (!points.length) return;
    const bounds = new maps.LatLngBounds(); points.forEach(p => bounds.extend(p)); map.fitBounds(bounds, FIT_PAD);
  }, [stops, track, vehicle]);

  useEffect(() => {
    const s = state.current, el = box.current; if (!s.maps || !el) return;
    s.planned.setPath(stops); s.line.setPath(track);
    s.stops.forEach(m => m.setMap(null));
    s.stops = stops.map(stop => new s.maps.Marker({map: s.map, position: stop, title: stop.name, label: {text: stop.label, color: token(el, '--cj-text-on-primary'), fontSize: '11px'},
      icon: {path: s.maps.SymbolPath.CIRCLE, scale: 11, fillOpacity: 1, strokeWeight: 2, strokeColor: token(el, '--cj-surface'),
        fillColor: token(el, stop.kind === 'START' ? '--cj-success-solid' : stop.kind === 'FINISH' ? '--cj-danger-solid' : stop.reached ? '--cj-primary' : '--cj-neutral-solid')}}));
  });
  useEffect(() => { fit(); }, [fitKey, !!state.current.map]); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    const s = state.current, el = box.current; if (!s.car || !el) return;
    if (!shownVehicle) { s.car.setVisible(false); return; }
    s.car.setOptions({visible: true, position: shownVehicle, icon: {path: s.maps.SymbolPath.FORWARD_CLOSED_ARROW, scale: 6, fillOpacity: 1, strokeWeight: 2,
      strokeColor: token(el, '--cj-surface'), fillColor: token(el, vehicle?.stale ? '--cj-neutral-solid' : vehicle?.suspended ? '--cj-warning-solid' : '--cj-primary')}});
    if (follow) s.map.panTo(shownVehicle);
  }, [shownVehicle, follow, vehicle?.stale, vehicle?.suspended]);

  if (failed) return <TileEscortMap {...props} config={{...config, provider: 'OSM'}}/>;
  return <div className="cj-escort-map" role="region" aria-label={label}>
    <div ref={box} className="cj-escort-map__google"/>
    <MapControls hasVehicle={!!vehicle} follow={follow} onFit={() => { onFollowChange?.(false); fit(); }} onFollow={() => onFollowChange?.(!follow)}
      onZoomIn={() => state.current.map?.setZoom(state.current.map.getZoom() + 1)} onZoomOut={() => state.current.map?.setZoom(state.current.map.getZoom() - 1)}/>
  </div>;
}
