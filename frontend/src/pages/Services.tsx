import {useEffect,useMemo,useRef,useState} from 'react';
import {formatNumber, formatOneDecimal, formatPercent} from '../lib/format';
import {DialogSurface} from '../ui/DialogSurface';
import {useViewHeading} from '../ui/useViewHeading';
import {useBreadcrumbTrail,type BreadcrumbItem} from '../app/breadcrumbs';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';
import {PatrolPlanPicker} from '../components/PatrolPlan';
import type {CSSProperties,MouseEvent as ReactMouseEvent,ReactNode} from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  BarChart3,
  Building2,
  Camera,
  Cctv,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ClipboardList,
  Download,
  Eye,
  FileText,
  History,
  Info,
  Link2,
  Network,
  LockKeyhole,
  Layers3,
  Map as MapIcon,
  MapPin,
  Monitor,
  Minus,
  Package,
  Plus,
  RadioTower,
  RefreshCcw,
  Save,
  Search,
  Settings2,
  ShieldCheck,
  SlidersVertical,
  Sparkles,
  Trash2,
  Upload,
  Users,
  Navigation,
  Wrench,
  X,
} from 'lucide-react';
import {api,ApiError,getUser} from '../api';
import {identEnabled,identRoles} from '../security/identAuth';
import BitacoraConfig from './BitacoraConfig';
import AccessControlLists from './AccessControlLists';
import PatrolConfig from './PatrolConfig';
import ConsignasConfig from './ConsignasConfig';
import NexusConfig from './NexusConfig';
import OperationPage from './OperationPage';
import SecurityComponents from '../secelec/SecurityComponents';
import {secelecApi} from '../secelec/secelecApi';
import ObsintConfig from '../obsint/config/ObsintConfig';
import {obsintConfigApi} from '../obsint/obsintApi';
import MatchThresholdField from '../components/MatchThresholdField';
import RadiusField from '../components/RadiusField';
import SearchableSelect from '../components/SearchableSelect';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import './Services.css';
import './PostConfiguration.css';

/**
 * Patrullas y Control de Accesos son de Seguridad Física: no muestran los dispositivos OBSINT (Seguridad Electrónica),
 * que solo van en Consignas. Excepción pedida por negocio: el Presidente sigue viéndolos.
 */
const seesElectronicInPhysicalModules=()=>identEnabled()?identRoles().includes('PRESIDENTE'):getUser()==='presidente';
function pointForPhysicalModule<T extends {posts:{securityDomain?:string}[]}>(point:T):T{
  return seesElectronicInPhysicalModules()?point:{...point,posts:point.posts.filter(post=>post.securityDomain!=='ELECTRONIC')};
}

type State='ACTIVE'|'INACTIVE'|'TO_CONFIGURE'|'PENDING_ASSIGNMENT';
type Row={
  serviceId:string;pointId:string;postId:string;companyId:string|null;
  companyName:string;companyLogoDataUrl?:string|null;
  serviceCode:string;serviceName:string;clientId:string;clientName:string;
  pointCode:string;pointName:string;postCode:string;postName:string;securityDomain:'PHYSICAL'|'ELECTRONIC';tier:string;
  idAverage:number|null;icAverage:number|null;pendingNews:number;state:State;assignmentStatus:'PENDING'|'ASSIGNED';canAssign:boolean;canReturn:boolean;returnedToCoordination:boolean;atsLoaded:boolean;
};
type Overview={
  windowFrom:string;windowTo:string;executionBasis:string;
  summary:{totalPosts:number;activePosts:number;toConfigurePosts:number;inactivePosts:number;pendingNews:number;icAverage:number|null};
  rows:Row[];
};
type PointRow={
  serviceId:string;pointId:string;companyId:string|null;companyName:string;companyLogoDataUrl?:string|null;
  serviceCode:string;serviceName:string;clientId:string;clientName:string;pointCode:string;pointName:string;
  idAverage:number|null;icAverage:number|null;pendingNews:number;state:State;assignmentStatus:'PENDING'|'ASSIGNED';canAssign:boolean;canReturn:boolean;returnedToCoordination:boolean;atsLoaded:boolean;posts:Row[];
};
type ModuleStatus='complete'|'warning'|'blocked';
type ChecklistStatus=ModuleStatus|'unavailable';
type ModuleCard={
  key:'ats'|'puestos'|'bitacora'|'patrullas'|'consignas'|'nexus'|'rrhh'|'rrmm'|'historial';
  title:string;summary:string;meta:string;status:ModuleStatus;blocking:boolean;
  icon:'ats'|'posts'|'bitacora'|'patrullas'|'consignas'|'nexus'|'rrhh'|'rrmm'|'historial';
};
type ConfigModuleKey=ModuleCard['key']|'components'|'obsint'|'whitelist'|'blacklist';
type Snapshot={version:string;progress:number;blockers:number;warnings:number;updatedAt:string;modules:ModuleCard[];nextActions:string[]};
type AtsLinkedPost={location:string;code:string;status:'VINCULADO'|'PENDIENTE'|'INACTIVO'};
type AtsLinkedPatrol={route:string;patrol:string;status:'VINCULADA'|'PENDIENTE'};
type AtsLinkedCheckpoint={code:string;kind:string;linkedTo:string;status:'VINCULADO'|'SIN_VINCULAR'};
type AtsChecklistItem={label:string;status:ModuleStatus};
type AtsHistoryItem={version:string;file:string;date:string;user:string;state:'Vigente'|'Reemplazada'};
type AtsSnapshot={
  fileName:string;version:string;importedAt:string;importedAtLong:string;updatedAt:string;importedBy:string;identifier:string;
  coverage:number;conflicts:number;riskIndex:number;state:'Vigente';linkedPosts:AtsLinkedPost[];linkedPatrols:AtsLinkedPatrol[];
  checkpoints:AtsLinkedCheckpoint[];checklist:AtsChecklistItem[];changes:{adds:number;modifies:number;removes:number};
  observations:string[];history:AtsHistoryItem[];
};
type AtsValidationState={status:'success'|'warning';checkedAt:string;observations:string[]};

type AtsPackageDto={
  id:string;pointId:string;revisionNo:number;current:boolean;originalFilename:string;atsSchemaVersion?:string|null;packageType?:string|null;
  sourcePtoId?:string|null;sourcePtoCode?:string|null;sourcePtoName?:string|null;modelRevision?:number|null;modelHash?:string|null;
  publicationId?:string|null;publicationVersion?:string|null;publicationStatus?:string|null;publishedAt?:string|null;packageHash?:string|null;archiveSha256:string;riskIndex?:number|null;
  planLevelId?:string|null;planLevelCode?:string|null;planLevelName?:string|null;planOriginalFilename?:string|null;planContentType:string;planWidthPx?:number|null;planHeightPx?:number|null;planSha256?:string|null;
  importedByUsername:string;importedAt:string;
};

type PostSkillSet={attendance:number;accessControl:number;patrol:number;judgement:number;tactical:number;bearing:number;leadership:number;customerService:number};
type PostOperationalConfig={postId:string;postCode?:string;postName?:string;postType:'CAA'|'PAT'|'VIG'|'MIX';description:string;alias?:string|null;visualTitle?:string|null;standardImageId?:string|null;standardImageName?:string|null;atsLocationKey:string;atsLocationLabel:string;atsPackageId?:string|null;atsLocationX?:number|null;atsLocationY?:number|null;skills:PostSkillSet;adjustmentJustification?:string|null;configStatus:'DRAFT'|'CONFIGURED';updatedBy?:string|null;stationVisintEnabled?:boolean;stationMatchThreshold?:number|null;latitude?:number|null;longitude?:number|null;radiusM?:number|null};
type PostStandardPhoto={id:string;position:number;originalName:string;contentType:string;title:string|null;detail:string|null;url:string};
type PostVisualRule={thresholdValue:number|null;referenceImageCount:number|null;effectiveReferenceImageCount:number;savedImageCount:number;historicalPresentationMonths:number|null;updatedBy?:string|null;updatedAt?:string|null};
type PostVisualRuleHistory={thresholdValue:number|null;referenceImageCount:number|null;historicalPresentationMonths:number|null;legacyHistoricalPresentation:string|null;changedBy:string;changedAt:string};
type CommercialPost={id:string;pointId:string;code:string;name:string;format:string;fhe:number;tier:string;rotationCode?:string|null;cycleLengthDays?:number|null};
type CommercialShift={id:string;postId:string;shiftName:string;startsAt:string;endsAt:string};
type CommercialWeek={posts:CommercialPost[];shifts:CommercialShift[]};
type SkillKey=keyof PostSkillSet;
type AssignmentDestination={companyId:string;code:string;name:string;zoneId?:string|null;regionIds:string[]};
type ClientOption={id:string;code:string;name:string};
type View='list'|'config-landing'|'config-ats'|'config-posts'|'config-bitacora'|'config-whitelist'|'config-blacklist'|'config-patrols'|'config-consignas'|'config-nexus'|'config-components'|'config-obsint'|'operation';


const TIER_MIN:Record<string,number>={I:6.5,II:7.5,III:8.5,IV:9.5};
const SKILLS:{key:SkillKey;label:string}[]=[
  {key:'attendance',label:'Asistencia'},
  {key:'accessControl',label:'Control de Acceso'},
  {key:'patrol',label:'Patrulla Operativa'},
  {key:'judgement',label:'Criterio Operativo'},
  {key:'tactical',label:'Condición Táctica'},
  {key:'bearing',label:'Porte Cajamarca'},
  {key:'leadership',label:'Liderazgo'},
  {key:'customerService',label:'Atención al Cliente'},
];
const POST_TEMPLATES:Record<'CAA'|'PAT'|'VIG'|'MIX',PostSkillSet>={
  CAA:{attendance:3,accessControl:3,patrol:1,judgement:3,tactical:1,bearing:3,leadership:1,customerService:3},
  PAT:{attendance:2,accessControl:1,patrol:3,judgement:2,tactical:2,bearing:1,leadership:1,customerService:1},
  VIG:{attendance:2,accessControl:1,patrol:1,judgement:2,tactical:2,bearing:2,leadership:1,customerService:1},
  MIX:{attendance:3,accessControl:3,patrol:3,judgement:3,tactical:2,bearing:3,leadership:1,customerService:3},
};

function stateLabel(s:State){return s==='ACTIVE'?'Activo':s==='INACTIVE'?'Inactivo':s==='PENDING_ASSIGNMENT'?'Pendiente de asignación':'Por Configurar'}
function statusLabel(s:ModuleStatus){return s==='complete'?'Completo':s==='warning'?'Observación':'Bloqueante'}
function groupChecklistStatus(statuses:ChecklistStatus[]):ChecklistStatus{
  if(statuses.includes('blocked'))return 'blocked';
  if(statuses.includes('warning'))return 'warning';
  if(statuses.length>0&&statuses.every(status=>status==='complete'))return 'complete';
  return 'unavailable';
}
function metric(value:number|null,suffix=''){return value==null?'—':`${formatOneDecimal(value)}${suffix}`}
function errorMessage(e:unknown){
  const raw=e instanceof ApiError?e.body:e instanceof Error?e.message:String(e);
  const readPayload=(text:string)=>{
    try{
      const body=JSON.parse(text);
      if(typeof body?.message==='string'&&body.message.trim())return body.message;
      if(typeof body?.error==='string'&&body.error.trim())return body.error;
      if(typeof body?.details==='string'&&body.details.trim())return body.details;
      if(typeof body?.title==='string'&&body.title.trim())return body.title;
    }catch{}
    return '';
  };
  const direct=readPayload(raw);
  if(direct)return direct;
  const jsonMatch=raw.match(/\{[\s\S]*\}$/);
  const embedded=jsonMatch?readPayload(jsonMatch[0]):'';
  if(embedded)return embedded;
  return raw.replace(/^\d{3}\s+/,'').trim();
}
function csvCell(v:unknown){const s=String(v??'');return `"${s.replaceAll('"','""')}"`}
function average(values:(number|null)[]){const nums=values.filter((v):v is number=>v!=null);return nums.length?nums.reduce((a,b)=>a+b,0)/nums.length:null}
function currentMondayIso(){
  const now=new Date();
  const local=new Date(now.toLocaleString('en-US',{timeZone:'America/Guayaquil'}));
  const day=local.getDay();
  const diff=day===0?-6:1-day;
  local.setDate(local.getDate()+diff);
  const y=local.getFullYear(),m=String(local.getMonth()+1).padStart(2,'0'),d=String(local.getDate()).padStart(2,'0');
  return `${y}-${m}-${d}`;
}
function skillTotal(skills:PostSkillSet){return SKILLS.reduce((sum:number,item)=>sum+skills[item.key],0)}
function skillRuleError(skills:PostSkillSet){
  const values=SKILLS.map(item=>skills[item.key]);
  if(values.some(value=>value<1||value>5))return 'Cada habilidad debe tener entre 1 y 5 puntos.';
  if(values.filter(value=>value===5).length>1)return 'Solo una habilidad puede tener 5 puntos.';
  if(values.filter(value=>value===4).length>2)return 'Solo dos habilidades pueden tener 4 puntos.';
  if(values.reduce((sum,value)=>sum+value,0)>22)return 'La suma total no puede superar 22 puntos.';
  return '';
}
function skillsEqual(a:PostSkillSet,b:PostSkillSet){return SKILLS.every(item=>a[item.key]===b[item.key])}
function hoursBetween(start:string,end:string){return Math.max(0,(new Date(end).getTime()-new Date(start).getTime())/3600000)}
/**
 * La matriz de Asignaciones clasifica el turno por su franja horaria. Se aplica
 * el mismo criterio aquí para que la vista de Servicios no dependa de un nombre
 * histórico o inconsistente recibido desde SIC: Comercial.
 */
const ECUADOR_TIME=new Intl.DateTimeFormat('en-GB',{timeZone:'America/Guayaquil',hour:'2-digit',minute:'2-digit',hourCycle:'h23'});
function ecuadorMinutes(instant:string){const [hour,minute]=ECUADOR_TIME.format(new Date(instant)).split(':').map(Number);return hour*60+minute}
function displayedShiftName(shift:CommercialShift){
  const start=ecuadorMinutes(shift.startsAt),end=ecuadorMinutes(shift.endsAt);
  const duration=(end-start+1440)%1440||1440;
  let day=0,night=0;
  for(let offset=0;offset<duration;offset++){
    const minute=(start+offset)%1440;
    if(minute>=360&&minute<1080)day++;else night++;
  }
  if(day===night)return shift.shiftName;
  return day>night?'Diurno':'Nocturno';
}

