import DataTable from '../ui/DataTable';
import {ConfirmDialog} from '../ui/ConfirmDialog';
import {useEffect,useMemo,useRef,useState,type RefObject} from 'react';
import PatrolPlan,{PatrolPlanPicker} from '../components/PatrolPlan';
import {
  AlertTriangle,
  CalendarDays,
  Camera,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  ClipboardList,
  Clock3,
  FileImage,
  History,
  Info,
  MapPin,
  Plus,
  Radar,
  Save,
  Search,
  ShieldCheck,
  Trash2,
  Download,
  Upload,
  X,
} from 'lucide-react';
import StandardGallery,{type StandardImageRef,uploadStandardImages,uploadSummary} from '../components/StandardGallery';
import MatchThresholdField from '../components/MatchThresholdField';
import RadiusField from '../components/RadiusField';
import {ApiError,api,getUser} from '../api';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import {DateInput} from '../ui/DateInput';
import FeedbackNotice from '../ui/FeedbackNotice';
import {useUnsavedChanges} from '../ui/useUnsavedChanges';
import '../ui/ConfigurationPages.css';
import ProtocolLibraryModal from '../components/ProtocolLibraryModal';
import {obsintConfigApi,type ObsintDeviceSchedule} from '../obsint/obsintApi';
import PathArrow from '../ui/PathArrow';

type PointPost={postId:string;postCode:string;postName:string;tier:string;state:string;securityDomain?:'PHYSICAL'|'ELECTRONIC'};
type PointContext={pointId:string;pointName:string;pointCode:string;clientName:string;companyName:string;serviceName:string;serviceCode:string;posts:PointPost[]};
type ProtocolStatus='BORRADOR'|'INACTIVO'|'ACTIVO';
type Evidence={id:string;consignmentId:string;sortOrder:number;name:string;description:string;evidenceType:'PHOTO'|'DOCUMENT'|'TEXT'|'CONFIRMATION';required:boolean;hasStandardImage:boolean;standardImages:StandardImageRef[];standardImageVersion:number;standardImageNotes:string;visintEnabled:boolean;matchThreshold?:number|null};
type Item={id:string;protocolId:string;code:string;title:string;instruction:string;priority:'LOW'|'MEDIUM'|'HIGH'|'CRITICAL';status:string;scopeType:'POINT'|'POSTS';postIds:string[];electronicDeviceIds:string[];obsint:boolean;validityType:'PERMANENT'|'TEMPORARY';validityFrom?:string|null;validityUntil?:string|null;applicationType:'ALL_TIME'|'CALENDAR';applicationDaysJson:string;applicationTimeFrom?:string|null;applicationTimeTo?:string|null;acknowledgmentRequired:boolean;confirmationRequired:boolean;evidenceRequired:boolean;gpsRequired:boolean;observationRequired:boolean;expectedLocationMode:'NONE'|'ATS'|'GPS';atsPackageId?:string|null;atsX?:number|null;atsY?:number|null;expectedLatitude?:number|null;expectedLongitude?:number|null;expectedRadiusM?:number|null;publishedAt?:string|null;updatedBy:string;evidences:Evidence[]};
type Protocol={id:string;seriesId:string;basedOnProtocolId?:string|null;pointId:string;code:string;name:string;description:string;status:ProtocolStatus;versionNo:number;publishedAt?:string|null;activatedAt?:string|null;updatedBy:string;consignments:Item[]};
type AtsMeta={id:string;revisionNo:number;planOriginalFilename?:string|null};
type Tab='DEFINICION'|'CONSIGNA'|'ALCANCE'|'APLICACION'|'EVIDENCIAS'|'TRAZABILIDAD';
type ConfirmState={title:string;message:string;confirmLabel:string;tone:'danger'|'warning';run:()=>Promise<void>};
type SaveFeedback={target:'item'|'protocol';tone:'success'|'error';message:string};

function saveFailure(error:unknown, subject:string){
  const prefix=`No se pudo guardar ${subject}.`;
  if(error instanceof ApiError){
    if(error.status===401)return `${prefix} La sesión venció. Los cambios siguen en el formulario.`;
    if(error.status===403)return `${prefix} No tiene permisos para guardar los cambios.`;
    if(error.status===409)return `${prefix} La versión cambió o dejó de ser editable. Los cambios siguen en el formulario.`;
    if(error.status===400||error.status===422)return `${prefix} Revise los datos ingresados y vuelva a intentar.`;
  }
  return `${prefix} Los cambios siguen en el formulario. Vuelva a intentar.`;
}

const MAX_CONSIGNMENTS_PER_PROTOCOL=20;
const DAYS=[['MON','Lun'],['TUE','Mar'],['WED','Mié'],['THU','Jue'],['FRI','Vie'],['SAT','Sáb'],['SUN','Dom']] as const;
const TABS:{key:Tab;label:string;short:string}[]=[
  {key:'DEFINICION',label:'Definición',short:'1'},
  {key:'CONSIGNA',label:'Consigna',short:'2'},
  {key:'ALCANCE',label:'Alcance',short:'3'},
  {key:'APLICACION',label:'Aplicación',short:'4'},
  {key:'EVIDENCIAS',label:'Evidencias',short:'5'},
  {key:'TRAZABILIDAD',label:'Trazabilidad',short:'6'},
];

const priorityLabel=(p:string)=>p==='CRITICAL'?'Crítica':p==='HIGH'?'Alta':p==='LOW'?'Baja':'Media';
const statusLabel=(s:ProtocolStatus)=>s==='BORRADOR'?'Borrador':s==='ACTIVO'?'Activo':'Inactivo';
const validityLabel=(v:string)=>v==='TEMPORARY'?'Temporal':'Permanente';
const applicationLabel=(v:string)=>v==='CALENDAR'?'Calendario':'Todo el tiempo';
const locationModeLabel=(v:string)=>v==='ATS'?'Plano ATS':v==='GPS'?'Coordenadas':'Sin ubicación';
const errorText=(e:unknown)=>{
  if(e instanceof ApiError){
    if(e.status===0)return 'No se pudo conectar con el servidor. Verifique que el backend esté activo y vuelva a intentar.';
    let detail='';let reference='';
    try{const body=JSON.parse(e.body) as Record<string,unknown>;for(const key of ['message','error','title','details'])if(typeof body[key]==='string'&&body[key].trim()){const value=body[key].trim();if(/internal server error|unexpected error/i.test(value))continue;const id=value.match(/error id\s*[: ]\s*([\w-]+)/i);if(id)reference=id[1];else detail=value;break}const id=body.id??body.errorId;if(typeof id==='string')reference=id}catch{detail=e.body.trim()}
    if(detail)return `No se pudo completar la operación (HTTP ${e.status}): ${detail.slice(0,700)}${detail.length>700?'…':''}`;
    if(e.status===401||e.status===403)return 'No tiene permisos para modificar las Consignas de este Punto.';
    if(e.status===404)return 'No se encontró el Protocolo, la Consigna o la Evidencia. Actualice la pantalla y vuelva a seleccionarlos.';
    if(e.status===409)return 'La versión ya fue publicada y no se puede modificar. Cree una nueva versión en borrador.';
    if(e.status>=500)return `Error interno al guardar (HTTP ${e.status}). Revise el backend y sus migraciones${reference?` · referencia ${reference}`:''}.`;
    return `La solicitud fue rechazada (HTTP ${e.status}). Revise los datos ingresados.`;
  }
  if(e instanceof TypeError&&/fetch/i.test(e.message))return 'No se pudo contactar a la API. Compruebe la URL del backend, CORS y que el servicio esté iniciado.';
  return e instanceof Error?e.message:String(e);
};
const consignmentInputProblem=(item:Item,posts:PointPost[])=>{
  if(!item.title.trim())return `${item.code}: ingrese el título de la Consigna.`;
  if(!item.instruction.trim())return `${item.code}: escriba la instrucción que debe seguir el Agente.`;
  if(item.instruction.length>500)return `${item.code}: la instrucción no puede superar 500 caracteres.`;
  if(item.scopeType==='POSTS'&&!item.postIds.length&&!item.electronicDeviceIds.length&&!item.obsint)return `${item.code}: seleccione al menos una Unidad u OBSINT, o cambie el alcance a «Todo el Punto».`;
  if(item.scopeType==='POSTS'&&item.postIds.some(id=>!posts.some(post=>post.postId===id&&post.securityDomain!=='ELECTRONIC')))return `${item.code}: uno de los Puestos seleccionados ya no pertenece a este Punto. Actualice la pantalla.`;
  if(item.scopeType==='POSTS'&&item.electronicDeviceIds.some(id=>!posts.some(post=>post.postId===id&&post.securityDomain==='ELECTRONIC')))return `${item.code}: uno de los Dispositivos seleccionados ya no pertenece a este Punto. Actualice la pantalla.`;
  if(item.validityType==='TEMPORARY'&&(!item.validityFrom||!item.validityUntil||new Date(item.validityUntil)<=new Date(item.validityFrom)))return `${item.code}: indique «Vigente desde» y «Vigente hasta»; la fecha final debe ser posterior a la inicial.`;
  if(item.applicationType==='CALENDAR'){
    let days:string[]=[];try{days=JSON.parse(item.applicationDaysJson||'[]')}catch{return `${item.code}: no se pudo leer el calendario. Seleccione nuevamente los días de aplicación.`}
    if(!days.length)return `${item.code}: seleccione al menos un día de aplicación.`;
    if(!item.applicationTimeFrom||!item.applicationTimeTo)return `${item.code}: indique la hora «Desde» y «Hasta» del calendario.`;
  }
  if(item.expectedLocationMode==='ATS'&&(item.atsX==null||item.atsY==null))return `${item.code}: haga clic sobre el plano ATS para indicar la ubicación esperada.`;
  if(item.expectedLocationMode==='GPS'&&(item.expectedLatitude==null||item.expectedLongitude==null))return `${item.code}: ingrese latitud y longitud esperadas.`;
  if(item.expectedLocationMode==='GPS'&&(item.expectedLatitude! < -90||item.expectedLatitude! > 90||item.expectedLongitude! < -180||item.expectedLongitude! > 180))return `${item.code}: la latitud debe estar entre -90 y 90 y la longitud entre -180 y 180.`;
  if(item.evidenceRequired&&!item.evidences.length)return `${item.code}: agregue al menos una Evidencia en la pestaña «Evidencias» o desactive «Requiere evidencia».`;
  return '';
};
const cloneItem=(i:Item):Item=>({...i,postIds:[...i.postIds],electronicDeviceIds:[...(i.electronicDeviceIds??[])],evidences:i.evidences.map(e=>({...e}))});
const editorValues=(value:unknown)=>JSON.stringify(value,(_key,field)=>field===null?undefined:field);
const itemAppliesToPost=(item:Item,post:PointPost)=>item.scopeType==='POINT'||(post.securityDomain==='ELECTRONIC'?item.electronicDeviceIds.includes(post.postId):item.postIds.includes(post.postId));
const protocolAppliesToPost=(protocol:Protocol,post:PointPost)=>!post.postId||!protocol.consignments.length||protocol.consignments.some(item=>itemAppliesToPost(item,post));
const protocolCoverageCount=(protocol:Protocol,posts:PointPost[])=>posts.filter(post=>protocolAppliesToPost(protocol,post)).length;
const postScopeLabel=(item:Item,posts:PointPost[])=>item.scopeType==='POINT'?'Todo el punto':posts.filter(post=>post.securityDomain==='ELECTRONIC'?item.electronicDeviceIds.includes(post.postId):item.postIds.includes(post.postId)).map(post=>post.postCode).join(', ');
/** OBSINT es un "puesto" más: la consigna la verifica el Monitorista OBSINT por cámara (Consola / OBSINT). */
const scopeLabel=(item:Item,posts:PointPost[])=>[postScopeLabel(item,posts),item.obsint?'OBSINT':''].filter(Boolean).join(' + ')||'Sin Puestos';

