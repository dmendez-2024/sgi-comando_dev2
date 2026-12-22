import DataTable from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';
import {RecordFields, RecordView} from '../ui/RecordView';
import {RecordCard, RecordCardTimeline} from '../ui/RecordCard';
import {ExecutionSummaryCard} from './ExecutionSummaryCard';
import {DialogSurface} from '../ui/DialogSurface';
import {DateInput} from '../ui/DateInput';
import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {
  AlertTriangle, ClipboardList, Clock3, Gauge, History, Upload,
  FileText, FilterX, RefreshCw, Search, ShieldCheck,
  CarFront, AlertCircle, X, ChevronRight, CheckCircle2, Ban, LayoutList,
  Briefcase, Building2, CalendarDays, Camera, MapPin, UserRound, ScanFace, MessageSquareText
} from 'lucide-react';
import {api, getUser, type UatUser} from '../api';
import {usePostLabel} from '../ui/postLabel';
import {missingText} from '../ui/missing';
import {PhotoEvidenceGallery, ReferenceImageGallery, ReliefInventoryCards, type ReliefInventoryItem} from '../components/PhotoEvidenceGallery';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import PeriodBar from '../components/PeriodBar';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './ConsignasExecution.css';
import {dateFormatter, formatGuayaquilDayMonthTime, formatGuayaquilTime, formatNumber, toGuayaquilDateKey} from '../lib/format';
import {checkpointPhotoIds, observationSummary, PatrolExecutionLog, PatrolProgress, patrolVisint, type CheckpointReview} from './PatrolVisintReview';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import {Tabs} from '../ui/Tabs';
import {TextInput, Textarea} from '../ui/Field';
import {StatusBadge} from '../ui/StatusBadge';
import {defineStatus, type StatusCatalog} from '../ui/statusCatalog';
import {exportCsvInBatches} from '../utils/exportCsv';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import {errorMessage as describeError} from '../lib/errors';
import {EXECUTIONS_REFRESH_MS} from '../ui/timing';
import {managementTone, VISINT_REJECTED_REASON, WITH_OBSERVATION} from './trayStates';
import CaseTraceability from '../components/CaseTraceability';

type ExecutionType='RELIEF'|'PATROL'|'ADHOC';
type ExecutionStatus='IN_PROGRESS'|'COMPLETED'|'OVERDUE'|'PENDING'|'CRITICAL'|'MISSING';
type Priority='LOW'|'MEDIUM'|'HIGH'|'CRITICAL';

type TimelineEvent={id:string;at:string;title:string;detail:string;state:'DONE'|'ACTIVE'|'PENDING'};
type ReviewRequestData={id:string;pointId:string;postId:string;instruction:string;scope:string};
type Execution={
  id:string;
  evidenceEventId?:string;
  photoCount?:number;
  inventoryItems?:ReliefInventoryItem[];
  /** Solo relevos: motivo de «(con obs)» que da el servidor en el detalle. */
  observationReason?:string|null;
  type:ExecutionType;
  code:string;
  name:string;
  client:string;
  company:string;
  companyCode:string;
  city:string;
  point:string;
  post:string;
  responsible:string;
  zone:string;
  region:string;
  status:ExecutionStatus;
  priority:Priority;
  start:string;
  end:string;
  progressCurrent:number;
  progressTotal:number;
  progressUnit:string;
  result:string;
  instruction?:string;
  comment?:string;
  timeline:TimelineEvent[];
  checkpointEvents?:{name?:string;validatedAt?:string}[];
  checkpointReviews?:CheckpointReview[];
  reviewRequest?:ReviewRequestData;
  compliance?:boolean;
  postClosure?:{scheduledEndAt:string;inventoryNotes:string;postCondition:string;consignmentsNotes:string;noveltiesNotes:string;observations:string};
  /** Fila de una tarjeta que no es una ejecución (puesto, turno sin relevo o alerta): sin detalle ni progreso, con su tipo y estado en texto. */
  noDetail?:true;
  /** Relevos vencidos: agente programado y reemplazo por separado, llegada real, estado y cobertura (Gerencia 16/12, consulta 9). */
  overdue?:{postId:string|null;scheduled:string;replacement:string|null;arrivedAt:string|null;state:string;coverage:string};
  typeText?:string;
  statusText?:string;
  /** Estado de ejecución con los nombres de la pizarra (el mismo de la Consola), calculado en el servidor. */
  management?:string|null;
  /** Relevo programado que el Agente todavía no inició: su hora es la de inicio del turno. */
  scheduled?:true;
  /** Patrulla programada que el Agente omitió: no tiene fotografías ni hitos. */
  omitted?:true;
  /** Caso de la Consola (relevo, consigna no cumplida o patrulla omitida): el detalle muestra su mismo «Historial / Trazabilidad». */
  caseId?:string|null;
};
/** Quienes ven el «Historial / Trazabilidad» de la Consola (los roles de su servicio); los demás ven los hitos de la ejecución. */
const CONSOLE_HISTORY:ReadonlySet<UatUser>=new Set<UatUser>(['presidente','ggeneral','dlatam','don','dnacional','dzonal','jregional','coord','asistente','monitor']);
const CONSOLE_TRAY_TYPE:Record<ExecutionType,string>={RELIEF:'Relevo',PATROL:'Patrulla',ADHOC:'Consigna ad hoc'};

type Scope={label:string;companies:string[]|null;region?:string;zone?:string};
type Filters={
  type:'ALL'|ExecutionType;
  query:string;
  company:string;
  client:string;
  city:string;
  point:string;
  post:string;
  status:'ALL'|ExecutionStatus;
  /** Estado de ejecución de la pizarra ('' = todos). */
  management:string;
  responsible:string;
  dateFrom:string;
  dateTo:string;
  /** 'true' = vista operativa: turno actual y el anterior, la misma ventana de la Consola (la calcula el servidor; las fechas no se usan). */
  operative:'true'|'false';
};

