import {useCallback, useEffect, useMemo, useState, type ReactNode} from 'react';
import {AlertTriangle, Briefcase, Building2, CalendarDays, CheckCircle2, ChevronRight, CircleAlert, FileText, FilterX, Gavel, History, Image, MapPin, MessageSquareText, RefreshCw, Search, Send, ShieldCheck, Trash2, Upload, X} from 'lucide-react';
import {TextInput, Textarea} from '../ui/Field';
import {api} from '../api';
import SidePanel from '../ui/SidePanel';
import {RecordText, RecordView} from '../ui/RecordView';
import {RecordCard, RecordCardTimeline} from '../ui/RecordCard';
import {StatusBadge} from '../ui/StatusBadge';
import {ExecutionSummaryCard} from '../pages/ExecutionSummaryCard';
import DataTable from '../ui/DataTable';
import {DateInput} from '../ui/DateInput';
import SearchableSelect from '../ui/SearchableSelect';
import {appendReglamentoDescription,sanctionReglamentoOption,type DhoReglamento} from '../lib/sanctionReglamento';
import FilterAccordion from './FilterAccordion';
import {downloadCsv} from '../utils/exportCsv';
import {countryDay} from '../utils/countryDate';
import TablePagination, {PAGE_SIZE,pageSlice} from './TablePagination';
import {dateFormatter} from '../lib/format';

import {errorMessage as describeError} from '../lib/errors';
type SanctionStatus='PENDING_APPROVAL'|'APPROVED'|'REJECTED'|'REGISTERED'|'IMPUGNED'|'FIRM'|'ANNULLED';
type Severity='LOW'|'MEDIUM'|'HIGH';
export type SanctionRow={id:string;originType:'SUPERVISION'|'INCIDENT'|'SYSTEM';originId:string;status:SanctionStatus;severity:Severity;description:string;
  occurredAt:string;createdAt:string;employeeId:string;employeeName:string;emitterName:string;companyId:string;companyName:string|null;
  clientName:string|null;pointName:string|null;postName:string|null;impugnable:boolean;impugnationDueAt:string|null;deliveryStatus:string;
  approvedBy:string|null;approvedAt:string|null;reviewComment:string|null;imageCount:number;
  deliveryLastError:string|null;deliveryAttempts:number;deliverySentAt:string|null;deliveryIssue:boolean;city?:string|null};
type HistoryRow={action:string;previousStatus:string|null;resultingStatus:string;actor:string;actorRole:string;comment:string|null;createdAt:string};
type Filter='PENDING_APPROVAL'|'ALL'|'LOW_MEDIUM'|'HIGH'|'ISSUES';

