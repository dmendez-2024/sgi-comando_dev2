import {PANIC_ALARMS_REFRESH_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import {DateInput} from '../ui/DateInput';
import {useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {
  AlertTriangle, ArrowLeft, BellRing, Building2, CalendarDays, ClipboardList, Clock3,
  Upload, FileWarning, FilterX, MapPin, Monitor,
  RefreshCw, Save, Search, ShieldAlert, ShieldCheck, UserRound, Zap, CircleAlert, ChevronRight, Plus, X, ScanFace, CheckCircle2, XCircle, Gavel
} from 'lucide-react';
import ObsintConsole, {ObsintButton} from '../obsint/ObsintConsole';
import {obsintApi} from '../obsint/obsintApi';
import {api, getUser, type UatUser} from '../api';
import IncidentNotificationPanel, {type IncidentRecord, type LocationOption, type IncidentSeverity} from '../components/IncidentNotificationPanel';
import SidePanel from '../ui/SidePanel';
import {SanctionReviewPanel} from '../components/SanctionReviewPanel';
import {PhotoEvidenceGallery, ReferenceImageGallery} from '../components/PhotoEvidenceGallery';
import {VisintResult, VisintReview, moduleLabel, type VisintException, type VisintSanctionIncident} from '../components/VisintExceptionReview';
import SearchableSelect from '../components/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import {downloadCsv} from '../utils/exportCsv';
import {formatDateTime, toGuayaquilDateKey} from '../lib/format';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './ConsolaMonitor.css';

type ItemCategory='CONSIGNAS'|'NOVEDADES'|'ALARMAS'|'VISINT';
type ItemStatus='PENDING'|'CONFIRMED'|'IN_PROGRESS'|'OVERDUE'|'COMPLETED'|'APPROVED'|'DISCARDED'|'NEW'|'ACKNOWLEDGED'|'ESCALATED'|'RESOLVED'|'CRITICAL'|'DRAFT'|'FINALIZED';
type Priority='LOW'|'MEDIUM'|'HIGH'|'CRITICAL';

type ConsoleItem={
  id:string;
  evidenceEventId?:string;
  photoCount?:number;
  category:ItemCategory;
  subtype:string;
  code:string;
  title:string;
  company:string;
  companyCode:string;
  companyId?:string;
  client:string;
  city:string;
  point:string;
  post:string;
  responsible:string;
  zone:string;
  region:string;
  status:ItemStatus;
  priority:Priority;
  createdAt:string;
  updatedAt:string;
  summary:string;
  source:'CNS'|'NOV'|'ALM'|'VIS';
  /** Excepción de VISINT (ejecución que no cumple el umbral) que revisa el monitorista. */
  visint?:VisintException;
  /** Incumplimiento del turno (relevo, bitácora, consigna o patrulla). */
  nonCompliance?:NonCompliance;
  originLabel:string;
  recommendedAction:string;
};

type Scope={label:string;companies:string[]|null;region?:string;zone?:string};
type ClientOption={id:string;code:string;name:string};
type ServiceLocationRow={clientId:string;pointId:string;postId:string;companyId:string|null;companyName:string;clientName:string;pointName:string;postCode:string;postName:string;state:'ACTIVE'|'TO_CONFIGURE'|'PENDING_ASSIGNMENT'|'INACTIVE'};
type OperatorReport={reportId:string;type:'INCIDENT'|'FINDING'|'VULNERABILITY';category:string;subcategory?:string;title:string;description:string;severity:Priority;status:string;occurredAt:string;createdAt:string;username:string;pointId:string;pointName:string;postName:string;photoCount?:number;companyName?:string;companyCode?:string;companyId?:string;clientName?:string;city?:string};
type PanicAlarm={id:string;companyId:string;companyName:string;clientName:string;city:string;pointId:string;pointName:string;postId:string;postName:string;username:string;employeeName:string;triggeredAt:string;status:'NEW'|'ACKNOWLEDGED'|'RESOLVED';acknowledgedAt?:string;acknowledgedBy?:string;resolvedAt?:string;resolvedBy?:string;resolutionNote?:string};
/** Incumplimiento del turno: relevo o bitácora sin registrar, consigna no cumplida o patrulla no ejecutada. */
type NonCompliance={id:string;kind:'RELEVO'|'BITACORA'|'CONSIGNA'|'PATRULLA'|'PATRULLA_INCOMPLETA';assignmentId:string;employeeId?:string;pointId?:string;postId?:string;employeeName?:string;employeeIdentification?:string;
  companyId?:string;companyName?:string;companyCode?:string;clientName?:string;city?:string;pointName?:string;postName?:string;
  expectedFrom:string;expectedTo?:string;detail:string;sanctionId?:string;sanctionStatus?:string};
type Filters={
  category:'ALL'|ItemCategory;
  query:string;
  city:string;
  company:string;
  client:string;
  point:string;
  post:string;
  status:'ALL'|ItemStatus;
  responsible:string;
  dateFrom:string;
  dateTo:string;
};

/*
const DATA:ConsoleItem[]=[
  {id:'c1',category:'CONSIGNAS',subtype:'Relevo',code:'REV-2026-0412',title:'Relevo turno diurno',company:'Galvarino',companyCode:'GAL',client:'Maersk',city:'Guayaquil',point:'Portería Principal',post:'Control de Acceso Principal',responsible:'Luis García',zone:'Zona Costa',region:'Costa Sur',status:'IN_PROGRESS',priority:'MEDIUM',createdAt:'2026-09-19T08:00:00',updatedAt:'2026-09-19T08:12:00',summary:'2/4 pasos del relevo completados.',source:'CNS',originLabel:'Consignas · Relevos',recommendedAction:'Dar seguimiento al cierre del relevo.'},
  {id:'c2',category:'CONSIGNAS',subtype:'Patrulla',code:'PAT-2026-0842',title:'Ronda Centro Comercial',company:'Seguridad Integral S.A.',companyCode:'SISA',client:'Maersk',city:'Guayaquil',point:'Mall del Sol',post:'Patrulla Perimetral',responsible:'Ana Torres',zone:'Zona Costa',region:'Costa Sur',status:'OVERDUE',priority:'HIGH',createdAt:'2026-09-19T08:00:00',updatedAt:'2026-09-19T11:45:00',summary:'Patrulla con hitos pendientes fuera de ventana.',source:'CNS',originLabel:'Consignas · Patrullas',recommendedAction:'Contactar al responsable y verificar cobertura.'},
  {id:'c3',category:'CONSIGNAS',subtype:'Consigna ad-hoc',code:'ADH-2026-0126',title:'Apertura de bodega',company:'Galvarino',companyCode:'GAL',client:'DHL',city:'Durán',point:'Bodega 4',post:'Bodega 4',responsible:'Diego Moreira',zone:'Zona Costa',region:'Costa Sur',status:'PENDING',priority:'MEDIUM',createdAt:'2026-09-19T09:15:00',updatedAt:'2026-09-19T09:20:00',summary:'Consigna recibida y pendiente de completar acciones.',source:'CNS',originLabel:'Consignas · Ad-hoc',recommendedAction:'Monitorear avance y evidencias.'},
  {id:'c4',category:'NOVEDADES',subtype:'Hallazgo',code:'NOV-2026-0142',title:'Acumulación de basura en estacionamiento',company:'Galvarino',companyCode:'GAL',client:'Supermercados Andinos',city:'Guayaquil',point:'Local Centro',post:'Puesto Principal',responsible:'Luis Pérez',zone:'Zona Costa',region:'Costa Sur',status:'PENDING',priority:'LOW',createdAt:'2026-09-19T10:24:00',updatedAt:'2026-09-19T10:24:00',summary:'Hallazgo de limpieza pendiente de revisión.',source:'NOV',originLabel:'Novedades · Hallazgos',recommendedAction:'Revisar y aprobar o descartar.'},
  {id:'c5',category:'NOVEDADES',subtype:'Vulnerabilidad',code:'NOV-2026-0137',title:'Ingreso lateral sin control visual',company:'Galvarino',companyCode:'GAL',client:'Minera Los Andes',city:'Durán',point:'Planta Norte',post:'Control Principal',responsible:'María González',zone:'Zona Costa',region:'Costa Sur',status:'CRITICAL',priority:'CRITICAL',createdAt:'2026-09-19T08:48:00',updatedAt:'2026-09-19T08:48:00',summary:'Vulnerabilidad crítica de acceso pendiente de revisión.',source:'NOV',originLabel:'Novedades · Vulnerabilidades',recommendedAction:'Escalar y aprobar con prioridad.'},
  {id:'c6',category:'NOVEDADES',subtype:'Incidente',code:'NOV-2026-0135',title:'Persona agresiva intentó ingresar',company:'Galvarino',companyCode:'GAL',client:'Banco del Sur',city:'Guayaquil',point:'Sucursal Centro',post:'Puesto 1',responsible:'Diego Torres',zone:'Zona Costa',region:'Costa Sur',status:'PENDING',priority:'HIGH',createdAt:'2026-09-18T14:30:00',updatedAt:'2026-09-18T14:31:00',summary:'Incidente de seguridad en espera de aprobación.',source:'NOV',originLabel:'Novedades · Incidentes',recommendedAction:'Validar hechos y definir publicación al cliente.'},
  {id:'c7',category:'NOVEDADES',subtype:'Reasignación',code:'REA-2026-0048',title:'Falto en Control Patio 3',company:'Galvarino',companyCode:'GAL',client:'DP World',city:'Guayaquil',point:'Patio 3',post:'Control Patio 3',responsible:'Coordinación Galvarino',zone:'Zona Costa',region:'Costa Sur',status:'ESCALATED',priority:'HIGH',createdAt:'2026-09-19T05:52:00',updatedAt:'2026-09-19T06:03:00',summary:'Se requiere cobertura por ausencia de agente asignado.',source:'NOV',originLabel:'Novedades · Reasignaciones',recommendedAction:'Confirmar reemplazo y restablecer cobertura.'},
  {id:'c8',category:'ALARMAS',subtype:'Intrusión',code:'ALM-2026-0203',title:'Sensor perimetral activado',company:'Seguridad Integral S.A.',companyCode:'SISA',client:'TPG',city:'Guayaquil',point:'Acceso Sur',post:'Cerco Perimetral',responsible:'Operador de Consola 1',zone:'Zona Costa',region:'Costa Sur',status:'NEW',priority:'HIGH',createdAt:'2026-09-19T11:02:00',updatedAt:'2026-09-19T11:02:00',summary:'Alarma electrónica recién recibida desde panel perimetral.',source:'ALM',originLabel:'Alarmas electrónicas',recommendedAction:'Reconocer y verificar con puesto.'},
  {id:'c9',category:'ALARMAS',subtype:'Control de acceso',code:'ALM-2026-0198',title:'Puerta de cuarto técnico abierta',company:'Galvarino',companyCode:'GAL',client:'Bananera El Oro',city:'Machala',point:'Muelle Sur',post:'Cuarto Técnico',responsible:'Operador de Consola 2',zone:'Zona Costa',region:'Costa Sur',status:'ACKNOWLEDGED',priority:'MEDIUM',createdAt:'2026-09-19T10:41:00',updatedAt:'2026-09-19T10:43:00',summary:'Alarma reconocida, esperando confirmación desde el punto.',source:'ALM',originLabel:'Alarmas electrónicas',recommendedAction:'Dar seguimiento hasta resolución o incidente.'},
  {id:'c10',category:'ALARMAS',subtype:'CCTV',code:'ALM-2026-0189',title:'Pérdida de video en cámara de acceso',company:'Litoral Custodia',companyCode:'LIT',client:'Edificio Corporativo',city:'Guayaquil',point:'Torre A',post:'Sala de Control',responsible:'Operador de Consola 3',zone:'Zona Costa',region:'Costa Centro',status:'ESCALATED',priority:'HIGH',createdAt:'2026-09-19T09:25:00',updatedAt:'2026-09-19T09:44:00',summary:'Escalada a técnico por pérdida sostenida de video.',source:'ALM',originLabel:'Alarmas electrónicas',recommendedAction:'Esperar respuesta técnica y mantener vigilancia alterna.'},
  {id:'c11',category:'CONSIGNAS',subtype:'Reasignación',code:'REA-2026-0047',title:'Cobertura de turno noche',company:'Sur Custodia',companyCode:'SUR',client:'Bananera El Oro',city:'Machala',point:'Muelle Sur',post:'Acceso Muelle Sur',responsible:'Pedro Vera',zone:'Zona Costa',region:'Costa Sur',status:'COMPLETED',priority:'MEDIUM',createdAt:'2026-09-18T17:40:00',updatedAt:'2026-09-18T18:05:00',summary:'Reasignación resuelta y puesto cubierto.',source:'CNS',originLabel:'Consignas · Reasignaciones',recommendedAction:'Sin acción inmediata.'},
  {id:'c12',category:'NOVEDADES',subtype:'Hallazgo',code:'NOV-2026-0131',title:'Foco quemado en pasillo lateral',company:'Seguridad Integral S.A.',companyCode:'SISA',client:'Retail Plaza',city:'Guayaquil',point:'Local Este',post:'Puesto 2',responsible:'Carla Méndez',zone:'Zona Costa',region:'Costa Sur',status:'APPROVED',priority:'LOW',createdAt:'2026-09-18T09:10:00',updatedAt:'2026-09-18T09:35:00',summary:'Hallazgo aprobado y visible para el cliente.',source:'NOV',originLabel:'Novedades · Hallazgos',recommendedAction:'Monitorear cierre por parte del cliente.'},
];
*/

const scopeByUser:Record<UatUser,Scope>={
  presidente:{label:'Alcance: nacional / todas las compañías',companies:null},
  ggeneral:{label:'Alcance: nacional / todas las compañías',companies:null},
  dlatam:{label:'Alcance: nacional / todas las compañías',companies:null},
  don:{label:'Alcance: nacional / todas las compañías',companies:null},
  dnacional:{label:'Alcance: nacional / todas las compañías',companies:null},
  dzonal:{label:'Alcance: compañías / Zona Costa',companies:['GAL','SISA','LIT','SUR'],zone:'Zona Costa'},
  jregional:{label:'Alcance: compañías / Región Costa Sur',companies:['GAL','SISA','SUR'],region:'Costa Sur'},
  coord:{label:'Alcance: compañías asociadas',companies:null},
  asistente:{label:'Alcance: compañías asociadas',companies:null},
  supervisor:{label:'Alcance: 1 compañía / Galvarino',companies:['GAL']},
  agente:{label:'Alcance: 1 compañía / Galvarino',companies:['GAL']},
  cliente:{label:'Alcance restringido',companies:['GAL']},
  monitor:{label:'Monitorista',companies:null},
};

const DEFAULT_TO=toGuayaquilDateKey(new Date());
const from=new Date(`${DEFAULT_TO}T12:00:00Z`); from.setUTCDate(from.getUTCDate()-30);
const DEFAULT_FROM=from.toISOString().slice(0,10);
const EMPTY_FILTERS:Filters={category:'ALL',query:'',city:'',company:'ALL',client:'',point:'',post:'',status:'ALL',responsible:'',dateFrom:DEFAULT_FROM,dateTo:DEFAULT_TO};

const categoryLabel=(value:ItemCategory)=>value==='CONSIGNAS'?'Incumplimientos':value==='NOVEDADES'?'Novedades':value==='VISINT'?'VISINT':'Alarmas electrónicas';
const categoryClass=(value:ItemCategory)=>value==='CONSIGNAS'?'consignas':value==='NOVEDADES'?'novedades':value==='VISINT'?'visint':'alarmas';
const categoryIcon=(value:ItemCategory)=>value==='CONSIGNAS'?<ClipboardList size={15}/>:value==='NOVEDADES'?<FileWarning size={15}/>:value==='VISINT'?<ScanFace size={15}/>:<BellRing size={15}/>;
const statusLabel=(value:ItemStatus)=>({PENDING:'Pendiente',CONFIRMED:'Confirmada',IN_PROGRESS:'En curso',OVERDUE:'Vencida',COMPLETED:'Completada',APPROVED:'Aprobada',DISCARDED:'Descartada',NEW:'Nueva',ACKNOWLEDGED:'Reconocida',ESCALATED:'Escalada',RESOLVED:'Resuelta',CRITICAL:'Crítica',DRAFT:'Borrador',FINALIZED:'Finalizado'}[value]);
const statusClass=(value:ItemStatus)=>({PENDING:'warning',CONFIRMED:'info',IN_PROGRESS:'info',OVERDUE:'danger',COMPLETED:'success',APPROVED:'success',DISCARDED:'neutral',NEW:'info',ACKNOWLEDGED:'info',ESCALATED:'warning',RESOLVED:'success',CRITICAL:'danger',DRAFT:'neutral',FINALIZED:'success'}[value]);
const priorityClass=(value:Priority)=>({LOW:'neutral',MEDIUM:'info',HIGH:'warning',CRITICAL:'danger'}[value]);
const priorityLabel=(value:Priority)=>({LOW:'Baja',MEDIUM:'Media',HIGH:'Alta',CRITICAL:'Crítica'}[value]);
const dateOnly=(value:string)=>/([zZ]|[+-]\d{2}:\d{2})$/.test(value)?toGuayaquilDateKey(new Date(value)):value.slice(0,10);
const unique=(values:string[])=>Array.from(new Set(values)).sort((a,b)=>a.localeCompare(b,'es'));
function withinScope(row:ConsoleItem,scope:Scope){ if(row.id.startsWith('incident:')||row.id.startsWith('operator:')||row.id.startsWith('panic:')||row.id.startsWith('visint:'))return true; if(scope.companies && !scope.companies.includes(row.companyCode)) return false; if(scope.zone && row.zone!==scope.zone) return false; if(scope.region && row.region!==scope.region) return false; return true; }
function validateRange(from:string,to:string){ if(!from||!to) return 'Debe elegir siempre una fecha inicio y una fecha fin.'; if(to<from) return 'La fecha fin no puede ser menor que la fecha inicio.'; const start=new Date(`${from}T00:00:00`); const max=new Date(start); max.setFullYear(max.getFullYear()+1); const end=new Date(`${to}T23:59:59`); return end>max?'El período consultado no puede ser mayor a 1 año.':''; }

const severityToPriority=(value:IncidentSeverity|''):Priority=>value==='CRITICAL'?'CRITICAL':value==='MAJOR'?'HIGH':value==='MODERATE'?'MEDIUM':'LOW';
const operationalReportStatus=(value:string):ItemStatus=>{
  const status=value?.trim().toUpperCase();
  return status==='CONFIRMED'||status==='APPROVED'||status==='DISCARDED'||status==='FINALIZED'?status:'PENDING';
};
const incidentToConsoleItem=(record:IncidentRecord):ConsoleItem=>({
  id:`incident:${record.id}`,category:'NOVEDADES',subtype:'Incidente',code:record.code,title:record.title||'Incidente sin título',
  evidenceEventId:record.id,photoCount:(record.descriptionImages?.length||0)+(record.resolutionImages?.length||0)+(record.sanctionImages?.length||0),
  company:record.company||'—',companyCode:record.companyCode||'',companyId:record.companyId,client:record.client||'—',city:record.city||'—',point:record.point||'—',post:record.post||'—',
  responsible:(record.collaboratorNames??[]).join(', ')||'Operador de Consola',zone:'Zona Costa',region:'Costa Sur',status:record.status,priority:severityToPriority(record.severity),
  createdAt:record.createdAt||record.updatedAt,updatedAt:record.updatedAt,summary:record.description||'Incidente en elaboración.',source:'NOV',originLabel:`Novedades · Incidentes · ${record.incidentType||record.subcategory||'Sin clasificar'}`,
  recommendedAction:record.status==='DRAFT'?'Completar y finalizar la notificación del incidente.':record.coverageAssignmentId
    ?`Cobertura aplicada en Asignaciones: ${record.replacementEmployeeName || 'agente seleccionado'}.`
    :'Incidente finalizado; puede reabrirse para edición desde Consola.'
});
const operatorReportToConsoleItem=(record:OperatorReport,location?:LocationOption):ConsoleItem=>({
  id:`operator:${record.reportId}`,category:'NOVEDADES',subtype:record.type==='INCIDENT'?'Incidente':record.type==='FINDING'?'Hallazgo':'Vulnerabilidad',
  evidenceEventId:record.reportId,photoCount:record.photoCount||0,
  code:`OPR-${record.reportId.slice(0,8).toUpperCase()}`,title:record.title,company:record.companyName||location?.company||'Sin dato',companyCode:record.companyCode||location?.companyCode||'',companyId:record.companyId||location?.companyId||undefined,client:record.clientName||location?.client||'Sin dato',city:record.city||location?.city||'Sin dato',
  point:record.pointName||'Sin dato',post:record.postName||'Sin dato',responsible:record.username||'SGI Operador',zone:'',region:'',
  status:operationalReportStatus(record.status),priority:record.severity,createdAt:record.createdAt,updatedAt:record.occurredAt,
  summary:record.description,source:'NOV',originLabel:`Novedades · ${record.type==='INCIDENT'?'Incidentes':record.type==='FINDING'?'Hallazgos':'Vulnerabilidades'} · ${record.category}`,
  recommendedAction:'Validar el reporte recibido desde SGI Operador.'
});
const panicToConsoleItem=(alarm:PanicAlarm):ConsoleItem=>({
  id:`panic:${alarm.id}`,category:'ALARMAS',subtype:'Pánico',code:`PAN-${alarm.id.slice(0,8).toUpperCase()}`,
  title:'Botón de Pánico activado',company:alarm.companyName,companyCode:'',companyId:alarm.companyId,
  client:alarm.clientName,city:alarm.city,point:alarm.pointName,post:alarm.postName,responsible:alarm.employeeName,
  zone:'',region:'',status:alarm.status,priority:'CRITICAL',createdAt:alarm.triggeredAt,
  updatedAt:alarm.resolvedAt||alarm.acknowledgedAt||alarm.triggeredAt,
  summary:`${alarm.employeeName} activó el botón de Pánico desde ${alarm.pointName} · ${alarm.postName}.`,source:'ALM',originLabel:'Alarmas electrónicas · Pánico',
  recommendedAction:alarm.status==='NEW'?'Contactar al agente y reconocer la alarma.':alarm.status==='ACKNOWLEDGED'?'Registrar la atención y resolver la alarma.':alarm.resolutionNote||'Alarma resuelta.'
});

/** Ejecución que VISINT marcó como "no cumple" el umbral: queda pendiente hasta que el monitorista la revisa. */
/** Estados como Alarmas electrónicas: Nueva (sin revisar), Reconocida (no cumple, falta el incidente) y Resuelta
 *  (descartada, o confirmada con su incidente ya finalizado). */
const visintStatus=(x:VisintException,incidentFinalized:boolean):ItemStatus=>
  x.monitorDecision==='DISMISSED'?'RESOLVED':x.monitorDecision==='CONFIRMED'?(incidentFinalized?'RESOLVED':'ACKNOWLEDGED'):'NEW';
const visintToConsoleItem=(x:VisintException,incidentFinalized=false):ConsoleItem=>({
  id:`visint:${x.reviewId}`,category:'VISINT',subtype:moduleLabel(x.module),code:`VIS-${x.reviewId.slice(0,8).toUpperCase()}`,
  title:`${x.taskName||x.groupName||'Ejecución'} no cumple el umbral de VISINT`,evidenceEventId:x.executionId,
  company:x.companyName||'—',companyCode:x.companyCode||'',companyId:x.companyId,client:x.clientName||'—',city:x.city||'—',
  point:x.pointName||'—',post:x.postName||'—',responsible:x.employeeName||'Agente sin ficha',zone:'',region:'',
  status:visintStatus(x,incidentFinalized),
  priority:x.monitorDecision?'MEDIUM':'HIGH',createdAt:x.executedAt,updatedAt:x.monitorAt||x.reviewedAt||x.executedAt,
  summary:`VISINT evaluó la foto de ${moduleLabel(x.module).toLowerCase()}${x.groupName?` (${x.groupName})`:''} con ${x.matchScore==null?'una coincidencia insuficiente':`${Math.round(x.matchScore*100)} % de coincidencia`}; el umbral exigido es ${Math.round(x.matchThreshold*100)} %. ${x.findings??''}`.trim(),
  source:'VIS',originLabel:`VISINT · ${moduleLabel(x.module)}`,
  recommendedAction:x.monitorDecision?'Revisión del monitorista registrada.':'Revisar la foto contra la referencia y confirmar que no cumple (con la acción correctiva) o descartar la alerta.',
  visint:x
});
/** subcategory/incidentType: tipo del catálogo de incidentes (categoría Servicio) que se preselecciona al notificar. */
const NON_COMPLIANCE:Record<NonCompliance['kind'],{label:string;title:string;code:string;action:string;subcategory:string;incidentType:string;severity:IncidentSeverity;sanctionSeverity:'LOW'|'MEDIUM'}>={
  RELEVO:{label:'Relevo no realizado',title:'Relevo no registrado',code:'REV',action:'Contactar al Agente y confirmar si tomó el Puesto; registrar la novedad si no se presentó.',subcategory:'Asistencia y Puntualidad',incidentType:'Relevo tardío',severity:'MODERATE',sanctionSeverity:'MEDIUM'},
  BITACORA:{label:'Bitácora sin registros',title:'Bitácora sin registros en el turno',code:'BIT',action:'Verificar con el Agente si hubo ingresos o salidas sin registrar.',subcategory:'Cumplimiento Operativo',incidentType:'Bitácora incompleta',severity:'MINOR',sanctionSeverity:'LOW'},
  CONSIGNA:{label:'Consigna no cumplida',title:'Consigna no cumplida',code:'CNS',action:'Revisar la consigna con el Agente y su supervisor.',subcategory:'Cumplimiento Operativo',incidentType:'Falta de cumplimiento de consignas',severity:'MINOR',sanctionSeverity:'LOW'},
  PATRULLA:{label:'Patrulla no ejecutada',title:'Patrulla no ejecutada',code:'PAT',action:'Revisar con el Agente por qué no ejecutó la patrulla programada.',subcategory:'Cumplimiento Operativo',incidentType:'Patrulla no ejecutada',severity:'MINOR',sanctionSeverity:'LOW'},
  PATRULLA_INCOMPLETA:{label:'Patrulla incompleta',title:'Patrulla incompleta',code:'PTI',action:'Revisar con el Agente por qué no completó la patrulla.',subcategory:'Cumplimiento Operativo',incidentType:'Patrulla no ejecutada',severity:'MINOR',sanctionSeverity:'LOW'}
};
const SANCTION_STATUS:Record<string,string>={PENDING_APPROVAL:'pendiente de aprobación',REGISTERED:'registrada',IMPUGNED:'impugnada',FIRM:'firme',ANNULLED:'anulada',REJECTED:'rechazada'};
const nonComplianceToConsoleItem=(x:NonCompliance):ConsoleItem=>{
  const meta=NON_COMPLIANCE[x.kind];
  const window=x.expectedTo?`${formatDateTime(x.expectedFrom)} – ${formatDateTime(x.expectedTo)}`:formatDateTime(x.expectedFrom);
  return {
    id:`noncompliance:${x.id}`,category:'CONSIGNAS',subtype:meta.label,code:`${meta.code}-${x.id.split(':')[1].slice(0,8).toUpperCase()}`,
    title:meta.title,company:x.companyName||'—',companyCode:x.companyCode||'',companyId:x.companyId,client:x.clientName||'—',city:x.city||'—',
    point:x.pointName||'—',post:x.postName||'—',responsible:x.employeeName||'Agente sin ficha',zone:'',region:'',
    status:'OVERDUE',priority:x.kind==='RELEVO'?'HIGH':'MEDIUM',createdAt:x.expectedFrom,updatedAt:x.expectedTo||x.expectedFrom,
    summary:`${x.detail} Turno: ${window}`,source:'CNS',originLabel:`Incumplimientos · ${meta.label}`,
    recommendedAction:x.sanctionId?`Sanción automática ${SANCTION_STATUS[x.sanctionStatus||'']||x.sanctionStatus||'generada'}.`:meta.action,
    nonCompliance:x
  };
};
const canDecideVisint=(user:UatUser)=>user==='monitor'||user==='coord'||user==='asistente';

export default function ConsolaMonitor({initialCaseId='',notificationTarget}:{initialCaseId?:string,notificationTarget?:{id:string}|null}){
  const user=getUser();
  const scope=scopeByUser[user];
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [dateReset,setDateReset]=useState(0);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(EMPTY_FILTERS);
  const [searching,setSearching]=useState(false);
  const [showSanctions,setShowSanctions]=useState(false);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selectedId,setSelectedId]=useState('');
  const [detailId,setDetailId]=useState('');
  const detailTrigger=useRef<HTMLButtonElement|null>(null);
  const resultsHeading=useRef<HTMLHeadingElement>(null);
  const incidentHeading=useRef<HTMLHeadingElement>(null);
  const [incidents,setIncidents]=useState<IncidentRecord[]>([]);
  const [incidentsError,setIncidentsError]=useState('');
  const [incidentsRefresh,setIncidentsRefresh]=useState(0);
  const [operatorReports,setOperatorReports]=useState<OperatorReport[]>([]);
  const [panicAlarms,setPanicAlarms]=useState<PanicAlarm[]>([]);
  const [panicError,setPanicError]=useState('');
  const [panicNote,setPanicNote]=useState('');
  const [panicSaving,setPanicSaving]=useState(false);
  useEffect(()=>{setPanicNote('');setPanicError('')},[detailId]);
  const [visintExceptions,setVisintExceptions]=useState<VisintException[]>([]);
  const [nonCompliance,setNonCompliance]=useState<NonCompliance[]>([]);
  const [nonComplianceError,setNonComplianceError]=useState('');
  const [nonComplianceRefresh,setNonComplianceRefresh]=useState(0);
  const [visintComment,setVisintComment]=useState('');
  const [visintBusy,setVisintBusy]=useState(false);
  const [visintError,setVisintError]=useState('');
  const [notificationReport,setNotificationReport]=useState<OperatorReport|null>(null);
  const [notificationError,setNotificationError]=useState('');
  const [notificationLoading,setNotificationLoading]=useState(false);
  useEffect(()=>{
    let current=true;
    setNotificationReport(null);setNotificationError('');setNotificationLoading(false);
    if(notificationTarget){
      setDetailId('');setIncidentEditorOpen(false);setNotificationLoading(true);
      void api.operationalReport(notificationTarget.id).then(report=>{
        if(current){setNotificationReport(report as OperatorReport);setDetailId(`operator:${report.reportId}`)}
      }).catch(()=>{if(current)setNotificationError('No se pudo abrir la notificación. El caso puede estar fuera de su alcance actual.')})
        .finally(()=>{if(current)setNotificationLoading(false)});
    }
    return ()=>{current=false};
  },[notificationTarget,user]);
  const [incidentEditorOpen,setIncidentEditorOpen]=useState(false);
  useEffect(()=>{
    if(incidentEditorOpen)incidentHeading.current?.focus();
  },[incidentEditorOpen]);
  const [editingIncidentId,setEditingIncidentId]=useState('');
  /** Incidente nuevo ya cargado con los datos de una excepción de VISINT (Generar sanción). */
  const [incidentDraft,setIncidentDraft]=useState<IncidentRecord|null>(null);
  const [locationOptions,setLocationOptions]=useState<LocationOption[]>([]);
  const [locationsLoading,setLocationsLoading]=useState(true);
  const [locationsError,setLocationsError]=useState('');
  const [locationsRefresh,setLocationsRefresh]=useState(0);
  const [obsintOpen,setObsintOpen]=useState(false);
  const [obsintEnabled,setObsintEnabled]=useState(false);

  useEffect(()=>{
    let current=true;
    setObsintEnabled(false);
    void obsintApi.access().then(access=>{if(current)setObsintEnabled(access.enabled)}).catch(()=>{if(current)setObsintEnabled(false)});
    return()=>{current=false};
  },[user]);

  useEffect(()=>{
    let current=true;
    setIncidents([]);
    void api.incidents().then(records=>{if(current){setIncidents(records as IncidentRecord[]);setIncidentsError('')}})
      .catch(()=>{if(current)setIncidentsError('No se pudieron cargar los incidentes guardados en SGI: Comando.')});
    return ()=>{current=false};
  },[user,incidentsRefresh]);

  useEffect(()=>{
    let current=true;
    setLocationsLoading(true);
    setLocationsError('');
    void Promise.all([api.clients(),api.serviceOverview()]).then(([catalog,overview])=>{
      if(!current)return;
      const clients=new Map((catalog as ClientOption[]).map(client=>[client.id,client]));
      const seen=new Set<string>();
      const locations=(overview.rows as ServiceLocationRow[]).flatMap(row=>{
        const client=clients.get(row.clientId);
        if(row.state==='INACTIVE'||!client||!row.postId||seen.has(row.postId))return [];
        seen.add(row.postId);
        return [{clientId:client.id,client:client.name,pointId:row.pointId,point:row.pointName,postId:row.postId,postCode:row.postCode,post:row.postName,companyId:row.companyId,company:row.companyName,companyCode:'',city:''}];
      }).sort((a,b)=>a.client.localeCompare(b.client,'es')||a.point.localeCompare(b.point,'es')||a.post.localeCompare(b.post,'es'));
      setLocationOptions(locations);
    }).catch(()=>{
      if(!current)return;
      setLocationOptions([]);
      setLocationsError('No se pudo cargar el catálogo de clientes y ubicaciones.');
    }).finally(()=>{if(current)setLocationsLoading(false)});
    return ()=>{current=false};
  },[user,locationsRefresh]);

  useEffect(()=>{
    let current=true;
    setOperatorReports([]);
    void api.operationalReports().then(data=>{if(current)setOperatorReports(data as OperatorReport[])})
      .catch(()=>{if(current)setOperatorReports([])});
    return ()=>{current=false};
  },[user]);
  useEffect(()=>{
    let current=true;
    const refresh=()=>void api.panicAlarms(`${DEFAULT_FROM}T00:00:00Z`).then(data=>{
      if(current){setPanicAlarms(data as PanicAlarm[]);setPanicError('')}
    }).catch(()=>{if(current)setPanicError('No se pudieron actualizar las alarmas de Pánico.')});
    refresh(); const timer=window.setInterval(refresh,PANIC_ALARMS_REFRESH_MS);
    return()=>{current=false;window.clearInterval(timer)};
  },[user]);
  useEffect(()=>{
    let current=true;
    setVisintExceptions([]);
    void api.visintExceptions().then(data=>{if(current)setVisintExceptions(data as VisintException[])})
      .catch(()=>{if(current)setVisintExceptions([])});
    return ()=>{current=false};
  },[user]);

  const {dateFrom:appliedFrom,dateTo:appliedTo}=appliedFilters;
  useEffect(()=>{
    if(validateRange(appliedFrom,appliedTo))return;
    let current=true;
    setNonCompliance([]);
    setNonComplianceError('');
    void api.nonCompliance(appliedFrom,appliedTo).then(data=>{if(current)setNonCompliance(data as NonCompliance[])})
      .catch(()=>{if(current)setNonComplianceError('No se pudieron consultar los incumplimientos para el rango seleccionado.')});
    return ()=>{current=false};
  },[user,appliedFrom,appliedTo,nonComplianceRefresh]);
  const incidentRows=useMemo(()=>incidents.map(incidentToConsoleItem),[incidents]);
  const visintRows=useMemo(()=>{
    const finalized=new Set(incidents.filter(x=>x.visintReviewId&&x.status==='FINALIZED').map(x=>x.visintReviewId));
    return visintExceptions.map(x=>visintToConsoleItem(x,finalized.has(x.reviewId)));
  },[visintExceptions,incidents]);
  const nonComplianceRows=useMemo(()=>nonCompliance.map(nonComplianceToConsoleItem),[nonCompliance]);
  const locationsByPoint=useMemo(()=>new Map(locationOptions.map(location=>[location.pointId,location])),[locationOptions]);
  const incidentReportIds=useMemo(()=>new Set(incidents.map(incident=>incident.operationalReportId).filter(Boolean)),[incidents]);
  const operatorRows=useMemo(()=>operatorReports
    .filter(report=>!incidentReportIds.has(report.reportId))
    .map(report=>operatorReportToConsoleItem(report,locationsByPoint.get(report.pointId))),[operatorReports,locationsByPoint,incidentReportIds]);
  //const allRows=useMemo(()=>[...operatorRows,...DATA,...incidentRows],[operatorRows,incidentRows]);
  const allRows=useMemo(()=>[...panicAlarms.map(panicToConsoleItem),...operatorRows,...incidentRows,...visintRows,...nonComplianceRows,...(notificationReport&&!operatorRows.some(row=>row.id===`operator:${notificationReport.reportId}`)&&!incidentReportIds.has(notificationReport.reportId)?[operatorReportToConsoleItem(notificationReport,locationsByPoint.get(notificationReport.pointId))]:[])],[panicAlarms,operatorRows,incidentRows,visintRows,nonComplianceRows,notificationReport,locationsByPoint,incidentReportIds]);
  const scoped=useMemo(()=>allRows.filter(x=>withinScope(x,scope)),[allRows,scope]);
  // El caso que llega desde Dashboard o una notificación se abre una sola vez. `scoped` cambia en cada
  // actualización (pánicos cada 15 s): sin esta marca, el detalle se volvía a abrir después de cerrarlo.
  const openedInitialCase=useRef('');
  useEffect(()=>{
    if(!initialCaseId){openedInitialCase.current='';return}
    if(openedInitialCase.current===initialCaseId||!scoped.some(row=>row.id===initialCaseId))return;
    openedInitialCase.current=initialCaseId;setDetailId(initialCaseId);
  },[initialCaseId,scoped]);
  const cities=useMemo(()=>unique(scoped.map(x=>x.city)),[scoped]);
  const companies=useMemo(()=>unique(scoped.map(x=>x.company)),[scoped]);
  const clients=useMemo(()=>unique(scoped.map(x=>x.client)),[scoped]);
  const points=useMemo(()=>filters.client ? unique(scoped.filter(x=>x.client===filters.client).map(x=>x.point)) : [],[scoped,filters.client]);
  const posts=useMemo(()=>filters.point ? unique(scoped.filter(x=>x.point===filters.point).map(x=>x.post)) : [],[scoped,filters.point]);
  const responsibles=useMemo(()=>filters.company!=='ALL' ? unique(scoped.filter(x=>x.company===filters.company).map(x=>x.responsible)) : [],[scoped,filters.company]);
  const dateError=useMemo(()=>validateRange(filters.dateFrom,filters.dateTo),[filters.dateFrom,filters.dateTo]);
  const appliedDateError=useMemo(()=>validateRange(appliedFilters.dateFrom,appliedFilters.dateTo),[appliedFilters.dateFrom,appliedFilters.dateTo]);

  const rows=useMemo(()=>{
    if(appliedDateError) return [];
    return scoped.filter(row=>{
      if(appliedFilters.category!=='ALL' && row.category!==appliedFilters.category) return false;
      const q=appliedFilters.query.trim().toLowerCase();
      if(q && !`${row.code} ${row.title} ${row.client} ${row.point} ${row.post} ${row.responsible} ${row.summary} ${row.subtype}`.toLowerCase().includes(q)) return false;
      if(appliedFilters.city && row.city!==appliedFilters.city) return false;
      if(appliedFilters.company!=='ALL' && row.company!==appliedFilters.company) return false;
      if(appliedFilters.client && row.client!==appliedFilters.client) return false;
      if(appliedFilters.point && row.point!==appliedFilters.point) return false;
      if(appliedFilters.post && row.post!==appliedFilters.post) return false;
      if(appliedFilters.status!=='ALL' && row.status!==appliedFilters.status) return false;
      if(appliedFilters.responsible && row.responsible!==appliedFilters.responsible) return false;
      const d=dateOnly(row.updatedAt); if(d<appliedFilters.dateFrom || d>appliedFilters.dateTo) return false;
      return true;
    }).sort((a,b)=>b.updatedAt.localeCompare(a.updatedAt));
  },[scoped,appliedFilters,appliedDateError]);
  const pagedRows=useMemo(()=>pageSlice(rows,page,pageSize),[rows,page,pageSize]);
  useEffect(()=>{if(page!==pagedRows.current)setPage(pagedRows.current)},[page,pagedRows.current]);

  const inspected=detailId?scoped.find(x=>x.id===detailId)??null:null;
  // Todos los casos (incumplimientos, incidentes, pánicos y VISINT) se abren en el mismo panel lateral (§5.13).
  const sharedDetailOpen=Boolean(inspected&&!incidentEditorOpen);
  const wasSharedDetailOpen=useRef(false);
  useEffect(()=>{
    if(wasSharedDetailOpen.current&&!sharedDetailOpen&&!detailId&&!incidentEditorOpen){
      const trigger=detailTrigger.current;
      detailTrigger.current=null;
      (trigger?.isConnected?trigger:resultsHeading.current)?.focus({preventScroll:true});
    }
    wasSharedDetailOpen.current=sharedDetailOpen;
  },[sharedDetailOpen,detailId,incidentEditorOpen]);
  const editingIncident=editingIncidentId?incidents.find(x=>x.id===editingIncidentId)??null:null;
  /** Incidente notificado desde cada excepción de VISINT (el más reciente). */
  const visintIncidents=useMemo(()=>{
    const out=new Map<string,VisintSanctionIncident>();
    [...incidents].sort((a,b)=>(a.updatedAt||'').localeCompare(b.updatedAt||'')).forEach(x=>{
      if(x.visintReviewId)out.set(x.visintReviewId,{id:x.id,code:x.code,status:x.status,sanction:!!x.sanction});
    });
    return out;
  },[incidents]);
  const metrics=useMemo(()=>({
    attention: scoped.filter(x=>['PENDING','OVERDUE','NEW','CRITICAL','ESCALATED'].includes(x.status)).length,
    reassign: scoped.filter(x=>x.subtype==='Reasignación' && !['COMPLETED','RESOLVED','APPROVED','DISCARDED'].includes(x.status)).length,
    consignas: scoped.filter(x=>x.category==='CONSIGNAS' && ['PENDING','IN_PROGRESS','OVERDUE'].includes(x.status)).length,
    novedades: scoped.filter(x=>x.category==='NOVEDADES' && ['PENDING','CRITICAL','ESCALATED'].includes(x.status)).length,
    alarmas: scoped.filter(x=>x.category==='ALARMAS' && ['NEW','ACKNOWLEDGED','ESCALATED','CRITICAL'].includes(x.status)).length,
    critical: scoped.filter(x=>x.priority==='CRITICAL' || x.status==='CRITICAL').length,
  }),[scoped]);

  function set<K extends keyof Filters>(key:K,value:Filters[K]){ setFilters(prev=>({...prev,[key]:value})); }
  /** Pestañas de la bandeja: la categoría se aplica al instante, sin esperar a Buscar; los demás filtros quedan como estaban aplicados. */
  function pickCategory(category:Filters['category']){ setShowSanctions(false);setFilters(prev=>({...prev,category}));setAppliedFilters(prev=>({...prev,category}));setPage(0); }
  function setClient(value:string){ setFilters(prev=>({...prev,client:value,point:'',post:''})); }
  function setPoint(value:string){ setFilters(prev=>({...prev,point:value,post:''})); }
  function setCompany(value:string){ setFilters(prev=>({...prev,company:value,responsible:''})); }
  function clear(){setDateReset(value=>value+1);setNonComplianceRefresh(value=>value+1);setFilters(EMPTY_FILTERS);setAppliedFilters(EMPTY_FILTERS);setPage(0); }
  async function search(){
    if(dateError||searching)return;
    setAppliedFilters({...filters});setNonComplianceRefresh(value=>value+1);setPage(0);setSearching(true);
    try{
      const [incidentRecords,reportRecords,alarms,visintRecords]=await Promise.all([api.incidents(),api.operationalReports(),
        api.panicAlarms(`${filters.dateFrom}T00:00:00Z`),api.visintExceptions(filters.dateFrom,filters.dateTo).catch(()=>null)]);
      if(getUser()===user){setIncidents(incidentRecords as IncidentRecord[]);setIncidentsError('');setOperatorReports(reportRecords as OperatorReport[]);setPanicAlarms(alarms as PanicAlarm[]);setPanicError('');if(visintRecords)setVisintExceptions(visintRecords as VisintException[])}
    }catch{if(getUser()===user)setIncidentsError('No se pudieron actualizar los casos guardados.')}
    finally{setSearching(false)}
  }
  function exportCsv(){
    const header=['Categoría','Subtipo','Código','Título','Cliente','Compañía','Ciudad','Punto','Puesto','Responsable','Estado','Prioridad','Última actualización'];
    const body=rows.map(r=>[categoryLabel(r.category),r.subtype,r.code,r.title,r.client,r.company,r.city,r.point,r.post,r.responsible,statusLabel(r.status),priorityLabel(r.priority),formatDateTime(r.updatedAt,{keepTimeTogether:false})]);
    downloadCsv('consola_operativa.csv',[header,...body]);
  }

  useEffect(()=>{setVisintComment('');setVisintError('')},[detailId]);
  async function decideVisint(item:VisintException,decision:'CONFIRMED'|'DISMISSED'){
    if(!visintComment.trim()){setVisintError(decision==='CONFIRMED'?'Describa la acción correctiva para confirmar que no cumple.':'Indique por qué la ejecución sí cumple para descartar la alerta.');return}
    setVisintBusy(true);setVisintError('');
    try{
      const updated=await api.decideVisintException(item.reviewId,decision,visintComment.trim()) as VisintException;
      setVisintExceptions(prev=>prev.map(x=>x.reviewId===updated.reviewId?updated:x));setVisintComment('');
    }catch(error){
      const body=(error as {body?:string})?.body;let message='No fue posible registrar la revisión.';
      if(body){try{message=JSON.parse(body).message||message}catch{message=body}}
      setVisintError(message);
    }finally{setVisintBusy(false)}
  }
  function openNewIncident(){setDetailId('');setEditingIncidentId('');setIncidentDraft(null);setIncidentEditorOpen(true);}
  /** Generar sanción desde una excepción de VISINT confirmada: incidente con Ubicación, agente y "¿Genera sanción?" = Sí. */
  function openSanctionFromVisint(x:VisintException){
    const location=locationOptions.find(l=>l.postId===x.postId)??locationOptions.find(l=>l.pointId===x.pointId);
    const task=x.taskName||x.groupName||'Ejecución';
    const score=x.matchScore==null?'coincidencia insuficiente':`${Math.round(x.matchScore*100)} % de coincidencia`;
    setIncidentDraft({
      title:`VISINT · ${task} no cumple el umbral`,
      clientId:location?.clientId??'',client:location?.client??x.clientName??'',
      pointId:x.pointId,point:location?.point??x.pointName??'',postId:x.postId,post:location?.post??x.postName??'',
      companyId:location?.companyId??x.companyId,company:location?.company??x.companyName??'',companyCode:location?.companyCode??x.companyCode??'',city:location?.city??x.city??'',
      collaboratorIds:[x.employeeId],collaboratorNames:[x.employeeName??'Agente'],
      description:`VISINT evaluó la foto de ${moduleLabel(x.module).toLowerCase()} (${task}) con ${score}; el umbral exigido es ${Math.round(x.matchThreshold*100)} %. Revisión del monitorista: ${x.monitorComment??''}`,
      sanction:true,
      sanctionDescription:`Incumplimiento confirmado por el monitorista: ${task} no cumple el estándar (VISINT ${x.reasonCode??''}).`,
      visintReviewId:x.reviewId,
    } as IncidentRecord);
    setEditingIncidentId('');setDetailId('');setIncidentEditorOpen(true);
  }
  /** Notificar Incidente desde un incumplimiento: Ubicación, agente, tipo del catálogo (Servicio) y sanción precargados. */
  function openIncidentFromNonCompliance(x:NonCompliance){
    const meta=NON_COMPLIANCE[x.kind];
    const location=locationOptions.find(l=>l.postId===x.postId)??locationOptions.find(l=>l.pointId===x.pointId);
    const window=x.expectedTo?`${formatDateTime(x.expectedFrom)} – ${formatDateTime(x.expectedTo)}`:formatDateTime(x.expectedFrom);
    // La sanción queda en "No"; al elegir "Sí" se llenan criticidad y fundamento. Con sanción automática no se sugiere otra.
    const suggestion=x.sanctionId?undefined:{severity:meta.sanctionSeverity,description:`${meta.label}: ${x.detail} Turno: ${window}`.slice(0,500)};
    setIncidentDraft({
      title:`${meta.title} · ${x.postName??x.pointName??''}`.trim(),
      category:'SERVICE',subcategory:meta.subcategory,incidentType:meta.incidentType,severity:meta.severity,
      clientId:location?.clientId??'',client:location?.client??x.clientName??'',
      pointId:x.pointId,point:location?.point??x.pointName??'',postId:x.postId,post:location?.post??x.postName??'',
      companyId:location?.companyId??x.companyId,company:location?.company??x.companyName??'',companyCode:location?.companyCode??x.companyCode??'',city:location?.city??x.city??'',
      collaboratorIds:x.employeeId?[x.employeeId]:[],collaboratorNames:x.employeeId?[x.employeeName??'Agente']:[],
      description:`${x.detail} Turno: ${window}`,
      sanction:false,sanctionSuggestion:suggestion,
    } as IncidentRecord);
    setEditingIncidentId('');setDetailId('');setIncidentEditorOpen(true);
  }
  function openRow(row:ConsoleItem,trigger:HTMLButtonElement|null){
    detailTrigger.current=trigger;
    trigger?.focus({preventScroll:true});
    setSelectedId(row.id);
    setDetailId(row.id);setEditingIncidentId('');setIncidentEditorOpen(false);
  }
  async function updatePanic(action:'acknowledge'|'resolve',id:string){
    if(panicSaving)return;
    setPanicSaving(true);setPanicError('');
    try{
      const saved=action==='acknowledge'?await api.acknowledgePanic(id):await api.resolvePanic(id,panicNote.trim());
      setPanicAlarms(previous=>previous.map(alarm=>alarm.id===id?saved as PanicAlarm:alarm));
      if(action==='resolve')setPanicNote('');
    }catch{setPanicError('No se pudo actualizar la alarma de Pánico. Inténtelo nuevamente.')}
    finally{setPanicSaving(false)}
  }
  async function saveIncident(record:IncidentRecord,keepEditing=false):Promise<IncidentRecord>{
    const normalized=await (record.id?api.updateIncident(record.id,record):api.createIncident(record)) as IncidentRecord;
    setIncidents(prev=>prev.some(x=>x.id===normalized.id)?prev.map(x=>x.id===normalized.id?normalized:x):[normalized,...prev]);
    setIncidentDraft(null);
    setIncidentsError('');
    const rowId=`incident:${normalized.id}`;
    setSelectedId(rowId);
    const savedDate=dateOnly(normalized.updatedAt);
    const start=new Date(`${savedDate}T12:00:00Z`); start.setUTCDate(start.getUTCDate()-30);
    setFilters({...EMPTY_FILTERS,dateFrom:start.toISOString().slice(0,10),dateTo:savedDate});
    if(keepEditing||normalized.status==='DRAFT'){
      setEditingIncidentId(normalized.id);
      return normalized;
    }
    setDetailId(rowId);
    setIncidentEditorOpen(false);
    setEditingIncidentId('');
    return normalized;
  }
  const nextIncidentCode=`INC-${new Date().getFullYear()}-${String(incidents.length+1).padStart(4,'0')}`;

  if(obsintOpen) return <ObsintConsole onBack={()=>setObsintOpen(false)}/>;

  if(incidentEditorOpen) return <div className="csl-page csl-incident-page nov-page cj-pilot csl-pilot">
    <div className="ser-breadcrumbs"><button type="button" onClick={()=>{setIncidentEditorOpen(false);setEditingIncidentId('');setIncidentDraft(null);setDetailId('')}}><ArrowLeft size={15}/>Volver a Consola</button><span>/</span><small>Notificación de Incidente</small></div>
    {incidentsError&&<div className="csl-incident-error"><AlertTriangle size={16}/>{incidentsError}<button type="button" onClick={()=>setIncidentsRefresh(value=>value+1)}>Reintentar</button></div>}
    {panicError&&<div className="csl-incident-error" role="alert"><AlertTriangle size={16}/>{panicError}</div>}
    <div className="ser-config-hero">
      <div><div className="ser-title-row"><h2 ref={incidentHeading} tabIndex={-1}>Notificar Incidente</h2><span>Registro operativo</span></div><small>Operaciones · Consola</small></div>
      <span className={`csl-incident-page-status ${editingIncident?.status.toLowerCase()??'new'}`}><i/>{editingIncident?statusLabel(editingIncident.status):'Nuevo'}</span>
    </div>
    <div className="ser-config-context panel csl-incident-context">
      <div><span>Código</span><strong>{editingIncident?.code??nextIncidentCode}</strong></div>
      <div><span>Estado</span><strong>{editingIncident?statusLabel(editingIncident.status):'Sin registrar'}</strong></div>
      <div><span>Origen</span><strong>Operaciones · Consola</strong></div>
      <div><span>Alcance</span><strong>{scope.label.replace('Alcance: ','')}</strong></div>
    </div>
    <IncidentNotificationPanel
      // Keep the editor mounted when its first draft receives an ID: pending files
      // and uploaded references belong to this editing session.
      initial={editingIncident??incidentDraft}
      nextCode={nextIncidentCode}
      locations={locationOptions}
      locationsLoading={locationsLoading}
      locationsError={locationsError}
      onRetryLocations={()=>setLocationsRefresh(value=>value+1)}
      onCancel={()=>{setIncidentEditorOpen(false);setEditingIncidentId('');setIncidentDraft(null);setDetailId('')}}
      onSave={saveIncident}
    />
  </div>;

  const inspectedNonCompliance=inspected?.nonCompliance;
  const detailContent=inspected&&<>
          <div className="csl-view-summary"><span className={`csl-category ${categoryClass(inspected.category)}`}>{categoryIcon(inspected.category)}{categoryLabel(inspected.category)}</span><strong>{inspected.title}</strong><span className={`csl-priority ${priorityClass(inspected.priority)}`}>{priorityLabel(inspected.priority)}</span><span className={`csl-status ${statusClass(inspected.status)}`}>{statusLabel(inspected.status)}</span></div>
          <dl className="csl-detail-list csl-view-details"><Detail icon={<Building2 size={14}/>} label="Compañía" value={inspected.company}/><Detail icon={<Building2 size={14}/>} label="Cliente" value={inspected.client}/><Detail icon={<MapPin size={14}/>} label="Ciudad" value={inspected.city}/><Detail icon={<MapPin size={14}/>} label="Punto" value={inspected.point}/><Detail icon={<MapPin size={14}/>} label="Puesto" value={inspected.post}/><Detail icon={<UserRound size={14}/>} label={inspected.id.startsWith('panic:')?'Agente':'Responsable'} value={inspected.responsible}/>{!inspected.id.startsWith('panic:')&&<><Detail icon={<ShieldCheck size={14}/>} label="Subtipo" value={inspected.subtype}/><Detail icon={<Zap size={14}/>} label="Origen" value={inspected.originLabel}/></>}<Detail icon={<CalendarDays size={14}/>} label={inspected.id.startsWith('panic:')?'Activada':'Creado'} value={formatDateTime(inspected.createdAt)}/>{!inspected.id.startsWith('panic:')&&<Detail icon={<Clock3 size={14}/>} label="Actualizado" value={formatDateTime(inspected.updatedAt)}/>}</dl>
          {!inspected.id.startsWith('panic:')&&<section className="csl-view-note"><h4>Resumen operativo</h4><p>{inspected.summary}</p></section>}
          {inspected.visint&&<VisintResult item={inspected.visint}/>}
          {!inspected.id.startsWith('panic:')&&<PhotoEvidenceGallery eventId={inspected.evidenceEventId} declaredCount={inspected.photoCount} incident={inspected.id.startsWith('incident:')}/>}
          {inspected.visint&&<ReferenceImageGallery eventId={inspected.evidenceEventId}/>}
          {!inspected.id.startsWith('panic:')&&<section className="csl-view-note"><h4>Acción recomendada</h4><p>{inspected.recommendedAction}</p></section>}
          {inspected.id.startsWith('panic:')&&(()=>{const alarm=panicAlarms.find(item=>`panic:${item.id}`===inspected.id);return alarm?<section className="csl-panic-panel" aria-label="Atención del Pánico">
            <div className="csl-panic-heading"><span className="csl-panic-icon"><ShieldAlert size={20}/></span><div><h4>Atención del Pánico</h4><p>{alarm.status==='NEW'?'Pendiente de reconocimiento':alarm.status==='ACKNOWLEDGED'?'En atención':'Atención finalizada'}</p></div></div>
            {panicError&&<p className="csl-panic-error" role="alert">{panicError}</p>}
            {alarm.status==='NEW'&&<div className="csl-panic-action"><p>Contacta al agente o al puesto para confirmar la situación. Reconoce la alarma para dejar constancia de que comenzó la atención.</p><button type="button" className="csl-panic-primary" disabled={panicSaving} onClick={()=>void updatePanic('acknowledge',alarm.id)}><CheckCircle2 size={16}/>{panicSaving?'Guardando…':'Reconocer y atender'}</button></div>}
            {alarm.acknowledgedAt&&<div className="csl-panic-event"><CheckCircle2 size={16}/><div><strong>Reconocida</strong><span>{alarm.acknowledgedBy} · {formatDateTime(alarm.acknowledgedAt)}</span></div></div>}
            {alarm.status==='ACKNOWLEDGED'&&<div className="csl-panic-action"><label htmlFor="csl-panic-note">¿Cómo se atendió la alarma? <span>*</span></label><p>Describe la verificación realizada y el resultado antes de cerrarla.</p><textarea id="csl-panic-note" value={panicNote} onChange={event=>setPanicNote(event.target.value)} maxLength={1000} rows={5} placeholder="Ej. Se contactó al agente, se verificó el puesto y se coordinó la respuesta…"/><small>{panicNote.length}/1000 caracteres</small><button type="button" className="csl-panic-primary" disabled={panicSaving||!panicNote.trim()} onClick={()=>void updatePanic('resolve',alarm.id)}><CheckCircle2 size={16}/>{panicSaving?'Guardando…':'Resolver alarma'}</button></div>}
            {alarm.resolvedAt&&<div className="csl-panic-event resolved"><CheckCircle2 size={16}/><div><strong>Resuelta por {alarm.resolvedBy}</strong><span>{formatDateTime(alarm.resolvedAt)}</span><p>{alarm.resolutionNote}</p></div></div>}
          </section>:null})()}
          {inspected.visint&&<VisintReview item={inspected.visint} editable={canDecideVisint(user)} comment={visintComment}
            onCommentChange={value=>{setVisintComment(value);setVisintError('')}} error={visintError}
            sanctionIncident={visintIncidents.get(inspected.visint.reviewId)??null}/>}
  </>;

  return <div className="csl-page nov-page cj-pilot csl-pilot" data-case-detail={sharedDetailOpen?'' : undefined}>
    <div className="csl-topbar nov-topbar">
      <div><div className="page-backline">Operaciones / Consola</div><h2>Consola</h2><p>Workspace operativo para Monitores: consignas, novedades, reasignaciones y alarmas electrónicas.</p></div>
      <div className="csl-topbar-actions">
        <div className="csl-scope nov-scope"><Monitor size={16}/>{scope.label}</div>
        {notificationLoading&&<div role="status" className="posts-notice">Abriendo notificación…</div>}
        {notificationError&&<div role="alert" className="csl-incident-error"><AlertTriangle size={16}/>{notificationError}</div>}
        {obsintEnabled&&<ObsintButton onClick={()=>setObsintOpen(true)}/>}
      </div>
    </div>
    {incidentsError&&<div className="csl-incident-error"><AlertTriangle size={16}/>{incidentsError}<button type="button" onClick={()=>setIncidentsRefresh(value=>value+1)}>Reintentar</button></div>}

    <div className="cj-pilot__kpis csl-pilot-kpis">
      <Metric icon={<CircleAlert size={20}/>} label="Atención requerida" value={metrics.attention} subtitle="Casos priorizados" tone="red"/>
      <Metric icon={<RefreshCw size={20}/>} label="Reasignaciones activas" value={metrics.reassign} subtitle="Cobertura a resolver" tone="orange"/>
      <Metric icon={<ClipboardList size={20}/>} label="Incumplimientos" value={metrics.consignas} subtitle="Relevos / bitácoras / consignas / patrullas" tone="blue"/>
      <Metric icon={<FileWarning size={20}/>} label="Novedades pendientes" value={metrics.novedades} subtitle="Aprobación / descarte" tone="purple"/>
      <Metric icon={<BellRing size={20}/>} label="Alarmas activas" value={metrics.alarmas} subtitle="Nuevas / reconocidas / escaladas" tone="green"/>
      <Metric icon={<ShieldAlert size={20}/>} label="Críticas" value={metrics.critical} subtitle="Requieren acción inmediata" tone="red"/>
    </div>

    <div className="csl-workspace">
      <section className="csl-main-card nov-main-card">
        <div className="csl-card-head">
          <div className="csl-title"><Search size={20}/><h3>Bandeja operativa unificada</h3></div> {/* <img src="/assets/csl-incidents/incident.png" alt=""/> */}
          <div className="csl-head-actions">
            <div className="csl-tabs">
              <button type="button" className={!showSanctions&&filters.category==='ALL'?'active':''} onClick={()=>pickCategory('ALL')}>Todos</button>
              <button type="button" className="csl-notify-incident" onClick={openNewIncident}><span className="orange"><AlertTriangle size={14}/></span><span><Plus size={14}/>Notificar Incidente</span></button>
              <button type="button" className={!showSanctions&&filters.category==='CONSIGNAS'?'active':''} onClick={()=>pickCategory('CONSIGNAS')}><ClipboardList size={14}/>Incumplimientos</button>
              <button type="button" className={!showSanctions&&filters.category==='NOVEDADES'?'active':''} onClick={()=>pickCategory('NOVEDADES')}><FileWarning size={14}/>Novedades</button>
              <button type="button" className={showSanctions?'active':''} onClick={()=>setShowSanctions(true)}><Gavel size={14}/>Sanciones</button>
              <button type="button" className={!showSanctions&&filters.category==='VISINT'?'active':''} onClick={()=>pickCategory('VISINT')}><ScanFace size={14}/>Excepciones VISINT</button>
              <button type="button" className={!showSanctions&&filters.category==='ALARMAS'?'active':''} onClick={()=>pickCategory('ALARMAS')}><BellRing size={14}/>Alarmas electrónicas</button>
            </div>
          </div>
        </div>
        {showSanctions?<div className="csl-sanctions-view"><SanctionReviewPanel canReview={false} mode="monitor"/></div>:<>
        <FilterAccordion id="csl-search-filters">
          <label className="csl-main-search nov-main-search"><Search size={18}/><input value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por código, título, cliente, punto, puesto o responsable…"/></label>

          <div className="cj-pilot__filters csl-filter-grid">
            <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cities.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={setCompany} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companies.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={setClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clients.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={setPoint} disabled={!filters.client} searchPlaceholder="Buscar punto…" options={[{value:'',label:filters.client?'Todos':'Seleccione un cliente primero'},...points.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.post} onChange={value=>set('post',value)} disabled={!filters.point} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.point?'Todos':'Seleccione un punto primero'},...posts.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Estado"><SearchableSelect ariaLabel="Estado" value={filters.status} onChange={value=>set('status',value as Filters['status'])} showSearch={false} options={[{"value":"ALL","label":"Todos"},{"value":"PENDING","label":"Pendiente"},{"value":"IN_PROGRESS","label":"En curso"},{"value":"OVERDUE","label":"Vencida"},{"value":"COMPLETED","label":"Completada"},{"value":"APPROVED","label":"Aprobada"},{"value":"DISCARDED","label":"Descartada"},{"value":"NEW","label":"Nueva"},{"value":"ACKNOWLEDGED","label":"Reconocida"},{"value":"ESCALATED","label":"Escalada"},{"value":"RESOLVED","label":"Resuelta"},{"value":"CRITICAL","label":"Crítica"},{"value":"DRAFT","label":"Borrador"},{"value":"FINALIZED","label":"Finalizado"}]}/></Field>
            <Field label="Responsable"><SearchableSelect ariaLabel="Responsable" value={filters.responsible} onChange={value=>set('responsible',value)} disabled={filters.company==='ALL'} searchPlaceholder="Buscar responsable…" options={[{value:'',label:filters.company!=='ALL'?'Todos':'Seleccione una compañía primero'},...responsibles.map(x=>({value:x,label:x}))]}/></Field>
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.dateFrom||null} onValueChange={value=>set('dateFrom',value??'')}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.dateTo||null} onValueChange={value=>set('dateTo',value??'')}/>
            <div className="operational-filter-spacer" aria-hidden="true"/>
          </div>
          <div className="csl-rules-note"><CircleAlert size={15}/><span>Fechas obligatorias. Rango máximo: 1 año. Punto depende de Cliente; Puesto depende de Punto; Responsable depende de Compañía.</span></div>
          {dateError && <div className="csl-validation-error"><AlertTriangle size={16}/><span>{dateError}</span></div>}
          <div className="csl-search-actions nov-actions"><button type="button" className="primary" onClick={search} disabled={!!dateError||searching}><Search size={16}/>{searching?"Buscando…":"Buscar"}</button><button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={exportCsv} disabled={!!dateError || !rows.length}><Upload size={16}/>Exportar</button></div>
        </FilterAccordion>

        <div className="csl-results-card nov-results-card">
          <div className="csl-results-head nov-results-head"><h3 ref={resultsHeading} tabIndex={-1}>Casos operativos ({rows.length})</h3><div>Ordenado por <strong>Última actualización</strong></div></div>
          {nonComplianceError&&(appliedFilters.category==='ALL'||appliedFilters.category==='CONSIGNAS')&&
            <div className="csl-incident-error" role="alert">
              <AlertTriangle size={16} aria-hidden="true"/>{nonComplianceError}
              <button type="button" onClick={()=>setNonComplianceRefresh(value=>value+1)}>Reintentar</button>
            </div>}
          <div className="csl-table-wrap nov-table-wrap">
            <DataTable caption="Casos operativos" className="csl-table nov-table"
              rows={pagedRows.items} getRowId={row => row.id}
              emptyMessage={dateError?'Corrija el rango de fechas para consultar resultados.':'No se encontraron casos con los filtros aplicados.'}
              loadingMessage={searching&&!rows.length?'Consultando casos…':undefined}
              rowClassName={row => selectedId===row.id?'selected':''}
              onRowClick={(row, element) => openRow(row,element.querySelector<HTMLButtonElement>('.csl-view-action'))}
              columns={[
                {id: "category", header: "Categoría / Subtipo", className: "csl-category-column", cell: row => (
                  <div className="csl-case-category">
                    <span className={`csl-category ${categoryClass(row.category)}`}>
                      <span className="csl-case-category-icon" aria-hidden="true">{categoryIcon(row.category)}</span>
                      {categoryLabel(row.category)}
                    </span>
                    {row.subtype.trim() && <small>{row.subtype}</small>}
                  </div>
                )},
                {id: "code", header: "Código", className: "csl-code-cell", cell: row => row.code},
                {id: "title", header: "Título", cell: row => <><strong>{row.title}</strong><small>{row.originLabel}</small></>},
                {id: "location", header: "Cliente / Punto / Puesto", className: "csl-location-column", cell: row => (
                  <div className="csl-location">
                    <strong><span className="sr-only">Cliente: </span>{row.client}</strong>
                    <small><span className="sr-only">Punto: </span>{row.point}</small>
                    <small><span className="sr-only">Puesto: </span>{row.post}</small>
                  </div>
                )},
                {id: "owner", header: "Responsable", className: "csl-responsible-column", cell: row => row.responsible},
                {id: "status", header: "Estado", className: "csl-status-column", cell: row => <span className={`csl-status ${statusClass(row.status)}`}>{statusLabel(row.status)}</span>},
                {id: "priority", header: "Prioridad", className: "csl-priority-column", cell: row => <span className={`csl-priority ${priorityClass(row.priority)}`}>{priorityLabel(row.priority)}</span>},
                {id: "date", header: "Última actualización", className: "csl-date-column", sortDirection: 'descending', cell: row => formatDateTime(row.updatedAt)},
                {id: "view", header: "Detalle", className: "csl-action-cell", cell: row => <button type="button" className="csl-view-action"
                  aria-label={`Ver caso ${row.code}`} aria-haspopup="dialog"
                  aria-expanded={detailId===row.id}
                  aria-controls={sharedDetailOpen&&detailId===row.id?'csl-case-detail':undefined}
                  onClick={event=>openRow(row,event.currentTarget)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>}
              ]}/>
          </div>
          <TablePagination total={rows.length} page={pagedRows.current} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
        </div>
        </>}
      </section>

      {inspected&&sharedDetailOpen&&(()=>{
        const visint=inspected.visint;
        const linkedIncident=visint?.monitorDecision==='CONFIRMED'?visintIncidents.get(visint.reviewId):undefined;
        return <SidePanel id="csl-case-detail" className="csl-pilot" mode="modal" size={visint?'lg':'md'} title={detailTitle(inspected)}
          description={caseDescription(inspected)} onClose={()=>setDetailId('')}
          actions={<>
            {inspected.id.startsWith('incident:')&&<button type="button" onClick={()=>{setEditingIncidentId(inspected.id.slice('incident:'.length));setIncidentEditorOpen(true)}}><Save size={15} aria-hidden="true"/>Editar incidente</button>}
            {visint&&!visint.monitorDecision&&canDecideVisint(user)&&<>
              <button type="button" disabled={visintBusy} onClick={()=>void decideVisint(visint,'DISMISSED')}><XCircle size={15} aria-hidden="true"/>Descartar</button>
              <button type="button" className="cj-side-panel__primary" disabled={visintBusy} onClick={()=>void decideVisint(visint,'CONFIRMED')}><CheckCircle2 size={15} aria-hidden="true"/>Confirmar no cumple</button>
            </>}
            {visint?.monitorDecision==='CONFIRMED'&&(linkedIncident
              ?<button type="button" onClick={()=>{setDetailId('');setIncidentDraft(null);setEditingIncidentId(linkedIncident.id);setIncidentEditorOpen(true)}}><Save size={15} aria-hidden="true"/>Abrir incidente</button>
              :canDecideVisint(user)&&<button type="button" className="cj-side-panel__primary" onClick={()=>openSanctionFromVisint(visint)}><Gavel size={15} aria-hidden="true"/>Generar sanción</button>)}
            {inspectedNonCompliance&&<button type="button" className="cj-side-panel__primary"
              onClick={()=>openIncidentFromNonCompliance(inspectedNonCompliance)}>
              <AlertTriangle size={15} aria-hidden="true"/>Notificar incidente
            </button>}
          </>}>
          {detailContent}
        </SidePanel>;
      })()}
    </div>
  </div>
}

const detailTitle=(row:ConsoleItem)=>[row.code,categoryLabel(row.category)].join(" · ");
const caseDescription=(row:ConsoleItem)=>[row.originLabel,"Detalle operativo"].join(" · ");

function Metric({icon,label,value,subtitle,tone}:{icon:ReactNode;label:string;value:string|number;subtitle:string;tone:'blue'|'green'|'purple'|'red'|'orange'}){return <article><span className={tone}>{icon}</span><div><small>{label}</small><strong>{value}</strong><em>{subtitle}</em></div></article>}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="csl-field nov-field"><span>{label}</span>{children}</label>}
function Detail({icon,label,value}:{icon:ReactNode;label:string;value:string}){return <div><dt>{icon}{label}</dt><dd>{value}</dd></div>}