const DATA:Execution[]=[
  {id:'e1',type:'RELIEF',code:'REV-2026-0412',name:'Relevo turno diurno',client:'Maersk',company:'Galvarino',companyCode:'GAL',city:'Guayaquil',point:'Portería Principal',post:'Control de Acceso Principal',responsible:'Luis García',zone:'Zona Costa',region:'Costa Sur',status:'IN_PROGRESS',priority:'MEDIUM',start:'2026-09-19T08:00:00',end:'2026-09-19T08:30:00',progressCurrent:2,progressTotal:4,progressUnit:'pasos',result:'2/4 pasos',timeline:[
    {id:'t1',at:'2026-09-19T08:00:00',title:'Llegada del personal entrante',detail:'Luis García · Completado',state:'DONE'},
    {id:'t2',at:'2026-09-19T08:05:00',title:'Entrega de novedades',detail:'Completado',state:'DONE'},
    {id:'t3',at:'2026-09-19T08:15:00',title:'Revisión de instalaciones',detail:'En proceso…',state:'ACTIVE'},
    {id:'t4',at:'2026-09-19T08:30:00',title:'Cierre de relevo',detail:'Pendiente',state:'PENDING'}]},
  {id:'e2',type:'PATROL',code:'PAT-2026-0842',name:'Ronda Centro Comercial',client:'Maersk',company:'Seguridad Integral S.A.',companyCode:'SISA',city:'Guayaquil',point:'Mall del Sol',post:'Patrulla Perimetral',responsible:'Ana Torres',zone:'Zona Costa',region:'Costa Sur',status:'IN_PROGRESS',priority:'MEDIUM',start:'2026-09-19T08:00:00',end:'2026-09-19T16:00:00',progressCurrent:7,progressTotal:10,progressUnit:'hitos',result:'7/10 hitos',timeline:[
    {id:'t1',at:'2026-09-19T08:00:00',title:'Inicio de patrulla',detail:'Patrulla iniciada por Ana Torres',state:'DONE'},
    {id:'t2',at:'2026-09-19T08:15:00',title:'Hito 1 completado',detail:'Acceso principal',state:'DONE'},
    {id:'t3',at:'2026-09-19T11:45:00',title:'GPS validado',detail:'Ubicación dentro del rango permitido',state:'ACTIVE'},
    {id:'t4',at:'2026-09-19T16:00:00',title:'Hitos restantes',detail:'3 pendientes',state:'PENDING'}]},
  {id:'e3',type:'ADHOC',code:'ADH-2026-0127',name:'Verificación de acceso',client:'Contecon',company:'Litoral Custodia',companyCode:'LIT',city:'Guayaquil',point:'Puerta 3',post:'Acceso Vehicular 3',responsible:'Carlos Ruiz',zone:'Zona Costa',region:'Costa Centro',status:'COMPLETED',priority:'HIGH',start:'2026-09-19T11:00:00',end:'2026-09-19T14:00:00',progressCurrent:3,progressTotal:3,progressUnit:'acciones',result:'Con evidencia',timeline:[
    {id:'t1',at:'2026-09-19T11:00:00',title:'Consigna recibida',detail:'Lectura confirmada',state:'DONE'},
    {id:'t2',at:'2026-09-19T11:20:00',title:'Verificación ejecutada',detail:'Acceso validado',state:'DONE'},
    {id:'t3',at:'2026-09-19T11:25:00',title:'Evidencia cargada',detail:'Fotografía registrada',state:'DONE'}]},
  {id:'e4',type:'RELIEF',code:'REV-2026-0411',name:'Relevo turno nocturno',client:'DP World',company:'Galvarino',companyCode:'GAL',city:'Guayaquil',point:'Patio 3',post:'Control Patio 3',responsible:'Miguel Castro',zone:'Zona Costa',region:'Costa Sur',status:'OVERDUE',priority:'HIGH',start:'2026-09-19T06:00:00',end:'2026-09-19T06:30:00',progressCurrent:1,progressTotal:4,progressUnit:'pasos',result:'1/4 pasos',timeline:[
    {id:'t1',at:'2026-09-19T06:00:00',title:'Inicio de relevo',detail:'Registrado',state:'DONE'},
    {id:'t2',at:'2026-09-19T06:30:00',title:'Tiempo objetivo vencido',detail:'Faltan 3 pasos',state:'ACTIVE'}]},
  {id:'e5',type:'PATROL',code:'PAT-2026-0829',name:'Ronda Perimetral',client:'TPG',company:'Seguridad Integral S.A.',companyCode:'SISA',city:'Guayaquil',point:'Báscula',post:'Perímetro Norte',responsible:'Fernanda López',zone:'Zona Costa',region:'Costa Sur',status:'COMPLETED',priority:'MEDIUM',start:'2026-09-19T06:00:00',end:'2026-09-19T14:00:00',progressCurrent:10,progressTotal:10,progressUnit:'hitos',result:'10/10 hitos',timeline:[
    {id:'t1',at:'2026-09-19T06:00:00',title:'Inicio de patrulla',detail:'Completado',state:'DONE'},
    {id:'t2',at:'2026-09-19T13:42:00',title:'Último hito',detail:'Hito 10 validado',state:'DONE'},
    {id:'t3',at:'2026-09-19T13:45:00',title:'Cierre de patrulla',detail:'Completado',state:'DONE'}]},
  {id:'e6',type:'ADHOC',code:'ADH-2026-0126',name:'Apertura de bodega',client:'DHL',company:'Galvarino',companyCode:'GAL',city:'Durán',point:'Bodega 4',post:'Bodega 4',responsible:'Diego Moreira',zone:'Zona Costa',region:'Costa Sur',status:'IN_PROGRESS',priority:'MEDIUM',start:'2026-09-19T09:15:00',end:'2026-09-19T12:00:00',progressCurrent:3,progressTotal:5,progressUnit:'acciones',result:'3/5 acciones',timeline:[
    {id:'t1',at:'2026-09-19T09:15:00',title:'Consigna recibida',detail:'Confirmada por Diego Moreira',state:'DONE'},
    {id:'t2',at:'2026-09-19T09:42:00',title:'Apertura iniciada',detail:'Registro fotográfico cargado',state:'DONE'},
    {id:'t3',at:'2026-09-19T10:05:00',title:'Validación de inventario',detail:'En proceso',state:'ACTIVE'}]},
  {id:'e7',type:'PATROL',code:'PAT-2026-0827',name:'Ronda Zona Norte',client:'MSC',company:'Galvarino',companyCode:'GAL',city:'Guayaquil',point:'Patio B',post:'Patio B · Guardia 1',responsible:'Sofía Ramírez',zone:'Zona Costa',region:'Costa Sur',status:'PENDING',priority:'MEDIUM',start:'2026-09-19T14:00:00',end:'2026-09-19T22:00:00',progressCurrent:0,progressTotal:10,progressUnit:'hitos',result:'0/10 hitos',timeline:[
    {id:'t1',at:'2026-09-19T14:00:00',title:'Inicio programado',detail:'Pendiente de inicio',state:'PENDING'}]},
  {id:'e8',type:'ADHOC',code:'ADH-2026-0125',name:'Revisión de contenedor',client:'Maersk',company:'Galvarino',companyCode:'GAL',city:'Posorja',point:'Patio A',post:'Inspección Patio A',responsible:'Sofía Ramírez',zone:'Zona Costa',region:'Costa Sur',status:'CRITICAL',priority:'CRITICAL',start:'2026-09-19T10:30:00',end:'2026-09-19T13:00:00',progressCurrent:1,progressTotal:3,progressUnit:'acciones',result:'Sin evidencia',timeline:[
    {id:'t1',at:'2026-09-19T10:30:00',title:'Consigna emitida',detail:'Prioridad crítica',state:'DONE'},
    {id:'t2',at:'2026-09-19T10:40:00',title:'Lectura confirmada',detail:'Sofía Ramírez',state:'DONE'},
    {id:'t3',at:'2026-09-19T13:00:00',title:'Evidencia pendiente',detail:'No se cargó evidencia requerida',state:'ACTIVE'}]},
  {id:'e9',type:'RELIEF',code:'REV-2026-0409',name:'Relevo fin de semana',client:'Contecon',company:'Litoral Custodia',companyCode:'LIT',city:'Guayaquil',point:'Puente 1',post:'Control Puente 1',responsible:'Jorge Lima',zone:'Zona Costa',region:'Costa Centro',status:'COMPLETED',priority:'LOW',start:'2026-09-19T06:00:00',end:'2026-09-19T06:30:00',progressCurrent:4,progressTotal:4,progressUnit:'pasos',result:'4/4 pasos',timeline:[{id:'t1',at:'2026-09-19T06:30:00',title:'Relevo completado',detail:'Sin novedades',state:'DONE'}]},
  {id:'e10',type:'PATROL',code:'PAT-2026-0815',name:'Ronda Planta Cuenca',client:'Holcim',company:'Andina Protección',companyCode:'AND',city:'Cuenca',point:'Planta Principal',post:'Patrulla Interna A',responsible:'Jorge Paredes',zone:'Zona Sierra',region:'Austro',status:'IN_PROGRESS',priority:'MEDIUM',start:'2026-09-19T07:00:00',end:'2026-09-19T15:00:00',progressCurrent:5,progressTotal:8,progressUnit:'hitos',result:'5/8 hitos',timeline:[{id:'t1',at:'2026-09-19T07:00:00',title:'Inicio de patrulla',detail:'Planta Principal',state:'DONE'},{id:'t2',at:'2026-09-19T10:25:00',title:'Hito 5 validado',detail:'Sector de despacho',state:'ACTIVE'}]},
  {id:'e11',type:'ADHOC',code:'ADH-2026-0119',name:'Cierre de portón secundario',client:'Holcim',company:'Andina Protección',companyCode:'AND',city:'Cuenca',point:'Portón 2',post:'Portón 2',responsible:'María León',zone:'Zona Sierra',region:'Austro',status:'COMPLETED',priority:'HIGH',start:'2026-09-18T18:00:00',end:'2026-09-18T18:30:00',progressCurrent:2,progressTotal:2,progressUnit:'acciones',result:'Confirmada',timeline:[{id:'t1',at:'2026-09-18T18:05:00',title:'Consigna leída',detail:'Confirmado',state:'DONE'},{id:'t2',at:'2026-09-18T18:22:00',title:'Cierre confirmado',detail:'Evidencia fotográfica cargada',state:'DONE'}]},
  {id:'e12',type:'RELIEF',code:'REV-2026-0398',name:'Relevo turno tarde',client:'Bananera El Oro',company:'Sur Custodia',companyCode:'SUR',city:'Machala',point:'Muelle Sur',post:'Acceso Muelle Sur',responsible:'Pedro Vera',zone:'Zona Costa',region:'Costa Sur',status:'COMPLETED',priority:'LOW',start:'2026-09-18T18:00:00',end:'2026-09-18T18:30:00',progressCurrent:4,progressTotal:4,progressUnit:'pasos',result:'4/4 pasos',timeline:[{id:'t1',at:'2026-09-18T18:30:00',title:'Relevo completado',detail:'Muelle Sur',state:'DONE'}]},
  {id:'e13',type:'PATROL',code:'PAT-2026-0802',name:'Ronda Muelle Sur',client:'Bananera El Oro',company:'Sur Custodia',companyCode:'SUR',city:'Machala',point:'Muelle Sur',post:'Perímetro Muelle Sur',responsible:'Pedro Vera',zone:'Zona Costa',region:'Costa Sur',status:'OVERDUE',priority:'HIGH',start:'2026-09-18T20:00:00',end:'2026-09-19T04:00:00',progressCurrent:4,progressTotal:9,progressUnit:'hitos',result:'4/9 hitos',timeline:[{id:'t1',at:'2026-09-18T20:00:00',title:'Inicio de patrulla',detail:'Muelle Sur',state:'DONE'},{id:'t2',at:'2026-09-19T04:00:00',title:'Ventana vencida',detail:'5 hitos pendientes',state:'ACTIVE'}]},
  {id:'e14',type:'ADHOC',code:'ADH-2026-0108',name:'Revisión de documentos',client:'TPG',company:'Seguridad Integral S.A.',companyCode:'SISA',city:'Guayaquil',point:'Acceso Administrativo',post:'Recepción Administrativa',responsible:'Valeria Molina',zone:'Zona Costa',region:'Costa Sur',status:'PENDING',priority:'LOW',start:'2026-09-19T15:00:00',end:'2026-09-19T16:00:00',progressCurrent:0,progressTotal:2,progressUnit:'acciones',result:'0/2 acciones',timeline:[{id:'t1',at:'2026-09-19T15:00:00',title:'Consigna pendiente',detail:'Aún no ha sido leída',state:'PENDING'}]},
];

const scopeByUser:Record<UatUser,Scope>={
  presidente:{label:'Alcance: nacional / todas las compañías',companies:null},
  ggeneral:{label:'Alcance: nacional / todas las compañías',companies:null},
  dlatam:{label:'Alcance: nacional / todas las compañías',companies:null},
  don:{label:'Alcance: nacional / todas las compañías',companies:null},
  dnacional:{label:'Alcance: nacional / todas las compañías',companies:null},
  dzonal:{label:'Alcance: 4 compañías / Zona Costa',companies:['GAL','SISA','LIT','SUR'],zone:'Zona Costa'},
  jregional:{label:'Alcance: 3 compañías / Región Costa Sur',companies:['GAL','SISA','SUR'],region:'Costa Sur'},
  coord:{label:'Alcance: compañías asociadas',companies:null},
  asistente:{label:'Alcance: compañías asociadas',companies:null},
  supervisor:{label:'Alcance: 1 compañía / Galvarino',companies:['GAL']},
  agente:{label:'Alcance: 1 compañía / Galvarino',companies:['GAL']},
  cliente:{label:'Alcance restringido / solo su operación',companies:['GAL']},
  monitor:{label:'Monitorista',companies:null},
};

const latestDate=new Date();
const operatingDate=toGuayaquilDateKey;
const defaultTo=operatingDate(latestDate);
const daysBefore=(days:number)=>{const day=new Date(latestDate);day.setDate(day.getDate()-days);return operatingDate(day)};
/** Abre en la vista operativa (turno actual y el anterior); el historial se elige con los períodos de abajo. */
const EMPTY_FILTERS:Filters={type:'ALL',query:'',company:'ALL',client:'',city:'',point:'',post:'',status:'ALL',management:'',responsible:'',dateFrom:defaultTo,dateTo:defaultTo,operative:'true'};
type Period='OPERATIVE'|'LAST_7'|'LAST_30'|'CUSTOM';
const PERIODS:{value:Exclude<Period,'CUSTOM'>;label:string}[]=[{value:'OPERATIVE',label:'Operativa'},{value:'LAST_7',label:'7 días'},{value:'LAST_30',label:'30 días'}];
const periodDates=(period:Exclude<Period,'CUSTOM'>)=>period==='OPERATIVE'?{dateFrom:defaultTo,dateTo:defaultTo,operative:'true' as const}
  :{dateFrom:daysBefore(period==='LAST_7'?6:29),dateTo:defaultTo,operative:'false' as const};