function idTone(value:number|null,tier:string){
  if(value==null)return 'neutral';
  const min=TIER_MIN[tier]??0;
  if(value>=min)return 'good';
  if(value>=min-.5)return 'warn';
  return 'bad';
}
function icTone(value:number|null){
  if(value==null)return 'neutral';
  if(value>=100)return 'good';
  if(value>=90)return 'warn';
  return 'bad';
}
function aggregatePoints(rows:Row[]):PointRow[]{
  const map=new Map<string,PointRow>();
  rows.forEach((row:Row)=>{
    const current=map.get(row.pointId);
    if(current){
      current.posts.push(row);
      return;
    }
    map.set(row.pointId,{serviceId:row.serviceId,pointId:row.pointId,companyId:row.companyId,companyName:row.companyName,companyLogoDataUrl:row.companyLogoDataUrl,serviceCode:row.serviceCode,serviceName:row.serviceName,clientId:row.clientId,clientName:row.clientName,pointCode:row.pointCode,pointName:row.pointName,idAverage:null,icAverage:null,pendingNews:0,state:'ACTIVE',assignmentStatus:row.assignmentStatus,canAssign:row.canAssign,canReturn:row.canReturn,returnedToCoordination:row.returnedToCoordination,atsLoaded:row.atsLoaded,posts:[row]});
  });
  return [...map.values()].map((point:PointRow)=>{
    point.idAverage=average(point.posts.map((post:Row)=>post.idAverage));
    point.icAverage=average(point.posts.map((post:Row)=>post.icAverage));
    point.pendingNews=point.posts.reduce((sum:number,post:Row)=>sum+post.pendingNews,0);
    const pendingAssignment=point.posts.some((post:Row)=>post.state==='PENDING_ASSIGNMENT'||post.assignmentStatus==='PENDING');
    const allInactive=point.posts.every((post:Row)=>post.state==='INACTIVE');
    const anyToConfigure=point.posts.some((post:Row)=>post.state==='TO_CONFIGURE');
    point.state=pendingAssignment?'PENDING_ASSIGNMENT':allInactive?'INACTIVE':anyToConfigure?'TO_CONFIGURE':'ACTIVE';
    point.assignmentStatus=pendingAssignment?'PENDING':'ASSIGNED';
    point.canAssign=point.posts.some((post:Row)=>post.canAssign);
    point.canReturn=point.posts.some((post:Row)=>post.canReturn);
    point.returnedToCoordination=point.posts.some((post:Row)=>post.returnedToCoordination);
    point.posts.sort((a:Row,b:Row)=>a.postCode.localeCompare(b.postCode));
    return point;
  }).sort((a:PointRow,b:PointRow)=>a.clientName.localeCompare(b.clientName)||a.pointName.localeCompare(b.pointName));
}
function highestTier(posts:Row[]){
  const order=['I','II','III','IV'];
  return [...posts].sort((a:Row,b:Row)=>order.indexOf(b.tier)-order.indexOf(a.tier))[0]?.tier ?? 'I';
}
function snapshotFor(point:PointRow):Snapshot{
  const physicalPosts=point.posts.filter((post:Row)=>post.securityDomain!=='ELECTRONIC'&&post.state!=='INACTIVE');
  const totalPosts=physicalPosts.length;
  const configuredPosts=physicalPosts.filter((post:Row)=>post.state!=='TO_CONFIGURE').length;
  const highest=highestTier(physicalPosts);
  const atsStatus:ModuleStatus=point.atsLoaded?'complete':'blocked';
  const postStatus:ModuleStatus=totalPosts===0?'complete':configuredPosts===totalPosts?'complete':'blocked';
  const bitacoraStatus:ModuleStatus=totalPosts===0?'complete':configuredPosts===totalPosts?'complete':'warning';
  const patrullaStatus:ModuleStatus=point.pendingNews>2?'warning':'complete';
  const consignaStatus:ModuleStatus='complete';
  const rrhhStatus:ModuleStatus=(point.idAverage!=null&&(point.idAverage>=(TIER_MIN[highest]??0)))?'complete':'warning';
  const rrmmStatus:ModuleStatus=point.pendingNews>0?'warning':'complete';
  const historialStatus:ModuleStatus='complete';
  const modules:ModuleCard[]=[
    {key:'ats',title:'ATS',summary:'Plano del punto, importación y vinculación operacional',meta:point.atsLoaded?'Archivo .ats vigente':'Sin archivo .ats importado',status:atsStatus,blocking:true,icon:'ats'},
    {key:'puestos',title:'Puestos',summary:'Estructura contractual recibida de SIC: Comercial',meta:`${formatNumber(configuredPosts)}/${formatNumber(totalPosts)} unidades con configuración base`,status:postStatus,blocking:true,icon:'posts'},
    {key:'bitacora',title:'Bitácora',summary:'Procedimiento operativo y protocolos por puesto',meta:`${formatNumber(configuredPosts)}/${formatNumber(totalPosts)} puestos con bitácora definida`,status:bitacoraStatus,blocking:true,icon:'bitacora'},
    {key:'patrullas',title:'Patrullas',summary:'Rutas, hitos y frecuencia de patrullaje',meta:`${Math.max(1,totalPosts-1)}/${Math.max(1,totalPosts)} patrullas configuradas`,status:patrullaStatus,blocking:false,icon:'patrullas'},
    {key:'consignas',title:'Consignas',summary:'Consignas vigentes y alcance por punto o puesto',meta:`${Math.max(3,totalPosts+2)} consignas vigentes`,status:consignaStatus,blocking:false,icon:'consignas'},
    {key:'nexus',title:'Nexus',summary:'Motor de eventos y reglas operativas del Punto',meta:'4 reglas · 2 activas · 1 borrador',status:'complete',blocking:false,icon:'nexus'},
    {key:'rrhh',title:'Recursos Humanos',summary:'Cobertura y enlace a asignaciones',meta:`ID 14 días: ${metric(point.idAverage)} · ${formatNumber(totalPosts)} puestos`,status:rrhhStatus,blocking:false,icon:'rrhh'},
    {key:'rrmm',title:'Recursos Materiales',summary:'Activos esperados y estado observado en el punto',meta:`${formatNumber(Math.max(totalPosts*2,4)-Math.min(point.pendingNews,2))}/${formatNumber(Math.max(totalPosts*2,4))} activos confirmados`,status:rrmmStatus,blocking:false,icon:'rrmm'},
    {key:'historial',title:'Historial',summary:'Versiones del REGESEP y trazabilidad documental',meta:'Última publicación hace 9 días',status:historialStatus,blocking:false,icon:'historial'},
  ];
  const blockers=modules.filter((module:ModuleCard)=>module.blocking&&module.status==='blocked').length;
  const warnings=modules.filter((module:ModuleCard)=>module.status==='warning').length;
  const progress=Math.round((modules.filter((module:ModuleCard)=>module.status==='complete').length/modules.length)*100);
  const nextActions:string[]=[];
  if(postStatus!=='complete')nextActions.push('Completar la configuración base de todos los puestos del punto.');
  if(bitacoraStatus!=='complete')nextActions.push('Definir o revisar el procedimiento de bitácora en los puestos pendientes.');
  if(atsStatus!=='complete')nextActions.push('Validar que el archivo ATS vigente corresponda a la última versión del punto.');
  if(!nextActions.length)nextActions.push('La configuración base está completa; continuar con refinamientos y control documental.');
  if(rrmmStatus==='warning')nextActions.push('Revisar los activos observados o no confirmados en el punto.');
  return {version:`REGESEP v1.${Math.max(1,totalPosts)}`,progress,blockers,warnings,updatedAt:'09-sept, 18:40',modules,nextActions:nextActions.slice(0,4)};
}
// Bootstrap Icons (MIT): https://github.com/twbs/icons
function BsFilesIcon(){
  return <svg viewBox="0 0 16 16" fill="currentColor" aria-hidden="true" focusable="false"><path d="M13 0H6a2 2 0 0 0-2 2 2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h7a2 2 0 0 0 2-2 2 2 0 0 0 2-2V2a2 2 0 0 0-2-2m0 13V4a2 2 0 0 0-2-2H5a1 1 0 0 1 1-1h7a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1M3 4a1 1 0 0 1 1-1h7a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z"/></svg>;
}
function BsDoorOpenIcon(){
  return <svg viewBox="0 0 16 16" fill="currentColor" aria-hidden="true" focusable="false"><path d="M8.5 10c-.276 0-.5-.448-.5-1s.224-1 .5-1 .5.448.5 1-.224 1-.5 1"/><path d="M10.828.122A.5.5 0 0 1 11 .5V1h.5A1.5 1.5 0 0 1 13 2.5V15h1.5a.5.5 0 0 1 0 1h-13a.5.5 0 0 1 0-1H3V1.5a.5.5 0 0 1 .43-.495l7-1a.5.5 0 0 1 .398.117M11.5 2H11v13h1V2.5a.5.5 0 0 0-.5-.5M4 1.934V15h6V1.077z"/></svg>;
}
// Exact React Icons shapes: RiMotorbikeLine and TfiVideoCamera.
function RiMotorbikeLine(){
  return <svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor" aria-hidden="true" focusable="false"><path d="M4 13.2561V12H2V10H8.36547L11.2 8H14.6915L13.5996 5H11V3H15L16.0919 6H20V9H17.1838L18.6405 13.0022C21.0608 13.0764 23 15.0617 23 17.5C23 19.9853 20.9853 22 18.5 22C16.0147 22 14 19.9853 14 17.5C14 15.6722 15.0897 14.0989 16.6549 13.3944L15.4194 10H14.4718L12.89 15.87L12.8876 15.8689L12.8897 15.8745L9.96536 16.9389C9.98822 17.1227 10 17.31 10 17.5C10 19.9853 7.98528 22 5.5 22C3.01472 22 1 19.9853 1 17.5C1 15.5407 2.25221 13.8738 4 13.2561ZM6 13.0275C7.37617 13.1796 8.56531 13.9523 9.28138 15.0595L11.2383 14.3472L12.4032 10H11.8563L9 12H6V13.0275ZM5.5 20C6.88071 20 8 18.8807 8 17.5C8 16.1193 6.88071 15 5.5 15C4.11929 15 3 16.1193 3 17.5C3 18.8807 4.11929 20 5.5 20ZM18.5 20C19.8807 20 21 18.8807 21 17.5C21 16.1193 19.8807 15 18.5 15C17.1193 15 16 16.1193 16 17.5C16 18.8807 17.1193 20 18.5 20Z"/></svg>;
}
function TfiVideoCamera(){
  return <svg viewBox="0 0 17 17" width="18" height="18" fill="currentColor" aria-hidden="true" focusable="false"><path d="M12.991 6.75V4.5c0-.827-.678-1.5-1.512-1.5H4v-.5c0-.276.225-.5.5-.5h5.541V1H4.5C3.673 1 3 1.673 3 2.5V3H1.512C.678 3 0 3.673 0 4.5v2.001c0 .827.678 1.5 1.512 1.5h.504V13.5c0 .827.673 1.5 1.5 1.5h7.964c.834 0 1.512-.673 1.512-1.5v-2.251L17 14.032V3.967L12.991 6.75ZM16 12.121l-4.009-2.783V13.5c0 .276-.229.5-.512.5H3.516c-.275 0-.5-.224-.5-.5V7.001H1.512C1.229 7.001 1 6.777 1 6.501V4.5c0-.276.229-.5.512-.5h9.968c.282 0 .512.224.512.5v4.163L16 5.879v6.242Z"/></svg>;
}

function moduleIcon(icon:ModuleCard['icon']){
  switch(icon){
    case 'ats': return <SlidersVertical size={18}/>;
    case 'posts': return <BsFilesIcon/>;
    case 'bitacora': return <BsDoorOpenIcon/>;
    case 'patrullas': return <RiMotorbikeLine/>;
    case 'consignas': return <ClipboardList size={18}/>;
    case 'nexus': return <Network size={18}/>;
    case 'rrhh': return <Users size={18}/>;
    case 'rrmm': return <Package size={18}/>;
    default: return <History size={18}/>;
  }
}
function statusPillClass(status:ModuleStatus){return `ser-status-tag ${status}`}
function atsRowStatusClass(status:'VINCULADO'|'PENDIENTE'|'INACTIVO'|'VINCULADA'|'SIN_VINCULAR'){return status==='VINCULADO'||status==='VINCULADA'?'good':status==='PENDIENTE'?'warn':status==='INACTIVO'?'neutral':'bad'}

