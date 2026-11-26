import DataTable from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';
import {DialogSurface} from '../ui/DialogSurface';
import {DateInput} from '../ui/DateInput';
import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {
  AlertTriangle, ClipboardList, Clock3, Upload,
  FileText, FilterX, RefreshCw, Search, ShieldCheck,
  CarFront, AlertCircle, X, ChevronRight, CheckCircle2, Ban
} from 'lucide-react';
import {api, getUser, type UatUser} from '../api';
import {PhotoEvidenceGallery, ReferenceImageGallery, ReliefInventoryCards, type ReliefInventoryItem} from '../components/PhotoEvidenceGallery';
import SearchableSelect from '../components/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './ConsignasExecution.css';
import {downloadCsv} from '../utils/exportCsv';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';

type ExecutionType='RELIEF'|'PATROL'|'ADHOC';
type ExecutionStatus='IN_PROGRESS'|'COMPLETED'|'OVERDUE'|'PENDING'|'CRITICAL';
type Priority='LOW'|'MEDIUM'|'HIGH'|'CRITICAL';

type TimelineEvent={id:string;at:string;title:string;detail:string;state:'DONE'|'ACTIVE'|'PENDING'};
type ReviewRequestData={id:string;pointId:string;postId:string;instruction:string;scope:string};
type Execution={
  id:string;
  evidenceEventId?:string;
  photoCount?:number;
  inventoryItems?:ReliefInventoryItem[];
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
  reviewRequest?:ReviewRequestData;
  compliance?:boolean;
  postClosure?:{scheduledEndAt:string;inventoryNotes:string;postCondition:string;consignmentsNotes:string;noveltiesNotes:string;observations:string};
};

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
  responsible:string;
  dateFrom:string;
  dateTo:string;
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
const defaultTo=latestDate.toISOString().slice(0,10);
const tempFrom=new Date(latestDate); tempFrom.setDate(tempFrom.getDate()-30);
const defaultFrom=tempFrom.toISOString().slice(0,10);
const EMPTY_FILTERS:Filters={type:'ALL',query:'',company:'ALL',client:'',city:'',point:'',post:'',status:'ALL',responsible:'',dateFrom:defaultFrom,dateTo:defaultTo};

