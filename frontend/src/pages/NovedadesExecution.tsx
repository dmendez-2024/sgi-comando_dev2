import DataTable from '../ui/DataTable';
import {DateInput} from '../ui/DateInput';
import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {
  AlertTriangle, Building2, CalendarDays, CheckCircle2, ChevronRight, CircleAlert,
  Upload, Eye, FilterX, MapPin, Search, ShieldCheck, Trash2,
  UserRound, X, Pencil, Save, Clock3, Navigation, ClipboardCheck
} from 'lucide-react';
import {api, getUser, type UatUser} from '../api';
import SidePanel from '../ui/SidePanel';
import {useUnsavedChanges} from '../ui/useUnsavedChanges';
import {PhotoEvidenceGallery} from '../components/PhotoEvidenceGallery';
import {SanctionReviewPanel} from '../components/SanctionReviewPanel';
import SearchableSelect from '../components/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import {exportCsvInBatches} from '../utils/exportCsv';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';

type NoveltyType='FINDING'|'VULNERABILITY'|'INCIDENT';
type NoveltyStatus='PENDING'|'CONFIRMED'|'APPROVED'|'FINALIZED'|'DISCARDED';
type ReporterRole='AGENT'|'SUPERVISOR';

type AuditEvent={
  id:string;
  at:string;
  title:string;
  detail:string;
  actor:string;
};

type Novelty={
  id:string;
  code:string;
  type:NoveltyType;
  subcategory:string;
  status:NoveltyStatus;
  critical:boolean;
  company:string;
  companyCode:string;
  client:string;
  city:string;
  point:string;
  post:string;
  zone:string;
  region:string;
  reportedBy:string;
  reporterRole:ReporterRole;
  createdAt:string;
  description:string;
  latitude:number|null;
  longitude:number|null;
  accuracyM?:number|null;
  photoCount:number;
  reviewComment:string;
  reviewedBy:string|null;
  reviewedAt:string|null;
  clientVisible:boolean;
  sourceSystem:'SGI_OPR'|'SGI_COM';
  audit:AuditEvent[];
};

type Scope={label:string;companies:string[]|null;region?:string;zone?:string};
type Filters={
  type:'ALL'|NoveltyType;
  query:string;
  city:string;
  company:string;
  client:string;
  point:string;
  post:string;
  status:'ALL'|NoveltyStatus;
  reporter:string;
  dateFrom:string;
  dateTo:string;
};

type EditableDraft=Pick<Novelty,'type'|'subcategory'|'company'|'client'|'city'|'point'|'post'|'description'|'latitude'|'longitude'>;

const FINDING_SUBCATEGORIES=['Orden','Limpieza','Mantenimiento','Estacionamiento','Componente de seguridad'];
const VULNERABILITY_SUBCATEGORIES=['Acceso','Perímetro','Interno'];
const INCIDENT_SUBCATEGORIES=['Servicio','Seguridad','Administrativo'];