const periodOf=(f:Filters):Period=>f.operative==='true'?'OPERATIVE':f.dateTo===defaultTo&&f.dateFrom===daysBefore(6)?'LAST_7':f.dateTo===defaultTo&&f.dateFrom===daysBefore(29)?'LAST_30':'CUSTOM';
const dayLabel=(day:string)=>day.split('-').reverse().join('/');
/** Ventana operativa con la que el servidor calculó el resumen: la pantalla dice exactamente el rango consultado. */
type OperativeWindow={start:string;end:string;zone:string};
const windowLabel=(window:OperativeWindow)=>{
  const hour=dateFormatter('es-EC',{timeZone:window.zone,day:'2-digit',month:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false});
  return {start:hour.format(new Date(window.start)),end:hour.format(new Date(window.end))};
};

const typeLabel=(type:ExecutionType)=>type==='RELIEF'?'Relevo':type==='PATROL'?'Patrulla':'Consigna ad-hoc';
const statusLabel=(status:ExecutionStatus)=>({IN_PROGRESS:'En curso',COMPLETED:'Completada',OVERDUE:'Vencida',PENDING:'Pendiente',CRITICAL:'Crítica',MISSING:'Faltante'}[status]);
const priorityLabel=(priority:Priority)=>({LOW:'Baja',MEDIUM:'Media',HIGH:'Alta',CRITICAL:'Crítica'}[priority]);
const inventoryStatusLabel=(status?:string|null)=>({
  COMPLETE:'Completo',
  REPORTED:'Reportado',
  PENDING_SOURCE:'Pendiente de fuente',
  NOT_REPORTED:'No informado',
  NOT_REQUIRED:'No aplica'
}[String(status??'').trim().toUpperCase()]??'No informado');
const typeClass=(type:ExecutionType)=>type==='RELIEF'?'relief':type==='PATROL'?'patrol':'adhoc';
/** Estado de ejecución con su tono del estándar (StatusBadge, §5.4). */
const EXECUTION_STATUS:StatusCatalog<ExecutionStatus>={IN_PROGRESS:defineStatus('En curso','info'),COMPLETED:defineStatus('Completada','success'),OVERDUE:defineStatus('Vencida','danger'),PENDING:defineStatus('Pendiente','warning'),CRITICAL:defineStatus('Crítica','danger'),MISSING:defineStatus('Faltante','danger')};
const PATROL_EXECUTION_STATUS:StatusCatalog<ExecutionStatus>={...EXECUTION_STATUS,COMPLETED:defineStatus('Finalizada','info')};
const executionStatusLabel=(row:Execution)=>row.type==='PATROL'&&row.status==='COMPLETED'?'Finalizada':statusLabel(row.status);
const executionStatusCatalog=(row:Execution)=>row.type==='PATROL'?PATROL_EXECUTION_STATUS:EXECUTION_STATUS;
/**
 * Estado de ejecución con los nombres de la pizarra, igual que la Consola: Pendiente (consigna propuesta por revisar), En curso,
 * Efectuado, Efectuado parcialmente (patrulla con hitos sin registrar), «(con obs)» con su motivo (observationReason), Tardío y
 * No efectuado (relevo iniciado y no enviado: hasta T+120 y después; patrulla omitida o no ejecutada).
 */
const OBS=(label:string)=>label+WITH_OBSERVATION;
const MANAGEMENT_BY_TYPE:Record<Filters['type'],readonly string[]>={
  ALL:['Pendiente','En curso','Efectuado',OBS('Efectuado'),'Efectuado parcialmente',OBS('Efectuado parcialmente'),'Tardío','No efectuado'],
  RELIEF:['Pendiente','En curso','Efectuado',OBS('Efectuado'),'Tardío','No efectuado'],
  PATROL:['En curso','Efectuado',OBS('Efectuado'),'Efectuado parcialmente',OBS('Efectuado parcialmente'),'No efectuado'],
  ADHOC:['Pendiente','Efectuado',OBS('Efectuado'),'No efectuado'],
};
/** Por qué quedó «(con obs)»: el relevo lo trae del servidor; en patrullas y consignas la única causa es la foto rechazada. */
const observationReason=(row:Execution)=>!row.management?.endsWith(WITH_OBSERVATION)?'':row.type==='RELIEF'?row.observationReason??'':VISINT_REJECTED_REASON;
/** Al cambiar el tipo, un estado que ese tipo no tiene deja de filtrar. */
const fitManagement=(f:Filters):Filters=>f.management&&!MANAGEMENT_BY_TYPE[f.type].includes(f.management)?{...f,management:''}:f;
/** Insignia del estado de ejecución; las filas de tarjeta (puesto o alerta) conservan su texto. */
function ExecutionStateBadge({row}:{row:Execution}){
  if(row.statusText)return <>{row.statusText}</>;
  return row.management?<StatusBadge label={row.management} tone={managementTone(row.management)}/>
    :<StatusBadge status={row.status} catalog={executionStatusCatalog(row)}/>;
}
const typeIcon=(type:ExecutionType)=>type==='RELIEF'?<RefreshCw size={15}/>:type==='PATROL'?<CarFront size={15}/>:<FileText size={15}/>;
// Una patrulla en curso llega con finishedAt vacío: Intl lanza RangeError con fechas inválidas y tumba la pantalla.
const toDate=(value?:string|null)=>{if(!value)return null;const d=new Date(value);return Number.isNaN(d.getTime())?null:d};
const formatDateTime=(value?:string|null)=>{const d=toDate(value);return d?formatGuayaquilDayMonthTime(d):'—'};

const dateOnly=(value:string)=>(value??'').slice(0,10);
const formatTime=(value?:string|null)=>{const d=toDate(value);return d?formatGuayaquilTime(d):'en curso'};
function withinScope(row:Execution,scope:Scope){if(scope.companies&&!scope.companies.includes(row.companyCode))return false;if(scope.zone&&row.zone!==scope.zone)return false;if(scope.region&&row.region!==scope.region)return false;return true}
function unique(values:string[]){return Array.from(new Set(values)).sort((a,b)=>a.localeCompare(b,'es'))}
function initials(value:string){return value.split(' ').filter(Boolean).slice(0,2).map(x=>x[0]).join('').toUpperCase()}
function validateDateRange(dateFrom:string,dateTo:string){
  if(!dateFrom || !dateTo) return 'Debe elegir siempre una fecha de inicio y una fecha de fin.';
  if(dateTo < dateFrom) return 'La fecha fin no puede ser menor que la fecha inicio.';
  let max=`${Number(dateFrom.slice(0,4))+1}${dateFrom.slice(4)}`;
  if(max.endsWith('-02-29'))max=max.slice(0,8)+'28';
  if(dateTo > max) return 'El período consultado no puede ser mayor a 1 año.';
  return '';
}
function reviewRequestToExecution(request:any):Execution{
  const submittedAt=request.submittedAt || new Date().toISOString();
  const timeWindow=request.schedule==='Horario'&&request.startTime&&request.endTime
    ? `${request.startTime}–${request.endTime}`
    : request.schedule || 'Todo el tiempo';
  const priority:Priority=request.priority==='Crítica'?'CRITICAL':request.priority==='Alta'?'HIGH':'MEDIUM';
  return {
    id:`opr-review-${request.id}`,
    reviewRequest:{id:String(request.id),pointId:String(request.pointId),postId:String(request.postId),instruction:request.instruction||'',scope:request.scope||'Punto'},
    evidenceEventId:String(request.id),photoCount:request.hasPhoto?1:0,
    // La foto llega aparte (POST /operator/evidences, CONSIGNMENT_REQUEST); mientras no llegue, el backend la informa como MISSING.
    type:'ADHOC',
    code:`OPR-${String(request.id).slice(0,8).toUpperCase()}`,
    name:request.title,
    client:request.clientName || '—',
    company:request.companyName || '—',
    companyCode:request.companyCode || '',
    city:request.city || '—',
    point:request.pointName || '—',
    post:request.postName || '—',
    responsible:request.submittedBy || 'Operador',
    zone:'', region:'', status:'PENDING', priority,
    start:submittedAt, end:submittedAt,
    progressCurrent:0, progressTotal:1, progressUnit:'revisión',
    result:`Pendiente de revisión · ${timeWindow}`,
    timeline:[{id:`submitted-${request.id}`,at:submittedAt,title:'Consigna recibida desde SGI Operador',detail:request.instruction || 'Pendiente de revisión',state:'PENDING'}]
  };
}
type CheckpointMilestone={name:string;validatedAt?:string;photos:number};
/**
 * Un evento por hito. La bandeja junta el cierre del hito (patrol_checkpoint_execution) con cada foto enviada (task_execution,
 * que se repite cuando VISINT no aprueba): el mismo hito llega varias veces seguidas, porque viene ordenado por hito y hora.
 * Queda la hora de su último registro y cuántas fotos se enviaron.
 */
