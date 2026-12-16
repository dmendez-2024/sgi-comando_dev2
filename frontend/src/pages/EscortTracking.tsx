import {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {Camera, Check, CircleAlert, Clock, Flag, History, MapPinned, Navigation, Radio, Route as RouteIcon} from 'lucide-react';
import {api} from '../api';
import SearchableSelect from '../ui/SearchableSelect';
import {Tabs} from '../ui/Tabs';
import {StatusBadge} from '../ui/StatusBadge';
import {Button} from '../ui/Button';
import SidePanel from '../ui/SidePanel';
import EscortMap, {type LatLng, type MapStop} from '../ui/EscortMap';
import {ESCORT_CLOCK_TICK_MS, ESCORT_TRACKING_POLL_MS} from '../ui/timing';
import {formatDateTime, formatNumber, formatOneDecimal} from '../lib/format';
import {errorMessage as describeError} from '../lib/errors';
import {agoText, durationText, elapsedSeconds, isStale, reachedPointIds, traveledMeters,
  type Escort, type EscortList, type EscortMapConfig, type EscortPoint, type EscortRoute, type EscortRun, type EscortRunTrack} from '../lib/escortTracking';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import './EscortTracking.css';

type Tab = 'live' | 'routes' | 'history';
/** Última compañía consultada en la pestaña (no va en la URL). */
const COMPANY_KEY = 'sgi-escort-tracking-company';
const STATUS_TEXT: Record<Escort['status'], string> = {RUNNING: 'En ruta', SUSPENDED: 'Suspendida', IDLE: 'Sin recorrido'};
const FALLBACK_CONFIG: EscortMapConfig = {provider: 'OSM', googleKey: null, tileUrl: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
  attribution: '© colaboradores de OpenStreetMap', pollSeconds: ESCORT_TRACKING_POLL_MS / 1000, staleSeconds: 60};

/** Paradas del mapa: I inicio, 1..n hitos, F fin. Con `reached` (recorrido) marca alcanzados y el siguiente. */
function stopsOf(points: EscortPoint[], reached?: Set<string>): MapStop[] {
  let waypoint = 0, nextMarked = !reached;
  return points.map(p => {
    const label = p.kind === 'START' ? 'I' : p.kind === 'FINISH' ? 'F' : String(++waypoint);
    const isReached = !!reached && (p.kind === 'START' || reached.has(p.pointId));
    const next = !isReached && !nextMarked;
    if (next) nextMarked = true;
    return {id: p.pointId, lat: p.latitude, lng: p.longitude, label, name: p.name, kind: p.kind, reached: isReached, next};
  });
}

const hitos = (count: number) => `${formatNumber(count)} hito${count === 1 ? '' : 's'}`;

function runBadge(run: EscortRun) {
  if (run.status === 'ACTIVE') return <StatusBadge label="En curso" tone="success"/>;
  if (run.status === 'SUSPENDED') return <StatusBadge label="Suspendida" tone="warning"/>;
  return run.completed === false ? <StatusBadge label="Finalizada incompleta" tone="danger"/> : <StatusBadge label="Finalizada" tone="info"/>;
}

export default function EscortTracking() {
  const [config, setConfig] = useState<EscortMapConfig>(FALLBACK_CONFIG);
  const [companies, setCompanies] = useState<{id: string; name: string}[] | null>(null);
  const [companyId, setCompanyIdState] = useState(() => sessionStorage.getItem(COMPANY_KEY) ?? '');
  const setCompanyId = (id: string) => { setCompanyIdState(id); if (id) sessionStorage.setItem(COMPANY_KEY, id); else sessionStorage.removeItem(COMPANY_KEY); };
  const [list, setList] = useState<EscortList | null>(null);
  const [role, setRole] = useState('');
  const [employeeId, setEmployeeId] = useState('');
  const [tab, setTab] = useState<Tab>('live');
  const [routes, setRoutes] = useState<EscortRoute[] | null>(null);
  const [runs, setRuns] = useState<EscortRun[] | null>(null);
  const [track, setTrack] = useState<EscortRunTrack | null>(null);
  const [routeId, setRouteId] = useState('');
  const [historyRunId, setHistoryRunId] = useState('');
  const [historyTrack, setHistoryTrack] = useState<EscortRunTrack | null>(null);
  const [follow, setFollow] = useState(true);
  const [now, setNow] = useState(() => Date.now());
  const [error, setError] = useState('');
  const [photo, setPhoto] = useState<{title: string; url: string} | null>(null);
  const trackRef = useRef<EscortRunTrack | null>(null);
  trackRef.current = track;

  useEffect(() => {
    api.escortTrackingConfig().then(setConfig).catch(() => setConfig(FALLBACK_CONFIG));
    api.escortTrackingCompanies().then(items => {
      setCompanies(items);
      const saved = sessionStorage.getItem(COMPANY_KEY);
      if (items.length === 1) setCompanyId(items[0].id); else if (saved && !items.some(c => c.id === saved)) setCompanyId('');
    })
      .catch(e => { setCompanies([]); setError(describeError(e, {fallback: 'No se pudieron cargar las compañías.'})); });
  }, []);
  useEffect(() => { const timer = window.setInterval(() => setNow(Date.now()), ESCORT_CLOCK_TICK_MS); return () => window.clearInterval(timer); }, []);

  const loadEscorts = useCallback(async (company: string) => {
    if (!company) return;
    try { setList(await api.escortTrackingEscorts(company)); setError(''); }
    catch (e) { setError(describeError(e, {fallback: 'No se pudo consultar a los escoltas.'})); }
  }, []);
  useEffect(() => { setList(null); setRole(''); setEmployeeId(''); void loadEscorts(companyId); }, [companyId, loadEscorts]);

  const visible = useMemo(() => (list?.escorts ?? []).filter(e => !role || e.roleCode === role), [list, role]);
  const escort = list?.escorts.find(e => e.employeeId === employeeId) ?? null;
  useEffect(() => { if (list && !visible.some(e => e.employeeId === employeeId)) setEmployeeId(visible[0]?.employeeId ?? ''); }, [list, visible, employeeId]);

  // Al cambiar de escolta: rutas, historial y la pestaña que tenga contenido.
  useEffect(() => {
    setRoutes(null); setRuns(null); setTrack(null); setRouteId(''); setHistoryRunId(''); setHistoryTrack(null); setFollow(true);
    if (!employeeId) return;
    const current = list?.escorts.find(e => e.employeeId === employeeId);
    setTab(current?.runId ? 'live' : 'routes');
    api.escortTrackingRoutes(employeeId).then(items => { setRoutes(items); setRouteId(items[0]?.routeId ?? ''); }).catch(() => setRoutes([]));
    api.escortTrackingRuns(employeeId).then(items => { setRuns(items); setHistoryRunId(items[0]?.runId ?? ''); }).catch(() => setRuns([]));
  }, [employeeId]); // eslint-disable-line react-hooks/exhaustive-deps

  const runId = escort?.runId ?? '';
  const loadTrack = useCallback(async (id: string, incremental: boolean) => {
    const previous = trackRef.current;
    const after = incremental && previous?.run.runId === id ? previous.positions.at(-1)?.capturedAt : undefined;
    const next = await api.escortTrackingRun(id, after);
    setTrack(after && previous ? {...next, positions: [...previous.positions, ...next.positions]} : next);
  }, []);
  useEffect(() => { setTrack(null); if (runId) loadTrack(runId, false).catch(e => setError(describeError(e, {fallback: 'No se pudo consultar el recorrido.'}))); }, [runId, loadTrack]);

  // Mapa en vivo: el celular envía cada 20 s; se consulta con la frecuencia del backend solo con la pestaña visible.
  useEffect(() => {
    if (!companyId) return;
    const timer = window.setInterval(() => {
      if (document.visibilityState !== 'visible') return;
      void loadEscorts(companyId);
      const id = trackRef.current?.run.runId;
      if (id && trackRef.current?.run.status !== 'FINISHED') loadTrack(id, true).catch(() => undefined);
    }, Math.max(5, config.pollSeconds) * 1000);
    return () => window.clearInterval(timer);
  }, [companyId, config.pollSeconds, loadEscorts, loadTrack]);

  useEffect(() => {
    setHistoryTrack(null);
    if (tab === 'history' && historyRunId) api.escortTrackingRun(historyRunId).then(setHistoryTrack).catch(() => setHistoryTrack(null));
  }, [tab, historyRunId]);

  useEffect(() => () => { if (photo) URL.revokeObjectURL(photo.url); }, [photo]);
  const openPhoto = async (route: EscortRoute, point: EscortPoint) => {
    try { const blob = await api.escortTrackingPhoto(route.routeId, point.pointId); setPhoto({title: point.name, url: URL.createObjectURL(blob)}); }
    catch (e) { setError(describeError(e, {fallback: 'No se pudo abrir la foto.'})); }
  };

  const summary = useMemo(() => {
    const escorts = list?.escorts ?? [];
    return {running: escorts.filter(e => e.status === 'RUNNING').length, suspended: escorts.filter(e => e.status === 'SUSPENDED').length};
  }, [list]);

  const live = track && track.run.runId === runId ? track : null;
  const reached = useMemo(() => live ? reachedPointIds(live.points, live.positions) : new Set<string>(), [live]);
  const lastPosition = live?.positions.at(-1) ?? null;
  const stale = isStale(lastPosition?.capturedAt ?? null, config.staleSeconds, now);
  const selectedRoute = routes?.find(r => r.routeId === routeId) ?? null;
  const selectedRun = runs?.find(r => r.runId === historyRunId) ?? null;

  const map = (() => {
    if (tab === 'live' && live) {
      const vehicle = lastPosition ? {lat: lastPosition.latitude, lng: lastPosition.longitude, stale, suspended: live.run.status === 'SUSPENDED'} : null;
      return {stops: stopsOf(live.points, reached), track: live.positions.map(p => ({lat: p.latitude, lng: p.longitude})), vehicle, fitKey: `live:${live.run.runId}`};
    }
    if (tab === 'routes' && selectedRoute) return {stops: stopsOf(selectedRoute.points), track: [] as LatLng[], vehicle: null, fitKey: `route:${selectedRoute.routeId}`};
    if (tab === 'history' && historyTrack) {
      const done = reachedPointIds(historyTrack.points, historyTrack.positions);
      return {stops: stopsOf(historyTrack.points, done), track: historyTrack.positions.map(p => ({lat: p.latitude, lng: p.longitude})), vehicle: null, fitKey: `run:${historyTrack.run.runId}`};
    }
    return {stops: [] as MapStop[], track: [] as LatLng[], vehicle: null, fitKey: `empty:${employeeId}`};
  })();

  const roleOptions = [{value: '', label: `Todos los escoltas (${formatNumber(list?.escorts.length ?? 0)})`},
    ...(list?.roles ?? []).map(r => ({value: r.code, label: `${r.label} (${formatNumber(r.count)})`}))];
  const escortOptions = visible.map(e => ({value: e.employeeId, label: `${e.fullName} · ${STATUS_TEXT[e.status]}`}));

  return <div className="nov-page cj-pilot cj-escort">
    <div className="nov-topbar cj-escort__top">
      <div><h1 id="cj-page-title" tabIndex={-1}>Seguimiento de escoltas</h1><p>Recorridos de Mi Ruta registrados desde SGI: Operador · Solo lectura</p></div>
      {list && <div className="cj-escort__summary" aria-label="Resumen de la compañía">
        <StatusBadge label={`${formatNumber(summary.running)} en ruta`} tone="success"/>
        {summary.suspended > 0 && <StatusBadge label={`${formatNumber(summary.suspended)} suspendida${summary.suspended === 1 ? '' : 's'}`} tone="warning"/>}
      </div>}
    </div>

    <section className="cj-escort__filters" aria-label="Selección del escolta">
      <div className="cj-escort__filter"><span className="cj-escort__label">Compañía</span>
        <SearchableSelect ariaLabel="Compañía" value={companyId} onChange={setCompanyId} searchPlaceholder="Buscar compañía…"
          placeholder={companies === null ? 'Cargando…' : companies.length ? 'Seleccione la compañía' : 'Sin compañías en su alcance'}
          options={(companies ?? []).map(c => ({value: c.id, label: c.name}))} disabled={!companies?.length}/></div>
      <div className="cj-escort__filter"><span className="cj-escort__label">Rol</span>
        <SearchableSelect ariaLabel="Rol" showSearch={false} value={role} onChange={setRole} options={roleOptions} disabled={!list}/></div>
      <div className="cj-escort__filter cj-escort__filter--wide"><span className="cj-escort__label">Escolta</span>
        <SearchableSelect ariaLabel="Escolta" value={employeeId} onChange={setEmployeeId} searchPlaceholder="Buscar escolta…" options={escortOptions}
          placeholder={!companyId ? 'Seleccione primero la compañía' : !list ? 'Cargando…' : visible.length ? 'Seleccione el escolta' : 'Sin escoltas con este rol'}
          disabled={!visible.length}/></div>
    </section>

    {error && <p className="cj-escort__error" role="alert"><CircleAlert size={16} aria-hidden="true"/>{error}</p>}

    {!escort ? <section className="cj-escort__card cj-escort__placeholder">
      <MapPinned size={28} aria-hidden="true"/>
      <p>{!companyId ? 'Seleccione la compañía y el escolta para ver su recorrido.' : list && !list.escorts.length ? 'La compañía no tiene Escoltas Líder activos.' : 'Seleccione el escolta.'}</p>
    </section> : <section className="cj-escort__card">
      <div className="cj-escort__head">
        <Tabs<Tab> label="Vista del escolta" value={tab} onChange={setTab} items={[
          {value: 'live', label: 'En vivo', icon: <Radio size={14} aria-hidden="true"/>},
          {value: 'routes', label: 'Rutas creadas', count: routes?.length, icon: <RouteIcon size={14} aria-hidden="true"/>},
          {value: 'history', label: 'Historial', count: runs?.length, icon: <History size={14} aria-hidden="true"/>}]}/>
        <span className="cj-escort__who"><span className="cj-escort__avatar" aria-hidden="true">{escort.fullName.split(' ').slice(0, 2).map(w => w[0]).join('')}</span>
          <span><strong>{escort.fullName}</strong> · {escort.roleLabel}</span></span>
      </div>

      <div className="cj-escort__body">
        <aside className="cj-escort__side">
          {tab === 'live' && (!escort.runId ? <div className="cj-escort__empty">
            <p><strong>Sin recorrido en curso</strong></p>
            <p>{escort.routeCount ? `Tiene ${formatNumber(escort.routeCount)} ruta${escort.routeCount === 1 ? '' : 's'} creada${escort.routeCount === 1 ? '' : 's'}.` : 'Aún no ha creado rutas en Mi Ruta.'}</p>
            {escort.routeCount > 0 && <Button size="sm" onClick={() => setTab('routes')}>Ver rutas creadas</Button>}
          </div> : !live ? <p className="cj-escort__muted">Consultando el recorrido…</p> : <LiveSummary track={live} reached={reached} stale={stale} now={now}/>)}

          {tab === 'routes' && (routes === null ? <p className="cj-escort__muted">Consultando rutas…</p> : !routes.length ? <div className="cj-escort__empty"><p>Aún no ha creado rutas en Mi Ruta.</p></div> :
            <ul className="cj-escort__list">{routes.map(r => <li key={r.routeId}>
              <button type="button" className={`cj-escort__item${r.routeId === routeId ? ' cj-escort__item--on' : ''}`} aria-pressed={r.routeId === routeId} onClick={() => setRouteId(r.routeId)}>
                <span className="cj-escort__item-title">{r.name}</span>
                <span className="cj-escort__item-meta">{r.openRunId ? <StatusBadge label="En curso" tone="success"/> : r.status === 'READY' ? <StatusBadge label="Lista" tone="info"/> : <StatusBadge label="Borrador" tone="neutral"/>}
                  <span>{hitos(r.points.filter(p => p.kind === 'WAYPOINT').length)} · {formatDateTime(r.updatedAt)}</span></span>
              </button>
              {r.routeId === routeId && <ol className="cj-escort__stops">{stopsOf(r.points).map((s, i) => <li key={s.id} className="cj-escort__stop">
                <span className={`cj-escort__dot cj-escort__dot--${s.kind.toLowerCase()}`}>{s.label}</span>
                <span className="cj-escort__stop-name">{s.name}{r.points[i].description && <small>{r.points[i].description}</small>}</span>
                {r.points[i].photoAvailable && <button type="button" className="cj-escort__icon-btn" aria-label={`Ver foto de ${s.name}`} title="Ver foto" onClick={() => openPhoto(r, r.points[i])}><Camera size={16} aria-hidden="true"/></button>}
              </li>)}</ol>}
            </li>)}</ul>)}

          {tab === 'history' && (runs === null ? <p className="cj-escort__muted">Consultando historial…</p> : !runs.length ? <div className="cj-escort__empty"><p>Aún no tiene recorridos.</p></div> :
            <ul className="cj-escort__list">{runs.map(r => <li key={r.runId}>
              <button type="button" className={`cj-escort__item${r.runId === historyRunId ? ' cj-escort__item--on' : ''}`} aria-pressed={r.runId === historyRunId} onClick={() => setHistoryRunId(r.runId)}>
                <span className="cj-escort__item-title">{r.routeName}</span>
                <span className="cj-escort__item-meta">{runBadge(r)}<span>{formatDateTime(r.startedAt)} · {durationText(elapsedSeconds(r, null, now))}</span></span>
              </button>
              {r.runId === historyRunId && r.observation && <p className="cj-escort__observation"><strong>Observación:</strong> {r.observation}</p>}
            </li>)}</ul>)}
          {tab === 'history' && selectedRun && historyTrack?.truncated && <p className="cj-escort__muted">El trazado se muestra parcialmente por su extensión.</p>}
        </aside>

        <div className="cj-escort__map">
          <EscortMap config={config} stops={map.stops} track={map.track} vehicle={map.vehicle} fitKey={map.fitKey} label="Mapa del recorrido del escolta"
            follow={tab === 'live' && follow} onFollowChange={setFollow}/>
          {tab === 'live' && live && lastPosition && <div className="cj-escort__signal" role="status">
            <span className={`cj-escort__pulse${stale ? ' cj-escort__pulse--off' : ''}`} aria-hidden="true"/>
            {stale ? `Sin señal GPS ${agoText(lastPosition.capturedAt, now)}` : `GPS ${agoText(lastPosition.capturedAt, now)} · ±${formatNumber(Math.round(lastPosition.accuracyMeters))} m`}
          </div>}
          {!map.stops.length && !map.track.length && <div className="cj-escort__map-empty">{tab === 'live' ? 'Sin recorrido en curso' : 'Seleccione un elemento de la lista'}</div>}
        </div>
      </div>
    </section>}

    {photo && <SidePanel id="cj-escort-photo" title={photo.title} mode="modal" onClose={() => setPhoto(null)}>
      <img className="cj-escort__photo" src={photo.url} alt={`Foto del punto ${photo.title}`}/>
    </SidePanel>}
  </div>;
}

function LiveSummary({track, reached, stale, now}: {track: EscortRunTrack; reached: Set<string>; stale: boolean; now: number}) {
  const targets = track.points.filter(p => p.kind !== 'START');
  const done = targets.filter(p => reached.has(p.pointId)).length;
  const pct = targets.length ? Math.round((done / targets.length) * 100) : 0;
  const suspended = track.run.status === 'SUSPENDED';
  const stops = stopsOf(track.points, reached);
  return <div className="cj-escort__live">
    <div className="cj-escort__live-head">
      <strong className="cj-escort__route-name">{track.run.routeName}</strong>
      {track.run.status === 'FINISHED' ? runBadge(track.run) : suspended ? <StatusBadge label="Suspendida" tone="warning"/> : stale ? <StatusBadge label="Sin señal" tone="danger"/> : <StatusBadge label="En ruta" tone="success"/>}
    </div>
    <dl className="cj-escort__metrics">
      <div><dt><Flag size={14} aria-hidden="true"/>Avance</dt><dd>{formatNumber(done)} de {formatNumber(targets.length)}</dd></div>
      <div><dt><Clock size={14} aria-hidden="true"/>En ruta</dt><dd>{durationText(elapsedSeconds(track.run, track.suspendedAt, now))}</dd></div>
      <div><dt><Navigation size={14} aria-hidden="true"/>Recorrido</dt><dd>{formatOneDecimal(traveledMeters(track.positions) / 1000)} km</dd></div>
    </dl>
    <div className="cj-escort__progress" role="progressbar" aria-label="Avance de hitos" aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct}>
      <span className="cj-escort__progress-bar" style={{width: `${pct}%`}}/>
    </div>
    {suspended && track.suspendedAt && <p className="cj-escort__note">Suspendida desde {formatDateTime(track.suspendedAt)}. El GPS está en pausa.</p>}
    <ol className="cj-escort__stops">{stops.map(s => <li key={s.id} className={`cj-escort__stop${s.next ? ' cj-escort__stop--next' : ''}`}>
      <span className={`cj-escort__dot cj-escort__dot--${s.kind.toLowerCase()}${s.reached ? ' cj-escort__dot--reached' : ''}`}>{s.reached && s.kind === 'WAYPOINT' ? <Check size={12} aria-hidden="true"/> : s.label}</span>
      <span className="cj-escort__stop-name">{s.name}</span>
      {s.next && <span className="cj-escort__tag">Siguiente</span>}
    </li>)}</ol>
    <p className="cj-escort__muted">Inició {formatDateTime(track.run.startedAt)}</p>
  </div>;
}