function AtsPage({point,onBack}:{point:PointRow;onBack:()=>void}){
  const [current,setCurrent]=useState<AtsPackageDto|null>(null);
  const [history,setHistory]=useState<AtsPackageDto[]>([]);
  const [planUrl,setPlanUrl]=useState('');
  const [loadingAts,setLoadingAts]=useState(true);
  const [uploading,setUploading]=useState(false);
  const [validating,setValidating]=useState(false);
  const [validatedSnapshot,setValidatedSnapshot]=useState<AtsSnapshot|null>(null);
  const [validationState,setValidationState]=useState<AtsValidationState|null>(null);
  const [atsError,setAtsError]=useState('');
  const [atsNotice,setAtsNotice]=useState('');
  const [zoom,setZoom]=useState(1);
  const inputRef=useRef<HTMLInputElement|null>(null);
  const historySectionRef=useRef<HTMLElement|null>(null);
  const planObjectUrlRef=useRef('');

  const replacePlanUrl=(next:string)=>{
    if(planObjectUrlRef.current) URL.revokeObjectURL(planObjectUrlRef.current);
    planObjectUrlRef.current=next;
    setPlanUrl(next);
  };
  const loadPlan=async()=>{
    const blob=await api.atsPlan(point.pointId) as Blob;
    replacePlanUrl(URL.createObjectURL(blob));
  };
  const loadAts=async()=>{
    setLoadingAts(true);setAtsError('');
    try{
      const [pkg,rows]=await Promise.all([api.atsCurrent(point.pointId),api.atsHistory(point.pointId)]) as [AtsPackageDto|null,AtsPackageDto[]];
      setCurrent(pkg);setHistory(rows);setValidatedSnapshot(null);setValidationState(null);
      if(pkg){await loadPlan();await validateLinks(pkg,true)} else replacePlanUrl('');
    }catch(error){setAtsError(errorMessage(error))}finally{setLoadingAts(false)}
  };
  useEffect(()=>{void loadAts();return()=>{if(planObjectUrlRef.current)URL.revokeObjectURL(planObjectUrlRef.current)}},[point.pointId]);

  const onFileSelected=async(file?:File)=>{
    if(!file)return;
    if(!file.name.toLowerCase().endsWith('.ats')){setAtsError('Debe seleccionar un archivo con extensión .ats.');return}
    setUploading(true);setAtsError('');setAtsNotice('');
    try{
      const pkg=await api.atsUpload(point.pointId,file) as AtsPackageDto;
      setCurrent(pkg);setValidatedSnapshot(null);setValidationState(null);
      setHistory(await api.atsHistory(point.pointId) as AtsPackageDto[]);
      await loadPlan();
      await validateLinks(pkg,true);
      setZoom(1);
      setAtsNotice(`Archivo ${file.name} importado correctamente. El plano ya está disponible en SGI.`);
    }catch(error){setAtsError(errorMessage(error))}finally{setUploading(false);if(inputRef.current)inputRef.current.value=''}
  };
  const downloadCurrent=async()=>{
    if(!current)return;
    try{
      const blob=await api.atsDownload(point.pointId) as Blob;
      const url=URL.createObjectURL(blob);const anchor=document.createElement('a');anchor.href=url;anchor.download=current.originalFilename;anchor.click();URL.revokeObjectURL(url);
    }catch(error){setAtsError(errorMessage(error))}
  };
  const scrollToHistory=()=>{
    const section=historySectionRef.current;
    if(!section)return;
    section.scrollIntoView({behavior:'smooth',block:'start'});
    section.focus({preventScroll:true});
  };
  const validateLinks=async(packageOverride?:AtsPackageDto|null,silent=false)=>{
    const targetCurrent=packageOverride??current;
    if(!targetCurrent||validating)return;
    setValidating(true);setAtsError('');setAtsNotice('');
    try{
      const [configs,protocols]=await Promise.all([
        api.postConfigurations(point.pointId) as Promise<PostOperationalConfig[]>,
        api.patrolProtocols(point.pointId) as Promise<any[]>,
      ]);
      const coordinate=(value:number|null|undefined)=>value!=null&&value>=0&&value<=1;
      const versionLabel=targetCurrent.publicationVersion?.trim()||`r${targetCurrent.revisionNo}`;
      const currentVersion=Boolean(targetCurrent.current&&targetCurrent.revisionNo>0&&targetCurrent.originalFilename?.toLowerCase().endsWith('.ats')&&versionLabel&&targetCurrent.atsSchemaVersion?.trim());
      const linkedPosts:AtsLinkedPost[]=point.posts.map((post:Row)=>{
        const config=configs.find((item:PostOperationalConfig)=>item.postId===post.postId);
        const linked=Boolean(config&&config.configStatus==='CONFIGURED'&&config.atsPackageId===targetCurrent.id&&coordinate(config.atsLocationX)&&coordinate(config.atsLocationY));
        return {location:linked?(config?.atsLocationLabel||'Ubicación en plano'):'Sin ubicación válida en el ATS vigente',code:post.postCode,status:post.state==='INACTIVE'?'INACTIVO':linked?'VINCULADO':'PENDIENTE'};
      });
      const patrolRows=protocols.flatMap((protocol:any)=>(Array.isArray(protocol?.patrols)?protocol.patrols:[]).map((patrol:any)=>({protocol,patrol})));
      const linkedPatrols:AtsLinkedPatrol[]=patrolRows.length?patrolRows.map(({protocol,patrol}:{protocol:any;patrol:any})=>({
        route:patrol.code||protocol.code||'Ruta sin código',
        patrol:patrol.name||'Patrulla sin nombre',
        status:protocol.status==='ACTIVO'&&Boolean(patrol.code||patrol.name)?'VINCULADA':'PENDIENTE',
      })): [{route:'Protocolos del Punto',patrol:'Sin patrullas configuradas',status:'PENDIENTE'}];
      const checkpointRows=patrolRows.flatMap(({protocol,patrol}:{protocol:any;patrol:any})=>(Array.isArray(patrol?.checkpoints)?patrol.checkpoints:[]).map((checkpoint:any)=>({protocol,patrol,checkpoint})));
      const checkpoints:AtsLinkedCheckpoint[]=checkpointRows.length?checkpointRows.map(({patrol,checkpoint}:{protocol:any;patrol:any;checkpoint:any})=>{
        const linked=Boolean((checkpoint.originMode==='ATS'||checkpoint.originMode==='MIXED')&&checkpoint.atsPackageId===targetCurrent.id&&coordinate(checkpoint.atsX)&&coordinate(checkpoint.atsY));
        return {code:checkpoint.code||'Hito sin código',kind:checkpoint.controlType||'Punto de control',linkedTo:linked?(patrol.code||'Patrulla'):'—',status:linked?'VINCULADO':'SIN_VINCULAR'};
      }): [{code:'HITOS',kind:'Punto de control',linkedTo:'—',status:'SIN_VINCULAR'}];
      const pendingPosts=linkedPosts.filter((row:AtsLinkedPost)=>row.status==='PENDIENTE');
      const pendingPatrols=linkedPatrols.filter((row:AtsLinkedPatrol)=>row.status==='PENDIENTE');
      const pendingCheckpoints=checkpoints.filter((row:AtsLinkedCheckpoint)=>row.status==='SIN_VINCULAR');
      const observations:string[]=[];
      if(!currentVersion)observations.push('El archivo vigente no tiene una versión de publicación válida o no está marcado como vigente.');
      if(pendingPosts.length)observations.push(`${formatNumber(pendingPosts.length)} Puesto${pendingPosts.length===1?'':'s'} sin ubicación válida en la versión ATS vigente: ${pendingPosts.map((row:AtsLinkedPost)=>row.code).join(', ')}.`);
      if(pendingPatrols.length)observations.push(`${formatNumber(pendingPatrols.length)} ruta${pendingPatrols.length===1?'':'s'} o Patrulla${pendingPatrols.length===1?'':'s'} sin vinculación activa.`);
      if(pendingCheckpoints.length)observations.push(`${formatNumber(pendingCheckpoints.length)} hito${pendingCheckpoints.length===1?'':'s'} sin coordenadas ATS vinculadas a la versión vigente.`);
      if(!observations.length)observations.push('El ATS vigente y sus vínculos operacionales están completos.');
      const checklist:AtsChecklistItem[]=[
        {label:'Archivo .ats cargado',status:targetCurrent.current?'complete':'blocked'},
        {label:'Versión vigente definida',status:currentVersion?'complete':'blocked'},
        {label:'Puestos vinculados',status:pendingPosts.length?'warning':'complete'},
        {label:'Patrullas base vinculadas',status:pendingPatrols.length?'warning':'complete'},
        {label:'Hitos validados',status:pendingCheckpoints.length?'blocked':'complete'},
        {label:'Sin conflictos pendientes',status:observations.length===1?'complete':'warning'},
      ];
      const snapshot:AtsSnapshot={
        fileName:targetCurrent.originalFilename,
        version:targetCurrent.publicationVersion??`r${targetCurrent.revisionNo}`,
        importedAt:targetCurrent.importedAt,
        importedAtLong:targetCurrent.importedAt,
        updatedAt:targetCurrent.importedAt,
        importedBy:targetCurrent.importedByUsername,
        identifier:targetCurrent.id,
        riskIndex:targetCurrent.riskIndex??0,
        state:'Vigente',
        coverage:Math.round((checklist.filter((item:AtsChecklistItem)=>item.status==='complete').length/checklist.length)*100),
        conflicts:observations.length===1?0:observations.length,
        linkedPosts,
        linkedPatrols,
        checkpoints,
        checklist,
        changes:{adds:0,modifies:0,removes:0},
        observations,
        history:[],
      };
      setValidatedSnapshot(snapshot);
      setValidationState({status:observations.length===1?'success':'warning',checkedAt:localDateTime(new Date().toISOString()),observations});
      if(!silent)setAtsNotice(observations.length===1?'Validación completada sin pendientes.':'Validación completada con pendientes de vinculación.');
    }catch(error){setAtsError(errorMessage(error))}finally{setValidating(false)}
  };
  const localDateTime=(value?:string|null)=>{
    if(!value)return '—';
    try{return new Intl.DateTimeFormat('es-EC',{dateStyle:'medium',timeStyle:'short',timeZone:'America/Guayaquil'}).format(new Date(value))}catch{return value}
  };
  const importedShort=current?localDateTime(current.importedAt):'—';
  const version=current?.publicationVersion??(current?`r${current.revisionNo}`:'—');
  const renderedSnapshot=validatedSnapshot??{
    fileName:'',version:'',importedAt:'',importedAtLong:'',updatedAt:'',importedBy:'',identifier:'',riskIndex:0,
    coverage:0,conflicts:0,state:'Vigente' as const,linkedPosts:[],linkedPatrols:[],checkpoints:[],checklist:[],changes:{adds:0,modifies:0,removes:0},observations:[],history:[],
  };
  const pendingLinks=renderedSnapshot.linkedPosts.filter((row:AtsLinkedPost)=>row.status==='PENDIENTE').length + renderedSnapshot.linkedPatrols.filter((row:AtsLinkedPatrol)=>row.status==='PENDIENTE').length + renderedSnapshot.checkpoints.filter((row:AtsLinkedCheckpoint)=>row.status==='SIN_VINCULAR').length;

  return <div className="services-v01 services-v02 ser-config-landing ats-page">
    <input ref={inputRef} type="file" accept=".ats,application/octet-stream" hidden onChange={event=>void onFileSelected(event.target.files?.[0])}/>
    <div className="ser-breadcrumbs"><button type="button" onClick={onBack}><ArrowLeft size={15}/>Volver a Configuración</button><span>/</span><small>ATS</small></div>

    <div className="ats-header">
      <div>
        <div className="ser-title-row"><h2>ATS</h2><span>Plano maestro del punto</span></div>
        <small>Importación y vinculación operacional · el archivo .ats se conserva íntegro y SGI materializa su plano para la configuración del Punto.</small>
      </div>
      <div className="ats-header-actions">
        <button type="button" className="ser-action ghost" onClick={()=>inputRef.current?.click()} disabled={uploading}><Download size={15}/>{uploading?'Importando…':current?'Reemplazar archivo':'Importar archivo'}</button>
        <button type="button" className="ser-action ghost" onClick={scrollToHistory} disabled={!history.length} aria-controls="ats-history-section"><History size={15}/>Ver historial</button>
        <button type="button" className="ser-action primary" onClick={()=>void validateLinks()} disabled={!current||validating}><ShieldCheck size={15}/>{validating?'Validando…':'Validar vínculos'}</button>
      </div>
    </div>

    <div className="ats-context-bar panel">
      <div><span>Compañía</span><strong>{point.companyName}</strong></div>
      <div><span>Servicio</span><strong>{point.serviceName}</strong></div>
      <div><span>Cliente</span><strong>{point.clientName}</strong></div>
      <div><span>Estado</span><strong>{stateLabel(point.state)}</strong></div>
      <div><span>Última actualización ATS</span><strong>{current?localDateTime(current.importedAt):'Sin archivo importado'}</strong></div>
    </div>

    {atsError&&<div className="ser-error"><AlertTriangle size={16}/><span>{atsError}</span></div>}
    {atsNotice&&<div className="posts-notice"><Info size={15}/><span>{atsNotice}</span></div>}
    {validationState&&<div className={`ats-validation-banner ${validationState.status}`}><div><ShieldCheck size={16}/><strong>Validación ejecutada · {validationState.checkedAt}</strong></div><ul>{validationState.observations.map((item:string)=><li key={item}>{item}</li>)}</ul></div>}

    {!current&&!loadingAts?<section className="ser-table-card ats-upload-empty">
      <div className="ats-upload-empty-icon"><MapIcon size={28}/></div>
      <h3>Este Punto todavía no tiene un archivo .ats</h3>
      <p>Importa la publicación ATS del Punto. SGI validará el paquete, leerá su manifiesto y cargará automáticamente el plano incluido.</p>
      <button type="button" className="ser-action primary" onClick={()=>inputRef.current?.click()} disabled={uploading}><Download size={15}/>{uploading?'Importando…':'Seleccionar archivo .ats'}</button>
      <small>Formatos de plano admitidos dentro del paquete: PNG, JPEG y WebP · tamaño máximo del archivo .ats: 20 MB.</small>
    </section>:current&&<>
      <div className="ser-kpis ats-kpis">
        <article><span className="ser-kpi-icon blue"><FileText/></span><div><small>Archivo vigente</small><strong className="ats-kpi-value ats-kpi-file">{current.originalFilename}</strong><em>paquete .ats importado</em></div></article>
        <article><span className="ser-kpi-icon blue"><MapIcon/></span><div><small>Versión publicada</small><strong className="ats-kpi-value">{version}</strong><em>revisión SGI {current.revisionNo}</em></div></article>
        <article><span className="ser-kpi-icon blue"><History/></span><div><small>Última importación</small><strong className="ats-kpi-value ats-kpi-time">{importedShort}</strong><em>por {current.importedByUsername}</em></div></article>
        <article><span className="ser-kpi-icon green"><Link2/></span><div><small>Cobertura de vinculación</small><strong className="ats-kpi-value">{validatedSnapshot?formatPercent(renderedSnapshot.coverage):'—'}</strong><em>{validatedSnapshot?`${formatNumber(pendingLinks)} vínculos pendientes`:'Validando vínculos reales…'}</em></div></article>
        <article><span className="ser-kpi-icon red"><AlertTriangle/></span><div><small>Conflictos</small><strong className="ats-kpi-value">{validatedSnapshot?formatNumber(renderedSnapshot.conflicts):'—'}</strong><em>{validatedSnapshot?'requieren revisión':'Pendiente de validación'}</em></div></article>
        <article><span className="ser-kpi-icon green"><ShieldCheck/></span><div><small>Estado</small><strong className="ats-kpi-value">Vigente</strong><em>publicación ATS: {current.publicationStatus??'—'}</em></div></article>
        <article><span className="ser-kpi-icon blue"><BarChart3/></span><div><small>Índice de Riesgo de Punto</small><strong className="ats-kpi-value">{current.riskIndex==null?'—':formatOneDecimal(current.riskIndex)}</strong><em>{current.riskIndex==null?'no informado por este archivo .ats':'importado del archivo .ats'}</em></div></article>
      </div>

      <section className="ser-table-card ats-file-card">
        <header><div><h3>Archivo vigente</h3><span>El archivo se importa y versiona; no se edita dentro de SGI.</span></div><div className="ats-file-actions"><button type="button" onClick={()=>document.querySelector('.ats-real-plan')?.scrollIntoView({behavior:'smooth',block:'center'})}><Eye size={15}/>Visualizar</button><button type="button" onClick={()=>void downloadCurrent()}><Download size={15}/>Descargar</button><button type="button" onClick={()=>inputRef.current?.click()}><RefreshCcw size={15}/>Reemplazar versión</button></div></header>
        <div className="ats-file-meta">
          <div className="ats-meta-item"><span>Archivo</span><strong>{current.originalFilename}</strong></div>
          <div className="ats-meta-item"><span>Versión</span><strong>{version}</strong></div>
          <div className="ats-meta-item"><span>Importado por</span><strong>{current.importedByUsername}</strong></div>
          <div className="ats-meta-item"><span>Fecha de importación</span><strong>{localDateTime(current.importedAt)}</strong></div>
          <div className="ats-meta-item"><span>Punto ATS de origen</span><strong>{current.sourcePtoName??current.sourcePtoCode??'—'}</strong></div>
          <div className="ats-meta-item"><span>Esquema ATS</span><strong>{current.atsSchemaVersion??'—'}</strong></div>
        </div>
      </section>

      <div className="ats-main-grid">
        <div className="ats-left-column">
          <section className="ser-table-card ats-viewer-card">
            <header><div><h3>Visor del plano</h3><span>{current.planLevelName??'Plano principal'} · {current.planOriginalFilename??'imagen incluida en .ats'}</span></div><div className="ats-map-tools"><button type="button" onClick={()=>setZoom(value=>Math.min(3,Number((value+.2).toFixed(1))))}><Plus size={14}/></button><button type="button" onClick={()=>setZoom(value=>Math.max(.4,Number((value-.2).toFixed(1))))}><Minus size={14}/></button><button type="button" onClick={()=>setZoom(1)}><MapPin size={14}/>Ajustar</button><button type="button" disabled><Layers3 size={14}/>Capas</button></div></header>
            <div className="ats-viewer-wrap ats-real-viewer">{planUrl?<div className="ats-real-plan-scroll"><img className="ats-real-plan" src={planUrl} alt={`Plano ATS de ${point.pointName}`} style={{width:`${zoom*100}%`}}/></div>:<div className="ser-loading">Cargando plano…</div>}</div>
          </section>

          <section id="ats-history-section" ref={historySectionRef} tabIndex={-1} className="ser-table-card ats-history-card">
            <header><div><h3>Historial ATS</h3><span>Cada reemplazo conserva la versión anterior del archivo importado.</span></div></header>
            <div className="ser-table-wrap"><DataTable caption="Historial ATS" className="ser-table ats-history-table"
              rows={history} getRowId={row => row.id}
              emptyMessage="No hay revisiones del ATS."
              columns={[
                {id: "revision", header: "Revisión SGI", cell: row => <>r{row.revisionNo}</>},
                {id: "file", header: "Archivo", cell: row => row.originalFilename},
                {id: "version", header: "Versión ATS", cell: row => row.publicationVersion??'—'},
                {id: "imported", header: "Importado", cell: row => localDateTime(row.importedAt)},
                {id: "user", header: "Usuario", cell: row => row.importedByUsername},
                {id: "status", header: "Estado", cell: row => <span className={`ats-inline-state ${row.current?'good':'neutral'}`}>{row.current?'Vigente':'Reemplazada'}</span>}
              ]}/></div>
          </section>
        </div>

        <div className="ats-right-column">
          <section className="ser-table-card ats-link-card">
            <header><div><h3>Vinculación operacional</h3><span>Relación entre el plano y la configuración del punto</span></div></header>
            <div className="ats-link-sections">
              <div><h4>Puestos vinculados</h4><DataTable caption="Puestos vinculados" className="ats-mini-table"
                rows={renderedSnapshot.linkedPosts} getRowId={row => `${row.location}-${row.code}`}
                emptyMessage="Sin resultados"
                loadingMessage={validating?'Validando vínculos…':undefined}
                columns={[
                  {id: "location", header: "Ubicación", cell: row => row.location},
                  {id: "code", header: "Código", cell: row => row.code},
                  {id: "status", header: "Estado", cell: row => <span className={`ats-inline-state ${atsRowStatusClass(row.status)}`}>{row.status==='VINCULADO'?'Vinculado':row.status==='INACTIVO'?'Inactivo':'Pendiente'}</span>}
                ]}/></div>
              <div><h4>Patrullas vinculadas</h4><DataTable caption="Patrullas vinculadas" className="ats-mini-table"
                rows={renderedSnapshot.linkedPatrols} getRowId={row => row.route}
                emptyMessage="Sin resultados"
                loadingMessage={validating?'Validando vínculos…':undefined}
                columns={[
                  {id: "route", header: "Ruta", cell: row => row.route},
                  {id: "patrol", header: "Patrulla", cell: row => row.patrol},
                  {id: "status", header: "Estado", cell: row => <span className={`ats-inline-state ${atsRowStatusClass(row.status)}`}>{row.status==='VINCULADA'?'Vinculada':'Pendiente'}</span>}
                ]}/></div>
              <div><h4>Hitos / puntos de control</h4><DataTable caption="Hitos y puntos de control" className="ats-mini-table"
                rows={renderedSnapshot.checkpoints} getRowId={row => row.code}
                emptyMessage="Sin resultados"
                loadingMessage={validating?'Validando vínculos…':undefined}
                columns={[
                  {id: "code", header: "Código", cell: row => row.code},
                  {id: "type", header: "Tipo", cell: row => row.kind},
                  {id: "link", header: "Vinculado a", cell: row => <span className={`ats-inline-state ${atsRowStatusClass(row.status)}`}>{row.status==='SIN_VINCULAR'?'Sin vincular':row.linkedTo}</span>}
                ]}/></div>
            </div>
          </section>
          <section className="ser-table-card ats-checklist-card"><header><div><h3>Lista de verificación ATS</h3><span>Control mínimo para dar el módulo por completo</span></div></header><div className="ats-checklist">{renderedSnapshot.checklist.length?renderedSnapshot.checklist.map((item:AtsChecklistItem)=><div key={item.label} className="ats-check-row"><span>{item.label}</span><span className={statusPillClass(item.status)}>{statusLabel(item.status)}</span></div>):<div className="ats-check-empty">Validando información real del Punto…</div>}</div></section>
        </div>
      </div>
    </>}
    {loadingAts&&<div className="ser-loading">Cargando configuración ATS…</div>}
  </div>
}