const typeLabel=(type:ExecutionType)=>type==='RELIEF'?'Relevo':type==='PATROL'?'Patrulla':'Consigna ad-hoc';
const statusLabel=(status:ExecutionStatus)=>({IN_PROGRESS:'En curso',COMPLETED:'Completada',OVERDUE:'Vencida',PENDING:'Pendiente',CRITICAL:'Crítica'}[status]);
const priorityLabel=(priority:Priority)=>({LOW:'Baja',MEDIUM:'Media',HIGH:'Alta',CRITICAL:'Crítica'}[priority]);
const inventoryStatusLabel=(status?:string|null)=>({
  COMPLETE:'Completo',
  REPORTED:'Reportado',
  PENDING_SOURCE:'Pendiente de fuente',
  NOT_REPORTED:'No informado'
}[String(status??'').trim().toUpperCase()]??'No informado');
const typeClass=(type:ExecutionType)=>type==='RELIEF'?'relief':type==='PATROL'?'patrol':'adhoc';
const statusClass=(status:ExecutionStatus)=>({IN_PROGRESS:'info',COMPLETED:'success',OVERDUE:'danger',PENDING:'warning',CRITICAL:'danger'}[status]);
const typeIcon=(type:ExecutionType)=>type==='RELIEF'?<RefreshCw size={15}/>:type==='PATROL'?<CarFront size={15}/>:<FileText size={15}/>;
// Una patrulla en curso llega con finishedAt vacío: Intl lanza RangeError con fechas inválidas y tumba la pantalla.
const toDate=(value?:string|null)=>{if(!value)return null;const d=new Date(value);return Number.isNaN(d.getTime())?null:d};
const formatDateTime=(value?:string|null)=>{const d=toDate(value);return d?new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',hour:'2-digit',minute:'2-digit'}).format(d):'—'};
const dateOnly=(value:string)=>(value??'').slice(0,10);
const formatTime=(value?:string|null)=>{const d=toDate(value);return d?new Intl.DateTimeFormat('es-EC',{hour:'2-digit',minute:'2-digit'}).format(d):'en curso'};
function withinScope(row:Execution,scope:Scope){if(scope.companies&&!scope.companies.includes(row.companyCode))return false;if(scope.zone&&row.zone!==scope.zone)return false;if(scope.region&&row.region!==scope.region)return false;return true}
function unique(values:string[]){return Array.from(new Set(values)).sort((a,b)=>a.localeCompare(b,'es'))}
function initials(value:string){return value.split(' ').filter(Boolean).slice(0,2).map(x=>x[0]).join('').toUpperCase()}
function validateDateRange(dateFrom:string,dateTo:string){
  if(!dateFrom || !dateTo) return 'Debe elegir siempre una fecha de inicio y una fecha de fin.';
  if(dateTo < dateFrom) return 'La fecha fin no puede ser menor que la fecha inicio.';
  const from=new Date(`${dateFrom}T00:00:00`);
  const max=new Date(from); max.setFullYear(max.getFullYear()+1);
  const to=new Date(`${dateTo}T23:59:59`);
  if(to > max) return 'El período consultado no puede ser mayor a 1 año.';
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
function patrolExecutionToExecution(item:any):Execution{
  const completed=Number(item.completedCheckpoints||0),total=Number(item.totalCheckpoints||0);
  return {
    id:`patrol-execution-${item.id}`,type:'PATROL',code:item.patrolCode,name:item.patrolName,
    evidenceEventId:String(item.id),
    client:item.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||'—',post:item.postName||'—',responsible:item.submittedBy||'Operador',zone:'',region:'',
    status:item.result==='COMPLETA'?'COMPLETED':item.result==='EN_CURSO'?'IN_PROGRESS':'PENDING',priority:'MEDIUM',start:item.startedAt,end:item.finishedAt,
    progressCurrent:completed,progressTotal:total,progressUnit:'hitos',result:`${completed}/${total} hitos · ${item.protocolCode}`,
    timeline:[
      {id:`start-${item.id}`,at:item.startedAt,title:'Inicio de patrulla',detail:`${item.protocolCode} · ${item.protocolName}`,state:'DONE'},
      ...(item.checkpointEvents||[]).map((event:any,index:number)=>({id:`checkpoint-${item.id}-${index}`,at:event.validatedAt,title:`Hito ${index+1} registrado`,detail:event.name,state:'DONE' as const})),
      ...(item.finishedAt?[{id:`finish-${item.id}`,at:item.finishedAt,title:'Patrulla completada',detail:item.result,state:'DONE' as const}]:[])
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
function reliefToExecution(item:any):Execution{
  const event=item.event??{};
  const context=item.context??{};
  const at=event.executedAt||item.receivedAt;
  const evidenceCount=Number(item.photoCount||0);
  const unilateral=Boolean(event.unilateral);
  const opening=event.reliefMode==='OPENING_WITHOUT_PREVIOUS_SHIFT';
  const reliefKind=opening?'Inicio sin turno anterior':unilateral?'Relevo unilateral':'Relevo bilateral';
  return {
    id:`relief-${item.reliefId}`,evidenceEventId:String(item.reliefId),photoCount:evidenceCount,type:'RELIEF',
    inventoryItems:Array.isArray(item.inventoryReport?.items)?item.inventoryReport.items:[],
    code:`REL-${String(item.reliefId).slice(0,8).toUpperCase()}`,name:'Relevo de puesto',
    client:item.clientName||context.clientName||'—',company:item.companyName||'—',companyCode:item.companyCode||'',city:item.city||'—',
    point:item.pointName||context.pointName||'—',post:item.postName||context.postName||'—',
    responsible:item.incomingEmployeeName||context.incomingEmployeeName||item.submittedBy||'Operador',zone:'',region:'',
    status:'COMPLETED',priority:'MEDIUM',start:at,end:item.receivedAt,
    progressCurrent:4,progressTotal:4,progressUnit:'pasos',result:opening?'Inicio de puesto sin turno anterior':unilateral?'Relevo unilateral registrado':'Relevo registrado',
    timeline:[
      {id:`start-${item.reliefId}`,at,title:'Inicio del relevo',detail:item.postName||context.postName||'Puesto operativo',state:'DONE'},
      {id:`evidence-${item.reliefId}`,at,title:'Evidencias registradas',detail:`${evidenceCount} fotografía${evidenceCount===1?'':'s'}`,state:'DONE'},
      {id:`inventory-${item.reliefId}`,at,title:'Inventario informado',detail:inventoryStatusLabel(item.inventoryStatus),state:'DONE'},
      {id:`finish-${item.reliefId}`,at:item.receivedAt,title:'Relevo finalizado',detail:`Finalizado por ${item.submittedBy||'Agente de seguridad'} · ${reliefKind}`,state:'DONE'}
    ]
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

export default function ConsignasExecution({initialCaseId=''}:{initialCaseId?:string}){
  const user=getUser();
  const scope=scopeByUser[user];
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [dateReset,setDateReset]=useState(0);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(EMPTY_FILTERS);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [inspectorId,setInspectorId]=useState<string|null>(null);
  const [reviewRequests,setReviewRequests]=useState<Execution[]>([]);
  const [completedConsignments,setCompletedConsignments]=useState<Execution[]>([]);
  const [patrolExecutions,setPatrolExecutions]=useState<Execution[]>([]);
  const [reliefExecutions,setReliefExecutions]=useState<Execution[]>([]);
  const [postClosures,setPostClosures]=useState<Execution[]>([]);
  const [loadWarnings,setLoadWarnings]=useState<string[]>([]);
  const [pendingSources,setPendingSources]=useState<string[]>(['propuestas','cumplimientos','patrullas','relevos']);
  const loadRevision=useRef(0);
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

  const loadReviewRequests=useCallback(async()=>{
    const revision=++loadRevision.current;
    setLoadWarnings([]);setPendingSources(['propuestas','cumplimientos','patrullas','relevos','cierres de puesto']);
    const load=async(source:string,request:()=>Promise<any[]>,convert:(row:any)=>Execution,update:(rows:Execution[])=>void,message:string)=>{
      try{
        const rows=await request();
        if(revision===loadRevision.current)update(rows.map(convert));
      }catch{
        if(revision===loadRevision.current){update([]);setLoadWarnings(warnings=>[...warnings,message]);}
      }finally{
        if(revision===loadRevision.current)setPendingSources(sources=>sources.filter(value=>value!==source));
      }
    };
    await Promise.all([
      load('propuestas',()=>api.consignmentReviewRequests('PENDING'),reviewRequestToExecution,setReviewRequests,'No fue posible consultar las consignas pendientes. Verifica el alcance operativo del usuario o inténtalo nuevamente.'),
      load('cumplimientos',()=>api.completedConsignments(filters.dateFrom,filters.dateTo),completedConsignmentToExecution,setCompletedConsignments,'No fue posible consultar las consignas cumplidas.'),
      load('patrullas',()=>api.patrolExecutions(),patrolExecutionToExecution,setPatrolExecutions,'No fue posible consultar las ejecuciones de patrullas.'),
      load('relevos',()=>api.consignmentReliefs(100),reliefToExecution,setReliefExecutions,'No fue posible consultar los relevos registrados.')
      ,api.postClosures().then(items=>{if(revision===loadRevision.current)setPostClosures(items.map(postClosureToExecution))}).catch(()=>{
        if(revision===loadRevision.current){setPostClosures([]);setLoadWarnings(warnings=>[...warnings,'No fue posible consultar los cierres de puesto.'])}
      }).finally(()=>{if(revision===loadRevision.current)setPendingSources(sources=>sources.filter(value=>value!=='cierres de puesto'))})
    ]);
  },[user,filters.dateFrom,filters.dateTo]);

  useEffect(()=>{
    setReviewRequests([]);setCompletedConsignments([]);setPatrolExecutions([]);setReliefExecutions([]);setPostClosures([]);
    void loadReviewRequests();
    return ()=>{++loadRevision.current};
  },[loadReviewRequests]);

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

  // El backend es la fuente oficial y aplica alcance RBAC; esta vista no mezcla datos DEMO.
  const scoped=useMemo(()=>[...reliefExecutions,...postClosures,...reviewRequests,...completedConsignments,...patrolExecutions],[reliefExecutions,postClosures,reviewRequests,completedConsignments,patrolExecutions]);
  // El caso que llega desde Dashboard se abre una sola vez, aunque la lista se vuelva a cargar.
  const openedInitialCase=useRef('');
  useEffect(()=>{
    if(!initialCaseId){openedInitialCase.current='';return}
    if(openedInitialCase.current===initialCaseId||!scoped.some(row=>row.id===initialCaseId))return;
    openedInitialCase.current=initialCaseId;setInspectorId(initialCaseId);
  },[initialCaseId,scoped]);
  const postsWithRecords=useMemo(()=>new Set(scoped.map(row=>`${row.companyCode}|${row.point}|${row.post}`)).size,[scoped]);

  const companies=useMemo(()=>unique(scoped.map(x=>x.company)),[scoped]);
  const cities=useMemo(()=>unique(scoped.map(x=>x.city)),[scoped]);
  const clients=useMemo(()=>unique(scoped.map(x=>x.client)),[scoped]);
  const points=useMemo(()=>filters.client ? unique(scoped.filter(x=>x.client===filters.client).map(x=>x.point)) : [],[scoped,filters.client]);
  const posts=useMemo(()=>filters.point ? unique(scoped.filter(x=>x.point===filters.point).map(x=>x.post)) : [],[scoped,filters.point]);
  const responsibles=useMemo(()=>filters.company!=='ALL' ? unique(scoped.filter(x=>x.company===filters.company).map(x=>x.responsible)) : [],[scoped,filters.company]);

  const dateError=useMemo(()=>validateDateRange(filters.dateFrom,filters.dateTo),[filters.dateFrom,filters.dateTo]);
  const appliedDateError=useMemo(()=>validateDateRange(appliedFilters.dateFrom,appliedFilters.dateTo),[appliedFilters.dateFrom,appliedFilters.dateTo]);

  const rows=useMemo(()=>{
    if(appliedDateError) return [];
    return scoped.filter(row=>{
      if(appliedFilters.type!=='ALL' && row.type!==appliedFilters.type) return false;
      const q=appliedFilters.query.trim().toLowerCase();
      if(q){
        const haystack=`${row.code} ${row.name} ${row.client} ${row.point} ${row.post} ${row.responsible} ${row.company} ${row.city}`.toLowerCase();
        if(!haystack.includes(q)) return false;
      }
      if(appliedFilters.city && row.city!==appliedFilters.city) return false;
      if(appliedFilters.company!=='ALL' && row.company!==appliedFilters.company) return false;
      if(appliedFilters.client && row.client!==appliedFilters.client) return false;
      if(appliedFilters.point && row.point!==appliedFilters.point) return false;
      if(appliedFilters.post && row.post!==appliedFilters.post) return false;
      if(appliedFilters.status!=='ALL' && row.status!==appliedFilters.status) return false;
      if(appliedFilters.responsible && row.responsible!==appliedFilters.responsible) return false;
      const rowDate=dateOnly(row.start);
      if(rowDate < appliedFilters.dateFrom) return false;
      if(rowDate > appliedFilters.dateTo) return false;
      return true;
    }).sort((a,b)=>b.start.localeCompare(a.start));
  },[scoped,appliedFilters,appliedDateError]);
  const pagedRows=useMemo(()=>pageSlice(rows,page,pageSize),[rows,page,pageSize]);
  useEffect(()=>{if(page!==pagedRows.current)setPage(pagedRows.current)},[page,pagedRows.current]);

  const inspected=(reliefDetail?.id===inspectorId?reliefDetail:null)??scoped.find(x=>x.id===inspectorId)??null;

  const metrics=useMemo(()=>({
    reliefRunning:scoped.filter(x=>x.type==='RELIEF'&&x.status==='IN_PROGRESS').length,
    reliefOverdue:scoped.filter(x=>x.type==='RELIEF'&&x.status==='OVERDUE').length,
    patrolRunning:scoped.filter(x=>x.type==='PATROL'&&x.status==='IN_PROGRESS').length,
    adhocActive:scoped.filter(x=>x.type==='ADHOC'&&['IN_PROGRESS','PENDING','CRITICAL'].includes(x.status)).length,
    critical:scoped.filter(x=>x.status==='CRITICAL'||(x.status==='OVERDUE'&&x.priority==='HIGH')).length,
  }),[scoped]);

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function selectType(type:Filters['type']){set('type',type);setAppliedFilters(previous=>({...previous,type}));setPage(0)}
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
    try{const result=await api.approveConsignmentReview(inspected.reviewRequest.id,{protocolId:targetProtocolId,title:reviewTitle,instruction:reviewInstruction,comment:reviewComment});setActionNotice(result.message);closeInspector();await loadReviewRequests();}
    catch(e){setDecisionError(apiMessage(e,'No fue posible aprobar la propuesta.'));}finally{setDecisionBusy(false)}
  }
  async function discardReview(){
    if(!inspected?.reviewRequest||!reviewComment.trim())return;setDecisionBusy(true);setDecisionError('');
    try{const result=await api.discardConsignmentReview(inspected.reviewRequest.id,reviewComment);setActionNotice(result.message);closeInspector();await loadReviewRequests();}
    catch(e){setDecisionError(apiMessage(e,'No fue posible rechazar la consigna.'));}finally{setDecisionBusy(false)}
  }
  function clear(){setDateReset(value=>value+1);setFilters(EMPTY_FILTERS);setAppliedFilters(EMPTY_FILTERS);setPage(0)}
  function setClient(value:string){setFilters(prev=>({...prev,client:value,point:'',post:''}))}
  function setPoint(value:string){setFilters(prev=>({...prev,point:value,post:''}))}
  function setCompany(value:string){setFilters(prev=>({...prev,company:value,responsible:''}))}
  function exportCsv(){
    const header=['Tipo','Código','Nombre / Descripción','Cliente','Compañía','Ciudad','Punto','Puesto','Responsable','Inicio','Fin','Estado','Progreso'];
    const body=rows.map(r=>[typeLabel(r.type),r.code,r.name,r.client,r.company,r.city,r.point,r.post,r.responsible,formatDateTime(r.start),formatDateTime(r.end),statusLabel(r.status),r.result]);
    downloadCsv('consignas_ejecuciones.csv',[header,...body]);
  }

  return <div className="cns-page nov-page cj-pilot">
    <div className="cns-topbar nov-topbar"><div><div className="page-backline">Operaciones / Consignas</div><h2>Consignas</h2><p>Estado de ejecución de relevos, patrullas y consignas operativas</p></div><div className="cns-scope nov-scope"><ShieldCheck size={16}/>{scope.label}</div></div>

    <div className="cj-pilot__kpis">
      <Metric icon={<ShieldCheck size={21}/>} label="Puestos con registros" value={postsWithRecords} subtitle="En el alcance visible" tone="blue"/>
      <Metric icon={<RefreshCw size={21}/>} label="Relevos en curso" value={metrics.reliefRunning} subtitle="En ejecución" tone="blue"/>
      <Metric icon={<Clock3 size={21}/>} label="Relevos vencidos" value={metrics.reliefOverdue} subtitle="Requieren atención" tone="red"/>
      <Metric icon={<CarFront size={21}/>} label="Patrullas en curso" value={metrics.patrolRunning} subtitle="En ejecución" tone="green"/>
      <Metric icon={<ClipboardList size={21}/>} label="Consignas ad-hoc activas" value={metrics.adhocActive} subtitle="Pendientes / en curso" tone="purple"/>
      <Metric icon={<AlertTriangle size={21}/>} label="Alertas críticas" value={metrics.critical} subtitle="Requieren acción inmediata" tone="red"/>
    </div>

    <div className="cns-layout">
      <section className="cns-main-card nov-main-card">
        <div className="cns-card-head"><div className="cns-title"><Search size={20}/><h3>Búsqueda de consignas</h3></div><div className="cns-tabs nov-tabs"><button type="button" className={appliedFilters.type==='ALL'?'active':''} onClick={()=>selectType('ALL')}>Todos</button><button type="button" className={appliedFilters.type==='RELIEF'?'active':''} onClick={()=>selectType('RELIEF')}><RefreshCw size={14}/>Relevos</button><button type="button" className={appliedFilters.type==='PATROL'?'active':''} onClick={()=>selectType('PATROL')}><CarFront size={14}/>Patrullas</button><button type="button" className={appliedFilters.type==='ADHOC'?'active':''} onClick={()=>selectType('ADHOC')}><FileText size={14}/>Consignas ad-hoc</button></div></div>
        <FilterAccordion id="cns-search-filters">
          <label className="cns-main-search nov-main-search"><Search size={18}/><input value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por código, nombre, cliente, punto, responsable…"/></label>
          <div className="cj-pilot__filters">
            <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cities.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={setCompany} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companies.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={setClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clients.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={setPoint} disabled={!filters.client} searchPlaceholder="Buscar punto…" options={[{value:'',label:filters.client?'Todos':'Seleccione un cliente primero'},...points.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.post} onChange={value=>set('post',value)} disabled={!filters.point} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.point?'Todos':'Seleccione un punto primero'},...posts.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Tipo de consigna"><SearchableSelect ariaLabel="Tipo de consigna" showSearch={false} value={filters.type} onChange={value=>set('type',value as Filters['type'])} options={[{"value":"ALL","label":"Todos"},{"value":"RELIEF","label":"Relevos"},{"value":"PATROL","label":"Patrullas"},{"value":"ADHOC","label":"Consignas ad-hoc"}]}/></Field>
            <Field label="Estado"><SearchableSelect ariaLabel="Estado" showSearch={false} value={filters.status} onChange={value=>set('status',value as Filters['status'])} options={[{"value":"ALL","label":"Todos"},{"value":"IN_PROGRESS","label":"En curso"},{"value":"COMPLETED","label":"Completada"},{"value":"OVERDUE","label":"Vencida"},{"value":"PENDING","label":"Pendiente"},{"value":"CRITICAL","label":"Crítica"}]}/></Field>
            <Field label="Responsable"><SearchableSelect ariaLabel="Responsable" value={filters.responsible} onChange={value=>set('responsible',value)} disabled={filters.company==='ALL'} searchPlaceholder="Buscar responsable…" options={[{value:'',label:filters.company!=='ALL'?'Todos':'Seleccione una compañía primero'},...responsibles.map(x=>({value:x,label:x}))]}/></Field>
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.dateFrom||null} onValueChange={value=>set('dateFrom',value??'')}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.dateTo||null} onValueChange={value=>set('dateTo',value??'')}/>
          </div>
          {dateError && <div className="cns-validation-error"><AlertTriangle size={16}/><span>{dateError}</span></div>}
          {actionNotice&&<div className="cns-action-notice"><CheckCircle2 size={16}/><span>{actionNotice}</span><button type="button" onClick={()=>setActionNotice('')} aria-label="Cerrar mensaje"><X size={14}/></button></div>}
          {loadWarnings.map(message=><div className="cns-validation-error" key={message}><AlertTriangle size={16}/><span>{message}</span></div>)}
          {pendingSources.length>0&&<div role="status" className="cns-rules-note">Cargando {pendingSources.join(', ')}… Los resultados disponibles ya se muestran.</div>}
          <div className="cns-search-actions nov-actions"><button type="button" className="primary" disabled={!!dateError||pendingSources.length>0} onClick={()=>{setAppliedFilters({...filters});setPage(0);void loadReviewRequests()}}><Search size={16}/>Buscar</button><button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button><div className="cns-rules-note"><AlertCircle size={15}/><span>Fechas obligatorias · rango máximo de 1 año</span></div><button type="button" className="export" onClick={exportCsv} disabled={!!dateError || !rows.length||pendingSources.length>0}><Upload size={16}/>Exportar</button></div>
        </FilterAccordion>

        <div className="cns-results-card nov-results-card"><div className="cns-results-head nov-results-head"><h3>Ejecuciones ({rows.length})</h3><div>Ordenar por: <strong>Fecha más reciente</strong></div></div><div className="cns-table-wrap nov-table-wrap"><DataTable caption="Ejecuciones de consignas" className="cns-table nov-table"
          rows={pagedRows.items} getRowId={row => row.id}
          emptyMessage={dateError?'Corrija el rango de fechas para consultar resultados.':'No se encontraron ejecuciones con los filtros aplicados.'}
          loadingMessage={!dateError&&!rows.length&&pendingSources.length?'Cargando ejecuciones…':undefined}
          onRowClick={(row, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); openInspector(row); }}
          columns={[
            {id: "type", header: "Tipo", cell: row => <span className={`cns-type ${typeClass(row.type)}`}>{typeIcon(row.type)}{typeLabel(row.type)}</span>},
            {id: "code", header: "Código", cell: row => row.code},
            {id: "title", header: "Nombre / Descripción", cell: row => <><strong>{row.name}</strong><small>{row.company}</small></>},
            {id: "client", header: "Cliente", cell: row => row.client},
            {id: "point", header: "Punto / Puesto", cell: row => <><strong>{row.point}</strong><small>{row.post}</small></>},
            {id: "owner", header: "Responsable", cell: row => row.responsible},
            {id: "time", header: "Ventana / Hora", cell: row => <>{formatDateTime(row.start)} – {formatTime(row.end)}</>},
            {id: "status", header: "Estado de ejecución", cell: row => <span className={`cns-status ${statusClass(row.status)}`}>{statusLabel(row.status)}</span>},
            {id: "progress", header: "Resultado / Progreso", cell: row => { const pct=Math.round((row.progressCurrent/Math.max(row.progressTotal,1))*100); return <div className="cns-progress-cell"><span>{row.result}</span><div><i style={{width:`${pct}%`}}/></div></div>; }},
            {id: "view", header: "Detalle", cell: row => <button type="button" onClick={e=>{e.stopPropagation();openInspector(row)}}>Ver <ChevronRight size={13}/></button>}
          ]}/></div><TablePagination total={rows.length} page={pagedRows.current} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/></div>
      </section>


    </div>

    {inspected&&<SidePanel id="cns-execution-detail" className="cns-detail-layer" mode="modal" size={inspected.reviewRequest?'lg':'md'} title="Detalle de ejecución"
      description={`${inspected.code} · ${typeLabel(inspected.type)}${inspected.reviewRequest?' · Pendiente de revisión':' · Solo lectura'}`}
      onClose={closeInspector}
      actions={canReview&&inspected.reviewRequest&&<>
        <button type="button" className="cj-side-panel__danger" onClick={beginDiscard}><Ban size={15} aria-hidden="true"/>Rechazar consigna</button>
        <button type="button" className="cj-side-panel__primary" onClick={()=>void beginApprove()}><CheckCircle2 size={15} aria-hidden="true"/>Aprobar e incorporar</button>
      </>}>
        <div className="cns-inspector-body nov-detail-stack">
          <div className="cns-inspector-summary"><span className={`cns-type ${typeClass(inspected.type)}`}>{typeIcon(inspected.type)}{typeLabel(inspected.type)}</span><strong>{inspected.name}</strong><span className={`cns-status ${statusClass(inspected.status)}`}>{statusLabel(inspected.status)}</span></div>
          <div className="nov-edit-grid three">
            <ModalReadField label="Cliente" value={inspected.client}/><ModalReadField label="Compañía" value={inspected.company}/><ModalReadField label="Ciudad" value={inspected.city}/>
          </div>
          <div className="nov-edit-grid two">
            <ModalReadField label="Punto" value={inspected.point}/><ModalReadField label="Puesto" value={inspected.post}/>
          </div>
          <div className="nov-edit-grid two">
            <ModalReadField label="Responsable" value={inspected.responsible}/><ModalReadField label="Prioridad" value={priorityLabel(inspected.priority)}/>
          </div>
          <div className="nov-edit-grid two">
            <ModalReadField label={inspected.compliance?'Fecha y hora de ejecución':'Fecha y hora de inicio'} value={formatDateTime(inspected.start)}/><ModalReadField label={inspected.compliance?'Registro recibido':'Fecha y hora de fin'} value={formatDateTime(inspected.end)}/>
          </div>
          <div className="nov-edit-grid two">
            <ModalReadField label="Estado" value={statusLabel(inspected.status)}/><ModalReadField label="Resultado" value={inspected.result}/>
          </div>
          {inspected.compliance&&<div className="nov-edit-grid two"><ModalReadField label="Instrucción" value={inspected.instruction||'—'}/><ModalReadField label="Observación del agente" value={inspected.comment||'Sin observación'}/></div>}
          {!inspected.compliance&&<section className="cns-detail-progress"><div><strong>Progreso {inspected.type==='RELIEF'?'del relevo':inspected.type==='PATROL'?'de hitos':'de acciones'}</strong><b>{inspected.progressCurrent}/{inspected.progressTotal}</b></div><div className="bar"><i style={{width:`${Math.round(inspected.progressCurrent/Math.max(inspected.progressTotal,1)*100)}%`}}/></div><span>{Math.round(inspected.progressCurrent/Math.max(inspected.progressTotal,1)*100)}% completado</span></section>}
          {inspected.postClosure&&<div className="nov-edit-grid two"><ModalReadField label="Fin programado" value={formatDateTime(inspected.postClosure.scheduledEndAt)}/><ModalReadField label="Inventario" value={inspected.postClosure.inventoryNotes||'—'}/><ModalReadField label="Estado del puesto" value={inspected.postClosure.postCondition||'—'}/><ModalReadField label="Consignas" value={inspected.postClosure.consignmentsNotes||'—'}/><ModalReadField label="Novedades" value={inspected.postClosure.noveltiesNotes||'—'}/>{inspected.postClosure.observations&&<ModalReadField label="Observaciones" value={inspected.postClosure.observations}/>}</div>}
          {inspected.compliance?<div className="nov-edit-grid two"><ModalReadField label="Fotos declaradas por el agente" value={String(inspected.photoCount??0)}/></div>:<PhotoEvidenceGallery eventId={inspected.evidenceEventId} declaredCount={inspected.photoCount} hideInventory={inspected.type==='RELIEF'&&!inspected.postClosure}/>}
          {inspected.type==='RELIEF'&&!inspected.postClosure&&(detailLoading?<p role="status">Cargando detalle e inventario del relevo…</p>:detailError?<div role="alert" className="cns-validation-error"><span>{detailError}</span><button type="button" onClick={()=>setDetailRevision(value=>value+1)}>Reintentar</button></div>:reliefDetail?.id===inspected.id?<ReliefInventoryCards eventId={inspected.evidenceEventId} items={inspected.inventoryItems}/>:null)}
          {!inspected.compliance&&!inspected.postClosure&&<ReferenceImageGallery eventId={inspected.evidenceEventId}/>}
          <section className="cns-timeline"><div className="cns-timeline-head"><h4>{inspected.type==='RELIEF'?'Hitos del relevo':'Últimos eventos'}</h4></div>{inspected.timeline.map(event=><article key={event.id}><i className={event.state.toLowerCase()}/><div><span>{formatDateTime(event.at)}</span><strong>{event.title}</strong><small>{event.detail}</small></div></article>)}</section>
        </div>
    </SidePanel>}

    {inspected?.reviewRequest&&decision&&<div className="cns-decision-backdrop" onClick={()=>!decisionBusy&&setDecision(null)}>
      <DialogSurface as="section" className="cns-decision-modal" aria-labelledby="cns-decision-title" onClose={()=>{if(!decisionBusy)setDecision(null)}} onClick={e=>e.stopPropagation()}>
        <header><div><h3 id="cns-decision-title">{decision==='APPROVE'?'Aprobar e incorporar consigna':'Rechazar consigna'}</h3><span>{inspected.code} · {inspected.point} · {inspected.post}</span></div><button type="button" disabled={decisionBusy} onClick={()=>setDecision(null)} aria-label="Cerrar"><X size={18}/></button></header>
        <div className={`cns-decision-body ${decision==='APPROVE'?'approval':'rejection'}`}>
          {decision==='APPROVE'?<>
            <div className="cns-decision-info"><AlertCircle size={17}/><span>La consigna se incorporará a una versión borrador. Si selecciona un protocolo publicado o activo, se creará automáticamente una nueva versión sin alterar el histórico.</span></div>
            <label><span>Título revisado</span><input maxLength={200} value={reviewTitle} onChange={e=>setReviewTitle(e.target.value)}/></label>
            <label><span>Instrucción revisada</span><textarea maxLength={2000} value={reviewInstruction} onChange={e=>setReviewInstruction(e.target.value)}/></label>
            <label><span>Protocolo del punto</span><SearchableSelect ariaLabel="Protocolo del punto" value={targetProtocolId} onChange={setTargetProtocolId} searchPlaceholder="Buscar protocolo…" options={[{value:'',label:'Seleccione un protocolo'},...protocols.map((p:any)=>({value:p.id,label:`${p.code} · ${p.name} · v${p.versionNo} · ${p.status} · ${p.consignments?.length??0}/20`}))]}/><small>Solo se muestran protocolos del mismo punto. El puesto se conserva como alcance de la consigna.</small></label>
            <label><span>Comentario de revisión (opcional)</span><textarea maxLength={500} value={reviewComment} onChange={e=>setReviewComment(e.target.value)}/></label>
          </>:<>
            <div className="cns-decision-warning"><AlertTriangle size={17}/><span>La propuesta se conservará en el historial y no modificará ningún protocolo.</span></div>
            <label><span>Motivo del rechazo</span><textarea autoFocus maxLength={500} value={reviewComment} onChange={e=>setReviewComment(e.target.value)} placeholder="Explique por qué no se incorporará la consigna."/></label>
          </>}
          {decisionError&&<div className="nov-modal-error"><AlertTriangle size={16}/>{decisionError}</div>}
        </div>
        <footer><button type="button" disabled={decisionBusy} onClick={()=>setDecision(null)}>Cancelar</button>{decision==='APPROVE'?<button type="button" className="approve" disabled={decisionBusy||!targetProtocolId||!reviewTitle.trim()||!reviewInstruction.trim()} onClick={()=>void approveReview()}><CheckCircle2 size={15}/>{decisionBusy?'Procesando…':'Aprobar e incorporar'}</button>:<button type="button" className="discard" disabled={decisionBusy||!reviewComment.trim()} onClick={()=>void discardReview()}><Ban size={15}/>{decisionBusy?'Procesando…':'Confirmar rechazo'}</button>}</footer>
      </DialogSurface>
    </div>}
  </div>
}

function Metric({icon,label,value,subtitle,tone}:{icon:ReactNode;label:string;value:string|number;subtitle:string;tone:'blue'|'green'|'purple'|'red'}){return <article className={`cns-metric ${tone}`}><span>{icon}</span><div><small>{label}</small><strong>{value}</strong><p>{subtitle}</p></div></article>}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="cns-field nov-field"><span>{label}</span>{children}</label>}
function ModalReadField({label,value}:{label:string;value:string}){return <label className="nov-modal-field"><span>{label}</span><input value={value} disabled readOnly/></label>}
function apiMessage(error:unknown,fallback:string){if(error instanceof Error){const raw=error.message.replace(/^\d+\s*/, '');try{const parsed=JSON.parse(raw);return parsed.details||parsed.message||fallback}catch{return raw||fallback}}return fallback}