/*
 * Horario contratado de cada dispositivo OBSINT, para guiar en Alcance cuándo basta una consigna y cuándo conviene una por dispositivo.
 * Misma regla que la sugerencia de horario de la tarea OBSINT (ObsintConfigResource.scheduleSuggestion): la tarea toma el horario sola
 * solo si los dispositivos de la consigna tienen un único horario activo y es el mismo para todos.
 */
const DAY_SHORT=['Lun','Mar','Mié','Jue','Vie','Sáb','Dom'];
const hhmm=(value:string|null)=>value?value.slice(0,5):'--:--';
const daysText=(mask:number|null)=>{
  if(!mask)return 'sin días';
  if(mask===127)return 'todos los días';
  if(mask===31)return 'Lun a Vie';
  if(mask===63)return 'Lun a Sáb';
  return DAY_SHORT.filter((_,i)=>(mask&(1<<i))!==0).join(', ');
};
type DeviceScheduleInfo={code:string;key:string;text:string;ok:boolean};
const deviceScheduleInfo=(device:ObsintDeviceSchedule):DeviceScheduleInfo=>{
  if(!device.shifts.length)return {code:device.code,key:`none:${device.deviceId}`,text:'Sin horario contratado',ok:false};
  if(device.shifts.length>1)return {code:device.code,key:`many:${device.deviceId}`,text:`Varios horarios: ${device.shifts.map(s=>`${hhmm(s.start)}–${hhmm(s.end)}`).join(' / ')}`,ok:false};
  const s=device.shifts[0];
  return {code:device.code,key:`${s.start}|${s.end}|${s.dayMask}`,text:`${hhmm(s.start)}–${hhmm(s.end)} · ${daysText(s.dayMask)}`,ok:true};
};
type ObsintGuide={info:string;tone:'ok'|'warn'|null;message:string};
const obsintGuideFor=(item:Item,devices:ObsintDeviceSchedule[]):ObsintGuide|null=>{
  const active=devices.filter(d=>d.active).map(d=>({id:d.deviceId,...deviceScheduleInfo(d)}));
  if(!active.length)return null;
  const distinct=new Set(active.map(d=>d.key)).size>1;
  const info=active.length===1
    ?`Este Punto tiene 1 dispositivo OBSINT (${active[0].code} · ${active[0].text}). Basta una consigna para él.`
    :distinct
      ?`Los ${active.length} dispositivos OBSINT tienen horarios distintos. Cree una consigna por dispositivo (o por grupo con el mismo horario) para que cada tarea OBSINT tome su horario sola.`
      :`Los ${active.length} dispositivos OBSINT tienen el mismo horario (${active[0].text}). Puede usar una sola consigna para todos, o una por dispositivo si la instrucción cambia.`;
  const selected=item.scopeType==='POSTS'?active.filter(d=>item.electronicDeviceIds.includes(d.id)):[];
  const wholePoint=!selected.length&&item.obsint;
  const covered=selected.length?selected:wholePoint?active:[];
  if(!covered.length)return {info,tone:null,message:''};
  const mixed=new Set(covered.map(d=>d.key)).size>1;
  if(mixed)return {info,tone:'warn',message:wholePoint
    ?`Con la casilla OBSINT y sin marcar dispositivos, esta consigna cubre todos los dispositivos OBSINT del Punto (${covered.map(d=>d.code).join(', ')}), que tienen horarios distintos. La tarea OBSINT no tomará el horario sola: elija «Unidades específicas» y marque solo los dispositivos con el mismo horario.`
    :`Esta consigna cubre dispositivos con horarios distintos (${covered.map(d=>`${d.code}: ${d.text}`).join(' · ')}). La tarea OBSINT no tomará el horario sola: deje marcados solo los de un mismo horario y cree otra consigna para el resto.`};
  const bad=covered.find(d=>!d.ok);
  if(bad)return {info,tone:'warn',message:`${bad.code}: ${bad.text.toLowerCase()}. En la tarea OBSINT deberá escribir el horario a mano.`};
  return {info,tone:'ok',message:`La tarea OBSINT de esta consigna tomará sola el horario ${covered[0].text}${covered.length>1?` (${covered.length} dispositivos)`:''}.`};
};