function PostLocationMap({planUrl,x,y,onSelect}:{planUrl:string;x?:number|null;y?:number|null;onSelect:(x:number,y:number)=>void}){
  const [expanded,setExpanded]=useState(false);
  const hasSelection=x!=null&&y!=null;
  if(!planUrl){
    return <div className="post-map-picker post-map-picker-empty"><div className="post-map-empty"><MapIcon size={26}/><strong>Plano ATS no disponible</strong><span>Importe primero un archivo .ats desde Configuración → ATS para seleccionar la ubicación del Puesto.</span></div></div>;
  }
  const choose=(event:ReactMouseEvent<HTMLDivElement>)=>{
    const image=event.currentTarget.querySelector('img');
    if(!image)return;
    const rect=image.getBoundingClientRect();
    if(event.clientX<rect.left||event.clientX>rect.right||event.clientY<rect.top||event.clientY>rect.bottom)return;
    const nx=Math.max(0,Math.min(1,(event.clientX-rect.left)/rect.width));
    const ny=Math.max(0,Math.min(1,(event.clientY-rect.top)/rect.height));
    onSelect(Number(nx.toFixed(6)),Number(ny.toFixed(6)));
  };
  return <div className="post-map-picker">
    <div className="post-map-expand-row"><button type="button" onClick={()=>setExpanded(true)}><MapIcon size={14}/>Expandir plano</button></div>
    {expanded&&<PatrolPlanPicker title="Ubicación del puesto en plano ATS" planUrl={planUrl} checkpoints={hasSelection?[{id:'puesto',code:'Puesto',atsX:x,atsY:y}]:[]} selectedId={hasSelection?'puesto':undefined} error="" onCancel={()=>setExpanded(false)} onConfirm={async(nx,ny)=>{onSelect(Number(nx.toFixed(6)),Number(ny.toFixed(6)));setExpanded(false)}}/>}
    <div className="post-map-real-surface" onClick={choose} role="button" tabIndex={0} aria-label="Seleccione la ubicación del Puesto sobre el plano ATS">
      <img src={planUrl} alt="Plano ATS del Punto" draggable={false}/>
      {hasSelection&&<span className="post-map-real-pin" style={{left:`${x!*100}%`,top:`${y!*100}%`}}><MapPin size={18}/></span>}
      <span className="post-map-click-hint">Haga clic sobre el plano</span>
    </div>
    <div className={`post-map-selection ${hasSelection?'selected':''}`}><MapPin size={14}/><span>{hasSelection?`Ubicación seleccionada · X ${formatOneDecimal(x!*100)}% · Y ${formatOneDecimal(y!*100)}%`:'Seleccione en el plano la ubicación del puesto'}</span></div>
  </div>;
}

