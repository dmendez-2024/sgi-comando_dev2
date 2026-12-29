import {PANIC_ALARMS_REFRESH_MS, CONSOLE_SOURCE_REFRESH_MS} from '../ui/timing';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import {DateInput} from '../ui/DateInput';
import {useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {
  AlertTriangle, BellRing, UserX, Building2, CalendarDays, ClipboardList, Clock3,
  Upload, FileWarning, FilterX, MapPin, Monitor,
  RefreshCw, Save, Search, ShieldAlert, ShieldCheck, UserRound, Zap, CircleAlert, ChevronRight, Plus, X, ScanFace, CheckCircle2, XCircle, Gavel, LayoutList, FileText, Lightbulb, MessageSquareText
} from 'lucide-react';
import ObsintConsole, {ObsintButton} from '../obsint/ObsintConsole';
import {obsintApi} from '../obsint/obsintApi';
import {api, ApiError, getUser, isBlockedByFirewall, type CaseEvent, type UatUser} from '../api';
import {missingText} from '../ui/missing';
import IncidentNotificationPanel, {coordinationLocation, recordCoordinationLocation, type IncidentRecord, type LocationOption, type IncidentSeverity} from '../components/IncidentNotificationPanel';
import SidePanel from '../ui/SidePanel';
import {RecordText, RecordView} from '../ui/RecordView';
import {RecordCard} from '../ui/RecordCard';
import {ExecutionSummaryCard, type SummaryItem} from './ExecutionSummaryCard';
import {Tabs} from '../ui/Tabs';
import {useBreadcrumbTrail} from '../app/breadcrumbs';
import {SanctionDetailDrawer, type SanctionRow} from '../components/SanctionReviewPanel';
import {PhotoEvidenceGallery} from '../components/PhotoEvidenceGallery';
import {PatrolRoundReview, ReliefObservations, ReviewPhraseSelect, VisintResult, VisintReview, confirmedCheckpoints, moduleLabel, observationText, reliefGroup,reliefPhotos,reliefReasons, reliefGroupTitle, reasonLabel as visintReasonLabel, roundTitle, validationLabel as visintValidationLabel, type CheckpointDecision, type VisintException, type VisintSanctionIncident} from '../components/VisintExceptionReview';
import {PatrolCaseLog} from '../components/PatrolCaseLog';
import CaseTraceability from '../components/CaseTraceability';
import CaseRecurrence, {RECURRENCE_TYPES, type RecurrenceContext} from '../components/CaseRecurrence';
import {CategoryIcon, TypeIcon, hasCategoryIcon} from '../components/trayIcons';
import {visintReasonExplanation} from './visintReasonCodes';
import {CATEGORY_SOURCES, TAXONOMY_CATEGORIES, alarmTaxonomy, cumplimientoFor, cumplimientoTone, incidentTaxonomy, nonComplianceTaxonomy, noveltyApiType, reportTaxonomy, subtypesFor, typesForCategory, visintTaxonomy, type Cumplimiento, type TaxonomyCategory} from './trayTaxonomy';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import PeriodBar from '../components/PeriodBar';
import {downloadCsv, exportCsvInBatches} from '../utils/exportCsv';
import {formatDateTime, formatNumber} from '../lib/format';
import {countryDay} from '../utils/countryDate';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './ConsolaMonitor.css';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import ConsoleCardPanel, {type ConsoleCardView} from '../components/ConsoleCardPanel';
import {TextInput, Textarea} from '../ui/Field';
import {StatusBadge} from '../ui/StatusBadge';
import {caseStates,managementOptions,rejectedState,reportRoleLabel,reportStates,EVIDENCE_STATES,MONITORING_STATES,SANCTION_STATUS,type StateChip} from './trayStates';
import {categoryTone,typeTone} from '../components/trayTones';
import '../components/trayTones.css';
import {defineStatus, type StatusCatalog} from '../ui/statusCatalog';
import {errorMessage as describeError} from '../lib/errors';

/** Origen de la fila. En la bandeja, Incumplimientos, VISINT y Sanciones se muestran dentro de Novedades. */
type ItemCategory='CONSIGNAS'|'NOVEDADES'|'ALARMAS'|'VISINT'|'SANCIONES';
type ItemStatus='PENDING'|'CONFIRMED'|'IN_PROGRESS'|'OVERDUE'|'COMPLETED'|'APPROVED'|'DISCARDED'|'NEW'|'ACKNOWLEDGED'|'ESCALATED'|'RESOLVED'|'CRITICAL'|'DRAFT'|'FINALIZED'|'IMPUGNED'|'CORRECTED';
type Priority='LOW'|'MEDIUM'|'HIGH'|'CRITICAL';

type ConsoleItem={
  /** Estado propio de la fuente (Borrador, Vencida, Nueva, Impugnada…); el de la tabla es el estado de gestión. */
  originStatus?:string;
  /** Sanción de Supervisión o del sistema: su detalle se abre con el de Sanciones. */
  sanction?:SanctionRow;
  /** Ejecución de una consigna sin incumplimiento ni excepción: su estado de gestión y de VISINT ya viene del servidor. */
  execution?:ConsoleExecution;
  /** Hallazgo, Vulnerabilidad o Incidente: su estado de gestión alimenta los estados del caso (como en Consigna). */
  report?:{status:string};
  /** Fecha por la que el servidor filtra el rango (si difiere de updatedAt): así la pantalla no esconde lo que el servidor envió. */
  filterAt?:string;
  /** Fecha por la que el servidor puso la fila en el período, si no es la del hecho (relevo tardío con fotos observadas: la de la revisión). */
  rangeAt?:string;
  id:string;
  evidenceEventId?:string;
  /** Excepción VISINT de Bitácora con varios documentos: la ejecución de cada uno, para mostrar todas sus fotos. */
  evidenceDocs?:{executionId:string;name:string}[];
  photoCount?:number;
  category:ItemCategory;
  /** Categoría: Incidente, Vulnerabilidad o Hallazgo. Vacío si el caso no entra en la jerarquía. */
  type:string;
  /** Tipo dentro de la categoría: Relevo, Alarma, Patrulla, Servicio… */
  trayType:string;
  /** Subtipo. Vacío cuando el tipo no lo usa. */
  subtype:string;
  /** Situación operativa. Vacío cuando el caso no tiene escala de cumplimiento. */
  cumplimiento:string;
  /** Momento concreto del relevo. El cumplimiento queda en Tardío; este texto va al título y a Ver. */
  momentDetail?:string;
  /** Segunda línea del Título si en ese turno ya se gestionó la falta de otro agente: quién y con qué incidente. */
  caseNote?:string;
  code:string;
  title:string;
  company:string;
  companyCode:string;
  companyId?:string;
  client:string;
  city:string;
  point:string;
  post:string;
  /** Para mostrar el Puesto con su código en el detalle (código - nombre). */
  postId?:string;
  /** Punto del caso cuando la fuente trae su identificador (reportes del Operador y alarmas). */
  pointId?:string;
  /** Código del Puesto cuando la fuente ya lo trae; evita buscarlo en el catálogo. */
  postCode?:string;
  responsible:string;
  zone:string;
  region:string;
  status:ItemStatus;
  /** Sin prioridad en las sanciones: tienen criticidad y no se convierte una en otra sin regla aprobada. */
  priority?:Priority;
  createdAt:string;
  updatedAt:string;
  summary:string;
  source:'CNS'|'NOV'|'ALM'|'VIS'|'SAN';
  /** Excepción de VISINT (ejecución que no cumple el umbral) que revisa el monitorista. */
  visint?:VisintException;
  /** Incumplimiento del turno (relevo, bitácora, consigna o patrulla). */
  nonCompliance?:NonCompliance;
  originLabel:string;
  recommendedAction:string;
  /** Quien gestionó el caso y cuándo (decisión del monitorista, aprobación, atención de la alarma); vacío si aún no se gestiona. */
  managed?:{by:string;at?:string|null;role?:string|null};
  /** Fila sin caso que abrir en la Consola. Las tarjetas de la bandeja ya no la usan. */
  noDetail?:true;
};

type Scope={label:string;companies:string[]|null;region?:string;zone?:string};
type ClientOption={id:string;code:string;name:string};
type ServiceLocationRow={clientId:string;pointId:string;postId:string;companyId:string|null;companyName:string;clientName:string;pointName:string;postCode:string;postName:string;state:'ACTIVE'|'TO_CONFIGURE'|'PENDING_ASSIGNMENT'|'INACTIVE'};
type OperatorReport={originCode?:string;reportId:string;type:'INCIDENT'|'FINDING'|'VULNERABILITY';category:string;subcategory?:string;title:string;description:string;severity:Priority;status:string;occurredAt:string;createdAt:string;username:string;pointId:string;pointName:string;postId?:string;postName:string;postCode?:string;photoCount?:number;companyName?:string;companyCode?:string;companyId?:string;clientName?:string;city?:string;managedBy?:string;managedRole?:string;confirmedAt?:string;approvedAt?:string;discardedAt?:string;finalizedAt?:string};
type PanicAlarm={id:string;companyId:string;companyName:string;clientName:string;city:string;pointId:string;pointName:string;postId:string;postName:string;username:string;employeeName:string;triggeredAt:string;status:'NEW'|'ACKNOWLEDGED'|'RESOLVED';acknowledgedAt?:string;acknowledgedBy?:string;resolvedAt?:string;resolvedBy?:string;acknowledgedRole?:string|null;resolvedRole?:string|null;resolutionNote?:string;sourceType?:'PANIC'|'DURESS';duressOutcome?:'INCORRECT'|'TIMEOUT'};
/** Incumplimiento del turno: relevo o bitácora sin registrar, consigna no cumplida o patrulla no ejecutada. */
/** Incidente más reciente emitido desde un incumplimiento (non-compliance-links). */
type NcLink={id:string;code:string;status:string;sanctionStatus?:string|null};
type NonCompliance={id:string;kind:'RELEVO'|'CONSIGNA'|'PATRULLA'|'PATRULLA_INCOMPLETA';assignmentId:string;employeeId?:string;pointId?:string;postId?:string;employeeName?:string;employeeIdentification?:string;
  companyId?:string;companyName?:string;companyCode?:string;clientName?:string;city?:string;pointName?:string;postName?:string;
  expectedFrom:string;expectedTo?:string;detail:string;sanctionId?:string;sanctionStatus?:string;
  /**
   * Incidente más reciente notificado desde el incumplimiento (lo agrega la pantalla con non-compliance-links): da su Estado de
   * resolución, y el detalle lo abre en vez de notificar otro.
   */
  incident?:{id:string;code:string;status:string;sanctionStatus?:string|null
  /** Página de la Consola: incidente más reciente emitido desde el incumplimiento (null si no tiene). */
  incident?:NcLink|null;
};
  /** Título y etiqueta según el estado actual del turno: el relevo tardío no se muestra como «no registrado». */
  title?:string;label?:string;shiftClosed?:boolean;
  /** Relevo de un turno reasignado: faltas ya gestionadas de los otros agentes del turno, que comparten la fila. */
  previous?:{incidentId:string;code:string;employeeName:string}[]|null;
  /** Solo relevos: inicio del caso (Pendiente o la asignación) y su último cambio de tramo, como en el Historial. */
  openedAt?:string|null;changedAt?:string|null;
  /** Relevo registrado tarde: motivo de «(con obs)». */
  observationReason?:string|null;
  /** Relevo registrado tarde con fotos observadas por VISINT: es un solo caso y se muestra como esa excepción. */
  visint?:VisintException|null};
type Filters={
  category:'ALL'|ItemCategory;
  /** Categoría del caso; vacío = todas. */
  type:string;
  /** Tipo dentro de la categoría; vacío = todos. */
  trayType:string;
  /** Subtipo del caso; vacío = todos. */
  subtype:string;
  /** Cumplimiento del caso; vacío = todos. */
  cumplimiento:string;
  /** Estados de la pizarra: Gestión, Cumplimiento VISINT y Cumplimiento Monitoreo; vacío = todos. */
  management:string;visintState:string;monitoringState:string;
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

/** Día de calendario del país de la instancia (zona de CORE). */
const guayaquilDate=(value:Date)=>countryDay(value);
const DEFAULT_TO=guayaquilDate(new Date());
/** Ayer: en la vista por defecto (hoy–hoy) también se muestran los casos de ayer que siguen sin cerrarse. */
/** Vista operativa: el período es «hoy». Entonces la Consola muestra el turno actual y las 12 h anteriores (no el día calendario). */
const carriesOver=(f:{dateFrom:string;dateTo:string})=>f.dateFrom===DEFAULT_TO&&f.dateTo===DEFAULT_TO;
/** Ventana operativa (turno actual y el anterior): la calcula el servidor con la zona del país y la hora de inicio de turno configurada. */
type OpWindow={zone:string;shiftStart:string;start:number;end:number};
let opWindow:OpWindow|null=null;
const operativeWindow=()=>opWindow as OpWindow;
const windowReady=(f:{dateFrom:string;dateTo:string})=>!carriesOver(f)||!!opWindow;
const hourLabel=(ms:number)=>new Date(ms).toLocaleString('es-EC',{timeZone:opWindow?.zone,day:'2-digit',month:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false});
/** Tarjetas de la consola: al pulsarlas, la tabla de resultados muestra los casos que suma la tarjeta. */
/**
 * Parte de incumplimientos de Atención requerida: sin gestionar y sin la patrulla que además tiene su excepción VISINT
 * pendiente, que ya cuenta como VISINT (QA08: un mismo hecho una sola vez). Total y detalle usan los mismos parámetros.
 */
/** Bandeja: el relevo tardío con fotos observadas por VISINT ya viene, una sola vez, en la fila de esa excepción. */
const TRAY_NC={withoutVisintCase:'true'};
const ATTENTION_NC={unhandled:'true',withoutPendingVisint:'true'};
type ConsoleCard='ATTENTION'|'REASSIGN'|'COVERAGE'|'NC'|'NOV'|'VIS'|'ALM'|'CRITICAL';
const CARD_LABELS:Record<ConsoleCard,string>={ATTENTION:'Atención requerida',REASSIGN:'Reasignaciones activas',COVERAGE:'Coberturas pendientes',NC:'Casos de incumplimiento',
  NOV:'Novedades pendientes',VIS:'Pendientes VISINT',ALM:'Alarmas activas',CRITICAL:'Críticas'};
const CARD_FIRST_TAB:Record<ConsoleCard,string>={ATTENTION:'all',REASSIGN:'REASSIGN',COVERAGE:'COVERAGE',NC:'nc',NOV:'nov',VIS:'VIS_HUMAN',ALM:'alm',CRITICAL:'all'};
/** Rango con el que el servidor cuenta las tarjetas: igual que la tabla, en la vista operativa (hoy) arrastra lo abierto del día anterior; un rango histórico se respeta tal cual. */
const cardRange=(f:{dateFrom:string;dateTo:string})=>{
  if(!carriesOver(f)||!opWindow)return {from:f.dateFrom,to:f.dateTo};
  const w=operativeWindow();return {from:new Date(w.start).toISOString(),to:new Date(w.end).toISOString()};
};
/**
 * Novedades pendientes es un indicador de gestión (Reporte Sistemas, Indicadores de Novedades, decisión 1): cuenta todas las
 * novedades pendientes del alcance, sin importar cuándo se registraron ni el período elegido («una novedad reportada hace 45 días
 * que continúa pendiente debe seguir apareciendo»). from y to vacíos reemplazan los de serverParams: el servidor no corta por fecha.
 */
const ALL_PENDING_NOVELTIES={from:'',to:''};
/**
 * Regla común de las tarjetas de gestión: un caso abierto que espera una decisión (novedad pendiente, revisión humana de VISINT,
 * alarma nueva, crítica con riesgo abierto) cuenta sin importar su fecha; los incumplimientos son hechos de un turno y siguen el período.
 * VISINT humano sin fecha de inicio, igual que Pendientes VISINT (/pending/summary).
 */
const ALL_PENDING_VISINT={to:DEFAULT_TO};
const from=new Date(`${DEFAULT_TO}T12:00:00Z`); from.setUTCDate(from.getUTCDate()-30);
const DEFAULT_FROM=from.toISOString().slice(0,10);
type Period='OPERATIVE'|'LAST_7'|'LAST_30'|'CUSTOM';
const daysBeforeToday=(days:number)=>{const d=new Date(`${DEFAULT_TO}T12:00:00Z`);d.setUTCDate(d.getUTCDate()-days);return d.toISOString().slice(0,10)};
const PERIODS:{value:Exclude<Period,'CUSTOM'>;label:string}[]=[{value:'OPERATIVE',label:'Operativa'},{value:'LAST_7',label:'7 días'},{value:'LAST_30',label:'30 días'}];
const periodDates=(period:Exclude<Period,'CUSTOM'>)=>({dateFrom:period==='LAST_7'?daysBeforeToday(6):period==='LAST_30'?daysBeforeToday(29):DEFAULT_TO,dateTo:DEFAULT_TO});
const periodOf=(f:{dateFrom:string;dateTo:string}):Period=>f.dateTo!==DEFAULT_TO?'CUSTOM':f.dateFrom===DEFAULT_TO?'OPERATIVE':f.dateFrom===daysBeforeToday(6)?'LAST_7':f.dateFrom===daysBeforeToday(29)?'LAST_30':'CUSTOM';
const dayLabel=(day:string)=>day.split('-').reverse().join('/');
/** La bandeja abre en Novedades; Todos suma además las ejecuciones de consignas sin novedad. */
const EMPTY_FILTERS:Filters={category:'NOVEDADES',type:'',trayType:'',subtype:'',cumplimiento:'',management:'',visintState:'',monitoringState:'',query:'',city:'',company:'ALL',client:'',point:'',post:'',status:'ALL',responsible:'',dateFrom:DEFAULT_TO,dateTo:DEFAULT_TO};

/** Categorías de novedad que usan los estados de gestión de la pizarra de Consigna. */
const NOVELTY_STATE_TYPES=new Set(['Hallazgo','Vulnerabilidad','Incidente']);
const NOVELTY_STATE_OPTIONS=['Pendiente','En curso','Efectuado','No efectuado'];
/**
 * Hay un filtro de estado: ejecución, VISINT o resolución (Consigna); ejecución o resolución (Hallazgo, Vulnerabilidad, Incidente);
 * solo resolución sin categoría (Todos), porque sus estados son los mismos en todas y los de ejecución no.
 */
const stateFilterOn=(f:Filters)=>f.type==='Consigna'?!!(f.management||f.visintState||f.monitoringState)
  :NOVELTY_STATE_TYPES.has(f.type)?!!(f.management||f.monitoringState):!f.type&&!!f.monitoringState;
/** Estado de resolución (Comando): en las categorías con los estados de la pizarra y en Todos. */
const resolutionFilterFor=(type:string)=>!type||type==='Consigna'||NOVELTY_STATE_TYPES.has(type);
/** Fuentes con Estado de resolución. Las sanciones solo llegan en Todos, donde el único estado que se filtra es la resolución. */
const STATE_SOURCES=new Set<ItemCategory>(['CONSIGNAS','VISINT','NOVEDADES','ALARMAS','SANCIONES']);
/** La resolución se compara con la que muestra la columna (resolutionOf): así la sanción y el «No aplica» filtran igual que se ven. */
const matchesStates=(row:ConsoleItem,f:Filters)=>{
  if(!stateFilterOn(f))return true;
  if(f.monitoringState&&resolutionOf(row)?.label!==f.monitoringState)return false;
  if(!f.management&&!f.visintState)return true;
  const st=caseStates(row);
  return !!st&&(!f.management||st.management.label===f.management)&&(!f.visintState||st.visint?.label===f.visintState);
};
/** Estados que el servidor filtra en Incumplimientos, VISINT y Ejecuciones: los de Consigna, o solo la resolución en Todos. */
const consignaStateParams=(f:Filters):Record<string,string>=>f.type==='Consigna'?{management:f.management,visintState:f.visintState,monitoring:f.monitoringState}
  :!f.type&&f.monitoringState?{monitoring:f.monitoringState}:{};
/**
 * Tarjetas con la misma condición que la tabla: la tarjeta es la intersección de su condición con todos los filtros aplicados
 * (Categoría, Tipo, estados, texto y ubicación). Cada fuente es de una categoría (CATEGORY_SOURCES): fuera de ella cuenta 0.
 */
const categoryHas=(f:Filters,source:ItemCategory)=>!f.type||(CATEGORY_SOURCES[f.type as TaxonomyCategory]??[]).includes(source);
/** Tipo, subtipo o cumplimiento: el servidor no los conoce, la tabla y las tarjetas los aplican sobre las filas. */
const taxonomyOn=(f:Filters)=>!!(f.trayType||f.subtype||f.cumplimiento);
/** Con tipo o estado elegido, las tarjetas cuentan sus casos uno a uno (cardRowMatches) en vez de usar el total del servidor. */
const cardsNarrowed=(f:Filters)=>taxonomyOn(f)||stateFilterOn(f);
/** Condición de la tabla para un caso. states=false cuando el servidor ya filtró por estado (Consigna). */
const cardRowMatches=(row:ConsoleItem,f:Filters,states:boolean)=>(!f.type||row.type===f.type)&&(!f.trayType||row.trayType===f.trayType)
  &&(!f.subtype||row.subtype===f.subtype)&&(!f.cumplimiento||row.cumplimiento===f.cumplimiento)&&(!states||matchesStates(row,f));
/** Una novedad pendiente es Pendiente en ejecución y en resolución: con otro estado elegido no entra en las tarjetas de pendientes. */
const pendingNoveltyMatches=(f:Filters)=>{const s=reportStates('PENDING');
  return !f.visintState&&(!f.management||f.management===s.management)&&(!f.monitoringState||f.monitoringState===s.monitoring.label)};
const categoryClass=(value:ItemCategory)=>value==='ALARMAS'?'alarmas':'novedades';
const categoryIcon=(value:ItemCategory)=>value==='CONSIGNAS'?<ClipboardList size={14} aria-hidden="true"/>:value==='NOVEDADES'?<FileWarning size={14} aria-hidden="true"/>:value==='VISINT'?<ScanFace size={14} aria-hidden="true"/>:value==='SANCIONES'?<Gavel size={14} aria-hidden="true"/>:<BellRing size={14} aria-hidden="true"/>;
const CategoryBadge=({row}:{row:{category:ItemCategory;type:string;sanction?:unknown}})=>(
  <span className={`csl-category ${categoryClass(row.category)} tray-tone--${categoryTone(row.type)}`}>
    <span className="csl-case-category-icon">{hasCategoryIcon(row.type)?<CategoryIcon category={row.type}/>:categoryIcon(row.category)}</span>
    {trayCategoryLabel(row)}
  </span>
);
/** Misma pastilla que la columna Categoría de la bandeja. */
const trayCategoryLabel=(row:{type:string;sanction?:unknown})=>row.type||(row.sanction?'Sanción':'Sin categoría');
/** Misma línea secundaria de la columna Título. */
const trayTitleNote=(row:ConsoleItem)=>row.caseNote?row.caseNote:row.momentDetail&&row.momentDetail!==row.title?row.momentDetail:row.originLabel;
/** Origen que solo repite Categoría · Tipo (· Momento): ya se ve en el detalle, no suma. VISINT, Novedades, Sanciones o Alarmas sí dicen de dónde viene. */
const repeatsTaxonomy=(row:ConsoleItem)=>!row.originLabel||row.originLabel.startsWith(`${row.type} · ${row.trayType}`);
/** Tipo, subtipo y cumplimiento, en el mismo orden que las columnas. */
const trayTaxonomyLine=(row:ConsoleItem)=>[row.trayType,row.subtype,row.cumplimiento].filter(Boolean).join(' · ');
/** Pestañas de la bandeja: Todos y Novedades. Las alarmas se consultan dentro de Novedades. */
const NOVEDADES_GROUP=new Set<ItemCategory>(['NOVEDADES','CONSIGNAS','VISINT','SANCIONES','ALARMAS']);
const inTab=(tab:'ALL'|ItemCategory,category:ItemCategory)=>tab==='ALL'||(tab==='NOVEDADES'?NOVEDADES_GROUP.has(category):tab===category);
/** Una categoría solo se ofrece donde aparece alguna de sus fuentes. */
const typesFor=(tab:'ALL'|ItemCategory):string[]=>TAXONOMY_CATEGORIES.filter(t=>CATEGORY_SOURCES[t].some(source=>inTab(tab,source)));
/** Con una categoría elegida se consultan sus fuentes; sin categoría, las de la pestaña. */
const wantSource=(tab:'ALL'|ItemCategory,type:string,source:ItemCategory,states=false)=>inTab(tab,source)&&(!type||(CATEGORY_SOURCES[type as TaxonomyCategory]??[]).includes(source))&&(!states||STATE_SOURCES.has(source));
/** Estados de gestión de la bandeja (documentación oficial de Novedades): Pendiente, Confirmada, Descartada y Aprobada. */
const MANAGEMENT_STATUSES:ItemStatus[]=['PENDING','CONFIRMED','DISCARDED','APPROVED'];
/** Estados de Novedades por categoría y tipo: la alarma solo queda Pendiente o Confirmada (atendida); Corregida existe en Hallazgo y Vulnerabilidad. */
const noveltyStatuses=(type:string,trayType:string):ItemStatus[]=>trayType==='Alarma'?['PENDING','CONFIRMED']:type==='Incidente'?MANAGEMENT_STATUSES:[...MANAGEMENT_STATUSES,'CORRECTED'];
const STATUS_ORDER:ItemStatus[]=['NEW','PENDING','CONFIRMED','IN_PROGRESS','OVERDUE','ACKNOWLEDGED','ESCALATED','CRITICAL','APPROVED','DISCARDED','COMPLETED','RESOLVED','DRAFT','IMPUGNED','FINALIZED'];
const statusLabel=(value:ItemStatus)=>({PENDING:'Pendiente',CONFIRMED:'Confirmada',IN_PROGRESS:'En curso',OVERDUE:'Vencida',COMPLETED:'Completada',APPROVED:'Aprobada',DISCARDED:'Descartada',NEW:'Nueva',ACKNOWLEDGED:'Reconocida',ESCALATED:'Escalada',RESOLVED:'Resuelta',CRITICAL:'Crítica',DRAFT:'Borrador',FINALIZED:'Finalizado',IMPUGNED:'Impugnada',CORRECTED:'Corregida'}[value]);
/** Estados de la bandeja con su tono del estándar (StatusBadge, §5.4). */
const ITEM_STATUS:StatusCatalog<ItemStatus>={PENDING:defineStatus('Pendiente','warning'),CONFIRMED:defineStatus('Confirmada','info'),IN_PROGRESS:defineStatus('En curso','info'),OVERDUE:defineStatus('Vencida','danger'),COMPLETED:defineStatus('Completada','success'),APPROVED:defineStatus('Aprobada','success'),DISCARDED:defineStatus('Descartada','neutral'),NEW:defineStatus('Nueva','info'),ACKNOWLEDGED:defineStatus('Reconocida','info'),ESCALATED:defineStatus('Escalada','warning'),RESOLVED:defineStatus('Resuelta','success'),CRITICAL:defineStatus('Crítica','danger'),DRAFT:defineStatus('Borrador','neutral'),FINALIZED:defineStatus('Finalizado','success'),IMPUGNED:defineStatus('Impugnada','danger'),CORRECTED:defineStatus('Corregida','success')};
const priorityClass=(value?:Priority)=>value?({LOW:'neutral',MEDIUM:'info',HIGH:'warning',CRITICAL:'danger'}[value]):'neutral';
const priorityLabel=(value?:Priority)=>value?({LOW:'Baja',MEDIUM:'Media',HIGH:'Alta',CRITICAL:'Crítica'}[value]):'Sin prioridad';
/** Prioridad del caso como en la tarjeta de Consignas: etiqueta de color dentro de los datos. */
const casePriority=(row:ConsoleItem):SummaryItem=>({icon:CircleAlert,label:'Prioridad',value:priorityLabel(row.priority),tone:priorityClass(row.priority) as SummaryItem['tone']});
/** Datos que no todos los casos tienen, sin huecos ni repeticiones: Subtipo solo si lo hay; Momento, Origen y Estado de origen solo si no son lo que ya dice la tarjeta. */
const caseExtras=(row:ConsoleItem):SummaryItem[]=>[
  !row.id.startsWith('panic:')&&casePriority(row),
  !!row.subtype&&{icon:ShieldCheck,label:'Subtipo',value:row.subtype},
  !!row.momentDetail&&row.momentDetail!==trayTitleNote(row)&&row.momentDetail!==row.originStatus&&{icon:Clock3,label:'Momento',value:row.momentDetail},
  !row.id.startsWith('panic:')&&!repeatsTaxonomy(row)&&{icon:Zap,label:'Origen',value:row.originLabel},
  !!row.originStatus&&row.originStatus!==statusLabel(row.status)&&!(trayTitleNote(row)??'').includes(row.originStatus)&&{icon:Clock3,label:'Estado de origen',value:row.originStatus},
].filter((item):item is SummaryItem=>Boolean(item));
const dateOnly=(value:string)=>/([zZ]|[+-]\d{2}:\d{2})$/.test(value)?guayaquilDate(new Date(value)):value.slice(0,10);
/** Mensaje cuando una fuente con rango de fechas falla: la tabla queda vacía para esa fuente, no con datos de otra búsqueda. */
function rangeSourceMessage(source:string,error:unknown){
  if(isBlockedByFirewall(error))return `${source}: el firewall bloqueó la consulta. Intente de nuevo; si continúa, avise a soporte.`;
  if(error instanceof ApiError&&error.status===400){const detail=error.body.match(/mayor a \d+ d[ií]as/)?.[0];
    return `${source}: ${detail?`el período consultado no puede ser ${detail}`:/incumplimiento/i.test(source)?'el período consultado no puede ser mayor a 92 días':'el rango de fechas no es válido'}. Acorte el rango para verlos.`}
  return `${source}: no se pudieron cargar para este rango.`;
}
/**
 * Mensaje de la exportación: nombra la fuente que falló y el motivo real. No dice «para este rango» salvo que el rango sea el
 * problema (400), porque el fallo no depende del rango elegido.
 */
function exportErrorMessage(source:string,error:unknown){
  if(isBlockedByFirewall(error)||(error instanceof ApiError&&error.status===400))return rangeSourceMessage(source,error).replace('Acorte el rango para verlos.','Acorte el rango para exportar.');
  if(error instanceof Error&&!(error instanceof ApiError)&&/exportación/.test(error.message))return `${source}: ${error.message}`;
  return `${source}: no se pudo exportar. Intente de nuevo; si continúa, avise a soporte.`;
}
/** Pestañas cuyas filas vienen paginadas del servidor. */
const SERVER_CATEGORIES=new Set<ItemCategory|'ALL'>(['CONSIGNAS','VISINT','NOVEDADES','ALARMAS','SANCIONES']);
const SERVER_MAX_LIMIT=10000;
/** Filas que se vuelven a leer al inicio de cada lote siguiente, por si la lista se movió mientras se exportaba. */
const PAGE_OVERLAP=1000;
/** Identidad de una fila de cualquier fuente de la Consola, para no repetirla cuando dos lotes se solapan. */
const pageRowKey=(x:any):string=>x?.id??x?.reviewId??(x?.data?.id!=null?`${x.source}:${x.data.id}`:JSON.stringify(x));
/**
 * Lee una fuente completa en lotes de SERVER_MAX_LIMIT para la exportación: una sola consulta con ese tope cortaba el archivo
 * sin aviso. En producción llegan casos nuevos (sobre todo VISINT) mientras se lee, y antes eso cortaba la exportación
 * («Los datos cambiaron»). Ahora cada lote empieza PAGE_OVERLAP filas antes y los repetidos se descartan: un caso nuevo arriba
 * solo repite filas y un caso que cambia de estado no hace saltar a otro. Termina con el primer lote incompleto.
 */
async function fetchAllPages<T>(fetch:(params:any)=>Promise<{items:unknown[];total:number}>,params:Record<string,unknown>):Promise<T[]>{
  const rows:T[]=[],seen=new Set<string>();
  for(let offset=0;;offset+=SERVER_MAX_LIMIT-PAGE_OVERLAP){
    const page=await fetch({...params,offset,limit:SERVER_MAX_LIMIT});
    for(const item of page.items){const key=pageRowKey(item);if(!seen.has(key)){seen.add(key);rows.push(item as T)}}
    if(page.items.length<SERVER_MAX_LIMIT)break;
  }
  return rows;
}
/**
 * Filas que se piden a cada fuente. Con tipo, subtipo, cumplimiento o estado, la pantalla filtra después: se traen todas.
 * Una sola fuente (Alarmas): la página exacta. Varias (Todos, Novedades): sus primeras filas para mezclarlas y cortar la página.
 */
const sourceWindow=(f:Filters,page:number,pageSize:number)=>f.cumplimiento||f.subtype||f.trayType||stateFilterOn(f)?{offset:0,limit:SERVER_MAX_LIMIT}
  :f.category==='ALARMAS'?{offset:page*pageSize,limit:pageSize}:{offset:0,limit:Math.min((page+1)*pageSize,SERVER_MAX_LIMIT)};
/** Valor de las tarjetas mientras el servidor aún no responde (no se muestra un conteo parcial). */
const PENDING_VALUE='-';
const kpiValue=(value:number|null)=>value==null?PENDING_VALUE:formatNumber(value);
/** Instante (ms) de una fecha ISO; una fecha ilegible cuenta como la más antigua para no romper el orden. */
const instantMs=(value?:string)=>{const t=value?Date.parse(value):NaN;return Number.isNaN(t)?0:t};
/** Caso ya cerrado (resuelto, completado, aprobado, descartado o finalizado): en el listado va después de todo lo demás. */
const CLOSED_STATUSES:ItemStatus[]=['RESOLVED','COMPLETED','APPROVED','DISCARDED','FINALIZED'];
/**
 * Caso ya gestionado, que baja después de los pendientes. Cada consulta del servidor ordena igual (CLOSED_LAST), así las páginas
 * de "Todos" se mezclan sin que un caso gestionado quede arriba de un pendiente más antiguo.
 * - VISINT: Descartada y Confirmada (con incidente); Aprobada sigue abierta hasta generar el incidente.
 * - Alarmas: solo la Resuelta; la Reconocida sigue con el riesgo abierto.
 * - Incumplimiento con su incidente emitido e incidente de Comando finalizado (los dos salen Confirmada).
 *   El reporte Confirmado de SGI Operador sigue abierto: aún falta aprobarlo.
 */
const isClosedItem=(x:{id:string;category:ItemCategory;status:ItemStatus;originStatus?:string})=>x.category==='VISINT'?x.status==='DISCARDED'||x.status==='CONFIRMED'
  :x.category==='ALARMAS'?x.originStatus==='Resuelta'
  :CLOSED_STATUSES.includes(x.status)||(x.status==='CONFIRMED'&&(x.category==='CONSIGNAS'||x.id.startsWith('incident:')));
/** El incumplimiento «Relevo registrado tarde» abre la fila de VISINT que lo reúne. */
const isLateCase=(row:ConsoleItem,id:string)=>!!row.visint?.late&&id===`noncompliance:${row.visint.late.caseId}`;
const inDateRange=(x:ConsoleItem,f:{dateFrom:string;dateTo:string})=>{
  const value=x.rangeAt??eventAt(x);
  if(carriesOver(f)&&opWindow&&/([zZ]|[+-]\d{2}:\d{2})$/.test(value)){const w=operativeWindow(),t=Date.parse(value);return t>=w.start&&t<w.end}
  const d=dateOnly(value);return d>=f.dateFrom&&d<=f.dateTo;
};
const byOpenFirst=(a:ConsoleItem,b:ConsoleItem)=>Number(isClosedItem(a))-Number(isClosedItem(b))||byMostRecent(a,b);
/** Fecha del hecho: la misma con la que se filtra y se arma la ventana operativa (hora esperada, revisión u ocurrencia; si no hay, la de registro). */
const eventAt=(x:{filterAt?:string;updatedAt:string})=>x.filterAt||x.updatedAt;
/** Dentro de cada grupo, lo más reciente primero por la fecha del hecho; compara instantes (no texto) y desempata por código. */
const byMostRecent=(a:{filterAt?:string;updatedAt:string;code:string},b:{filterAt?:string;updatedAt:string;code:string})=>instantMs(eventAt(b))-instantMs(eventAt(a))||a.code.localeCompare(b.code);
type ServerSlice<T>={items:T[];total:number};
type ConsoleExecution={id:string;type:string;management:string;visint:string|null;monitoring:string|null;title:string;detail:string;companyId:string|null;companyName:string|null;
  clientName:string|null;city:string|null;pointId:string|null;pointName:string|null;postId:string|null;postName:string|null;employeeId:string|null;employeeName:string|null;at:string;code:string;
  /** Solo relevos: inicio del caso (Pendiente o la asignación) y su último cambio, como en el Historial. */
  openedAt?:string|null;changedAt?:string|null;
  /** Motivo de «(con obs)»: relevo tardío o con activos dañados o no encontrados. */
  observationReason?:string|null;
  /** Solo patrullas: su ejecución, para el «Registro de ejecución» del detalle. */
  patrolExecutionId?:string|null};
const executionToConsoleItem=(x:ConsoleExecution):ConsoleItem=>({
  id:`execution:${x.id}`,category:'CONSIGNAS',type:'Consigna',trayType:x.type,subtype:'',cumplimiento:'',code:x.code,title:x.title,
  company:x.companyName||'',companyCode:'',companyId:x.companyId??undefined,client:x.clientName||'',city:x.city||'',point:x.pointName||'',pointId:x.pointId??undefined,
  post:x.postName||'',postId:x.postId??undefined,responsible:x.employeeName||'Agente sin ficha',zone:'',region:'',
  status:x.management==='Efectuado'?'APPROVED':'PENDING',priority:x.management==='Pendiente'?'HIGH':'LOW',createdAt:x.openedAt??x.at,updatedAt:x.changedAt??x.at,filterAt:x.at,
  summary:x.title,source:'CNS',originLabel:`Consigna · ${x.type} · ${x.management}`,recommendedAction:x.management==='Pendiente'?'Confirmar con el Agente que registrará el relevo a tiempo.':'Sin acción: seguimiento.',
  execution:x,
});
/**
 * Las ejecuciones sin novedad (pendientes, en curso, efectuadas) no son casos por atender: se listan al elegir la categoría
 * Consigna o al buscar por texto o código (así un código como REV-… se encuentra también con «Todos»), salvo que se filtre
 * por un estado de novedad, que no les aplica.
 */
// «No aplica» en resolución solo lo tienen las ejecuciones de Control de accesos: con ese filtro también se listan en Todos.
const wantExecutions=(f:Filters)=>(f.category==='ALL'||f.category==='CONSIGNAS')&&(f.type==='Consigna'||(!f.type&&((!!f.query.trim()&&(!f.status||f.status==='ALL'))||f.monitoringState==='No aplica')));
const EMPTY_SLICE:ServerSlice<never>={items:[],total:0};
type NoveltyItem={source:'INCIDENT'|'REPORT';data:any};
const EMPTY_SERVER={nc:EMPTY_SLICE,exe:EMPTY_SLICE,vis:EMPTY_SLICE,nov:EMPTY_SLICE,alm:EMPTY_SLICE,sanc:EMPTY_SLICE};
/** Estado de la sanción con las mismas etiquetas que la pestaña Sanciones (Rechazada y Anulada = Descartada). */
/** Estado de gestión de la sanción: aprobada, registrada en RRHH, impugnada o firme = Aprobada; rechazada o anulada = Descartada. */
/**
 * Estado de gestión de la sanción. RRHH (DHO) decide al final, así que "Aprobada" solo significa definitiva (firme):
 * Pendiente = falta una decisión (Coordinador/Asistente en la Grave, o RRHH si el agente impugnó);
 * Confirmada = validada por SGI y en trámite con RRHH, aún dentro del plazo de impugnación;
 * Aprobada = firme; Descartada = rechazada por coordinación o anulada por RRHH.
 */
const SANCTION_ITEM_STATUS:Record<SanctionRow['status'],ItemStatus>={PENDING_APPROVAL:'PENDING',APPROVED:'CONFIRMED',REGISTERED:'CONFIRMED',
  IMPUGNED:'PENDING',FIRM:'APPROVED',REJECTED:'DISCARDED',ANNULLED:'DISCARDED'};
const SANCTION_ORIGIN_STATUS:Record<SanctionRow['status'],string>={PENDING_APPROVAL:'Pendiente de aprobación',APPROVED:'Aprobada · envío a RRHH',
  REGISTERED:'Registrada en RRHH · en plazo de impugnación',IMPUGNED:'Impugnada · en revisión de RRHH',FIRM:'Firme',
  REJECTED:'Rechazada por coordinación',ANNULLED:'Anulada por RRHH'};
const sanctionOriginStatus=(r:SanctionRow)=>r.status==='REGISTERED'&&r.impugnationDueAt
  ?`${SANCTION_ORIGIN_STATUS.REGISTERED} hasta ${formatDateTime(r.impugnationDueAt)}`:SANCTION_ORIGIN_STATUS[r.status];
const SEVERITY_LABEL:Record<SanctionRow['severity'],string>={LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'};
const SANCTION_ORIGIN:Record<SanctionRow['originType'],string>={SUPERVISION:'Supervisión',SYSTEM:'Sistema',INCIDENT:'Incidente'};
/** Sanción de Supervisión o del sistema dentro de Novedades. Fecha mostrada: registro de la sanción; el rango filtra por fecha del hecho. */
const sanctionToConsoleItem=(r:SanctionRow):ConsoleItem=>({
  id:`sanction:${r.id}`,category:'SANCIONES',type:'',trayType:'',subtype:`Sanción ${SEVERITY_LABEL[r.severity]}`,cumplimiento:'',code:`SAN-${r.id.slice(0,8).toUpperCase()}`,
  title:r.description.length>90?`${r.description.slice(0,90)}…`:r.description,company:r.companyName||'',companyCode:'',companyId:r.companyId,
  client:r.clientName||'',city:r.city||'',point:r.pointName||'',post:r.postName||'',responsible:r.employeeName,zone:'',region:'',
  status:SANCTION_ITEM_STATUS[r.status],originStatus:sanctionOriginStatus(r),createdAt:r.createdAt,updatedAt:r.createdAt,filterAt:r.occurredAt,summary:r.description,source:'SAN',
  originLabel:`Sanciones · ${SANCTION_ORIGIN[r.originType]}`,recommendedAction:'',sanction:r,managed:r.approvedBy?{by:r.approvedBy,at:r.approvedAt,role:r.approvedByRole}:undefined
});
const unique=(values:string[])=>Array.from(new Set(values)).sort((a,b)=>a.localeCompare(b,'es'));
function withinScope(row:ConsoleItem,scope:Scope){ if(row.id.startsWith('incident:')||row.id.startsWith('operator:')||row.id.startsWith('panic:')||row.id.startsWith('visint:'))return true; if(scope.companies && !scope.companies.includes(row.companyCode)) return false; if(scope.zone && row.zone!==scope.zone) return false; if(scope.region && row.region!==scope.region) return false; return true; }
function validateRange(from:string,to:string){ if(!from||!to) return 'Debe elegir siempre una fecha inicio y una fecha fin.'; if(to<from) return 'La fecha fin no puede ser menor que la fecha inicio.'; const start=new Date(`${from}T00:00:00`); const max=new Date(start); max.setFullYear(max.getFullYear()+1); const end=new Date(`${to}T23:59:59`); return end>max?'El período consultado no puede ser mayor a 1 año.':''; }

const severityToPriority=(value:IncidentSeverity|''):Priority=>value==='CRITICAL'?'CRITICAL':value==='MAJOR'?'HIGH':value==='MODERATE'?'MEDIUM':'LOW';
const operationalReportStatus=(value:string):ItemStatus=>{
  const status=value?.trim().toUpperCase();
  if(status==='CORREGIDA'||status==='CORRECTED')return 'CORRECTED';
  return status==='CONFIRMED'||status==='APPROVED'||status==='DISCARDED'||status==='FINALIZED'?status:'PENDING';
};
const incidentToConsoleItem=(record:IncidentRecord):ConsoleItem=>{
  const tax=incidentTaxonomy({reliefLabel:record.reliefLabel,incidentType:record.incidentType,subcategory:record.subcategory,title:record.title,category:record.category});
  return {
  id:`incident:${record.id}`,category:'NOVEDADES',type:tax.category,trayType:tax.type,subtype:tax.subtype,cumplimiento:tax.cumplimiento,momentDetail:tax.moment||undefined,code:record.code,title:record.title||'Incidente sin título',
  evidenceEventId:record.id,photoCount:(record.descriptionImages?.length||0)+(record.resolutionImages?.length||0)+(record.sanctionImages?.length||0),
  company:record.company||'',companyCode:record.companyCode||'',companyId:record.companyId,client:record.client||'',city:record.city||'',point:record.point||'',post:record.post||'',postId:record.postId||record.coordinationPostId,postCode:record.coordinationPostCode||undefined,
  responsible:(record.collaboratorNames??[]).join(', ')||'Operador de Consola',zone:'Zona Costa',region:'Costa Sur',report:{status:record.status==='DRAFT'?'PENDING':record.status},status:record.status==='DRAFT'?'PENDING':'CONFIRMED',originStatus:record.status==='DRAFT'?'Borrador':record.status==='FINALIZED'?'Finalizado':record.status,
  priority:severityToPriority(record.severity),
  createdAt:record.createdAt||record.updatedAt,updatedAt:record.updatedAt,filterAt:record.createdAt||record.updatedAt,summary:record.description||'Incidente en elaboración.',source:'NOV',originLabel:tax.moment?`${tax.category} · ${tax.type}${tax.subtype?` · ${tax.subtype}`:''} · ${tax.moment}`:`${tax.category} · ${tax.type}${tax.subtype?` · ${tax.subtype}`:''}`,
  recommendedAction:record.status==='DRAFT'?'Completar y finalizar la notificación del incidente.':record.coverageAssignmentId
    ?`Cobertura aplicada en Asignaciones: ${record.replacementEmployeeName || 'agente seleccionado'}.`
    :'Incidente finalizado; puede reabrirse para edición desde Consola.'
};};
const compareLocations=(a:LocationOption,b:LocationOption)=>a.client.localeCompare(b.client,'es')||a.point.localeCompare(b.point,'es')||a.post.localeCompare(b.post,'es');
/** Estado que muestra la tabla: el de gestión, con los estados de la pizarra de Consigna en todas las categorías. */
const shownState=(st:NonNullable<ReturnType<typeof caseStates>>)=>st.management;
/** Casos con bloque de estados de la pizarra: Consigna, Hallazgo, Vulnerabilidad e Incidente (reportes, incidentes y alarmas). */
const hasCaseStates=(row:ConsoleItem)=>row.type==='Consigna'||!!row.report;
const operatorReportToConsoleItem=(record:OperatorReport,location?:LocationOption):ConsoleItem=>{
  const tax=reportTaxonomy(record.type,record.category,record.subcategory,record.title);
  return {
  id:`operator:${record.reportId}`,category:'NOVEDADES',type:tax.category,trayType:tax.type,subtype:tax.subtype,cumplimiento:tax.cumplimiento,momentDetail:tax.moment||undefined,
  evidenceEventId:record.reportId,photoCount:record.photoCount||0,
  code:record.originCode||`OPR-${record.reportId.slice(0,8).toUpperCase()}`,title:record.title,company:record.companyName||location?.company||'Sin dato',companyCode:record.companyCode||location?.companyCode||'',companyId:record.companyId||location?.companyId||undefined,client:record.clientName||location?.client||'Sin dato',city:record.city||location?.city||'Sin dato',
  point:record.pointName||'Sin dato',pointId:record.pointId,post:record.postName||'Sin dato',postId:record.postId,postCode:record.postCode,responsible:record.username||'SGI Operador',zone:'',region:'',
  report:{status:operationalReportStatus(record.status)},
  status:operationalReportStatus(record.status)==='FINALIZED'?'APPROVED':operationalReportStatus(record.status),originStatus:statusLabel(operationalReportStatus(record.status)),priority:record.severity,createdAt:record.createdAt,updatedAt:record.occurredAt,filterAt:record.occurredAt,
  summary:record.description,source:'NOV',originLabel:`${tax.category} · ${tax.type}${tax.subtype?` · ${tax.subtype}`:''}`,
  recommendedAction:'Validar el reporte recibido desde SGI Operador.',
  managed:record.managedBy?{by:record.managedBy,role:record.managedRole,at:[record.finalizedAt,record.approvedAt,record.discardedAt,record.confirmedAt].filter(Boolean).sort().at(-1)}:undefined
};};
const panicToConsoleItem=(alarm:PanicAlarm):ConsoleItem=>{
  const tax=alarmTaxonomy(alarm.sourceType);
  return {
  id:`panic:${alarm.id}`,category:'ALARMAS',type:tax.category,trayType:tax.type,subtype:tax.subtype,cumplimiento:tax.cumplimiento,code:`${alarm.sourceType==='DURESS'?'COA':'PAN'}-${alarm.id.slice(0,8).toUpperCase()}`,
  title:alarm.sourceType==='DURESS'?'Posible coacción':'Botón de Pánico activado',company:alarm.companyName,companyCode:'',companyId:alarm.companyId,
  client:alarm.clientName,city:alarm.city,point:alarm.pointName,pointId:alarm.pointId,post:alarm.postName,postId:alarm.postId,responsible:alarm.employeeName,
  zone:'',region:'',report:{status:alarm.status},status:alarm.status==='NEW'?'PENDING':'CONFIRMED',
  originStatus:alarm.status==='NEW'?'Nueva':alarm.status==='ACKNOWLEDGED'?'Reconocida':'Resuelta',priority:'CRITICAL',createdAt:alarm.triggeredAt,
  updatedAt:alarm.resolvedAt||alarm.acknowledgedAt||alarm.triggeredAt,filterAt:alarm.triggeredAt,
  summary:alarm.sourceType==='DURESS'?`Verificación de coacción sin respuesta válida en ${alarm.pointName} · ${alarm.postName}.`: `${alarm.employeeName} activó el botón de Pánico desde ${alarm.pointName} · ${alarm.postName}.`,source:'ALM',originLabel:`${tax.category} · ${tax.type} · ${tax.subtype}`,
  managed:alarm.resolvedBy?{by:alarm.resolvedBy,at:alarm.resolvedAt,role:alarm.resolvedRole}:alarm.acknowledgedBy?{by:alarm.acknowledgedBy,at:alarm.acknowledgedAt,role:alarm.acknowledgedRole}:undefined,
  recommendedAction:alarm.status==='NEW'?'Contactar al agente y reconocer la alarma.':alarm.status==='ACKNOWLEDGED'?'Registrar la atención y resolver la alarma.':alarm.resolutionNote||'Alarma resuelta.'
};};

/** Ejecución que VISINT marcó como "no cumple" el umbral: queda pendiente hasta que el monitorista la revisa. */
/** Estados como Alarmas electrónicas: Nueva (sin revisar), Reconocida (no cumple, falta el incidente) y Resuelta
 *  (descartada, o confirmada con su incidente ya finalizado). */
/** Estado en el listado: Pendiente → Aprobada (o Descartada) → Confirmada cuando de la aprobación sale un incidente. */
const visintItemStatus=(x:VisintException):ItemStatus=>x.consoleStatus??(!x.monitorDecision?'PENDING':x.monitorDecision==='DISMISSED'?'DISCARDED':'APPROVED');
/** `link`: incidente emitido desde la excepción; el caso queda Confirmada con su código, sin una segunda fila. */
const visintToConsoleItem=(x:VisintException,link?:{code:string;status:string}):ConsoleItem=>{
  const row=visintPhotosToConsoleItem(x,link),late=x.late;
  if(!late)return row;
  // El mismo relevo se registró tarde: una sola fila con el código y la fecha del relevo, y todos sus motivos.
  const photos=[...new Set((x.relief??[]).map(o=>o.name))].join(', ')||'Foto del relevo';
  const issued=late.incident&&late.incident.status!=='DRAFT'?late.incident:null;
  const previous=late.previous?.length?` · Antes: ${late.previous.map(p=>`${p.employeeName} (${p.code})`).join(', ')}`:'';
  return {...row,code:late.code,title:`Relevo con ${reliefReasons(x)} observaciones`,cumplimiento:'Tardío',
    momentDetail:`Registrado tarde · No cumple VISINT: ${photos}${previous}`,
    originStatus:link&&link.status!=='DRAFT'?row.originStatus:issued&&x.monitorDecision?`Incidente ${issued.code}`:row.originStatus,
    createdAt:late.expectedFrom,filterAt:late.expectedFrom,rangeAt:x.reviewedAt||x.executedAt,
    summary:`${late.detail} Turno: ${formatDateTime(late.expectedFrom)}${late.expectedTo?` – ${formatDateTime(late.expectedTo)}`:''}. ${row.summary}`,
    recommendedAction:x.monitorDecision?row.recommendedAction:'Revisar la tardanza y las fotos, y registrar una sola decisión para el relevo: no cumple (con la acción correctiva) o sí cumple.'};
};
const visintPhotosToConsoleItem=(x:VisintException,link?:{code:string;status:string}):ConsoleItem=>{
  const group=reliefGroup(x);
  const title=x.patrol?roundTitle(x.patrol):group?reliefGroupTitle(group):(x.documents?.length??0)>1?`${x.documents!.join(' y ')} no cumplen el umbral de VISINT`:x.validationType==='UNIFORM'?(x.reasonCode==='HUMAN_REVIEW_REQUIRED'?'Porte del agente entrante para revisar':'El agente entrante no cumple el porte'):`${x.taskName||x.groupName||'Ejecución'} no cumple el umbral de VISINT`;
  const tax=visintTaxonomy(x.module,x.patrol?.passedCheckpoints,title);
  return {
  id:`visint:${x.reviewId}`,category:'VISINT',type:tax.category,trayType:tax.type,subtype:tax.subtype,cumplimiento:tax.cumplimiento,momentDetail:group?[...new Set(group.map(o=>o.name))].join(' · '):tax.moment||title,code:`VIS-${x.reviewId.slice(0,8).toUpperCase()}`,
  title,evidenceEventId:x.executionId,evidenceDocs:!x.patrol&&(x.documentRefs?.length??0)>1?x.documentRefs:undefined,
  company:x.companyName||'',companyCode:x.companyCode||'',companyId:x.companyId,client:x.clientName||'',city:x.city||'',
  point:x.pointName||'',post:x.postName||'',postId:x.postId,responsible:x.employeeName||'Agente sin ficha',zone:'',region:'',
  status:visintItemStatus(x),
  originStatus:link&&link.status!=='DRAFT'?`Incidente ${link.code}`:statusLabel(visintItemStatus(x)),
  priority:x.monitorDecision?'MEDIUM':'HIGH',createdAt:x.executedAt,updatedAt:x.monitorAt||x.reviewedAt||x.executedAt,filterAt:x.reviewedAt||x.executedAt,
  summary:x.patrol?`VISINT rechazó la última foto de ${x.patrol.checkpoints.length} ${x.patrol.checkpoints.length===1?'hito':'hitos'} de la ronda ${x.patrol.name}: ${x.patrol.checkpoints.map(c=>`${c.name} (${c.matchScore==null?'sin dato':`${Math.round(c.matchScore*100)} %`})`).join(', ')}. El agente ya cerró la ronda.`:group?`VISINT observó ${group.length} fotos del mismo relevo. ${group.map(o=>`${o.name}: ${observationText(o)}`).join('. ')}.`:x.validationType==='UNIFORM'?`VISINT revisó el uniforme y la presentación del agente entrante: ${visintReasonExplanation(x.reasonCode,x.validationType)}`:`VISINT evaluó la foto de ${moduleLabel(x.module).toLowerCase()}${x.groupName?` (${x.groupName})`:''}: ${visintReasonExplanation(x.reasonCode,x.validationType)}${x.matchScore==null?'':` Coincidencia ${Math.round(x.matchScore*100)} %`}; el umbral exigido es ${Math.round(x.matchThreshold*100)} %.`,
  source:'VIS',originLabel:`VISINT · ${tax.type}${tax.subtype?` · ${tax.subtype}`:''}`,
  managed:x.monitorBy?{by:x.monitorBy,at:x.monitorAt,role:x.monitorRole}:undefined,
  recommendedAction:x.monitorDecision?(x.consoleStatus==='APPROVED'?'Generar el incidente (con o sin sanción) para confirmar la excepción.':'Revisión del monitorista registrada.'):x.patrol?'Revisar cada hito contra su referencia, marcar cada uno como cumple o no cumple y guardar la decisión de la ronda.':group?'Revisar todas las observaciones y registrar una sola decisión para el relevo: no cumple (con la acción correctiva) o sí cumple.':'Revisar la foto contra la referencia y marcar la excepción como no cumple (con la acción correctiva) o como sí cumple.',
  visint:x
};};
/** Turno sin cobertura confirmada (tarjetas Coberturas pendientes y Reasignaciones activas). */
type CoverageRow={id:string;postId:string;postCode:string;post:string;point:string;client:string;company:string;city:string;shiftCode:string;
  startsAt:string;responsible:string;state:'SIN_AGENTE'|'REEMPLAZO'|'REEMPLAZO_MONITOREO'|'RELEVO_PENDIENTE';detail:string};
const COVERAGE_STATE:Record<CoverageRow['state'],string>={SIN_AGENTE:'Sin agente',REEMPLAZO:'Reemplazo sin relevo',REEMPLAZO_MONITOREO:'Reemplazo en Monitoreo',RELEVO_PENDIENTE:'Relevo sin confirmar'};
const coverageToConsoleItem=(x:CoverageRow,_origin:string):ConsoleItem=>({
  id:x.id,category:'CONSIGNAS',type:'Consigna',trayType:'Relevo',subtype:'',cumplimiento:'Tardío',momentDetail:x.shiftCode?`${COVERAGE_STATE[x.state]??x.state} · Turno ${x.shiftCode}`:COVERAGE_STATE[x.state]??x.state,code:x.postCode||x.shiftCode||'',
  title:x.detail,originLabel:`Incidente · Relevo · ${COVERAGE_STATE[x.state]??x.state}`,company:x.company,companyCode:'',client:x.client,city:x.city,point:x.point,post:x.post,postId:x.postId,
  postCode:x.postCode||undefined,responsible:x.responsible,zone:'',region:'',status:'PENDING',createdAt:x.startsAt,updatedAt:x.startsAt,
  summary:x.detail,source:'CNS',recommendedAction:x.detail
});
/** Evaluación VISINT todavía sin veredicto (en cola, reintentando o con error final). */
type VisintPendingRow={id:string;kind:'AUTOMATIC'|'ESCALATED';company:string;client:string;city:string;point:string;post:string;employee:string;at:string;status:string;detail:string};
const visintPendingToConsoleItem=(x:VisintPendingRow):ConsoleItem=>({
  id:`visint-pending:${x.id}`,category:'VISINT',type:'Consigna',trayType:'',subtype:'',cumplimiento:'Pendiente VISINT',
  code:`VIS-${x.id.slice(0,8).toUpperCase()}`,title:x.detail,originLabel:x.kind==='ESCALATED'?'VISINT · Vencidos o escalados':'VISINT · Procesamiento automático',
  company:x.company,companyCode:'',client:x.client,city:x.city,point:x.point,post:x.post,responsible:x.employee,zone:'',region:'',
  status:x.kind==='ESCALATED'?'ESCALATED':'IN_PROGRESS',createdAt:x.at,updatedAt:x.at,summary:x.detail,source:'VIS',recommendedAction:x.detail
});
/** subcategory/incidentType: tipo del catálogo de incidentes (categoría Servicio) que se preselecciona al notificar. */
const NON_COMPLIANCE:Record<NonCompliance['kind'],{label:string;title:string;code:string;action:string;subcategory:string;incidentType:string;severity:IncidentSeverity;sanctionSeverity:'LOW'|'MEDIUM'}>={
  RELEVO:{label:'Relevo no realizado',title:'Relevo no registrado',code:'REV',action:'Contactar al Agente y confirmar si tomó el Puesto; registrar la novedad si no se presentó.',subcategory:'Asistencia y Puntualidad',incidentType:'Relevo tardío',severity:'MODERATE',sanctionSeverity:'MEDIUM'},
  CONSIGNA:{label:'Consigna no cumplida',title:'Consigna no cumplida',code:'CNS',action:'Revisar la consigna con el Agente y su supervisor.',subcategory:'Cumplimiento Operativo',incidentType:'Falta de cumplimiento de consignas',severity:'MINOR',sanctionSeverity:'LOW'},
  PATRULLA:{label:'Patrulla omitida',title:'Patrulla omitida',code:'PAT',action:'Revisar con el Agente por qué no ejecutó la patrulla programada.',subcategory:'Cumplimiento Operativo',incidentType:'Patrulla no ejecutada',severity:'MINOR',sanctionSeverity:'LOW'},
  PATRULLA_INCOMPLETA:{label:'Patrulla incompleta',title:'Patrulla incompleta',code:'PTI',action:'Revisar con el Agente por qué no completó la patrulla.',subcategory:'Cumplimiento Operativo',incidentType:'Patrulla no ejecutada',severity:'MINOR',sanctionSeverity:'LOW'}
};
/** Fundamento predefinido de la sanción al notificar un incidente desde un incumplimiento (el monitor puede editarlo). */
const nonComplianceSanctionText=(x:NonCompliance,window:string):string=>{
  const detail=(x.detail??'').trim();
  switch(x.kind){
    case 'CONSIGNA':return `Se sanciona al agente por incumplir una consigna del Puesto. ${detail} Turno: ${window}. La consigna es de ejecución obligatoria y no quedó cumplida durante el turno.`;
    case 'PATRULLA':return `Se sanciona al agente por no ejecutar la patrulla programada para su turno. ${detail} Turno: ${window}. No inició la patrulla dentro de la ventana establecida.`;
    case 'PATRULLA_INCOMPLETA':return x.title==='Patrulla omitida'
      ?`Se sanciona al agente por cerrar la patrulla programada sin registrar ningún hito. ${detail} Turno: ${window}.`
      :`Se sanciona al agente por no completar la patrulla programada. ${detail} Turno: ${window}. No registró todos los hitos exigidos por el protocolo de patrullaje.`;
    default:return x.title==='Relevo registrado tarde'
      ?`Se sanciona al agente por registrar el relevo del Puesto fuera de la hora de inicio del turno. ${detail} Turno: ${window}.`
      :x.title==='Asignación tardía'||x.title==='Relevo tardío'
      ?`Se sanciona al agente por quedar asignado con el turno ya iniciado y no registrar el relevo. ${detail} Turno: ${window}.`
      :x.title==='Relevo no realizado'
      ?`Se sanciona al agente por no realizar el relevo: el turno cerró sin registro. ${detail} Turno: ${window}.`
      :`Se sanciona al agente por no registrar el relevo del Puesto. ${detail} Turno: ${window}.`;
  }
};
/** Resolución predefinida del incidente según el origen del incumplimiento (el monitor puede editarla). */
const NON_COMPLIANCE_RESOLUTION:Record<NonCompliance['kind'],string>={
  RELEVO:'Se contactó al agente y se confirmó si tomó el Puesto. Se registra el incidente para el seguimiento correspondiente.',
  CONSIGNA:'Se revisó la consigna con el agente y su supervisor, y se reforzó su cumplimiento obligatorio.',
  PATRULLA:'Se consultó al agente el motivo por el que no ejecutó la patrulla y se le recordó cumplirla en la ventana establecida.',
  PATRULLA_INCOMPLETA:'Se consultó al agente el motivo por el que no completó la patrulla y se le recordó cumplirla completa en la ventana establecida.',
};
/** Tipo del catálogo de incidentes (Servicio · Cumplimiento Operativo) que se preselecciona según el módulo de la excepción de VISINT. */
const VISINT_INCIDENT_TYPE:Record<string,string>={
  BITACORA:'Control de acceso incorrecto',CONSIGNA:'Falta de cumplimiento de consignas',PATRULLA:'Patrulla incompleta',RELEVO:'Falta de notificación / comunicación',
};
const VISINT_RESOLUTION='Se revisó la evidencia fotográfica con el agente y se le indicó el procedimiento correcto de captura.';
/**
 * Momento del incumplimiento para ordenar la bandeja: el fin de la ventana esperada si ya pasó; si la ventana sigue abierta
 * (turno en curso), su inicio. Así un fin de turno que aún no ocurre no se muestra como lo más reciente.
 */
const nonComplianceMoment=(x:NonCompliance)=>x.expectedTo&&instantMs(x.expectedTo)<=Date.now()?x.expectedTo:x.expectedFrom;
/** `link`: incidente notificado desde este incumplimiento. Si ya no es borrador, el caso está gestionado (Confirmada). */
/** Incidente de la fila de VISINT con la forma que usa la pantalla. */
const visintIncidentOf=(x:NonNullable<VisintException['incident']>):VisintSanctionIncident=>({id:x.id,code:x.code,status:x.status,sanction:!!x.sanction});
const nonComplianceToConsoleItem=(x:NonCompliance,given?:NcLink):ConsoleItem=>{
  // Mismo relevo con fotos observadas: el caso es el de VISINT. Aquí entró por la hora de su turno.
  if(x.visint)return {...visintToConsoleItem(x.visint,x.visint.incident??undefined),rangeAt:x.expectedFrom};
  const link=given??x.incident??undefined;
  const meta=NON_COMPLIANCE[x.kind];
  const handled=!!link&&link.status!=='DRAFT';
  const window=x.expectedTo?`${formatDateTime(x.expectedFrom)} – ${formatDateTime(x.expectedTo)}`:formatDateTime(x.expectedFrom);
  const tax=nonComplianceTaxonomy(x.kind,x.label,x.title,x.detail,x.shiftClosed);
  return {
    id:`noncompliance:${x.id}`,category:'CONSIGNAS',type:tax.category,trayType:tax.type,subtype:tax.subtype,cumplimiento:tax.cumplimiento,momentDetail:tax.moment||undefined,caseNote:x.previous?.length?`Antes: ${x.previous.map(p=>`${p.employeeName} (${p.code})`).join(', ')}`:undefined,code:`${meta.code}-${x.id.split(':')[1].slice(0,8).toUpperCase()}`,
    title:x.title||meta.title,company:x.companyName||'',companyCode:x.companyCode||'',companyId:x.companyId,client:x.clientName||'',city:x.city||'',
    point:x.pointName||'',post:x.postName||'',postId:x.postId,responsible:x.employeeName||'Agente sin ficha',zone:'',region:'',
    status:handled?'CONFIRMED':'PENDING',originStatus:link?`Gestionado · ${link.code}`:x.kind==='RELEVO'?(/asignado fuera de hora/i.test(x.label||'')?undefined:x.label||(x.shiftClosed?'Relevo no realizado':'Relevo pendiente')):'Vencida',priority:x.kind==='RELEVO'?'HIGH':'MEDIUM',createdAt:x.openedAt??x.expectedFrom,updatedAt:x.changedAt??nonComplianceMoment(x),filterAt:x.expectedFrom,
    summary:`${x.detail} Turno: ${window}`,source:'CNS',originLabel:tax.moment?`${tax.category} · ${tax.type} · ${tax.moment}`:`Incumplimientos · ${x.label||meta.label}`,
    recommendedAction:x.sanctionId?`Sanción automática ${SANCTION_STATUS[x.sanctionStatus||'']||x.sanctionStatus||'generada'}.`:meta.action,
    nonCompliance:link?{...x,incident:{id:link.id,code:link.code,status:link.status,sanctionStatus:link.sanctionStatus}}:x
  };
};
/** Misma lista de alarmas: se conserva el arreglo anterior para no recalcular filtros, filas y tabla sin cambios. */
const samePanics=(a:PanicAlarm[],b:PanicAlarm[])=>a===b||(a.length===b.length&&JSON.stringify(a)===JSON.stringify(b));
/**
 * Datos del caso para consultar sus reincidencias: VISINT e Incumplimientos (Incidente · Relevo, Bitácora, Patrulla, Consigna),
 * alarmas (Incidente · Alarma) y reportes del Operador de Hallazgo y Vulnerabilidad. El Incidente reportado a mano y las sanciones no.
 */
/** Estado de la bandeja: en las Consignas, su estado de gestión y, si hubo evidencia, el desglose VISINT y Monitoreo (pizarra). */
/** Las columnas de estado son angostas y su etiqueta baja de línea: «(con obs)», «sin/con sanción», «No efectuado» y «En curso» no se parten. */
const keepTogether=(label:string)=>label.replace(' (con obs)',' (con\u00a0obs)').replace(/ (sin|con) sanción/,' $1\u00a0sanción').replace(/^(No|En) /,'$1\u00a0');
function CaseStateCell({row}:{row:ConsoleItem}){
  const st=hasCaseStates(row)?caseStates(row):null;
  return st?<StatusBadge label={keepTogether(shownState(st).label)} tone={shownState(st).tone}/>:<StatusBadge status={row.status} catalog={ITEM_STATUS} label={keepTogether(ITEM_STATUS[row.status].label)}/>;
}
/**
 * Estado de resolución de Comando: el Cumplimiento Monitoreo de la pizarra (Pendiente hasta que Comando decide).
 * - Sanción: ya es la resolución de Comando; con o sin sanción según siga vigente (su trámite sigue en Sanciones).
 * - Control de accesos (Bitácora) sin excepción de VISINT: «No aplica», porque la pizarra no le da Monitoreo y nadie lo decide.
 * Raya solo en lo demás sin esos estados (p. ej. las coberturas de las tarjetas).
 */
const NOT_APPLICABLE:StateChip={label:'No aplica',tone:'neutral',note:'Control de accesos no lleva resolución de Comando'};
const resolutionOf=(row:ConsoleItem):StateChip|null=>{
  if(row.sanction)return rejectedState(row.sanction.status);
  const st=hasCaseStates(row)?caseStates(row):null;
  return st?.monitoring??(st?.family==='B'?NOT_APPLICABLE:null);
};
function ResolutionCell({row}:{row:ConsoleItem}){
  const m=resolutionOf(row);
  return m?<span title={m.note}><StatusBadge label={keepTogether(m.label)} tone={m.tone}/></span>:<span className="cj-missing" title="Sin estado de resolución">—</span>;
}
/** Observación que escribió el Agente en la app del Operador (ejecución, ronda o ingreso de bitácora). Solo en el detalle. */
const agentObservation=(row:ConsoleItem)=>(row.visint?.agentObservation||row.execution?.detail||'').trim();
/** Ejecución de la patrulla del caso (ronda rechazada por VISINT, patrulla incompleta, en curso o aprobada): su «Registro de ejecución». */
const casePatrolExecution=(row:ConsoleItem)=>row.visint?.patrol?.id??row.execution?.patrolExecutionId
  ??(row.nonCompliance?.kind==='PATRULLA_INCOMPLETA'?row.nonCompliance.id.split(':')[1]:undefined);
/** Por qué la ejecución quedó «(con obs)»: foto rechazada por VISINT, relevo tardío o activos dañados o no encontrados. */
const observationReason=(row:ConsoleItem)=>(row.visint?.observationReason||row.execution?.observationReason||row.nonCompliance?.observationReason||'').trim();
function recurrenceContext(row:ConsoleItem):RecurrenceContext|null{
  const v=row.visint,n=row.nonCompliance;
  if((row.type==='Consigna'||row.type==='Incidente')&&RECURRENCE_TYPES.includes(row.trayType)){
    if(v)return {category:row.type,type:row.trayType,client:v.clientName,pointId:v.pointId,postId:v.postId,at:v.reviewedAt||v.executedAt,exclude:v.reviewId,pointName:row.point,postName:row.post};
    if(n)return {category:row.type,type:row.trayType,client:n.clientName,pointId:n.pointId,postId:n.postId,at:n.expectedFrom,exclude:n.id,employeeId:n.employeeId,pointName:row.point,postName:row.post};
    if(row.id.startsWith('panic:'))return {category:row.type,type:row.trayType,client:row.client,pointId:row.pointId,postId:row.postId,at:row.filterAt||row.createdAt,exclude:row.id.slice('panic:'.length),pointName:row.point,postName:row.post};
  }
  if((row.type==='Hallazgo'||row.type==='Vulnerabilidad')&&row.id.startsWith('operator:')&&row.trayType&&row.trayType!=='Sin clasificar')
    return {category:row.type,type:row.trayType,client:row.client,pointId:row.pointId,postId:row.postId,at:row.filterAt||row.createdAt,exclude:row.id.slice('operator:'.length),pointName:row.point,postName:row.post};
  return null;
}
/** Trazabilidad de una consigna sin excepción ni incumplimiento: el registro del agente, que solo conoce la fila. */
/** El relevo (preventivo, en curso o registrado) trae su línea de tiempo completa del servidor, con el envío del agente. */
const executionEvents=(row:ConsoleItem):CaseEvent[]=>row.execution&&!/^execution:(PRE|RIN|REL):/.test(row.id)?[{at:row.execution.at,state:(()=>{const st=caseStates(row);return st?shownState(st).label:row.execution.management})(),
  actor:row.execution.employeeName,actorRole:'Agente',action:'Registró en la app del Operador',detail:[row.execution.observationReason,row.execution.detail].filter(Boolean).join(' · ')||null,origin:'AGENT'}]:[];
/** Pasos que la fila ya conoce de un caso que no es consigna: registro y gestión. La alarma trae su historial del servidor. */
const rowEvents=(row:ConsoleItem):CaseEvent[]=>{
  if(row.id.startsWith('panic:'))return [];
  const fromOperator=row.id.startsWith('operator:');
  // La novedad del Operador nace Pendiente (Estado de ejecución, como en Novedades); debajo, de dónde llegó.
  const first:CaseEvent={at:row.createdAt,state:fromOperator?'Pendiente':'Registrado',actor:row.responsible||null,actorRole:null,
    action:[fromOperator?'Recibido desde SGI Operador':null,row.originLabel?`Origen: ${row.originLabel}`:null].filter(Boolean).join(' · ')||null,
    detail:row.title||null,origin:fromOperator?'AGENT':'MANUAL'};
  // La novedad del Operador trae su historial del servidor; en el resto, la última gestión que la fila conoce.
  return fromOperator||!row.managed?.at?[first]
    :[first,{at:row.managed.at,state:row.originStatus||'Gestionado',actor:row.managed.by,actorRole:null,action:'Gestionó el caso',detail:null,origin:'MANUAL'}];
};
const canDecideVisint=(user:UatUser)=>user==='monitor'||user==='coord'||user==='asistente';

/** Filtros de la búsqueda que también acotan el detalle de las tarjetas consultadas aparte (sin período, tipo ni estado: son estados actuales). */
function cardFilters(f:Filters):Record<string,string>{
  const out:Record<string,string>={};
  const put=(key:string,value:string)=>{if(value&&value!=='ALL')out[key]=value.trim()};
  put('query',f.query);put('company',f.company);put('client',f.client);put('city',f.city);put('point',f.point);put('post',f.post);put('responsible',f.responsible);
  return out;
}
export default function ConsolaMonitor({initialCaseId='',notificationTarget}:{initialCaseId?:string,notificationTarget?:{id:string}|null}){
  const user=getUser();
  const scope=scopeByUser[user];
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [dateReset,setDateReset]=useState(0);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(EMPTY_FILTERS);
  const [searching,setSearching]=useState(false);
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
  const [incidentsReady,setIncidentsReady]=useState(false);
  /** Sube al guardar un incidente: vuelve a pedir las páginas sin depender de la lista completa. */
  const [incidentsVersion,setIncidentsVersion]=useState(0);
  /** Incidente más reciente por excepción de VISINT visible (id, código, estado y si lleva sanción). */
  const [visintLinks,setVisintLinks]=useState<Map<string,VisintSanctionIncident>>(new Map());
  const [reportsReady,setReportsReady]=useState(false);
  const [panicReady,setPanicReady]=useState(false);
  const [operatorReports,setOperatorReports]=useState<OperatorReport[]>([]);
  const [panicAlarms,setPanicAlarms]=useState<PanicAlarm[]>([]);
  const [panicError,setPanicError]=useState('');
  const [rangeSourceError,setRangeSourceError]=useState('');
  /** Desde de las alarmas de Pánico: el de la última búsqueda, para que el refresco de 15 s no la reemplace. */
  const panicSince=useRef(`${DEFAULT_TO}T00:00:00Z`);
  const [panicNote,setPanicNote]=useState('');
  const [panicSaving,setPanicSaving]=useState(false);
  useEffect(()=>{setPanicNote('');setPanicError('')},[detailId]);
  const [visintExceptions,setVisintExceptions]=useState<VisintException[]>([]);
  const [nonCompliance,setNonCompliance]=useState<NonCompliance[]>([]);
  const [visintComment,setVisintComment]=useState('');
  /** Ronda de patrulla: decisión de cada hito pendiente antes de guardar. */
  const [visintChecks,setVisintChecks]=useState<Record<string,CheckpointDecision>>({});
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
      if(notificationTarget.id.startsWith('incident:')){
        // Notificación de un incidente: se pide solo ese incidente (ya no se descarga todo el historial) y se abre su detalle.
        void api.incident(notificationTarget.id.slice('incident:'.length)).then(record=>{
          if(current){setIncidents(prev=>prev.some(x=>x.id===record.id)?prev:[record as IncidentRecord,...prev]);setDetailId(`incident:${record.id}`)}
        }).catch(()=>{if(current)setNotificationError('No se pudo abrir la notificación. El caso puede estar fuera de tu alcance actual.')})
          .finally(()=>{if(current)setNotificationLoading(false)});
        return ()=>{current=false};
      }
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
  const [allLocationOptions,setAllLocationOptions]=useState<LocationOption[]>([]);
  const [coordinationError,setCoordinationError]=useState(false);
  /** Todos los Puntos del alcance (servidor), para que las listas de filtros cubran todo lo que puede devolver la bandeja. */
  const [filterCatalog,setFilterCatalog]=useState<{company:string|null;client:string|null;city:string|null;point:string|null;post:string|null}[]>([]);
  useEffect(()=>{let current=true;void api.consoleCatalog().then(rows=>{if(current)setFilterCatalog(rows)}).catch(()=>{if(current)setFilterCatalog([])});return()=>{current=false}},[user]);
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
    // Ya no se descarga todo el historial: las páginas del servidor traen lo visible y el incidente a editar se pide por id.
    setIncidents([]);setIncidentsError('');setIncidentsReady(true);
    return ()=>{current=false};
  },[user]);
  /** Incidente a editar que no está en lo guardado en esta sesión: se pide solo ese. */
  useEffect(()=>{
    if(!editingIncidentId||incidents.some(x=>x.id===editingIncidentId))return;
    let current=true;
    void api.incident(editingIncidentId).then(record=>{if(current){setIncidents(prev=>prev.some(x=>x.id===record.id)?prev:[record as IncidentRecord,...prev]);setIncidentsError('')}})
      .catch(()=>{if(current)setIncidentsError('No se pudo cargar el incidente.')});
    return ()=>{current=false};
  },[editingIncidentId,incidents,incidentsRefresh]);

  useEffect(()=>{
    let current=true;
    setLocationsLoading(true);
    setLocationsError('');
    // Puestos de Coordinación (Supervisión y Monitoreo), para reasignar. Si fallan, los clientes se cargan igual.
    const coordination=(api.operationCoordinationPosts() as Promise<Parameters<typeof coordinationLocation>[0][]>).then(rows=>{if(current)setCoordinationError(false);return rows.map(coordinationLocation)}).catch(()=>{if(current)setCoordinationError(true);return []});
    void Promise.all([api.clients(),api.serviceOverview(),coordination]).then(([catalog,overview,coordinationOptions])=>{
      if(!current)return;
      const clients=new Map((catalog as ClientOption[]).map(client=>[client.id,client]));
      const seen=new Set<string>();
      const all=(overview.rows as ServiceLocationRow[]).flatMap(row=>{
        const client=clients.get(row.clientId);
        if(!client||!row.postId||seen.has(row.postId))return [];
        seen.add(row.postId);
        return [{state:row.state,location:{clientId:client.id,client:client.name,pointId:row.pointId,point:row.pointName,postId:row.postId,postCode:row.postCode,post:row.postName,companyId:row.companyId,company:row.companyName,companyCode:'',city:''}}];
      }).sort((a,b)=>compareLocations(a.location,b.location));
      // Puntos y Puestos activos con Compañía operativa asignada; no se exige que estén configurados (TO_CONFIGURE entra; INACTIVE y PENDING_ASSIGNMENT no).
      setLocationOptions([...all.filter(x=>x.state==='ACTIVE'||x.state==='TO_CONFIGURE').map(x=>x.location),...coordinationOptions].sort(compareLocations));
      // Catálogo completo: respaldo para precargar incidentes de Puestos con turnos que aún no están al 100 % configurados.
      setAllLocationOptions([...all.map(x=>x.location),...coordinationOptions]);
    }).catch(()=>{
      if(!current)return;
      setLocationOptions([]);setAllLocationOptions([]);
      setLocationsError('No se pudo cargar el catálogo de clientes y ubicaciones.');
    }).finally(()=>{if(current)setLocationsLoading(false)});
    return ()=>{current=false};
  },[user,locationsRefresh]);

  useEffect(()=>{
    let current=true;
    // Ya no se descargan los reportes completos: las Novedades llegan paginadas por `noveltiesPage` y el detalle se pide por id.
    setOperatorReports([]);setReportsReady(true);
    return ()=>{current=false};
  },[user]);
  useEffect(()=>{
    let current=true;
    const refresh=()=>{const since=panicSince.current;void api.panicAlarms(since).then(data=>{
      if(current&&since===panicSince.current){setPanicAlarms(prev=>samePanics(prev,data as PanicAlarm[])?prev:data as PanicAlarm[]);setPanicError('')}
    }).catch(()=>{if(current)setPanicError('No se pudieron actualizar las alarmas de Pánico.')})
      .finally(()=>{if(current)setPanicReady(true)})};
    refresh(); const timer=window.setInterval(()=>{if(document.visibilityState==='visible')refresh()},PANIC_ALARMS_REFRESH_MS);
    return()=>{current=false;window.clearInterval(timer)};
  },[user]);
  useEffect(()=>{
    let current=true;
    setVisintExceptions([]);setNonCompliance([]);
    // Las páginas del servidor ya cubren estas fuentes: la lista completa solo se pide para abrir un caso enlazado.
    if(initialCaseId.startsWith('visint:'))void api.visintExceptions(DEFAULT_FROM,DEFAULT_TO).then(data=>{if(current)setVisintExceptions(data as VisintException[])})
      .catch(()=>{if(current)setVisintExceptions([])});
    if(initialCaseId.startsWith('noncompliance:'))void api.nonCompliance(DEFAULT_FROM,DEFAULT_TO).then(data=>{if(current)setNonCompliance(data as NonCompliance[])})
      .catch(error=>{if(current){setNonCompliance([]);setRangeSourceError(rangeSourceMessage('Incumplimientos',error))}});
    return ()=>{current=false};
  },[user,initialCaseId]);
  const incidentRows=useMemo(()=>incidents.map(incidentToConsoleItem),[incidents]);
  const visintRows=useMemo(()=>{
    return visintExceptions.map(x=>visintToConsoleItem(x,visintLinks.get(x.reviewId)));
  },[visintExceptions,visintLinks]);
  /** Incidente más reciente por incumplimiento visible (para mostrarlo como gestionado). */
  const [ncLinks,setNcLinks]=useState<Map<string,NcLink>>(new Map());
  const nonComplianceRows=useMemo(()=>nonCompliance.map(x=>nonComplianceToConsoleItem(x,ncLinks.get(x.id))),[nonCompliance,ncLinks]);
  const locationsByPoint=useMemo(()=>new Map(locationOptions.map(location=>[location.pointId,location])),[locationOptions]);
  const incidentReportIds=useMemo(()=>new Set(incidents.map(incident=>incident.operationalReportId).filter(Boolean)),[incidents]);
  const operatorRows=useMemo(()=>operatorReports
    .filter(report=>!incidentReportIds.has(report.reportId))
    .map(report=>operatorReportToConsoleItem(report,locationsByPoint.get(report.pointId))),[operatorReports,locationsByPoint,incidentReportIds]);
  //const allRows=useMemo(()=>[...operatorRows,...DATA,...incidentRows],[operatorRows,incidentRows]);
  const allRows=useMemo(()=>[...panicAlarms.map(panicToConsoleItem),...operatorRows,...incidentRows,...visintRows,...nonComplianceRows,...(notificationReport&&!operatorRows.some(row=>row.id===`operator:${notificationReport.reportId}`)&&!incidentReportIds.has(notificationReport.reportId)?[operatorReportToConsoleItem(notificationReport,locationsByPoint.get(notificationReport.pointId))]:[])],[panicAlarms,operatorRows,incidentRows,visintRows,nonComplianceRows,notificationReport,locationsByPoint,incidentReportIds]);
  const scoped=useMemo(()=>allRows.filter(x=>withinScope(x,scope)),[allRows,scope]);
  /** Estados que existen en la pestaña elegida (Todos = todas las categorías), en el orden del ciclo de vida. */
  /** Estado de gestión: los mismos cinco en todas las pestañas (el estado de origen se ve en el detalle). */
  const statusesFor=(type=filters.type,trayType=filters.trayType)=>noveltyStatuses(type,trayType);
  const statusOptions=useMemo(()=>[{value:'ALL',label:'Todos'},...statusesFor().map(s=>({value:s,label:statusLabel(s)}))],[filters.type,filters.trayType]);
  // El caso que llega desde Dashboard o una notificación se abre una sola vez. `scoped` cambia en cada
  // actualización (pánicos cada 15 s): sin esta marca, el detalle se volvía a abrir después de cerrarlo.
  const openedInitialCase=useRef('');
  useEffect(()=>{
    if(!initialCaseId){openedInitialCase.current='';return}
    // Un aviso puede traer cualquiera de las observaciones del relevo: todas abren el mismo caso.
    const target=openedInitialCase.current===initialCaseId?undefined:scoped.find(row=>row.id===initialCaseId)??scoped.find(row=>row.visint?.relief?.some(o=>`visint:${o.reviewId}`===initialCaseId)||isLateCase(row,initialCaseId));
    if(!target)return;
    openedInitialCase.current=initialCaseId;setDetailId(target.id);
  },[initialCaseId,scoped]);
  const dateError=useMemo(()=>validateRange(filters.dateFrom,filters.dateTo),[filters.dateFrom,filters.dateTo]);
  const [winKey,setWinKey]=useState('');
  useEffect(()=>{
    if(!user)return;
    let current=true;
    const load=()=>void api.operativeWindow().then(w=>{if(!current)return;opWindow={zone:w.zone,shiftStart:w.shiftStart,start:Date.parse(w.start),end:Date.parse(w.end)};setWinKey(w.shiftStart)}).catch(()=>{});
    load();const timer=window.setInterval(load,CONSOLE_SOURCE_REFRESH_MS);
    return()=>{current=false;window.clearInterval(timer)};
  },[user]);
  const appliedDateError=useMemo(()=>validateRange(appliedFilters.dateFrom,appliedFilters.dateTo),[appliedFilters.dateFrom,appliedFilters.dateTo]);

  /** Fuentes de la bandeja (sin Incumplimientos ni VISINT, que se paginan en el servidor) con los filtros aplicados. */
  const localRows=useMemo(()=>{
    if(appliedDateError) return [];
    return scoped.filter(row=>{
      if(SERVER_CATEGORIES.has(row.category)) return false;
      if(!inTab(appliedFilters.category,row.category)) return false;
      if(appliedFilters.type&&row.type!==appliedFilters.type) return false;
      const q=appliedFilters.query.trim().toLowerCase();
      if(q && !`${row.code} ${row.title} ${row.client} ${row.point} ${row.post} ${row.responsible} ${row.summary} ${row.type} ${row.subtype} ${row.cumplimiento}`.toLowerCase().includes(q)) return false;
      if(appliedFilters.city && row.city!==appliedFilters.city) return false;
      if(appliedFilters.company!=='ALL' && row.company!==appliedFilters.company) return false;
      if(appliedFilters.client && row.client!==appliedFilters.client) return false;
      if(appliedFilters.point && row.point!==appliedFilters.point) return false;
      if(appliedFilters.post && row.post!==appliedFilters.post) return false;
      if(appliedFilters.status!=='ALL' && row.status!==appliedFilters.status) return false;
      if(appliedFilters.responsible && row.responsible!==appliedFilters.responsible) return false;
      if(!inDateRange(row,appliedFilters)) return false;
      return true;
    }).sort(byMostRecent);
  },[scoped,appliedFilters,appliedDateError,winKey]);
  /**
   * Incumplimientos y VISINT se piden paginados al servidor con los mismos filtros, así el total es real (sin los topes del
   * listado). En su pestaña se pide solo la página visible; en "Todos" se piden sus primeras (página+1)×tamaño filas,
   * ordenadas por la misma fecha que la tabla, y se mezclan con las demás fuentes para cortar la página exacta.
   */
  const [serverRows,setServerRows]=useState<{nc:ServerSlice<NonCompliance>;exe:ServerSlice<ConsoleExecution>;vis:ServerSlice<VisintException>;nov:ServerSlice<NoveltyItem>;alm:ServerSlice<PanicAlarm>;sanc:ServerSlice<SanctionRow>}>(EMPTY_SERVER);
  /** Filtros de la Consola para la página de sanciones: Responsable es el agente sancionado; el estado se traduce a los de la sanción. */
  const sanctionParams=(filters:Filters,window:{offset:number;limit:number})=>{
    const statuses=filters.status==='ALL'?[]:(Object.keys(SANCTION_ITEM_STATUS) as SanctionRow['status'][]).filter(k=>SANCTION_ITEM_STATUS[k]===filters.status);
    if(filters.status!=='ALL'&&!statuses.length)return null;
    return {dateFrom:filters.dateFrom,dateTo:filters.dateTo,query:filters.query.trim(),company:filters.company==='ALL'?'':filters.company,client:filters.client,
      point:filters.point,post:filters.post,agent:filters.responsible,city:filters.city,statuses:statuses.join(','),origins:'SUPERVISION,SYSTEM',...window};
  };
  const [serverRevision,setServerRevision]=useState(0);
  /**
   * Ventana ya descargada de las fuentes del servidor para la búsqueda actual. Pasar de página (o volver atrás) con la misma
   * búsqueda reutiliza lo descargado si ya cubre las filas que pide la página, en lugar de volver a pedirlo todo; con filtros de
   * tipo/subtipo/cumplimiento la ventana es fija (hasta SERVER_MAX_LIMIT) y se descarga una sola vez por búsqueda.
   */
  const windowCache=useRef<{key:string;limit:number;rows:{nc:ServerSlice<NonCompliance>;exe:ServerSlice<ConsoleExecution>;vis:ServerSlice<VisintException>;nov:ServerSlice<NoveltyItem>;alm:ServerSlice<PanicAlarm>;sanc:ServerSlice<SanctionRow>}}|null>(null);
  /** Sube solo con acciones del usuario (decidir VISINT, guardar incidente, buscar): refresca las tarjetas de estado actual. */
  const [actionRevision,setActionRevision]=useState(0);
  const [serverError,setServerError]=useState('');
  const serverParams=(filters:Filters)=>({...cardRange(filters),query:filters.query.trim(),company:filters.company,client:filters.client,
    city:filters.city,point:filters.point,post:filters.post,responsible:filters.responsible,status:filters.type==='Consigna'||NOVELTY_STATE_TYPES.has(filters.type)?'ALL':filters.status,...consignaStateParams(filters)});
  const noveltyParams=(filters:Filters,extra:Record<string,string|number>)=>{const type=noveltyApiType(filters.type);return {...serverParams(filters),...extra,...(type?{type}:{})}};
  /**
   * Filtros de la búsqueda que las tarjetas de estado actual (Coberturas, Reasignaciones, VISINT) sí pueden aplicar: texto y
   * ubicación. Su detalle se pide igual, así el número de la tarjeta y las filas que abre son el mismo conjunto.
   */
  const panicParams=(filters:Filters)=>({...serverParams(filters),sourceType:''});
  useEffect(()=>{
    if(appliedDateError){setServerRows(EMPTY_SERVER);return}
    if(!windowReady(appliedFilters))return;
    const category=appliedFilters.category;
    const want=(c:ItemCategory)=>wantSource(category,appliedFilters.type,c,stateFilterOn(appliedFilters));
    const window=sourceWindow(appliedFilters,page,pageSize);
    const params={...serverParams(appliedFilters),...window};
    // Página exacta (solo Alarmas, sin taxonomía): depende de la página y no se guarda. En los demás casos la ventana siempre empieza en 0.
    const exactPage=category==='ALARMAS'&&!(appliedFilters.cumplimiento||appliedFilters.subtype||appliedFilters.trayType||stateFilterOn(appliedFilters));
    const cacheKey=exactPage?'':JSON.stringify([user,appliedFilters,serverRevision,winKey]);
    const cached=windowCache.current;
    if(cacheKey&&cached&&cached.key===cacheKey){
      const complete=(['nc','exe','vis','nov','alm','sanc'] as const).every(k=>cached.rows[k].items.length>=cached.rows[k].total);
      if(cached.limit>=window.limit||complete){setServerRows(cached.rows);return}
    }
    let current=true;
    const none=Promise.resolve({items:[],total:0});
    void Promise.allSettled([want('CONSIGNAS')?api.nonCompliancePage({...params,...TRAY_NC}):none,wantExecutions(appliedFilters)?api.consoleExecutionsPage(params):none,want('VISINT')?api.visintPage(params):none,
      want('NOVEDADES')?api.noveltiesPage(noveltyParams(appliedFilters,window)):none,want('ALARMAS')?api.panicPage({...panicParams(appliedFilters),...window}):none,
      want('SANCIONES')&&sanctionParams(appliedFilters,window)?api.sanctionsPage(sanctionParams(appliedFilters,window)!):none])
      .then(([nc,exe,vis,nov,alm,sanc])=>{
        if(!current)return;
        const failures=[nc.status==='rejected'&&rangeSourceMessage('Incumplimientos',nc.reason),exe.status==='rejected'&&rangeSourceMessage('Consignas',exe.reason),vis.status==='rejected'&&rangeSourceMessage('Excepciones VISINT',vis.reason),
          nov.status==='rejected'&&rangeSourceMessage('Novedades',nov.reason),alm.status==='rejected'&&rangeSourceMessage('Alarmas',alm.reason),sanc.status==='rejected'&&rangeSourceMessage('Sanciones',sanc.reason)].filter(Boolean);
        const value=<T,>(r:PromiseSettledResult<unknown>)=>r.status==='fulfilled'?r.value as ServerSlice<T>:EMPTY_SLICE;
        const rows={nc:value<NonCompliance>(nc),exe:value<ConsoleExecution>(exe),vis:value<VisintException>(vis),nov:value<NoveltyItem>(nov),alm:value<PanicAlarm>(alm),sanc:value<SanctionRow>(sanc)};
        // Con una fuente caída no se guarda: la siguiente página vuelve a intentarlo.
        windowCache.current=cacheKey&&!failures.length?{key:cacheKey,limit:window.limit,rows}:null;
        setServerRows(rows);
        setServerError(failures.join(' '));
      });
    return()=>{current=false};
  },[user,appliedFilters,appliedDateError,page,pageSize,serverRevision,winKey]);
  /**
   * Totales de las tarjetas en el período buscado. Todas respetan los filtros aplicados (texto, ubicación, responsable y estado):
   * la tarjeta es la intersección de su condición con esos filtros, y queda en cero si no hay casos que cumplan ambos.
   * Alarmas activas es un estado actual: cuenta Nueva, Reconocida y Escalada de cualquier fecha, sin acotar al período (una alarma
   * abierta sigue activa al cambiar de turno).
   */
  const [serverCards,setServerCards]=useState<{nc:number;visNew:number;novPending:number;novUnlinked:number;novCritical:number;ncOpen:number;almNew:number;almActive:number}|null>(null);
  useEffect(()=>{
    if(appliedDateError){setServerCards(null);return}
    if(!windowReady(appliedFilters))return;
    let current=true;const range={...cardRange(appliedFilters),limit:0};
    // Incumplimientos y Novedades reciben los filtros de la tabla; VISINT y Alarmas solo los que su fuente conoce (texto y ubicación).
    // Solo Incumplimientos sigue el período; el resto son casos abiertos que cuentan sin importar su fecha (ALL_PENDING_VISINT).
    const ncParams={...range,...serverParams(appliedFilters)};
    void Promise.all([api.nonCompliancePage(ncParams),api.visintPage({...ALL_PENDING_VISINT,...cardFilters(appliedFilters),limit:0,status:'PENDING'}),api.noveltiesPage(noveltyParams(appliedFilters,{...ALL_PENDING_NOVELTIES,limit:0,status:'PENDING'})),
      api.panicPage({...cardFilters(appliedFilters),limit:0,status:'PENDING'}),api.panicPage({...cardFilters(appliedFilters),technicalStatus:'NEW,ACKNOWLEDGED,ESCALATED',limit:0}),
      api.noveltiesPage(noveltyParams(appliedFilters,{...ALL_PENDING_NOVELTIES,limit:0,status:'PENDING',unlinked:'true'})),api.noveltiesPage(noveltyParams(appliedFilters,{...ALL_PENDING_NOVELTIES,limit:0,risk:'open'})),
      api.nonCompliancePage({...ncParams,...ATTENTION_NC})])
      .then(([nc,vis,nov,almNew,almActive,novUnlinked,novCritical,ncOpen])=>{if(current)setServerCards({nc:nc.total,visNew:vis.total,novPending:nov.total,
        almNew:almNew.total,almActive:almActive.total,novUnlinked:novUnlinked.total,novCritical:novCritical.total,ncOpen:ncOpen.total})}).catch(()=>{if(current)setServerCards(null)});
    return()=>{current=false};
  },[user,appliedFilters,appliedDateError,serverRevision,winKey]);
  /**
   * Coberturas pendientes, subtotales VISINT y alertas preventivas de relevo (T−10): estados actuales, se piden al servidor con
   * los filtros aplicados (texto y ubicación) y se refrescan cada minuto. Las alertas preventivas son un aviso del turno en curso,
   * no un caso filtrable: no dependen de la búsqueda.
   */
  const [consoleCards,setConsoleCards]=useState<{coverage:number;reassign:number;preventive:number;visint:{automatic:number;human:number;escalated:number}}|null>(null);
  const [cardView,setCardView]=useState<ConsoleCardView|null>(null);
  const [card,setCard]=useState<{id:ConsoleCard;tab:string}|null>(null);
  /** Casos de la tarjeta elegida (pestaña activa), en la misma tabla de la bandeja. */
  const [cardRows,setCardRows]=useState<{items:ConsoleItem[];total:number|null;error:string}>({items:[],total:null,error:''});
  const [cardPage,setCardPage]=useState(0);
  useEffect(()=>{
    let current=true;
    const params=cardFilters(appliedFilters);
    const load=()=>void Promise.all([api.coveragesPage({...params,offset:0,limit:0}),api.preventiveReliefsTotal(),api.visintPendingSummary(params),api.reassignmentsPage({...params,offset:0,limit:0})])
      .then(([cov,prev,vis,rea])=>{if(current)setConsoleCards({coverage:cov.total,reassign:rea.total,preventive:prev.total,visint:vis})}).catch(()=>{if(current)setConsoleCards(null)});
    load();
    const timer=window.setInterval(()=>{if(document.visibilityState==='visible')load()},CONSOLE_SOURCE_REFRESH_MS);
    return()=>{current=false;window.clearInterval(timer)};
  },[user,actionRevision,appliedFilters.query,appliedFilters.company,appliedFilters.client,appliedFilters.city,appliedFilters.point,appliedFilters.post]);
  /**
   * Tarjetas con tipo o estado elegido: cada una cuenta sus casos con la misma condición que la tabla (cardRowMatches), porque
   * el servidor no conoce el tipo de la bandeja ni los estados de todas las fuentes. Incumplimientos y VISINT ya llegan filtrados
   * por estado; sin tipo elegido basta su total. Las novedades pendientes solo entran si el estado elegido es Pendiente.
   */
  const [narrowCards,setNarrowCards]=useState<{nc:number;ncOpen:number;visHuman:number;novPending:number;novUnlinked:number;novCritical:number;almNew:number;almActive:number}|null>(null);
  useEffect(()=>{
    setNarrowCards(null);
    const f=appliedFilters;
    if(appliedDateError||!windowReady(f)||!cardsNarrowed(f))return;
    let current=true;
    const count=async<T,>(source:ItemCategory,fetch:(p:Record<string,string|number>)=>Promise<{items:T[];total:number}>,params:Record<string,string|number>,
      map:(x:T)=>ConsoleItem,statesDone:boolean)=>{
      if(!categoryHas(f,source))return 0;
      if(statesDone&&!taxonomyOn(f))return (await fetch({...params,limit:0})).total;
      return (await fetchAllPages<T>(fetch,params)).map(map).filter(row=>cardRowMatches(row,f,!statesDone)).length;
    };
    const consignaStates=consignaStateParams(f);
    const pending=(extra:Record<string,string>)=>pendingNoveltyMatches(f)
      ?count('NOVEDADES',api.noveltiesPage,noveltyParams(f,{...ALL_PENDING_NOVELTIES,status:'PENDING',...extra}),x=>noveltyToConsoleItem(x as NoveltyItem),true):Promise.resolve(0);
    const load=()=>void Promise.all([
      count('CONSIGNAS',api.nonCompliancePage,serverParams(f),x=>nonComplianceToConsoleItem(x as NonCompliance),true),
      count('CONSIGNAS',api.nonCompliancePage,{...serverParams(f),...ATTENTION_NC},x=>nonComplianceToConsoleItem(x as NonCompliance),true),
      count('VISINT',api.visintPage,{...ALL_PENDING_VISINT,...cardFilters(f),status:'PENDING',...consignaStates},x=>visintToConsoleItem(x as VisintException),true),
      pending({}),pending({unlinked:'true'}),
      count('NOVEDADES',api.noveltiesPage,noveltyParams(f,{...ALL_PENDING_NOVELTIES,risk:'open'}),x=>noveltyToConsoleItem(x as NoveltyItem),false),
      count('ALARMAS',api.panicPage,{...cardFilters(f),status:'PENDING'},x=>panicToConsoleItem(x as PanicAlarm),false),
      count('ALARMAS',api.panicPage,{...cardFilters(f),technicalStatus:'NEW,ACKNOWLEDGED,ESCALATED'},x=>panicToConsoleItem(x as PanicAlarm),false),
    ]).then(([nc,ncOpen,visHuman,novPending,novUnlinked,novCritical,almNew,almActive])=>{
      if(current)setNarrowCards({nc,ncOpen,visHuman,novPending,novUnlinked,novCritical,almNew,almActive})}).catch(()=>{if(current)setNarrowCards(null)});
    load();
    const timer=window.setInterval(()=>{if(document.visibilityState==='visible')load()},CONSOLE_SOURCE_REFRESH_MS);
    return()=>{current=false;window.clearInterval(timer)};
  },[user,appliedFilters,appliedDateError,serverRevision,actionRevision,winKey]);
  /** Fila de Novedades del servidor: incidente o reporte de SGI Operador, con el mismo formato que los listados. */
  const noveltyToConsoleItem=(item:NoveltyItem):ConsoleItem=>item.source==='INCIDENT'
    ?incidentToConsoleItem(item.data as IncidentRecord)
    :operatorReportToConsoleItem(item.data as OperatorReport,locationsByPoint.get((item.data as OperatorReport).pointId));
  // Lo que cambia en pantalla (incidente guardado, alarma reconocida, reporte nuevo) vuelve a pedir la página.
  const changeSignature=useMemo(()=>[String(incidentsVersion),operatorReports.map(x=>`${x.reportId}:${x.status}`).join(),
    panicAlarms.map(x=>`${x.id}:${x.status}`).join()].join('|'),[incidentsVersion,operatorReports,panicAlarms]);
  // La primera carga de incidentes, reportes y alarmas no relanza las páginas: solo los cambios posteriores.
  const signatureBaseline=useRef<string|null>(null);
  useEffect(()=>{
    if(!(incidentsReady&&reportsReady&&panicReady))return;
    if(signatureBaseline.current===null){signatureBaseline.current=changeSignature;return}
    if(signatureBaseline.current===changeSignature)return;
    signatureBaseline.current=changeSignature;
    setServerRevision(x=>x+1);
  },[changeSignature,incidentsReady,reportsReady,panicReady]);
  // Los incumplimientos (relevo vencido) se calculan al consultar: sin este refresco no aparecen hasta pulsar
  // Buscar. Cada minuto se pide solo esa fuente y su tarjeta; las demás no se vuelven a cargar.
  useEffect(()=>{
    if(appliedDateError||!windowReady(appliedFilters))return;
    const category=appliedFilters.category;let current=true;
    const timer=window.setInterval(()=>{
      if(document.visibilityState!=='visible')return;
      // Misma ventana y filtros que la carga inicial: con un filtro que la pantalla aplica después (tipo, estado…) se piden todas
      // las filas, si no la tabla se achicaría al refrescar. La tarjeta también conserva los filtros aplicados.
      if(wantSource(category,appliedFilters.type,'CONSIGNAS',stateFilterOn(appliedFilters))){
        // Con VISINT a la vez: un relevo tardío pasa a su fila de VISINT en cuanto le observan una foto.
        const params={...serverParams(appliedFilters),...sourceWindow(appliedFilters,page,pageSize)};
        void Promise.all([api.nonCompliancePage({...params,...TRAY_NC}),wantSource(category,appliedFilters.type,'VISINT',stateFilterOn(appliedFilters))?api.visintPage(params):null])
          .then(([nc,vis])=>{if(current){windowCache.current=null;setServerRows(rows=>({...rows,nc:nc as ServerSlice<NonCompliance>,...(vis?{vis:vis as ServerSlice<VisintException>}:{})}))}}).catch(()=>{});
      }
      void api.nonCompliancePage({...serverParams(appliedFilters),limit:0})
        .then(nc=>{if(current)setServerCards(cards=>cards&&{...cards,nc:nc.total})}).catch(()=>{});
    },CONSOLE_SOURCE_REFRESH_MS);
    return()=>{current=false;window.clearInterval(timer)};
  },[user,appliedFilters,appliedDateError,page,pageSize,winKey]);
  // Incidente de cada incumplimiento y excepción VISINT: viene dentro de su fila de la página (el servidor lo agrega). Antes se
  // pedía aparte con los ids en la dirección y el firewall de apps.cajamarca.ec bloqueaba esas direcciones largas al exportar.
  // Guardar un incidente vuelve a pedir las páginas (serverRevision), así que el mapa se actualiza solo.
  useEffect(()=>{setNcLinks(new Map(serverRows.nc.items.flatMap(x=>x.incident?[[x.id,x.incident] as [string,NcLink]]:[])))},[serverRows.nc.items]);
  const finalizedVisint=useMemo(()=>new Set([...visintLinks].filter(([,x])=>x.status==='FINALIZED').map(([id])=>id)),[visintLinks]);
  useEffect(()=>{setVisintLinks(new Map(serverRows.vis.items.flatMap(x=>x.incident?[[x.reviewId,visintIncidentOf(x.incident)] as [string,VisintSanctionIncident]]:[])))},[serverRows.vis.items]);
  const serverItems=useMemo(()=>{
    const keep=(rows:ConsoleItem[])=>rows.filter(x=>inDateRange(x,appliedFilters));
    return {
      nc:keep(serverRows.nc.items.map(x=>nonComplianceToConsoleItem(x,ncLinks.get(x.id)))),
      exe:keep(serverRows.exe.items.map(executionToConsoleItem)),
      vis:keep(serverRows.vis.items.map(x=>visintToConsoleItem(x,visintLinks.get(x.reviewId)))),
      nov:keep(serverRows.nov.items.map(noveltyToConsoleItem)),
      alm:keep(serverRows.alm.items.map(panicToConsoleItem)),
      sanc:keep(serverRows.sanc.items.map(sanctionToConsoleItem)),
    };
  },[serverRows,finalizedVisint,visintLinks,locationsByPoint,appliedFilters,ncLinks]);
  /**
   * Opciones de los filtros: todos los Puntos del alcance (catálogo de ubicaciones) más lo que muestran las filas. Así no
   * dependen de las listas recortadas que se cargan para el detalle y cubren todo lo que el servidor puede devolver.
   */
  const optionRows=useMemo(()=>[...scoped,...serverItems.nc,...serverItems.exe,...serverItems.vis,...serverItems.nov,...serverItems.alm,...serverItems.sanc,
    ...locationOptions.map(l=>({company:l.company,client:l.client,city:l.city,point:l.point,post:l.post,responsible:''})),
    ...filterCatalog.map(c=>({company:c.company??'',client:c.client??'',city:c.city??'',point:c.point??'',post:c.post??'',responsible:''}))],[scoped,serverItems,locationOptions,filterCatalog]);
  const typeOptions=useMemo(()=>[{value:'',label:'Todos'},...typesFor(filters.category).map(x=>({value:x,label:x}))],[filters.category]);
  const trayTypeOptions=useMemo(()=>[{value:'',label:'Todos'},...typesForCategory(filters.type).map(x=>({value:x,label:x}))],[filters.type]);
  const cumplimientoOptions=useMemo(()=>[{value:'',label:'Todos'},...cumplimientoFor(filters.type,filters.trayType).map(x=>({value:x,label:x}))],[filters.type,filters.trayType]);
  const cities=useMemo(()=>unique(optionRows.map(x=>x.city).filter(Boolean)),[optionRows]);
  const companies=useMemo(()=>unique(optionRows.map(x=>x.company).filter(Boolean)),[optionRows]);
  /** Lugares dentro de la Compañía y la Ciudad elegidas: Cliente y Punto solo ofrecen los que existen ahí. */
  const placeRows=useMemo(()=>optionRows.filter(x=>(filters.company==='ALL'||x.company===filters.company)&&(!filters.city||x.city===filters.city)),[optionRows,filters.company,filters.city]);
  const clients=useMemo(()=>unique(placeRows.map(x=>x.client).filter(Boolean)),[placeRows]);
  const points=useMemo(()=>filters.client ? unique(placeRows.filter(x=>x.client===filters.client).map(x=>x.point).filter(Boolean)) : [],[placeRows,filters.client]);
  const posts=useMemo(()=>filters.point ? unique(optionRows.filter(x=>x.point===filters.point).map(x=>x.post).filter(Boolean)) : [],[optionRows,filters.point]);
  const responsibles=useMemo(()=>filters.company!=='ALL' ? unique(optionRows.filter(x=>x.company===filters.company).map(x=>x.responsible).filter(Boolean)) : [],[optionRows,filters.company]);
  const table=useMemo(()=>{
    const category=appliedFilters.category;
    const narrowed=!!(appliedFilters.trayType||appliedFilters.subtype||appliedFilters.cumplimiento)||stateFilterOn(appliedFilters);
    const byTaxonomy=(rows:ConsoleItem[])=>rows.filter(row=>(!appliedFilters.trayType||row.trayType===appliedFilters.trayType)&&(!appliedFilters.subtype||row.subtype===appliedFilters.subtype)&&(!appliedFilters.cumplimiento||row.cumplimiento===appliedFilters.cumplimiento)&&matchesStates(row,appliedFilters));
    if(category==='ALARMAS'){
      const items=byTaxonomy(serverItems.alm);
      return narrowed
        ?{items:items.slice(page*pageSize,(page+1)*pageSize),total:items.length,current:page}
        :{items:serverItems.alm,total:serverRows.alm.total,current:page};
    }
    const sources=([['CONSIGNAS','nc'],['CONSIGNAS','exe'],['VISINT','vis'],['NOVEDADES','nov'],['ALARMAS','alm'],['SANCIONES','sanc']] as const)
      .filter(([c,key])=>key==='exe'?wantExecutions(appliedFilters):wantSource(category,appliedFilters.type,c,stateFilterOn(appliedFilters)));
    const merged=byTaxonomy([...localRows,...sources.flatMap(([,key])=>serverItems[key])].sort(byOpenFirst));
    return narrowed
      ?{items:merged.slice(page*pageSize,(page+1)*pageSize),total:merged.length,current:page}
      :{items:merged.slice(page*pageSize,(page+1)*pageSize),total:localRows.length+sources.reduce((sum,[,key])=>sum+serverRows[key].total,0),current:page};
  },[appliedFilters.category,appliedFilters.type,appliedFilters.trayType,appliedFilters.subtype,appliedFilters.cumplimiento,appliedFilters.management,appliedFilters.visintState,appliedFilters.monitoringState,localRows,serverItems,serverRows,page,pageSize]);
  // Página fuera del rango (por ejemplo, tras filtrar): vuelve a la última que existe.
  useEffect(()=>{const last=Math.max(0,Math.ceil(table.total/pageSize)-1);if(page>last)setPage(last)},[table.total,page,pageSize]);

  /** Puesto del detalle como «código · nombre»; si no se encuentra el código (o el caso no tiene Puesto) queda el nombre. */
  const postWithCode=(item:ConsoleItem)=>{
    if(!item.post||item.post==='Sin dato')return item.post;
    if(item.postCode)return `${item.postCode} · ${item.post}`;
    const sameCase=(l:LocationOption)=>l.post===item.post&&l.point===item.point&&l.client===item.client;
    const location=findLocation(item.postId,undefined)??locationOptions.find(sameCase)??allLocationOptions.find(sameCase);
    return location?.postCode?`${location.postCode} · ${item.post}`:item.post;
  };
  const inspected=detailId?scoped.find(x=>x.id===detailId)??[...serverItems.nc,...serverItems.exe,...serverItems.vis,...serverItems.nov,...serverItems.alm,...serverItems.sanc,...cardRows.items]
    .find(x=>x.id===detailId&&!x.noDetail)
    // Llegó otra observación del mismo relevo con el caso abierto: la fila toma su código, pero es el mismo caso.
    ??[...serverItems.vis,...serverItems.nc,...cardRows.items].find(x=>!!x.visint?.relief?.some(o=>`visint:${o.reviewId}`===detailId)||isLateCase(x,detailId))
    // El relevo es una fila por turno: si pasó a otro agente mientras estaba abierto, sigue siendo el mismo caso.
    ??serverItems.nc.find(x=>!!x.nonCompliance&&x.nonCompliance.kind==='RELEVO'&&detailId.startsWith(`noncompliance:RELEVO:${x.nonCompliance.assignmentId}`))??null:null;
  // Todos los casos se abren en un panel lateral (§5.13); las sanciones usan el panel de detalle de Sanciones.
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
  // Si el incidente apunta a un Puesto fuera de los operables (p. ej. con turnos pero aún por configurar), se ofrece igual para no perder la Ubicación precargada.
  const editorInitial=editingIncident??incidentDraft;
  const editorLocations=useMemo(()=>{
    const postId=editorInitial?.postId||editorInitial?.coordinationPostId;
    if(!postId||locationOptions.some(l=>l.postId===postId))return locationOptions;
    const extra=allLocationOptions.find(l=>l.postId===postId)??recordCoordinationLocation(editorInitial);
    return extra?[...locationOptions,extra].sort(compareLocations):locationOptions;
  },[editorInitial?.postId,editorInitial?.coordinationPostId,locationOptions,allLocationOptions]);
  /** Incidente notificado desde cada excepción de VISINT (el más reciente). */
  const visintIncidents=visintLinks;
  /** Incidente de la excepción: el de la bandeja o, en una fila de tarjeta, el que trae la propia fila. */
  const caseIncident=(x:VisintException)=>visintIncidents.get(x.reviewId)??(x.incident?visintIncidentOf(x.incident):undefined);
  /**
   * Valores de las tarjetas (null mientras el servidor responde). Cada parte es la intersección de su condición con los filtros
   * aplicados: cuenta 0 si la Categoría elegida no tiene esa fuente y, con tipo o estado elegido, sale de narrowCards.
   * Críticas: alarma de pánico sin resolver (Nueva, Reconocida o Escalada: reconocer no resuelve el riesgo) y novedad crítica con el
   * riesgo abierto (mismo criterio que Novedades · Críticas). Atención requerida solo suma la alarma Nueva: la reconocida ya tiene
   * quien la atiende. Atención cuenta una sola vez el incidente ligado a un incumplimiento o a una excepción VISINT (ya incluido en su
   * tarjeta) y deja fuera el VISINT que solo espera procesamiento automático.
   */
  const metrics=useMemo(()=>{
    const f=appliedFilters,narrowed=cardsNarrowed(f),n=narrowCards,sc=serverCards;
    type Part='nc'|'ncOpen'|'visHuman'|'novPending'|'novUnlinked'|'novCritical'|'almNew'|'almActive';
    const part=(source:ItemCategory,server:number|undefined,key:Part):number|null=>!categoryHas(f,source)?0:narrowed?(n?n[key]:null):server??null;
    const sum=(...values:(number|null)[]):number|null=>values.some(v=>v==null)?null:values.reduce<number>((total,v)=>total+(v??0),0);
    const ncOpen=part('CONSIGNAS',sc?.ncOpen,'ncOpen'),visNew=part('VISINT',sc?.visNew,'visHuman'),novUnlinked=part('NOVEDADES',sc?.novUnlinked,'novUnlinked');
    const almNew=part('ALARMAS',sc?.almNew,'almNew'),almActive=part('ALARMAS',sc?.almActive,'almActive');
    // Coberturas y reasignaciones son relevos de Consigna sin estados de la pizarra: fuera de Consigna · Relevo o con un estado elegido cuentan 0.
    const relief=categoryHas(f,'CONSIGNAS')&&(!f.trayType||f.trayType==='Relevo')&&!f.subtype&&(!f.cumplimiento||f.cumplimiento==='Tardío')&&!stateFilterOn(f);
    return {
      attention:sum(ncOpen,visNew,novUnlinked,almNew),
      consignas:part('CONSIGNAS',sc?.nc,'nc'),
      novedades:part('NOVEDADES',sc?.novPending,'novPending'),
      alarmas:almActive,
      critical:sum(part('NOVEDADES',sc?.novCritical,'novCritical'),almActive),
      visintHuman:!categoryHas(f,'VISINT')?0:narrowed?(n?n.visHuman:null):consoleCards?consoleCards.visint.human:null,
      // Desglose de VISINT (automático, vencidos): solo sin tipo ni estado elegido, porque no se puede acotar por ellos.
      visintBreakdown:consoleCards&&!narrowed?(categoryHas(f,'VISINT')?consoleCards.visint:{automatic:0,human:0,escalated:0}):null,
      coverage:consoleCards?(relief?consoleCards.coverage:0):null,
      reassign:consoleCards?(relief?consoleCards.reassign:0):null,
    };
  },[serverCards,consoleCards,narrowCards,appliedFilters]);

  /** Detalle de las tarjetas: cada pestaña es exactamente uno de los conjuntos que suma la tarjeta (mismos filtros que su total). */
  const cardDetail=useMemo(()=>{
    if(!card||!windowReady(appliedFilters))return null;
    const range=cardRange(appliedFilters);
    const remote=<T,>(fetch:(p:Record<string,string|number>)=>Promise<{items:T[];total:number}>,params:Record<string,string|number>,map:(x:T)=>ConsoleItem)=>
      async(offset:number,limit:number):Promise<{items:ConsoleItem[];total:number}>=>{const r=await fetch({...params,offset,limit});return {items:r.items.map(map),total:r.total}};
    // Cada parte usa la misma condición que su total (metrics): 0 si la Categoría elegida no tiene la fuente y, con tipo o estado
    // elegido, solo las filas que cumplen cardRowMatches (como narrowCards). Así contador, detalle y exportación son el mismo conjunto.
    const f=appliedFilters,narrowed=cardsNarrowed(f);
    const none=async()=>({items:[] as ConsoleItem[],total:0});
    const part=<T,>(source:ItemCategory,fetch:(p:Record<string,string|number>)=>Promise<{items:T[];total:number}>,params:Record<string,string|number>,
      map:(x:T)=>ConsoleItem,statesDone:boolean)=>{
      if(!categoryHas(f,source))return none;
      if(!narrowed||(statesDone&&!taxonomyOn(f)))return remote(fetch,params,map);
      let rows:Promise<ConsoleItem[]>|null=null;
      return async(offset:number,limit:number)=>{
        rows??=fetchAllPages<T>(fetch,params).then(xs=>xs.map(map).filter(row=>cardRowMatches(row,f,!statesDone)));
        const all=await rows;return {items:all.slice(offset,offset+limit),total:all.length};
      };
    };
    const consignaStates=narrowed?consignaStateParams(f):{};
    const pendingNov=(extra:Record<string,string>)=>narrowed&&!pendingNoveltyMatches(f)?none
      :part('NOVEDADES',api.noveltiesPage,noveltyParams(f,{...ALL_PENDING_NOVELTIES,status:'PENDING',...extra}),(x:any)=>noveltyToConsoleItem(x as NoveltyItem),true);
    const nc=part('CONSIGNAS',api.nonCompliancePage,{...range,...serverParams(f)},(x:any)=>nonComplianceToConsoleItem(x as NonCompliance),true);
    const ncOpen=part('CONSIGNAS',api.nonCompliancePage,{...range,...serverParams(f),...ATTENTION_NC},(x:any)=>nonComplianceToConsoleItem(x as NonCompliance),true);
    const vis=part('VISINT',api.visintPage,{...ALL_PENDING_VISINT,...cardFilters(f),status:'PENDING',...consignaStates},(x:any)=>visintToConsoleItem(x as VisintException),true);
    const nov=pendingNov({});
    const novUnlinked=pendingNov({unlinked:'true'});
    const novCritical=part('NOVEDADES',api.noveltiesPage,noveltyParams(f,{...ALL_PENDING_NOVELTIES,risk:'open'}),(x:any)=>noveltyToConsoleItem(x as NoveltyItem),false);
    const almNew=part('ALARMAS',api.panicPage,{...cardFilters(f),status:'PENDING'},(x:any)=>panicToConsoleItem(x as PanicAlarm),false);
    // Sin período: una alarma abierta sigue activa al cambiar de turno, igual que su total.
    const almActive=part('ALARMAS',api.panicPage,{...cardFilters(f),technicalStatus:'NEW,ACKNOWLEDGED,ESCALATED'},(x:any)=>panicToConsoleItem(x as PanicAlarm),false);
    // Coberturas y reasignaciones son estados actuales de los relevos de Consigna: fuera de Consigna · Relevo o con un estado elegido, 0 (como su total).
    const relief=categoryHas(f,'CONSIGNAS')&&(!f.trayType||f.trayType==='Relevo')&&!f.subtype&&(!f.cumplimiento||f.cumplimiento==='Tardío')&&!stateFilterOn(f);
    const coverage=(fetch:typeof api.coveragesPage,origin:string,extra:Record<string,string>={})=>relief?remote(fetch,{...cardFilters(f),...extra},(x:any)=>coverageToConsoleItem(x as CoverageRow,origin)):none;
    // Revisión humana: todas las excepciones con decisión pendiente, sin fecha de inicio, igual que el contador (/pending/summary).
    const visHuman=part('VISINT',api.visintPage,{to:DEFAULT_TO,...cardFilters(f),status:'PENDING',...consignaStates},(x:any)=>visintToConsoleItem(x as VisintException,visintLinks.get((x as VisintException).reviewId)),true);
    const merged=(parts:Array<(offset:number,limit:number)=>Promise<{items:ConsoleItem[];total:number}>>)=>(offset:number,limit:number)=>
      Promise.all(parts.map(load=>load(0,offset+limit))).then(pages=>({
        items:pages.flatMap(page=>page.items).sort(byMostRecent).slice(offset,offset+limit),
        total:pages.reduce((sum,page)=>sum+page.total,0),
      }));
    switch(card.id){
      // Reemplazos de turnos en curso y los ya gestionados para turnos futuros, por separado (la suma es el total de la tarjeta).
      case 'REASSIGN':return {title:'Reasignaciones activas',tabs:[{value:'REASSIGN',label:'Todas',load:coverage(api.reassignmentsPage,'Reasignaciones activas')},
        {value:'REASSIGN_CURRENT',label:'Turno en curso',load:coverage(api.reassignmentsPage,'Reasignaciones activas',{when:'current'})},
        {value:'REASSIGN_FUTURE',label:'Turno futuro',load:coverage(api.reassignmentsPage,'Reasignaciones activas',{when:'future'})}]};
      case 'COVERAGE':return {title:'Coberturas pendientes',tabs:[{value:'COVERAGE',label:'Coberturas pendientes',load:coverage(api.coveragesPage,'Coberturas pendientes')}]};
      case 'VIS':return {title:'Pendientes VISINT',tabs:[{value:'VIS_HUMAN',label:'Pendientes VISINT',load:visHuman}]};
      case 'NC':return {title:'Casos de incumplimiento',tabs:[{value:'nc',label:'Casos de incumplimiento',load:nc}]};
      case 'NOV':return {title:'Novedades pendientes',tabs:[{value:'nov',label:'Novedades',load:nov}]};
      case 'ALM':return {title:'Alarmas activas',tabs:[{value:'alm',label:'Alarmas activas',load:almActive}]};
      case 'CRITICAL':return {title:'Críticas',tabs:[{value:'all',label:'Críticas',load:merged([novCritical,almActive])}]};
      default:return {title:'Atención requerida',tabs:[{value:'all',label:'Atención requerida',load:merged([ncOpen,vis,novUnlinked,almNew])}]};
    }
  },[card?.id,scoped,appliedFilters,metrics,consoleCards,visintLinks,winKey]);
  const cardTotal:number|null=!card?null:({ATTENTION:metrics.attention,REASSIGN:metrics.reassign,COVERAGE:metrics.coverage,NC:metrics.consignas,
    NOV:metrics.novedades,VIS:metrics.visintHuman,ALM:metrics.alarmas,CRITICAL:metrics.critical} as Record<ConsoleCard,number|null>)[card.id]??null;
  /**
   * Reversión de VISINT en el período (tarjeta Pendientes VISINT): de las excepciones que VISINT rechazó y Comando ya decidió,
   * cuántas aprobó Comando (resolución Aprobado). Denominador: solo las decididas; las pendientes se informan aparte. No es la
   * precisión general de VISINT: solo mira lo que VISINT rechazó.
   */
  const [visintReversal,setVisintReversal]=useState<{approved:number;rejected:number;pending:number}|null>(null);
  useEffect(()=>{
    setVisintReversal(null);
    if(card?.id!=='VIS'||!windowReady(appliedFilters)||appliedDateError)return;
    let current=true;
    const base={...cardRange(appliedFilters),...cardFilters(appliedFilters),offset:0,limit:0};
    const total=(monitoring:string)=>api.visintPage({...base,monitoring}).then(r=>r.total);
    void Promise.all([total('Aprobado'),total('Rechazado'),total('Pendiente')])
      .then(([approved,rejected,pending])=>{if(current)setVisintReversal({approved,rejected,pending})}).catch(()=>{});
    return()=>{current=false};
  },[card?.id,appliedFilters,appliedDateError,winKey,actionRevision]);
  function openCard(id:ConsoleCard){setCard(current=>current?.id===id?null:{id,tab:CARD_FIRST_TAB[id]})}
  const cardTab=card&&cardDetail?cardDetail.tabs.find(x=>x.value===card.tab)??cardDetail.tabs[0]:null;
  useEffect(()=>{setCardPage(0)},[card?.id,card?.tab]);
  useEffect(()=>{
    if(!cardTab){setCardRows({items:[],total:null,error:''});return}
    let current=true;setCardRows({items:[],total:null,error:''});
    cardTab.load(cardPage*pageSize,pageSize).then(r=>{if(current)setCardRows({items:r.items,total:r.total,error:''})})
      .catch(e=>{if(current)setCardRows({items:[],total:0,error:describeError(e,{fallback:'No fue posible cargar los casos de la tarjeta.'})})});
    return()=>{current=false};
    // eslint-disable-next-line react-hooks/exhaustive-deps
  },[card?.id,cardTab?.value,!!cardTab,cardPage,pageSize,serverRevision,appliedFilters.dateFrom,appliedFilters.dateTo,winKey]);

  function set<K extends keyof Filters>(key:K,value:Filters[K]){ setFilters(prev=>({...prev,[key]:value})); }
  /** Al elegir categoría se reinician tipo, subtipo y cumplimiento. */
  function setType(value:string){ setFilters(prev=>({...prev,type:value,trayType:'',subtype:'',cumplimiento:'',status:'ALL',management:'',visintState:'',monitoringState:''})); }
  /** El subtipo y el cumplimiento dependen del tipo. */
  function setTrayType(value:string){ setFilters(prev=>({...prev,trayType:value,subtype:'',cumplimiento:'',management:managementOptions(value).includes(prev.management)?prev.management:'',
    status:prev.status==='ALL'||noveltyStatuses(prev.type,value).includes(prev.status as ItemStatus)?prev.status:'ALL'})); }
  /** Estado de ejecución: sin evidencia no hay Cumplimiento VISINT que filtrar. La resolución sí (la sanción automática del No efectuado). */
  function setManagement(value:string){ setFilters(prev=>({...prev,management:value,...(value&&!EVIDENCE_STATES.includes(value)?{visintState:''}:{})})); }
  /** Pestañas de la bandeja: la categoría se aplica al instante, sin esperar a Buscar; los demás filtros quedan como estaban aplicados. */
  function pickCategory(category:Filters['category']){
    // Un Estado que no existe en la nueva pestaña vuelve a Todos para no dejar el listado vacío.
    const keep=(status:Filters['status'])=>status==='ALL'||statusesFor().includes(status as ItemStatus)?status:'ALL';
    const keepType=(f:Filters)=>{
      const type=!f.type||typesFor(category).includes(f.type)?f.type:'';
      const trayType=typesForCategory(type).includes(f.trayType)?f.trayType:'';
      const subtype=subtypesFor(type,trayType).includes(f.subtype)?f.subtype:'';
      const cumplimiento=cumplimientoFor(type,trayType).includes(f.cumplimiento as Cumplimiento)?f.cumplimiento:'';
      return {type,trayType,subtype,cumplimiento};
    };
    setCard(null);setFilters(prev=>({...prev,category,status:keep(prev.status),...keepType(prev)}));setAppliedFilters(prev=>({...prev,category,status:keep(prev.status),...keepType(prev)}));setPage(0);
  }
  function setClient(value:string){ setFilters(prev=>({...prev,client:value,point:'',post:''})); }
  function setPoint(value:string){ setFilters(prev=>({...prev,point:value,post:''})); }
  /** Al cambiar Compañía o Ciudad se sueltan el Cliente, Punto y Puesto que ya no existen ahí. */
  function narrowPlace(prev:Filters,company:string,city:string):Partial<Filters>{
    const inside=(x:{company:string,city:string})=>(company==='ALL'||x.company===company)&&(!city||x.city===city);
    if(!prev.client||optionRows.some(x=>inside(x)&&x.client===prev.client&&(!prev.point||x.point===prev.point)))return {};
    return optionRows.some(x=>inside(x)&&x.client===prev.client)?{point:'',post:''}:{client:'',point:'',post:''};
  }
  function setCompany(value:string){ setFilters(prev=>({...prev,company:value,responsible:'',...narrowPlace(prev,value,prev.city)})); }
  function setCity(value:string){ setFilters(prev=>({...prev,city:value,...narrowPlace(prev,prev.company,value)})); }
  function clear(){ setCard(null);setDateReset(value=>value+1);setFilters(EMPTY_FILTERS);setAppliedFilters(EMPTY_FILTERS);setPage(0);panicSince.current=`${DEFAULT_TO}T00:00:00Z`; }
  /** Período rápido: se aplica al instante (resumen, listado y alarmas) sin esperar a Buscar. */
  function applyPeriod(period:Exclude<Period,'CUSTOM'>){
    const dates=periodDates(period);
    setFilters(prev=>({...prev,...dates}));setAppliedFilters(prev=>({...prev,...dates}));
    setDateReset(value=>value+1);setPage(0);setRangeSourceError('');
    panicSince.current=`${dates.dateFrom}T00:00:00Z`;
    void api.panicAlarms(`${dates.dateFrom}T00:00:00Z`).then(alarms=>{if(getUser()===user){setPanicAlarms(prev=>samePanics(prev,alarms as PanicAlarm[])?prev:alarms as PanicAlarm[]);setPanicError('')}}).catch(()=>{});
  }
  /** Abre el caso previo de una reincidencia: filtra la bandeja solo por su código (en Todos, sea del tipo que sea) y amplía el período hasta su fecha. */
  function openRelatedCase(code:string,at:string|null){
    const day=at?guayaquilDate(new Date(at)):'';
    const next:Filters={...EMPTY_FILTERS,category:'ALL',query:code,dateFrom:day&&day<filters.dateFrom?day:filters.dateFrom,dateTo:day&&day>filters.dateTo?day:filters.dateTo};
    setDetailId('');setCard(null);setFilters(next);setAppliedFilters(next);setPage(0);
  }
  async function search(){
    if(dateError||searching)return;
    const unchanged=JSON.stringify(filters)===JSON.stringify(appliedFilters);
    setCard(null);setAppliedFilters({...filters});setPage(0);setSearching(true);setRangeSourceError('');
    panicSince.current=`${filters.dateFrom}T00:00:00Z`;
    // Las páginas de cada fuente las pide el servidor con los filtros aplicados: aquí solo se refrescan reportes y alarmas.
    // Con los mismos filtros no cambia nada que dispare la consulta, así que se vuelve a pedir explícitamente.
    setActionRevision(x=>x+1);if(unchanged)setServerRevision(x=>x+1);
    try{
      const alarms=await api.panicAlarms(`${filters.dateFrom}T00:00:00Z`);
      if(getUser()===user){setIncidentsError('');setPanicAlarms(prev=>samePanics(prev,alarms as PanicAlarm[])?prev:alarms as PanicAlarm[]);setPanicError('')}
    }catch{if(getUser()===user)setIncidentsError('No se pudieron actualizar los casos guardados.')}
    finally{setSearching(false)}
  }
  async function exportCsv(){
    /** Un relevo con varias observaciones lleva las de todas, separadas por «; ». */
    const visintCsv=(r:ConsoleItem,text:(o:Pick<VisintException,'validationType'|'reasonCode'>)=>string)=>r.visint?[...new Set((reliefGroup(r.visint)??[r.visint]).map(text).filter(Boolean))].join('; ')||NA:NA;
    const header=['Categoría','Tipo','Subtipo','Cumplimiento VISINT / Monitoreo','Tipo VISINT','Motivo VISINT','Código','Título','Momento','Cliente','Compañía','Ciudad','Punto','Puesto','Responsable','Estado de ejecución','Estado de resolución','Responsable de gestión','Cargo de gestión','Fecha y hora de gestión','Prioridad','Fecha del hecho','Última actualización'];
    /** Columnas de VISINT de un caso que no pasa por VISINT (o sin ese dato). */
    const NA='N/A';
    const csvRow=(r:ConsoleItem)=>[r.type||(r.sanction?'Sanción':''),r.trayType||'',r.subtype||'',(()=>{const st=hasCaseStates(r)?caseStates(r):null;return st?[st.visint&&`VISINT ${st.visint.label}`,st.monitoring&&`Monitoreo ${st.monitoring.label}`].filter(Boolean).join(' · ')||NA:NA})(),
      // Tipo y motivo de la revisión de VISINT (lugar, rostro o credencial), como en «Resultado de VISINT» del detalle.
      visintCsv(r,o=>visintValidationLabel(o.validationType)),visintCsv(r,o=>visintReasonLabel(o.reasonCode,o.validationType)),r.code,r.title,r.momentDetail||'',r.client,r.company,r.city,r.point,r.post,r.responsible,(()=>{const st=hasCaseStates(r)?caseStates(r):null;return st?shownState(st).label:statusLabel(r.status)})(),resolutionOf(r)?.label??NA,r.managed?.by??'',r.managed?reportRoleLabel(r.managed.role)||NA:'',r.managed?.at?formatDateTime(r.managed.at,{keepTimeTogether:false}):'',priorityLabel(r.priority),formatDateTime(eventAt(r),{keepTimeTogether:false}),formatDateTime(r.updatedAt,{keepTimeTogether:false})];
    if(card&&cardTab){
      try{
        await exportCsvInBatches<ConsoleItem>({filename:`consola_${card.id.toLowerCase()}.csv`,header,fetchPage:cardTab.load,idOf:r=>r.id,toRows:r=>[csvRow(r)]});
      }catch(error){setServerError(exportErrorMessage(CARD_LABELS[card.id],error))}
      return;
    }
    const category=appliedFilters.category,params=serverParams(appliedFilters);
    // El mensaje nombra la fuente que falló (antes decía siempre «Novedades»).
    let rows=localRows,failed='Incumplimientos';
    try{
      // Incidente y sanción vinculados de TODAS las filas exportadas (no solo de la página visible), igual que los muestra la bandeja.
      if(wantSource(category,appliedFilters.type,'CONSIGNAS',stateFilterOn(appliedFilters))){
        const ncs=await fetchAllPages<NonCompliance>(api.nonCompliancePage,{...params,...TRAY_NC});
        rows=[...rows,...ncs.map(x=>nonComplianceToConsoleItem(x))];
      }
      failed='Consignas';
      if(wantExecutions(appliedFilters))rows=[...rows,...(await fetchAllPages<ConsoleExecution>(api.consoleExecutionsPage,params)).map(executionToConsoleItem)];
      failed='Excepciones VISINT';
      if(wantSource(category,appliedFilters.type,'VISINT',stateFilterOn(appliedFilters))){
        const vis=await fetchAllPages<VisintException>(api.visintPage,params);
        rows=[...rows,...vis.map(x=>visintToConsoleItem(x,x.incident?visintIncidentOf(x.incident):undefined))];
      }
      failed='Novedades';
      if(wantSource(category,appliedFilters.type,'NOVEDADES',stateFilterOn(appliedFilters)))rows=[...rows,...(await fetchAllPages<NoveltyItem>(api.noveltiesPage,noveltyParams(appliedFilters,{}))).map(noveltyToConsoleItem)];
      failed='Alarmas';
      if(wantSource(category,appliedFilters.type,'ALARMAS',stateFilterOn(appliedFilters)))rows=[...rows,...(await fetchAllPages<PanicAlarm>(api.panicPage,panicParams(appliedFilters))).map(panicToConsoleItem)];
      failed='Sanciones';
      const sanctions=wantSource(category,appliedFilters.type,'SANCIONES',stateFilterOn(appliedFilters))?sanctionParams(appliedFilters,{offset:0,limit:SERVER_MAX_LIMIT}):null;
      if(sanctions)rows=[...rows,...(await fetchAllPages<SanctionRow>(api.sanctionsPage,sanctions)).map(sanctionToConsoleItem)];
    }catch(error){setServerError(exportErrorMessage(failed,error));return}
    rows=[...rows].filter(row=>(!appliedFilters.trayType||row.trayType===appliedFilters.trayType)&&(!appliedFilters.subtype||row.subtype===appliedFilters.subtype)&&(!appliedFilters.cumplimiento||row.cumplimiento===appliedFilters.cumplimiento)&&matchesStates(row,appliedFilters)).sort(byOpenFirst);
    downloadCsv('consola_operativa.csv',[header,...rows.map(csvRow)]);
  }

  useEffect(()=>{setVisintComment('');setVisintError('');setVisintChecks({})},[detailId]);
  /** Ronda de patrulla: guarda la decisión de cada hito; la ronda no cumple si alguno no cumple. */
  async function decideRound(item:VisintException){
    const pending=(item.patrol?.checkpoints??[]).filter(c=>!c.monitorDecision);
    const missing=pending.filter(c=>!visintChecks[c.reviewId]).length;
    const showError=(message:string)=>{setVisintError(message);window.setTimeout(()=>document.querySelector('#csl-case-detail .nov-modal-error')?.scrollIntoView({block:'center',behavior:'smooth'}),80)};
    if(missing){showError(`Marque si cumple o no cumple ${missing===1?'el hito que falta':`los ${missing} hitos que faltan`}.`);return}
    const fails=pending.some(c=>visintChecks[c.reviewId]==='CONFIRMED');
    if(!visintComment.trim()){revealVisintComment(true);showError(fails?'Describa la acción correctiva para los hitos que no cumplen.':'Indique por qué los hitos sí cumplen para cerrar la alerta.');return}
    setVisintBusy(true);setVisintError('');
    try{
      const updated=await api.decideVisintException(item.reviewId,fails?'CONFIRMED':'DISMISSED',visintComment.trim(),pending.map(c=>({reviewId:c.reviewId,decision:visintChecks[c.reviewId]}))) as VisintException;
      setVisintExceptions(prev=>prev.map(x=>x.reviewId===item.reviewId?updated:x));setVisintComment('');setVisintChecks({});setServerRevision(x=>x+1);setActionRevision(x=>x+1);
    }catch(error){
      setVisintError(describeError(error,{fallback:'No fue posible registrar la revisión de la ronda.'}));
    }finally{setVisintBusy(false)}
  }
  /** Muestra el error de la revisión (queda fuera de vista si el panel está arriba) y, si falta el comentario, lo enfoca. */
  function revealVisintComment(focus:boolean){
    window.setTimeout(()=>{
      const panel=document.querySelector('#csl-case-detail');
      panel?.querySelector('.nov-modal-error')?.scrollIntoView({block:'center',behavior:'smooth'});
      if(focus)panel?.querySelector<HTMLTextAreaElement>('.vis-review-comment textarea')?.focus({preventScroll:true});
    },80);
  }
  async function decideVisint(item:VisintException,decision:'CONFIRMED'|'DISMISSED'){
    if(!visintComment.trim()){
      // Los botones están al pie del panel: se lleva al monitorista al comentario que falta.
      setVisintError(decision==='CONFIRMED'?'Describa la acción correctiva para confirmar que no cumple.':'Indique por qué la ejecución sí cumple para cerrar la alerta.');
      revealVisintComment(true);return}
    setVisintBusy(true);setVisintError('');
    try{
      const updated=await api.decideVisintException(item.reviewId,decision,visintComment.trim(),undefined,item.relief?.map(o=>o.reviewId)) as VisintException;
      setVisintExceptions(prev=>prev.map(x=>x.reviewId===updated.reviewId?updated:x));setVisintComment('');setServerRevision(x=>x+1);setActionRevision(x=>x+1);
    }catch(error){
      setVisintError(describeError(error,{fallback:'No fue posible registrar la revisión.'}));revealVisintComment(false);
    }finally{setVisintBusy(false)}
  }
  /** Ubicación del caso: primero entre los Puestos operables y, si no está, en el catálogo completo (Puesto con turnos aún sin configurar). */
  function findLocation(postId?:string,pointId?:string):LocationOption|undefined{
    const lists=[locationOptions,allLocationOptions];
    for(const list of lists){const found=postId?list.find(l=>l.postId===postId):undefined;if(found)return found;}
    for(const list of lists){const found=pointId?list.find(l=>l.pointId===pointId):undefined;if(found)return found;}
    return undefined;
  }
  function openNewIncident(){setDetailId('');setEditingIncidentId('');setIncidentDraft(null);setIncidentEditorOpen(true);}
  /** Generar sanción desde una excepción de VISINT confirmada: incidente con Ubicación, agente y "¿Genera sanción?" = Sí. */
  function openSanctionFromVisint(row:VisintException){
    // Relevo donde solo una foto no cumple: el incidente habla de esa, no de la que representa a la fila.
    const failing=(row.relief?.length??0)>1?row.relief!.filter(o=>o.monitorDecision==='CONFIRMED'):[];
    const x:VisintException=failing.length===1?{...row,validationType:failing[0].validationType,taskName:failing[0].name,reasonCode:failing[0].reasonCode,
      matchScore:failing[0].matchScore,matchThreshold:failing[0].matchThreshold}:row;
    const location=findLocation(x.postId,x.pointId);
    // Relevo que además se registró tarde: un solo incidente por los dos motivos, que también deja gestionada la tardanza.
    const withLate=(draft:IncidentRecord):IncidentRecord=>!x.late||x.late.incident?draft:{...draft,
      title:`Relevo registrado tarde · ${draft.title}`,
      description:`${x.late.detail} ${draft.description}`,
      sanctionDescription:`${x.late.detail} ${draft.sanctionDescription??''}`.trim().slice(0,500),
      nonComplianceId:x.late.caseId};
    if(x.patrol){
      const failed=confirmedCheckpoints(x.patrol);
      const list=failed.map(c=>`${c.name} (${c.matchScore==null?'coincidencia insuficiente':`${Math.round(c.matchScore*100)} %`})`).join(', ');
      setIncidentDraft(withLate({
        title:`VISINT · ${x.patrol.name}: ${failed.length} ${failed.length===1?'hito no cumple':'hitos no cumplen'}`,
        category:'SERVICE',subcategory:'Cumplimiento Operativo',incidentType:VISINT_INCIDENT_TYPE[x.module]??'Falta de cumplimiento de consignas',severity:'MINOR',
        clientId:location?.clientId??'',client:location?.client??x.clientName??'',
        pointId:x.pointId,point:location?.point??x.pointName??'',postId:x.postId,post:location?.post??x.postName??'',
        companyId:location?.companyId??x.companyId,company:location?.company??x.companyName??'',companyCode:location?.companyCode??x.companyCode??'',city:location?.city??x.city??'',
        collaboratorIds:[x.employeeId],collaboratorNames:[x.employeeName??'Agente'],
        description:`En la patrulla ${x.patrol.name}, VISINT rechazó y el monitorista confirmó que no cumplen: ${list}. Revisión del monitorista: ${x.monitorComment??''}`,
        resolution:VISINT_RESOLUTION,
        sanction:true,
        sanctionDescription:`Se sanciona al agente una vez por la patrulla ${x.patrol.name}: ${failed.length===1?'el hito':'los hitos'} ${failed.map(c=>c.name).join(', ')} no cumplen el estándar verificado por VISINT y confirmado por el monitorista.`,
        visintReviewId:x.reviewId,
      } as IncidentRecord));
      setEditingIncidentId('');setDetailId('');setIncidentEditorOpen(true);
      return;
    }
    const group=reliefGroup(x)?.filter(o=>o.monitorDecision==='CONFIRMED');
    if(group&&group.length>1){
      // Un solo incidente por relevo, con todas sus observaciones.
      const list=group.map(o=>`${o.name}: ${observationText(o)}`).join('; ');
      setIncidentDraft(withLate({
        title:`VISINT · ${reliefGroupTitle(group)}`,
        category:'SERVICE',subcategory:'Cumplimiento Operativo',incidentType:VISINT_INCIDENT_TYPE[x.module]??'Falta de cumplimiento de consignas',severity:'MINOR',
        clientId:location?.clientId??'',client:location?.client??x.clientName??'',
        pointId:x.pointId,point:location?.point??x.pointName??'',postId:x.postId,post:location?.post??x.postName??'',
        companyId:location?.companyId??x.companyId,company:location?.company??x.companyName??'',companyCode:location?.companyCode??x.companyCode??'',city:location?.city??x.city??'',
        collaboratorIds:[x.employeeId],collaboratorNames:[x.employeeName??'Agente'],
        description:`VISINT observó ${group.length} fotos del mismo relevo. ${list}. Revisión del monitorista: ${x.monitorComment??''}`,
        resolution:VISINT_RESOLUTION,
        sanction:true,
        sanctionDescription:`Se sanciona al agente una vez por el relevo: ${group.map(o=>o.name).join(', ')} no cumplen el estándar verificado por VISINT y confirmado por el monitorista.${x.monitorComment?` Acción correctiva: ${x.monitorComment}`:''}`.slice(0,500),
        visintReviewId:x.reviewId,
      } as IncidentRecord));
      setEditingIncidentId('');setDetailId('');setIncidentEditorOpen(true);
      return;
    }
    const task=x.taskName||x.groupName||'Ejecución';
    const score=x.matchScore==null?'coincidencia insuficiente':`${Math.round(x.matchScore*100)} % de coincidencia`;
    setIncidentDraft(withLate({
      title:x.validationType==='UNIFORM'?'VISINT · El agente no cumple el porte':`VISINT · ${task} no cumple el umbral`,
      category:'SERVICE',subcategory:'Cumplimiento Operativo',incidentType:VISINT_INCIDENT_TYPE[x.module]??'Falta de cumplimiento de consignas',severity:'MINOR',
      clientId:location?.clientId??'',client:location?.client??x.clientName??'',
      pointId:x.pointId,point:location?.point??x.pointName??'',postId:x.postId,post:location?.post??x.postName??'',
      companyId:location?.companyId??x.companyId,company:location?.company??x.companyName??'',companyCode:location?.companyCode??x.companyCode??'',city:location?.city??x.city??'',
      collaboratorIds:[x.employeeId],collaboratorNames:[x.employeeName??'Agente'],
      description:`VISINT evaluó la foto de ${moduleLabel(x.module).toLowerCase()} (${task}) con ${score}; el umbral exigido es ${Math.round(x.matchThreshold*100)} %. Revisión del monitorista: ${x.monitorComment??''}`,
      resolution:VISINT_RESOLUTION,
      sanction:true,
      sanctionDescription:`Se sanciona al agente por incumplir el estándar de ${moduleLabel(x.module).toLowerCase()} (${task}). VISINT verificó la foto registrada con ${score} frente al ${Math.round(x.matchThreshold*100)} % exigido y el monitorista confirmó el incumplimiento.${x.monitorComment?` Acción correctiva: ${x.monitorComment}`:''}`.slice(0,500),
      visintReviewId:x.reviewId,
    } as IncidentRecord));
    setEditingIncidentId('');setDetailId('');setIncidentEditorOpen(true);
  }
  /** Notificar Incidente desde un incumplimiento: Ubicación, agente, tipo del catálogo (Servicio) y sanción precargados. */
  function openIncidentFromNonCompliance(x:NonCompliance){
    const meta=NON_COMPLIANCE[x.kind];
    const location=findLocation(x.postId,x.pointId);
    const window=x.expectedTo?`${formatDateTime(x.expectedFrom)} – ${formatDateTime(x.expectedTo)}`:formatDateTime(x.expectedFrom);
    // La sanción queda en "Sí" con la criticidad y el fundamento sugeridos. Con sanción automática se ve en "Sí" solo como referencia
    // (bloqueada): el incidente no crea una segunda sanción.
    const suggestion=x.sanctionId?undefined:{severity:meta.sanctionSeverity,description:nonComplianceSanctionText(x,window).slice(0,500)};
    setIncidentDraft({
      title:`${x.title||meta.title} · ${x.postName??x.pointName??''}`.trim(),
      category:'SERVICE',subcategory:meta.subcategory,incidentType:x.kind==='PATRULLA_INCOMPLETA'&&x.title!=='Patrulla omitida'?'Patrulla incompleta':meta.incidentType,severity:meta.severity,
      clientId:location?.clientId??'',client:location?.client??x.clientName??'',
      pointId:x.pointId,point:location?.point??x.pointName??'',postId:x.postId,post:location?.post??x.postName??'',
      companyId:location?.companyId??x.companyId,company:location?.company??x.companyName??'',companyCode:location?.companyCode??x.companyCode??'',city:location?.city??x.city??'',
      collaboratorIds:x.employeeId?[x.employeeId]:[],collaboratorNames:x.employeeId?[x.employeeName??'Agente']:[],
      description:`${x.detail} Turno: ${window}`,
      resolution:x.title==='Patrulla omitida'?'Se consultó al agente el motivo por el que no registró ningún hito de la patrulla programada.':NON_COMPLIANCE_RESOLUTION[x.kind],
      sanction:!!suggestion,sanctionSeverity:suggestion?.severity??'',sanctionDescription:suggestion?.description??'',sanctionSuggestion:suggestion,nonComplianceId:x.id,automaticSanction:x.sanctionId?{status:x.sanctionStatus||'PENDING_APPROVAL'}:undefined,
    } as IncidentRecord);
    setEditingIncidentId('');setDetailId('');setIncidentEditorOpen(true);
  }
  function openRow(row:ConsoleItem,trigger:HTMLButtonElement|null){
    detailTrigger.current=trigger;
    trigger?.focus({preventScroll:true});
    setSelectedId(row.id);
    setDetailId(row.id);setEditingIncidentId('');setIncidentEditorOpen(false);
  }
  /** Columnas de la bandeja; también las usa el detalle de las tarjetas, que es la misma bandeja filtrada. */
  const caseColumns:DataTableColumn<ConsoleItem>[]=[
    {id: "category", header: "Categoría", className: "csl-category-column", cell: row => <div className="csl-category-stack"><CategoryBadge row={row}/>{row.subtype&&<small className="csl-subtype-note">{row.subtype}</small>}</div>},
    {id: "type", header: "Tipo", className: "csl-type-column", cell: row => row.trayType?<span className={`tray-tone tray-tone--${typeTone(row.type,row.trayType)}`}>{row.trayType}</span>:''},
    {id: "code", header: "Código", className: "csl-code-cell", cell: row => row.code},
    {id: "title", header: "Título", className: "csl-title-column", cell: row => <><strong>{row.title}</strong><small>{trayTitleNote(row)}</small></>},
    {id: "location", header: "Cliente / Punto / Puesto", className: "csl-location-column", cell: row => (
      <div className="csl-location">
        <strong><span className="sr-only">Cliente: </span>{row.client}</strong>
        <small><span className="sr-only">Punto: </span>{row.point}</small>
        <small><span className="sr-only">Puesto: </span>{missingText(postWithCode(row),'Sin Puesto')}</small>
      </div>
    )},
    {id: "owner", header: "Responsable", className: "csl-responsible-column", cell: row => row.responsible},
    {id: "status", header: "Estado de ejecución", className: "csl-status-column", cell: row => <CaseStateCell row={row}/>},
    {id: "resolution", header: "Estado de resolución", className: "csl-resolution-column", cell: row => <ResolutionCell row={row}/>},
    {id: "priority", header: "Prioridad", className: "csl-priority-column", cell: row => <span className={`csl-priority ${priorityClass(row.priority)}`}>{priorityLabel(row.priority)}</span>},
    {id: "date", header: "Fecha del hecho", className: "csl-date-column", sortDirection: 'descending', cell: row => formatDateTime(eventAt(row))},
    {id: "view", header: "Detalle", className: "csl-action-cell", cell: row => row.noDetail?<span className="cj-missing" title="Sin detalle en la Consola">Sin detalle</span>:<button type="button" className="csl-view-action"
      aria-label={`Ver caso ${row.code}`} aria-haspopup="dialog"
      aria-expanded={detailId===row.id}
      aria-controls={sharedDetailOpen&&detailId===row.id?(row.sanction?'sanction-detail':'csl-case-detail'):undefined}
      onClick={event=>openRow(row,event.currentTarget)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>}
  ];
  async function updatePanic(action:'acknowledge'|'resolve',id:string){
    if(panicSaving)return;
    setPanicSaving(true);setPanicError('');
    try{
      const saved=action==='acknowledge'?await api.acknowledgePanic(id):await api.resolvePanic(id,panicNote.trim());
      setPanicAlarms(previous=>previous.map(alarm=>alarm.id===id?saved as PanicAlarm:alarm));
      if(action==='resolve')setPanicNote('');
      // El historial de la alarma lo arma el servidor: se vuelve a pedir con el reconocimiento o el cierre.
      setActionRevision(x=>x+1);
    }catch{setPanicError('No se pudo actualizar la alarma de Pánico. Inténtelo nuevamente.')}
    finally{setPanicSaving(false)}
  }
  async function saveIncident(record:IncidentRecord,keepEditing=false):Promise<IncidentRecord>{
    const normalized=await (record.id?api.updateIncident(record.id,record):api.createIncident(record)) as IncidentRecord;
    setIncidents(prev=>prev.some(x=>x.id===normalized.id)?prev.map(x=>x.id===normalized.id?normalized:x):[normalized,...prev]);
    setIncidentsVersion(x=>x+1);
    // Un incidente notificado desde VISINT pasa la excepción a Confirmada: el estado lo calcula el servidor.
    if(normalized.visintReviewId){setServerRevision(x=>x+1);setActionRevision(x=>x+1)}
    setIncidentDraft(null);
    setIncidentsError('');
    // Gestionado desde un caso de la bandeja (VISINT o incumplimiento): al finalizar se vuelve a ese caso, con los
    // mismos filtros, y no al incidente nuevo, que el monitorista no abrió.
    const reviewId=normalized.visintReviewId??record.visintReviewId;
    const nonComplianceId=normalized.nonComplianceId??record.nonComplianceId;
    const originId=reviewId?`visint:${reviewId}`:nonComplianceId?`noncompliance:${nonComplianceId}`:'';
    const rowId=originId||`incident:${normalized.id}`;
    setSelectedId(rowId);
    if(!originId){
      const savedDate=dateOnly(normalized.updatedAt);
      const start=new Date(`${savedDate}T12:00:00Z`); start.setUTCDate(start.getUTCDate()-30);
      setFilters({...EMPTY_FILTERS,dateFrom:start.toISOString().slice(0,10),dateTo:savedDate});
    }
    if(keepEditing||normalized.status==='DRAFT'){
      setEditingIncidentId(normalized.id);
      return normalized;
    }
    setDetailId(rowId);
    setIncidentEditorOpen(false);
    setEditingIncidentId('');
    // El formulario es largo y la bandeja (ya filtrada) es más corta: sin esto la página queda desplazada y solo se ve el panel sobre un fondo vacío.
    window.scrollTo({top:0,left:0});
    return normalized;
  }
  /** El código real lo asigna el servidor al registrar. */
  const nextIncidentCode='Se asigna al registrar';

  // §3.4: la sub-vista del incidente se ve en las migas («Inicio › Consola › Notificación de Incidente»); «Consola» regresa a la bandeja.
  const closeIncidentEditor=()=>{setIncidentEditorOpen(false);setEditingIncidentId('');setIncidentDraft(null);setDetailId('')};
  useBreadcrumbTrail(incidentEditorOpen?[{label:'Consola',page:'Consola',onSelect:closeIncidentEditor},{label:editingIncident?.code||'Notificación de Incidente'}]:[]);

  if(obsintOpen) return <ObsintConsole onBack={()=>setObsintOpen(false)}/>;

  if(incidentEditorOpen&&editingIncidentId&&!editingIncident) return <div className="csl-page csl-incident-page nov-page cj-pilot csl-pilot">
    {incidentsError
      ?<div className="csl-incident-error"><AlertTriangle size={16}/>{incidentsError}<button type="button" onClick={()=>setIncidentsRefresh(value=>value+1)}>Reintentar</button></div>
      :<p role="status">Cargando incidente…</p>}
  </div>;

  if(incidentEditorOpen) return <div className="csl-page csl-incident-page nov-page cj-pilot csl-pilot">
    {incidentsError&&<div className="csl-incident-error"><AlertTriangle size={16}/>{incidentsError}<button type="button" onClick={()=>setIncidentsRefresh(value=>value+1)}>Reintentar</button></div>}
    {panicError&&<div className="csl-incident-error" role="alert"><AlertTriangle size={16}/>{panicError}</div>}
    <div className="ser-config-hero">
      <div><div className="ser-title-row"><h1 id="cj-page-title" ref={incidentHeading} tabIndex={-1}>Notificar Incidente</h1><span>Registro operativo</span></div><small>Operaciones · Consola</small></div>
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
      initial={editorInitial}
      nextCode={nextIncidentCode}
      locations={editorLocations}
      locationsLoading={locationsLoading}
      locationsError={locationsError}
      coordinationError={coordinationError}
      onRetryLocations={()=>setLocationsRefresh(value=>value+1)}
      onCancel={()=>{setIncidentEditorOpen(false);setEditingIncidentId('');setIncidentDraft(null);setDetailId('')}}
      onSave={saveIncident}
    />
  </div>;

  const inspectedNonCompliance=inspected?.nonCompliance;
  const nonComplianceIncident=inspectedNonCompliance?.incident;
  const patrolExecutionId=inspected?casePatrolExecution(inspected):undefined;
  const decideCheckpoints=(ids:string[],d:CheckpointDecision)=>{setVisintChecks(prev=>({...prev,...Object.fromEntries(ids.map(id=>[id,d]))}));setVisintError('')};
  const casePhotos=inspected&&(inspected.visint?.patrol
    ?<RecordCard><PatrolRoundReview round={inspected.visint.patrol} editable={canDecideVisint(user)} decisions={visintChecks} onDecide={decideCheckpoints}
      renderEvidence={id=><PhotoEvidenceGallery eventId={id} withReferences embedded/>}/></RecordCard>
    :inspected.visint&&reliefPhotos(inspected.visint)
    ?<RecordCard><ReliefObservations items={reliefPhotos(inspected.visint)!} late={inspected.visint.late} renderEvidence={id=><PhotoEvidenceGallery eventId={id} withReferences/>}/></RecordCard>
    :inspected.evidenceDocs
    ?inspected.evidenceDocs.map(doc=><PhotoEvidenceGallery key={doc.executionId} title={doc.name} eventId={doc.executionId} withReferences/>)
    :!inspected.id.startsWith('panic:')&&<PhotoEvidenceGallery eventId={inspected.evidenceEventId} declaredCount={inspected.photoCount} incident={inspected.id.startsWith('incident:')} withReferences={!inspected.id.startsWith('incident:')}/>);
  const detailContent=inspected&&<RecordView className="cj-record-cards">
          <ExecutionSummaryCard label="Datos del caso" type={trayCategoryLabel(inspected)} typeIcon={hasCategoryIcon(inspected.type)?<CategoryIcon category={inspected.type}/>:categoryIcon(inspected.category)}
            title={<>{inspected.title}{trayTitleNote(inspected)&&<small className="cj-record-card-note">{trayTitleNote(inspected)}</small>}</>}
            status={(()=>{const st=hasCaseStates(inspected)?caseStates(inspected):null;return st?<StatusBadge label={shownState(st).label} tone={shownState(st).tone}/>:<StatusBadge status={inspected.status} catalog={ITEM_STATUS}/>})()}
            left={[
              {icon:Building2,label:'Cliente',value:inspected.client||'—'},
              {icon:MapPin,label:'Ciudad',value:inspected.city||'—'},
              {icon:MapPin,label:'Puesto',value:missingText(postWithCode(inspected),'Sin Puesto')},
              {icon:ShieldCheck,label:'Categoría',value:<CategoryBadge row={inspected}/>},
              {icon:CalendarDays,label:inspected.id.startsWith('panic:')?'Activada':'Creado',value:formatDateTime(inspected.createdAt)},
              ...caseExtras(inspected).filter((_,index)=>index%2===0),
            ]}
            right={[
              {icon:Building2,label:'Compañía',value:inspected.company||'—'},
              {icon:MapPin,label:'Punto',value:inspected.point||'—'},
              {icon:UserRound,label:inspected.id.startsWith('panic:')?'Agente':'Responsable',value:inspected.responsible||'—'},
              {icon:ShieldCheck,label:'Tipo',value:inspected.trayType?<span className={`tray-tone tray-tone--${typeTone(inspected.type,inspected.trayType)}`}><TypeIcon category={inspected.type} type={inspected.trayType}/>{inspected.trayType}</span>:'—'},
              // La alarma de pánico no lleva «Actualizado»: su Prioridad ocupa ese lugar.
              inspected.id.startsWith('panic:')?casePriority(inspected):{icon:Clock3,label:'Actualizado',value:formatDateTime(inspected.updatedAt)},
              ...caseExtras(inspected).filter((_,index)=>index%2===1),
            ]}
            wide={[!!observationReason(inspected)&&{icon:AlertTriangle,label:'Motivo de la observación',value:observationReason(inspected)},
              !!agentObservation(inspected)&&{icon:MessageSquareText,label:'Observación del agente',value:agentObservation(inspected)}]}/>
          {/* El Puesto va como en el detalle («código · nombre»): muchos puestos se llaman igual (p. ej. «Guardianía»). */}
          {recurrenceContext(inspected)&&<CaseRecurrence context={{...recurrenceContext(inspected)!,postName:postWithCode(inspected)}} onOpenCase={openRelatedCase}/>}
          {!inspected.id.startsWith('panic:')&&<RecordCard icon={FileText} title="Resumen operativo"><RecordText>{inspected.summary}</RecordText></RecordCard>}
          {inspected.visint&&!reliefPhotos(inspected.visint)&&<RecordCard><VisintResult item={inspected.visint}/></RecordCard>}
          {patrolExecutionId
            ?<PatrolCaseLog key={patrolExecutionId} patrolExecutionId={patrolExecutionId} round={inspected.visint?.patrol} editable={canDecideVisint(user)}
              decisions={visintChecks} onDecide={decideCheckpoints} fallback={casePhotos}/>
            :casePhotos}
          {!inspected.id.startsWith('panic:')&&<RecordCard icon={Lightbulb} title="Acción recomendada"><RecordText>{inspected.recommendedAction}</RecordText></RecordCard>}
          {inspected.type==='Consigna'&&<CaseTraceability part="message" cards onSent={()=>setActionRevision(x=>x+1)} caseId={inspected.id} trayType={inspected.trayType} user={user} revision={actionRevision}
            employeeId={inspected.visint?.employeeId??inspected.nonCompliance?.employeeId??inspected.execution?.employeeId}
            companyId={inspected.companyId??inspected.visint?.companyId??inspected.nonCompliance?.companyId}
            agentName={inspected.responsible} baseEvents={executionEvents(inspected)}/>}
          {inspected.id.startsWith('panic:')&&(()=>{const alarm=panicAlarms.find(item=>`panic:${item.id}`===inspected.id);return alarm?<section className="csl-panic-panel" aria-label={alarm.sourceType==='DURESS'?'Atención del Código de coacción':'Atención del Botón de Pánico'}>
            <div className="csl-panic-heading"><span className="csl-panic-icon"><ShieldAlert size={20}/></span><div><h4>{alarm.sourceType==='DURESS'?'Atención del Código de coacción':'Atención del Botón de Pánico'}</h4><p>{alarm.status==='NEW'?'Pendiente de reconocimiento':alarm.status==='ACKNOWLEDGED'?'En atención':'Atención finalizada'}</p></div></div>
            {alarm.sourceType==='DURESS'&&<p>{alarm.duressOutcome==='TIMEOUT'?'No se recibió respuesta al desafío dentro de 60 segundos.':'La respuesta al desafío fue incorrecta.'} Verifique discretamente la situación del agente.</p>}
            {panicError&&<p className="csl-panic-error" role="alert">{panicError}</p>}
            {alarm.status==='NEW'&&<div className="csl-panic-action"><p>Contacta al agente o al puesto para confirmar la situación. Reconoce la alarma para dejar constancia de que comenzó la atención.</p><button type="button" className="csl-panic-primary" disabled={panicSaving} onClick={()=>void updatePanic('acknowledge',alarm.id)}><CheckCircle2 size={16}/>{panicSaving?'Guardando…':'Reconocer y atender'}</button></div>}
            {alarm.acknowledgedAt&&<div className="csl-panic-event"><CheckCircle2 size={16}/><div><strong>Reconocida</strong><span>{alarm.acknowledgedBy} · {formatDateTime(alarm.acknowledgedAt)}</span></div></div>}
            {alarm.status==='ACKNOWLEDGED'&&<div className="csl-panic-action"><ReviewPhraseSelect kinds={[alarm.sourceType==='DURESS'?'DURESS':'PANIC']} comment={panicNote} onCommentChange={setPanicNote} field="¿Cómo se atendió la alarma?"/><Textarea id="csl-panic-note" label="¿Cómo se atendió la alarma?" required help="Describe la verificación realizada y el resultado antes de cerrarla." value={panicNote} onChange={event=>setPanicNote(event.target.value)} maxLength={1000} rows={5} placeholder={alarm.sourceType==='DURESS'?'Ej. Se verificó de forma discreta la consigna y se coordinó con el supervisor…':'Ej. Se contactó al agente, se verificó el puesto y se coordinó la respuesta…'}/><button type="button" className="csl-panic-primary" disabled={panicSaving||!panicNote.trim()} onClick={()=>void updatePanic('resolve',alarm.id)}><CheckCircle2 size={16}/>{panicSaving?'Guardando…':'Resolver alarma'}</button></div>}
            {alarm.resolvedAt&&<div className="csl-panic-event resolved"><CheckCircle2 size={16}/><div><strong>Resuelta por {alarm.resolvedBy}</strong><span>{formatDateTime(alarm.resolvedAt)}</span><p>{alarm.resolutionNote}</p></div></div>}
          </section>:null})()}
          {inspected.visint&&<RecordCard><VisintReview item={inspected.visint} editable={canDecideVisint(user)} comment={visintComment}
            decisions={visintChecks}
            onCommentChange={value=>{setVisintComment(value);setVisintError('')}} error={visintError}
            sanctionIncident={caseIncident(inspected.visint)??null}/></RecordCard>}
          {/* La trazabilidad cierra el detalle, con el mismo formato que «Historial / Trazabilidad» de Novedades. */}
          {inspected.type==='Consigna'&&<CaseTraceability part="trace" cards caseId={inspected.id} trayType={inspected.trayType} user={user} revision={actionRevision}
            baseEvents={executionEvents(inspected)}/>}
          {inspected.type!=='Consigna'&&<CaseTraceability part="trace" cards caseId={inspected.id} trayType={inspected.trayType} user={user} revision={actionRevision}
            history={inspected.id.startsWith('operator:')?'report':inspected.id.startsWith('panic:')?'case':'local'} reportId={inspected.id.startsWith('operator:')?inspected.id.slice('operator:'.length):undefined}
            baseEvents={rowEvents(inspected)}/>}
  </RecordView>;

  return <div className="csl-page nov-page cj-pilot csl-pilot">
    <div className="csl-topbar nov-topbar">
      <div><h1 id="cj-page-title" tabIndex={-1}>Consola</h1><p>Workspace operativo para Monitores: consignas, novedades, reasignaciones y alarmas electrónicas.</p></div>
      <div className="csl-topbar-actions">
        <div className="csl-scope nov-scope"><Monitor size={16}/>{scope.label}</div>
        {notificationLoading&&<div role="status" className="posts-notice">Abriendo notificación…</div>}
        {notificationError&&<div role="alert" className="csl-incident-error"><AlertTriangle size={16}/>{notificationError}</div>}
        {obsintEnabled&&<ObsintButton onClick={()=>setObsintOpen(true)}/>}
      </div>
    </div>
    {incidentsError&&<div className="csl-incident-error"><AlertTriangle size={16}/>{incidentsError}<button type="button" onClick={()=>setIncidentsRefresh(value=>value+1)}>Reintentar</button></div>}
    {rangeSourceError&&<div className="csl-incident-error" role="alert"><AlertTriangle size={16}/>{rangeSourceError}</div>}
    {serverError&&serverError!==rangeSourceError&&<div className="csl-incident-error" role="alert"><AlertTriangle size={16}/>{serverError}</div>}

    <PeriodBar value={periodOf(appliedFilters)} onChange={applyPeriod} note={periodOf(appliedFilters)==='OPERATIVE'
        ?`Vista operativa: turno actual y las 12 h anteriores${opWindow?` (${hourLabel(opWindow.start)} a ${hourLabel(opWindow.end)})`:""}.`
        :`Histórico: ${dayLabel(appliedFilters.dateFrom)} – ${dayLabel(appliedFilters.dateTo)}.`}/>
    <KpiGrid label="Indicadores de la consola" className="csl-kpi-grid">
      <KpiCard icon={CircleAlert} label="Atención requerida" value={kpiValue(metrics.attention)} detail="Casos abiertos con acción pendiente" tone="danger" className={card?.id==='ATTENTION'?'is-selected':undefined} onClick={()=>openCard('ATTENTION')}/>
      <KpiCard icon={RefreshCw} label="Reasignaciones activas" value={kpiValue(metrics.reassign)} detail="Reemplazos sin cobertura confirmada" tone="warning" className={card?.id==='REASSIGN'?'is-selected':undefined} onClick={()=>openCard('REASSIGN')}/>
      <KpiCard icon={UserX} label="Coberturas pendientes" value={kpiValue(metrics.coverage)} detail="Puesto y turno sin cobertura verificada" tone="warning" className={card?.id==='COVERAGE'?'is-selected':undefined} onClick={()=>openCard('COVERAGE')}/>
      <KpiCard icon={ClipboardList} label="Casos de incumplimiento" value={kpiValue(metrics.consignas)} detail="Relevos, consignas «No cumplida» y patrullas" tone="info" className={card?.id==='NC'?'is-selected':undefined} onClick={()=>openCard('NC')}/>
      <KpiCard icon={FileWarning} label="Novedades pendientes" value={kpiValue(metrics.novedades)} detail="Aprobación / descarte" tone="accent" className={card?.id==='NOV'?'is-selected':undefined} onClick={()=>openCard('NOV')}/>
      <KpiCard icon={ScanFace} label="Pendientes VISINT" value={kpiValue(metrics.visintHuman)} detail={metrics.visintBreakdown?`Revisión humana · automático ${formatNumber(metrics.visintBreakdown.automatic)} · vencidos o escalados ${formatNumber(metrics.visintBreakdown.escalated)}`:'Revisión humana'} tone="info" className={card?.id==='VIS'?'is-selected':undefined} onClick={()=>openCard('VIS')}/>
      <KpiCard icon={BellRing} label="Alarmas activas" value={kpiValue(metrics.alarmas)} detail="Nuevas / reconocidas / escaladas" tone="success" className={card?.id==='ALM'?'is-selected':undefined} onClick={()=>openCard('ALM')}/>
      <KpiCard icon={ShieldAlert} label="Críticas" value={kpiValue(metrics.critical)} detail="Requieren acción inmediata" tone="danger" className={card?.id==='CRITICAL'?'is-selected':undefined} onClick={()=>openCard('CRITICAL')}/>
    </KpiGrid>
    {consoleCards&&consoleCards.preventive>0&&<div className="nov-card-banner" role="status"><span><strong>Relevo tardío:</strong> {consoleCards.preventive===1?'1 turno empieza':`${consoleCards.preventive} turnos empiezan`} en los próximos 10 minutos sin relevo registrado. Aún no cuenta como incumplimiento.</span><button type="button" onClick={()=>setCardView('PREVENTIVE')}>Ver turnos</button></div>}
    {cardView&&<ConsoleCardPanel view={cardView} onView={setCardView} onClose={()=>setCardView(null)} counts={consoleCards?.visint??null}
      filters={cardFilters(appliedFilters)}/>}

    <div className="csl-workspace">
      <section className="csl-main-card nov-main-card">
        <div className="csl-card-head">
          <div className="csl-title"><Search size={20}/><h3>Bandeja operativa unificada</h3></div> {/* <img src="/assets/csl-incidents/incident.png" alt=""/> */}
          <div className="csl-head-actions">
            <Tabs label="Bandeja" value={filters.category==='ALARMAS'?'NOVEDADES':filters.category} onChange={pickCategory}
              items={[{value:'ALL',label:'Todos',icon:<LayoutList size={14}/>},{value:'NOVEDADES',label:'Novedades',icon:<FileWarning size={14}/>}]}/>
            <button type="button" className="csl-notify-incident" onClick={openNewIncident}><span><AlertTriangle size={14}/></span><span><Plus size={14}/>Notificar Incidente</span></button>
          </div>
        </div>
        <>
        <FilterAccordion id="csl-search-filters">
          <TextInput label="Buscar en la consola" hideLabel startIcon={Search} value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por código, título, cliente, punto, puesto o responsable…"/>

          <div className="cj-pilot__filters csl-filter-grid">
            <Field label="Categoría"><SearchableSelect ariaLabel="Categoría" value={filters.type} onChange={setType} showSearch={false} options={typeOptions}/></Field>
            <Field label="Tipo"><SearchableSelect ariaLabel="Tipo" value={filters.trayType} onChange={setTrayType} showSearch={false} disabled={!filters.type} options={trayTypeOptions}/></Field>
            <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={setCity} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cities.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={setCompany} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companies.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={setClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clients.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={setPoint} disabled={!filters.client} searchPlaceholder="Buscar punto…" options={[{value:'',label:filters.client?'Todos':'Seleccione un cliente primero'},...points.map(x=>({value:x,label:x}))]}/></Field>
            <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.post} onChange={value=>set('post',value)} disabled={!filters.point} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.point?'Todos':'Seleccione un punto primero'},...posts.map(x=>({value:x,label:x}))]}/></Field>
            {filters.type==='Consigna'?<>
              <Field label="Estado de ejecución"><SearchableSelect ariaLabel="Estado de ejecución" value={filters.management} onChange={setManagement} showSearch={false} options={[{value:'',label:'Todos'},...managementOptions(filters.trayType).map(x=>({value:x,label:x}))]}/></Field>
            </>:NOVELTY_STATE_TYPES.has(filters.type)?<Field label="Estado de ejecución"><SearchableSelect ariaLabel="Estado de ejecución" value={filters.management} onChange={value=>set('management',value)} showSearch={false} options={[{value:'',label:'Todos'},...NOVELTY_STATE_OPTIONS.map(x=>({value:x,label:x}))]}/></Field>
            :<Field label="Estado de ejecución"><SearchableSelect ariaLabel="Estado de ejecución" value={filters.status} onChange={value=>set('status',value as Filters['status'])} showSearch={false} disabled={!filters.type} options={filters.type?statusOptions:[{value:'ALL',label:'Elija una categoría'}]}/></Field>}
            {/* Resolución de Comando (pizarra): solo en las categorías que tienen sus estados. */}
            <Field label="Estado de resolución"><SearchableSelect ariaLabel="Estado de resolución" value={filters.monitoringState} onChange={value=>set('monitoringState',value)} showSearch={false} disabled={!resolutionFilterFor(filters.type)}
              options={resolutionFilterFor(filters.type)?[{value:'',label:'Todos'},...MONITORING_STATES.map(x=>({value:x,label:x})),...(NOVELTY_STATE_TYPES.has(filters.type)?[]:[{value:NOT_APPLICABLE.label,label:NOT_APPLICABLE.label}])]:[{value:'',label:filters.type?'No aplica':'Elija una categoría'}]}/></Field>
            <Field label="Responsable"><SearchableSelect ariaLabel="Responsable" value={filters.responsible} onChange={value=>set('responsible',value)} disabled={filters.company==='ALL'} searchPlaceholder="Buscar responsable…" options={[{value:'',label:filters.company!=='ALL'?'Todos':'Seleccione una compañía primero'},...responsibles.map(x=>({value:x,label:x}))]}/></Field>
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.dateFrom||null} onValueChange={value=>set('dateFrom',value??'')}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.dateTo||null} onValueChange={value=>set('dateTo',value??'')}/>
            <div className="operational-filter-spacer" aria-hidden="true"/>
          </div>
          <div className="csl-rules-note"><CircleAlert size={15}/><span>{carriesOver(filters)&&opWindow?<>Vista operativa: se consulta del <strong>{hourLabel(opWindow.start)}</strong> al <strong>{hourLabel(opWindow.end)}</strong> (hora de {opWindow.zone.split('/').pop()?.replaceAll('_',' ')}; el inicio se incluye y el fin no). </>:null}Fechas obligatorias; la fecha fin cuenta el día completo. Rango máximo: 1 año. Punto depende de Cliente; Puesto depende de Punto; Responsable depende de Compañía.</span></div>
          {dateError && <div className="csl-validation-error"><AlertTriangle size={16}/><span>{dateError}</span></div>}
          <div className="csl-search-actions nov-actions"><button type="button" className="primary" onClick={search} disabled={!!dateError||searching}><Search size={16}/>{searching?"Buscando…":"Buscar"}</button><button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={()=>void exportCsv()} disabled={!!dateError || !(card?cardTotal:table.total)}><Upload size={16}/>Exportar</button></div>
        </FilterAccordion>

        <div className="csl-results-card nov-results-card">
          <div className="csl-results-head nov-results-head"><h3 ref={resultsHeading} tabIndex={-1}>{card?`Casos operativos · ${CARD_LABELS[card.id]} (${cardRows.total==null?'…':formatNumber(cardRows.total)})`:`Casos operativos (${table.total})`}</h3>{card?.id==='NC'&&<p className="csl-visint-reversal">Casos para gestionar en Consola. No incluye las consignas que quedaron sin ningún registro en la app: esas se cuentan en Comando · «Incumplimiento de consignas», por eso los dos totales no coinciden.</p>}{!card&&filters.trayType==='Relevo'&&<p className="csl-visint-reversal">Un relevo enviado tarde que VISINT también rechazó es un solo caso, con todos sus motivos y una sola decisión.</p>}{card?.id==='VIS'&&visintReversal&&<p className="csl-visint-reversal">Reversión de VISINT en el período: <strong>{visintReversal.approved+visintReversal.rejected?`${Math.round(1000*visintReversal.approved/(visintReversal.approved+visintReversal.rejected))/10}%`:'sin decisiones'}</strong> · Comando aprobó {formatNumber(visintReversal.approved)} de {formatNumber(visintReversal.approved+visintReversal.rejected)} rechazos de VISINT ya decididos ({formatNumber(visintReversal.pending)} siguen pendientes). Solo mide lo que VISINT rechazó, no su precisión general.</p>}<div>{card?<>Ordenado por <strong>Fecha del hecho</strong> · más reciente primero</>:<>Pendientes primero; luego ordenado por <strong>Fecha del hecho</strong> · más reciente primero</>}</div></div>
          {card&&cardDetail&&cardDetail.tabs.length>1&&<Tabs label={cardDetail.title} value={cardTab?.value??card.tab} onChange={tab=>setCard(c=>c&&{...c,tab})}
            items={cardDetail.tabs.map(x=>({value:x.value,label:x.label}))}>{null}</Tabs>}
          {card&&cardRows.error&&<div role="alert" className="csl-validation-error"><AlertTriangle size={16}/><span>{cardRows.error}</span></div>}
          <div className="csl-table-wrap nov-table-wrap">
            <DataTable caption={card?CARD_LABELS[card.id]:'Casos operativos'} className="csl-table nov-table"
              rows={card?cardRows.items:table.items} getRowId={row => row.id}
              emptyMessage={card?(cardRows.total==null?'Consultando casos…':'No hay casos en esta tarjeta.'):dateError?'Corrija el rango de fechas para consultar resultados.':'No se encontraron casos con los filtros aplicados.'}
              loadingMessage={card?(cardRows.total==null?'Consultando casos…':undefined):searching&&!table.total?'Consultando casos…':undefined}
              rowClassName={row => selectedId===row.id?'selected':''}
              onRowClick={(row, element) => {if(!row.noDetail)openRow(row,element.querySelector<HTMLButtonElement>('.csl-view-action'))}}
              columns={caseColumns}/>
          </div>
          {card
            ?<TablePagination total={cardRows.total??0} page={cardPage} loading={cardRows.total==null&&!cardRows.error} onChange={setCardPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setCardPage(0);setPage(0)}}/>
            :<TablePagination total={table.total} page={table.current} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>}
        </div>
        </>
      </section>

      {inspected?.sanction&&sharedDetailOpen&&<SanctionDetailDrawer row={inspected.sanction} canReview={false} onClose={()=>setDetailId('')}/>}
      {inspected&&!inspected.sanction&&sharedDetailOpen&&(()=>{
        const visint=inspected.visint;
        const linkedIncident=visint?.monitorDecision==='CONFIRMED'?caseIncident(visint):undefined;
        // El incidente que ya salió de la tardanza (o su borrador), si no es el mismo de las fotos.
        const lateIncident=visint?.late?.incident&&visint.late.incident.id!==linkedIncident?.id?visint.late.incident:undefined;
        const openIncident=(id:string)=>{setDetailId('');setIncidentDraft(null);setEditingIncidentId(id);setIncidentEditorOpen(true)};
        return <SidePanel id="csl-case-detail" className="csl-pilot" mode="modal" size="lg" title={detailTitle(inspected)}
          description={caseDescription(inspected)} onClose={()=>setDetailId('')}
          actions={<>
            {inspected.id.startsWith('incident:')&&<button type="button" onClick={()=>{setEditingIncidentId(inspected.id.slice('incident:'.length));setIncidentEditorOpen(true)}}><Save size={15} aria-hidden="true"/>Editar incidente</button>}
            {visint?.patrol&&!visint.monitorDecision&&canDecideVisint(user)&&<button type="button" className="cj-side-panel__primary" disabled={visintBusy} onClick={()=>void decideRound(visint)}><CheckCircle2 size={15} aria-hidden="true"/>Guardar decisión de la ronda</button>}
            {visint&&!visint.patrol&&!visint.monitorDecision&&canDecideVisint(user)&&<>
              <button type="button" disabled={visintBusy} title="La ejecución sí cumple: cierra la alerta sin incidente" onClick={()=>void decideVisint(visint,'DISMISSED')}><XCircle size={15} aria-hidden="true"/>Sí cumple</button>
              <button type="button" className="cj-side-panel__primary" disabled={visintBusy} title="No cumple: registra la acción correctiva y permite generar el incidente" onClick={()=>void decideVisint(visint,'CONFIRMED')}><CheckCircle2 size={15} aria-hidden="true"/>No cumple</button>
            </>}
            {visint?.monitorDecision==='CONFIRMED'&&(linkedIncident
              ?<button type="button" onClick={()=>{setDetailId('');setIncidentDraft(null);setEditingIncidentId(linkedIncident.id);setIncidentEditorOpen(true)}}><Save size={15} aria-hidden="true"/>Abrir incidente</button>
              :canDecideVisint(user)&&!lateIncident&&<button type="button" className="cj-side-panel__primary" onClick={()=>openSanctionFromVisint(visint)}><Gavel size={15} aria-hidden="true"/>Generar incidente</button>)}
            {lateIncident&&<button type="button" className={lateIncident.status==='DRAFT'&&visint?.monitorDecision==='CONFIRMED'?'cj-side-panel__primary':undefined}
              title="Incidente por registrar el relevo tarde" onClick={()=>openIncident(lateIncident.id)}>
              <Save size={15} aria-hidden="true"/>{lateIncident.status==='DRAFT'?'Continuar incidente':`Abrir incidente ${lateIncident.code}`}</button>}
            {visint?.late?.previous?.map(p=><button key={p.incidentId} type="button" title={`Falta de ${p.employeeName} en este mismo turno, ya gestionada`}
              onClick={()=>openIncident(p.incidentId)}><Save size={15} aria-hidden="true"/>Abrir incidente {p.code}</button>)}
            {/* Incidentes de los otros agentes del mismo turno: su falta comparte esta fila, así que se abren desde aquí. */}
            {inspectedNonCompliance?.previous?.map(p=><button key={p.incidentId} type="button" title={`Falta de ${p.employeeName} en este mismo turno, ya gestionada`}
              onClick={()=>{setDetailId('');setIncidentDraft(null);setEditingIncidentId(p.incidentId);setIncidentEditorOpen(true)}}><Save size={15} aria-hidden="true"/>Abrir incidente {p.code}</button>)}
            {/* Con incidente ya notificado se abre ese (como VISINT) para no crear otro; si quedó en borrador, se continúa. */}
            {inspectedNonCompliance&&(nonComplianceIncident
              ?<button type="button" className={nonComplianceIncident.status==='DRAFT'?'cj-side-panel__primary':undefined}
                title={nonComplianceIncident.status==='DRAFT'?'El incidente quedó en borrador: complételo y finalícelo':`Este incumplimiento ya tiene el incidente ${nonComplianceIncident.code}`}
                onClick={()=>{setDetailId('');setIncidentDraft(null);setEditingIncidentId(nonComplianceIncident.id);setIncidentEditorOpen(true)}}>
                <Save size={15} aria-hidden="true"/>{nonComplianceIncident.status==='DRAFT'?'Continuar incidente':`Abrir incidente ${nonComplianceIncident.code}`}
              </button>
              :<button type="button" className="cj-side-panel__primary"
                onClick={()=>openIncidentFromNonCompliance(inspectedNonCompliance)}>
                <AlertTriangle size={15} aria-hidden="true"/>Notificar incidente
              </button>)}
          </>}>
          {detailContent}
        </SidePanel>;
      })()}
    </div>
  </div>
}

const detailTitle=(row:ConsoleItem)=>[row.code,trayCategoryLabel(row)].filter(Boolean).join(' · ');
const caseDescription=(row:ConsoleItem)=>trayTaxonomyLine(row)||trayTitleNote(row);

function Field({label,children}:{label:string;children:ReactNode}){return <label className="csl-field nov-field"><span>{label}</span>{children}</label>}