function checkpointMilestones(events:unknown):CheckpointMilestone[]{
  const out:CheckpointMilestone[]=[];
  if(!Array.isArray(events))return out;
  const time=(value?:string)=>toDate(value)?.getTime()??0;
  for(const event of events as {name?:string;result?:string;validatedAt?:string}[]){
    const name=event.name??'',photo=event.result==='RECEIVED'?1:0,last=out[out.length-1];
    if(last&&last.name===name){
      last.photos+=photo;
      if(time(event.validatedAt)>time(last.validatedAt))last.validatedAt=event.validatedAt;
    }else out.push({name,validatedAt:event.validatedAt,photos:photo});
  }
  return out;
}
function patrolExecutionToExecution(item:any):Execution{
  const completed=Number(item.completedCheckpoints||0),total=Number(item.totalCheckpoints||0);
  const milestones=checkpointMilestones(item.checkpointEvents);
  return {
    id:`patrol-execution-${item.id}`,type:'PATROL',code:item.patrolCode,name:item.patrolName,
    evidenceEventId:String(item.id),
    client:item.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||'—',post:item.postName||'—',responsible:item.submittedBy||'Operador',zone:'',region:'',
    checkpointEvents:milestones,
    checkpointReviews:Array.isArray(item.checkpointReviews)?item.checkpointReviews:undefined,
    // El cierre determina el estado de ejecución; el resultado de los hitos pertenece al cumplimiento.
    status:item.finishedAt?'COMPLETED':'IN_PROGRESS',priority:'MEDIUM',start:item.startedAt,end:item.finishedAt,
    progressCurrent:completed,progressTotal:total,progressUnit:'hitos',result:`${completed}/${total} hitos registrados · ${item.finishedAt?'Finalizada':'Falta finalizar'} · ${item.protocolCode}`,
    timeline:[
      {id:`start-${item.id}`,at:item.startedAt,title:'Inicio de patrulla',detail:`${item.protocolCode} · ${item.protocolName}`,state:'DONE'},
      ...milestones.map((event,index)=>({id:`checkpoint-${item.id}-${index}`,at:event.validatedAt??'',title:`Hito ${index+1} registrado`,
        detail:event.photos>1?`${event.name} · ${event.photos} fotos enviadas`:event.name,state:'DONE' as const})),
      ...(item.finishedAt?[{id:`finish-${item.id}`,at:item.finishedAt,title:'Patrulla finalizada',detail:item.result,state:'DONE' as const}]:[])
    ]
  };
}
function completedConsignmentToExecution(item:any):Execution{
  const at=item.executedAt||item.confirmedAt;
  const priority:Priority=({CRITICAL:'CRITICAL',HIGH:'HIGH',MEDIUM:'MEDIUM',LOW:'LOW'} as Record<string,Priority>)[String(item.priority).toUpperCase()]??'MEDIUM';
  return {
    id:`protocol-compliance-${item.id}`,type:'ADHOC',compliance:true,code:item.code,name:item.title,
    evidenceEventId:String(item.id),photoCount:Number(item.photoCount||0),
    client:item.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||'—',post:item.postName||'—',responsible:item.responsible||item.username||'Operador',zone:'',region:'',
    status:'COMPLETED',priority,start:at,end:item.confirmedAt,progressCurrent:1,progressTotal:1,progressUnit:'consigna',
    result:`Cumplida · ${item.protocolCode}`,
    instruction:item.instruction||'',comment:item.comment||'',
    timeline:[{id:`completed-${item.id}`,at:item.confirmedAt,title:'Cumplimiento registrado',
      detail:`${item.protocolCode} · ${item.protocolName}${item.comment?` · ${item.comment}`:''}`,state:'DONE'}]
  };
}
/** Consigna ad hoc que el Agente marcó no cumplida: en la Consola es «No efectuado» (Incumplimientos). */
function missedConsignmentToExecution(item:any):Execution{
  const at=item.occurredAt;
  const protocol=item.protocolCode?`${item.protocolCode} · ${item.protocolName}`:'';
  return {
    ...completedConsignmentToExecution({...item,executedAt:at,confirmedAt:at}),
    id:`missed-consignment-${item.id}`,status:'MISSING',progressCurrent:0,
    result:item.protocolCode?`No cumplida · ${item.protocolCode}`:'No cumplida',
    timeline:[{id:`missed-${item.id}`,at,title:'Consigna no cumplida',
      detail:[protocol,item.comment].filter(Boolean).join(' · ')||'El Agente la marcó como no cumplida',state:'DONE'}]
  };
}
/** Patrulla programada que el Agente omitió: en la Consola es «No efectuado» (Patrulla omitida). */
function omittedPatrolToExecution(item:any):Execution{
  return {
    id:`omitted-patrol-${item.id}`,type:'PATROL',omitted:true,code:item.code||'PAT',name:item.name||'Patrulla',
    client:item.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||'—',post:item.postName||'—',responsible:item.responsible||'Agente sin ficha',zone:'',region:'',
    status:'MISSING',priority:'HIGH',start:item.windowStart,end:item.windowEnd,progressCurrent:0,progressTotal:0,progressUnit:'hitos',
    result:'Patrulla omitida · no se ejecutó en su horario',
    timeline:[{id:`omitted-${item.id}`,at:item.windowStart,title:'Patrulla programada',
      detail:`Horario ${formatTime(item.windowStart)} – ${formatTime(item.windowEnd)} · el Agente no la ejecutó`,state:'PENDING'}]
  };
}
/**
 * Relevo en dos hitos, como Patrullas: "Inicio del relevo" (RELIEF_STARTED de SGI Operador) y "Relevo finalizado"
 * (RELIEF_SUBMITTED). Sin receivedAt el relevo solo se inició: queda "En curso" con el fin pendiente. Los relevos de apps
 * anteriores no tienen inicio: se usa la ejecución como inicio y la recepción como fin, igual que antes.
 */
function reliefToExecution(item:any):Execution{
  const event=item.event??{};
  const context=item.context??{};
  const finished=Boolean(item.receivedAt);
  const overdue=!finished&&item.status==='OVERDUE';
  const startedAt=item.startedAt||event.executedAt||item.receivedAt;
  const finishedAt=finished?(item.startedAt?(event.executedAt||item.receivedAt):item.receivedAt):'';
  const evidenceCount=Number(item.photoCount||0);
  const unilateral=Boolean(event.unilateral);
  const opening=event.reliefMode==='OPENING_WITHOUT_PREVIOUS_SHIFT';
  const reliefKind=opening?'Inicio sin turno anterior':unilateral?'Relevo unilateral':'Relevo bilateral';
  const finishDetail=finished
    ?[`Finalizado por ${item.submittedBy||'Agente de seguridad'}`,reliefKind,`${evidenceCount} fotografía${evidenceCount===1?'':'s'}`,`Inventario: ${inventoryStatusLabel(item.inventoryStatus)}`].join(' · ')
    :'Pendiente';
  return {
    id:`relief-${item.reliefId}`,evidenceEventId:String(item.reliefId),photoCount:evidenceCount,type:'RELIEF',
    inventoryItems:Array.isArray(item.inventoryReport?.items)?item.inventoryReport.items:[],observationReason:item.observationReason??null,
    code:`REL-${String(item.reliefId).slice(0,8).toUpperCase()}`,name:item.pointName==='Coordinación'?'Relevo de coordinación':'Relevo de puesto',
    client:item.clientName||context.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||context.pointName||'—',post:item.postName||context.postName||'—',
    responsible:item.incomingEmployeeName||context.incomingEmployeeName||item.submittedBy||'Operador',zone:'',region:'',
    // OVERDUE lo decide el servidor: iniciado y sin finalizar pasada la tolerancia de relevo de la Consola.
    status:finished?'COMPLETED':overdue?'OVERDUE':'IN_PROGRESS',priority:overdue?'HIGH':'MEDIUM',start:startedAt,end:finishedAt,
    progressCurrent:finished?2:1,progressTotal:2,progressUnit:'hitos',management:item.management??null,caseId:item.caseId??null,
    result:!finished?(overdue?'Relevo vencido sin finalizar':'Relevo en curso'):opening?'Inicio de puesto sin turno anterior':unilateral?'Relevo unilateral registrado':'Relevo registrado',
    timeline:[
      {id:`start-${item.reliefId}`,at:startedAt,title:'Inicio del relevo',detail:item.postName||context.postName||'Puesto operativo',state:'DONE'},
      {id:`finish-${item.reliefId}`,at:finishedAt,title:'Relevo finalizado',detail:finishDetail,state:finished?'DONE':'PENDING'}
    ]
  };
}
/**
 * Relevo programado (desde T−59) que el Agente todavía no inició: Pendiente hasta T−10, luego Tardío y, pasadas 2 horas de la hora
 * de inicio, No efectuado. Al iniciarlo o enviarlo, su lugar lo toma la fila del relevo iniciado o registrado.
 */
function scheduledReliefToExecution(item:any):Execution{
  const id=String(item.assignmentId);
  return {
    id:`scheduled-relief-${id}`,type:'RELIEF',scheduled:true,code:`REL-${id.slice(0,8).toUpperCase()}`,name:'Relevo de puesto',
    client:item.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||'—',post:item.postName||'—',responsible:item.employeeName||'Agente sin ficha',zone:'',region:'',
    status:(['PENDING','OVERDUE','MISSING'].includes(item.status)?item.status:'PENDING') as ExecutionStatus,priority:item.status==='PENDING'?'MEDIUM':'HIGH',
    start:item.scheduledAt,end:'',progressCurrent:0,progressTotal:2,progressUnit:'hitos',
    result:item.status==='PENDING'?'Relevo programado, sin iniciar':'Sin relevo registrado',
    timeline:[{id:`scheduled-${id}`,at:item.scheduledAt,title:'Hora de inicio del turno',
      detail:item.shiftCode?`Turno ${item.shiftCode} · el Agente aún no inicia el relevo`:'El Agente aún no inicia el relevo',state:'PENDING'}]
  };
}
function postClosureToExecution(item:any):Execution{
  const at=item.confirmedAt;
  return {
    id:`post-closure-${item.id}`,evidenceEventId:String(item.id),type:'RELIEF',code:`REL-${String(item.id).slice(0,8).toUpperCase()}`,
    name:'Cierre de puesto',client:item.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||'—',post:item.postName||'—',responsible:item.employeeName||'Agente de seguridad',zone:'',region:'',
    status:'COMPLETED',priority:'MEDIUM',start:at,end:at,progressCurrent:1,progressTotal:1,progressUnit:'cierre',result:'Cierre sin agente entrante',
    postClosure:{scheduledEndAt:item.scheduledEndAt,inventoryNotes:item.inventoryNotes,postCondition:item.postCondition,
      consignmentsNotes:item.consignmentsNotes,noveltiesNotes:item.noveltiesNotes,observations:item.observations},
    timeline:[{id:`finish-${item.id}`,at,title:'Cierre de puesto finalizado',detail:`Registrado por ${item.employeeName||'Agente de seguridad'} · Sin agente entrante`,state:'DONE'}]
  };
}

type CatalogEntry=Pick<Execution,'company'|'client'|'city'|'point'|'post'|'responsible'>;
type CardId='RELIEF_RUNNING'|'PATROL_RUNNING'|'ADHOC_ACTIVE'|'POSTS'|'RELIEF_OVERDUE'|'CRITICAL';
const CARD_LABELS:Record<CardId,string>={RELIEF_RUNNING:'Relevos en curso',PATROL_RUNNING:'Patrullas en curso',ADHOC_ACTIVE:'Consignas ad-hoc activas',POSTS:'Puestos con registros',RELIEF_OVERDUE:'Relevos vencidos',CRITICAL:'Alertas críticas'};
/** Tarjetas cuyo detalle no es la lista de ejecuciones: una fila por puesto, por turno sin relevo o por alerta. */
const DETAIL_CARDS:readonly string[]=['POSTS','RELIEF_OVERDUE','CRITICAL'];
const ALERT_LABELS:Record<string,string>={COBERTURA:'Sin cobertura confirmada',CONSIGNA:'Consigna crítica vencida',PATRULLAS:'Patrullas consecutivas',PANICO:'Pánico',NOVEDAD:'Novedad crítica',RELIEF:'Relevo vencido',POST:'Puesto'};
type CardRow={id:string;kind:string;postId:string|null;post:string;postCode:string;company:string;client:string;city:string;point:string;responsible:string;at:string;detail:string;
  scheduled?:string;replacement?:string|null;arrivedAt?:string|null;state?:string;coverage?:string};