function PostsPage({point,onBack}:{point:PointRow;onBack:()=>void}){
  const physicalPosts=useMemo(()=>point.posts.filter((post:Row)=>post.securityDomain!=='ELECTRONIC'),[point.posts]);
  const canEditVisualRule=['presidente','ggeneral','dlatam','don','dnacional','dzonal'].includes(getUser());
  const canEditVisualThreshold=['presidente','ggeneral','don','dnacional'].includes(getUser());
  const [configs,setConfigs]=useState<PostOperationalConfig[]>([]);
  const [commercialWeek,setCommercialWeek]=useState<CommercialWeek|null>(null);
  const [atsPackage,setAtsPackage]=useState<AtsPackageDto|null>(null);
  const [atsPlanUrl,setAtsPlanUrl]=useState('');
  const atsPlanObjectUrlRef=useRef('');
  const [selectedPostId,setSelectedPostId]=useState(physicalPosts[0]?.postId??'');
  const [draft,setDraft]=useState<PostOperationalConfig|null>(null);
  const [loading,setLoading]=useState(true);
  const [saving,setSaving]=useState(false);
  const [notice,setNotice]=useState('');
  const [pageError,setPageError]=useState('');
  const [searchPost,setSearchPost]=useState('');
  const [photos,setPhotos]=useState<PostStandardPhoto[]>([]);
  const [photoRevision,setPhotoRevision]=useState(0);
  const [photoLoading,setPhotoLoading]=useState(false);
  const [visualRule,setVisualRule]=useState<PostVisualRule|null>(null);
  const [visualRuleHistory,setVisualRuleHistory]=useState<PostVisualRuleHistory[]>([]);
  const [visualRuleBusy,setVisualRuleBusy]=useState(false);
  const [visualRuleStatus,setVisualRuleStatus]=useState<{kind:'error'|'success';text:string}|null>(null);
  const [photoBusy,setPhotoBusy]=useState(false);
  const photoInputRef=useRef<HTMLInputElement>(null);

  const setPlanObjectUrl=(url:string)=>{
    if(atsPlanObjectUrlRef.current)URL.revokeObjectURL(atsPlanObjectUrlRef.current);
    atsPlanObjectUrlRef.current=url;
    setAtsPlanUrl(url);
  };
  const load=async()=>{
    setLoading(true);setPageError('');
    try{
      const [configRows,pkg]=await Promise.all([api.postConfigurations(point.pointId),api.atsCurrent(point.pointId)]) as [PostOperationalConfig[],AtsPackageDto|null];
      setConfigs(configRows);
      setAtsPackage(pkg);
      if(pkg){const blob=await api.atsPlan(point.pointId) as Blob;setPlanObjectUrl(URL.createObjectURL(blob))}else setPlanObjectUrl('');
      if(point.companyId){
        const week=await api.assignmentWeek(point.companyId,currentMondayIso(),point.pointId) as CommercialWeek;
        setCommercialWeek(week);
      }
    }catch(error){setPageError(errorMessage(error))}finally{setLoading(false)}
  };
  useEffect(()=>{void load();return()=>{if(atsPlanObjectUrlRef.current)URL.revokeObjectURL(atsPlanObjectUrlRef.current)}},[point.pointId]);

  useEffect(()=>{
    if(loading)return;
    const config=configs.find((item:PostOperationalConfig)=>item.postId===selectedPostId);
    if(config){setDraft(previous=>previous?.postId===selectedPostId?{...previous,standardImageId:config.standardImageId,standardImageName:config.standardImageName}:{...config,skills:{...config.skills}});return}
    const row=physicalPosts.find((item:Row)=>item.postId===selectedPostId);
    if(row){
      const type:PostOperationalConfig['postType']=row.postName.toLowerCase().includes('acceso')?'CAA':row.postName.toLowerCase().includes('perímetro')?'PAT':'VIG';
      setDraft({postId:row.postId,postType:type,description:'',atsLocationKey:'',atsLocationLabel:'',atsPackageId:null,atsLocationX:null,atsLocationY:null,skills:{...POST_TEMPLATES[type]},adjustmentJustification:'',configStatus:'DRAFT'});
    }
  },[configs,selectedPostId,physicalPosts,loading]);

  useEffect(()=>{
    let active=true;
    const urls:string[]=[];
    setPhotos([]);
    setPhotoLoading(!!selectedPostId);
    if(selectedPostId)void (async()=>{
      try{
        const images=await api.postStandardImages(selectedPostId);
        const loaded=await Promise.all(images.map(async image=>{
          const blob=await api.postStandardImage(selectedPostId,image.id) as Blob;
          const url=URL.createObjectURL(blob);
          if(active)urls.push(url);else URL.revokeObjectURL(url);
          return {...image,url};
        }));
        if(active)setPhotos(loaded);
      }catch(error){if(active)setPageError(errorMessage(error))}
      finally{if(active)setPhotoLoading(false)}
    })();
    return()=>{active=false;urls.forEach(url=>URL.revokeObjectURL(url))};
  },[selectedPostId,photoRevision]);

  useEffect(()=>{
    let active=true;
    setVisualRule(null);
    setVisualRuleHistory([]);
    setVisualRuleStatus(null);
    if(selectedPostId)void Promise.all([
      api.postVisualRule(selectedPostId),
      canEditVisualRule?api.postVisualRuleHistory(selectedPostId):Promise.resolve([]),
    ]).then(([rule,history])=>{if(active){setVisualRule(rule);setVisualRuleHistory(history)}})
      .catch(error=>{if(active)setPageError(errorMessage(error))});
    return()=>{active=false};
  },[selectedPostId,canEditVisualRule]);

  const postRows=useMemo(()=>{
    const names=new Map(configs.map(config=>[config.postId,config.postName]));
    return physicalPosts.map((post:Row)=>names.get(post.postId)?{...post,postName:names.get(post.postId)!}:post);
  },[physicalPosts,configs]);
  const filteredPosts=useMemo(()=>{
    const q=searchPost.trim().toLowerCase();
    return postRows.filter((post:Row)=>!q||post.postCode.toLowerCase().includes(q)||post.postName.toLowerCase().includes(q));
  },[postRows,searchPost]);
  const selectedRow=postRows.find((post:Row)=>post.postId===selectedPostId)??postRows[0];
  const selectedInactive=selectedRow?.state==='INACTIVE';
  const commercialPost=commercialWeek?.posts?.find((post:CommercialPost)=>post.id===selectedPostId);
  const postShifts=(commercialWeek?.shifts??[]).filter((shift:CommercialShift)=>shift.postId===selectedPostId);
  const shiftNames=Array.from(new Set(postShifts.map(displayedShiftName))).join(' / ')||'—';
  const weeklyHours=Math.round(postShifts.reduce((sum:number,shift:CommercialShift)=>sum+hoursBetween(shift.startsAt,shift.endsAt),0));
  const isConfigCurrent=(config:PostOperationalConfig)=>config.configStatus==='CONFIGURED'&&(!atsPackage||(config.atsLocationX!=null&&config.atsLocationY!=null&&config.atsPackageId===atsPackage.id));
  const inactiveCount=physicalPosts.filter((post:Row)=>post.state==='INACTIVE').length;
  const activePostIds=new Set(physicalPosts.filter((post:Row)=>post.state!=='INACTIVE').map((post:Row)=>post.postId));
  const configuredCount=configs.filter((config:PostOperationalConfig)=>activePostIds.has(config.postId)&&isConfigCurrent(config)).length;
  const pendingCount=Math.max(0,physicalPosts.length-configuredCount-inactiveCount);
  const tierMax=highestTier(physicalPosts);
  const currentTotal=draft?skillTotal(draft.skills):0;
  const currentRuleError=draft?skillRuleError(draft.skills):'';
  const template=draft?POST_TEMPLATES[draft.postType]:POST_TEMPLATES.VIG;
  const adjusted=draft?!skillsEqual(draft.skills,template):false;
  const hasPlanLocation=!!draft&&(atsPackage?(draft.atsLocationX!=null&&draft.atsLocationY!=null&&draft.atsPackageId===atsPackage.id):!!draft.atsLocationKey);
  /** Toma la ubicación actual del dispositivo como ubicación GPS del puesto (se guarda con «Guardar configuración»). */
  const capturePostGps=()=>{
    if(!draft)return;
    if(!navigator.geolocation){setPageError('Este dispositivo no ofrece geolocalización. Escriba la latitud y la longitud.');return}
    setNotice('Capturando GPS actual…');
    navigator.geolocation.getCurrentPosition(pos=>{setDraft(d=>d&&{...d,latitude:Number(pos.coords.latitude.toFixed(6)),longitude:Number(pos.coords.longitude.toFixed(6))});setNotice('GPS capturado. Pulse «Guardar configuración» para guardarlo.')},
      err=>setPageError(`No se pudo capturar GPS: ${err.message}`),{enableHighAccuracy:true,timeout:15000,maximumAge:0});
  };
  const postValidationMessages=(status:'DRAFT'|'CONFIGURED')=>{
    if(!draft)return [] as string[];
    const messages:string[]=[];
    if(status==='CONFIGURED'&&!draft.description.trim())messages.push('Ingrese la descripción operacional del Puesto.');
    if(status==='CONFIGURED'&&!hasPlanLocation)messages.push('Seleccione la ubicación del Puesto directamente en el plano ATS.');
    if(currentRuleError)messages.push(currentRuleError);
    if(adjusted&&!draft.adjustmentJustification?.trim())messages.push('Ingrese una justificación para los ajustes de habilidades.');
    const la=draft.latitude??null,lo=draft.longitude??null;
    if((la==null)!==(lo==null))messages.push('Ingrese latitud y longitud del Puesto, o deje ambas vacías.');
    else if(la!=null&&lo!=null&&(Number.isNaN(la)||Number.isNaN(lo)||la<-90||la>90||lo<-180||lo>180))messages.push('Coordenadas GPS del Puesto fuera de rango: latitud entre -90 y 90, longitud entre -180 y 180.');
    return messages;
  };

  const selectType=(type:PostOperationalConfig['postType'])=>{
    if(!draft)return;
    setDraft({...draft,postType:type,skills:{...POST_TEMPLATES[type]},adjustmentJustification:''});
    setNotice(`Se aplicó la plantilla sugerida para ${type}. Puede ajustarla respetando la economía de puntos.`);
  };
  const changeSkill=(key:SkillKey,value:number)=>{
    if(!draft)return;
    const next={...draft.skills,[key]:value};
    const error=skillRuleError(next);
    if(error){setNotice(error);return}
    setDraft({...draft,skills:next});
    setNotice('');
  };
  const save=async(status:'DRAFT'|'CONFIGURED')=>{
    if(!draft)return;
    const validationMessages=postValidationMessages(status);
    if(validationMessages.length){
      setPageError(validationMessages.join(' '));
      return;
    }
    setSaving(true);setPageError('');setNotice('');
    try{
      const saved=await api.savePostConfiguration(draft.postId,{...draft,configStatus:status}) as PostOperationalConfig;
      setConfigs(previous=>{
        const exists=previous.some((item:PostOperationalConfig)=>item.postId===saved.postId);
        return exists?previous.map((item:PostOperationalConfig)=>item.postId===saved.postId?saved:item):[...previous,saved];
      });
      setDraft({...saved,skills:{...saved.skills}});
      setNotice(status==='CONFIGURED'?'Configuración del puesto guardada correctamente.':'Borrador guardado correctamente.');
    }catch(error){setPageError(errorMessage(error))}finally{setSaving(false)}
  };

  const uploadPhoto=async(file:File)=>{
    if(!draft)return;
    if(photos.length>=3){setPageError('El puesto admite máximo 3 fotos estándar.');return}
    if(!['image/jpeg','image/png','image/webp'].includes(file.type)){setPageError('Seleccione una imagen JPG, PNG o WebP.');return}
    if(file.size>5*1024*1024){setPageError('La foto estándar no puede superar 5 MB.');return}
    setPhotoBusy(true);setPageError('');setNotice('');
    try{
      await api.uploadPostStandardImage(draft.postId,file);
      setPhotoRevision(value=>value+1);
      setNotice('Foto estándar guardada.');
    }catch(error){setPageError(errorMessage(error))}finally{setPhotoBusy(false);if(photoInputRef.current)photoInputRef.current.value=''}
  };
  const savePhotoMetadata=async(photo:PostStandardPhoto)=>{
    if(!draft)return;
    const title=photo.title?.trim()??'',detail=photo.detail?.trim()??'';
    if(!title||!detail){setPageError('Ingrese título y detalle para la foto estándar.');return}
    if(title.length>120||detail.length>500){setPageError('El título admite 120 caracteres y el detalle 500.');return}
    setPhotoBusy(true);setPageError('');setNotice('');
    try{
      const saved=await api.updatePostStandardImageMetadata(draft.postId,photo.id,{title,detail});
      setPhotos(current=>current.map(item=>item.id===photo.id?{...item,title:saved.title,detail:saved.detail}:item));
      setNotice(`Datos de la foto ${photo.position} guardados.`);
    }catch(error){setPageError(errorMessage(error))}finally{setPhotoBusy(false)}
  };
  const removePhoto=async(imageId:string)=>{
    if(!draft)return;
    setPhotoBusy(true);setPageError('');
    try{
      await api.deletePostStandardImage(draft.postId,imageId);
      setPhotoRevision(value=>value+1);
      setNotice('Foto estándar eliminada.');
    }catch(error){setPageError(errorMessage(error))}finally{setPhotoBusy(false)}
  };

  const visualRuleThresholdError=visualRule?.thresholdValue!=null&&(!Number.isFinite(visualRule.thresholdValue)||visualRule.thresholdValue<0||visualRule.thresholdValue>1);
  const visualRuleMonthsError=visualRule?.historicalPresentationMonths!=null&&(!Number.isInteger(visualRule.historicalPresentationMonths)||visualRule.historicalPresentationMonths<1||visualRule.historicalPresentationMonths>120);
  const saveVisualRule=async()=>{
    if(!selectedPostId||!visualRule||!canEditVisualRule)return;
    if(visualRuleThresholdError||visualRuleMonthsError){
      setVisualRuleStatus({kind:'error',text:'Corrige los campos señalados antes de guardar la regla visual.'});
      return;
    }
    setVisualRuleBusy(true);setPageError('');setNotice('');
    setVisualRuleStatus(null);
    try{
      const saved=await api.savePostVisualRule(selectedPostId,{
        thresholdValue:visualRule.thresholdValue,
        referenceImageCount:visualRule.referenceImageCount,
        historicalPresentationMonths:visualRule.historicalPresentationMonths,
      }) as PostVisualRule;
      setVisualRule(saved);
      setVisualRuleStatus({kind:'success',text:'Regla visual guardada en la base de datos.'});
      try{setVisualRuleHistory(await api.postVisualRuleHistory(selectedPostId))}
      catch{setVisualRuleStatus({kind:'success',text:'Regla visual guardada. No se pudo actualizar el historial; recarga la página para verlo.'})}
    }catch(error){setVisualRuleStatus({kind:'error',text:`No se guardó la regla visual: ${errorMessage(error)}`})}finally{setVisualRuleBusy(false)}
  };

  if(!selectedRow){return <div className="services-v01 nov-page cj-pilot srv-page post-pilot"><div className="ser-empty">Este punto no tiene puestos recibidos desde SIC: Comercial.</div></div>}

  return <div className="services-v01 services-v02 posts-page nov-page cj-pilot srv-page post-pilot">
    <div className="ser-breadcrumbs"><button type="button" onClick={onBack}><ArrowLeft size={15}/>Volver a Configuración</button><span>/</span><small>Puestos</small></div>
    <div className="posts-header">
      <div><div className="ser-title-row"><h2>Puestos</h2><span>Configuración operacional del punto</span></div><small>Los datos contractuales se reciben desde SIC: Comercial; SGI agrega únicamente la configuración operacional.</small></div>
      <button type="button" className="ser-refresh" onClick={()=>void load()} disabled={loading}><RefreshCcw size={15}/>{loading?'Actualizando…':'Actualizar'}</button>
    </div>

    <div className="posts-context panel">
      <div><span>Compañía</span><strong>{point.companyName}</strong></div>
      <div><span>Servicio</span><strong>{point.serviceName}</strong></div>
      <div><span>Cliente</span><strong>{point.clientName}</strong></div>
      <div><span>Punto</span><strong>{point.pointName}</strong></div>
      <div><span>Última actualización</span><strong>10 sept 2026</strong></div>
    </div>

    <div className="cj-pilot__kpis">
      <article><span className="ser-kpi-icon blue"><ShieldCheck/></span><div><small>Puestos SIC: Comercial</small><strong>{formatNumber(physicalPosts.length)}</strong><em>total de puestos recibidos</em></div></article>
      <article><span className="ser-kpi-icon green"><ShieldCheck/></span><div><small>Configurados</small><strong>{formatNumber(configuredCount)}</strong><em>{formatPercent(physicalPosts.length?Math.round(configuredCount/physicalPosts.length*100):0)} del total</em></div></article>
      <article><span className="ser-kpi-icon red"><AlertTriangle/></span><div><small>Pendientes</small><strong>{formatNumber(pendingCount)}</strong><em>requieren configuración</em></div></article>
      <article><span className="ser-kpi-icon blue"><BarChart3/></span><div><small>TIER máximo</small><strong>{tierMax}</strong><em>en este punto</em></div></article>
      <article><span className="ser-kpi-icon green"><Link2/></span><div><small>Sincronización SIC: Comercial</small><strong>Vigente</strong><em>datos contractuales actualizados</em></div></article>
    </div>

    {pageError&&<div className="ser-error"><AlertTriangle size={16}/><span>{pageError}</span></div>}
    {notice&&<div className="posts-notice"><Info size={15}/><span>{notice}</span></div>}

    <div className="posts-workspace">
      <aside className="ser-table-card posts-list-panel">
        <header><div><h3>Puestos del punto</h3><span>Listado recibido desde SIC: Comercial</span></div></header>
        <div className="posts-list-search nov-main-search"><Search size={15}/><input value={searchPost} onChange={event=>setSearchPost(event.target.value)} placeholder="Buscar puesto por código o nombre…"/></div>
        <div className="posts-list">{filteredPosts.map((post:Row)=>{
          const config=configs.find((item:PostOperationalConfig)=>item.postId===post.postId);
          const complete=!!config&&isConfigCurrent(config);
          const inactive=post.state==='INACTIVE';
          return <button type="button" key={post.postId} className={selectedPostId===post.postId?'selected':''} onClick={()=>{setSelectedPostId(post.postId);setNotice('');setPageError('')}}>
            <span className="posts-list-icon"><ShieldCheck size={17}/></span>
            <span className="posts-list-copy"><strong>{post.postCode}</strong><small>{post.postName}</small></span>
            <span className="posts-list-tier">TIER {post.tier}</span>
            <span className={`posts-config-state ${inactive?'inactive':complete?'complete':'pending'}`}>{inactive?'Inactivo':complete?'Completo':'Pendiente'}</span>
          </button>;
        })}</div>
      </aside>

      <div className="posts-detail-card">
        <div className="posts-detail-head"><div><span className="posts-detail-icon"><ShieldCheck size={19}/></span><div><h3>{selectedRow.postCode}</h3><span>{selectedRow.postName}</span></div></div><div><span className={`posts-config-state ${selectedInactive?'inactive':draft&&isConfigCurrent(draft)?'complete':'pending'}`}>{selectedInactive?'Inactivo':draft&&isConfigCurrent(draft)?'Completo':'Pendiente'}</span><small>TIER {selectedRow.tier}</small></div></div>

        <div className="posts-top-grid">
          <section className="posts-section posts-commercial">
            <header><div><h4>A. Datos recibidos desde SIC: Comercial</h4><Info size={14}/></div><span>Solo lectura · administrado por SIC: Comercial</span></header>
            <div className="posts-readonly-grid">
              <div><span>Código</span><strong>{selectedRow.postCode}</strong></div>
              <div><span>Nombre</span><strong>{selectedRow.postName}</strong></div>
              <div><span>TIER</span><strong>{commercialPost?.tier??selectedRow.tier}</strong></div>
              <div><span>Formato</span><strong>{commercialPost?.format??'—'}</strong></div>
              <div><span>Rotación</span><strong>{commercialPost?.rotationCode??'—'}</strong></div>
              <div><span>Turnos</span><strong>{shiftNames}</strong></div>
              <div><span>Horas requeridas</span><strong>{weeklyHours?`${weeklyHours} h/semana`:'—'}</strong></div>
              <div><span>Estado SIC</span><strong className={`post-commercial-state ${selectedInactive?'inactive':'active'}`}>{selectedInactive?'Inactivo':'Activo'}</strong></div>
            </div>
          </section>

          <section className="posts-section posts-sgi-config">
            <header><h4>B. Configuración SGI</h4></header>
            {draft&&<div className="posts-config-form">
              <div className="posts-config-fields">
              <label><span>Tipo de Puesto</span><SearchableSelect className="nov-field" ariaLabel="Tipo de Puesto" showSearch={false} value={draft.postType} onChange={value=>selectType(value as PostOperationalConfig['postType'])} options={[{value:'CAA',label:'CAA'},{value:'PAT',label:'PAT'},{value:'VIG',label:'VIG'},{value:'MIX',label:'MIX'}]}/></label>
              <label className={`posts-description ${!draft.description.trim()?'posts-invalid-field':''}`}><span>Descripción *</span><textarea aria-invalid={!draft.description.trim()} value={draft.description} maxLength={600} onChange={event=>setDraft({...draft,description:event.target.value})} placeholder="Describe brevemente la función operacional del puesto…"/>{!draft.description.trim()&&<small className="posts-field-error">Ingrese la descripción operacional del Puesto.</small>}</label>
              <div className="posts-config-status"><span>Estado de configuración</span><b className={isConfigCurrent(draft)?'complete':'pending'}>{isConfigCurrent(draft)?'Completo':'Pendiente'}</b></div>
              </div>
              <div className={`posts-map-field ${!hasPlanLocation?'posts-invalid-field':''}`}><div className="posts-map-title"><div><strong>Ubicación en el plano *</strong><span>{atsPackage?'Seleccione directamente en el plano importado desde el archivo .ats.':'No existe un archivo .ats vigente para este Punto.'}</span></div><Info size={14}/></div><PostLocationMap planUrl={atsPlanUrl} x={draft.atsLocationX} y={draft.atsLocationY} onSelect={(x:number,y:number)=>setDraft({...draft,atsPackageId:atsPackage?.id??null,atsLocationX:x,atsLocationY:y,atsLocationKey:'XY',atsLocationLabel:`Ubicación en plano (${(x*100).toFixed(1)}%, ${(y*100).toFixed(1)}%)`})}/>{!hasPlanLocation&&<small className="posts-field-error">Seleccione la ubicación del Puesto directamente en el plano ATS.</small>}</div>
            </div>}
          </section>
        </div>

        {draft&&<div className="posts-lower-grid">
          <section className="posts-section posts-skills-section">
            <header><div><h4>C. Habilidades requeridas</h4><span>Defina el nivel mínimo requerido para ocupar este puesto.</span></div></header>
            <div className="posts-skills-layout">
              <div className="posts-skill-list">
                <div className="posts-skill-head"><span>#</span><span>Habilidad</span><span>Nivel requerido</span></div>
                {SKILLS.map((skill,index:number)=>{
                  const value=draft.skills[skill.key];
                  return <div className="posts-skill-row" key={skill.key}>
                    <span>{index+1}</span><strong>{skill.label}</strong>
                    <div className="gamified-slider"><div className="gamified-slider-labels">{[1,2,3,4,5].map(level=><span key={level}>{level}</span>)}</div><input aria-label={`${skill.label}: ${value}`} type="range" min="1" max="5" step="1" value={value} style={{'--slider-progress':`${((value-1)/4)*100}%`} as CSSProperties} onChange={event=>changeSkill(skill.key,Number(event.target.value))}/><b style={{left:`calc(${((value-1)/4)*100}% - ${((value-1)/4)*18}px)`}}>{value}</b></div>
                  </div>;
                })}
              </div>
              <aside className="posts-skill-rules">
                <div className={`posts-total ${currentTotal>22?'bad':''}`}><span>Σ</span><div><strong>Total actual: {currentTotal} / 22</strong><small>Puntos asignados en habilidades</small></div></div>
                <div className="posts-rules-box"><strong>Reglas institucionales</strong><ul><li>Mínimo 1 punto por habilidad</li><li>Máximo 1 habilidad con 5 puntos</li><li>Máximo 2 habilidades con 4 puntos</li><li>Suma máxima total: 22 puntos</li></ul></div>
                <div className="posts-template-note"><Info size={15}/><span>Plantilla sugerida por tipo de puesto, ajustable con justificación.</span></div>
                {adjusted&&<label className="posts-justification"><span>Justificación del ajuste</span><textarea value={draft.adjustmentJustification??''} onChange={event=>setDraft({...draft,adjustmentJustification:event.target.value})} placeholder="Explique por qué este puesto requiere niveles distintos a la plantilla sugerida…" maxLength={600}/></label>}
              </aside>
            </div>
          </section>

          <section className="posts-section posts-visual-identity">
            <header><div><h4>D. Identificación del puesto</h4><span>Alias y fotos estándar de referencia</span></div></header>
            <div className="posts-visual-form">
              <label><span>Alias de puesto</span><input value={draft.alias??''} maxLength={120} onChange={event=>setDraft({...draft,alias:event.target.value})} placeholder="Ej. Acceso principal"/></label>
              <div className="posts-photo-field"><div className="posts-photo-heading"><strong>Fotos estándar</strong><Info size={14}/></div><span>Hasta 3 · JPG, PNG o WebP · máximo 5 MB por foto.</span>
                <input ref={photoInputRef} type="file" accept="image/jpeg,image/png,image/webp" hidden onChange={event=>{const file=event.target.files?.[0];if(file)void uploadPhoto(file)}}/>
                {photoLoading&&<small>Cargando fotos estándar…</small>}
                <div className="posts-photo-gallery">
                  {photos.map(photo=><div className="posts-photo-item" key={photo.id}><figure><img src={photo.url} alt={photo.title||`Foto estándar ${photo.position} del puesto`} title={photo.title||photo.originalName}/><figcaption><span>{photo.position}</span><button type="button" aria-label={`Eliminar foto ${photo.position}`} title="Eliminar foto" onClick={()=>void removePhoto(photo.id)} disabled={photoBusy}><Trash2 size={14}/></button></figcaption></figure><div className="posts-photo-fields"><label><span>Título de la foto {photo.position}</span><input value={photo.title??''} maxLength={120} onChange={event=>setPhotos(current=>current.map(item=>item.id===photo.id?{...item,title:event.target.value}:item))} placeholder="Ej. Acceso principal"/></label><label><span>Detalle</span><textarea value={photo.detail??''} maxLength={500} onChange={event=>setPhotos(current=>current.map(item=>item.id===photo.id?{...item,detail:event.target.value}:item))} placeholder="Describe lo que debe verse en esta foto…"/></label></div><button type="button" className="posts-photo-save" disabled={photoBusy||!photo.title?.trim()||!photo.detail?.trim()} onClick={()=>void savePhotoMetadata(photo)}><Save size={13}/>Guardar foto</button></div>)}
                  {photos.length<3&&<button type="button" className="posts-photo-add" onClick={()=>photoInputRef.current?.click()} disabled={photoBusy||photoLoading}><Camera size={20}/><strong>{photoBusy?'Procesando…':'Agregar foto estándar'}</strong><small>{photos.length} de 3 · puede agregar {3-photos.length}</small></button>}
                </div>
                <label><span>Notas del estándar</span><textarea value={draft.visualTitle??''} maxLength={300} onChange={event=>setDraft({...draft,visualTitle:event.target.value})} placeholder="Describe las referencias que deben verse en las fotos…"/></label>
                <div className="posts-visual-rule">
                <div className="posts-visual-rule-head"><div><strong>Regla visual</strong><span>El umbral solo puede ser modificado por Presidencia, Gerencia General y Dirección Nacional.</span></div></div>
                {visualRule?<>
                  <div className="posts-visual-rule-fields">
                    <label><span>Umbral (%) · valor entre 0 y 1</span><input type="number" min="0" max="1" step="any" value={visualRule.thresholdValue??''} aria-invalid={visualRuleThresholdError} disabled={!canEditVisualThreshold||visualRuleBusy} onChange={event=>{setVisualRule({...visualRule,thresholdValue:event.target.value===''?null:Number(event.target.value)});setVisualRuleStatus(null)}} placeholder="Ej. 0.80"/>{visualRuleThresholdError?<small className="posts-visual-rule-field-error" role="alert">El umbral debe estar entre 0 y 1.</small>:<small className="posts-visual-rule-hint">0,80 equivale al 80 %.</small>}</label>
                    <label><span>Cantidad reglamentaria de fotos estándar</span><SearchableSelect className="nov-field" ariaLabel="Cantidad reglamentaria de fotos estándar" showSearch={false} value={String(visualRule.referenceImageCount??'')} disabled={!canEditVisualRule||visualRuleBusy} onChange={value=>setVisualRule({...visualRule,referenceImageCount:value===''?null:Number(value)})} options={[{value:'',label:`Automático (${photos.length} fotos guardadas)`},...[1,2,3].filter(count=>count<=photos.length).map(count=>({value:String(count),label:`${count} ${count===1?'foto':'fotos'}`}))]}/><small className="posts-visual-rule-hint">Cantidad efectiva: {Math.min(visualRule.referenceImageCount??photos.length,photos.length)}.</small></label>
                  </div>
                  <label><span>Presentación histórica (meses)</span><input type="number" min="1" max="120" step="1" value={visualRule.historicalPresentationMonths??''} aria-invalid={visualRuleMonthsError} disabled={!canEditVisualRule||visualRuleBusy} onChange={event=>{setVisualRule({...visualRule,historicalPresentationMonths:event.target.value===''?null:Number(event.target.value)});setVisualRuleStatus(null)}} placeholder="Ej. 12"/>{visualRuleMonthsError&&<small className="posts-visual-rule-field-error" role="alert">Ingrese un número entero entre 1 y 120 meses (máximo 10 años).</small>}</label>
                  {canEditVisualRule&&<button type="button" className="posts-visual-rule-save" disabled={visualRuleBusy} onClick={()=>void saveVisualRule()}><Save size={14}/>{visualRuleBusy?'Guardando…':'Guardar regla visual'}</button>}
                  {visualRuleStatus&&<div className={`posts-visual-rule-status ${visualRuleStatus.kind}`} role="status">{visualRuleStatus.kind==='error'?<AlertTriangle size={14}/>:<Info size={14}/>}<span>{visualRuleStatus.text}</span></div>}
                  {canEditVisualRule&&visualRuleHistory.length>0&&<details className="posts-visual-rule-history"><summary>Historial de cambios ({visualRuleHistory.length})</summary><ul>{visualRuleHistory.map((item,index)=><li key={`${item.changedAt}-${index}`}><strong>{new Date(item.changedAt).toLocaleString('es-EC')}</strong><span>{item.changedBy} · Umbral {item.thresholdValue??'—'} · Fotos {item.referenceImageCount??'automático'} · Presentación {item.historicalPresentationMonths??'—'} meses</span>{item.legacyHistoricalPresentation&&<small>Descripción anterior: {item.legacyHistoricalPresentation}</small>}</li>)}</ul></details>}
                </>:<span>Cargando regla visual…</span>}
                </div>
              </div>
              <div className="posts-gps-field"><div className="posts-photo-heading"><strong>Ubicación GPS del puesto</strong><button type="button" className="posts-gps-capture" onClick={capturePostGps}><Navigation size={13}/>Capturar GPS</button></div>
                <span>Referencia para Bitácora y Relevo: si la foto del agente llega fuera del radio, Operación muestra el aviso «Fuera del radio GPS». Nunca bloquea.</span>
                <div className="posts-gps-inputs"><label><span>Latitud</span><input type="number" step="0.000001" min={-90} max={90} placeholder="-2.154490" value={draft.latitude??''} onChange={event=>setDraft({...draft,latitude:event.target.value===''?null:Number(event.target.value)})}/></label>
                <label><span>Longitud</span><input type="number" step="0.000001" min={-180} max={180} placeholder="-79.952253" value={draft.longitude??''} onChange={event=>setDraft({...draft,longitude:event.target.value===''?null:Number(event.target.value)})}/></label><RadiusField className="full" value={draft.radiusM} onChange={v=>setDraft({...draft,radiusM:v})}/></div>
                {draft.latitude==null&&<small className="posts-gps-empty">Sin ubicación: las fotos de Bitácora y Relevo de este puesto no se comparan por distancia.</small>}
              </div>
              <div className={`posts-visint-card${draft.stationVisintEnabled?' on':''}`}><div className="posts-visint-head"><Sparkles size={17}/><strong>VISINT en el relevo</strong><span>{draft.stationVisintEnabled?'Activo':'Opcional'}</span></div>
                <label className="posts-visint-toggle"><input type="checkbox" checked={!!draft.stationVisintEnabled} disabled={photos.length===0&&!draft.stationVisintEnabled} onChange={event=>setDraft({...draft,stationVisintEnabled:event.target.checked})}/><span>Validar las fotos del puesto del relevo</span></label>
                {draft.stationVisintEnabled&&<MatchThresholdField value={draft.stationMatchThreshold} onChange={v=>setDraft({...draft,stationMatchThreshold:v})}/>}
                <p>{photos.length===0?'Agregue al menos 1 foto estándar para activarlo.':'Las fotos del puesto que toma el agente en el relevo se comparan con estas fotos estándar. No bloquea el relevo: el resultado se ve en Operación.'} El reconocimiento facial no aplica.</p></div>
            </div>
          </section>

          <section className="posts-section posts-permissions">
            <header><div><h4>E. Permisos requeridos</h4><span>Permisos o acreditaciones especiales</span></div></header>
            <div className="posts-coming-soon"><LockKeyhole size={30}/><strong>Próximamente</strong><span>Aquí se configurarán permisos o acreditaciones especiales, por ejemplo del Ministerio del Interior.</span></div>
          </section>
        </div>}

        <div className="posts-actions"><button type="button" className="ser-action ghost" onClick={()=>{const original=configs.find((item:PostOperationalConfig)=>item.postId===selectedPostId);if(original)setDraft({...original,skills:{...original.skills}})}}>Cancelar cambios</button><button type="button" className="ser-action ghost" onClick={()=>void save('DRAFT')} disabled={saving||photoBusy}><Save size={15}/>{saving?'Guardando…':'Guardar borrador'}</button><button type="button" className="ser-action primary" onClick={()=>void save('CONFIGURED')} disabled={saving||photoBusy}><Save size={15}/>{saving?'Guardando…':'Guardar configuración'}</button></div>
      </div>
    </div>
  </div>
}

