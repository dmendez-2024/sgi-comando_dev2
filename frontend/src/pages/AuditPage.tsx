import {useCallback, useEffect, useMemo, useState, type ReactNode} from 'react';
import {AlertTriangle, Bot, ChevronRight, CircleAlert, FilterX, Search, ShieldCheck, Upload, UserCheck, Users, X} from 'lucide-react';
import {api, ApiError} from '../api';
import FilterAccordion from '../components/FilterAccordion';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';
import SearchableSelect from '../components/SearchableSelect';
import {OperationalDrawer} from '../components/OperationalDrawer';
import {downloadCsv} from '../utils/exportCsv';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';

/** Espejo de AuditResource.AuditRow. */
type AuditRow={id:number;occurredAt:string;module:'SANCTION'|'INCIDENT';eventType:string;action:string|null;actor:string|null;
  actorRole:string|null;human:boolean;previousStatus:string|null;resultingStatus:string|null;comment:string|null;entityId:string;
  reference:string|null;subject:string|null;severity:string|null;companyName:string|null;pointName:string|null};
type Kind='ALL'|'HUMAN';
type Filters={module:''|'SANCTION'|'INCIDENT';kind:Kind;from:string;to:string;q:string};

const localDate=(d:Date)=>`${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`;
const today=new Date();const monthAgo=new Date(today);monthAgo.setDate(monthAgo.getDate()-30);
const EMPTY:Filters={module:'',kind:'ALL',from:localDate(monthAgo),to:localDate(today),q:''};
const fmt=(v:string)=>new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(v));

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
  const [applied,setApplied]=useState<Filters>(EMPTY);
  const [rows,setRows]=useState<AuditRow[]>([]);
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState('');
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selected,setSelected]=useState<AuditRow|null>(null);

  const dateError=!filters.from||!filters.to?'Las fechas son obligatorias.':filters.from>filters.to?'La fecha inicial es posterior a la final.':'';

  const load=useCallback(async(f:Filters)=>{
    setLoading(true);setError('');
    try{setRows(await api.auditEvents({module:f.module||undefined,human:f.kind==='HUMAN',from:f.from,to:f.to,q:f.q.trim()||undefined}) as AuditRow[]);setPage(0)}
    catch(e){setRows([]);setError(e instanceof ApiError&&e.status===403?'Su rol no tiene acceso a la Auditoría.'
      :e instanceof ApiError?(()=>{try{return JSON.parse(e.body).message??e.body}catch{return e.body}})():'No fue posible consultar la auditoría.')}
    finally{setLoading(false)}
  },[]);
  useEffect(()=>{void load(EMPTY)},[load]);

  const metrics=useMemo(()=>({total:rows.length,human:rows.filter(r=>r.human).length,
    system:rows.filter(r=>!r.human).length,people:new Set(rows.filter(r=>r.human).map(r=>r.actor)).size}),[rows]);
  const pagedRows=useMemo(()=>pageSlice(rows,page,pageSize),[rows,page,pageSize]);
  const pageRows=pagedRows.items;
  const set=<K extends keyof Filters>(k:K,v:Filters[K])=>setFilters(prev=>({...prev,[k]:v}));
  function search(){if(dateError)return;setApplied(filters);void load(filters)}
  function clear(){setFilters(EMPTY);setApplied(EMPTY);void load(EMPTY)}
  function exportCsv(){
    downloadCsv(`auditoria_${applied.from}_${applied.to}.csv`,[
      ['Fecha','Módulo','Qué pasó','Cambio de estado','Quién','Rol','Tipo','Referencia','Agente / Detalle','Criticidad','Compañía','Punto','Comentario'],
      ...rows.map(r=>[fmt(r.occurredAt),MODULE[r.module],actionText(r),change(r),r.actor,role(r.actorRole),r.human?'Humana':'Automática',
        r.reference,r.subject,r.severity?SEVERITY[r.severity]??r.severity:'',r.companyName,r.pointName,r.comment])]);
  }

  return <div className="nov-page cj-pilot sup-page">
    <div className="nov-topbar"><div><div className="page-backline">Auditoría</div><h2>Auditoría de decisiones</h2>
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
        <div className="cj-pilot__filters">
          <Field label="Módulo"><SearchableSelect ariaLabel="Módulo" showSearch={false} value={filters.module} onChange={v=>set('module',v as Filters['module'])}
            options={[{value:'',label:'Todos'},{value:'SANCTION',label:'Sanciones'},{value:'INCIDENT',label:'Incidentes'}]}/></Field>
          <Field label="Tipo de decisión"><SearchableSelect ariaLabel="Tipo de decisión" showSearch={false} value={filters.kind} onChange={v=>set('kind',v as Kind)}
            options={[{value:'ALL',label:'Todas'},{value:'HUMAN',label:'Solo humanas'}]}/></Field>
          <Field label="Buscar"><input value={filters.q} placeholder="Usuario, agente, incidente, punto o comentario" onChange={e=>set('q',e.target.value)}
            onKeyDown={e=>{if(e.key==='Enter')search()}}/></Field>
          <Field label="Fecha inicio"><input type="date" value={filters.from} onChange={e=>set('from',e.target.value)}/></Field>
          <Field label="Fecha fin"><input type="date" value={filters.to} onChange={e=>set('to',e.target.value)}/></Field>
        </div>
        <div className="nov-rule-note"><CircleAlert size={15}/><span>Cada aprobación, rechazo, registro, impugnación, resolución de RRHH y decisión de sancionar o no queda aquí con quién la tomó y su rol. Rango máximo: 92 días.</span></div>
        {dateError&&<div className="nov-validation"><AlertTriangle size={16}/>{dateError}</div>}
        {error&&<div className="nov-validation"><AlertTriangle size={16}/>{error}</div>}
        <div className="nov-actions"><button type="button" className="primary" disabled={!!dateError||loading} onClick={search}><Search size={16}/>Buscar</button>
          <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
          <button type="button" className="export" onClick={exportCsv} disabled={loading||!rows.length}><Upload size={16}/>Exportar</button></div>
      </FilterAccordion>

      <div className="nov-results-card">
        <div className="nov-results-head"><h3>Eventos ({rows.length})</h3><span>Ordenado por <strong>Fecha más reciente</strong></span></div>
        <div className="nov-table-wrap"><table className="nov-table"><caption className="sr-only">Eventos de auditoría</caption><thead><tr><th>Fecha / Hora</th><th>Módulo</th><th>Qué pasó</th><th>Quién</th><th>Tipo</th>
          <th>Referencia</th><th>Compañía / Punto</th><th></th></tr></thead><tbody>
          {pageRows.map(r=><tr key={r.id} onClick={()=>setSelected(r)}>
            <td>{fmt(r.occurredAt)}</td>
            <td>{MODULE[r.module]}</td>
            <td><strong>{actionText(r)}</strong><small>{change(r)}</small></td>
            <td><strong>{r.actor??'—'}</strong><small>{role(r.actorRole)}</small></td>
            <td><span className={`nov-status ${r.human?'confirmed':'discarded'}`}>{r.human?'Humana':'Automática'}</span></td>
            <td><strong>{r.reference??'—'}</strong><small>{[r.subject,r.severity?SEVERITY[r.severity]??r.severity:null].filter(Boolean).join(' · ')}</small></td>
            <td><strong>{r.companyName??'—'}</strong><small>{r.pointName??''}</small></td>
            <td><button type="button" onClick={e=>{e.stopPropagation();setSelected(r)}}>Ver <ChevronRight size={13}/></button></td>
          </tr>)}
          {!rows.length&&<tr><td colSpan={8} className="empty">{loading?'Consultando auditoría…':'No hay eventos con los filtros aplicados.'}</td></tr>}
        </tbody></table></div>
        <TablePagination total={rows.length} page={pagedRows.current} onChange={setPage} size={pageSize} loading={loading} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
      </div>
    </section>

    {selected&&<OperationalDrawer title={actionText(selected)} subtitle={`${MODULE[selected.module]} · ${fmt(selected.occurredAt)}`} onClose={()=>setSelected(null)}
      footer={<button type="button" className="close" onClick={()=>setSelected(null)}><X size={15}/>Cerrar</button>}>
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
    </OperationalDrawer>}
  </div>;
}

function Metric({icon,label,detail,value,tone}:{icon:ReactNode;label:string;detail:string;value:number;tone:'blue'|'teal'|'green'|'amber'|'red'}){
  return <article><span className={tone}>{icon}</span><div><small>{label}</small><strong>{value}</strong><em>{detail}</em></div></article>;
}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}
function Readonly({label,value}:{label:string;value:string}){return <label className="nov-modal-field"><span>{label}</span><input readOnly value={value}/></label>}