const INITIAL_DATA:Novelty[]=[
  {
    id:'n1',code:'NOV-2026-0142',type:'FINDING',subcategory:'Limpieza',status:'PENDING',critical:false,
    company:'Galvarino',companyCode:'GAL',client:'Supermercados Andinos',city:'Guayaquil',point:'Local Centro',post:'Puesto Principal',zone:'Zona Costa',region:'Costa Sur',
    reportedBy:'Luis Pérez',reporterRole:'AGENT',createdAt:'2026-09-19T10:24:00',
    description:'Se observa acumulación de basura en el área de estacionamiento, principalmente papeles y envases, lo que genera mala imagen y podría atraer plagas.',
    latitude:-2.1851,longitude:-79.8792,photoCount:3,reviewComment:'',reviewedBy:null,reviewedAt:null,clientVisible:false,sourceSystem:'SGI_OPR',
    audit:[{id:'a1',at:'2026-09-19T10:24:00',title:'Recibido desde SGI: Operador',detail:'Novedad registrada en terreno desde la app SGI: Operador.',actor:'Luis Pérez · Agente de Seguridad'}]
  },
  {
    id:'n2',code:'NOV-2026-0137',type:'VULNERABILITY',subcategory:'Acceso',status:'PENDING',critical:true,
    company:'Galvarino',companyCode:'GAL',client:'Minera Los Andes',city:'Durán',point:'Planta Norte',post:'Control Principal',zone:'Zona Costa',region:'Costa Sur',
    reportedBy:'María González',reporterRole:'SUPERVISOR',createdAt:'2026-09-19T08:48:00',
    description:'Se identificó ingreso lateral sin control visual durante el cambio de turno. El punto permite aproximación sin pasar por el control principal.',
    latitude:-2.1749,longitude:-79.8302,photoCount:2,reviewComment:'',reviewedBy:null,reviewedAt:null,clientVisible:false,sourceSystem:'SGI_OPR',
    audit:[{id:'a1',at:'2026-09-19T08:48:00',title:'Recibido desde SGI: Operador',detail:'Vulnerabilidad levantada durante supervisión.',actor:'María González · Supervisora'}]
  },
  {
    id:'n3',code:'NOV-2026-0135',type:'INCIDENT',subcategory:'Seguridad',status:'PENDING',critical:true,
    company:'Galvarino',companyCode:'GAL',client:'Banco del Sur',city:'Guayaquil',point:'Sucursal Centro',post:'Puesto 1',zone:'Zona Costa',region:'Costa Sur',
    reportedBy:'Diego Torres',reporterRole:'AGENT',createdAt:'2026-09-18T14:30:00',
    description:'Persona agresiva intentó ingresar sin autorización y profirió amenazas al personal de seguridad. Se controló el acceso sin contacto físico.',
    latitude:-2.1946,longitude:-79.8823,photoCount:1,reviewComment:'',reviewedBy:null,reviewedAt:null,clientVisible:false,sourceSystem:'SGI_OPR',
    audit:[{id:'a1',at:'2026-09-18T14:30:00',title:'Recibido desde SGI: Operador',detail:'Incidente reportado desde el Puesto 1.',actor:'Diego Torres · Agente de Seguridad'}]
  },
  {
    id:'n4',code:'NOV-2026-0131',type:'FINDING',subcategory:'Mantenimiento',status:'APPROVED',critical:false,
    company:'Seguridad Integral S.A.',companyCode:'SISA',client:'Retail Plaza',city:'Guayaquil',point:'Local Este',post:'Puesto 2',zone:'Zona Costa',region:'Costa Sur',
    reportedBy:'Carla Méndez',reporterRole:'AGENT',createdAt:'2026-09-18T09:10:00',
    description:'Foco quemado en pasillo lateral próximo al acceso de proveedores.',latitude:-2.1614,longitude:-79.8941,photoCount:2,
    reviewComment:'Validado. Informar al cliente para gestión de mantenimiento.',reviewedBy:'Coordinador de Compañía UAT',reviewedAt:'2026-09-18T09:35:00',clientVisible:true,sourceSystem:'SGI_OPR',
    audit:[
      {id:'a1',at:'2026-09-18T09:10:00',title:'Recibido desde SGI: Operador',detail:'Hallazgo registrado en terreno.',actor:'Carla Méndez · Agente de Seguridad'},
      {id:'a2',at:'2026-09-18T09:35:00',title:'Aprobada en SGI: Comando',detail:'Novedad habilitada para visualización en SGI: Cliente.',actor:'Coordinador de Compañía UAT'}
    ]
  },
  {
    id:'n5',code:'NOV-2026-0128',type:'VULNERABILITY',subcategory:'Perímetro',status:'PENDING',critical:false,
    company:'Seguridad Integral S.A.',companyCode:'SISA',client:'Planta Solar',city:'Guayaquil',point:'Acceso Sur',post:'Puesto Perímetro',zone:'Zona Costa',region:'Costa Sur',
    reportedBy:'Jorge Ramírez',reporterRole:'SUPERVISOR',createdAt:'2026-09-17T16:26:00',
    description:'Sección de cerco perimetral presenta daño y pérdida de tensión junto al lindero sur.',latitude:-2.2382,longitude:-79.9031,photoCount:4,
    reviewComment:'',reviewedBy:null,reviewedAt:null,clientVisible:false,sourceSystem:'SGI_OPR',
    audit:[{id:'a1',at:'2026-09-17T16:26:00',title:'Recibido desde SGI: Operador',detail:'Vulnerabilidad identificada durante ronda.',actor:'Jorge Ramírez · Supervisor'}]
  },
  {
    id:'n6',code:'NOV-2026-0123',type:'INCIDENT',subcategory:'Servicio',status:'DISCARDED',critical:false,
    company:'Litoral Custodia',companyCode:'LIT',client:'Edificio Corporativo',city:'Guayaquil',point:'Torre A',post:'Sala de Control',zone:'Zona Costa',region:'Costa Centro',
    reportedBy:'Ana Silva',reporterRole:'AGENT',createdAt:'2026-09-17T11:05:00',
    description:'Se reportó falla de cámara CCTV; luego se verificó que el equipo estaba en mantenimiento programado.',latitude:null,longitude:null,photoCount:1,
    reviewComment:'Se descarta porque corresponde a mantenimiento programado previamente registrado.',reviewedBy:'Jefe Regional de Operaciones UAT',reviewedAt:'2026-09-17T11:20:00',clientVisible:false,sourceSystem:'SGI_OPR',
    audit:[
      {id:'a1',at:'2026-09-17T11:05:00',title:'Recibido desde SGI: Operador',detail:'Incidente reportado por el agente.',actor:'Ana Silva · Agente de Seguridad'},
      {id:'a2',at:'2026-09-17T11:20:00',title:'Descartada en SGI: Comando',detail:'No corresponde a una novedad operativa para publicar al cliente.',actor:'Jefe Regional de Operaciones UAT'}
    ]
  },
  {
    id:'n7',code:'NOV-2026-0120',type:'FINDING',subcategory:'Orden',status:'PENDING',critical:false,
    company:'Litoral Custodia',companyCode:'LIT',client:'Logística del Norte',city:'Guayaquil',point:'Centro Logístico',post:'Bodega 3',zone:'Zona Costa',region:'Costa Centro',
    reportedBy:'Roberto Díaz',reporterRole:'AGENT',createdAt:'2026-09-16T15:45:00',
    description:'Material de embalaje almacenado temporalmente obstruye parcialmente el pasillo de circulación.',latitude:null,longitude:null,photoCount:2,
    reviewComment:'',reviewedBy:null,reviewedAt:null,clientVisible:false,sourceSystem:'SGI_OPR',
    audit:[{id:'a1',at:'2026-09-16T15:45:00',title:'Recibido desde SGI: Operador',detail:'Hallazgo de orden reportado desde Bodega 3.',actor:'Roberto Díaz · Agente de Seguridad'}]
  },
  {
    id:'n8',code:'NOV-2026-0117',type:'VULNERABILITY',subcategory:'Interno',status:'APPROVED',critical:true,
    company:'Sur Custodia',companyCode:'SUR',client:'Bananera El Oro',city:'Machala',point:'Muelle Sur',post:'Control Interno',zone:'Zona Costa',region:'Costa Sur',
    reportedBy:'Pedro Vera',reporterRole:'SUPERVISOR',createdAt:'2026-09-15T18:10:00',
    description:'Puerta interna de acceso a cuarto técnico permanece sin cerradura funcional.',latitude:-3.2585,longitude:-79.9605,photoCount:2,
    reviewComment:'Aprobado para conocimiento y gestión del cliente.',reviewedBy:'Director Zonal de Operaciones UAT',reviewedAt:'2026-09-15T18:30:00',clientVisible:true,sourceSystem:'SGI_OPR',
    audit:[
      {id:'a1',at:'2026-09-15T18:10:00',title:'Recibido desde SGI: Operador',detail:'Vulnerabilidad interna registrada.',actor:'Pedro Vera · Supervisor'},
      {id:'a2',at:'2026-09-15T18:30:00',title:'Aprobada en SGI: Comando',detail:'Publicada para SGI: Cliente.',actor:'Director Zonal de Operaciones UAT'}
    ]
  }
];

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