function ConfigurationLanding({point,onBack,onOpenModule}:{point:PointRow;onBack:()=>void;onOpenModule:(module:ConfigModuleKey)=>void}){
  const snapshot=useMemo(()=>snapshotFor(point),[point]);
  const physicalPostCount=point.posts.filter((post:Row)=>post.securityDomain!=='ELECTRONIC').length;
  /** Unidades de Seguridad Electrónica (OBSINT de SIC: Comercial): sus consignas se marcan OBSINT en Consignas, aunque el punto no tenga guardias. */
  const electronicUnitCount=point.posts.length-physicalPostCount;
  /** Sin puestos físicos solo se abre Consignas, y solo si hay unidades electrónicas (p. ej. Safe Cam). */
  const physicalModuleOpen=(key:string)=>physicalPostCount>0||(key==='consignas'&&electronicUnitCount>0);
  const [expandedGroups,setExpandedGroups]=useState<Set<string>>(()=>new Set(['physical','access','electronic']));
  const [electronic,setElectronic]=useState<{
    components:{status:ChecklistStatus;meta:string};obsint:{enabled:boolean;status:ChecklistStatus;meta:string}
  }>({components:{status:'unavailable',meta:'Cargando…'},obsint:{enabled:false,status:'unavailable',meta:'Cargando…'}});
  useEffect(()=>{
    let active=true;
    void Promise.allSettled([secelecApi.summary(point.pointId),obsintConfigApi.summary(point.pointId)]).then(([components,obsint])=>{
      if(!active)return;
      setElectronic({
        components:components.status==='fulfilled'?{status:components.value.status,meta:components.value.meta}:{status:'unavailable',meta:'No se pudo consultar'},
        obsint:obsint.status==='fulfilled'
          ?{enabled:obsint.value.enabled,status:obsint.value.status,meta:obsint.value.enabled?obsint.value.meta:'Requiere orden de servicio OBSINT'}
          :{enabled:false,status:'unavailable',meta:'No se pudo consultar'},
      });
    });
    return()=>{active=false};
  },[point.pointId]);
  const modulesByKey=new Map(snapshot.modules.map(module=>[module.key,module]));
  const physicalModules=[
    {key:'puestos',title:'Puestos Operativos'},
    {key:'bitacora',title:'Control de Accesos'},
    {key:'patrullas',title:'Patrullas Operativas'},
    {key:'consignas',title:'Consignas'},
  ] as const;
  const electronicModules=[
    {key:'components',title:'Componentes de Seguridad',icon:<Cctv size={18}/>,...electronic.components},
    {key:'obsint',title:'OBSINT',icon:<RadioTower size={18}/>,...electronic.obsint},
  ] as const;
  const openPhysicalModules=physicalModules.filter(module=>physicalModuleOpen(module.key));
  const physicalStatus:ChecklistStatus=openPhysicalModules.length===0?'unavailable':groupChecklistStatus(openPhysicalModules.map(module=>modulesByKey.get(module.key)?.status??'unavailable'));
  const electronicStatus=groupChecklistStatus(electronicModules.map(module=>module.status));
  const moduleCount=snapshot.modules.length+electronicModules.length;
  const configProgress=Math.round((snapshot.modules.filter(module=>module.status==='complete').length+electronicModules.filter(module=>module.status==='complete').length)/moduleCount*100);
  const blockerCount=snapshot.blockers+electronicModules.filter(module=>module.status==='blocked').length;
  const warningCount=snapshot.warnings+electronicModules.filter(module=>module.status==='warning').length;
  const electronicRow=(module:typeof electronicModules[number])=>
    <button type="button" key={module.key} className={`ser-check-row ${module.status}`} disabled={module.key==='obsint'&&!electronic.obsint.enabled} onClick={()=>onOpenModule(module.key as ConfigModuleKey)}>
      <span className="ser-check-main"><ChevronRight className="ser-check-chevron" size={15}/><span className="ser-check-icon">{module.icon}</span><b>{module.title}</b></span>
      <span className="ser-check-meta">{module.meta}</span>
      <span className={`ser-status-tag ${module.status}`}>{module.status==='unavailable'?'S/D':statusLabel(module.status)}</span>
    </button>;
  const toggleGroup=(key:string)=>setExpandedGroups(current=>{const next=new Set(current);if(next.has(key))next.delete(key);else next.add(key);return next});
  const checklistModule=(key:ModuleCard['key'],title?:string)=>{
    const module=modulesByKey.get(key);
    if(!module)return null;
    const openable=key==='ats'||key==='puestos'||key==='bitacora'||key==='patrullas'||key==='consignas'||key==='nexus';
    return <button type="button" key={key} className={`ser-check-row ${module.status} ${openable?'':'disabled'}`} onClick={()=>onOpenModule(key)} disabled={!openable}>
      <span className="ser-check-main">{openable?<ChevronRight className="ser-check-chevron" size={15}/>:<span className="ser-check-chevron" aria-hidden="true"/>}<span className="ser-check-icon">{moduleIcon(module.icon)}</span><b>{title??module.title}</b></span>
      <span className="ser-check-meta">{module.meta}</span>
      <span className={statusPillClass(module.status)}>{statusLabel(module.status)}</span>
    </button>;
  };
  const unavailableModule=(key:string,title:string,icon:ReactNode)=>
    <div key={key} className="ser-check-row unavailable" aria-label={`${title}: sin datos de configuración`}>
      <span className="ser-check-main"><span className="ser-check-chevron" aria-hidden="true"/><span className="ser-check-icon">{icon}</span><b>{title}</b></span>
      <span className="ser-check-meta">Sin datos de configuración</span>
      <span className="ser-status-tag unavailable">S/D</span>
    </div>;
  const checklistGroup=(key:string,title:string,icon:ReactNode,meta:string,status:ChecklistStatus,children:ReactNode)=>{
    const expanded=expandedGroups.has(key);
    return <div className={`ser-check-group ${status}`} key={key}>
      <button type="button" className="ser-check-group-head" aria-expanded={expanded} onClick={()=>toggleGroup(key)}>
        <span className="ser-check-main">{expanded?<ChevronDown className="ser-check-chevron" size={16}/>:<ChevronRight className="ser-check-chevron" size={16}/>}<span className="ser-check-icon">{icon}</span><b>{title}</b></span>
        <span className="ser-check-meta">{meta}</span>
        <span className={`ser-status-tag ${status}`}>{status==='unavailable'?'S/D':status==='warning'?'En progreso':statusLabel(status)}</span>
      </button>
      {expanded&&<div className="ser-check-children">{children}</div>}
    </div>;
  };
  const stateClass=point.state.toLowerCase();
  return <div className="services-v01 services-v02 ser-config-landing nov-page cj-pilot srv-page">
    <div className="ser-breadcrumbs"><button type="button" onClick={onBack}><ArrowLeft size={15}/>Volver a Servicios</button><span>/</span><small>Configuración del Punto</small></div>

    <div className="ser-config-hero">
      <div>
        <div className="ser-title-row"><h2>{point.pointName}</h2><span>Configuración del Punto</span></div>
        <small>{point.clientName} · {point.serviceName} · {point.companyName}</small>
      </div>
      <div className="ser-hero-actions">
        <span className={`ser-state ${stateClass}`}><i/>{stateLabel(point.state)}</span>
        <button type="button" className="ser-refresh"><RefreshCcw size={15}/>Actualizar</button>
      </div>
    </div>

    <div className="ser-config-context panel">
      <div><span>Compañía</span><strong>{point.companyName}</strong></div>
      <div><span>Servicio</span><strong>{point.serviceName}</strong><small>{point.serviceCode}</small></div>
      <div><span>Cliente</span><strong>{point.clientName}</strong></div>
      <div><span>Punto</span><strong>{point.pointName}</strong><small>{point.pointCode}</small></div>
      <div><span>Unidades</span><strong>{formatNumber(point.posts.length)}</strong></div>
      <div><span>Versión</span><strong>{snapshot.version}</strong><small>Actualizado {snapshot.updatedAt}</small></div>
    </div>

    <div className="cj-pilot__kpis">
      <article><span className="ser-kpi-icon green"><Settings2/></span><div><small>Configuración</small><strong>{formatPercent(configProgress)}</strong><em>avance total</em></div></article>
      <article><span className="ser-kpi-icon red"><AlertTriangle/></span><div><small>Bloqueantes</small><strong>{formatNumber(blockerCount)}</strong><em>impiden activar completamente</em></div></article>
      <article><span className="ser-kpi-icon amber"><Wrench/></span><div><small>Observaciones</small><strong>{formatNumber(warningCount)}</strong><em>requieren revisión</em></div></article>
      <article><span className="ser-kpi-icon blue"><BarChart3/></span><div><small>Módulos</small><strong>{formatNumber(moduleCount)}</strong><em>configurables desde esta landing</em></div></article>
    </div>

    <div className="ser-config-layout">
      <section className="ser-table-card ser-checklist-card">
        <header><div><h3>Checklist de configuración</h3><span>Configure todos los módulos y actividades requeridas para la operación del punto.</span></div></header>
        <div className="ser-checklist">
          {checklistModule('ats')}
          {checklistGroup('physical','Seguridad Física',<ShieldCheck size={18}/>,physicalPostCount?'Configuración de puestos y protocolos':electronicUnitCount?'Sin puestos físicos · Consignas para OBSINT':'Sin puestos físicos en el punto',physicalStatus,<>
            {physicalModules.map(module=>module.key==='bitacora'
              ?checklistGroup('access','Control de Accesos',<LockKeyhole size={18}/>,'Protocolos y listas de acceso','warning',<>
                {checklistModule('bitacora','Protocolos de Bitácora')}
                <button type="button" className="ser-check-row warning" onClick={()=>onOpenModule('whitelist')}><span className="ser-check-main"><ChevronRight className="ser-check-chevron" size={15}/><span className="ser-check-icon"><Users size={18}/></span><b>Lista Blanca</b></span><span className="ser-check-meta">Personas autorizadas para el acceso</span><span className="ser-status-tag warning">Por configurar</span></button>
                <button type="button" className="ser-check-row warning" onClick={()=>onOpenModule('blacklist')}><span className="ser-check-main"><ChevronRight className="ser-check-chevron" size={15}/><span className="ser-check-icon"><AlertTriangle size={18}/></span><b>Lista Negra</b></span><span className="ser-check-meta">Personas con ingreso prohibido</span><span className="ser-status-tag warning">Por configurar</span></button>
              </>)
              :physicalModuleOpen(module.key)?checklistModule(module.key,module.title):unavailableModule(module.key,module.title,moduleIcon((modulesByKey.get(module.key)?.icon??'posts') as ModuleCard['icon'])))}
          </>)}
          {checklistGroup('electronic','Seguridad Electrónica',<TfiVideoCamera/>,'Componentes y consignas OBSINT',electronicStatus,<>
            {electronicModules.map(electronicRow)}
          </>)}
          {checklistModule('nexus')}
          {checklistModule('rrhh')}
          {checklistModule('rrmm')}
          {unavailableModule('technology','Recursos Tecnológicos',<Monitor size={18}/>)}
          {checklistModule('historial')}
        </div>
      </section>

      <aside className="ser-config-side">
        <section className="ser-table-card ser-next-card">
          <header><div><h3>Próximas acciones</h3><span>Resumen ejecutivo</span></div></header>
          <div className="ser-next-list">{snapshot.nextActions.map((item:string,idx:number)=><div key={idx}><b>{idx+1}</b><span>{item}</span></div>)}</div>
        </section>
        <section className="ser-table-card ser-post-summary-card">
          <header><div><h3>Unidades del punto</h3><span>Vista rápida</span></div></header>
          <div className="ser-post-summary-list">{point.posts.map((post:Row)=><div key={post.postId} className="ser-post-summary-row"><div><strong>{post.postCode}</strong><span>{post.postName}</span></div><small>{post.securityDomain==='ELECTRONIC'?'SEG. ELECTRÓNICA':`TIER ${post.tier}`}</small><span className={`ser-state ${post.state.toLowerCase()}`}><i/>{stateLabel(post.state)}</span></div>)}</div>
        </section>
      </aside>
    </div>

    <section className="ser-modules-grid">
      {snapshot.modules.map((module:ModuleCard)=>{
        const openable=module.key==='ats'||module.key==='puestos'||module.key==='bitacora'||module.key==='patrullas'||module.key==='consignas'||module.key==='nexus';
        return <article key={module.key} className={`ser-module-card ${module.status}`}>
          <div className="ser-module-top"><span className={`ser-module-icon ${module.status}`}>{moduleIcon(module.icon)}</span><div><h4>{module.title}</h4><p>{module.summary}</p></div></div>
          <div className="ser-module-bottom"><strong>{module.meta}</strong><div><span className={statusPillClass(module.status)}>{statusLabel(module.status)}</span><button type="button" onClick={()=>openable&&onOpenModule(module.key)} disabled={!openable}>{openable?'Abrir':'Próximamente'}</button></div></div>
        </article>;
      })}
    </section>
  </div>
}

