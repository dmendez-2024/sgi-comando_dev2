import {DateInput} from '../ui/DateInput';
import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {AlertTriangle, Bot, ChevronRight, CircleAlert, FilterX, Search, ShieldCheck, Upload, UserCheck, Users, X} from 'lucide-react';
import {api, ApiError} from '../api';
import FilterAccordion from '../components/FilterAccordion';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';
import SearchableSelect from '../components/SearchableSelect';
import SidePanel from '../ui/SidePanel';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import {downloadCsv} from '../utils/exportCsv';
import {formatDateTime, toLocalDateKey} from '../lib/format';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import '../ui/Button.css';
import './AuditPage.css';

/** Espejo de AuditResource.AuditRow. */
type AuditRow={id:number;occurredAt:string;module:'SANCTION'|'INCIDENT';eventType:string;action:string|null;actor:string|null;
  actorRole:string|null;human:boolean;previousStatus:string|null;resultingStatus:string|null;comment:string|null;entityId:string;
  reference:string|null;subject:string|null;severity:string|null;companyName:string|null;pointName:string|null};
type Kind='ALL'|'HUMAN';
type Filters={module:''|'SANCTION'|'INCIDENT';kind:Kind;from:string;to:string;q:string};

const today=new Date();const monthAgo=new Date(today);monthAgo.setDate(monthAgo.getDate()-30);
const EMPTY:Filters={module:'',kind:'ALL',from:toLocalDateKey(monthAgo),to:toLocalDateKey(today),q:''};

const STATUS:Record<string,string>={PENDING_APPROVAL:'Pendiente de revisión',APPROVED:'Aprobada',REJECTED:'Rechazada',REGISTERED:'Registrada en RRHH',
  IMPUGNED:'Impugnada',FIRM:'Firme',ANNULLED:'Anulada',FINALIZED:'Finalizado'};
const ROLE:Record<string,string>={SUPERVISOR_SEGURIDAD:'Supervisor',COORDINADOR_COMPANIA:'Coordinador de Compañía',ASISTENTE_COORDINACION:'Asistente de Coordinación',
  CONSOLA:'Operador de Consola',SIC_DHO:'RRHH (SIC DHO)',SISTEMA:'Sistema',MONITOR:'Monitor'};