/** Fila de Puestos con registros, Relevos vencidos o Alertas críticas con las columnas de la tabla de ejecuciones. */
function cardRowToExecution(row:CardRow):Execution{
  const type:ExecutionType=row.kind==='PATRULLAS'?'PATROL':row.kind==='CONSIGNA'?'ADHOC':'RELIEF';
  return {id:row.id,type,typeText:ALERT_LABELS[row.kind]??row.kind,code:row.postCode,name:row.detail,client:row.client,company:row.company,companyCode:'',
    city:row.city,point:row.point,post:row.post,responsible:row.responsible,zone:'',region:'',
    status:row.kind==='POST'?'COMPLETED':row.kind==='RELIEF'?'OVERDUE':'CRITICAL',statusText:row.kind==='POST'?'Con registros':undefined,
    priority:row.kind==='POST'?'LOW':'CRITICAL',start:row.at,end:'',progressCurrent:0,progressTotal:0,progressUnit:'',result:'—',timeline:[],noDetail:true,
    overdue:row.kind==='RELIEF'&&row.state?{postId:row.postId,scheduled:row.scheduled??'—',replacement:row.replacement??null,arrivedAt:row.arrivedAt??null,state:row.state,coverage:row.coverage??'—'}:undefined};
}
/** Columnas del detalle y de la exportación de Relevos vencidos. */
const OVERDUE_HEADER=['Código del puesto','ID del puesto','Cliente','Compañía','Ciudad','Punto','Puesto','Agente programado','Reemplazo','Hora programada','Llegada real','Estado','Cobertura'];
const overdueRow=(r:Execution)=>[r.code,r.overdue?.postId??'',r.client,r.company,r.city,r.point,r.post,r.overdue?.scheduled??'—',r.overdue?.replacement??'—',
  formatDateTime(r.start),r.overdue?.arrivedAt?formatDateTime(r.overdue.arrivedAt):'Sin registro',r.overdue?.state??'',r.overdue?.coverage??''];
type Metrics={reliefRunning:number;reliefOverdue:number;patrolRunning:number;adhocActive:number;critical:number};
const EMPTY_METRICS:Metrics={reliefRunning:0,reliefOverdue:0,patrolRunning:0,adhocActive:0,critical:0};
function coordinatedExecution(item:{source:string;data:any}):Execution{
  const row=(()=>{switch(item.source){
    case 'REVIEW':return reviewRequestToExecution(item.data);
    case 'COMPLIANCE':return completedConsignmentToExecution(item.data);
    case 'PATROL':return patrolExecutionToExecution(item.data);
    case 'RELIEF':return reliefToExecution(item.data);
    case 'CLOSURE':return postClosureToExecution(item.data);
    case 'SCHEDULED':return scheduledReliefToExecution(item.data);
    case 'MISSED_CONSIGNMENT':return missedConsignmentToExecution(item.data);
    case 'OMITTED_PATROL':return omittedPatrolToExecution(item.data);
    default:throw new Error('Fuente de ejecución desconocida.');
  }})();
  return {...row,management:item.data?.management??null,caseId:item.data?.caseId??null};
}