const severityLabel:Record<Severity,string>={LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'};
const severityClass:Record<Severity,string>={LOW:'finding',MEDIUM:'vulnerability',HIGH:'incident'};
/** Mismos estados que Novedades; Impugnada queda aparte. El estado real (y el de DHO) sigue en la base. */
const statusLabel:Record<SanctionStatus,string>={PENDING_APPROVAL:'Pendiente',APPROVED:'Aprobada',REJECTED:'Descartada',
  REGISTERED:'Confirmada',IMPUGNED:'Impugnada',FIRM:'Finalizado',ANNULLED:'Descartada'};
const statusClass:Record<SanctionStatus,string>={PENDING_APPROVAL:'pending',APPROVED:'approved',REJECTED:'discarded',REGISTERED:'confirmed',
  IMPUGNED:'critical',FIRM:'finalized',ANNULLED:'discarded'};
const statusTone:Record<SanctionStatus,'warning'|'info'|'danger'|'success'|'neutral'>={PENDING_APPROVAL:'warning',APPROVED:'info',REGISTERED:'info',
  IMPUGNED:'danger',FIRM:'success',REJECTED:'neutral',ANNULLED:'neutral'};
const severityTone:Record<Severity,'info'|'warning'|'danger'>={LOW:'info',MEDIUM:'warning',HIGH:'danger'};
const actionLabel:Record<string,string>={REGISTER:'Sanción registrada',APPROVE:'Sanción aprobada',REJECT:'Sanción rechazada',DHO_STATUS:'Estado informado por RRHH',
  SYSTEM_DETECT:'Falta detectada por el sistema',AUTO_FIRM:'Firme por vencimiento del plazo'};
const deliveryLabel:Record<string,string>={NOT_REQUIRED:'No requiere envío',PENDING:'Pendiente de envío',SENT:'Enviada',FAILED:'Envío fallido'};
/** Motivo legible del último intento de envío a RRHH (DHO). */
const deliveryError=(code:string|null)=>!code?'—':code==='AGENT_PERSONA_ID_MISSING'?'El agente no tiene persona_id de DHO; se reintenta cuando llegue en la ficha.'
  :code==='MAX_ATTEMPTS_REACHED'?'Se agotaron los reintentos.':code.startsWith('DHO_REJECTED')?`RRHH rechazó el registro${code.slice(12)}.`
  :code==='INVALID_LOCAL_PAYLOAD'?'Datos incompletos para enviar (punto o criticidad).':code==='TRANSPORT_TIMEOUT'?'RRHH no respondió a tiempo; se reintenta.'
  :code.startsWith('DHO_HTTP_')?`RRHH respondió HTTP ${code.slice(9)}.`:code;
const originLabel=(o:SanctionRow['originType'])=>o==='SUPERVISION'?'Supervisión':o==='INCIDENT'?'Incidente':'Sistema';
/** Filtros de la pestaña Sanciones de la Consola: los mismos de las otras pestañas, con Agente en lugar de Responsable. */
/** Combinación del catálogo de filtros (GET /api/sanctions/catalog). */
type CatalogRow={company:string|null;client:string|null;point:string|null;post:string|null;agent:string|null;status:SanctionStatus};
type MonitorFilters={query:string;company:string;client:string;point:string;post:string;status:string;agent:string;dateFrom:string;dateTo:string};
/** Día de calendario del país de la instancia (zona de CORE). */
const ecDate=(value:Date)=>countryDay(value);
const TODAY=ecDate(new Date());
const MONTH_AGO=(()=>{const d=new Date(`${TODAY}T12:00:00Z`);d.setUTCDate(d.getUTCDate()-30);return d.toISOString().slice(0,10)})();
const EMPTY_MONITOR_FILTERS:MonitorFilters={query:'',company:'',client:'',point:'',post:'',status:'',agent:'',dateFrom:MONTH_AGO,dateTo:TODAY};
const STATUS_ORDER:SanctionStatus[]=['PENDING_APPROVAL','APPROVED','REGISTERED','IMPUGNED','FIRM','REJECTED','ANNULLED'];
const uniqueSorted=(values:(string|null)[])=>Array.from(new Set(values.filter((v):v is string=>!!v))).sort((a,b)=>a.localeCompare(b,'es'));
function rangeError(from:string,to:string){
  if(!from||!to)return 'Debe elegir siempre una fecha inicio y una fecha fin.';
  if(to<from)return 'La fecha fin no puede ser menor que la fecha inicio.';
  const max=new Date(`${from}T00:00:00`);max.setFullYear(max.getFullYear()+1);
  return new Date(`${to}T23:59:59`)>max?'El período consultado no puede ser mayor a 1 año.':'';
}
const fmt=(value:string|null)=>value?dateFormatter('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value)):'—';

function apiMessage(error:unknown,fallback:string){return describeError(error,{fallback})}

/**
 * Sanciones de Supervisión e Incidentes.
 * mode="review" (Novedades): las Graves esperan aquí la decisión de Coordinador o Asistente.
 * mode="monitor" (Consola): solo seguimiento del estado, sin decisiones.
 */
export function SanctionReviewPanel({canReview,mode='review'}:{canReview:boolean;mode?:'review'|'monitor'}){
  const monitor=mode==='monitor';
  const [filter,setFilter]=useState<Filter>(monitor?'ALL':'PENDING_APPROVAL');
  const [rows,setRows]=useState<SanctionRow[]>([]);
  const [loading,setLoading]=useState(false);
  const [loadError,setLoadError]=useState('');
  const [notice,setNotice]=useState('');
  const [selected,setSelected]=useState<SanctionRow|null>(null);
  const [mf,setMf]=useState<MonitorFilters>(EMPTY_MONITOR_FILTERS);
  const [applied,setApplied]=useState<MonitorFilters>(EMPTY_MONITOR_FILTERS);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const setF=(key:keyof MonitorFilters,value:string)=>setMf(prev=>({...prev,[key]:value}));
  /** Consola: las filas vienen paginadas del servidor (total real) y las listas de filtros, del catálogo. */
  const [catalog,setCatalog]=useState<CatalogRow[]>([]);
  const [serverPage,setServerPage]=useState<{items:SanctionRow[];total:number}>({items:[],total:0});
  const [serverRevision,setServerRevision]=useState(0);

  const load=useCallback(async()=>{
    if(monitor){
      try{setCatalog(await api.sanctionsCatalog() as CatalogRow[]);setLoadError('')}
      catch{setCatalog([]);setLoadError('No fue posible consultar las sanciones.')}
      setServerRevision(x=>x+1);return;
    }
    setLoading(true);
    setLoadError('');
    try{
      const list=await api.sanctions(filter==='PENDING_APPROVAL'?filter:undefined) as SanctionRow[];
      setRows(filter==='LOW_MEDIUM'?list.filter(r=>r.severity!=='HIGH'):filter==='HIGH'?list.filter(r=>r.severity==='HIGH')
        :filter==='ISSUES'?list.filter(r=>r.deliveryIssue):list);setLoadError('')}
    catch{setRows([]);setLoadError('No fue posible consultar las sanciones.')}
    finally{setLoading(false)}
  },[filter,monitor]);
  useEffect(()=>{void load()},[load]);


  const companies=useMemo(()=>uniqueSorted(catalog.map(r=>r.company)),[catalog]);
  const clients=useMemo(()=>uniqueSorted(catalog.map(r=>r.client)),[catalog]);
  const points=useMemo(()=>mf.client?uniqueSorted(catalog.filter(r=>r.client===mf.client).map(r=>r.point)):[],[catalog,mf.client]);
  const posts=useMemo(()=>mf.point?uniqueSorted(catalog.filter(r=>r.point===mf.point).map(r=>r.post)):[],[catalog,mf.point]);
  const agents=useMemo(()=>mf.company?uniqueSorted(catalog.filter(r=>r.company===mf.company).map(r=>r.agent)):[],[catalog,mf.company]);
  /** Estados que existen en el alcance; Rechazada y Anulada se muestran juntas como Descartada. */
  const statuses=useMemo(()=>{const present=new Set(catalog.map(r=>r.status));return Array.from(new Set(STATUS_ORDER.filter(s=>present.has(s)).map(s=>statusLabel[s])))},[catalog]);
  const dateError=rangeError(mf.dateFrom,mf.dateTo);
  /** Filtros de la Consola para el servidor; "Descartada" agrupa Rechazada y Anulada. */
  const pageParams=(f:MonitorFilters)=>({dateFrom:f.dateFrom,dateTo:f.dateTo,query:f.query.trim(),company:f.company,client:f.client,point:f.point,post:f.post,agent:f.agent,
    statuses:f.status?STATUS_ORDER.filter(s=>statusLabel[s]===f.status).join(','):''});
  useEffect(()=>{
    if(!monitor)return;
    if(rangeError(applied.dateFrom,applied.dateTo)){setServerPage({items:[],total:0});return}
    let live=true;setLoading(true);
    void api.sanctionsPage({...pageParams(applied),offset:page*pageSize,limit:pageSize})
      .then(result=>{if(live){setServerPage({items:result.items as SanctionRow[],total:result.total});setLoadError('')}})
      .catch(()=>{if(live){setServerPage({items:[],total:0});setLoadError('No fue posible consultar las sanciones.')}})
      .finally(()=>{if(live)setLoading(false)});
    return()=>{live=false};
  },[monitor,applied,page,pageSize,serverRevision]);
  const visible=monitor?serverPage.items:rows;
  const totalRows=monitor?serverPage.total:rows.length;
  const paged=useMemo(()=>monitor?{items:serverPage.items,current:page}:pageSlice(rows,page,pageSize),[monitor,serverPage,rows,page,pageSize]);
  useEffect(()=>{if(!monitor&&page!==paged.current)setPage(paged.current)},[monitor,page,paged.current]);
  useEffect(()=>{if(!monitor)return;const last=Math.max(0,Math.ceil(serverPage.total/pageSize)-1);if(page>last)setPage(last)},[monitor,serverPage.total,page,pageSize]);
  useEffect(()=>setPage(0),[filter]);
  function searchMonitor(){if(dateError||loading)return;setApplied({...mf});setPage(0);void load()}
  function clearMonitor(){setMf(EMPTY_MONITOR_FILTERS);setApplied(EMPTY_MONITOR_FILTERS);setPage(0)}
  async function exportMonitor(){
    let all:SanctionRow[];
    try{all=(await api.sanctionsPage({...pageParams(applied),offset:0,limit:10000})).items as SanctionRow[]}
    catch{setLoadError('No fue posible exportar las sanciones.');return}
    downloadCsv(`sanciones-${applied.dateFrom}-${applied.dateTo}.csv`,[
      ['Criticidad','Origen','Agente','Descripción','Compañía','Cliente','Punto','Puesto','Registrada por','Fecha del hecho','Estado','Envío a RRHH'],
      ...all.map(r=>[severityLabel[r.severity],originLabel(r.originType),r.employeeName,r.description,r.companyName??'',r.clientName??'',r.pointName??'',r.postName??'',
        r.emitterName,fmt(r.occurredAt),statusLabel[r.status],deliveryLabel[r.deliveryStatus]??r.deliveryStatus])]);
  }
  const pending=useMemo(()=>rows.filter(r=>r.status==='PENDING_APPROVAL').length,[rows]);
  const issues=useMemo(()=>rows.filter(r=>r.deliveryIssue).length,[rows]);

  function open(row:SanctionRow){setSelected(row)}


  return <>
    <div className="nov-rule-note"><Gavel size={15}/><span>{monitor
      ?'Seguimiento de sanciones de Supervisión, Incidentes y faltas detectadas por el sistema. Toda sanción aprobada se envía a RRHH; cuando RRHH la registra, el agente la ve en CM Conmigo y tiene el plazo de impugnación para impugnarla. Si no la impugna, queda firme sola. Las Graves primero se aprueban o rechazan en Novedades › Sanciones.'
      :'Las sanciones Graves requieren la aprobación de un Coordinador o Asistente. Al aprobarlas se envían a RRHH y, cuando RRHH las registra, el agente tiene el plazo de impugnación para impugnarlas en CM Conmigo; al rechazarlas el proceso termina.'}</span></div>
    {monitor?<FilterAccordion id="csl-sanction-filters">
      <TextInput label="Buscar sanciones" hideLabel startIcon={Search} value={mf.query} onChange={e=>setF('query',e.target.value)} placeholder="Buscar por agente, descripción, cliente, punto, puesto o quien la registró…"/>
      <div className="cj-pilot__filters csl-filter-grid">
        <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={mf.company} onChange={value=>setMf(prev=>({...prev,company:value,agent:''}))} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas'},...companies.map(x=>({value:x,label:x}))]}/></Field>
        <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={mf.client} onChange={value=>setMf(prev=>({...prev,client:value,point:'',post:''}))} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clients.map(x=>({value:x,label:x}))]}/></Field>
        <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={mf.point} onChange={value=>setMf(prev=>({...prev,point:value,post:''}))} disabled={!mf.client} searchPlaceholder="Buscar punto…" options={[{value:'',label:mf.client?'Todos':'Seleccione un cliente primero'},...points.map(x=>({value:x,label:x}))]}/></Field>
        <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={mf.post} onChange={value=>setF('post',value)} disabled={!mf.point} searchPlaceholder="Buscar puesto…" options={[{value:'',label:mf.point?'Todos':'Seleccione un punto primero'},...posts.map(x=>({value:x,label:x}))]}/></Field>
        <Field label="Estado"><SearchableSelect ariaLabel="Estado" value={mf.status} onChange={value=>setF('status',value)} showSearch={false} options={[{value:'',label:'Todos'},...statuses.map(x=>({value:x,label:x}))]}/></Field>
        <Field label="Agente"><SearchableSelect ariaLabel="Agente" value={mf.agent} onChange={value=>setF('agent',value)} disabled={!mf.company} searchPlaceholder="Buscar agente…" options={[{value:'',label:mf.company?'Todos':'Seleccione una compañía primero'},...agents.map(x=>({value:x,label:x}))]}/></Field>
        <DateInput mode="date" label="Fecha inicio" value={mf.dateFrom||null} onValueChange={value=>setF('dateFrom',value??'')}/>
        <DateInput mode="date" label="Fecha fin" value={mf.dateTo||null} onValueChange={value=>setF('dateTo',value??'')}/>
        <div className="operational-filter-spacer" aria-hidden="true"/>
      </div>
      <div className="csl-rules-note"><CircleAlert size={15}/><span>Fechas obligatorias (fecha del hecho). Rango máximo: 1 año. Punto depende de Cliente; Puesto depende de Punto; Agente depende de Compañía.</span></div>
      {dateError&&<div className="csl-validation-error"><AlertTriangle size={16}/><span>{dateError}</span></div>}
      <div className="csl-search-actions nov-actions"><button type="button" className="primary" onClick={searchMonitor} disabled={!!dateError||loading}><Search size={16}/>{loading?'Buscando…':'Buscar'}</button><button type="button" onClick={clearMonitor}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={exportMonitor} disabled={!visible.length}><Upload size={16}/>Exportar</button></div>
    </FilterAccordion>:<div className="nov-actions">
      <button type="button" className={filter==='PENDING_APPROVAL'?'primary':''} onClick={()=>setFilter('PENDING_APPROVAL')}>Pendientes de revisión</button>
      <button type="button" className={filter==='ALL'?'primary':''} onClick={()=>setFilter('ALL')}>Todas</button>
      <button type="button" className={filter==='ISSUES'?'primary':''} onClick={()=>setFilter('ISSUES')}>Con problemas de envío</button>
      <button type="button" onClick={()=>void load()} disabled={loading}><RefreshCw size={16}/>Actualizar</button>
    </div>}
    {loadError&&<div className="nov-validation"><AlertTriangle size={16}/>{loadError}</div>}
    {notice&&<div className="cns-action-notice"><CheckCircle2 size={16}/><span>{notice}</span><button type="button" onClick={()=>setNotice('')} aria-label="Cerrar mensaje"><X size={14}/></button></div>}

    <div className="nov-results-card">
      <div className="nov-results-head"><h3>Sanciones ({totalRows})</h3><span>{filter==='PENDING_APPROVAL'?`${pending} pendientes de revisión`:filter==='ISSUES'?`${issues} sin llegar a RRHH`:'Ordenado por fecha más reciente'}</span></div>
      <div className="nov-table-wrap"><DataTable caption="Sanciones" className="nov-table"
        rows={paged.items} getRowId={row => row.id}
        emptyMessage={monitor&&catalog.length?'No hay sanciones con los filtros elegidos.':filter==='PENDING_APPROVAL'?'No hay sanciones pendientes de revisión.':filter==='ISSUES'?'No hay sanciones con problemas de envío a RRHH.':'No hay sanciones registradas en su alcance.'}
        loadingMessage={loading&&!visible.length?'Cargando sanciones…':undefined}
        rowClassName={row => row.status==='PENDING_APPROVAL'?'critical':''}
        onRowClick={(row, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); open(row); }}
        columns={[
          {id: "severity", header: "Criticidad", cell: row => <span className={`nov-type ${severityClass[row.severity]}`}>{severityLabel[row.severity]}</span>},
          {id: "origin", header: "Origen", cell: row => originLabel(row.originType)},
          {id: "employee", header: "Agente", cell: row => <strong>{row.employeeName}</strong>},
          {id: "description", header: "Descripción", cell: row => <strong>{row.description.length>54?`${row.description.slice(0,54)}…`:row.description}</strong>},
          {id: "point", header: "Punto / Puesto", cell: row => <><strong>{row.pointName??'—'}</strong><small>{row.postName??''}</small></>},
          {id: "emitter", header: "Registrada por", cell: row => row.emitterName},
          {id: "date", header: "Fecha / Hora", cell: row => fmt(row.occurredAt)},
          {id: "status", header: "Estado", cell: row => <><span className={`nov-status ${statusClass[row.status]}`}>{statusLabel[row.status]}</span>
            {row.deliveryIssue&&<small className="nov-delivery-issue" title={deliveryError(row.deliveryLastError)}><AlertTriangle size={12}/>{deliveryLabel[row.deliveryStatus]??row.deliveryStatus}</small>}</>},
          {id: "view", header: "Detalle", cell: row => <button type="button" onClick={e=>{e.stopPropagation();open(row)}}>Ver <ChevronRight size={13}/></button>}
        ]}/></div>
      <TablePagination total={totalRows} page={paged.current} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}} loading={loading}/>
    </div>

    {selected&&<SanctionDetailDrawer row={selected} canReview={canReview} onClose={()=>setSelected(null)}
      onDecided={message=>{setNotice(message);void load()}}/>}
  </>;
}