const SEVERITY:Record<string,string>={LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'};
const MODULE:Record<string,string>={SANCTION:'Sanciones',INCIDENT:'Incidentes'};
const status=(s:string|null)=>s?STATUS[s]??s:'';
const role=(r:string|null)=>r?ROLE[r]??r:'—';

/** Qué pasó, en palabras. */
function actionText(r:AuditRow){
  switch(r.action){
    case 'REGISTER':return 'Registró la sanción';
    case 'SYSTEM_DETECT':return 'Falta detectada por el sistema';
    case 'APPROVE':return 'Aprobó la sanción Grave';
    case 'REJECT':return 'Rechazó la sanción Grave';
    case 'AUTO_FIRM':return 'Firme por vencimiento del plazo';
    case 'DHO_STATUS':return r.resultingStatus==='IMPUGNED'?'Impugnación recibida':r.resultingStatus==='ANNULLED'?'RRHH aceptó la impugnación'
      :r.resultingStatus==='FIRM'?'RRHH dejó firme la sanción':r.resultingStatus==='REGISTERED'?'RRHH registró la sanción':`RRHH informó: ${status(r.resultingStatus)}`;
    case 'SANCTION':return 'Decidió sancionar';
    case 'NO_SANCTION':return 'Decidió no sancionar';
    default:return r.action??r.eventType;
  }
}
const change=(r:AuditRow)=>r.previousStatus&&r.resultingStatus&&r.previousStatus!==r.resultingStatus?`${status(r.previousStatus)} → ${status(r.resultingStatus)}`
  :r.resultingStatus?status(r.resultingStatus):'';

export default function AuditPage(){
  const [filters,setFilters]=useState<Filters>(EMPTY);
  const [dateReset,setDateReset]=useState(0);
  const [applied,setApplied]=useState<Filters>(EMPTY);
  const [rows,setRows]=useState<AuditRow[]>([]);
  const [loading,setLoading]=useState(true);
  const [error,setError]=useState<{message:string;retryable:boolean}|null>(null);
  const loadRevision=useRef(0);
  const resultsHeading=useRef<HTMLHeadingElement>(null);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selected,setSelected]=useState<AuditRow|null>(null);

  const dateError=!filters.from||!filters.to?'Las fechas son obligatorias.':filters.from>filters.to?'La fecha inicial es posterior a la final.':'';

  const load=useCallback(async(f:Filters)=>{
    const revision=++loadRevision.current;
    setLoading(true);setError(null);
    try{
      const events=await api.auditEvents({module:f.module||undefined,human:f.kind==='HUMAN',from:f.from,to:f.to,q:f.q.trim()||undefined}) as AuditRow[];
      if(revision!==loadRevision.current)return;
      setRows(events);setPage(0);
    }catch(e){
      if(revision!==loadRevision.current)return;
      setRows([]);setPage(0);
      const status=e instanceof ApiError?e.status:undefined;
      let message=status===403?'Su rol no tiene acceso a la Auditoría.':'No fue posible consultar la auditoría.';
      if(e instanceof ApiError&&status===400){
        try{
          const body=JSON.parse(e.body);
          if(typeof body?.message==='string'&&body.message.trim())message=body.message;
        }catch{
          if(e.body.trim())message=e.body;
        }
      }
      setError({message,retryable:status!==400&&status!==401&&status!==403});
    }finally{
      if(revision===loadRevision.current)setLoading(false);
    }
  },[]);
  useEffect(()=>{void load(EMPTY);return()=>{loadRevision.current++}},[load]);

  const metrics=useMemo(()=>({total:rows.length,human:rows.filter(r=>r.human).length,
    system:rows.filter(r=>!r.human).length,people:new Set(rows.filter(r=>r.human).map(r=>r.actor)).size}),[rows]);
  const pagedRows=useMemo(()=>pageSlice(rows,page,pageSize),[rows,page,pageSize]);
  const set=<K extends keyof Filters>(k:K,v:Filters[K])=>setFilters(prev=>({...prev,[k]:v}));
  function search(){if(dateError)return;setApplied(filters);void load(filters)}
  function clear(){setDateReset(value=>value+1);setFilters(EMPTY);setApplied(EMPTY);void load(EMPTY)}
  function exportCsv(){
    downloadCsv(`auditoria_${applied.from}_${applied.to}.csv`,[
      ['Fecha','Módulo','Qué pasó','Cambio de estado','Quién','Rol','Tipo','Referencia','Agente / Detalle','Criticidad','Compañía','Punto','Comentario'],
      ...rows.map(r=>[formatDateTime(r.occurredAt,{keepTimeTogether:false}),MODULE[r.module],actionText(r),change(r),r.actor,role(r.actorRole),r.human?'Humana':'Automática',
        r.reference,r.subject,r.severity?SEVERITY[r.severity]??r.severity:'',r.companyName,r.pointName,r.comment])]);
  }

  const columns:DataTableColumn<AuditRow>[]=[
    {id:'date',header:'Fecha / Hora',sortDirection:'descending',cell:row=>formatDateTime(row.occurredAt)},
    {id:'module',header:'Módulo',cell:row=>MODULE[row.module]},
    {id:'action',header:'Qué pasó',cell:row=><><strong>{actionText(row)}</strong><small>{change(row)}</small></>},
    {id:'actor',header:'Quién',cell:row=><><strong>{row.actor??'—'}</strong><small>{role(row.actorRole)}</small></>},
    {id:'kind',header:'Tipo',cell:row=><span className={`nov-status ${row.human?'confirmed':'discarded'}`}>{row.human?'Humana':'Automática'}</span>},
    {id:'reference',header:'Referencia',cell:row=><><strong>{row.reference??'—'}</strong><small>{[row.subject,row.severity?SEVERITY[row.severity]??row.severity:null].filter(Boolean).join(' · ')}</small></>},
    {id:'location',header:'Compañía / Punto',cell:row=><><strong>{row.companyName??'—'}</strong><small>{row.pointName??''}</small></>},
    {id:'view',header:'Acción',cell:row=><button type="button" className="cj-button cj-button--sm cj-button--secondary audit-view"
      aria-label={`Ver evento ${row.reference??actionText(row)}`} aria-haspopup="dialog"
      onClick={()=>setSelected(row)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>},
  ];

  return <div className="nov-page cj-pilot sup-page">
    <div className="nov-topbar"><div><div className="page-backline">Auditoría</div><h1 id="cj-page-title" tabIndex={-1}>Auditoría de decisiones</h1>
      <p>Quién decidió qué en Sanciones e Incidentes: supervisores, operadores, coordinadores, RRHH y procesos automáticos · Solo lectura</p></div>
      <div className="nov-scope"><ShieldCheck size={16}/>Según el alcance territorial del usuario</div></div>

    <div className="cj-pilot__kpis">
      <Metric icon={<ShieldCheck size={21}/>} label="Eventos" detail="con los filtros aplicados" value={metrics.total} tone="blue"/>
      <Metric icon={<UserCheck size={21}/>} label="Decisiones humanas" detail="supervisor, operador, coordinador, RRHH" value={metrics.human} tone="green"/>
      <Metric icon={<Bot size={21}/>} label="Automáticas" detail="sistema y avisos de RRHH sin responsable" value={metrics.system} tone="amber"/>
      <Metric icon={<Users size={21}/>} label="Personas que decidieron" detail="usuarios distintos" value={metrics.people} tone="teal"/>
    </div>

    <section className="nov-main-card">
      <FilterAccordion id="audit-filters">
        <div className="cj-pilot__filters audit-filters">
          <Field label="Módulo"><SearchableSelect ariaLabel="Módulo" showSearch={false} value={filters.module} onChange={v=>set('module',v as Filters['module'])}
            options={[{value:'',label:'Todos'},{value:'SANCTION',label:'Sanciones'},{value:'INCIDENT',label:'Incidentes'}]}/></Field>
          <Field label="Tipo de decisión"><SearchableSelect ariaLabel="Tipo de decisión" showSearch={false} value={filters.kind} onChange={v=>set('kind',v as Kind)}
            options={[{value:'ALL',label:'Todas'},{value:'HUMAN',label:'Solo humanas'}]}/></Field>
          <Field label="Buscar"><input className="audit-search" value={filters.q} placeholder="Usuario, agente, incidente, punto o comentario" onChange={e=>set('q',e.target.value)}
            onKeyDown={e=>{if(e.key==='Enter')search()}}/></Field>
          <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.from||null} onValueChange={value=>set('from',value??'')}/>
          <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.to||null} onValueChange={value=>set('to',value??'')}/>
        </div>
        <div className="nov-rule-note"><CircleAlert size={15}/><span>Cada aprobación, rechazo, registro, impugnación, resolución de RRHH y decisión de sancionar o no queda aquí con quién la tomó y su rol. Rango máximo: 92 días.</span></div>
        {dateError&&<div className="nov-validation"><AlertTriangle size={16}/>{dateError}</div>}
        <div className="nov-actions"><button type="button" className="primary" disabled={!!dateError||loading} onClick={search}><Search size={16}/>Buscar</button>
          <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
          <button type="button" className="export" onClick={exportCsv} disabled={loading||!rows.length}><Upload size={16}/>Exportar</button></div>
      </FilterAccordion>

      <div className="nov-results-card">
        <div className="nov-results-head"><h3 ref={resultsHeading} tabIndex={-1}>Eventos ({rows.length})</h3><span>Ordenado por <strong>Fecha más reciente</strong></span></div>
        <DataTable caption="Eventos de auditoría" className="audit-results-table" columns={columns}
          rows={pagedRows.items} getRowId={row=>String(row.id)}
          onRowClick={(row,element)=>{element.querySelector<HTMLButtonElement>('.audit-view')?.focus({preventScroll:true});setSelected(row)}}
          loadingMessage={loading&&!rows.length?'Consultando auditoría…':undefined}
          emptyMessage="No hay eventos con los filtros aplicados."
          error={error?.message}
          onRetry={error?.retryable?()=>{resultsHeading.current?.focus();void load(applied)}:undefined}/>
        <TablePagination total={rows.length} page={pagedRows.current} onChange={setPage} size={pageSize} loading={loading} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
      </div>
    </section>

    {selected&&<SidePanel id="audit-event-detail" mode="modal" size="md" title={actionText(selected)} description={`${MODULE[selected.module]} · ${formatDateTime(selected.occurredAt)}`} onClose={()=>setSelected(null)}>
      <div className="nov-detail-stack">
      <div className="nov-edit-grid two">
        <Readonly label="Quién" value={selected.actor??'—'}/>
        <Readonly label="Rol" value={role(selected.actorRole)}/>
        <Readonly label="Tipo de decisión" value={selected.human?'Humana':'Automática'}/>
        <Readonly label="Cambio de estado" value={change(selected)||'—'}/>
        <Readonly label="Referencia" value={selected.reference??'—'}/>
        <Readonly label="Agente / Detalle" value={selected.subject??'—'}/>
        <Readonly label="Criticidad" value={selected.severity?SEVERITY[selected.severity]??selected.severity:'—'}/>
        <Readonly label="Compañía / Punto" value={[selected.companyName,selected.pointName].filter(Boolean).join(' · ')||'—'}/>
      </div>
      <label className="nov-modal-field"><span>Comentario / fundamento</span><textarea readOnly value={selected.comment??'Sin comentario.'}/></label>
      </div>
    </SidePanel>}
  </div>;
}

function Metric({icon,label,detail,value,tone}:{icon:ReactNode;label:string;detail:string;value:number;tone:'blue'|'teal'|'green'|'amber'|'red'}){
  return <article><span className={tone}>{icon}</span><div><small>{label}</small><strong>{value}</strong><em>{detail}</em></div></article>;
}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}
function Readonly({label,value}:{label:string;value:string}){return <label className="nov-modal-field"><span>{label}</span><input readOnly value={value}/></label>}