export default function ConsignasConfig({point,onBack,onOpenComponents,leaveGuard}:{point:PointContext;onBack:()=>void;onOpenComponents?:()=>void;leaveGuard?:RefObject<(() => Promise<boolean>)|null>}){
  const [protocols,setProtocols]=useState<Protocol[]>([]);
  const [currentProtocol,setCurrentProtocol]=useState<Protocol|null>(null);
  const [selectedPostId,setSelectedPostId]=useState(point.posts.find(post=>post.state!=='INACTIVE')?.postId??point.posts[0]?.postId??'');
  const [postQuery,setPostQuery]=useState('');
  const [postsCollapsed,setPostsCollapsed]=useState(false);
  const [protocolsCollapsed,setProtocolsCollapsed]=useState(false);
  const [protocolQuery,setProtocolQuery]=useState('');
  const [selectedProtocolId,setSelectedProtocolId]=useState('');
  const [selectedItemId,setSelectedItemId]=useState('');
  const [draft,setDraft]=useState<Item|null>(null);
  const [protocolName,setProtocolName]=useState('');
  const [protocolDescription,setProtocolDescription]=useState('');
  const [tab,setTab]=useState<Tab>('DEFINICION');
  const [error,setError]=useState('');
  const [notice,setNotice]=useState('');
  const [saveFeedback,setSaveFeedback]=useState<SaveFeedback|null>(null);
  const [loading,setLoading]=useState(true);
  const [saving,setSaving]=useState(false);
  const [history,setHistory]=useState<Protocol[]|null>(null);
  const [libraryMode,setLibraryMode]=useState<'import'|'export'|null>(null);
  const [confirmState,setConfirmState]=useState<ConfirmState|null>(null);
  const [confirmBusy,setConfirmBusy]=useState(false);
  const [confirmError,setConfirmError]=useState('');
  const [selectedEvidenceId,setSelectedEvidenceId]=useState('');
  const [standardUrl,setStandardUrl]=useState('');
  const standardRef=useRef('');
  const photoInput=useRef<HTMLInputElement>(null);
  const [ats,setAts]=useState<AtsMeta|null>(null);
  const [planUrl,setPlanUrl]=useState('');
  const [planOpen,setPlanOpen]=useState(false);
  const planRef=useRef('');
  const stepTabsRef=useRef<HTMLDivElement>(null);
  // Dispositivos OBSINT con su horario contratado; si falla la consulta, Alcance funciona igual sin la guía.
  const [obsintDevices,setObsintDevices]=useState<ObsintDeviceSchedule[]>([]);
  const hasElectronic=point.posts.some(post=>post.securityDomain==='ELECTRONIC');
  useEffect(()=>{
    let alive=true;setObsintDevices([]);
    if(hasElectronic)obsintConfigApi.deviceSchedules(point.pointId).then(rows=>{if(alive)setObsintDevices(rows)}).catch(()=>{});
    return()=>{alive=false};
  },[point.pointId,hasElectronic]);
  const deviceSchedules=useMemo(()=>new Map(obsintDevices.map(device=>[device.deviceId,deviceScheduleInfo(device)])),[obsintDevices]);
  const obsintGuide=useMemo(()=>draft?obsintGuideFor(draft,obsintDevices):null,[draft,obsintDevices]);
  const cameraCount=useMemo(()=>new Map(obsintDevices.map(device=>[device.deviceId,device.cameras])),[obsintDevices]);
  /** Dispositivos OBSINT marcados en la consigna que no tienen cámaras: su tarea OBSINT saldría sin cámaras. */
  const devicesWithoutCameras=useMemo(()=>draft&&draft.scopeType==='POSTS'
    ?obsintDevices.filter(device=>device.active&&device.cameras===0&&draft.electronicDeviceIds.includes(device.deviceId)):[],[draft,obsintDevices]);

  useEffect(()=>{
    const frame=requestAnimationFrame(()=>{
      const container=stepTabsRef.current;
      const active=container?.querySelector<HTMLButtonElement>('.active');
      if(!container||!active)return;
      const inset=12;
      const containerRect=container.getBoundingClientRect();
      const activeRect=active.getBoundingClientRect();
      const left=activeRect.left-containerRect.left+container.scrollLeft;
      const right=left+activeRect.width;
      const visibleLeft=container.scrollLeft+inset;
      const visibleRight=container.scrollLeft+container.clientWidth-inset;
      if(left<visibleLeft)container.scrollTo({left:Math.max(0,left-inset)});
      else if(right>visibleRight)container.scrollTo({left:right-container.clientWidth+inset});
    });
    return ()=>cancelAnimationFrame(frame);
  },[tab,selectedProtocolId,selectedItemId]);

  const revokeStandard=()=>{if(standardRef.current)URL.revokeObjectURL(standardRef.current);standardRef.current='';setStandardUrl('')};
  const setStandard=(u:string)=>{revokeStandard();standardRef.current=u;setStandardUrl(u)};
  const revokePlan=()=>{if(planRef.current)URL.revokeObjectURL(planRef.current);planRef.current='';setPlanUrl('')};
  const setPlan=(u:string)=>{revokePlan();planRef.current=u;setPlanUrl(u)};

  const selectedProtocol=protocols.find(p=>p.id===selectedProtocolId)??null;
  const isDraft=selectedProtocol?.status==='BORRADOR';
  const canManageLibrary=['presidente','ggeneral','dlatam','don','dnacional','dzonal','jregional','coord','asistente'].includes(getUser());
  const selectedEvidence=draft?.evidences.find(e=>e.id===selectedEvidenceId)??null;
  const selectedPost=point.posts.find(post=>post.postId===selectedPostId)??point.posts[0]??null;
  const selectedPostIsInactive=selectedPost?.state==='INACTIVE';
  const activePosts=point.posts.filter(post=>post.state!=='INACTIVE');
  const inactivePosts=point.posts.filter(post=>post.state==='INACTIVE');
  const canEditSelected=!!selectedPostId&&!selectedPostIsInactive;
  const canEditDraft=!!isDraft&&canEditSelected;
  const savedItem=selectedProtocol?.consignments.find(item=>item.id===draft?.id);
  useEffect(()=>setSaveFeedback(null),[selectedProtocolId,selectedItemId,selectedPostId]);
  const dirty=canEditDraft&&(
    protocolName!==(selectedProtocol?.name??'') || protocolDescription!==(selectedProtocol?.description??'') ||
    Boolean(draft&&savedItem&&editorValues(draft)!==editorValues(cloneItem(savedItem)))
  );
  const {allowDiscard,requestClose,confirmDialog:discardDialog}=useUnsavedChanges(dirty,onBack,saving||confirmBusy,'Seguir editando');
  useEffect(()=>{
    if(!leaveGuard)return;
    leaveGuard.current=allowDiscard;
    return()=>{leaveGuard.current=null};
  },[leaveGuard,allowDiscard]);

  async function leaveFor(action:()=>void) {
    if(await allowDiscard())action();
  }

  const load=async(preferProtocol?:string,preferItem?:string,preferEvidence?:string)=>{
    setLoading(true);setError('');
    try{
      const [rows,current]=await Promise.all([api.consignmentProtocols(point.pointId),api.currentConsignmentProtocol(point.pointId)]) as [Protocol[],Protocol|null];
      setProtocols(rows);
      setCurrentProtocol(current??null);
      const postId=selectedPostId||point.posts.find(post=>post.state!=='INACTIVE')?.postId||point.posts[0]?.postId||'';
      const selected=point.posts.find(post=>post.postId===postId)??point.posts[0];
      if(!selectedPostId&&postId)setSelectedPostId(postId);
      const visible=selected?rows.filter(protocol=>protocolAppliesToPost(protocol,selected)):rows;
      const p=(preferProtocol?rows.find(x=>x.id===preferProtocol):rows.find(x=>x.id===selectedProtocolId))??visible[0]??rows[0]??null;
      const item=(preferItem?p?.consignments.find(x=>x.id===preferItem):p?.consignments.find(x=>x.id===selectedItemId))??p?.consignments[0]??null;
      setSelectedProtocolId(p?.id??'');
      setProtocolName(p?.name??'');
      setProtocolDescription(p?.description??'');
      setSelectedItemId(item?.id??'');
      setDraft(item?cloneItem(item):null);
      const ev=(preferEvidence?item?.evidences.find(x=>x.id===preferEvidence):item?.evidences[0])??null;
      setSelectedEvidenceId(ev?.id??'');
      revokeStandard();
      
    }catch(e){setError(errorText(e))}finally{setLoading(false)}
  };

  const loadAts=async()=>{
    try{
      const meta=await api.atsCurrent(point.pointId) as AtsMeta|null;
      setAts(meta);
      if(meta){
        const blob=await api.atsPlan(point.pointId) as Blob;
        setPlan(URL.createObjectURL(blob));
      }
    }catch{
      setAts(null);
      revokePlan();
    }
  };

  useEffect(()=>{void load();void loadAts();return()=>{revokeStandard();revokePlan()}},[point.pointId]);

  

  const visiblePosts=useMemo(()=>point.posts.filter(post=>!postQuery.trim()||`${post.postCode} ${post.postName}`.toLowerCase().includes(postQuery.trim().toLowerCase())),[point.posts,postQuery]);
  const filteredProtocols=useMemo(()=>{
    const q=protocolQuery.trim().toLowerCase();
    return protocols
      .filter(protocol=>{const unit=point.posts.find(post=>post.postId===selectedPostId);return !unit||protocolAppliesToPost(protocol,unit)})
      .filter(protocol=>!q||`${protocol.code} ${protocol.name}`.toLowerCase().includes(q))
      .sort((a,b)=>a.code.localeCompare(b.code));
  },[protocols,selectedPostId,protocolQuery]);

  const totalConsignments=protocols.reduce((sum,protocol)=>sum+protocol.consignments.length,0);
  const evidenceCount=protocols.reduce((sum,protocol)=>sum+protocol.consignments.filter(item=>item.evidenceRequired).length,0);
  const gpsCount=protocols.reduce((sum,protocol)=>sum+protocol.consignments.filter(item=>item.gpsRequired).length,0);
  const protocolCount=protocols.length;
  const activeCoverage=selectedProtocol?protocolCoverageCount(selectedProtocol,point.posts):0;

  const selectPost=async(postId:string)=>{
    if(postId===selectedPostId || !await allowDiscard())return;
    setSelectedPostId(postId);
    const unit=point.posts.find(post=>post.postId===postId);
    const nextProtocol=protocols.find(protocol=>unit&&protocolAppliesToPost(protocol,unit))??protocols[0]??null;
    setSelectedProtocolId(nextProtocol?.id??'');
    setProtocolName(nextProtocol?.name??'');
    setProtocolDescription(nextProtocol?.description??'');
    const nextItem=nextProtocol?.consignments[0]??null;
    setSelectedItemId(nextItem?.id??'');
    setDraft(nextItem?cloneItem(nextItem):null);
    setSelectedEvidenceId(nextItem?.evidences[0]?.id??'');
    revokeStandard();
    
    setTab('DEFINICION');
  };

  const chooseProtocol=async(p:Protocol)=>{
    if(p.id===selectedProtocolId || !await allowDiscard())return;
    setSelectedProtocolId(p.id);
    setProtocolName(p.name);
    setProtocolDescription(p.description);
    const item=p.consignments[0]??null;
    setSelectedItemId(item?.id??'');
    setDraft(item?cloneItem(item):null);
    setSelectedEvidenceId(item?.evidences[0]?.id??'');
    revokeStandard();
    
    setTab('DEFINICION');
  };

  const chooseItem=async(i:Item)=>{
    if(i.id===selectedItemId || !await allowDiscard())return;
    setProtocolName(selectedProtocol?.name??'');
    setProtocolDescription(selectedProtocol?.description??'');
    setSelectedItemId(i.id);
    setDraft(cloneItem(i));
    setSelectedEvidenceId(i.evidences[0]?.id??'');
    revokeStandard();
    
    setTab('CONSIGNA');
  };

  const createProtocol=async()=>{if(!canEditSelected||!await allowDiscard())return;try{const p=await api.createConsignmentProtocol({pointId:point.pointId,name:'Nuevo protocolo de consignas'}) as Protocol;await load(p.id);setNotice(`${p.code} creado como borrador.`)}catch(e){setError(errorText(e))}};
  const forkProtocol=async()=>{if(!selectedProtocol||!canEditSelected||!await allowDiscard())return;try{const p=await api.forkConsignmentProtocol(selectedProtocol.id) as Protocol;await load(p.id,p.consignments[0]?.id);setNotice(`Se creó ${p.code} v${p.versionNo} como borrador editable.`)}catch(e){setError(errorText(e))}};
  const saveProtocol=async()=>{
    if(!selectedProtocol||!canEditDraft||saving)return;
    setSaveFeedback(null);setError('');setNotice('');
    if(!protocolName.trim()){
      setSaveFeedback({target:'protocol',tone:'error',message:'Ingrese el nombre del protocolo antes de guardar.'});
      return;
    }
    setSaving(true);
    try{
      const saved=await api.saveConsignmentProtocol(selectedProtocol.id,{name:protocolName,description:protocolDescription}) as Protocol;
      setProtocols(previous=>previous.map(protocol=>protocol.id===saved.id?saved:protocol));
      setProtocolName(current=>current===protocolName?saved.name:current);
      setProtocolDescription(current=>current===protocolDescription?saved.description:current);
      setSaveFeedback({target:'protocol',tone:'success',message:'Borrador del protocolo guardado.'});
    }catch(e){
      setSaveFeedback({target:'protocol',tone:'error',message:saveFailure(e,'el protocolo')});
    }finally{setSaving(false)}
  };
  const publishProtocol=async()=>{if(!selectedProtocol||!canEditDraft||saving)return;if(draft&&savedItem&&editorValues(draft.evidences)!==editorValues(savedItem.evidences)){setError('Guarde los cambios de Evidencias antes de publicar el Protocolo.');return}if(!protocolName.trim()){setError('Ingrese el nombre del Protocolo antes de publicar.');return}if(!selectedProtocol.consignments.length){setError('Agregue al menos una Consigna antes de publicar.');return}const rows=selectedProtocol.consignments.map(item=>item.id===draft?.id?draft:item);for(const item of rows){const problem=consignmentInputProblem(item,point.posts);if(problem){setError(problem);if(item.id===draft?.id)setTab(problem.includes('Puesto')?'ALCANCE':problem.includes('vigencia')||problem.includes('calendario')||problem.includes('plano')||problem.includes('latitud')?'APLICACION':problem.includes('Evidencia')?'EVIDENCIAS':'CONSIGNA');else if(!dirty){setSelectedItemId(item.id);setDraft(cloneItem(item));setTab(problem.includes('Puesto')?'ALCANCE':problem.includes('vigencia')||problem.includes('calendario')||problem.includes('plano')||problem.includes('latitud')?'APLICACION':problem.includes('Evidencia')?'EVIDENCIAS':'CONSIGNA')}return}const missing=item.evidences.find(e=>e.visintEnabled&&!e.hasStandardImage);if(missing){setError(`${item.code}: la evidencia «${missing.name}» requiere al menos una foto estándar para publicar.`);if(item.id!==draft?.id&&!dirty){setSelectedItemId(item.id);setDraft(cloneItem(item))}setTab('EVIDENCIAS');return}}setSaving(true);try{if(draft)await saveItemInternal();await api.saveConsignmentProtocol(selectedProtocol.id,{name:protocolName,description:protocolDescription});const p=await api.publishConsignmentProtocol(selectedProtocol.id) as Protocol;await load(p.id,selectedItemId,selectedEvidenceId);setNotice('Versión publicada en estado Inactivo. Actívela cuando deba entrar en operación.')}catch(e){setError(errorText(e))}finally{setSaving(false)}};
  const activateProtocol=async()=>{if(!selectedProtocol||!canEditSelected)return;try{const p=await api.activateConsignmentProtocol(selectedProtocol.id) as Protocol;await load(p.id,selectedItemId,selectedEvidenceId);setNotice(`${p.code} quedó como Protocolo Activo de Consignas.`)}catch(e){setError(errorText(e))}};
  const deactivateProtocol=async()=>{if(!selectedProtocol||!canEditSelected)return;try{const p=await api.deactivateConsignmentProtocol(selectedProtocol.id) as Protocol;await load(p.id,selectedItemId,selectedEvidenceId);setNotice(`${p.code} quedó Inactivo.`)}catch(e){setError(errorText(e))}};
  const showHistory=async()=>{if(!selectedProtocol)return;try{setHistory(await api.consignmentProtocolHistory(selectedProtocol.id) as Protocol[])}catch(e){setError(errorText(e))}};

  const createItem=async()=>{
    if(!selectedProtocol||!canEditDraft)return;
    if(selectedProtocol.consignments.length>=MAX_CONSIGNMENTS_PER_PROTOCOL){setError(`Este Protocolo ya alcanzó el máximo de ${MAX_CONSIGNMENTS_PER_PROTOCOL} Consignas. Para continuar, cree un nuevo Protocolo.`);return}
    if(!await allowDiscard())return;
    try{const i=await api.createConsignment(selectedProtocol.id,{title:'Nueva consigna'}) as Item;await load(selectedProtocol.id,i.id);setTab('CONSIGNA');setNotice(`${i.code} creada.`)}catch(e){setError(errorText(e))}
  };

  const saveItemInternal=async()=>{
    if(!draft||!canEditDraft)return;
    const body={
      title:draft.title,
      instruction:draft.instruction,
      priority:draft.priority,
      scopeType:draft.scopeType,
      postIds:draft.postIds,
      electronicDeviceIds:draft.electronicDeviceIds,
      obsint:draft.obsint,
      validityType:draft.validityType,
      validityFrom:draft.validityFrom??null,
      validityUntil:draft.validityUntil??null,
      applicationType:draft.applicationType,
      applicationDaysJson:draft.applicationDaysJson,
      applicationTimeFrom:draft.applicationTimeFrom??null,
      applicationTimeTo:draft.applicationTimeTo??null,
      acknowledgmentRequired:draft.acknowledgmentRequired,
      confirmationRequired:draft.confirmationRequired,
      evidenceRequired:draft.evidenceRequired,
      gpsRequired:draft.gpsRequired,
      observationRequired:draft.observationRequired,
      expectedLocationMode:draft.expectedLocationMode,
      atsPackageId:draft.atsPackageId??null,
      atsX:draft.atsX??null,
      atsY:draft.atsY??null,
      expectedLatitude:draft.expectedLatitude??null,
      expectedLongitude:draft.expectedLongitude??null,
      expectedRadiusM:draft.expectedRadiusM??null,
    };
    const saved=await api.saveConsignment(draft.id,body) as Item;
    const normalized=cloneItem(saved);
    setProtocols(previous=>previous.map(protocol=>protocol.id===saved.protocolId
      ? {...protocol,consignments:protocol.consignments.map(item=>item.id===saved.id?saved:item)} : protocol));
    setDraft(current=>{
      if(current!==draft)return current;
      // La consigna y cada evidencia se guardan en solicitudes independientes.
      return {...normalized,evidences:normalized.evidences.map(evidence=>{
        const editing=current.evidences.find(item=>item.id===evidence.id);
        const baseline=savedItem?.evidences.find(item=>item.id===evidence.id);
        return editing&&editorValues(editing)!==editorValues(baseline)?editing:evidence;
      })};
    });
  };

  const saveItem=async()=>{
    if(!draft||!canEditDraft||saving)return;
    setSaveFeedback(null);setError('');setNotice('');
    const problem=consignmentInputProblem(draft,point.posts);
    if(problem){
      setSaveFeedback({target:'item',tone:'error',message:problem});
      return;
    }
    setSaving(true);
    try{
      await saveItemInternal();
      setSaveFeedback({target:'item',tone:'success',message:'Consigna guardada en el borrador.'});
    }catch(e){
      setSaveFeedback({target:'item',tone:'error',message:saveFailure(e,'la consigna')});
    }finally{setSaving(false)}
  };
  const deleteItem=()=>{if(!draft||!canEditDraft)return;const itemId=draft.id;const protocolId=selectedProtocolId;setConfirmState({title:'¿Eliminar la consigna?',message:`Se eliminará “${draft.title||draft.code}” de este borrador. Esta acción no se puede deshacer.${dirty?' Los cambios sin guardar de este borrador se perderán.':''}`,confirmLabel:'Eliminar consigna',tone:'danger',run:async()=>{await api.deleteConsignment(itemId);await load(protocolId);setNotice('Consigna eliminada del borrador.')}})};
  const createEvidence=async()=>{if(!draft||!canEditDraft||!await allowDiscard())return;try{const e=await api.createConsignmentEvidence(draft.id,{name:'Nueva evidencia',evidenceType:'PHOTO',required:true}) as Evidence;await load(selectedProtocolId,draft.id,e.id);setTab('EVIDENCIAS')}catch(e){setError(errorText(e))}};
  const saveEvidence=async()=>{
    if(!selectedEvidence||!canEditDraft||saving)return;
    setSaving(true);setError('');
    try{
      const saved=await api.saveConsignmentEvidence(selectedEvidence.id,{name:selectedEvidence.name,description:selectedEvidence.description,evidenceType:selectedEvidence.evidenceType,required:selectedEvidence.required,standardImageNotes:selectedEvidence.standardImageNotes,matchThreshold:selectedEvidence.matchThreshold??null}) as Evidence;
      const replaceEvidence=(item:Item)=>({...item,evidences:item.evidences.map(evidence=>evidence.id===saved.id?saved:evidence)});
      setProtocols(previous=>previous.map(protocol=>protocol.id===selectedProtocolId
        ? {...protocol,consignments:protocol.consignments.map(item=>item.id===saved.consignmentId?replaceEvidence(item):item)} : protocol));
      setDraft(current=>current?.id===saved.consignmentId?replaceEvidence(current):current);
      setNotice('Evidencia guardada.');
    }catch(e){setError(errorText(e))}finally{setSaving(false)}
  };
  const deleteEvidence=()=>{if(!selectedEvidence||!canEditDraft)return;const evidenceId=selectedEvidence.id;const itemId=draft?.id;setConfirmState({title:'¿Eliminar la evidencia?',message:`Se eliminará la evidencia “${selectedEvidence.name}”. La foto estándar asociada también se eliminará.${dirty?' Los cambios sin guardar de este borrador se perderán.':''}`,confirmLabel:'Eliminar evidencia',tone:'danger',run:async()=>{await api.deleteConsignmentEvidence(evidenceId);await load(selectedProtocolId,itemId??undefined);setNotice('Evidencia eliminada.')}})};
  const uploadPhotos=async(files:File[])=>{
    if(!selectedEvidence||!canEditDraft||!files.length||!await allowDiscard())return;setError('');
    const evidenceId=selectedEvidence.id;
    const r=await uploadStandardImages(files,selectedEvidence.standardImages.length,f=>api.uploadConsignmentStandardImage(evidenceId,f),
      (done,total)=>setNotice(total>1?`Subiendo foto estándar ${done} de ${total}…`:'Subiendo foto estándar…'),errorText);
    if(r.uploaded){await load(selectedProtocolId,draft!.id,evidenceId);setTab('EVIDENCIAS')}
    setNotice(r.uploaded?`${uploadSummary(r.uploaded)} Estándar versionado.`:'');if(r.problems.length)setError(r.problems.join(' · '));
  };
  const removePhoto=async(imageId:string)=>{if(!selectedEvidence||!canEditDraft||!await allowDiscard())return;try{await api.deleteConsignmentStandardImage(selectedEvidence.id,imageId);await load(selectedProtocolId,draft!.id,selectedEvidence.id)}catch(e){setError(errorText(e))}};

  const updateEvidence=<K extends keyof Evidence>(key:K,value:Evidence[K])=>{
    if(!draft||!selectedEvidence)return;
    setDraft({...draft,evidences:draft.evidences.map(e=>e.id===selectedEvidence.id?{...e,[key]:value}:e)});
  };

  const chooseEvidence=(e:Evidence)=>{setSelectedEvidenceId(e.id);revokeStandard();};
  const onPlanConfirm=async(x:number,y:number)=>{if(!draft||!canEditDraft||draft.expectedLocationMode!=='ATS'||!planUrl)return;setDraft(current=>current?{...current,atsPackageId:ats?.id??null,atsX:x,atsY:y}:current);setPlanOpen(false)};
  // Un dispositivo de seguridad electrónica (OBSINT de SICCOM) es monitoreo por cámara: al marcarlo se marca OBSINT;
  // al quitar el último dispositivo se quita OBSINT, que se puede volver a marcar a mano.
  const togglePost=(post:PointPost)=>{if(!draft||!canEditDraft||post.state==='INACTIVE')return;if(post.securityDomain==='ELECTRONIC'){const adding=!draft.electronicDeviceIds.includes(post.postId);const ids=adding?[...draft.electronicDeviceIds,post.postId]:draft.electronicDeviceIds.filter(x=>x!==post.postId);setDraft({...draft,scopeType:'POSTS',electronicDeviceIds:ids,obsint:adding?true:ids.length?draft.obsint:false});return}setDraft({...draft,scopeType:'POSTS',postIds:draft.postIds.includes(post.postId)?draft.postIds.filter(x=>x!==post.postId):[...draft.postIds,post.postId]})};
  const days=useMemo(()=>{try{return JSON.parse(draft?.applicationDaysJson||'[]') as string[]}catch{return []}},[draft?.applicationDaysJson]);
  const toggleDay=(code:string)=>{if(!draft)return;const next=days.includes(code)?days.filter(d=>d!==code):[...days,code];setDraft({...draft,applicationDaysJson:JSON.stringify(next)})};

  const runConfirm=async()=>{if(!confirmState||confirmBusy)return;setConfirmBusy(true);setError('');setConfirmError('');try{await confirmState.run();setConfirmState(null)}catch(e){setConfirmError(errorText(e))}finally{setConfirmBusy(false)}};

  const protocolStateClass=(status:ProtocolStatus)=>status==='ACTIVO'?'vigente':status==='BORRADOR'?'borrador':'suspendido';
  const detailTitle=selectedProtocol?`${selectedProtocol.code} · ${protocolName||selectedProtocol.name}`:'';
  const detailSubtitle=selectedProtocol?`v${selectedProtocol.versionNo} · ${statusLabel(selectedProtocol.status)} · ${protocolCoverageCount(selectedProtocol,activePosts)}/${activePosts.length} Puestos activos con alcance`:'';

  return <div className="services-v01 consignas-config-page bitacora-config-page nov-page cj-pilot cfg-pilot">
    <div className="bit-titlebar">
      <div>
        <div className="ser-title-row"><h1 id="cj-page-title" tabIndex={-1}>Consignas</h1><span>Configuración de instrucciones operativas por Protocolo</span></div>
        <small>Homologado a la gramática visual de Bitácora y Patrullas. Un solo Protocolo de Consignas puede estar Activo por Punto.</small>
      </div>
      <div className="bit-title-actions"><button type="button" disabled><ClipboardList size={15}/>Modelos de Compañía</button><button type="button" disabled><ShieldCheck size={15}/>Estándares Cajamarca</button></div>
    </div>

    <div className="bit-context panel"><div><span>Compañía</span><strong>{point.companyName}</strong></div><div><span>Servicio</span><strong>{point.serviceName}</strong></div><div><span>Cliente</span><strong>{point.clientName}</strong></div><div><span>Punto</span><strong>{point.pointName}</strong></div><div><span>Plano ATS</span><strong>{ats?`r${ats.revisionNo} · vigente`:'No disponible'}</strong></div></div>

    <div className="cj-pilot__kpis">
      <article><span className="ser-kpi-icon blue"><MapPin/></span><div><small>Puestos activos</small><strong>{activePosts.length}</strong><em>{inactivePosts.length} inactivos conservados</em></div></article>
      <article><span className="ser-kpi-icon green"><ClipboardList/></span><div><small>Protocolos configurados</small><strong>{protocolCount}</strong><em>series de consignas</em></div></article>
      <article><span className="ser-kpi-icon amber"><CheckCircle2/></span><div><small>Consignas</small><strong>{selectedProtocol?.consignments.length??0}</strong><em>en el protocolo seleccionado</em></div></article>
      <article><span className="ser-kpi-icon blue"><FileImage/></span><div><small>Con evidencia</small><strong>{evidenceCount}</strong><em>requieren evidencia</em></div></article>
      <article><span className="ser-kpi-icon green"><MapPin/></span><div><small>Con GPS</small><strong>{gpsCount}</strong><em>GPS de ejecución</em></div></article>
    </div>

    {error&&<FeedbackNotice tone="error" message={error} onDismiss={()=>setError('')}/>}
    {notice&&<FeedbackNotice tone="info" message={notice} onDismiss={()=>setNotice('')}/>}

    <div className={`bit-main-grid${postsCollapsed?' posts-collapsed':''}${protocolsCollapsed?' protocols-collapsed':''}`}>
      <section className="ser-table-card bit-posts-card"><header><div><h3>Unidades del Punto</h3><span>{postsCollapsed&&selectedPost?`Seleccionado: ${selectedPost.postCode} · ${selectedPost.postName}`:'Seleccione una Unidad para configurar sus Protocolos'}</span></div><button type="button" className="bit-posts-toggle" aria-expanded={!postsCollapsed} aria-controls="consignas-post-list-content" aria-label={postsCollapsed?'Expandir panel Unidades del Punto':'Contraer panel Unidades del Punto'} title={postsCollapsed?'Expandir panel':'Contraer panel'} onClick={()=>setPostsCollapsed(value=>!value)}>{postsCollapsed?<ChevronRight size={16}/>:<ChevronLeft size={16}/>}</button></header><div id="consignas-post-list-content" hidden={postsCollapsed}><div className="bit-search nov-main-search"><Search size={15}/><input value={postQuery} onChange={e=>setPostQuery(e.target.value)} placeholder="Buscar unidad por código o nombre…"/></div><div className="bit-post-list">{visiblePosts.map(post=>{const protocolRows=protocols.filter(protocol=>protocolAppliesToPost(protocol,post));return <button type="button" key={post.postId} className={`${selectedPostId===post.postId?'selected ':''}${post.state==='INACTIVE'?'inactive':''}`} onClick={()=>selectPost(post.postId)} title={post.state==='INACTIVE'?'Puesto inactivo en SIC: Comercial. Solo consulta.':undefined}><span className="bit-post-icon"><ShieldCheck size={17}/></span><div><strong>{post.postCode}</strong><span>{post.postName}</span><small>{post.securityDomain==='ELECTRONIC'?'Seguridad electrónica · ':''}{post.state==='INACTIVE'?`Inactivo · ${protocolRows.length} protocolo${protocolRows.length===1?'':'s'} conservado${protocolRows.length===1?'':'s'}`:`${protocolRows.length} protocolo${protocolRows.length===1?'':'s'} · ${protocolRows.length?'Configurado':'Pendiente'}`}</small></div><span className={`bit-status-dot ${post.state==='INACTIVE'?'inactive':protocolRows.length?'good':'warn'}`}/><ChevronRight size={15}/></button>})}</div></div></section>

      <section className="ser-table-card bit-protocols-card"><header><div><h3>Protocolos del Punto</h3><span>{selectedPost?`${selectedPost.postCode} · ${selectedPost.postName}`:'Seleccione un Puesto'}</span></div><button type="button" className="bit-protocols-toggle" aria-expanded={!protocolsCollapsed} aria-controls="consignas-protocol-list-content" aria-label={protocolsCollapsed?'Expandir panel Protocolos del Punto':'Contraer panel Protocolos del Punto'} title={protocolsCollapsed?'Expandir panel':'Contraer panel'} onClick={()=>setProtocolsCollapsed(value=>!value)}>{protocolsCollapsed?<ChevronRight size={16}/>:<ChevronLeft size={16}/>}</button></header><div id="consignas-protocol-list-content" hidden={protocolsCollapsed}><div className="bit-protocol-actions"><button type="button" className="primary" onClick={()=>void createProtocol()} disabled={!canEditSelected} title={selectedPostIsInactive?'Puesto inactivo: solo consulta.':undefined}><Plus size={14}/>Crear protocolo</button><button type="button" onClick={()=>void leaveFor(()=>setLibraryMode('import'))} disabled={!canEditSelected||!canManageLibrary}><Download size={14}/>Importar protocolo</button></div><div className="bit-search nov-main-search"><Search size={15}/><input value={protocolQuery} onChange={e=>setProtocolQuery(e.target.value)} placeholder="Buscar protocolo por código o nombre…"/></div><div className="bit-protocol-table-wrap"><DataTable caption="Protocolos de Consignas del Punto" className="bit-protocol-table"
        rows={filteredProtocols} getRowId={protocol => protocol.id}
        emptyMessage="No hay Protocolos para este criterio."
        loadingMessage={loading?'Cargando…':undefined}
        rowClassName={protocol => protocol.id===selectedProtocolId?'selected':''}
        onRowClick={(protocol, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); chooseProtocol(protocol); }}
        columns={[
          {id: "code", header: "Código", cell: protocol => <button type="button" className="cj-data-table__row-action" aria-pressed={protocol.id===selectedProtocolId} onClick={() => chooseProtocol(protocol)}>{protocol.code}</button>},
          {id: "protocol", header: "Protocolo", cell: protocol => { const coverage=protocolCoverageCount(protocol,activePosts); return <><strong>{protocol.name}</strong><small>{coverage===activePosts.length?'Todo el punto activo':`${coverage}/${activePosts.length} Puestos activos`}</small></>; }},
          {id: "consignments", header: "Consignas", cell: protocol => protocol.consignments.length},
          {id: "status", header: "Estado", cell: protocol => <span className={`bit-protocol-state ${protocolStateClass(protocol.status)}`}>{statusLabel(protocol.status)}</span>}
        ]}/></div></div></section>

      <section className="ser-table-card bit-detail-card">{!selectedProtocol?<div className="bit-detail-empty">{selectedPostIsInactive?<><Info size={30}/><strong>Puesto inactivo en SIC: Comercial</strong><span>Se conserva su configuración e historial. Esta vista es de solo lectura.</span></>:<><ShieldCheck size={30}/><strong>Seleccione o cree un Protocolo</strong><span>La configuración principal aparecerá aquí.</span></>}</div>:<>
        <header className="bit-detail-header"><div><h3>{detailTitle}</h3><small className="bit-contextual-note">{detailSubtitle}</small></div><div>{isDraft?<button type="button" onClick={()=>void showHistory()}><History size={14}/>Historial</button>:<button type="button" onClick={()=>void showHistory()}><History size={14}/>Historial</button>}{!isDraft&&canManageLibrary&&<button type="button" onClick={()=>setLibraryMode('export')}><Upload size={14}/>Exportar protocolo</button>}{isDraft?<button type="button" onClick={()=>void saveProtocol()} disabled={saving||!canEditDraft}><Save size={14}/>Guardar borrador</button>:<button type="button" onClick={()=>void forkProtocol()} disabled={!canEditSelected}><Plus size={14}/>Crear nueva versión</button>}{isDraft?<button type="button" className="primary" onClick={()=>void publishProtocol()} disabled={saving||!canEditDraft}><ShieldCheck size={14}/>Publicar versión</button>:selectedProtocol.status==='INACTIVO'?<button type="button" className="primary" onClick={()=>void activateProtocol()} disabled={!canEditSelected}><CheckCircle2 size={14}/>Activar protocolo</button>:<button type="button" onClick={()=>void deactivateProtocol()} disabled={!canEditSelected}><ShieldCheck size={14}/>Inactivar protocolo</button>}</div></header>
        {saveFeedback?.target==='protocol'&&<div className="consignas-save-feedback"><FeedbackNotice tone={saveFeedback.tone} message={saveFeedback.message} onDismiss={()=>setSaveFeedback(null)}/></div>}

        {selectedPostIsInactive&&<div className="bit-selection-warning"><Info size={15}/><span>Puesto inactivo en SIC: Comercial. Se conserva la configuración de Consignas, pero no se puede editar desde este puesto.</span></div>}
        <div className="bit-accreditation-strip"><div className="bit-accreditation-label"><ClipboardList size={16}/><div><strong>Consignas ({selectedProtocol.consignments.length}/{MAX_CONSIGNMENTS_PER_PROTOCOL})</strong><span>Máximo {MAX_CONSIGNMENTS_PER_PROTOCOL} por Protocolo. Si necesita más, cree un nuevo Protocolo.</span></div></div><div className="bit-accreditation-options">{selectedProtocol.consignments.map(item=><button type="button" key={item.id} className={item.id===selectedItemId?'active':''} onClick={()=>chooseItem(item)}><b>{item.code}</b><span>{item.title||'Sin título'}</span></button>)}<button type="button" className="add" onClick={()=>void createItem()} disabled={!canEditDraft||selectedProtocol.consignments.length>=MAX_CONSIGNMENTS_PER_PROTOCOL}><Plus size={14}/>Nueva consigna</button></div></div>

        <div className="bit-step-tabs-rail"><div className="bit-step-tabs" ref={stepTabsRef}>{TABS.map(item=><button type="button" key={item.key} className={tab===item.key?'active':''} onClick={()=>setTab(item.key)}><b>{item.short}</b>{item.label}</button>)}</div></div>
        <div className="bit-version-lock"><ShieldCheck size={14}/><span>{isDraft?'Borrador editable. Al publicar, la versión pasa a Inactivo y queda inmutable.':'Versión publicada e inmutable. Para modificar su contenido, cree una nueva versión del Protocolo.'}</span></div>

        <div className="bit-detail-body"><fieldset className="bit-version-fieldset" disabled={!canEditDraft||saving}>
          {tab==='DEFINICION'&&<div className="bit-section"><div className="bit-section-title"><div><b>Definición del Protocolo</b><span>Defina la serie, su descripción y el contexto general del Protocolo de Consignas.</span></div></div><div className="bit-definition-grid"><label><span>Código</span><input value={selectedProtocol.code} disabled/></label><label className="wide"><span>Nombre del protocolo</span><input value={protocolName} onChange={e=>setProtocolName(e.target.value)}/></label><label className="full"><span>Descripción</span><textarea value={protocolDescription} onChange={e=>setProtocolDescription(e.target.value)} placeholder="Describa el objetivo operacional del Protocolo"/></label></div><div className="bit-section-title"><div><b>Cobertura por Unidad</b><span>La cobertura del Protocolo depende del alcance configurado en sus Consignas.</span></div></div><div className="bit-list-cards">{point.posts.map(post=>{const covered=protocolAppliesToPost(selectedProtocol,post);return <article key={post.postId}><ShieldCheck size={17}/><div><strong>{post.postCode}</strong><span>{post.postName}</span></div><em>{post.state==='INACTIVE'?'Inactivo · solo consulta':covered?'Con alcance':'Sin alcance'}</em></article>})}<article key="obsint"><Radar size={17}/><div><strong>OBSINT</strong><span>Monitorista · Consola / OBSINT</span></div><em>{selectedProtocol.consignments.some(item=>item.obsint)?`${selectedProtocol.consignments.filter(item=>item.obsint).length} consigna(s)`:'Sin alcance'}</em></article></div><div className="bit-info-box"><Info size={15}/><span>Un Protocolo puede contener instrucciones para todo el Punto, Puestos físicos o Dispositivos específicos.</span></div></div>}

          {tab==='CONSIGNA'&&draft&&<div className="bit-section"><div className="bit-section-title"><div><b>Consigna</b><span>Defina la instrucción operativa principal de la Consigna seleccionada.</span></div>{isDraft&&<button className="bit-accreditation-delete" type="button" onClick={()=>void deleteItem()}><Trash2 size={13}/>Eliminar consigna</button>}</div><div className="bit-definition-grid"><label><span>Código</span><input value={draft.code} disabled/></label><label className="wide"><span>Título</span><input value={draft.title} onChange={e=>setDraft({...draft,title:e.target.value})}/></label><label><span>Prioridad</span><select value={draft.priority} onChange={e=>setDraft({...draft,priority:e.target.value as Item['priority']})}><option value="LOW">Baja</option><option value="MEDIUM">Media</option><option value="HIGH">Alta</option><option value="CRITICAL">Crítica</option></select></label><label className="full"><span>Instrucción / Descripción</span><textarea value={draft.instruction} onChange={e=>setDraft({...draft,instruction:e.target.value})} maxLength={500} placeholder="Redacte la instrucción operativa que deberá seguir el Agente"/></label></div><span className="con-counter">{draft.instruction.length}/500</span><div className="bit-info-box"><Info size={15}/><span>Use la Consigna para definir una instrucción concreta, observable y ejecutable por el Agente en operación.</span></div></div>}

          {tab==='ALCANCE'&&draft&&<div className="bit-section">{selectedPostIsInactive&&<div className="bit-selection-warning"><Info size={15}/><span>Los puestos inactivos se conservan y no se pueden agregar o retirar del alcance.</span></div>}<div className="bit-section-title"><div><b>Alcance</b><span>Defina si la Consigna aplica a todo el Punto o solamente a Unidades específicas.</span></div></div><div className="con-option-card"><label><input type="radio" checked={draft.scopeType==='POINT'} onChange={()=>setDraft({...draft,scopeType:'POINT',postIds:[],electronicDeviceIds:[]})}/><div><strong>Todo el Punto</strong><span>La Consigna aplica a cualquier Unidad del Punto.</span></div></label><label><input type="radio" checked={draft.scopeType==='POSTS'} onChange={()=>setDraft({...draft,scopeType:'POSTS'})}/><div><strong>Unidades específicas</strong><span>Seleccione puestos físicos o dispositivos electrónicos.</span></div></label></div>{draft.scopeType==='POSTS'&&<div className="bit-list-cards">{point.posts.map(post=>{const checked=post.securityDomain==='ELECTRONIC'?draft.electronicDeviceIds.includes(post.postId):draft.postIds.includes(post.postId);const schedule=post.securityDomain==='ELECTRONIC'?deviceSchedules.get(post.postId):undefined;return <label key={post.postId}><input type="checkbox" checked={checked} disabled={post.state==='INACTIVE'} onChange={()=>togglePost(post)}/><div><strong>{post.postCode}</strong><span>{post.securityDomain==='ELECTRONIC'?'Seguridad Electrónica':post.postName}</span>{schedule&&<span className="con-obsint-pills"><span className={`con-obsint-schedule${schedule.ok?'':' warn'}`}><Clock3 size={11}/>{schedule.text}</span>{cameraCount.has(post.postId)&&<span className={`con-obsint-schedule${cameraCount.get(post.postId)?'':' warn'}`}><Camera size={11}/>{cameraCount.get(post.postId)?`${cameraCount.get(post.postId)} ${cameraCount.get(post.postId)===1?'cámara':'cámaras'}`:'Sin cámaras'}</span>}</span>}</div></label>})}</div>}<div className="bit-list-cards"><label><input type="checkbox" checked={draft.obsint} onChange={e=>setDraft({...draft,obsint:e.target.checked})}/><div><strong>OBSINT</strong><span>El Monitorista OBSINT verifica esta Consigna por cámara en Consola / OBSINT. Las cámaras y el horario de la tarea se configuran en Configuración <PathArrow/> OBSINT del Punto.</span></div></label></div>{obsintGuide&&<div className="bit-info-box"><Radar size={15}/><span>{obsintGuide.info}</span></div>}{obsintGuide?.tone&&<div className={`bit-info-box con-obsint-${obsintGuide.tone}`}>{obsintGuide.tone==='warn'?<AlertTriangle size={15}/>:<CheckCircle2 size={15}/>}<span>{obsintGuide.message}</span></div>}{devicesWithoutCameras.length>0&&<div className="bit-info-box con-obsint-warn con-obsint-action"><AlertTriangle size={15}/><span>{devicesWithoutCameras.map(device=>device.code).join(', ')} {devicesWithoutCameras.length>1?'no tienen':'no tiene'} cámaras asignadas: la tarea OBSINT de esta consigna saldrá sin cámaras. Asígnelas en Componentes de Seguridad.</span>{onOpenComponents&&<button type="button" onClick={()=>void leaveFor(onOpenComponents)}>Asignar en Componentes</button>}</div>}<div className="bit-info-box"><Info size={15}/><span>Alcance actual: <strong>{scopeLabel(draft,point.posts)}</strong>.</span></div></div>}

          {draft&&<div hidden={tab!=='APLICACION'}><div className="bit-section"><div className="bit-section-title"><div><b>Aplicación</b><span>Configure vigencia, calendario y reglas operativas complementarias para esta Consigna.</span></div></div><div className="con-v109-grid4"><section><span>Vigencia</span><div className="con-pill-toggle"><button type="button" className={draft.validityType==='PERMANENT'?'active':''} onClick={()=>setDraft({...draft,validityType:'PERMANENT',validityFrom:null,validityUntil:null})}>Permanente</button><button type="button" className={draft.validityType==='TEMPORARY'?'active':''} onClick={()=>setDraft({...draft,validityType:'TEMPORARY'})}>Temporal</button></div></section><section><span>Aplicación</span><div className="con-pill-toggle"><button type="button" className={draft.applicationType==='ALL_TIME'?'active':''} onClick={()=>setDraft({...draft,applicationType:'ALL_TIME',applicationDaysJson:'[]',applicationTimeFrom:null,applicationTimeTo:null})}>Todo el tiempo</button><button type="button" className={draft.applicationType==='CALENDAR'?'active':''} onClick={()=>setDraft({...draft,applicationType:'CALENDAR'})}>Calendario</button></div></section><section><span>Ubicación esperada</span><select value={draft.expectedLocationMode} onChange={e=>setDraft({...draft,expectedLocationMode:e.target.value as Item['expectedLocationMode'],atsX:null,atsY:null,expectedLatitude:null,expectedLongitude:null})}><option value="NONE">Sin ubicación</option><option value="ATS">Plano ATS</option><option value="GPS">Coordenadas GPS</option></select></section><section><span>Resumen</span><div className="bit-result-card"><b>Aplicación actual</b><div><span className="good">{applicationLabel(draft.applicationType)}</span><span className="warn">{validityLabel(draft.validityType)}</span></div><small>{locationModeLabel(draft.expectedLocationMode)}</small></div></section></div>{draft.validityType==='TEMPORARY'&&<div className="con-date-row"><DateInput key={`${draft.id}-from`} label="Vigente desde" value={draft.validityFrom??null} disabled={!canEditDraft}
          onValueChange={validityFrom=>setDraft(current=>current?{...current,validityFrom}:current)}/>
        <DateInput key={`${draft.id}-until`} label="Vigente hasta" value={draft.validityUntil??null} disabled={!canEditDraft}
          onValueChange={validityUntil=>setDraft(current=>current?{...current,validityUntil}:current)}/></div>}{draft.applicationType==='CALENDAR'&&<><div className="con-days">{DAYS.map(([code,label])=><button type="button" key={code} className={days.includes(code)?'active':''} onClick={()=>toggleDay(code)}>{label}</button>)}</div><div className="con-date-row"><label><span>Hora desde</span><input type="time" value={draft.applicationTimeFrom??''} onChange={e=>setDraft({...draft,applicationTimeFrom:e.target.value})}/></label><label><span>Hora hasta</span><input type="time" value={draft.applicationTimeTo??''} onChange={e=>setDraft({...draft,applicationTimeTo:e.target.value})}/></label></div></>}<div className="bit-toggle-list"><label><div><strong>Acuse de lectura</strong><span>El Agente debe confirmar que leyó la Consigna.</span></div><input type="checkbox" checked={draft.acknowledgmentRequired} onChange={e=>setDraft({...draft,acknowledgmentRequired:e.target.checked})}/></label><label><div><strong>Confirmación de cumplimiento</strong><span>Se exige confirmación expresa de ejecución.</span></div><input type="checkbox" checked={draft.confirmationRequired} onChange={e=>setDraft({...draft,confirmationRequired:e.target.checked})}/></label><label><div><strong>GPS requerido</strong><span>Debe registrarse georreferencia de la ejecución.</span></div><input type="checkbox" checked={draft.gpsRequired} onChange={e=>setDraft({...draft,gpsRequired:e.target.checked})}/></label><label><div><strong>Observación obligatoria</strong><span>El Agente debe dejar comentario u observación.</span></div><input type="checkbox" checked={draft.observationRequired} onChange={e=>setDraft({...draft,observationRequired:e.target.checked})}/></label></div>{draft.expectedLocationMode==='ATS'&&<div className="con-plan-location"><div className="con-plan-location-head"><strong>Plano ATS</strong><button type="button" onClick={()=>setPlanOpen(true)} disabled={!planUrl}><MapPin size={15}/>Expandir plano</button></div><div className="con-plan-preview"><PatrolPlan planUrl={planUrl} checkpoints={draft.atsX!=null&&draft.atsY!=null?[{id:draft.id,code:draft.code,atsX:draft.atsX,atsY:draft.atsY}]:[]} selectedId={draft.id}/></div><small>{draft.atsX!=null&&draft.atsY!=null?`Ubicación seleccionada: X ${(draft.atsX*100).toFixed(2)} % · Y ${(draft.atsY*100).toFixed(2)} %`:'Abra el plano para seleccionar la ubicación de la consigna.'}</small></div>}{draft.expectedLocationMode==='GPS'&&<div className="con-date-row"><label><span>Latitud</span><input type="number" step="0.000001" value={draft.expectedLatitude??''} onChange={e=>setDraft({...draft,expectedLatitude:e.target.value===''?null:Number(e.target.value)})}/></label><label><span>Longitud</span><input type="number" step="0.000001" value={draft.expectedLongitude??''} onChange={e=>setDraft({...draft,expectedLongitude:e.target.value===''?null:Number(e.target.value)})}/></label><RadiusField value={draft.expectedRadiusM} disabled={!isDraft} onChange={v=>setDraft({...draft,expectedRadiusM:v})}/></div>}</div></div>}

          {tab==='EVIDENCIAS'&&draft&&<div className="bit-section"><div className="bit-section-title"><div><b>Evidencias</b><span>Configure las evidencias y sus fotos estándar (hasta 5). VISINT valida las evidencias tipo Foto.</span></div>{isDraft&&<button type="button" className="primary" onClick={()=>void createEvidence()}><Plus size={14}/>Agregar evidencia</button>}</div><div className="bit-evidence-summary"><article><FileImage size={18}/><strong>{draft.evidences.length}</strong><span>Evidencias configuradas</span></article><article><Camera size={18}/><strong>{draft.evidences.filter(e=>e.hasStandardImage).length}</strong><span>con Foto estándar</span></article><article><ShieldCheck size={18}/><strong>{draft.evidences.filter(e=>e.required).length}</strong><span>obligatorias</span></article></div><div className="con-evidence-grid"><div className="con-evidence-list">{draft.evidences.map(e=><button type="button" key={e.id} className={e.id===selectedEvidenceId?'selected':''} onClick={()=>chooseEvidence(e)}><FileImage size={16}/><div><strong>{e.name}</strong><span>{e.required?'Obligatoria':'Opcional'} · {e.hasStandardImage?`Estándar v${e.standardImageVersion}`:'Sin estándar'}</span></div><ChevronRight size={14}/></button>)}{!draft.evidences.length&&<p>No hay evidencias configuradas.</p>}</div>{selectedEvidence?<div className="con-evidence-editor"><label><span>Nombre</span><input value={selectedEvidence.name} onChange={e=>updateEvidence('name',e.target.value)}/></label><label><span>Descripción</span><textarea value={selectedEvidence.description} onChange={e=>updateEvidence('description',e.target.value)}/></label><div className="con-date-row"><label><span>Tipo</span><select value={selectedEvidence.evidenceType} onChange={e=>updateEvidence('evidenceType',e.target.value as Evidence['evidenceType'])}><option value="PHOTO">Foto</option><option value="DOCUMENT">Documento</option><option value="TEXT">Texto</option><option value="CONFIRMATION">Confirmación</option></select></label><label className="con-check"><input type="checkbox" checked={selectedEvidence.required} onChange={e=>updateEvidence('required',e.target.checked)}/><span>Obligatoria</span></label></div><div className="con-standard-photo"><strong>Fotos estándar</strong><small>Hasta 5. JPG / PNG / WebP · máx. 5 MB</small><StandardGallery images={selectedEvidence.standardImages} load={id=>api.consignmentStandardImage(selectedEvidence.id,id) as Promise<Blob>} editable={isDraft} onAdd={()=>photoInput.current?.click()} onRemove={id=>void removePhoto(id)}/><MatchThresholdField value={selectedEvidence.matchThreshold} onChange={v=>updateEvidence('matchThreshold',v)} disabled={!isDraft||selectedEvidence.evidenceType!=='PHOTO'} disabledReason={selectedEvidence.evidenceType!=='PHOTO'?'VISINT solo valida evidencias de tipo Foto.':'Versión publicada: cree una nueva versión para cambiar el umbral.'}/><label><span>Notas del estándar</span><textarea value={selectedEvidence.standardImageNotes} onChange={e=>updateEvidence('standardImageNotes',e.target.value)}/></label><div className="bit-info-box"><ShieldCheck size={16}/><span>{selectedEvidence.evidenceType==='PHOTO'?<><b>VISINT</b> — compara la foto del agente con estas fotos estándar. Se necesita al menos 1 para publicar.</>:<><b>VISINT</b> — solo valida evidencias tipo Foto.</>}</span></div></div><div className="con-evidence-actions">{isDraft&&<button type="button" onClick={()=>void saveEvidence()}><Save size={14}/>Guardar evidencia</button>}{isDraft&&<button type="button" className="danger-ghost" onClick={()=>void deleteEvidence()}><Trash2 size={14}/>Eliminar</button>}</div></div>:<div className="con-empty-editor">Seleccione una evidencia para configurarla.</div>}</div></div>}

          {tab==='TRAZABILIDAD'&&<div className="bit-section"><div className="bit-section-title"><div><b>Trazabilidad</b><span>Resumen de versión, autoría y estructura del Protocolo de Consignas.</span></div></div><div className="bit-trace-grid"><div><CheckCircle2 size={14}/><span>{selectedProtocol.code} · v{selectedProtocol.versionNo}</span></div><div><CheckCircle2 size={14}/><span>{selectedProtocol.consignments.length} Consignas</span></div><div><CheckCircle2 size={14}/><span>{selectedProtocol.updatedBy?`Último usuario: ${selectedProtocol.updatedBy}`:'Usuario no disponible'}</span></div><div><CheckCircle2 size={14}/><span>{selectedProtocol.publishedAt?`Publicado: ${new Date(selectedProtocol.publishedAt).toLocaleString('es-EC')}`:'Borrador no publicado'}</span></div><div><CheckCircle2 size={14}/><span>{currentProtocol?`Protocolo Activo actual: ${currentProtocol.code}`:'Sin protocolo Activo'}</span></div><div><CheckCircle2 size={14}/><span>{draft?`${draft.code} · ${priorityLabel(draft.priority)}`:'Sin consigna seleccionada'}</span></div></div><div className="pat-version-card"><History/><div><strong>Versionado inmutable</strong><p>Todo el Protocolo es un snapshot: Consignas, Alcance, Aplicación, Evidencias y Fotos estándar. Para modificar contenido ya publicado, cree una nueva versión.</p><button type="button" onClick={()=>void showHistory()}>Ver historial de versiones</button></div></div></div>}
        </fieldset></div>

        {draft&&<div className="con-v109-footer-actions">{canEditDraft&&<button type="button" className="primary" onClick={()=>void saveItem()} disabled={saving}><Save size={14}/>Guardar consigna</button>}<span>{draft.code} · {priorityLabel(draft.priority)} · {scopeLabel(draft,point.posts)}</span></div>}
        {saveFeedback?.target==='item'&&<div className="consignas-save-feedback"><FeedbackNotice tone={saveFeedback.tone} message={saveFeedback.message} onDismiss={()=>setSaveFeedback(null)}/></div>}
      </>}</section>
    </div>
    {planOpen&&draft&&<PatrolPlanPicker title="Ubicación de la consigna en plano ATS" planUrl={planUrl} checkpoints={draft.atsX!=null&&draft.atsY!=null?[{id:draft.id,code:draft.code,atsX:draft.atsX,atsY:draft.atsY}]:[]} selectedId={draft.atsX!=null&&draft.atsY!=null?draft.id:undefined} error="" readOnly={!isDraft} onCancel={()=>setPlanOpen(false)} onConfirm={onPlanConfirm}/>}
    <input ref={photoInput} hidden type="file" accept="image/png,image/jpeg,image/webp" multiple onChange={e=>{const files=Array.from(e.currentTarget.files??[]);e.currentTarget.value='';void uploadPhotos(files)}}/>

    {libraryMode&&selectedPost&&<ProtocolLibraryModal module="consignments" mode={libraryMode} postId={selectedPost.postId} postLabel={`${selectedPost.postCode} · ${selectedPost.postName}`} companyName={point.companyName} source={selectedProtocol?{id:selectedProtocol.id,code:selectedProtocol.code,name:selectedProtocol.name,versionNo:selectedProtocol.versionNo}:undefined} onClose={()=>setLibraryMode(null)} onImported={async imported=>{await load(imported.id,imported.consignments[0]?.id);setTab('DEFINICION');setNotice(`${imported.code} importado como borrador. Revise el alcance, las ubicaciones y publique cuando esté listo.`)}} onExported={entry=>setNotice(entry.alreadyExported?'La versión ya estaba exportada.':`Versión exportada a ${entry.scope==='COMPANY'?'Modelos de Compañía':'Estándares Cajamarca'}.`)}/>}
    {history&&<div className="pat-modal-backdrop" onClick={()=>setHistory(null)}><section className="pat-history-modal" onClick={e=>e.stopPropagation()}><header><div><h3>Historial · {selectedProtocol?.code}</h3><span>Las versiones publicadas conservan su snapshot completo.</span></div><button type="button" onClick={()=>setHistory(null)}><X size={18}/></button></header><div>{history.map(v=><article key={v.id}><div><strong>v{v.versionNo}</strong><span className={`con-state ${v.status.toLowerCase()}`}>{statusLabel(v.status)}</span></div><div><b>{v.name}</b><small>{v.consignments.length} Consignas</small></div><small>{v.publishedAt?new Date(v.publishedAt).toLocaleString('es-EC'):'Borrador no publicado'}</small></article>)}</div></section></div>}
    {confirmState&&<ConfirmDialog title={confirmState.title} body={<p>{confirmState.message}</p>} confirmLabel={confirmState.confirmLabel} tone={confirmState.tone==='danger'?'danger':'primary'} busy={confirmBusy} error={confirmError} onCancel={()=>{setConfirmState(null);setConfirmError('')}} onConfirm={()=>void runConfirm()}/>}
    {discardDialog}
  </div>
}