/**
 * Detalle de una sanción: datos, envío a RRHH, evidencias, historial y, si corresponde, aprobar o rechazar.
 * Lo usan el panel de Sanciones y la bandeja de Novedades de la Consola.
 */
export function SanctionDetailDrawer({row,canReview,onClose,onDecided}:{row:SanctionRow;canReview:boolean;onClose:()=>void;onDecided?:(message:string)=>void}){
  const [history,setHistory]=useState<HistoryRow[]>([]);
  const [images,setImages]=useState<string[]|null>(null);
  const [comment,setComment]=useState('');
  const [busy,setBusy]=useState(false);
  const [modalError,setModalError]=useState('');
  const [reglamentos,setReglamentos]=useState<DhoReglamento[]>([]);
  const [reglamentoId,setReglamentoId]=useState('');
  const [catalogError,setCatalogError]=useState('');
  const reviewable=row.status==='PENDING_APPROVAL'&&canReview;
  useEffect(()=>{
    let live=true;const urls:string[]=[];
    void api.sanction(row.id).then(detail=>{if(live)setHistory(detail.history as HistoryRow[])}).catch(()=>{if(live)setModalError('No fue posible consultar la trazabilidad de la sanción.')});
    if(row.imageCount>0){
      void Promise.all(Array.from({length:row.imageCount},(_,i)=>api.sanctionImage(row.id,i+1).then(blob=>{const url=URL.createObjectURL(blob);urls.push(url);return url}).catch(()=>null)))
        .then(list=>{if(live)setImages(list.filter((x):x is string=>!!x))});
    }else setImages([]);
    return ()=>{live=false;urls.forEach(u=>URL.revokeObjectURL(u))};
  },[row]);
  useEffect(()=>{
    if(!reviewable)return;
    let live=true;
    void api.sanctionDhoCatalog().then(list=>{if(live){setReglamentos(list as DhoReglamento[]);setCatalogError(list.length?'':'RRHH no tiene reglamentos configurados para esta empresa.')}})
      .catch(()=>{if(live)setCatalogError('No fue posible consultar el catálogo de reglamentos de RRHH.')});
    return ()=>{live=false};
  },[reviewable,row.id]);

  async function decide(kind:'approve'|'reject'){
    if(kind==='reject'&&!comment.trim()){setModalError('Para rechazar la sanción debe ingresar un comentario.');return}
    if(kind==='approve'&&!reglamentoId&&reglamentos.length){setModalError('Debe elegir el reglamento infringido antes de aprobar.');return}
    setBusy(true);setModalError('');
    try{
      const result=kind==='approve'?await api.approveSanction(row.id,comment,reglamentoId?Number(reglamentoId):null):await api.rejectSanction(row.id,comment);
      onClose();onDecided?.(result.message);
    }catch(error){setModalError(apiMessage(error,kind==='approve'?'No fue posible aprobar la sanción.':'No fue posible rechazar la sanción.'))}
    finally{setBusy(false)}
  }

  return <SidePanel id="sanction-detail" mode="modal" size="lg" title={`Sanción ${severityLabel[row.severity]} · ${row.employeeName}`} description={`${originLabel(row.originType)} registrada por ${row.emitterName}`} onClose={()=>{if(!busy)onClose()}} actions={<>
      {reviewable&&<button type="button" className="cj-side-panel__danger" disabled={busy} onClick={()=>void decide('reject')}><Trash2 size={15} aria-hidden="true"/>Rechazar</button>}
      {reviewable&&<button type="button" className="cj-side-panel__primary" disabled={busy||(!reglamentoId&&!!reglamentos.length)} onClick={()=>void decide('approve')}><CheckCircle2 size={15} aria-hidden="true"/>Aprobar</button>}
    </>}>
      <RecordView className="sup-detail cj-record-cards">
      <ExecutionSummaryCard label="Datos de la sanción" type="Sanción" typeIcon={<Gavel size={18}/>}
        title={<>{row.employeeName}<small className="cj-record-card-note">{originLabel(row.originType)} · {row.emitterName}</small></>}
        status={<StatusBadge label={statusLabel[row.status]} tone={statusTone[row.status]}/>}
        left={[
          {icon:Building2,label:'Cliente',value:row.clientName??'—'},
          {icon:MapPin,label:'Punto',value:row.pointName??'—'},
          {icon:CalendarDays,label:'Fecha del hecho',value:fmt(row.occurredAt)},
          {icon:Send,label:'Envío a RRHH',value:`${deliveryLabel[row.deliveryStatus]??row.deliveryStatus}${row.deliveryAttempts?` · ${row.deliveryAttempts} intento(s)`:''}`},
        ]}
        right={[
          {icon:Briefcase,label:'Compañía',value:row.companyName??'—'},
          {icon:MapPin,label:'Puesto',value:row.postName??'—'},
          {icon:AlertTriangle,label:'Criticidad',value:severityLabel[row.severity],tone:severityTone[row.severity]},
          {icon:CalendarDays,label:'Enviada el',value:fmt(row.deliverySentAt)},
        ]}
        wide={[
          {icon:CircleAlert,label:'Impugnable',value:!row.impugnable?'No':row.impugnationDueAt?`Sí, hasta ${fmt(row.impugnationDueAt)}`:'Sí, el plazo corre desde que RRHH la registra'},
          {icon:AlertTriangle,label:'Último error de envío',value:deliveryError(row.deliveryLastError)},
        ]}/>
      {row.deliveryIssue&&<div className="nov-validation"><AlertTriangle size={16}/>Esta sanción no ha llegado a RRHH: {deliveryError(row.deliveryLastError)}</div>}
      <RecordCard icon={FileText} title="Descripción / fundamento"><RecordText>{row.description}</RecordText></RecordCard>
      <RecordCard icon={Image} title="Evidencia de la sanción" count={`${row.imageCount} ${row.imageCount===1?'foto':'fotos'}`}>
        {row.imageCount===0?<span className="cj-record-card-note">Sin imágenes adjuntas.</span>
          :images===null?<span className="cj-record-card-note">Cargando imágenes…</span>
          :images.length?<div className="sup-sanction-images">{images.map((u,i)=><img key={u} src={u} alt={`Imagen ${i+1} de la sanción`}/>)}</div>
          :<span className="cj-record-card-note">No fue posible cargar las imágenes.</span>}
      </RecordCard>
      {history.length
        ?<RecordCardTimeline icon={History} title="Historial / Trazabilidad" items={history.map((event,i)=>({id:`${event.createdAt}-${i}`,meta:`${fmt(event.createdAt)} · ${event.actor}`,title:actionLabel[event.action]??event.action,detail:event.comment||undefined}))}/>
        :<RecordCard icon={History} title="Historial / Trazabilidad" count="0 eventos"><span className="cj-record-card-note">Sin movimientos registrados.</span></RecordCard>}
      {reviewable&&<RecordCard icon={MessageSquareText} title="Revisión de la sanción"><label className="csl-field nov-field"><span>Reglamento infringido (RRHH)</span>
        <SearchableSelect ariaLabel="Reglamento infringido" value={reglamentoId} onChange={value=>{setReglamentoId(value);
          const reglamento=reglamentos.find(r=>String(r.id)===value);
          setComment(previous=>appendReglamentoDescription(previous,reglamento,1000))}} searchPlaceholder="Buscar por nombre o descripción…"
          disabled={!reglamentos.length} options={[{value:'',label:reglamentos.length?'Seleccione…':'Sin catálogo disponible'},
            ...reglamentos.map(sanctionReglamentoOption)]}/>
        {catalogError&&<small className="sup-note">{catalogError}</small>}
      </label>
        <Textarea label="Comentario de revisión" value={comment} maxLength={1000} onChange={e=>setComment(e.target.value)} placeholder="Opcional para aprobar; obligatorio para rechazar."/>
      </RecordCard>}
      {!reviewable&&<RecordCard icon={MessageSquareText} title="Comentario de revisión">{row.reviewComment?<RecordText>{row.reviewComment}</RecordText>:<span className="cj-record-card-note">Sin revisión registrada.</span>}</RecordCard>}
      {row.status==='PENDING_APPROVAL'&&!canReview&&<div className="nov-publication confirmed"><CheckCircle2 size={16}/><span>Pendiente de aprobación por Asistente de Operaciones o Coordinador de Compañía.</span></div>}
      {row.status==='REJECTED'&&<div className="nov-publication discarded"><Trash2 size={16}/><span>Rechazada: no se envía a RRHH.</span></div>}
      {modalError&&<div className="nov-modal-error"><AlertTriangle size={15}/>{modalError}</div>}
      </RecordView>
    </SidePanel>;
}

function Field({label,children}:{label:string;children:ReactNode}){return <label className="csl-field nov-field"><span>{label}</span>{children}</label>}
