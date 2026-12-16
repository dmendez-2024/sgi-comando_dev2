import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {Camera, Check, ChevronRight, Clock3, FilterX, Flag, History, MapPinned, Navigation, Pause, PauseCircle, Route as RouteIcon,
  Search, ShieldCheck, UserRound} from 'lucide-react';
import {api} from '../api';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import {DateInput} from '../ui/DateInput';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import {Tabs} from '../ui/Tabs';
import {StatusBadge} from '../ui/StatusBadge';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';
import EscortMap, {type MapStop} from '../ui/EscortMap';
import {ESCORT_CLOCK_TICK_MS, ESCORT_TRACKING_POLL_MS} from '../ui/timing';
import {formatDateTime, formatNumber, formatOneDecimal, formatTime, formatWeekdayDate} from '../lib/format';
import {errorMessage as describeError} from '../lib/errors';
import {countryToday} from '../utils/countryDate';
import {agoText, durationText, elapsedSeconds, isStale, reachedPointIds, trackPositions, traveledMeters,
  type EscortList, type EscortMapConfig, type EscortPoint, type EscortRoute, type EscortRun, type EscortRunPage, type EscortRunRow,
  type EscortRunStatusFilter, type EscortRunTrack} from '../lib/escortTracking';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './EscortTracking.css';

type View = 'runs' | 'routes';
type Filters = {companyId: string; dateFrom: string; dateTo: string; employeeId: string; role: string; status: EscortRunStatusFilter};
/** Última compañía consultada en la pestaña (no va en la URL). */
const COMPANY_KEY = 'sgi-escort-tracking-company';
/** Igual que el backend: la búsqueda cubre como máximo 31 días. */
const MAX_DAYS = 31;
const FALLBACK_CONFIG: EscortMapConfig = {provider: 'OSM', googleKey: null, tileUrl: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
  attribution: '© colaboradores de OpenStreetMap', pollSeconds: ESCORT_TRACKING_POLL_MS / 1000, staleSeconds: 60};
const STATUS_OPTIONS: {value: EscortRunStatusFilter; label: string}[] = [
  {value: '', label: 'Todos'}, {value: 'ACTIVE', label: 'En curso'}, {value: 'SUSPENDED', label: 'Suspendida'},
  {value: 'FINISHED', label: 'Finalizada'}, {value: 'INCOMPLETE', label: 'Finalizada incompleta'}];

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
const isOpen = (run: EscortRun) => run.status === 'ACTIVE' || run.status === 'SUSPENDED';
const dayText = (day: string) => formatWeekdayDate(`${day}T12:00:00`);

function runBadge(run: EscortRun) {
  if (run.status === 'ACTIVE') return <StatusBadge label="En curso" tone="success"/>;
  if (run.status === 'SUSPENDED') return <StatusBadge label="Suspendida" tone="warning"/>;
  return run.completed === false ? <StatusBadge label="Incompleta" tone="danger"/> : <StatusBadge label="Finalizada" tone="info"/>;
}

/** Días entre dos fechas civiles, contando ambos extremos. */
function daySpan(from: string, to: string) {
  return Math.round((Date.parse(`${to}T12:00:00Z`) - Date.parse(`${from}T12:00:00Z`)) / 86_400_000) + 1;
}