export default function Services(){
  const [data,setData]=useState<Overview|null>(null);
  const [clientOptions,setClientOptions]=useState<ClientOption[]>([]);
  const [loading,setLoading]=useState(true);
  const [error,setError]=useState('');
  const [company,setCompany]=useState('');
  const [client,setClient]=useState('');
  const [state,setState]=useState('');
  const [query,setQuery]=useState('');
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selectedPointId,setSelectedPointId]=useState('');
  const [view,setView]=useState<View>('list');
  const consignmentLeaveGuard=useRef<(()=>Promise<boolean>)|null>(null);
  useViewHeading(view);
  const [assignmentPoint,setAssignmentPoint]=useState<PointRow|null>(null);
  const [assignmentOptions,setAssignmentOptions]=useState<AssignmentDestination[]>([]);
  const [assignmentCompanyId,setAssignmentCompanyId]=useState('');
  const [assignmentObservations,setAssignmentObservations]=useState('');
  const [assignmentLoading,setAssignmentLoading]=useState(false);
  const [assignmentError,setAssignmentError]=useState('');
  const [returnPoint,setReturnPoint]=useState<PointRow|null>(null);
  const [returnObservations,setReturnObservations]=useState('');
  const [returnLoading,setReturnLoading]=useState(false);
  const [returnError,setReturnError]=useState('');

  const reload=async()=>{
    setLoading(true);
    setError('');
    try{
      const [overview,clientOptions]=await Promise.all([api.serviceOverview(),api.clients()]);
      setData(overview);
      setClientOptions(clientOptions as ClientOption[]);
    }catch(e){setError(errorMessage(e))}finally{setLoading(false)}
  };
  useEffect(()=>{void reload()},[]);

  const points=useMemo(()=>aggregatePoints(data?.rows??[]),[data]);
  const companies=useMemo(()=>Array.from(new Set(points.map((row:PointRow)=>row.companyName))).sort(),[points]);
  const clients=useMemo(()=>clientOptions.filter((option:ClientOption)=>points.some((point:PointRow)=>point.clientId===option.id)),[clientOptions,points]);
  const filtered=useMemo(()=>{
    const q=query.trim().toLowerCase();
    return points.filter((row:PointRow)=>(!company||row.companyName===company)&&(!client||row.clientId===client)&&(!state||row.state===state)&&(!q||[row.serviceName,row.serviceCode,row.clientName,row.pointName,row.pointCode,row.companyName].some((value:string)=>value.toLowerCase().includes(q))));
  },[points,company,client,state,query]);
  const pagedRows=pageSlice(filtered,page,pageSize);
  const pages=pagedRows.pages;
  useEffect(()=>{setPage(0)},[company,client,state,query]);
  useEffect(()=>{if(page>=pages)setPage(pages-1)},[page,pages]);
  const visible=pagedRows.items;
  const selectedPoint=points.find((point:PointRow)=>point.pointId===selectedPointId) ?? null;

  const clearFilters=()=>{setCompany('');setClient('');setState('');setQuery('')};
  const openConfiguration=(pointId:string)=>{setSelectedPointId(pointId);setView('config-landing')};
  const backToList=()=>{setSelectedPointId('');setView('list')};
  const configTitles:Record<string,string>={
    'config-landing':'Configuración del Punto','config-ats':'ATS','config-posts':'Puestos',
    'config-bitacora':'Bitácora','config-whitelist':'Lista Blanca','config-blacklist':'Lista Negra',
    'config-patrols':'Patrullas','config-consignas':'Consignas','config-components':'Componentes de Seguridad',
    'config-obsint':'OBSINT','config-nexus':'Nexus',
  };
  async function leavePointView(action:()=>void){
    const guard=consignmentLeaveGuard.current;
    if(!guard||await guard())action();
  }
  const trail:BreadcrumbItem[]=selectedPoint&&view!=='list'
    ?[{label:'Servicios',page:'Servicios',onSelect:()=>void leavePointView(backToList)},{label:selectedPoint.pointName,onSelect:()=>void leavePointView(()=>setView('operation'))}]
    :[];
  if(trail.length&&view!=='operation'){
    if(view!=='config-landing')trail.push({label:'Configuración del Punto',onSelect:()=>void leavePointView(()=>setView('config-landing'))});
    trail.push({label:configTitles[view]??'Configuración del Punto'});
  }
  useBreadcrumbTrail(trail);
  const openAssignment=async(point:PointRow)=>{
    if(!point.canAssign)return;
    setAssignmentPoint(point);setAssignmentOptions([]);setAssignmentCompanyId('');setAssignmentObservations('');setAssignmentError('');setAssignmentLoading(true);
    try{setAssignmentOptions(await api.serviceAssignmentDestinations(point.pointId) as AssignmentDestination[])}catch(e){setAssignmentError(errorMessage(e))}finally{setAssignmentLoading(false)}
  };
  const closeAssignment=()=>{if(assignmentLoading)return;setAssignmentPoint(null);setAssignmentOptions([]);setAssignmentCompanyId('');setAssignmentObservations('');setAssignmentError('')};
  const submitAssignment=async()=>{
    if(!assignmentPoint||!assignmentCompanyId||assignmentLoading)return;
    setAssignmentLoading(true);setAssignmentError('');
    try{await api.assignServiceCompany(assignmentPoint.pointId,{companyId:assignmentCompanyId,observations:assignmentObservations});setAssignmentPoint(null);setAssignmentOptions([]);setAssignmentCompanyId('');setAssignmentObservations('');await reload()}catch(e){setAssignmentError(errorMessage(e))}finally{setAssignmentLoading(false)}
  };
  const openReturnToCoordination=(point:PointRow)=>{if(!point.canReturn)return;setReturnPoint(point);setReturnObservations('');setReturnError('')};
  const closeReturnToCoordination=()=>{if(returnLoading)return;setReturnPoint(null);setReturnObservations('');setReturnError('')};
  const submitReturnToCoordination=async()=>{
    if(!returnPoint||returnLoading)return;
    setReturnLoading(true);setReturnError('');
    try{await api.returnServiceToCoordination(returnPoint.pointId,{observations:returnObservations});setReturnPoint(null);setReturnObservations('');await reload()}catch(e){setReturnError(errorMessage(e))}finally{setReturnLoading(false)}
  };
  const exportCsv=()=>{
    const head=['Compañía','Servicio','Cliente','Punto','Puestos','ID Promedio','IC Promedio','Novedades','Estado'];
    const body=filtered.map((row:PointRow)=>[row.companyName,row.serviceName,row.clientName,row.pointName,row.posts.length,row.idAverage??'',row.icAverage==null?'':`${row.icAverage}%`,row.pendingNews,stateLabel(row.state)]);
    const csv='\ufeff'+[head,...body].map((line:unknown[])=>line.map(csvCell).join(',')).join('\r\n');
    const blob=new Blob([csv],{type:'text/csv;charset=utf-8;'});
    const url=URL.createObjectURL(blob);
    const link=document.createElement('a');
    link.href=url;
    link.download='SGI_Servicios_Puntos.csv';
    link.click();
    URL.revokeObjectURL(url);
  };

  if(selectedPoint&&view==='config-ats'){
    return <AtsPage point={selectedPoint} onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-posts'){
    return <PostsPage point={selectedPoint} onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-bitacora'){
    return <BitacoraConfig point={pointForPhysicalModule(selectedPoint)} onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-whitelist'){
    return <AccessControlLists point={selectedPoint} listType="WHITE" onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-blacklist'){
    return <AccessControlLists point={selectedPoint} listType="BLACK" onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-patrols'){
    return <PatrolConfig point={pointForPhysicalModule(selectedPoint)} onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-consignas'){
    return <ConsignasConfig point={selectedPoint} onBack={()=>setView('config-landing')} onOpenComponents={()=>setView('config-components')} leaveGuard={consignmentLeaveGuard}/>;
  }
  if(selectedPoint&&view==='config-components'){
    return <SecurityComponents point={selectedPoint} onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='config-obsint'){
    return <ObsintConfig key={selectedPoint.pointId} point={selectedPoint} onBack={()=>setView('config-landing')} onOpenComponents={()=>setView('config-components')}/>;
  }
  if(selectedPoint&&view==='config-nexus'){
    return <NexusConfig point={selectedPoint} onBack={()=>setView('config-landing')}/>;
  }
  if(selectedPoint&&view==='operation'){
    return <OperationPage point={selectedPoint} onBack={backToList}/>;
  }
  if(selectedPoint&&view==='config-landing'){
    return <ConfigurationLanding key={selectedPoint.pointId} point={selectedPoint} onBack={backToList} onOpenModule={(module:ConfigModuleKey)=>{if(module==='ats')setView('config-ats');if(module==='puestos')setView('config-posts');if(module==='bitacora')setView('config-bitacora');if(module==='whitelist')setView('config-whitelist');if(module==='blacklist')setView('config-blacklist');if(module==='patrullas')setView('config-patrols');if(module==='consignas')setView('config-consignas');if(module==='nexus')setView('config-nexus');if(module==='components')setView('config-components');if(module==='obsint')setView('config-obsint')}}/>;
  }

  const columns: DataTableColumn<PointRow>[] = [
    {id: 'point', header: 'Punto', rowHeader: true, cell: row => <div className="ser-primary"><strong>{row.pointName}</strong><small>{row.pointCode}</small></div>},
    {id: 'company', header: 'Compañía', cell: row => <div className="ser-company">{row.companyLogoDataUrl?<img src={row.companyLogoDataUrl} alt=""/>:<span>{row.companyName.slice(0,1)}</span>}<strong>{row.companyName}</strong></div>},
    {id: 'service', header: 'Servicio', cell: row => <div className="ser-primary"><strong>{row.serviceName}</strong><small>{row.serviceCode}</small></div>},
    {id: 'client', header: 'Cliente', cell: row => row.clientName},
    {id: 'units', header: 'Unidades', cell: row => {const tier=highestTier(row.posts);return <div className="ser-primary"><strong>{formatNumber(row.posts.length)} puesto{row.posts.length===1?'':'s'}</strong><small>TIER máx. {tier}</small></div>}},
    {id: 'id', header: 'ID Promedio', align: 'end', cell: row => {const tier=highestTier(row.posts);return <span className={`ser-metric ${idTone(row.idAverage,tier)}`}><i/>{metric(row.idAverage)}</span>}},
    {id: 'ic', header: 'IC Promedio', align: 'end', cell: row => <span className={`ser-metric ${icTone(row.icAverage)}`}><i/>{metric(row.icAverage,'%')}</span>},
    {id: 'news', header: 'Novedades', align: 'end', cell: row => <span className={`ser-news ${row.pendingNews?'pending':'zero'}`}>{formatNumber(row.pendingNews)}</span>},
    {id: 'state', header: 'Estado', cell: row => <span className={`ser-state ${row.state.toLowerCase()}`}><i/>{stateLabel(row.state)}</span>},
    {id: 'operation', header: 'Operación', cell: row => <button type="button" className="ser-action ghost" onClick={()=>{setSelectedPointId(row.pointId);setView('operation')}} disabled={row.state==='PENDING_ASSIGNMENT'} title={row.state==='PENDING_ASSIGNMENT'?'Asigna una Compañía para ver la operación':undefined}><Eye size={15}/>Operación</button>},
    {id: 'management', header: 'Gestión', cell: row => row.assignmentStatus==='PENDING'
      ? <button type="button" className="ser-action primary" onClick={()=>void openAssignment(row)} disabled={!row.canAssign} title={row.canAssign?'Asignar Servicio a una Compañía operativa':'Su perfil no puede asignar este Servicio'}><Building2 size={15}/>Asignación</button>
      : <div className="ser-row-actions">
        <button type="button" className="ser-action primary" onClick={()=>openConfiguration(row.pointId)}><Settings2 size={15}/>Configuración</button>
        {row.canReturn&&<button type="button" className="ser-action return" onClick={()=>openReturnToCoordination(row)} title="Retirar Servicio a Kaibil para reasignación"><ArrowLeft size={15}/>Retirar a Kaibil</button>}
      </div>},
  ];

  return <div className="services-v01 services-v02 nov-page cj-pilot srv-page">
    <div className="ser-titlebar">
      <div><div className="ser-title-row"><h2>Servicios</h2><span>Listado maestro operacional</span></div><small>Vista a nivel de Cliente · Punto · Servicios desde SIC: Comercial y asignación operacional</small></div>
      <button type="button" className="ser-refresh" onClick={()=>void reload()} disabled={loading}><RefreshCcw size={15}/>{loading?'Actualizando…':'Actualizar'}</button>
    </div>

    <div className="cj-pilot__kpis">
      <article><span className="ser-kpi-icon blue"><MapPin/></span><div><small>Puntos activos</small><strong>{formatNumber(points.filter((point:PointRow)=>point.state==='ACTIVE').length)}</strong><em>de {formatNumber(points.length)} puntos</em></div></article>
      <article><span className="ser-kpi-icon amber"><Settings2/></span><div><small>Por Configurar</small><strong>{formatNumber(points.filter((point:PointRow)=>point.state==='TO_CONFIGURE').length)}</strong><em>requieren completar configuración</em></div></article>
      <article><span className="ser-kpi-icon red"><AlertTriangle/></span><div><small>Novedades pendientes</small><strong>{formatNumber(points.reduce((sum:number,point:PointRow)=>sum+point.pendingNews,0))}</strong><em>pendientes de revisión</em></div></article>
      <article><span className="ser-kpi-icon green"><BarChart3/></span><div><small>IC promedio</small><strong>{metric(average(points.map((point:PointRow)=>point.icAverage)),'%')}</strong><em>últimas 2 semanas</em></div></article>
    </div>

    <div className="ser-filterbar">
      <label className="ser-search nov-main-search"><span className="sr-only">Buscar</span><Search size={16}/><input value={query} onChange={e=>setQuery(e.target.value)} placeholder="Buscar cliente o punto…"/></label>
      <label><span>Compañía</span><SearchableSelect className="nov-field" ariaLabel="Compañía" value={company} onChange={setCompany} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas las compañías'},...companies.map((item:string)=>({value:item,label:item}))]}/></label>
      <label><span>Cliente</span><SearchableSelect className="nov-field" ariaLabel="Cliente" value={client} onChange={setClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos los clientes'},...clients.map((item:ClientOption)=>({value:item.id,label:item.name}))]}/></label>
      <label><span>Estado</span><SearchableSelect className="nov-field" ariaLabel="Estado" showSearch={false} value={state} onChange={setState} options={[{value:'',label:'Todos los estados'},{value:'ACTIVE',label:'Activo'},{value:'TO_CONFIGURE',label:'Por Configurar'},{value:'PENDING_ASSIGNMENT',label:'Pendiente de asignación'},{value:'INACTIVE',label:'Inactivo'}]}/></label>
      <button type="button" className="ser-clear" onClick={clearFilters}><RefreshCcw size={15}/>Limpiar filtros</button>
    </div>

    {error&&data&&<div className="ser-error" role="alert"><AlertTriangle size={16}/><span>{error}</span><button type="button" onClick={()=>void reload()}>Reintentar</button></div>}

    <section className="ser-table-card">
      <header><div><h3>Servicios <b>({formatNumber(filtered.length)})</b></h3><span>Vista a nivel de Cliente · Punto</span></div><button type="button" onClick={exportCsv} disabled={!filtered.length}><Upload size={15}/>Exportar</button></header>
      <DataTable caption="Servicios" columns={columns} rows={visible} getRowId={row=>row.pointId}
        className="ser-point-table" emptyMessage="No existen puntos que coincidan con los filtros."
        loadingMessage={loading&&!data?"Cargando Servicios…":undefined} error={!data?error:undefined}
        onRetry={()=>void reload()}/>
      <TablePagination total={filtered.length} page={pagedRows.current} size={pageSize} onChange={setPage} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
    </section>

    {assignmentPoint&&<div className="ser-assignment-backdrop" onMouseDown={e=>{if(e.currentTarget===e.target)closeAssignment()}}>
      <DialogSurface as="section" className="ser-assignment-modal" aria-labelledby="service-assignment-title" onClose={closeAssignment}>
        <header><div><span className="ser-assignment-eyebrow">Kaibil · Coordinación</span><h3 id="service-assignment-title">Asignar Servicio a Compañía</h3><p>{assignmentPoint.returnedToCoordination?'El Servicio fue retirado de su Compañía anterior y está listo para ser reasignado. Su configuración operacional se conserva íntegramente.':'El Servicio fue recibido desde SIC: Comercial y todavía no tiene una Compañía operativa.'}</p></div><button type="button" className="ser-assignment-close" aria-label="Cerrar asignación de servicio" onClick={closeAssignment} disabled={assignmentLoading}><X size={20}/></button></header>
        <div className="ser-assignment-summary"><span className="ser-assignment-icon"><Building2 size={22}/></span><div><small>Servicio</small><strong>{assignmentPoint.serviceName}</strong><span>{assignmentPoint.clientName} · {assignmentPoint.pointName} · {assignmentPoint.posts.length} puesto{assignmentPoint.posts.length===1?'':'s'}</span></div></div>
        <div className="ser-assignment-form">
          <label><span>Origen operacional</span><div className="ser-readonly-field">Kaibil · Pendiente de asignación</div></label>
          <label><span>Compañía destino</span><SearchableSelect className="nov-field" ariaLabel="Compañía destino" value={assignmentCompanyId} onChange={setAssignmentCompanyId} disabled={assignmentLoading} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Seleccione una Compañía…'},...assignmentOptions.map(option=>({value:option.companyId,label:option.name}))]}/></label>
          <label className="wide"><span>Observaciones <em>Opcional</em></span><textarea maxLength={1000} value={assignmentObservations} onChange={e=>setAssignmentObservations(e.target.value)} placeholder="Agregue contexto para la asignación operacional…"/><small>{assignmentObservations.length} / 1000</small></label>
        </div>
        <div className="ser-assignment-info"><Info size={17}/><div><strong>{assignmentPoint.returnedToCoordination?'Reasignación operacional':'Asignación inicial'}</strong><span>{assignmentPoint.returnedToCoordination?'La configuración previa del Servicio viajará con el Punto a la nueva Compañía. No se requiere aceptación del Coordinador de Compañía destino.':'Kaibil funciona como bandeja de Coordinación; no opera Servicios de clientes. Al confirmar, el Servicio pasará a la Compañía seleccionada y recién entonces podrá configurarse operacionalmente.'}</span></div></div>
        {assignmentError&&<div className="ser-assignment-error"><AlertTriangle size={16}/><span>{assignmentError}</span></div>}
        {!assignmentLoading&&!assignmentOptions.length&&!assignmentError&&<div className="ser-assignment-error"><AlertTriangle size={16}/><span>No existen Compañías destino dentro de su ámbito territorial.</span></div>}
        <footer><button type="button" onClick={closeAssignment} disabled={assignmentLoading}>Cancelar</button><button type="button" className="primary" onClick={()=>void submitAssignment()} disabled={assignmentLoading||!assignmentCompanyId}><Building2 size={16}/>{assignmentLoading?'Asignando…':'Asignar Servicio'}</button></footer>
      </DialogSurface>
    </div>}

    {returnPoint&&<div className="ser-assignment-backdrop" onMouseDown={e=>{if(e.currentTarget===e.target)closeReturnToCoordination()}}>
      <DialogSurface as="section" className="ser-assignment-modal ser-return-modal" aria-labelledby="service-return-title" onClose={closeReturnToCoordination}>
        <header><div><span className="ser-assignment-eyebrow">Kaibil · Coordinación</span><h3 id="service-return-title">Retirar Servicio a Kaibil</h3><p>El Servicio dejará de pertenecer a la Compañía operadora actual y volverá a la bandeja de Coordinación para su posterior reasignación.</p></div><button type="button" className="ser-assignment-close" aria-label="Cerrar retiro de servicio" onClick={closeReturnToCoordination} disabled={returnLoading}><X size={20}/></button></header>
        <div className="ser-assignment-summary"><span className="ser-assignment-icon warning"><ArrowLeft size={22}/></span><div><small>Servicio</small><strong>{returnPoint.serviceName}</strong><span>{returnPoint.clientName} · {returnPoint.pointName} · {returnPoint.posts.length} puesto{returnPoint.posts.length===1?'':'s'}</span></div></div>
        <div className="ser-assignment-form">
          <label><span>Compañía operadora actual</span><div className="ser-readonly-field">{returnPoint.companyName}</div></label>
          <label><span>Destino temporal</span><div className="ser-readonly-field">Kaibil · Pendiente de reasignación</div></label>
          <label className="wide"><span>Observaciones <em>Opcional</em></span><textarea maxLength={1000} value={returnObservations} onChange={e=>setReturnObservations(e.target.value)} placeholder="Agregue contexto para el retiro y futura reasignación…"/><small>{returnObservations.length} / 1000</small></label>
        </div>
        <div className="ser-return-impact"><AlertTriangle size={18}/><div><strong>Impacto del retiro</strong><ul><li>La configuración del Servicio no se elimina y viajará a la próxima Compañía.</li><li>Las asignaciones futuras de personal se retirarán de la planificación activa, pero permanecerán en el histórico.</li><li>Si existe un turno actualmente en ejecución, podrá finalizar normalmente.</li><li>Mientras el Servicio esté en Kaibil no podrá configurarse.</li><li>La reasignación posterior no requerirá aprobación del Coordinador de Compañía destino.</li></ul></div></div>
        {returnError&&<div className="ser-assignment-error"><AlertTriangle size={16}/><span>{returnError}</span></div>}
        <footer><button type="button" onClick={closeReturnToCoordination} disabled={returnLoading}>Cancelar</button><button type="button" className="danger" onClick={()=>void submitReturnToCoordination()} disabled={returnLoading}><ArrowLeft size={16}/>{returnLoading?'Retirando…':'Retirar Servicio a Kaibil'}</button></footer>
      </DialogSurface>
    </div>}
  </div>;
}