export default function ConsignasExecution({initialCaseId=''}:{initialCaseId?:string}){
  const user=getUser();
  const postLabel=usePostLabel();
  const scope=scopeByUser[user];
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [dateReset,setDateReset]=useState(0);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(EMPTY_FILTERS);
  /** Tarjeta abierta: el listado muestra el conjunto exacto que suma (el resumen no cambia). */
  const [card,setCard]=useState<''|CardId>('');
  const listFilters=useMemo(()=>card?{...appliedFilters,card}:appliedFilters,[appliedFilters,card]);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [inspectorId,setInspectorId]=useState<string|null>(null);
  const [rows,setRows]=useState<Execution[]>([]);
  const detailCard=!!card&&DETAIL_CARDS.includes(card);
  const [total,setTotal]=useState<number|null>(null);
  const [catalog,setCatalog]=useState<CatalogEntry[]>([]);
  const [metrics,setMetrics]=useState<Metrics>(EMPTY_METRICS);
  const [postsWithRecords,setPostsWithRecords]=useState<number|null>(null);
  const [operativeWindow,setOperativeWindow]=useState<OperativeWindow|null>(null);
  const [summaryLoaded,setSummaryLoaded]=useState(false);
  const [summaryWarning,setSummaryWarning]=useState('');
  const [loadWarnings,setLoadWarnings]=useState<string[]>([]);
  const [pendingSources,setPendingSources]=useState<string[]>(['ejecuciones']);
  const [exporting,setExporting]=useState(false);
  const [exportProgress,setExportProgress]=useState('');
  const [refresh,setRefresh]=useState(0);
  const loadRevision=useRef(0);
  const [selectedExecution,setSelectedExecution]=useState<Execution|null>(null);
  const [reliefDetail,setReliefDetail]=useState<Execution|null>(null);
  const [detailLoading,setDetailLoading]=useState(false);
  const [detailError,setDetailError]=useState('');
  const [detailRevision,setDetailRevision]=useState(0);
  const [decision,setDecision]=useState<'APPROVE'|'DISCARD'|null>(null);
  const [protocols,setProtocols]=useState<any[]>([]);
  const [targetProtocolId,setTargetProtocolId]=useState('');
  const [reviewTitle,setReviewTitle]=useState('');
  const [reviewInstruction,setReviewInstruction]=useState('');
  const [reviewComment,setReviewComment]=useState('');
  const [decisionError,setDecisionError]=useState('');
  const [decisionBusy,setDecisionBusy]=useState(false);
  const [actionNotice,setActionNotice]=useState('');

  const refreshExecutions=useCallback(async()=>{setRefresh(value=>value+1)},[]);

  useEffect(()=>{
    const revision=++loadRevision.current;
    setRows([]);setTotal(null);setLoadWarnings([]);
    if(validateDateRange(appliedFilters.dateFrom,appliedFilters.dateTo)){setPendingSources([]);return;}
    setPendingSources(['ejecuciones']);
    const request=detailCard
      ?api.consignmentExecutionsCard(card,appliedFilters,page,pageSize)
      :api.consignmentExecutions(listFilters,page,pageSize);
    void request.then(result=>{
      if(revision!==loadRevision.current)return;
      const lastPage=Math.max(0,Math.ceil(result.total/pageSize)-1);
      if(page>lastPage){setPage(lastPage);return;}
      setRows(detailCard?(result.items as CardRow[]).map(cardRowToExecution):result.items.map(coordinatedExecution));
      setTotal(result.total);
    }).catch(error=>{
      if(revision===loadRevision.current)setLoadWarnings([apiMessage(error,'No fue posible consultar las ejecuciones. El total no está disponible.')]);
    }).finally(()=>{if(revision===loadRevision.current)setPendingSources([])});
    return ()=>{++loadRevision.current};
  },[user,listFilters,detailCard,card,appliedFilters.dateFrom,appliedFilters.dateTo,page,pageSize,refresh]);

  useEffect(()=>{
    let current=true;
    // El catálogo solo depende del período: se conserva mientras cambian los demás filtros para que las listas no se vacíen.
    setSummaryLoaded(false);setPostsWithRecords(null);setSummaryWarning('');
    if(validateDateRange(appliedFilters.dateFrom,appliedFilters.dateTo))return ()=>{current=false};
    void api.consignmentExecutionsSummary(appliedFilters).then(result=>{
      if(current){setCatalog(result.catalog);setMetrics(result.metrics);setPostsWithRecords(result.postsWithRecords);setOperativeWindow(result.operativeWindow??null);setSummaryLoaded(true);}
    }).catch(error=>{if(current){setOperativeWindow(null);setSummaryWarning(apiMessage(error,'No fue posible cargar el resumen completo ni los catálogos.'))}});
    return ()=>{current=false};
  },[user,refresh,appliedFilters]);

  /** Una carga o una exportación en curso pausa el refresco: no se piden dos veces los mismos datos. */
  const refreshPaused=useRef(false);
  /** Sube en cada refresco con el detalle abierto: el historial de la Consola se vuelve a pedir al mismo ritmo. */
  const [historyRevision,setHistoryRevision]=useState(0);
  useEffect(()=>{refreshPaused.current=pendingSources.length>0||exporting},[pendingSources,exporting]);
  // Refresco silencioso: a diferencia de la carga normal, no vacía la tabla ni el detalle mientras llega la respuesta.
  // Con una revisión de consigna en curso el detalle no se toca, para no cambiar lo que se está decidiendo.
  useEffect(()=>{
    if(validateDateRange(appliedFilters.dateFrom,appliedFilters.dateTo))return;
    let current=true;
    const timer=window.setInterval(()=>{
      if(document.visibilityState!=='visible'||refreshPaused.current)return;
      const revision=loadRevision.current;
      const request=detailCard
        ?api.consignmentExecutionsCard(card,appliedFilters,page,pageSize)
        :api.consignmentExecutions(listFilters,page,pageSize);
      void request.then(result=>{
        if(!current||revision!==loadRevision.current)return;
        const lastPage=Math.max(0,Math.ceil(result.total/pageSize)-1);
        if(page>lastPage){setPage(lastPage);return;}
        setRows(detailCard?(result.items as CardRow[]).map(cardRowToExecution):result.items.map(coordinatedExecution));
        setTotal(result.total);
      }).catch(()=>{});
      void api.consignmentExecutionsSummary(appliedFilters).then(result=>{
        if(current){setCatalog(result.catalog);setMetrics(result.metrics);setPostsWithRecords(result.postsWithRecords);setOperativeWindow(result.operativeWindow??null);}
      }).catch(()=>{});
      if(!inspectorId||decision)return;
      setHistoryRevision(value=>value+1);
      if(inspectorId.startsWith('relief-'))void api.consignmentRelief(inspectorId.slice('relief-'.length)).then(item=>{if(current)setReliefDetail(reliefToExecution(item))}).catch(()=>{});
      else void api.consignmentExecution(inspectorId).then(item=>{if(current)setSelectedExecution(coordinatedExecution(item))}).catch(()=>{});
    },EXECUTIONS_REFRESH_MS);
    return ()=>{current=false;window.clearInterval(timer)};
  },[user,listFilters,detailCard,card,appliedFilters,page,pageSize,inspectorId,decision]);

  useEffect(()=>{
    const executionId=initialCaseId.startsWith('patrol:')
      ?`patrol-execution-${initialCaseId.slice('patrol:'.length)}`
      :initialCaseId;
    setInspectorId(executionId||null);
  },[initialCaseId,user]);
  useEffect(()=>{
    let current=true;
    setSelectedExecution(null);
    if(inspectorId&&!inspectorId.startsWith('relief-')){
      void api.consignmentExecution(inspectorId).then(item=>{if(current)setSelectedExecution(coordinatedExecution(item))})
        .catch(error=>{if(current)setDetailError(apiMessage(error,'No fue posible cargar el detalle de ejecución.'))});
    }
    return ()=>{current=false};
  },[inspectorId,user,detailRevision]);

  useEffect(()=>{
    let current=true;
    setReliefDetail(null);setDetailError('');setDetailLoading(false);
    if(inspectorId?.startsWith('relief-')){
      setDetailLoading(true);
      void api.consignmentRelief(inspectorId.slice('relief-'.length)).then(item=>{
        if(current)setReliefDetail(reliefToExecution(item));
      }).catch(error=>{if(current)setDetailError(apiMessage(error,'No fue posible cargar el detalle del relevo.'))})
        .finally(()=>{if(current)setDetailLoading(false)});
    }
    return ()=>{current=false};
  },[inspectorId,user,detailRevision]);

  // Catálogos completos del alcance; no dependen de los elementos de la página.
  const companies=useMemo(()=>unique(catalog.map(x=>x.company)),[catalog]);
  const cities=useMemo(()=>unique(catalog.map(x=>x.city)),[catalog]);
  const clients=useMemo(()=>unique(catalog.map(x=>x.client)),[catalog]);
  const points=useMemo(()=>filters.client ? unique(catalog.filter(x=>(filters.company==='ALL'||x.company===filters.company)&&x.client===filters.client).map(x=>x.point)) : [],[catalog,filters.company,filters.client]);
  const posts=useMemo(()=>filters.point ? unique(catalog.filter(x=>(filters.company==='ALL'||x.company===filters.company)&&x.client===filters.client&&x.point===filters.point).map(x=>x.post)) : [],[catalog,filters.company,filters.client,filters.point]);
  const responsibles=useMemo(()=>filters.company!=='ALL' ? unique(catalog.filter(x=>x.company===filters.company).map(x=>x.responsible)) : [],[catalog,filters.company]);
  const dateError=useMemo(()=>validateDateRange(filters.dateFrom,filters.dateTo),[filters.dateFrom,filters.dateTo]);
  const inspected=(reliefDetail?.id===inspectorId?reliefDetail:null)??(selectedExecution?.id===inspectorId?selectedExecution:null)??rows.find(x=>x.id===inspectorId)??null;
  // Relevo solo iniciado: todavía no tiene fotos, inventario ni fotos de referencia que mostrar.
  // Relevo sin finalizar (en curso o vencido): todavía no tiene fotos ni inventario.
  const reliefInProgress=inspected?.type==='RELIEF'&&(!!inspected.scheduled||inspected.status==='IN_PROGRESS'||inspected.status==='OVERDUE');
  /** Fotos que ya se ven junto a cada hito en «VISINT y observaciones por hito»: las galerías sueltas no las repiten. */
  const shownPhotos=checkpointPhotoIds(inspected?.checkpointReviews??[]);
  // Patrulla con hitos registrados: progreso por pasos y «Registro de ejecución» con las fotos, como en la diapositiva 47.
  const progressPercent=inspected?Math.round(inspected.progressCurrent/Math.max(inspected.progressTotal,1)*100):0;
  const patrolLog=inspected?.type==='PATROL'&&!!inspected.checkpointReviews?.length;
  const timelineEdge=(prefix:string)=>{const event=inspected?.timeline.find(item=>item.id.startsWith(prefix));return event?{at:event.at,detail:event.detail}:null};

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  /** Cambiar una fecha a mano pasa a un período personalizado, por días de calendario. */
  function setDate(key:'dateFrom'|'dateTo',value:string){setFilters(prev=>({...prev,[key]:value,operative:'false'}))}
  /** Los períodos predefinidos se aplican al instante; el resto de los filtros aplicados se conserva. */
  function applyPeriod(period:Exclude<Period,'CUSTOM'>){
    const dates=periodDates(period);
    setDateReset(value=>value+1);setFilters(prev=>({...prev,...dates}));setAppliedFilters(prev=>({...prev,...dates}));setPage(0);
  }
  function openCard(next:CardId){setCard(current=>current===next?'':next);setPage(0)}
  function selectType(type:Filters['type']){setCard('');setFilters(prev=>fitManagement({...prev,type}));setAppliedFilters(previous=>fitManagement({...previous,type}));setPage(0)}
  function openInspector(row:Execution){setInspectorId(row.id)}
  function closeInspector(){setInspectorId(null);setDecision(null);setDecisionError('')}
  const canReview=(user==='coord'||user==='asistente');
  async function beginApprove(){
    if(!inspected?.reviewRequest)return;setDecisionError('');setReviewTitle(inspected.name);setReviewInstruction(inspected.reviewRequest.instruction);setReviewComment('');setDecision('APPROVE');
    try{const list=await api.consignmentProtocols(inspected.reviewRequest.pointId);setProtocols(list);const preferred=list.find((p:any)=>p.status==='BORRADOR')??list[0];setTargetProtocolId(preferred?.id??'');}
    catch(e){setProtocols([]);setTargetProtocolId('');setDecisionError(apiMessage(e,'No fue posible consultar los protocolos del punto.'));}
  }
  function beginDiscard(){setDecisionError('');setReviewComment('');setDecision('DISCARD')}
  async function approveReview(){
    if(!inspected?.reviewRequest||!targetProtocolId)return;setDecisionBusy(true);setDecisionError('');
    try{const result=await api.approveConsignmentReview(inspected.reviewRequest.id,{protocolId:targetProtocolId,title:reviewTitle,instruction:reviewInstruction,comment:reviewComment});setActionNotice(result.message);closeInspector();await refreshExecutions();}
    catch(e){setDecisionError(apiMessage(e,'No fue posible aprobar la propuesta.'));}finally{setDecisionBusy(false)}
  }
  async function discardReview(){
    if(!inspected?.reviewRequest||!reviewComment.trim())return;setDecisionBusy(true);setDecisionError('');
    try{const result=await api.discardConsignmentReview(inspected.reviewRequest.id,reviewComment);setActionNotice(result.message);closeInspector();await refreshExecutions();}
    catch(e){setDecisionError(apiMessage(e,'No fue posible rechazar la consigna.'));}finally{setDecisionBusy(false)}
  }
  function clear(){setCard('');setDateReset(value=>value+1);setFilters(EMPTY_FILTERS);setAppliedFilters(EMPTY_FILTERS);setPage(0)}
  function setClient(value:string){setFilters(prev=>({...prev,client:value,point:'',post:''}))}
  function setPoint(value:string){setFilters(prev=>({...prev,point:value,post:''}))}
  function setCompany(value:string){setFilters(prev=>({...prev,company:value,point:'',post:'',responsible:''}))}
  async function exportCsv(){
    if(exporting||total===null)return;
    setExporting(true);setActionNotice('');setExportProgress('');
    // El total es el del listado con los mismos filtros; la exportación se pide por bloques en el mismo orden.
    const expected=total;
    const baseHeader=['Tipo','Código','Nombre / Descripción','Cliente','Compañía','Ciudad','Punto','Puesto','Responsable','Inicio','Fin','Estado de ejecución','Progreso'];
    const overdue=card==='RELIEF_OVERDUE';
    const header=overdue?OVERDUE_HEADER:baseHeader;
    const toRows=(r:Execution)=>overdue?[overdueRow(r)]:[[r.typeText??typeLabel(r.type),r.code,r.name,r.client,r.company,r.city,r.point,r.post,r.responsible,formatDateTime(r.start),formatDateTime(r.end),r.statusText??r.management??executionStatusLabel(r),r.result]];
    const onProgress=(done:number,all:number)=>setExportProgress(`${formatNumber(done)} de ${formatNumber(all)}`);
    try{
      if(detailCard){
        const result=await exportCsvInBatches<Execution>({
          filename:`consignas_${card.toLowerCase()}.csv`,header,idOf:r=>r.id,toRows,onProgress,batchSize:100,
          fetchPage:(offset,limit)=>api.consignmentExecutionsCard(card,appliedFilters,Math.floor(offset/limit),limit).then(page=>({items:(page.items as CardRow[]).map(cardRowToExecution),total:expected})),
        });
        if(result.truncated)setActionNotice(`Se exportaron ${formatNumber(result.exported)} de ${formatNumber(result.total)} filas (máximo por archivo).`);
        return;
      }
      const result=await exportCsvInBatches<Execution>({
        filename:'consignas_ejecuciones.csv',header,idOf:r=>r.id,toRows,onProgress,
        fetchPage:(offset,limit)=>api.consignmentExecutionsExport(listFilters,offset,limit).then(items=>({items:items.map(coordinatedExecution),total:expected})),
      });
      if(result.truncated)setActionNotice(`Se exportaron las ${formatNumber(result.exported)} ejecuciones más recientes de ${formatNumber(result.total)} (máximo por archivo). Acote las fechas o los filtros para exportar el resto.`);
    }catch(error){setActionNotice(apiMessage(error,'No fue posible exportar los resultados completos.'));}
    finally{setExporting(false);setExportProgress('');}
  }

  const operativeHours=operativeWindow?windowLabel(operativeWindow):null;

  return <div className="cns-page nov-page cj-pilot">
    <div className="cns-topbar nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Consignas</h1><p>Estado de ejecución de relevos, patrullas y consignas operativas</p></div><div className="cns-scope nov-scope"><ShieldCheck size={16}/>{scope.label}</div></div>

    <PeriodBar value={periodOf(appliedFilters)} onChange={applyPeriod} note={appliedFilters.operative==='true'
        ?`Vista operativa: turno actual y las 12 h anteriores${operativeHours?` (${operativeHours.start} a ${operativeHours.end})`:''}.`
        :`Histórico: ${dayLabel(appliedFilters.dateFrom)} – ${dayLabel(appliedFilters.dateTo)}.`}/>

    <KpiGrid label="Indicadores de consignas">
      <KpiCard icon={ShieldCheck} label="Puestos con registros" value={postsWithRecords==null?'—':formatNumber(postsWithRecords)} detail="En el alcance visible" tone="info" className={card==='POSTS'?'is-selected':undefined} onClick={()=>openCard('POSTS')}/>
      <KpiCard icon={RefreshCw} label="Relevos en curso" value={summaryLoaded?formatNumber(metrics.reliefRunning):'—'} detail="En ejecución" tone="info" className={card==='RELIEF_RUNNING'?'is-selected':undefined} onClick={()=>openCard('RELIEF_RUNNING')}/>
      <KpiCard icon={Clock3} label="Relevos vencidos" value={summaryLoaded?formatNumber(metrics.reliefOverdue):'—'} detail="Requieren atención" tone="danger" className={card==='RELIEF_OVERDUE'?'is-selected':undefined} onClick={()=>openCard('RELIEF_OVERDUE')}/>
      <KpiCard icon={CarFront} label="Patrullas en curso" value={summaryLoaded?formatNumber(metrics.patrolRunning):'—'} detail="En ejecución" tone="success" className={card==='PATROL_RUNNING'?'is-selected':undefined} onClick={()=>openCard('PATROL_RUNNING')}/>
      <KpiCard icon={ClipboardList} label="Consignas ad-hoc activas" value={summaryLoaded?formatNumber(metrics.adhocActive):'—'} detail="Pendientes / en curso" tone="accent" className={card==='ADHOC_ACTIVE'?'is-selected':undefined} onClick={()=>openCard('ADHOC_ACTIVE')}/>
      <KpiCard icon={AlertTriangle} label="Alertas críticas" value={summaryLoaded?formatNumber(metrics.critical):'—'} detail="Requieren acción inmediata" tone="danger" className={card==='CRITICAL'?'is-selected':undefined} onClick={()=>openCard('CRITICAL')}/>
    </KpiGrid>
    <div className="cns-layout">
      <section className="cns-main-card nov-main-card nov-tabs-end">
        <div className="cns-card-head"><div className="cns-title"><Search size={20}/><h3>Búsqueda de consignas</h3></div></div>
        <Tabs label="Tipo de consigna" value={appliedFilters.type} onChange={selectType}
          items={[{value:'ALL',label:'Todos',icon:<LayoutList size={14}/>},{value:'RELIEF',label:'Relevos',icon:<RefreshCw size={14}/>},{value:'PATROL',label:'Patrullas',icon:<CarFront size={14}/>},{value:'ADHOC',label:'Consignas ad-hoc',icon:<ClipboardList size={14}/>}]}>
        <FilterAccordion id="cns-search-filters">
          <TextInput label="Buscar consignas" hideLabel startIcon={Search} value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por código, nombre, cliente, punto, responsable…"/>
          <div className="cj-pilot__filters">
            <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cities.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={setCompany} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companies.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={setClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clients.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={setPoint} disabled={!filters.client} searchPlaceholder="Buscar punto…" options={[{value:'',label:filters.client?'Todos':'Seleccione un cliente primero'},...points.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.post} onChange={value=>set('post',value)} disabled={!filters.point} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.point?'Todos':'Seleccione un punto primero'},...posts.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Tipo de consigna"><SearchableSelect ariaLabel="Tipo de consigna" showSearch={false} value={filters.type} onChange={value=>setFilters(prev=>fitManagement({...prev,type:value as Filters['type']}))} options={[{"value":"ALL","label":"Todos"},{"value":"RELIEF","label":"Relevos"},{"value":"PATROL","label":"Patrullas"},{"value":"ADHOC","label":"Consignas ad-hoc"}]}/></Field>
            <Field label="Estado de ejecución"><SearchableSelect ariaLabel="Estado de ejecución" showSearch={false} value={filters.management} onChange={value=>set('management',value)}
              options={[{value:'',label:'Todos'},...MANAGEMENT_BY_TYPE[filters.type].map(value=>({value,label:value}))]}/></Field>
            <Field label="Responsable"><SearchableSelect ariaLabel="Responsable" value={filters.responsible} onChange={value=>set('responsible',value)} disabled={filters.company==='ALL'} searchPlaceholder="Buscar responsable…" options={[{value:'',label:filters.company!=='ALL'?'Todos':'Seleccione una compañía primero'},...responsibles.map(x=>({value:x,label:x}))]}/></Field>
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.dateFrom||null} onValueChange={value=>setDate('dateFrom',value??'')}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.dateTo||null} onValueChange={value=>setDate('dateTo',value??'')}/>
          </div>
          {dateError && <div className="cns-validation-error"><AlertTriangle size={16}/><span>{dateError}</span></div>}
          {actionNotice&&<div className="cns-action-notice"><CheckCircle2 size={16}/><span>{actionNotice}</span><button type="button" onClick={()=>setActionNotice('')} aria-label="Cerrar mensaje"><X size={14}/></button></div>}
          {summaryWarning&&<div role="alert" className="cns-validation-error"><AlertTriangle size={16}/><span>{summaryWarning}</span><button type="button" onClick={()=>void refreshExecutions()}>Reintentar</button></div>}
          {loadWarnings.map(message=><div className="cns-validation-error" key={message}><AlertTriangle size={16}/><span>{message}</span></div>)}
          {pendingSources.length>0&&<div role="status" className="cns-rules-note">Cargando {pendingSources.join(', ')}… El total se mostrará al terminar la consulta.</div>}
          <div className="cns-search-actions nov-actions"><button type="button" className="primary" disabled={!!dateError||pendingSources.length>0} onClick={()=>{setCard('');setAppliedFilters({...filters});setPage(0);void refreshExecutions()}}><Search size={16}/>Buscar</button><button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button><div className="cns-rules-note"><AlertCircle size={15}/><span>{filters.operative==='true'&&operativeHours?<>Vista operativa: se consulta del <strong>{operativeHours.start}</strong> al <strong>{operativeHours.end}</strong>. Al cambiar una fecha se consultan días completos. </>:null}Fechas obligatorias · rango máximo de 1 año</span></div><button type="button" className="export" onClick={()=>void exportCsv()} disabled={!!dateError || !total||pendingSources.length>0||exporting}><Upload size={16}/>{exporting?`Exportando${exportProgress?` ${exportProgress}`:''}…`:'Exportar'}</button></div>
        </FilterAccordion>

        <div className="cns-results-card nov-results-card"><div className="cns-results-head nov-results-head"><h3>{card?`Ejecuciones · ${CARD_LABELS[card]}`:'Ejecuciones'} ({total??'—'})</h3><div>Ordenar por: <strong>Fecha más reciente</strong></div></div>
        <div className="cns-table-wrap nov-table-wrap"><DataTable caption={card?CARD_LABELS[card]:'Ejecuciones de consignas'} className="cns-table nov-table"
          rows={rows} getRowId={row => row.id}
          emptyMessage={pendingSources.length?'Cargando ejecuciones…':loadWarnings.length?'Consulta no disponible. Vuelva a buscar para reintentar.':dateError?'Corrija el rango de fechas para consultar resultados.':card?'No hay casos en esta tarjeta con los filtros aplicados.':'No se encontraron ejecuciones con los filtros aplicados.'}
          onRowClick={(row, element) => { if(row.noDetail)return; element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); openInspector(row); }}
          columns={card==='RELIEF_OVERDUE'?[
            {id: "postCode", header: "Puesto", cell: row => <><strong>{row.code}</strong><small>ID {row.overdue?.postId??'—'}</small></>},
            {id: "client", header: "Cliente / Compañía", cell: row => <><strong>{row.client}</strong><small>{row.company}</small></>},
            {id: "point", header: "Punto / Puesto", cell: row => <><strong>{row.point}</strong><small>{missingText(postLabel({post:row.post,point:row.point,client:row.client}),'Sin Puesto')}</small></>},
            {id: "scheduled", header: "Agente programado", cell: row => row.overdue?.scheduled??'—'},
            {id: "replacement", header: "Reemplazo", cell: row => row.overdue?.replacement??'—'},
            {id: "time", header: "Hora programada", cell: row => formatDateTime(row.start)},
            {id: "arrived", header: "Llegada real", cell: row => row.overdue?.arrivedAt?formatDateTime(row.overdue.arrivedAt):'Sin registro'},
            {id: "status", header: "Estado", cell: row => <StatusBadge label={row.overdue?.state??'—'} tone={row.overdue?.state==='No efectuado'?'danger':'warning'}/>},
            {id: "coverage", header: "Cobertura", cell: row => row.overdue?.coverage??'—'},
          ]:[
            {id: "type", header: "Tipo", cell: row => <span className={`cns-type ${typeClass(row.type)}`}>{typeIcon(row.type)}{row.typeText??typeLabel(row.type)}</span>},
            {id: "code", header: "Código", cell: row => row.code},
            {id: "title", header: "Nombre / Descripción", className: "cns-col-title", cell: row => <><strong>{row.name}</strong><small>{row.company}</small></>},
            {id: "client", header: "Cliente", cell: row => row.client},
            {id: "point", header: "Punto / Puesto", cell: row => <><strong>{row.point}</strong><small>{missingText(postLabel({post:row.post,point:row.point,client:row.client}),'Sin Puesto')}</small></>},
            {id: "owner", header: "Responsable", cell: row => row.responsible},
            {id: "time", header: "Ventana / Hora", cell: row => row.noDetail?formatDateTime(row.start):row.scheduled?<>{formatDateTime(row.start)}<small>Hora de inicio del turno</small></>:<>{formatDateTime(row.start)} – {formatTime(row.end)}</>},
            {id: "status", header: "Estado de ejecución", cell: row => <ExecutionStateBadge row={row}/>},
            {id: "progress", header: "Resultado / Progreso", className: "cns-col-progress", cell: row => { if(row.noDetail)return '—'; const pct=Math.round((row.progressCurrent/Math.max(row.progressTotal,1))*100); return <div className="cns-progress-cell"><span>{row.result}</span><div><i style={{width:`${pct}%`}}/></div></div>; }},
            {id: "view", header: "Detalle", className: "cns-col-view", cell: row => row.noDetail?<span title="Sin detalle de ejecución">—</span>:<button type="button" onClick={e=>{e.stopPropagation();openInspector(row)}}>Ver <ChevronRight size={13}/></button>}
          ]}/></div><TablePagination total={total??0} page={page} loading={pendingSources.length>0} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/></div>
        </Tabs>
      </section>


    </div>

    {inspectorId&&!inspected&&<div role="status" className="cns-validation-error"><span>{detailError||'Cargando detalle de ejecución…'}</span>{detailError&&<button type="button" onClick={()=>setDetailRevision(value=>value+1)}>Reintentar</button>}<button type="button" onClick={closeInspector}>Cerrar</button></div>}
    {inspected&&<SidePanel id="cns-execution-detail" className="cns-detail-layer" mode="modal" size="lg" title="Detalle de ejecución"
      description={`${inspected.code} · ${typeLabel(inspected.type)}${inspected.reviewRequest?' · Pendiente de revisión':' · Solo lectura'}`}
      onClose={closeInspector}
      actions={canReview&&inspected.reviewRequest&&<>
        <button type="button" className="cj-side-panel__danger" onClick={beginDiscard}><Ban size={15} aria-hidden="true"/>Rechazar consigna</button>
        <button type="button" className="cj-side-panel__primary" onClick={()=>void beginApprove()}><CheckCircle2 size={15} aria-hidden="true"/>Aprobar e incorporar</button>
      </>}>
        <RecordView className="cns-inspector-body cj-record-cards">
          {/* Cabecera como en la diapositiva 47: tarjeta con el tipo y el estado, y los datos en dos columnas. */}
          <ExecutionSummaryCard type={typeLabel(inspected.type)} typeIcon={typeIcon(inspected.type)} title={inspected.name}
            status={<ExecutionStateBadge row={inspected}/>}
            left={[
              {icon:Building2,label:'Cliente',value:inspected.client||'—'},
              {icon:MapPin,label:'Ciudad',value:inspected.city||'—'},
              {icon:MapPin,label:'Puesto',value:missingText(postLabel({post:inspected.post,point:inspected.point,client:inspected.client}),'Sin Puesto')},
              {icon:CalendarDays,label:inspected.compliance?'Ejecución':inspected.scheduled?'Inicio del turno':'Inicio',value:formatDateTime(inspected.start)},
              {icon:AlertCircle,label:'Prioridad',value:priorityLabel(inspected.priority),tone:inspected.priority==='CRITICAL'||inspected.priority==='HIGH'?'danger':'info'},
            ]}
            right={[
              {icon:Briefcase,label:'Compañía',value:inspected.company||'—'},
              {icon:MapPin,label:'Punto',value:inspected.point||'—'},
              {icon:UserRound,label:'Responsable',value:inspected.responsible||'—'},
              !inspected.scheduled&&{icon:Clock3,label:inspected.compliance?'Registro recibido':'Fin',value:formatDateTime(inspected.end)},
              {icon:ClipboardList,label:'Resultado',value:inspected.result||'—',tone:inspected.result?(inspected.management?managementTone(inspected.management):'neutral'):undefined},
            ]}
            wide={[
              !!observationReason(inspected)&&{icon:AlertTriangle,label:'Motivo de la observación',value:observationReason(inspected)},
              inspected.checkpointReviews&&{icon:ScanFace,label:'Cumplimiento VISINT',value:<StatusBadge {...patrolVisint(inspected.checkpointReviews)}/>},
              inspected.checkpointReviews&&{icon:MessageSquareText,label:'Observación del agente',value:observationSummary(inspected.checkpointReviews)},
              inspected.compliance&&{icon:FileText,label:'Instrucción',value:inspected.instruction||'—'},
              inspected.compliance&&{icon:FileText,label:'Observación del agente',value:inspected.comment||'Sin observación'},
            ]}/>
          {patrolLog&&<PatrolProgress reviews={inspected.checkpointReviews!} total={inspected.progressTotal}/>}
          {!inspected.compliance&&!patrolLog&&<RecordCard icon={Gauge} title={`Progreso ${inspected.type==='RELIEF'?'del relevo':inspected.type==='PATROL'?'de hitos':'de acciones'}`} count={`${inspected.progressCurrent}/${inspected.progressTotal}`}>
            <div className="cns-progress-bar"><div><i style={{width:`${progressPercent}%`}}/></div><span>{progressPercent}% {inspected.type==='PATROL'?'registrados':'completado'}</span></div>
          </RecordCard>}
          {patrolLog&&<PatrolExecutionLog key={inspected.id} reviews={inspected.checkpointReviews!} eventId={inspected.evidenceEventId}
            start={timelineEdge('start-')} finish={timelineEdge('finish-')}/>}
          {inspected.postClosure&&<RecordCard><RecordFields items={[
            {icon:CalendarDays,label:'Fin programado',value:formatDateTime(inspected.postClosure.scheduledEndAt)},
            {icon:ClipboardList,label:'Inventario',value:inspected.postClosure.inventoryNotes||'—'},
            {icon:ShieldCheck,label:'Estado del puesto',value:inspected.postClosure.postCondition||'—'},
            {icon:FileText,label:'Consignas',value:inspected.postClosure.consignmentsNotes||'—'},
            {icon:AlertTriangle,label:'Novedades',value:inspected.postClosure.noveltiesNotes||'—'},
            Boolean(inspected.postClosure.observations)&&{icon:FileText,label:'Observaciones',value:inspected.postClosure.observations},
          ]}/></RecordCard>}
          {inspected.compliance?<RecordCard><RecordFields items={[{icon:Camera,label:'Fotos declaradas por el agente',value:String(inspected.photoCount??0)}]}/></RecordCard>
            :inspected.omitted?<p role="status" className="cns-rules-note">Patrulla omitida: el Agente no la ejecutó en su horario, así que no hay fotografías ni hitos.</p>
            :reliefInProgress?<p role="status" className="cns-rules-note">{inspected.scheduled?'Relevo sin iniciar: las fotografías y el inventario se registran cuando el Agente lo inicia y lo finaliza.':'Relevo sin finalizar: las fotografías y el inventario se registran al finalizarlo.'}</p>
            // Las fotos de los hitos ya están en el «Registro de ejecución»; aquí solo quedan las demás (puntos creados en campo, fotos que no llegaron).
            :<div className="cj-record-photos"><PhotoEvidenceGallery eventId={inspected.evidenceEventId} declaredCount={Math.max(0,(inspected.photoCount??0)-shownPhotos.evidence.length)} hideInventory={inspected.type==='RELIEF'&&!inspected.postClosure}
              excludeIds={shownPhotos.evidence} patrolLabels={inspected.type==='PATROL'?(inspected.checkpointEvents??[]).map((event:any)=>event.name||''):[]}/></div>}
          {inspected.type==='RELIEF'&&!inspected.postClosure&&!reliefInProgress&&(detailLoading?<p role="status">Cargando detalle e inventario del relevo…</p>:detailError?<div role="alert" className="cns-validation-error"><span>{detailError}</span><button type="button" onClick={()=>setDetailRevision(value=>value+1)}>Reintentar</button></div>:reliefDetail?.id===inspected.id?<ReliefInventoryCards eventId={inspected.evidenceEventId} items={inspected.inventoryItems}/>:null)}
          {!inspected.compliance&&!inspected.postClosure&&!reliefInProgress&&!inspected.omitted&&<div className="cj-record-photos"><ReferenceImageGallery eventId={inspected.evidenceEventId} excludeIds={shownPhotos.references}/></div>}
          {/* Relevo, consigna no cumplida y patrulla omitida: el «Historial / Trazabilidad» de su caso en la Consola, solo con los pasos
              del Estado de ejecución (la resolución del monitorista, el incidente y la sanción se gestionan en la Consola). */}
          {(()=>{
            const milestones=<RecordCardTimeline icon={History} title={inspected.type==='RELIEF'?'Hitos del relevo':'Últimos eventos'}
              items={inspected.timeline.map(event=>({id:event.id,meta:formatDateTime(event.at),title:event.title,detail:event.detail}))}/>;
            // Si el historial de la Consola no carga, quedan los hitos de la ejecución en vez de un error.
            // La patrulla con «Registro de ejecución» ya muestra sus eventos: «Últimos eventos» los repetiría.
            if(patrolLog&&!(inspected.caseId&&CONSOLE_HISTORY.has(user)))return null;
            return inspected.caseId&&CONSOLE_HISTORY.has(user)
              ?<CaseTraceability part="trace" cards executionOnly fallback={milestones} caseId={inspected.caseId} trayType={CONSOLE_TRAY_TYPE[inspected.type]} user={user} revision={historyRevision}/>
              :milestones;
          })()}
        </RecordView>
    </SidePanel>}

    {inspected?.reviewRequest&&decision&&<div className="cns-decision-backdrop" onClick={()=>!decisionBusy&&setDecision(null)}>
      <DialogSurface as="section" className="cns-decision-modal" aria-labelledby="cns-decision-title" onClose={()=>{if(!decisionBusy)setDecision(null)}} onClick={e=>e.stopPropagation()}>
        <header><div><h3 id="cns-decision-title">{decision==='APPROVE'?'Aprobar e incorporar consigna':'Rechazar consigna'}</h3><span>{inspected.code} · {inspected.point} · {inspected.post}</span></div><button type="button" disabled={decisionBusy} onClick={()=>setDecision(null)} aria-label="Cerrar"><X size={18}/></button></header>
        <div className={`cns-decision-body ${decision==='APPROVE'?'approval':'rejection'}`}>
          {decision==='APPROVE'?<>
            <div className="cns-decision-info"><AlertCircle size={17}/><span>La consigna se incorporará a una versión borrador. Si selecciona un protocolo publicado o activo, se creará automáticamente una nueva versión sin alterar el histórico.</span></div>
            <TextInput label="Título revisado" maxLength={200} value={reviewTitle} onChange={e=>setReviewTitle(e.target.value)}/>
            <Textarea label="Instrucción revisada" maxLength={500} value={reviewInstruction} onChange={e=>setReviewInstruction(e.target.value)}/>
            <label><span>Protocolo del punto</span><SearchableSelect ariaLabel="Protocolo del punto" value={targetProtocolId} onChange={setTargetProtocolId} searchPlaceholder="Buscar protocolo…" options={[{value:'',label:'Seleccione un protocolo'},...protocols.map((p:any)=>({value:p.id,label:`${p.code} · ${p.name} · v${p.versionNo} · ${p.status} · ${p.consignments?.length??0}/20`}))]}/><small>Solo se muestran protocolos del mismo punto. El puesto se conserva como alcance de la consigna.</small></label>
            <Textarea label="Comentario de revisión (opcional)" maxLength={500} value={reviewComment} onChange={e=>setReviewComment(e.target.value)}/>
          </>:<>
            <div className="cns-decision-warning"><AlertTriangle size={17}/><span>La propuesta se conservará en el historial y no modificará ningún protocolo.</span></div>
            <Textarea label="Motivo del rechazo" autoFocus maxLength={500} value={reviewComment} onChange={e=>setReviewComment(e.target.value)} placeholder="Explique por qué no se incorporará la consigna."/>
          </>}
          {decisionError&&<div className="nov-modal-error"><AlertTriangle size={16}/>{decisionError}</div>}
        </div>
        <footer><button type="button" disabled={decisionBusy} onClick={()=>setDecision(null)}>Cancelar</button>{decision==='APPROVE'?<button type="button" className="approve" disabled={decisionBusy||!targetProtocolId||!reviewTitle.trim()||!reviewInstruction.trim()} onClick={()=>void approveReview()}><CheckCircle2 size={15}/>{decisionBusy?'Procesando…':'Aprobar e incorporar'}</button>:<button type="button" className="discard" disabled={decisionBusy||!reviewComment.trim()} onClick={()=>void discardReview()}><Ban size={15}/>{decisionBusy?'Procesando…':'Confirmar rechazo'}</button>}</footer>
      </DialogSurface>
    </div>}
  </div>
}

function Field({label,children}:{label:string;children:ReactNode}){return <label className="cns-field nov-field"><span>{label}</span>{children}</label>}
function apiMessage(error:unknown,fallback:string){return describeError(error,{fallback})}