const latestDate=new Date();
const DEFAULT_TO=latestDate.toISOString().slice(0,10);
const defaultFromDate=new Date(latestDate);defaultFromDate.setDate(defaultFromDate.getDate()-30);
const DEFAULT_FROM=defaultFromDate.toISOString().slice(0,10);
const EMPTY_FILTERS:Filters={type:'ALL',query:'',city:'',company:'ALL',client:'',point:'',post:'',status:'ALL',reporter:'',dateFrom:DEFAULT_FROM,dateTo:DEFAULT_TO};

type OperatorReport={reportId:string;type:NoveltyType;category:string;subcategory?:string;title:string;description:string;severity:'LOW'|'MEDIUM'|'HIGH'|'CRITICAL';status:string;occurredAt:string;createdAt:string;username:string;pointName:string;postName:string;clientName?:string;city?:string;companyCode?:string;companyName?:string;latitude?:number;longitude?:number;accuracyM?:number;photoCount?:number;source?:string;originCode?:string};
function fromOperatorReport(row:OperatorReport):Novelty{const fromConsole=row.source==='SGI_COMANDO';return {
  id:row.reportId,code:row.originCode||`OPR-${row.reportId.slice(0,8).toUpperCase()}`,type:row.type,subcategory:row.subcategory||row.category,
  status:row.status==='FINALIZED'?'FINALIZED':row.status==='APPROVED'?'APPROVED':row.status==='DISCARDED'?'DISCARDED':row.status==='CONFIRMED'?'CONFIRMED':'PENDING',critical:row.severity==='CRITICAL',
  company:row.companyName||'—',companyCode:row.companyCode||'',client:row.clientName||'—',city:row.city||'—',point:row.pointName||'—',post:row.postName||'—',zone:'',region:'',
  reportedBy:row.username||'Operador',reporterRole:'AGENT',createdAt:row.occurredAt||row.createdAt,description:row.description,
  latitude:row.latitude??null,longitude:row.longitude??null,accuracyM:row.accuracyM??null,photoCount:row.photoCount||0,reviewComment:'',reviewedBy:null,reviewedAt:null,clientVisible:false,sourceSystem:fromConsole?'SGI_COM':'SGI_OPR',
  audit:[{id:`received-${row.reportId}`,at:row.createdAt,title:fromConsole?'Registrado desde SGI: Comando':'Recibido desde SGI Operador',detail:row.title,actor:row.username||(fromConsole?'SGI: Comando':'Operador')}]
}}

const typeLabel=(type:NoveltyType)=>type==='FINDING'?'Hallazgo':type==='VULNERABILITY'?'Vulnerabilidad':'Incidente';
const typeClass=(type:NoveltyType)=>type==='FINDING'?'finding':type==='VULNERABILITY'?'vulnerability':'incident';
const statusLabel=(status:NoveltyStatus)=>status==='PENDING'?'Pendiente de confirmación':status==='CONFIRMED'?'Confirmada':status==='APPROVED'?'Aprobada':status==='FINALIZED'?'Finalizada':'Descartada';
const roleLabel=(role:ReporterRole)=>role==='SUPERVISOR'?'Supervisor':'Agente de Seguridad';
const statusClass=(status:NoveltyStatus)=>status==='PENDING'?'pending':status==='CONFIRMED'?'confirmed':status==='APPROVED'?'approved':status==='FINALIZED'?'finalized':'discarded';
const iconForType=(type:NoveltyType)=>type==='FINDING'?<Eye size={16}/>:type==='VULNERABILITY'?<ShieldCheck size={16}/>:<AlertTriangle size={16}/>;
const dateOnly=(value:string)=>value.slice(0,10);
const formatDateTime=(value:string)=>new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value));
const unique=(values:string[])=>Array.from(new Set(values)).sort((a,b)=>a.localeCompare(b,'es'));
const canReview=(user:UatUser)=>user==='coord'||user==='asistente';
function apiMessage(error:unknown,fallback:string){if(error instanceof Error){const body=(error as Error&{body?:string}).body;if(body){try{const parsed=JSON.parse(body);return parsed.message||parsed.error||fallback}catch{return body}}return error.message||fallback}return fallback}
function withinScope(row:Novelty,scope:Scope){if(scope.companies&&!scope.companies.includes(row.companyCode))return false;if(scope.zone&&row.zone!==scope.zone)return false;if(scope.region&&row.region!==scope.region)return false;return true}
function validateRange(from:string,to:string){if(!from||!to)return 'Debe elegir siempre una fecha inicio y una fecha fin.';if(to<from)return 'La fecha fin no puede ser menor que la fecha inicio.';const start=new Date(`${from}T00:00:00`);const max=new Date(start);max.setFullYear(max.getFullYear()+1);const end=new Date(`${to}T23:59:59`);return end>max?'El período consultado no puede ser mayor a 1 año.':''}
function subcategories(type:NoveltyType){return type==='FINDING'?FINDING_SUBCATEGORIES:type==='VULNERABILITY'?VULNERABILITY_SUBCATEGORIES:INCIDENT_SUBCATEGORIES}
function draftFrom(row:Novelty):EditableDraft{return {type:row.type,subcategory:row.subcategory,company:row.company,client:row.client,city:row.city,point:row.point,post:row.post,description:row.description,latitude:row.latitude,longitude:row.longitude}}