export default function EscortTracking() {
  const today = countryToday();
  const empty = (companyId: string): Filters => ({companyId, dateFrom: today, dateTo: today, employeeId: '', role: '', status: ''});
  const [config, setConfig] = useState<EscortMapConfig>(FALLBACK_CONFIG);
  const [companies, setCompanies] = useState<{id: string; name: string}[] | null>(null);
  const [filters, setFilters] = useState<Filters>(() => empty(sessionStorage.getItem(COMPANY_KEY) ?? ''));
  const [applied, setApplied] = useState<Filters | null>(null);
  const [dateReset, setDateReset] = useState(0);
  const [invalidDates, setInvalidDates] = useState({from: false, to: false});
  const [showDateError, setShowDateError] = useState(false);
  const [list, setList] = useState<EscortList | null>(null);
  const [view, setView] = useState<View>('runs');
  const [runPage, setRunPage] = useState<EscortRunPage | null>(null);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(PAGE_SIZE);
  const [loadingRuns, setLoadingRuns] = useState(false);
  const [runsError, setRunsError] = useState('');
  const [routes, setRoutes] = useState<EscortRoute[] | null>(null);
  const [routesError, setRoutesError] = useState('');
  const [viewedRun, setViewedRun] = useState<EscortRunRow | null>(null);
  const [viewedRouteId, setViewedRouteId] = useState('');
  const [track, setTrack] = useState<EscortRunTrack | null>(null);
  const [trackError, setTrackError] = useState('');
  const [follow, setFollow] = useState(true);
  const [now, setNow] = useState(() => Date.now());
  const [photo, setPhoto] = useState<{title: string; url: string} | null>(null);
  const [notice, setNotice] = useState('');
  const trackRef = useRef<EscortRunTrack | null>(null);
  trackRef.current = track;
  const set = <K extends keyof Filters>(key: K, value: Filters[K]) => setFilters(previous => ({...previous, [key]: value}));

  useEffect(() => {
    api.escortTrackingConfig().then(setConfig).catch(() => setConfig(FALLBACK_CONFIG));
    api.escortTrackingCompanies().then(items => {
      setCompanies(items);
      const saved = sessionStorage.getItem(COMPANY_KEY);
      const company = items.length === 1 ? items[0].id : saved && items.some(c => c.id === saved) ? saved : '';
      setFilters(previous => ({...previous, companyId: company}));
      if (company) setApplied(empty(company));
    }).catch(e => { setCompanies([]); setNotice(describeError(e, {fallback: 'No se pudieron cargar las compañías.'})); });
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { const timer = window.setInterval(() => setNow(Date.now()), ESCORT_CLOCK_TICK_MS); return () => window.clearInterval(timer); }, []);

  // Escoltas de la compañía elegida en el filtro: opciones de Rol/Escolta y cifras de quién está en ruta.
  const loadEscorts = useCallback(async (company: string) => {
    if (!company) { setList(null); return; }
    try { setList(await api.escortTrackingEscorts(company)); }
    catch (e) { setNotice(describeError(e, {fallback: 'No se pudo consultar a los escoltas.'})); }
  }, []);
  useEffect(() => { setList(null); void loadEscorts(filters.companyId); }, [filters.companyId, loadEscorts]);

  const dateError = invalidDates.from || invalidDates.to ? 'Ingrese fechas válidas.'
    : !filters.dateFrom || !filters.dateTo ? 'Debe elegir siempre una fecha desde y una fecha hasta.'
    : filters.dateTo < filters.dateFrom ? 'La fecha hasta no puede ser menor que la fecha desde.'
    : daySpan(filters.dateFrom, filters.dateTo) > MAX_DAYS ? `El período consultado no puede ser mayor a ${MAX_DAYS} días.` : '';
  const search = () => {
    setShowDateError(true);
    if (dateError || !filters.companyId) return;
    sessionStorage.setItem(COMPANY_KEY, filters.companyId);
    setApplied({...filters}); setPage(0);
  };
  const clear = () => {
    setFilters(empty(filters.companyId)); setInvalidDates({from: false, to: false}); setShowDateError(false); setDateReset(v => v + 1);
    if (filters.companyId) { setApplied(empty(filters.companyId)); setPage(0); }
  };
  const includesToday = !!applied && applied.dateFrom <= today && applied.dateTo >= today;

  // Una consulta por página. Mientras llega la nueva se conserva la anterior y se cancela la que quedó vieja,
  // para que paginar no parpadee ni mezcle resultados.
  const searchController = useRef<AbortController | null>(null);
  const searchRuns = useCallback(async (silent: boolean) => {
    if (!applied) { setRunPage(null); return; }
    searchController.current?.abort();
    const controller = new AbortController();
    searchController.current = controller;
    if (!silent) { setLoadingRuns(true); setRunsError(''); }
    try {
      const result = await api.escortTrackingSearchRuns({...applied, page, size}, controller.signal);
      if (controller.signal.aborted) return;
      if (!result.items.length && result.total && page > 0) { setPage(Math.max(0, Math.ceil(result.total / size) - 1)); return; }
      setRunPage(result);
    } catch (e) {
      if (controller.signal.aborted || silent) return;
      setRunsError(describeError(e, {fallback: 'No se pudieron consultar los recorridos.'}));
    } finally { if (searchController.current === controller) setLoadingRuns(false); }
  }, [applied, page, size]);
  useEffect(() => { void searchRuns(false); return () => searchController.current?.abort(); }, [searchRuns]);

  // Rutas creadas: solo con un escolta aplicado en el filtro.
  const routesEmployee = applied?.employeeId ?? '';
  useEffect(() => {
    setRoutes(null); setRoutesError('');
    if (!routesEmployee) { setView('runs'); return; }
    api.escortTrackingRoutes(routesEmployee).then(setRoutes).catch(e => { setRoutes([]); setRoutesError(describeError(e, {fallback: 'No se pudieron consultar las rutas.'})); });
  }, [routesEmployee]);

  const loadTrack = useCallback(async (id: string, incremental: boolean) => {
    const previous = trackRef.current;
    const after = incremental && previous?.run.runId === id ? previous.positions.at(-1)?.capturedAt : undefined;
    const next = await api.escortTrackingRun(id, after);
    setTrack(after && previous ? {...next, positions: [...previous.positions, ...next.positions]} : next);
  }, []);
  const viewedRunId = viewedRun?.runId ?? '';
  useEffect(() => {
    setTrack(null); setTrackError(''); setFollow(true);
    if (viewedRunId) loadTrack(viewedRunId, false).catch(e => setTrackError(describeError(e, {fallback: 'No se pudo consultar el recorrido.'})));
  }, [viewedRunId, loadTrack]);

  // En vivo: el celular envía cada 20 s; solo se refresca con la pestaña visible y si el período llega a hoy.
  useEffect(() => {
    if (!applied || !includesToday) return;
    const timer = window.setInterval(() => {
      if (document.visibilityState !== 'visible') return;
      void loadEscorts(applied.companyId); void searchRuns(true);
      const current = trackRef.current;
      if (current && isOpen(current.run)) loadTrack(current.run.runId, true).catch(() => undefined);
    }, Math.max(5, config.pollSeconds) * 1000);
    return () => window.clearInterval(timer);
  }, [applied, includesToday, config.pollSeconds, loadEscorts, searchRuns, loadTrack]);

  useEffect(() => () => { if (photo) URL.revokeObjectURL(photo.url); }, [photo]);
  const openPhoto = async (route: string, point: EscortPoint) => {
    try { const blob = await api.escortTrackingPhoto(route, point.pointId); setPhoto({title: point.name, url: URL.createObjectURL(blob)}); }
    catch (e) { setNotice(describeError(e, {fallback: 'No se pudo abrir la foto.'})); }
  };

  const metrics = useMemo(() => {
    const escorts = list?.escorts ?? [];
    return {escorts: escorts.length, running: escorts.filter(e => e.status === 'RUNNING').length, suspended: escorts.filter(e => e.status === 'SUSPENDED').length};
  }, [list]);
  const visibleEscorts = (list?.escorts ?? []).filter(e => !filters.role || e.roleCode === filters.role);
  const roleOptions = [{value: '', label: 'Todos'}, ...(list?.roles ?? []).map(r => ({value: r.code, label: `${r.label} (${formatNumber(r.count)})`}))];
  const escortOptions = [{value: '', label: 'Todos'}, ...visibleEscorts.map(e => ({value: e.employeeId, label: e.fullName}))];
  const periodText = !applied ? '' : applied.dateFrom === applied.dateTo
    ? (applied.dateFrom === today ? 'Hoy' : dayText(applied.dateFrom)) : `${dayText(applied.dateFrom)} – ${dayText(applied.dateTo)}`;

  const runColumns: DataTableColumn<EscortRunRow>[] = [
    {id: 'escort', header: 'Escolta', rowHeader: true, cell: r => <><strong>{r.employeeName}</strong><small>{r.roleLabel}</small></>},
    {id: 'route', header: 'Ruta', cell: r => <><strong>{r.routeName}</strong><small>{hitos(r.waypoints)}</small></>},
    {id: 'client', header: 'Cliente / Punto', cell: r => r.pointName ? <><strong>{r.clientName ?? '—'}</strong><small>{r.pointName}</small></> : '—'},
    {id: 'date', header: 'Inicio', cell: r => <><strong>{formatWeekdayDate(r.startedAt)}</strong><small>{formatTime(r.startedAt)}{r.finishedAt ? ` – ${formatTime(r.finishedAt)}` : ''}</small></>},
    {id: 'time', header: 'En ruta', cell: r => <><strong>{durationText(elapsedSeconds(r, null, now))}</strong>
      <small>{r.pauses ? `${formatNumber(r.pauses)} pausa${r.pauses === 1 ? '' : 's'}` : 'Sin pausas'}</small></>},
    {id: 'status', header: 'Estado', cell: r => runBadge(r)},
    {id: 'detail', header: 'Detalle', cell: r => <button type="button" className="cj-escort__view" aria-label={`Ver recorrido de ${r.employeeName}`}
      aria-haspopup="dialog" aria-expanded={viewedRunId === r.runId} aria-controls={viewedRunId === r.runId ? 'cj-escort-run' : undefined}
      onClick={() => setViewedRun(r)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>},
  ];
  const routeColumns: DataTableColumn<EscortRoute>[] = [
    {id: 'name', header: 'Ruta', rowHeader: true, cell: r => <strong>{r.name}</strong>},
    {id: 'points', header: 'Hitos', cell: r => hitos(r.points.filter(p => p.kind === 'WAYPOINT').length)},
    {id: 'updated', header: 'Actualizada', cell: r => formatDateTime(r.updatedAt)},
    {id: 'status', header: 'Estado', cell: r => r.openRunId ? <StatusBadge label="En curso" tone="success"/> : r.status === 'READY' ? <StatusBadge label="Lista" tone="info"/> : <StatusBadge label="Borrador" tone="neutral"/>},
    {id: 'detail', header: 'Detalle', cell: r => <button type="button" className="cj-escort__view" aria-label={`Ver ruta ${r.name}`} aria-haspopup="dialog"
      aria-expanded={viewedRouteId === r.routeId} onClick={() => setViewedRouteId(r.routeId)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>},
  ];
  const viewedRoute = routes?.find(r => r.routeId === viewedRouteId) ?? null;
  const total = runPage?.total ?? 0;

  return <div className="nov-page cj-pilot cj-escort" data-detail-open={viewedRun || viewedRoute ? '' : undefined}>
    <div className="nov-topbar">
      <div>
        <h1 id="cj-page-title" tabIndex={-1}>Seguimiento de escoltas</h1>
        <p>Recorridos de Mi Ruta registrados desde SGI: Operador</p>
      </div>
      <div className="nov-scope"><ShieldCheck size={16} aria-hidden="true"/><span>Alcance operativo del usuario · Solo lectura</span></div>
    </div>

    <KpiGrid label="Indicadores de escoltas">
      <KpiCard icon={Navigation} label="En ruta" value={formatNumber(metrics.running)} detail="ahora" tone="success"/>
      <KpiCard icon={PauseCircle} label="Suspendidas" value={formatNumber(metrics.suspended)} detail="ahora" tone="warning"/>
      <KpiCard icon={History} label="Recorridos" value={formatNumber(total)} detail={periodText || 'Sin consulta'} tone="info"/>
      <KpiCard icon={UserRound} label="Escoltas" value={formatNumber(metrics.escorts)} detail="Escolta Líder y JT" tone="neutral"/>
    </KpiGrid>

    <section className="nov-main-card nov-tabs-end cj-escort__card">
      <div className="cj-escort__card-head"><MapPinned size={20} aria-hidden="true"/><h3>Recorridos de escoltas</h3></div>

      <Tabs<View> label="Vista" value={view} onChange={setView} items={[
        {value: 'runs', label: 'Recorridos', count: runPage?.total, icon: <History size={14} aria-hidden="true"/>},
        ...(routesEmployee ? [{value: 'routes' as View, label: 'Rutas creadas', count: routes?.length, icon: <RouteIcon size={14} aria-hidden="true"/>}] : [])]}>
        <FilterAccordion id="cj-escort-filters">
          <div className="cj-pilot__filters">
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.companyId} searchPlaceholder="Buscar compañía…"
              onChange={value => setFilters(previous => ({...previous, companyId: value, role: '', employeeId: ''}))}
              placeholder={companies === null ? 'Cargando…' : companies.length ? 'Seleccione' : 'Sin compañías'}
              options={(companies ?? []).map(c => ({value: c.id, label: c.name}))} disabled={!companies?.length}/></Field>
            <Field label="Rol"><SearchableSelect ariaLabel="Rol" showSearch={false} value={filters.role} disabled={!list}
              onChange={value => setFilters(previous => ({...previous, role: value, employeeId: ''}))} options={roleOptions}/></Field>
            <Field label="Escolta"><SearchableSelect ariaLabel="Escolta" value={filters.employeeId} searchPlaceholder="Buscar escolta…" disabled={!list}
              onChange={value => set('employeeId', value)} options={escortOptions}/></Field>
            <Field label="Estado"><SearchableSelect ariaLabel="Estado" showSearch={false} value={filters.status}
              onChange={value => set('status', value as EscortRunStatusFilter)} options={STATUS_OPTIONS}/></Field>
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha desde" value={filters.dateFrom || null}
              dateError={showDateError && invalidDates.from ? 'Ingrese una fecha válida.' : undefined}
              onValueChange={value => set('dateFrom', value ?? '')} onDateValidityChange={valid => setInvalidDates(v => ({...v, from: !valid}))}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha hasta" value={filters.dateTo || null}
              dateError={showDateError && invalidDates.to ? 'Ingrese una fecha válida.' : undefined}
              onValueChange={value => set('dateTo', value ?? '')} onDateValidityChange={valid => setInvalidDates(v => ({...v, to: !valid}))}/>
          </div>
          {showDateError && dateError && <div className="form-error" role="alert">{dateError}</div>}
          {notice && <div className="form-error" role="status">{notice}</div>}
          <div className="nov-actions">
            <button className="primary" type="button" onClick={search} disabled={!filters.companyId}><Search size={16} aria-hidden="true"/>Buscar</button>
            <button type="button" onClick={clear}><FilterX size={16} aria-hidden="true"/>Limpiar filtros</button>
          </div>
        </FilterAccordion>

        {view === 'runs' ? <div className="nov-results-card">
          <div className="nov-results-head">
            <h3>{runPage ? `Resultados (${formatNumber(total)})` : 'Resultados'}</h3>
            {applied && <span>{periodText} · Ordenado por <strong>En curso y fecha más reciente</strong></span>}
          </div>
          <div className={loadingRuns && runPage ? 'cj-escort__busy' : undefined} aria-busy={loadingRuns}>
            <DataTable caption="Recorridos de escoltas" className="cj-escort__table" columns={runColumns} rows={runPage?.items ?? []} getRowId={r => r.runId}
              onRowClick={r => setViewedRun(r)}
              loadingMessage={!applied ? undefined : !runPage && !runsError ? 'Consultando recorridos…' : undefined}
              emptyMessage={applied ? 'No se encontraron recorridos con los filtros aplicados.' : 'Seleccione la compañía y presione Buscar.'}
              error={runsError} onRetry={() => void searchRuns(false)}/>
          </div>
          <TablePagination total={total} page={page} onChange={setPage} size={size} loading={loadingRuns}
            onSizeChange={value => { setSize(value); setPage(0); }}/>
        </div> : <div className="nov-results-card">
          <div className="nov-results-head">
            <h3>{routes ? `Rutas creadas (${formatNumber(routes.length)})` : 'Rutas creadas'}</h3>
            <span>{list?.escorts.find(e => e.employeeId === routesEmployee)?.fullName}</span>
          </div>
          <DataTable caption="Rutas creadas por el escolta" className="cj-escort__table" columns={routeColumns} rows={routes ?? []} getRowId={r => r.routeId}
            onRowClick={r => setViewedRouteId(r.routeId)} loadingMessage={routes === null ? 'Consultando rutas…' : undefined}
            emptyMessage="El escolta aún no ha creado rutas en Mi Ruta." error={routesError}/>
        </div>}
      </Tabs>
    </section>

    {viewedRun && <SidePanel id="cj-escort-run" mode="modal" size="lg" title={`${viewedRun.routeName} · ${viewedRun.employeeName}`}
      description="Recorrido de Mi Ruta · Solo lectura" onClose={() => setViewedRun(null)}>
      {track && track.run.runId === viewedRun.runId
        ? <RunDetail row={viewedRun} track={track} config={config} now={now} follow={follow} onFollowChange={setFollow}/>
        : <p className="cj-escort__muted" role="status">{trackError || 'Consultando el recorrido…'}</p>}
    </SidePanel>}

    {viewedRoute && <SidePanel id="cj-escort-route" mode="modal" size="lg" title={viewedRoute.name} description="Ruta creada en Mi Ruta · Solo lectura"
      onClose={() => setViewedRouteId('')}>
      <div className="cj-escort__detail">
        <div className="cj-escort__map"><EscortMap config={config} stops={stopsOf(viewedRoute.points)} track={[]} vehicle={null}
          fitKey={`route:${viewedRoute.routeId}`} label={`Mapa de la ruta ${viewedRoute.name}`}/></div>
        <ol className="cj-escort__stops" aria-label="Puntos de la ruta">{stopsOf(viewedRoute.points).map((s, i) => <li key={s.id} className="cj-escort__stop">
          <span className={`cj-escort__dot cj-escort__dot--${s.kind.toLowerCase()}`}>{s.label}</span>
          <span className="cj-escort__stop-name">{s.name}{viewedRoute.points[i].description && <small>{viewedRoute.points[i].description}</small>}</span>
          {viewedRoute.points[i].photoAvailable && <button type="button" className="cj-escort__view" aria-label={`Ver foto de ${s.name}`}
            onClick={() => openPhoto(viewedRoute.routeId, viewedRoute.points[i])}><Camera size={14} aria-hidden="true"/>Foto</button>}
        </li>)}</ol>
      </div>
    </SidePanel>}

    {photo && <SidePanel id="cj-escort-photo" title={photo.title} mode="modal" onClose={() => setPhoto(null)}>
      <img className="cj-escort__photo" src={photo.url} alt={`Foto del punto ${photo.title}`}/>
    </SidePanel>}
  </div>;
}

/** Detalle del recorrido: mapa, datos generales, avance por puntos, pausas y observación del cierre. */
function RunDetail({row, track, config, now, follow, onFollowChange}: {row: EscortRunRow; track: EscortRunTrack; config: EscortMapConfig; now: number;
  follow: boolean; onFollowChange: (value: boolean) => void}) {
  const positions = useMemo(() => trackPositions(track.positions), [track]);
  const reached = useMemo(() => reachedPointIds(track.points, positions), [track.points, positions]);
  const live = isOpen(track.run);
  const last = track.positions.at(-1) ?? null;
  const stale = isStale(last?.capturedAt ?? null, config.staleSeconds, now);
  const targets = track.points.filter(p => p.kind !== 'START');
  const done = targets.filter(p => reached.has(p.pointId)).length;
  const pct = targets.length ? Math.round((done / targets.length) * 100) : 0;
  const stops = stopsOf(track.points, reached);
  const pauses = track.pauses ?? [];
  const vehicle = live && last ? {lat: last.latitude, lng: last.longitude, stale, suspended: track.run.status === 'SUSPENDED'} : null;
  return <div className="cj-escort__detail">
    <div className="record-view-summary cj-escort__summary">
      <strong>{track.run.routeName}</strong>
      {live ? (track.run.status === 'SUSPENDED' ? <StatusBadge label="Suspendida" tone="warning"/> : stale ? <StatusBadge label="Sin señal" tone="danger"/> : <StatusBadge label="En ruta" tone="success"/>) : runBadge(track.run)}
    </div>
    <div className="cj-escort__map">
      <EscortMap config={config} stops={stops} track={positions.map(p => ({lat: p.latitude, lng: p.longitude}))} vehicle={vehicle}
        fitKey={`run:${track.run.runId}`} label="Mapa del recorrido del escolta" follow={live && follow} onFollowChange={onFollowChange}/>
      {live && last && <div className="cj-escort__signal" role="status">
        <span className={`cj-escort__pulse${stale ? ' cj-escort__pulse--off' : ''}`} aria-hidden="true"/>
        {stale ? `Sin señal GPS ${agoText(last.capturedAt, now)}` : `GPS ${agoText(last.capturedAt, now)} · ±${formatNumber(Math.round(last.accuracyMeters))} m`}
      </div>}
    </div>
    <dl className="record-view-details cj-escort__facts">
      <div><dt><UserRound size={15} aria-hidden="true"/>Escolta</dt><dd>{row.employeeName} · {row.roleLabel}</dd></div>
      <div><dt><MapPinned size={15} aria-hidden="true"/>Cliente / Punto</dt><dd>{row.pointName ? `${row.clientName ?? '—'} / ${row.pointName}` : '—'}</dd></div>
      <div><dt><Clock3 size={15} aria-hidden="true"/>Horario</dt><dd>{formatDateTime(track.run.startedAt)}{track.run.finishedAt ? ` – ${formatTime(track.run.finishedAt)}` : ' – en curso'}</dd></div>
      <div><dt><Clock3 size={15} aria-hidden="true"/>Tiempo en ruta</dt><dd>{durationText(elapsedSeconds(track.run, track.suspendedAt, now))}</dd></div>
      <div><dt><Navigation size={15} aria-hidden="true"/>Distancia</dt><dd>{formatOneDecimal(traveledMeters(positions) / 1000)} km</dd></div>
      <div><dt><Flag size={15} aria-hidden="true"/>Puntos</dt><dd>{formatNumber(done)} de {formatNumber(targets.length)} ({pct} %)</dd></div>
    </dl>
    <Section title="Avance por puntos">
      <ol className="cj-escort__stops">{stops.map(s => <li key={s.id} className={`cj-escort__stop${s.next && live ? ' cj-escort__stop--next' : ''}`}>
        <span className={`cj-escort__dot cj-escort__dot--${s.kind.toLowerCase()}${s.reached ? ' cj-escort__dot--reached' : ''}`}>{s.reached && s.kind === 'WAYPOINT' ? <Check size={12} aria-hidden="true"/> : s.label}</span>
        <span className="cj-escort__stop-name">{s.name}</span>
        {s.next && live && <StatusBadge label="Siguiente" tone="info"/>}
      </li>)}</ol>
    </Section>
    {pauses.length > 0 && <Section title="Pausas"><ul className="cj-escort__pauses">{pauses.map(p => <li key={p.suspendedAt}>
      <Pause size={14} aria-hidden="true"/>
      <span>{formatTime(p.suspendedAt)} – {p.resumedAt ? formatTime(p.resumedAt) : 'sin reanudar'}
        {p.resumedAt && ` · ${durationText(Math.round((Date.parse(p.resumedAt) - Date.parse(p.suspendedAt)) / 1000))}`}
        {p.reason && <small>{p.reason}</small>}</span>
    </li>)}</ul></Section>}
    {track.run.observation && <Section title="Observación del cierre"><p className="cj-escort__observation">{track.run.observation}</p></Section>}
    {track.truncated && <p className="cj-escort__muted">El trazado se muestra parcialmente por su extensión.</p>}
  </div>;
}

function Section({title, children}: {title: string; children: ReactNode}) {
  return <section className="cj-escort__section"><h4>{title}</h4>{children}</section>;
}

/** Etiqueta y control del filtro, igual que en Búsqueda global. */
function Field({label, children}: {label: string; children: ReactNode}) {
  return <div className="nov-field"><span>{label}</span>{children}</div>;
}