export default function NovedadesExecution(){
  const user=getUser();
  const scope=scopeByUser[user];
  const [records,setRecords]=useState<Novelty[]>([]);
  const [loading,setLoading]=useState(true);
  const [loadError,setLoadError]=useState('');
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [dateReset,setDateReset]=useState(0);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(EMPTY_FILTERS);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selectedId,setSelectedId]=useState<string|null>(null);
  const [editing,setEditing]=useState(false);
  const [draft,setDraft]=useState<EditableDraft|null>(null);
  const [reviewComment,setReviewComment]=useState('');
  const [modalError,setModalError]=useState('');
  const [decisionBusy,setDecisionBusy]=useState(false);
  const [actionNotice,setActionNotice]=useState('');
  const [view,setView]=useState<'NOVELTIES'|'SANCTIONS'>('NOVELTIES');
  const [total,setTotal]=useState(0);
  const [loaded,setLoaded]=useState(false);
  const [serverMetrics,setServerMetrics]=useState({pending:0,findings:0,vulnerabilities:0,incidents:0,critical:0,confirmed:0,all:0,allFindings:0,allVulnerabilities:0,allIncidents:0});
  const [catalog,setCatalog]=useState<{locations:{company:string;client:string;city:string;point:string;post:string}[];reporters:{company:string;reporter:string}[]}>({locations:[],reporters:[]});
  const [exportNotice,setExportNotice]=useState('');
  const [exportProgress,setExportProgress]=useState<string|null>(null);
  const [reloadTick,setReloadTick]=useState(0);
  const [metricsTick,setMetricsTick]=useState(0);

  /** Vuelve a pedir la página y los indicadores (al buscar, aprobar o descartar). Cambiar de página o pestaña no los recalcula. */
  const loadRecords=useCallback(async()=>{setReloadTick(x=>x+1);setMetricsTick(x=>x+1)},[]);

  // El backend ya aplica el alcance de compañía del usuario autenticado; las opciones salen de todos los Puntos del alcance.
  const locations=catalog.locations;
  const cities=useMemo(()=>unique(locations.map(x=>x.city)),[locations]);
  const companies=useMemo(()=>unique(locations.map(x=>x.company)),[locations]);
  const clients=useMemo(()=>unique(locations.map(x=>x.client)),[locations]);
  const points=useMemo(()=>filters.client?unique(locations.filter(x=>x.client===filters.client).map(x=>x.point)):[],[locations,filters.client]);
  const posts=useMemo(()=>filters.point?unique(locations.filter(x=>x.client===filters.client&&x.point===filters.point).map(x=>x.post)):[],[locations,filters.client,filters.point]);
  const reporters=useMemo(()=>filters.company!=='ALL'?unique(catalog.reporters.filter(x=>x.company===filters.company).map(x=>x.reporter)):[],[catalog.reporters,filters.company]);
  const dateError=useMemo(()=>validateRange(filters.dateFrom,filters.dateTo),[filters.dateFrom,filters.dateTo]);
  const appliedDateError=useMemo(()=>validateRange(appliedFilters.dateFrom,appliedFilters.dateTo),[appliedFilters.dateFrom,appliedFilters.dateTo]);

  /** Filtros como los entiende el servidor: vacío o "ALL" no filtra. */
  const serverParams=(f:Filters)=>({dateFrom:f.dateFrom,dateTo:f.dateTo,type:f.type,query:f.query.trim(),city:f.city,company:f.company,client:f.client,
    point:f.point,post:f.post,status:f.status,reporter:f.reporter});
  useEffect(()=>{
    let active=true;setLoaded(false);
    if(appliedDateError){setRecords([]);setTotal(0);setLoaded(true);return}
    api.operationalReportsPage({...serverParams(appliedFilters),offset:page*pageSize,limit:pageSize})
      .then(result=>{if(!active)return;setRecords((result.items as OperatorReport[]).map(fromOperatorReport));setTotal(result.total);setLoadError('');setLoaded(true)})
      .catch(()=>{if(!active)return;setRecords([]);setTotal(0);setLoadError('No fue posible consultar las novedades registradas.');setLoaded(true)});
    return()=>{active=false};
  },[appliedFilters,appliedDateError,page,pageSize,reloadTick,user]);
  // Tarjetas de todo el historial y pestañas del período aplicado. No se piden en cada página ni pestaña.
  useEffect(()=>{
    let active=true;
    if(appliedDateError)return;
    api.operationalReportsMetrics(appliedFilters.dateFrom,appliedFilters.dateTo).then(result=>{if(active)setServerMetrics(result)}).catch(()=>{});
    return()=>{active=false};
  },[metricsTick,user,appliedFilters.dateFrom,appliedFilters.dateTo,appliedDateError]);
  // "Reportado por" ofrece a quienes reportaron en el período consultado.
  useEffect(()=>{
    let active=true;
    if(appliedDateError)return;
    api.operationalReportsCatalog(appliedFilters.dateFrom,appliedFilters.dateTo).then(result=>{if(active)setCatalog(result)}).catch(()=>{if(active)setCatalog({locations:[],reporters:[]})});
    return()=>{active=false};
  },[user,appliedFilters.dateFrom,appliedFilters.dateTo,appliedDateError]);
  const rows=records;
  const lastPage=Math.max(0,Math.ceil(total/pageSize)-1);
  useEffect(()=>{if(loaded&&page>lastPage)setPage(lastPage)},[loaded,page,lastPage]);

  const selected=selectedId?records.find(x=>x.id===selectedId)??null:null;
  const dirty=Boolean(selected&&draft&&((editing&&JSON.stringify(draft)!==JSON.stringify(draftFrom(selected)))||reviewComment.trim()));
  const {requestClose,confirmDialog}=useUnsavedChanges(dirty,closeModal,decisionBusy);
  const metrics=serverMetrics;

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function selectType(type:Filters['type']){set('type',type);setAppliedFilters(previous=>({...previous,type}));setPage(0)}
  function setClient(value:string){setFilters(prev=>({...prev,client:value,point:'',post:''}))}
  function setPoint(value:string){setFilters(prev=>({...prev,point:value,post:''}))}
  function setCompany(value:string){setFilters(prev=>({...prev,company:value,reporter:''}))}
  function search(){if(dateError)return;setAppliedFilters({...filters});setPage(0);void loadRecords()}
  function clearFilters(){setDateReset(value=>value+1);setFilters(EMPTY_FILTERS);setAppliedFilters(EMPTY_FILTERS);setPage(0)}
  function openModal(row:Novelty){
    setSelectedId(row.id);setEditing(false);setDraft(draftFrom(row));setReviewComment('');setModalError('');
    void api.operationalReportHistory(row.id).then((history:any[])=>setRecords(current=>current.map(item=>item.id!==row.id?item:{...item,audit:[item.audit[0],...history.map(event=>({
      id:String(event.id),at:String(event.createdAt),title:event.action==='CONFIRM'?'Novedad confirmada':event.action==='APPROVE'?'Novedad aprobada':event.action==='FINALIZE'?'Novedad finalizada':'Novedad descartada',
      detail:event.comment||statusLabel(event.resultingStatus as NoveltyStatus),actor:`${event.actor} · ${roleLabelFromCode(event.actorRole)}`
    }))]}))).catch(()=>setModalError('No fue posible consultar la trazabilidad completa de la novedad.'))
  }
  function closeModal(){setSelectedId(null);setEditing(false);setDraft(null);setReviewComment('');setModalError('')}
  function updateDraft<K extends keyof EditableDraft>(key:K,value:EditableDraft[K]){setDraft(prev=>prev?{...prev,[key]:value}:prev)}

  function saveEdit(){
    if(!selected||!draft)return;
    if(!draft.description.trim()){setModalError('La descripción de la novedad es obligatoria.');return}
    if(!draft.subcategory){setModalError('La subcategoría es obligatoria.');return}
    setRecords(prev=>prev.map(row=>row.id!==selected.id?row:{...row,...draft,audit:[...row.audit,{id:`edit-${Date.now()}`,at:new Date().toISOString(),title:'Información editada en SGI: Comando',detail:'La novedad fue corregida antes de la decisión de revisión.',actor:userLabel(user)}]}));
    setEditing(false);setModalError('');
  }

  async function approve(){
    if(!selected||!canReview(user)||!['PENDING','CONFIRMED'].includes(selected.status))return;
    setDecisionBusy(true);setModalError('');
    try{const result=await api.approveOperationalReport(selected.id,reviewComment);setActionNotice(result.message);closeModal();await loadRecords()}
    catch(error){setModalError(apiMessage(error,'No fue posible aprobar la novedad.'))}finally{setDecisionBusy(false)}
  }

  async function discard(){
    if(!selected||!canReview(user)||!['PENDING','CONFIRMED'].includes(selected.status))return;
    if(!reviewComment.trim()){setModalError('Para descartar una novedad debe ingresar un comentario de revisión.');return}
    setDecisionBusy(true);setModalError('');
    try{const result=await api.discardOperationalReport(selected.id,reviewComment);setActionNotice(result.message);closeModal();await loadRecords()}
    catch(error){setModalError(apiMessage(error,'No fue posible descartar la novedad.'))}finally{setDecisionBusy(false)}
  }

  /** Todas las novedades con los filtros aplicados, pedidas al servidor por bloques. */
  async function exportCsv(){
    if(exportProgress!==null)return;
    setExportNotice('');setExportProgress('');
    try{
      // Cada bloque sigue desde la última fila del anterior (cursor del servidor), sin OFFSET ni indicadores.
      let cursor:{afterAt:string;afterId:string}|null=null,finished=false;
      const result=await exportCsvInBatches<Novelty>({
        filename:'novedades.csv',
        header:['Tipo','Código','Subcategoría','Descripción','Cliente','Compañía','Ciudad','Punto','Puesto','Reportado por','Fecha / Hora','Estado'],
        fetchPage:async(_offset,limit)=>{
          if(finished)return {items:[],total:0};
          const block=await api.operationalReportsExport({...serverParams(appliedFilters),limit,...(cursor??{})});
          cursor=block.nextAt&&block.nextId?{afterAt:block.nextAt,afterId:block.nextId}:null;
          finished=cursor===null;
          // El total solo viene en el primer bloque; exportCsvInBatches lo lee únicamente ahí.
          return {items:(block.items as OperatorReport[]).map(fromOperatorReport),total:block.total};
        },
        idOf:r=>r.id,
        toRows:r=>[[typeLabel(r.type),r.code,r.subcategory,r.description,r.client,r.company,r.city,r.point,r.post,r.reportedBy,formatDateTime(r.createdAt),statusLabel(r.status)]],
        onProgress:(done,all)=>setExportProgress(`${done.toLocaleString('es-EC')} de ${all.toLocaleString('es-EC')}`),
      });
      if(result.truncated)setExportNotice(`Se exportaron las ${result.exported.toLocaleString('es-EC')} novedades más recientes de ${result.total.toLocaleString('es-EC')} (máximo por archivo). Acote las fechas o los filtros para exportar el resto.`);
    }catch{setExportNotice('No fue posible exportar las novedades.')}
    finally{setExportProgress(null)}
  }

  return <div className="nov-page cj-pilot">
    <div className="nov-topbar"><div><div className="page-backline">Operaciones / Novedades</div><h1 id="cj-page-title" tabIndex={-1}>Novedades</h1><p>Revisión y aprobación de novedades reportadas desde SGI: Operador</p></div><div className="nov-scope"><ShieldCheck size={16}/>{scope.label}</div></div>

    <div className="cj-pilot__kpis">
      <Metric icon={<ClipboardCheck size={21}/>} label="Pendientes" detail="por revisar" value={metrics.pending} tone="blue"/>
      <Metric icon={<Eye size={21}/>} label="Hallazgos pendientes" detail="en revisión" value={metrics.findings} tone="teal"/>
      <Metric icon={<ShieldCheck size={21}/>} label="Vulnerabilidades pendientes" detail="en revisión" value={metrics.vulnerabilities} tone="amber"/>
      <Metric icon={<AlertTriangle size={21}/>} label="Incidentes pendientes" detail="en revisión" value={metrics.incidents} tone="red"/>
      <Metric icon={<CheckCircle2 size={21}/>} label="Confirmadas" detail="pendientes de aprobación" value={metrics.confirmed} tone="green"/>
      <Metric icon={<CircleAlert size={21}/>} label="Críticas" detail="pendientes" value={metrics.critical} tone="red"/>
    </div>

    <section className="nov-main-card">
      <div className="nov-tabs">
        <button type="button" className={view==='NOVELTIES'&&appliedFilters.type==='ALL'?'active':''} onClick={()=>{setView('NOVELTIES');selectType('ALL')}}>Todos ({metrics.all})</button>
        <button type="button" className={view==='NOVELTIES'&&appliedFilters.type==='FINDING'?'active':''} onClick={()=>{setView('NOVELTIES');selectType('FINDING')}}>Hallazgos ({metrics.allFindings})</button>
        <button type="button" className={view==='NOVELTIES'&&appliedFilters.type==='VULNERABILITY'?'active':''} onClick={()=>{setView('NOVELTIES');selectType('VULNERABILITY')}}>Vulnerabilidades ({metrics.allVulnerabilities})</button>
        <button type="button" className={view==='NOVELTIES'&&appliedFilters.type==='INCIDENT'?'active':''} onClick={()=>{setView('NOVELTIES');selectType('INCIDENT')}}>Incidentes ({metrics.allIncidents})</button>
        <button type="button" className={view==='SANCTIONS'?'active':''} onClick={()=>setView('SANCTIONS')}>Sanciones</button>
      </div>
      {view==='SANCTIONS'?<SanctionReviewPanel canReview={canReview(user)}/>:<>
      <FilterAccordion id="nov-search-filters">
        <label className="nov-main-search"><Search size={18}/><input value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por código, descripción o palabra clave…"/></label>

        <div className="cj-pilot__filters">
          <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cities.map(x=>({value:x,label:x}))]}/></Field>
          <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={setCompany} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companies.map(x=>({value:x,label:x}))]}/></Field>
          <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={setClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clients.map(x=>({value:x,label:x}))]}/></Field>
          <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={setPoint} disabled={!filters.client} searchPlaceholder="Buscar punto…" options={[{value:'',label:filters.client?'Todos':'Seleccione cliente primero'},...points.map(x=>({value:x,label:x}))]}/></Field>
          <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.post} onChange={value=>set('post',value)} disabled={!filters.point} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.point?'Todos':'Seleccione punto primero'},...posts.map(x=>({value:x,label:x}))]}/></Field>
          <Field label="Tipo de novedad"><SearchableSelect ariaLabel="Tipo de novedad" showSearch={false} value={filters.type} onChange={value=>set('type',value as Filters['type'])} options={[{"value":"ALL","label":"Todos"},{"value":"FINDING","label":"Hallazgos"},{"value":"VULNERABILITY","label":"Vulnerabilidades"},{"value":"INCIDENT","label":"Incidentes"}]}/></Field>
          <Field label="Estado"><SearchableSelect ariaLabel="Estado" showSearch={false} value={filters.status} onChange={value=>set('status',value as Filters['status'])} options={[{"value":"ALL","label":"Todos"},{"value":"PENDING","label":"Pendiente"},{"value":"CONFIRMED","label":"Confirmada"},{"value":"APPROVED","label":"Aprobada"},{"value":"FINALIZED","label":"Finalizada"},{"value":"DISCARDED","label":"Descartada"}]}/></Field>
          <Field label="Reportado por"><SearchableSelect ariaLabel="Reportado por" value={filters.reporter} onChange={value=>set('reporter',value)} disabled={filters.company==='ALL'} searchPlaceholder="Buscar persona…" options={[{value:'',label:filters.company!=='ALL'?'Todos':'Seleccione compañía primero'},...reporters.map(x=>({value:x,label:x}))]}/></Field>
          <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.dateFrom||null} onValueChange={value=>set('dateFrom',value??'')}/>
          <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.dateTo||null} onValueChange={value=>set('dateTo',value??'')}/>
        </div>
        <div className="nov-rule-note"><CircleAlert size={15}/><span>Para filtrar por Punto primero seleccione un Cliente; para Puesto seleccione un Punto; para Reportado por seleccione una Compañía. Las fechas son obligatorias y el rango máximo es 1 año.</span></div>
        {dateError&&<div className="nov-validation"><AlertTriangle size={16}/>{dateError}</div>}
        {loadError&&<div className="nov-validation"><AlertTriangle size={16}/>{loadError}</div>}
        {actionNotice&&<div className="cns-action-notice"><CheckCircle2 size={16}/><span>{actionNotice}</span><button type="button" onClick={()=>setActionNotice('')} aria-label="Cerrar mensaje"><X size={14}/></button></div>}
        <div className="nov-actions"><button type="button" className="primary" disabled={!!dateError} onClick={search}><Search size={16}/>Buscar</button><button type="button" onClick={clearFilters}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={exportCsv} disabled={!!dateError||!total||exportProgress!==null}><Upload size={16}/>{exportProgress!==null?`Exportando${exportProgress?` ${exportProgress}`:''}…`:'Exportar'}</button></div>{exportNotice&&<div className="form-error" role="status">{exportNotice}</div>}
      </FilterAccordion>

      <div className="nov-results-card">
        <div className="nov-results-head"><h3>Novedades ({total})</h3><span>Ordenado por <strong>Fecha más reciente</strong></span></div>
        <div className="nov-table-wrap"><DataTable caption="Novedades" className="nov-table"
          rows={rows} getRowId={row => row.id}
          emptyMessage={dateError?'Corrija el rango de fechas para consultar resultados.':'No se encontraron novedades con los filtros aplicados.'}
          loadingMessage={!loaded?'Consultando novedades…':undefined}
          rowClassName={row => row.critical&&row.status==='PENDING'?'critical':''}
          onRowClick={(row, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); openModal(row); }}
          columns={[
            {id: "type", header: "Tipo", cell: row => <span className={`nov-type ${typeClass(row.type)}`}>{iconForType(row.type)}{typeLabel(row.type)}</span>},
            {id: "code", header: "Código", cell: row => row.code},
            {id: "description", header: "Novedad / Descripción", cell: row => <><strong>{row.description.length>54?`${row.description.slice(0,54)}…`:row.description}</strong><small>{row.subcategory}</small></>},
            {id: "client", header: "Cliente", cell: row => row.client},
            {id: "location", header: "Punto / Puesto", cell: row => <><strong>{row.point}</strong><small>{row.post}</small></>},
            {id: "reporter", header: "Reportado por", cell: row => <strong>{row.reportedBy}</strong>},
            {id: "date", header: "Fecha / Hora", sortDirection: 'descending', cell: row => formatDateTime(row.createdAt)},
            {id: "status", header: "Estado", cell: row => <span className={`nov-status ${statusClass(row.status)}`}>{statusLabel(row.status)}</span>},
            {id: "view", header: "Detalle", cell: row => <button type="button" onClick={e=>{e.stopPropagation();openModal(row)}}>Ver <ChevronRight size={13}/></button>}
          ]}/></div>
        <TablePagination total={total} page={Math.min(page,lastPage)} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
      </div>
      </>}
    </section>

    {confirmDialog}
    {selected&&draft&&<SidePanel id="novelty-detail" mode="modal" size="lg" title={`${selected.code} · ${typeLabel(selected.type)}`} description="Registro recibido desde SGI Operador" onClose={()=>{if(!decisionBusy)void requestClose()}} actions={<>
      {canReview(user)&&['PENDING','CONFIRMED'].includes(selected.status)&&<button type="button" className="cj-side-panel__danger" disabled={decisionBusy} onClick={()=>void discard()}><Trash2 size={15} aria-hidden="true"/>Descartar</button>}
      {canReview(user)&&['PENDING','CONFIRMED'].includes(selected.status)&&<button type="button" className="cj-side-panel__primary" disabled={decisionBusy} onClick={()=>void approve()}><CheckCircle2 size={15} aria-hidden="true"/>Aprobar</button>}
    </>}>
      <div className="nov-detail-stack">
          <div className="nov-edit-grid three">
            <ModalField label="Tipo de novedad"><select value={draft.type} disabled={!editing} onChange={e=>{const next=e.target.value as NoveltyType;updateDraft('type',next);updateDraft('subcategory',subcategories(next)[0])}}>{(['FINDING','VULNERABILITY','INCIDENT'] as NoveltyType[]).map(x=><option key={x} value={x}>{typeLabel(x)}</option>)}</select></ModalField>
            <ModalField label="Subcategoría"><select value={draft.subcategory} disabled={!editing} onChange={e=>updateDraft('subcategory',e.target.value)}>{subcategories(draft.type).map(x=><option key={x}>{x}</option>)}</select></ModalField>
            <ModalField label="Estado"><input value={statusLabel(selected.status)} disabled/></ModalField>
          </div>
          <div className="nov-edit-grid three">
            <ModalField label="Cliente"><input value={draft.client} disabled={!editing} onChange={e=>updateDraft('client',e.target.value)}/></ModalField>
            <ModalField label="Ciudad"><input value={draft.city} disabled={!editing} onChange={e=>updateDraft('city',e.target.value)}/></ModalField>
            <ModalField label="Compañía"><input value={draft.company} disabled={!editing} onChange={e=>updateDraft('company',e.target.value)}/></ModalField>
          </div>
          <div className="nov-edit-grid two">
            <ModalField label="Punto"><input value={draft.point} disabled={!editing} onChange={e=>updateDraft('point',e.target.value)}/></ModalField>
            <ModalField label="Puesto"><input value={draft.post} disabled={!editing} onChange={e=>updateDraft('post',e.target.value)}/></ModalField>
          </div>
          <div className="nov-edit-grid two">
            <ModalField label="Reportado por"><input value={selected.reportedBy} disabled/></ModalField>
            <ModalField label="Cargo"><input value={roleLabel(selected.reporterRole)} disabled/></ModalField>
          </div>
          <div className="nov-edit-grid three">
            <ModalField label="Fecha y hora"><input value={formatDateTime(selected.createdAt)} disabled/></ModalField>
            <ModalField label="Coordenadas (opcional)"><div className="nov-coordinates"><Navigation size={15}/><input value={draft.latitude??''} placeholder="Sin ubicación" disabled={!editing} onChange={e=>updateDraft('latitude',e.target.value===''?null:Number(e.target.value))}/><input value={draft.longitude??''} placeholder="Sin ubicación" disabled={!editing} onChange={e=>updateDraft('longitude',e.target.value===''?null:Number(e.target.value))}/></div></ModalField>
            <ModalField label="Precisión GPS"><input value={selected.accuracyM!=null?`± ${Math.round(selected.accuracyM)} m`:''} placeholder="Sin dato" disabled/></ModalField>
          </div>

          <ModalField label="Descripción de la novedad">{editing
            ? <><textarea value={draft.description} maxLength={500} onChange={e=>updateDraft('description',e.target.value)}/><small className="nov-count">{draft.description.length}/500</small></>
            : <div className="nov-readonly-copy">{draft.description||'Sin descripción registrada.'}</div>}
          </ModalField>

          <PhotoEvidenceGallery eventId={selected.id} declaredCount={selected.photoCount}/>

          <div className="nov-audit"><h4>Historial / Trazabilidad</h4>{selected.audit.map(event=><article key={event.id}><i/><div><strong>{event.title}</strong><span>{formatDateTime(event.at)} · {event.actor}</span><small>{event.detail}</small></div></article>)}</div>

          {canReview(user)&&['PENDING','CONFIRMED'].includes(selected.status)
            ?<ModalField label="Comentario de revisión"><textarea value={reviewComment} maxLength={1000} onChange={event=>setReviewComment(event.target.value)} placeholder="Opcional para aprobar; obligatorio para descartar."/></ModalField>
            :<ModalField label="Comentario de revisión"><div className={`nov-readonly-copy${selected.reviewComment?'':' empty'}`}>{selected.reviewComment||'Sin revisión registrada.'}</div></ModalField>}
          {selected.status==='CONFIRMED'&&<div className="nov-publication confirmed"><CheckCircle2 size={16}/><span>Confirmada: pendiente de aprobación por Asistente de Operaciones o Coordinador de Compañía.</span></div>}
          {selected.status==='PENDING'&&canReview(user)&&<div className="nov-publication confirmed"><CheckCircle2 size={16}/><span>Puede aprobar esta novedad directamente o esperar su confirmación operativa. La decisión quedará en el historial.</span></div>}
          {selected.status==='APPROVED'&&<div className="nov-publication approved"><CheckCircle2 size={16}/><span>Aprobada: esta novedad está habilitada para SGI: Cliente.</span></div>}
          {selected.status==='FINALIZED'&&<div className="nov-publication finalized"><CheckCircle2 size={16}/><span>Finalizada: STC confirmó el cierre de la tarea asociada.</span></div>}
          {selected.status==='DISCARDED'&&<div className="nov-publication discarded"><Trash2 size={16}/><span>Descartada: se conserva en histórico y no se publica a SGI: Cliente.</span></div>}
          {modalError&&<div className="nov-modal-error"><AlertTriangle size={15}/>{modalError}</div>}
      </div>
    </SidePanel>}
  </div>
}

function userLabel(user:UatUser){return ({presidente:'Presidencia UAT',ggeneral:'Gerente General Ecuador UAT',dlatam:'Director Operaciones LATAM UAT',don:'Director Nacional de Operaciones UAT',dnacional:'Director Nacional de Operaciones UAT',dzonal:'Director Zonal de Operaciones UAT',jregional:'Jefe Regional de Operaciones UAT',coord:'Coordinador de Compañía UAT',asistente:'Asistente de Operaciones UAT',supervisor:'Supervisor UAT',agente:'Agente UAT',cliente:'Cliente UAT',monitor:'Monitor OBSINT UAT'}[user])}
function roleLabelFromCode(role:string){return ({AGENTE_SEGURIDAD:'Agente de Seguridad',SUPERVISOR_SEGURIDAD:'Supervisor de Seguridad',COORDINADOR_COMPANIA:'Coordinador de Compañía',ASISTENTE_COORDINACION:'Asistente de Operaciones'} as Record<string,string>)[role]??role}
function Metric({icon,label,detail,value,tone}:{icon:ReactNode;label:string;detail:string;value:number;tone:'blue'|'teal'|'amber'|'red'|'green'}){return <article><span className={tone}>{icon}</span><div><small>{label}</small><strong>{value}</strong><em>{detail}</em></div></article>}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}
function ModalField({label,children}:{label:string;children:ReactNode}){return <label className="nov-modal-field"><span>{label}</span>{children}</label>}
