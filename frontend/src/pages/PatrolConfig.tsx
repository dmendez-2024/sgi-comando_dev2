import DataTable from '../ui/DataTable';
import {ConfirmDialog} from '../ui/ConfirmDialog';
import {useEffect,useMemo,useRef,useState} from 'react';
import PatrolPlan,{PatrolPlanPicker} from '../components/PatrolPlan';
import {
  AlertTriangle,ArrowLeft,BadgeCheck,Camera,Check,ChevronLeft,ChevronRight,Clock,FileImage,History,Info,
  Copy,Map as MapIcon,MapPin,Navigation,Plus,RefreshCcw,Route,Save,Search,ShieldCheck,Smartphone,
  Trash2,Download,Upload,X
} from 'lucide-react';
import StandardGallery,{uploadStandardImages,uploadSummary} from '../components/StandardGallery';
import MatchThresholdField from '../components/MatchThresholdField';
import RadiusField from '../components/RadiusField';
import {ApiError,api,getUser} from '../api';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/ConfigurationPages.css';
import ProtocolLibraryModal from '../components/ProtocolLibraryModal';

type PointPost={postId:string;postCode:string;postName:string;tier:string;state:string};
type PointContext={pointId:string;pointName:string;pointCode:string;clientName:string;companyName:string;serviceName:string;serviceCode:string;posts:PointPost[]};
type ProtocolStatus='BORRADOR'|'INACTIVO'|'ACTIVO';
type RuleType='INSPECCION_VISUAL'|'FOTOGRAFIA'|'CONFIRMACION'|'LECTURA';
type Rule={id:string;checkpointId:string;sortOrder:number;ruleType:RuleType;required:boolean;evidenceRequired:boolean};
type StandardImage={id:string;position:number;originalName?:string|null;contentType:string};
type Checkpoint={id:string;patrolId:string;sortOrder:number;code:string;name:string;description:string;originMode:'ATS'|'FIELD'|'MIXED';atsPackageId?:string|null;atsX?:number|null;atsY?:number|null;latitude?:number|null;longitude?:number|null;gpsAccuracyM?:number|null;locationCapturedAt?:string|null;locationCapturedBy?:string|null;controlType:RuleType;requiresEvidence:boolean;hasStandardImage:boolean;standardImages:StandardImage[];standardImageVersion:number;standardImageNotes:string;visintEnabled:boolean;matchThreshold?:number|null;radiusM?:number|null;rules:Rule[]};
type Patrol={id:string;protocolId:string;code:string;name:string;description:string;structureType:'CLOSED'|'OPEN';scheduleType:'PROGRAMMED'|'UNPROGRAMMED';sequenceType:'STRICT'|'FLEXIBLE'|null;windowStart?:string|null;windowEnd?:string|null;repetitions:number;versionNo:number;updatedBy:string;checkpoints:Checkpoint[]};
type Protocol={id:string;seriesId:string;basedOnProtocolId?:string|null;postId:string;code:string;name:string;description:string;status:ProtocolStatus;versionNo:number;lastPublishedAt?:string|null;updatedBy:string;applicablePostIds:string[];patrols:Patrol[]};
type AtsMeta={id:string;revisionNo:number;planOriginalFilename?:string|null;planWidthPx?:number|null;planHeightPx?:number|null};
type Tab='DEFINICION'|'PATRULLA'|'HITOS'|'REGLAS'|'EVIDENCIAS'|'TRAZABILIDAD';
type ConfirmState={title:string;message:string;confirmLabel:string;tone:'danger'|'warning';run:()=>Promise<void>|void};

const RULE_LABEL:Record<RuleType,string>={INSPECCION_VISUAL:'Inspección visual',FOTOGRAFIA:'Fotografía',CONFIRMACION:'Confirmación',LECTURA:'Lectura'};
const TABS:{key:Tab;short:string;label:string}[]=[
  {key:'DEFINICION',short:'1',label:'Definición'},
  {key:'PATRULLA',short:'2',label:'Patrulla'},
  {key:'HITOS',short:'3',label:'Hitos'},
  {key:'REGLAS',short:'4',label:'Reglas por hito'},
  {key:'EVIDENCIAS',short:'5',label:'Evidencias'},
  {key:'TRAZABILIDAD',short:'6',label:'Trazabilidad'},
];

function statusLabel(status:ProtocolStatus){return status==='BORRADOR'?'Borrador':status==='ACTIVO'?'Activo':'Inactivo'}
function structureLabel(v:Patrol['structureType']){return v==='CLOSED'?'Cerrada':'Abierta'}
function scheduleLabel(v:Patrol['scheduleType']){return v==='PROGRAMMED'?'Programada':'No programada'}
function errorText(e:unknown){
  if(e instanceof ApiError){
    if(e.status===0)return 'No se pudo conectar con el servidor. Verifique que el backend esté activo y vuelva a intentar.';
    let detail='';let reference='';
    try{
      const body=JSON.parse(e.body) as Record<string,unknown>;
      for(const key of ['message','error','title','details'])if(typeof body[key]==='string'&&body[key].trim()){const value=body[key].trim();if(/internal server error|unexpected error/i.test(value))continue;const idInDetail=value.match(/error id\s*[: ]\s*([\w-]+)/i);if(idInDetail)reference=idInDetail[1];else detail=value;break}
      const id=body.id??body.errorId;if(typeof id==='string')reference=id;
    }catch{detail=e.body.trim()}
    if(detail&&detail.length>700)detail=`${detail.slice(0,700)}…`;
    if(detail)return `El servidor rechazó la operación (HTTP ${e.status}): ${detail}`;
    if(e.status===401||e.status===403)return 'No tiene permisos para esta operación. Verifique el usuario y su rol de Coordinación.';
    if(e.status===404)return 'No se encontró el protocolo, la Patrulla o el Hito. Actualice la pantalla y vuelva a seleccionarlo.';
    if(e.status===409)return 'La versión está publicada o cambió mientras editaba. Cree/seleccione un borrador y vuelva a guardar.';
    if(e.status>=500)return `Error interno al guardar (HTTP ${e.status}). Revise conexión y migraciones del backend${reference?` · referencia ${reference}`:''}.`;
    return `La solicitud fue rechazada (HTTP ${e.status}). Revise los datos ingresados y vuelva a intentar.`;
  }
  if(e instanceof TypeError&&/fetch/i.test(e.message))return 'No se pudo contactar a la API. Compruebe la URL del backend, CORS y que el servicio esté iniciado.';
  return e instanceof Error?e.message:String(e);
}
function timeMinutes(value?:string|null){if(!value||!/^\d{2}:\d{2}$/.test(value))return null;const [hours,minutes]=value.split(':').map(Number);return hours<24&&minutes<60?hours*60+minutes:null}
function patrolInputProblem(p:Patrol){
  if(!p.name.trim())return `${p.code}: ingrese el nombre de la Patrulla.`;
  if(p.name.trim().length>180)return `${p.code}: el nombre no puede superar 180 caracteres.`;
  if(p.description.length>1000)return `${p.code}: la descripción no puede superar 1000 caracteres.`;
  if(p.scheduleType==='PROGRAMMED'){
    const start=timeMinutes(p.windowStart),end=timeMinutes(p.windowEnd);
    if(start==null)return `${p.code}: ingrese una hora «Desde» válida.`;
    if(end==null)return `${p.code}: ingrese una hora «Hasta» válida.`;
    let duration=end-start;if(duration<=0)duration+=1440;
    if(duration>60)return `${p.code}: la ventana programada dura ${duration} minutos; debe ser de máximo 60 minutos.`;
  }
  if(p.repetitions<1)return `${p.code}: las ejecuciones requeridas deben ser al menos 1.`;
  return '';
}
function duplicateWindowProblem(patrol:Patrol,windowStart:string,windowEnd:string){
  const start=timeMinutes(windowStart),end=timeMinutes(windowEnd);
  if(start==null)return 'Ingrese una hora «Desde» válida.';
  if(end==null)return 'Ingrese una hora «Hasta» válida.';
  let duration=end-start;if(duration<=0)duration+=1440;
  if(duration>60)return `La ventana programada dura ${duration} minutos; debe ser de máximo 60 minutos.`;
  if(windowStart===patrol.windowStart&&windowEnd===patrol.windowEnd)return 'Ingrese un horario diferente al de la Patrulla original.';
  return '';
}
function checkpointInputProblem(cp:Checkpoint){
  if(!cp.name.trim())return `${cp.code}: ingrese el nombre del Hito.`;
  if(cp.name.trim().length>180)return `${cp.code}: el nombre del Hito no puede superar 180 caracteres.`;
  const hasAts=cp.atsX!=null&&cp.atsY!=null,partialAts=(cp.atsX==null)!==(cp.atsY==null);
  const hasGps=cp.latitude!=null&&cp.longitude!=null,partialGps=(cp.latitude==null)!==(cp.longitude==null);
  if(partialAts)return `${cp.code}: complete las coordenadas X e Y del plano ATS, o deje ambas vacías.`;
  if(partialGps)return `${cp.code}: complete latitud y longitud, o deje ambas vacías.`;
  if(hasAts&&(cp.atsX!<0||cp.atsX!>1||cp.atsY!<0||cp.atsY!>1))return `${cp.code}: las coordenadas ATS deben estar entre 0 y 1.`;
  if(hasGps&&(cp.latitude!<-90||cp.latitude!>90||cp.longitude!<-180||cp.longitude!>180))return `${cp.code}: use latitud entre -90 y 90 y longitud entre -180 y 180.`;
  if(cp.originMode==='ATS'&&!hasAts)return `${cp.code}: seleccione el Hito en el plano ATS para guardar sus coordenadas.`;
  if(cp.originMode==='FIELD'&&!hasGps)return `${cp.code}: capture o ingrese latitud y longitud GPS.`;
  if(cp.originMode==='MIXED'&&!hasAts&&!hasGps)return `${cp.code}: agregue una ubicación del plano ATS o una ubicación GPS.`;
  // VISINT sigue a «Requiere evidencia» al guardar (visintEnabled = requiresEvidence): desmarcarla lo apaga.
  return '';
}
function clonePatrol(p:Patrol):Patrol{return {...p,checkpoints:p.checkpoints.map(c=>({...c,rules:c.rules.map(r=>({...r}))}))}}
function normalizeProtocol(p:Protocol):Protocol{return {...p,applicablePostIds:Array.isArray(p.applicablePostIds)?[...p.applicablePostIds]:[p.postId],patrols:p.patrols.map(clonePatrol)}}
function applicablePosts(p:Protocol){return Array.isArray(p.applicablePostIds)?p.applicablePostIds:[p.postId]}
function appliesToPost(p:Protocol,postId:string){return !postId||applicablePosts(p).includes(postId)}
function statusForPost(p:Protocol,postId:string):ProtocolStatus{return appliesToPost(p,postId)?p.status:'INACTIVO'}
function scopeSummary(p:Protocol,posts:PointPost[]){const ids=new Set(applicablePosts(p));const labels=posts.filter(x=>ids.has(x.postId)).map(x=>x.postCode);if(!labels.length)return 'Sin Puestos activos';if(labels.length===posts.length)return 'Todo el Punto';return labels.join(', ')}

export default function PatrolConfig({point,onBack}:{point:PointContext;onBack:()=>void}){
  const [protocols,setProtocols]=useState<Protocol[]>([]);
  const [selectedPostId,setSelectedPostId]=useState(point.posts.find(p=>p.state!=='INACTIVE')?.postId??point.posts[0]?.postId??'');
  const [selectedProtocolId,setSelectedProtocolId]=useState('');
  const [selectedPatrolId,setSelectedPatrolId]=useState('');
  const [selectedCheckpointId,setSelectedCheckpointId]=useState('');
  const [draft,setDraft]=useState<Protocol|null>(null);
  const [patrolDraft,setPatrolDraft]=useState<Patrol|null>(null);
  const [tab,setTab]=useState<Tab>('DEFINICION');
  const [postsCollapsed,setPostsCollapsed]=useState(false);
  const [protocolsCollapsed,setProtocolsCollapsed]=useState(false);
  const stepTabsRef=useRef<HTMLDivElement>(null);
  const [query,setQuery]=useState('');
  const [protocolQuery,setProtocolQuery]=useState('');
  const [error,setError]=useState('');
  const [notice,setNotice]=useState('');
  const [loading,setLoading]=useState(true);
  const [saving,setSaving]=useState(false);
  const [scopeBusy,setScopeBusy]=useState(false);
  const [history,setHistory]=useState<Protocol[]|null>(null);
  const [libraryMode,setLibraryMode]=useState<'import'|'export'|null>(null);
  const [patrolToDuplicate,setPatrolToDuplicate]=useState<Patrol|null>(null);
  const [confirmState,setConfirmState]=useState<ConfirmState|null>(null);
  const [confirmBusy,setConfirmBusy]=useState(false);
  const [confirmError,setConfirmError]=useState('');
  const [ats,setAts]=useState<AtsMeta|null>(null);
  const [planUrl,setPlanUrl]=useState('');
  const planUrlRef=useRef('');
  const [placementMode,setPlacementMode]=useState<'NEW_ATS'|'LINK_SELECTED'|null>(null);
  const [standardUrl,setStandardUrl]=useState('');
  const standardUrlRef=useRef('');
  const photoInput=useRef<HTMLInputElement>(null);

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
  },[tab,selectedProtocolId,draft?.code]);

  const revokePlan=()=>{if(planUrlRef.current)URL.revokeObjectURL(planUrlRef.current);planUrlRef.current='';setPlanUrl('')};
  const revokeStandard=()=>{if(standardUrlRef.current)URL.revokeObjectURL(standardUrlRef.current);standardUrlRef.current='';setStandardUrl('')};
  const setPlan=(url:string)=>{revokePlan();planUrlRef.current=url;setPlanUrl(url)};
  const setStandard=(url:string)=>{revokeStandard();standardUrlRef.current=url;setStandardUrl(url)};

  const loadImage=async(checkpoint:Checkpoint)=>{const image=checkpoint.standardImages[0];if(!image){revokeStandard();return}try{const blob=await api.patrolStandardImage(checkpoint.id,image.id) as Blob;setStandard(URL.createObjectURL(blob))}catch{revokeStandard()}};
  const load=async(preferProtocolId?:string,preferPatrolId?:string,preferCheckpointId?:string)=>{
    setLoading(true);setError('');
    try{
      const rows=(await api.patrolProtocols(point.pointId) as Protocol[]).map(normalizeProtocol);setProtocols(rows);
      const postId=selectedPostId||point.posts.find(p=>p.state!=='INACTIVE')?.postId||point.posts[0]?.postId||'';if(!selectedPostId&&postId)setSelectedPostId(postId);
      const candidates=rows.filter(p=>appliesToPost(p,postId));
      const protocol=(preferProtocolId?rows.find(p=>p.id===preferProtocolId):rows.find(p=>p.id===selectedProtocolId))??candidates[0]??rows[0]??null;
      const patrol=(preferPatrolId?protocol?.patrols.find(p=>p.id===preferPatrolId):protocol?.patrols.find(p=>p.id===selectedPatrolId))??protocol?.patrols[0]??null;
      const checkpoint=(preferCheckpointId?patrol?.checkpoints.find(c=>c.id===preferCheckpointId):patrol?.checkpoints.find(c=>c.id===selectedCheckpointId))??patrol?.checkpoints[0]??null;
      setSelectedProtocolId(protocol?.id??'');setDraft(protocol?normalizeProtocol(protocol):null);
      setSelectedPatrolId(patrol?.id??'');setPatrolDraft(patrol?clonePatrol(patrol):null);setSelectedCheckpointId(checkpoint?.id??'');
      if(checkpoint?.hasStandardImage)await loadImage(checkpoint);else revokeStandard();
    }catch(e){setError(errorText(e))}finally{setLoading(false)}
  };
  const loadAts=async()=>{try{const meta=await api.atsCurrent(point.pointId) as AtsMeta|null;setAts(meta);if(meta){const blob=await api.atsPlan(point.pointId) as Blob;setPlan(URL.createObjectURL(blob))}}catch{setAts(null);revokePlan()}};
  useEffect(()=>{void load();void loadAts();return()=>{revokePlan();revokeStandard()}},[point.pointId]);

  const selectedPost=point.posts.find(p=>p.postId===selectedPostId)??point.posts[0]??null;
  const selectedPostIsInactive=selectedPost?.state==='INACTIVE';
  const activePosts=point.posts.filter(p=>p.state!=='INACTIVE');
  const inactivePosts=point.posts.filter(p=>p.state==='INACTIVE');
  const selectedCheckpoint=patrolDraft?.checkpoints.find(c=>c.id===selectedCheckpointId)??patrolDraft?.checkpoints[0]??null;
  const isDraft=draft?.status==='BORRADOR';
  const canEditSelected=!!selectedPostId&&!selectedPostIsInactive;
  const canEditDraft=!!isDraft&&canEditSelected;
  const canManageLibrary=['presidente','ggeneral','dlatam','don','dnacional','dzonal','jregional','coord','asistente'].includes(getUser());
  const selectedProtocols=useMemo(()=>[...protocols].sort((a,b)=>{const aa=appliesToPost(a,selectedPostId)?0:1;const bb=appliesToPost(b,selectedPostId)?0:1;return aa-bb||a.code.localeCompare(b.code)}),[protocols,selectedPostId]);
  const filteredProtocols=useMemo(()=>{const q=protocolQuery.trim().toLowerCase();return q?selectedProtocols.filter(protocol=>`${protocol.code} ${protocol.name}`.toLowerCase().includes(q)):selectedProtocols},[selectedProtocols,protocolQuery]);
  const visiblePosts=point.posts.filter(p=>!query.trim()||`${p.postCode} ${p.postName}`.toLowerCase().includes(query.trim().toLowerCase()));
  const postCounts=useMemo(()=>{const m=new Map<string,{count:number;active:number;draft:number}>();point.posts.forEach(p=>m.set(p.postId,{count:0,active:0,draft:0}));protocols.forEach(protocol=>applicablePosts(protocol).forEach(id=>{const row=m.get(id)??{count:0,active:0,draft:0};row.count++;if(protocol.status==='ACTIVO')row.active++;if(protocol.status==='BORRADOR')row.draft++;m.set(id,row)}));return m},[protocols,point.posts]);
  const activePostIds=new Set(activePosts.map(p=>p.postId));
  const configuredPosts=activePosts.filter(p=>(postCounts.get(p.postId)?.active??0)>0).length;
  const allPatrols=protocols.flatMap(p=>p.patrols);
  const activePatrols=protocols.filter(p=>p.status==='ACTIVO').flatMap(p=>p.patrols).length;
  const programmed=allPatrols.filter(p=>p.scheduleType==='PROGRAMMED').length;
  const unprogrammed=allPatrols.filter(p=>p.scheduleType==='UNPROGRAMMED').length;
  const evidence=patrolDraft?.checkpoints.filter(c=>c.requiresEvidence)??[];

  const selectPost=(postId:string)=>{
    setSelectedPostId(postId);
    const p=protocols.find(x=>appliesToPost(x,postId))??protocols[0]??null;
    setSelectedProtocolId(p?.id??'');setDraft(p?normalizeProtocol(p):null);
    const patrol=p?.patrols[0]??null;setSelectedPatrolId(patrol?.id??'');setPatrolDraft(patrol?clonePatrol(patrol):null);setSelectedCheckpointId(patrol?.checkpoints[0]?.id??'');
    setTab('DEFINICION');setPlacementMode(null);setHistory(null);revokeStandard();
  };
  const selectProtocol=(p:Protocol)=>{
    setSelectedProtocolId(p.id);setDraft(normalizeProtocol(p));const patrol=p.patrols[0]??null;setSelectedPatrolId(patrol?.id??'');setPatrolDraft(patrol?clonePatrol(patrol):null);setSelectedCheckpointId(patrol?.checkpoints[0]?.id??'');setTab('DEFINICION');setPlacementMode(null);setHistory(null);revokeStandard();
  };
  const selectPatrol=(p:Patrol)=>{setSelectedPatrolId(p.id);setPatrolDraft(clonePatrol(p));setSelectedCheckpointId(p.checkpoints[0]?.id??'');setTab('PATRULLA');setPlacementMode(null);revokeStandard();if(p.checkpoints[0]?.hasStandardImage)void loadImage(p.checkpoints[0])};
  const selectCheckpoint=(cp:Checkpoint)=>{setSelectedCheckpointId(cp.id);revokeStandard();if(cp.hasStandardImage)void loadImage(cp)};
  const appendCheckpoint=(created:Checkpoint)=>{
    if(!patrolDraft)return;
    const patrolId=patrolDraft.id;
    const append=(patrol:Patrol)=>patrol.id===patrolId
      ?{...patrol,checkpoints:[...patrol.checkpoints,created]}
      :patrol;
    setProtocols(current=>current.map(protocol=>protocol.id===selectedProtocolId
      ?{...protocol,patrols:protocol.patrols.map(append)}
      :protocol));
    setDraft(current=>current?{...current,patrols:current.patrols.map(append)}:current);
    setPatrolDraft(current=>current?append(current):current);
    setSelectedCheckpointId(created.id);
    setPlacementMode(null);
    setTab('REGLAS');
  };
  const updateDraft=<K extends keyof Protocol>(key:K,value:Protocol[K])=>draft&&setDraft({...draft,[key]:value});

  const createProtocol=async()=>{if(!selectedPostId||!canEditSelected)return;setError('');try{const created=normalizeProtocol(await api.createPatrolProtocol({postId:selectedPostId,name:'Nuevo protocolo de patrullas'}) as Protocol);await load(created.id);setTab('DEFINICION');setNotice(`${created.code} creado como borrador v1.`)}catch(e){setError(errorText(e))}};
  const forkProtocol=async()=>{if(!draft||!canEditSelected)return;setSaving(true);try{const forked=normalizeProtocol(await api.forkPatrolProtocol(draft.id) as Protocol);await load(forked.id,forked.patrols[0]?.id);setTab('DEFINICION');setNotice(`Se creó ${forked.code} v${forked.versionNo} en borrador. La versión publicada permanece inmutable.`)}catch(e){setError(errorText(e))}finally{setSaving(false)}};
  const protocolBody=()=>draft?{name:draft.name,description:draft.description,applicablePostIds:draft.applicablePostIds}:null;
  const saveProtocol=async()=>{if(!draft||!canEditDraft)return;if(!draft.name.trim()){setError('Ingrese el nombre del Protocolo antes de guardar.');setTab('DEFINICION');return}if(draft.name.trim().length>180){setError('El nombre del Protocolo no puede superar 180 caracteres.');setTab('DEFINICION');return}if(draft.description.length>1000){setError('La descripción del Protocolo no puede superar 1000 caracteres.');setTab('DEFINICION');return}setSaving(true);setError('');try{await api.savePatrolProtocol(draft.id,protocolBody());await load(draft.id,selectedPatrolId,selectedCheckpointId);setNotice('Borrador guardado correctamente.')}catch(e){setError(errorText(e))}finally{setSaving(false)}};
  const publish=async()=>{if(!draft||!canEditDraft)return;
    if(!draft.name.trim()){setError('Ingrese el nombre del Protocolo antes de publicar.');setTab('DEFINICION');return}
    const patrols=draft.patrols.map(p=>p.id===patrolDraft?.id?patrolDraft:p);
    if(!patrols.length){setError('Agregue al menos una Patrulla antes de publicar el Protocolo.');setTab('PATRULLA');return}
    for(const patrol of patrols){const issue=patrolInputProblem(patrol);if(issue){setError(issue);setTab('PATRULLA');return}
      if(patrol.structureType==='CLOSED'&&!patrol.checkpoints.length){setError(`${patrol.code}: agregue al menos un Hito antes de publicar esta Patrulla Cerrada.`);setSelectedPatrolId(patrol.id);setPatrolDraft(clonePatrol(patrol));setTab('HITOS');return}
      for(const cp of patrol.checkpoints){const checkpointIssue=checkpointInputProblem(cp);if(checkpointIssue){setError(checkpointIssue);setSelectedPatrolId(patrol.id);setPatrolDraft(clonePatrol(patrol));setSelectedCheckpointId(cp.id);setTab('HITOS');return}
        if(cp.visintEnabled&&cp.standardImages.length===0){setError(`${patrol.code} / ${cp.code}: VISINT está activo y requiere al menos una foto estándar antes de publicar.`);setSelectedPatrolId(patrol.id);setPatrolDraft(clonePatrol(patrol));setSelectedCheckpointId(cp.id);setTab('EVIDENCIAS');return}
      }
    }
    setSaving(true);setError('');try{await api.savePatrolProtocol(draft.id,protocolBody());if(patrolDraft)await savePatrolInternal(false);const published=normalizeProtocol(await api.publishPatrolProtocol(draft.id) as Protocol);await load(published.id,selectedPatrolId,selectedCheckpointId);const count=applicablePosts(published).length;setNotice(count?`Protocolo ${published.code} publicado y activo en ${count} Puesto${count===1?'':'s'}.`:`Protocolo ${published.code} publicado en estado Inactivo.`)}catch(e){setError(errorText(e))}finally{setSaving(false)}};
  const showHistory=async()=>{if(!draft)return;try{setHistory((await api.patrolProtocolHistory(draft.id) as Protocol[]).map(normalizeProtocol))}catch(e){setError(errorText(e))}};
  const applyPublishedScope=async(protocolId:string,nextPostIds:string[],postLabel:string,activating:boolean)=>{if(!canEditSelected)return;setScopeBusy(true);setError('');try{const saved=normalizeProtocol(await api.patrolProtocolScope(protocolId,nextPostIds) as Protocol);await load(saved.id,selectedPatrolId,selectedCheckpointId);setNotice(activating?`Protocolo activado para ${postLabel}.`:`Protocolo inactivado para ${postLabel}.`)}catch(e){setError(errorText(e))}finally{setScopeBusy(false)}};
  const toggleProtocolPost=(postId:string,checked:boolean)=>{
    if(!draft||!canEditSelected)return;const current=new Set(applicablePosts(draft));const post=point.posts.find(p=>p.postId===postId);const label=post?`${post.postCode} · ${post.postName}`:'el Puesto';if(post?.state==='INACTIVE')return;if(checked)current.add(postId);else current.delete(postId);const next=Array.from(current);
    if(isDraft){updateDraft('applicablePostIds',next);return}
    setConfirmState(checked?{title:'¿Activar el Protocolo en este Puesto?',message:`El Protocolo quedará activo en ${label} inmediatamente. La misma versión continuará activa en los demás Puestos seleccionados.`,confirmLabel:'Guardar y activar',tone:'warning',run:async()=>{await applyPublishedScope(draft.id,next,label,true)}}:{title:'¿Inactivar el Protocolo en este Puesto?',message:`El Protocolo dejará de estar activo en ${label}. La versión publicada y su historial no se eliminan.`,confirmLabel:'Inactivar en este Puesto',tone:'warning',run:async()=>{await applyPublishedScope(draft.id,next,label,false)}});
  };

  const createPatrol=async()=>{if(!draft||!canEditDraft)return;if(draft.patrols.length>=15){setError('Este Protocolo ya alcanzó el máximo de 15 Patrullas. Para continuar, cree un nuevo Protocolo.');return}try{const created=await api.createPatrol(draft.id,{name:'Nueva patrulla',structureType:'CLOSED',scheduleType:'PROGRAMMED'}) as Patrol;await load(draft.id,created.id);setTab('PATRULLA');setNotice(`${created.code} creada.`)}catch(e){setError(errorText(e))}};
  const duplicatePatrol=async(windowStart:string,windowEnd:string)=>{if(!draft||!canEditDraft||!patrolToDuplicate)return;setSaving(true);setError('');try{const created=await api.duplicatePatrol(patrolToDuplicate.id,{windowStart,windowEnd}) as Patrol;setPatrolToDuplicate(null);await load(draft.id,created.id);setTab('PATRULLA');setNotice(`${created.code} duplicada desde ${patrolToDuplicate.code} con horario ${windowStart}–${windowEnd}.`)}catch(e){setError(errorText(e))}finally{setSaving(false)}};
  const savePatrolInternal=async(reload=true)=>{if(!patrolDraft||!canEditDraft)return;const issue=patrolInputProblem(patrolDraft);if(issue)throw new Error(issue);const body={name:patrolDraft.name,description:patrolDraft.description,structureType:patrolDraft.structureType,scheduleType:patrolDraft.scheduleType,sequenceType:patrolDraft.sequenceType,windowStart:patrolDraft.windowStart,windowEnd:patrolDraft.windowEnd,repetitions:patrolDraft.repetitions};const saved=await api.savePatrol(patrolDraft.id,body) as Patrol;if(reload){await load(selectedProtocolId,saved.id,selectedCheckpointId);setNotice(`${saved.code} guardada en el borrador.`)}};
  const savePatrol=async()=>{setSaving(true);try{await savePatrolInternal(true)}catch(e){setError(errorText(e))}finally{setSaving(false)}};
  const requestDeletePatrol=()=>{if(!patrolDraft||!draft||!isDraft)return;const id=patrolDraft.id;const code=patrolDraft.code;setConfirmState({title:`¿Eliminar la patrulla ${code}?`,message:`Se eliminará ${code} de este borrador. Esta acción no se puede deshacer.`,confirmLabel:'Eliminar patrulla',tone:'danger',run:async()=>{await api.deletePatrol(id);await load(draft.id);setTab('PATRULLA');setNotice('Patrulla eliminada del borrador.')}})};
  const requestOpenPatrol=()=>{if(!patrolDraft)return;if(!patrolDraft.checkpoints.length){setPatrolDraft({...patrolDraft,structureType:'OPEN',sequenceType:null});return}setConfirmState({title:'¿Cambiar a Patrulla Abierta?',message:'Al guardar una Patrulla Abierta se eliminarán sus Hitos predefinidos. Esta acción afecta únicamente al borrador actual.',confirmLabel:'Cambiar a Abierta',tone:'warning',run:()=>{setPatrolDraft({...patrolDraft,structureType:'OPEN',sequenceType:null})}})};

  const addAtsCheckpoint=async(x:number,y:number)=>{if(!patrolDraft||!isDraft||!ats)return;setError('');try{const created=await api.createPatrolCheckpoint(patrolDraft.id,{name:'Nuevo Hito',description:'',originMode:'ATS',atsPackageId:ats.id,atsX:x,atsY:y,controlType:'INSPECCION_VISUAL',requiresEvidence:true}) as Checkpoint;appendCheckpoint(created);setNotice(`${created.code} agregado desde el plano ATS.`)}catch(e){setError(errorText(e))}};
  const addFieldCheckpoint=()=>{if(!patrolDraft||!isDraft)return;if(!navigator.geolocation){setError('Este dispositivo no ofrece geolocalización. Use “Agregar hito en plano” o habilite GPS.');return}setNotice('Capturando coordenadas GPS del Hito…');navigator.geolocation.getCurrentPosition(async pos=>{try{const created=await api.createPatrolCheckpoint(patrolDraft.id,{name:'Nuevo Hito de campo',description:'',originMode:'FIELD',latitude:pos.coords.latitude,longitude:pos.coords.longitude,gpsAccuracyM:pos.coords.accuracy,controlType:'INSPECCION_VISUAL',requiresEvidence:true}) as Checkpoint;appendCheckpoint(created);setNotice(`${created.code}: ubicación GPS capturada.`)}catch(e){setError(errorText(e))}},err=>setError(`No se pudo capturar GPS: ${err.message}`),{enableHighAccuracy:true,timeout:15000,maximumAge:0})};
  const linkSelectedOnPlan=async(x:number,y:number)=>{if(!selectedCheckpoint||!patrolDraft||!ats)return;try{const cp=selectedCheckpoint;const saved=await api.savePatrolCheckpoint(cp.id,{name:cp.name,description:cp.description,originMode:cp.latitude!=null&&cp.longitude!=null?'MIXED':'ATS',atsPackageId:ats.id,atsX:x,atsY:y,latitude:cp.latitude,longitude:cp.longitude,gpsAccuracyM:cp.gpsAccuracyM,controlType:cp.controlType,requiresEvidence:cp.requiresEvidence,standardImageNotes:cp.standardImageNotes}) as Checkpoint;setPlacementMode(null);await load(selectedProtocolId,patrolDraft.id,saved.id);setNotice(`${saved.code} vinculado al plano ATS.`)}catch(e){setError(errorText(e))}};
  const captureGpsForSelected=()=>{if(!selectedCheckpoint||!patrolDraft||!navigator.geolocation)return;setNotice('Capturando GPS actual…');navigator.geolocation.getCurrentPosition(async pos=>{try{const cp=selectedCheckpoint;const saved=await api.savePatrolCheckpoint(cp.id,{name:cp.name,description:cp.description,originMode:cp.atsX!=null&&cp.atsY!=null?'MIXED':'FIELD',atsPackageId:cp.atsPackageId,atsX:cp.atsX,atsY:cp.atsY,latitude:pos.coords.latitude,longitude:pos.coords.longitude,gpsAccuracyM:pos.coords.accuracy,controlType:cp.controlType,requiresEvidence:cp.requiresEvidence,standardImageNotes:cp.standardImageNotes}) as Checkpoint;await load(selectedProtocolId,patrolDraft.id,saved.id);setNotice(`${saved.code}: GPS actualizado desde campo.`)}catch(e){setError(errorText(e))}},err=>setError(`No se pudo capturar GPS: ${err.message}`),{enableHighAccuracy:true,timeout:15000,maximumAge:0})};
  const updateCheckpoint=<K extends keyof Checkpoint>(key:K,value:Checkpoint[K])=>{if(!patrolDraft||!selectedCheckpoint)return;const id=selectedCheckpoint.id;setPatrolDraft(d=>d&&{...d,checkpoints:d.checkpoints.map(c=>c.id===id?{...c,[key]:value}:c)})};
  const toggleRule=(kind:RuleType,checked:boolean)=>{if(!selectedCheckpoint)return;const rules=selectedCheckpoint.rules.some(r=>r.ruleType===kind)?selectedCheckpoint.rules.map(r=>r.ruleType===kind?{...r,required:checked}:r):[...selectedCheckpoint.rules,{id:`local-${kind}`,checkpointId:selectedCheckpoint.id,sortOrder:selectedCheckpoint.rules.length+1,ruleType:kind,required:checked,evidenceRequired:kind==='FOTOGRAFIA'}];updateCheckpoint('rules',rules)};
  const saveCheckpoint=async()=>{if(!selectedCheckpoint||!patrolDraft||!isDraft)return;const issue=checkpointInputProblem(selectedCheckpoint);if(issue){setError(issue);return}
    setSaving(true);let checkpointSaved=false;try{const cp=selectedCheckpoint;const hasGps=cp.latitude!=null&&cp.longitude!=null,hasAts=cp.atsX!=null&&cp.atsY!=null;
    await api.savePatrolCheckpoint(cp.id,{name:cp.name,description:cp.description,originMode:hasGps&&hasAts?'MIXED':hasGps?'FIELD':hasAts?'ATS':cp.originMode,atsPackageId:cp.atsPackageId,atsX:cp.atsX,atsY:cp.atsY,latitude:cp.latitude,longitude:cp.longitude,gpsAccuracyM:cp.gpsAccuracyM,controlType:cp.controlType,requiresEvidence:cp.requiresEvidence,standardImageNotes:cp.standardImageNotes,visintEnabled:cp.requiresEvidence,matchThreshold:cp.matchThreshold??null,radiusM:cp.radiusM??0});checkpointSaved=true;await api.savePatrolCheckpointRules(cp.id,{rules:cp.rules.filter(r=>r.required).map(r=>({ruleType:r.ruleType,required:true,evidenceRequired:r.evidenceRequired}))});await load(selectedProtocolId,patrolDraft.id,cp.id);setNotice(`${cp.code} guardado.`)}catch(e){setError(checkpointSaved?`El Hito se guardó, pero sus reglas no: ${errorText(e)}`:errorText(e))}finally{setSaving(false)}};
  const requestDeleteCheckpoint=()=>{if(!selectedCheckpoint||!patrolDraft||!isDraft)return;const id=selectedCheckpoint.id;const code=selectedCheckpoint.code;const patrolId=patrolDraft.id;setConfirmState({title:`¿Eliminar el Hito ${code}?`,message:`Se eliminará ${code} de esta Patrulla. Esta acción no se puede deshacer.`,confirmLabel:'Eliminar Hito',tone:'danger',run:async()=>{await api.deletePatrolCheckpoint(id);await load(selectedProtocolId,patrolId);setNotice('Hito eliminado del borrador.')}})};
  const uploadPhotos=async(files:File[])=>{
    if(!selectedCheckpoint||!patrolDraft||!isDraft||!files.length)return;setError('');
    const checkpointId=selectedCheckpoint.id;
    const r=await uploadStandardImages(files,selectedCheckpoint.standardImages.length,f=>api.uploadPatrolStandardImage(checkpointId,f),
      (done,total)=>setNotice(total>1?`Subiendo foto estándar ${done} de ${total}…`:'Subiendo foto estándar…'),errorText);
    if(r.uploaded)await load(selectedProtocolId,patrolDraft.id,checkpointId);
    setNotice(r.uploaded?uploadSummary(r.uploaded):'');if(r.problems.length)setError(r.problems.join(' · '));
  };
  const removePhoto=async(imageId:string)=>{if(!selectedCheckpoint||!patrolDraft||!isDraft)return;try{await api.deletePatrolStandardImage(selectedCheckpoint.id,imageId);await load(selectedProtocolId,patrolDraft.id,selectedCheckpoint.id);setNotice('Foto estándar retirada del borrador.')}catch(e){setError(errorText(e))}};
  const onPlanClick=async(x:number,y:number)=>{if(!placementMode||!planUrl||!isDraft)return;if(placementMode==='NEW_ATS')await addAtsCheckpoint(x,y);else await linkSelectedOnPlan(x,y)};
  const runConfirm=async()=>{if(!confirmState||confirmBusy)return;setConfirmBusy(true);setError('');setConfirmError('');try{await confirmState.run();setConfirmState(null)}catch(e){setConfirmError(errorText(e))}finally{setConfirmBusy(false)}};

  return <div className="services-v01 bitacora-config-page patrol-config-page nov-page cj-pilot cfg-pilot">
    <div className="ser-breadcrumbs"><button type="button" onClick={onBack}><ArrowLeft size={15}/>Volver a Configuración</button><span>/</span><small>Patrullas</small></div>
    <div className="bit-titlebar"><div><div className="ser-title-row"><h2>Patrullas</h2><span>Configuración de recorridos, hitos y reglas del Punto</span></div><small>El Protocolo agrupa Patrullas; cada Patrulla define su recorrido, Hitos, reglas y evidencias.</small></div><div className="bit-title-actions"><button type="button" disabled><Route size={15}/>Modelos de Compañía</button><button type="button" disabled><ShieldCheck size={15}/>Estándares Cajamarca</button></div></div>
    <div className="bit-context panel"><div><span>Compañía</span><strong>{point.companyName}</strong></div><div><span>Servicio</span><strong>{point.serviceName}</strong></div><div><span>Cliente</span><strong>{point.clientName}</strong></div><div><span>Punto</span><strong>{point.pointName}</strong></div><div><span>Plano ATS</span><strong>{ats?`r${ats.revisionNo} · vigente`:'No disponible'}</strong></div></div>
    <div className="cj-pilot__kpis"><article><span className="ser-kpi-icon blue"><ShieldCheck/></span><div><small>Puestos activos</small><strong>{activePosts.length}</strong><em>{inactivePosts.length} inactivos conservados</em></div></article><article><span className="ser-kpi-icon green"><BadgeCheck/></span><div><small>Puestos con protocolo activo</small><strong>{configuredPosts}/{activePosts.length}</strong><em>cobertura operativa</em></div></article><article><span className="ser-kpi-icon blue"><Route/></span><div><small>Patrullas</small><strong>{allPatrols.length}</strong><em>configuradas</em></div></article><article><span className="ser-kpi-icon green"><Clock/></span><div><small>Programadas</small><strong>{programmed}</strong><em>con ventana</em></div></article><article><span className="ser-kpi-icon amber"><RefreshCcw/></span><div><small>No programadas</small><strong>{unprogrammed}</strong><em>inicio según necesidad</em></div></article></div>
    {error&&<div className="ser-error"><AlertTriangle size={16}/><span>{error}</span><button type="button" onClick={()=>setError('')}>Cerrar</button></div>}
    {notice&&<div className="posts-notice"><Info size={15}/><span>{notice}</span></div>}

    <div className={`bit-main-grid${postsCollapsed?' posts-collapsed':''}${protocolsCollapsed?' protocols-collapsed':''}`}>
      <section className="ser-table-card bit-posts-card"><header><div><h3>Unidades del Punto</h3><span>{postsCollapsed&&selectedPost?`Seleccionado: ${selectedPost.postCode} · ${selectedPost.postName}`:'Seleccione una Unidad para configurar sus Protocolos'}</span></div><button type="button" className="bit-posts-toggle" aria-expanded={!postsCollapsed} aria-controls="patrol-post-list-content" aria-label={postsCollapsed?'Expandir panel Unidades del Punto':'Contraer panel Unidades del Punto'} title={postsCollapsed?'Expandir panel':'Contraer panel'} onClick={()=>setPostsCollapsed(value=>!value)}>{postsCollapsed?<ChevronRight size={16}/>:<ChevronLeft size={16}/>}</button></header><div id="patrol-post-list-content" hidden={postsCollapsed}><div className="bit-search nov-main-search"><Search size={15}/><input value={query} onChange={e=>setQuery(e.target.value)} placeholder="Buscar unidad por código o nombre…"/></div><div className="bit-post-list">{visiblePosts.map(post=>{const counts=postCounts.get(post.postId)??{count:0,active:0,draft:0};const inactive=post.state==='INACTIVE';const status=inactive?`Inactivo · ${counts.count} protocolo${counts.count===1?'':'s'} conservado${counts.count===1?'':'s'}`:counts.active?`${counts.active} protocolo${counts.active===1?'':'s'} activo${counts.active===1?'':'s'} · Configurado`:counts.draft?`${counts.draft} borrador${counts.draft===1?'':'es'} · Sin protocolo activo`:'Sin protocolo activo · Pendiente';return <button type="button" key={post.postId} className={`${selectedPostId===post.postId?'selected ':''}${inactive?'inactive':''}`} onClick={()=>selectPost(post.postId)} title={inactive?'Puesto inactivo en SIC: Comercial. Solo consulta.':undefined}><span className="bit-post-icon"><ShieldCheck size={17}/></span><div><strong>{post.postCode}</strong><span>{post.postName}</span><small>{status}</small></div><span className={`bit-status-dot ${inactive?'inactive':counts.active?'good':'warn'}`}/><ChevronRight size={15}/></button>})}</div></div></section>

      <section className="ser-table-card bit-protocols-card"><header><div><h3>Protocolos del Punto</h3><span>{selectedPost?`${selectedPost.postCode} · ${selectedPost.postName}`:'Seleccione un Puesto'}</span></div><button type="button" className="bit-protocols-toggle" aria-expanded={!protocolsCollapsed} aria-controls="patrol-protocol-list-content" aria-label={protocolsCollapsed?'Expandir panel Protocolos del Punto':'Contraer panel Protocolos del Punto'} title={protocolsCollapsed?'Expandir panel':'Contraer panel'} onClick={()=>setProtocolsCollapsed(value=>!value)}>{protocolsCollapsed?<ChevronRight size={16}/>:<ChevronLeft size={16}/>}</button></header><div id="patrol-protocol-list-content" hidden={protocolsCollapsed}><div className="bit-protocol-actions"><button type="button" className="primary" onClick={()=>void createProtocol()} disabled={!canEditSelected} title={selectedPostIsInactive?'Puesto inactivo: solo consulta.':undefined}><Plus size={14}/>Crear protocolo</button><button type="button" onClick={()=>setLibraryMode('import')} disabled={!canEditSelected||!canManageLibrary} title={selectedPostIsInactive?'Puesto inactivo: solo consulta.':undefined}><Download size={14}/>Importar protocolo</button></div><div className="bit-search nov-main-search"><Search size={15}/><input value={protocolQuery} onChange={e=>setProtocolQuery(e.target.value)} placeholder="Buscar protocolo por código o nombre…"/></div><div className="bit-protocol-table-wrap"><DataTable caption="Protocolos de Patrullas del Punto" className="bit-protocol-table"
        rows={filteredProtocols} getRowId={p => p.id}
        emptyMessage={protocolQuery.trim()?'No hay Protocolos para este criterio.':'Este Punto todavía no tiene protocolos de Patrullas.'}
        loadingMessage={loading?'Cargando protocolos…':undefined}
        rowClassName={p => selectedProtocolId===p.id?'selected':''}
        onRowClick={(p, element) => { element.querySelector<HTMLButtonElement>('button')?.focus({preventScroll: true}); selectProtocol(p); }}
        columns={[
          {id: "code", header: "Código", cell: p => <button type="button" className="cj-data-table__row-action" aria-pressed={selectedProtocolId===p.id} onClick={() => selectProtocol(p)}>{p.code}</button>},
          {id: "protocol", header: "Protocolo", cell: p => <><strong>{p.name}</strong><small>{scopeSummary(p,point.posts)}</small></>},
          {id: "patrols", header: "Patrullas", cell: p => p.patrols.length},
          {id: "status", header: "Estado", cell: p => { const contextual=selectedPostIsInactive?'INACTIVO':statusForPost(p,selectedPostId); const applies=appliesToPost(p,selectedPostId); return <><span className={`bit-protocol-state ${contextual.toLowerCase()}`}>{statusLabel(contextual)}</span>{selectedPostIsInactive?<small className="bit-contextual-note">Puesto inactivo SIC: Comercial</small>:!applies&&<small className="bit-contextual-note">No aplica al puesto</small>}</>; }}
        ]}/></div></div></section>

      <section className="ser-table-card bit-detail-card">
        {!draft?<div className="bit-detail-empty">{selectedPostIsInactive?<><Info size={30}/><strong>Puesto inactivo en SIC: Comercial</strong><span>Se conserva su configuración e historial. Esta vista es de solo lectura.</span></>:<><Route size={30}/><strong>Seleccione o cree un protocolo</strong><span>Luego podrá definir una o más Patrullas dentro de él.</span></>}</div>:<>
          <header className="bit-detail-header"><div><h3>{draft.code} · {draft.name}</h3><small className="bit-contextual-note">v{draft.versionNo} · {statusLabel(draft.status)}{!isDraft?` · ${applicablePosts(draft).filter(id=>activePostIds.has(id)).length}/${activePosts.length} Puestos activos`:''}</small></div><div><button type="button" onClick={()=>void showHistory()}><History size={14}/>Historial</button>{!isDraft&&canManageLibrary&&<button type="button" onClick={()=>setLibraryMode('export')}><Upload size={14}/>Exportar protocolo</button>}{isDraft?<><button type="button" onClick={()=>void saveProtocol()} disabled={saving||!canEditDraft}><Save size={14}/>{saving?'Guardando…':'Guardar borrador'}</button><button type="button" className="primary" onClick={()=>void publish()} disabled={saving||!canEditDraft}><ShieldCheck size={14}/>Publicar versión</button></>:<button type="button" onClick={()=>void forkProtocol()} disabled={saving||!canEditSelected}><Plus size={14}/>Crear nueva versión</button>}</div></header>
          {selectedPostIsInactive?<div className="bit-selection-warning"><Info size={15}/><span>Puesto inactivo en SIC: Comercial. Se conserva su configuración e historial; esta vista es de solo lectura.</span></div>:!appliesToPost(draft,selectedPostId)&&<div className="bit-selection-warning"><Info size={15}/><span>Este Protocolo está inactivo en el Puesto seleccionado. Puede activarlo marcando ese Puesto desde Definición.</span></div>}
          <div className="bit-accreditation-strip"><div className="bit-accreditation-label"><Route size={15}/><div><strong>Patrullas ({draft.patrols.length}/15)</strong><span>Máximo 15 por Protocolo. Si necesita más, cree un nuevo Protocolo.</span></div></div><div className="bit-accreditation-options">{draft.patrols.map(p=><button type="button" key={p.id} className={selectedPatrolId===p.id?'active':''} onClick={()=>selectPatrol(p)}><b>{p.code}</b><span>{p.name}</span></button>)}{canEditDraft&&<button type="button" className="add" onClick={()=>void createPatrol()} disabled={draft.patrols.length>=15} title={draft.patrols.length>=15?'Máximo 15 Patrullas por Protocolo':''}><Plus size={14}/>Nueva patrulla</button>}{isDraft&&patrolDraft&&<button className="duplicate" type="button" onClick={()=>setPatrolToDuplicate(patrolDraft)} disabled={draft.patrols.length>=15||patrolDraft.scheduleType!=='PROGRAMMED'} title={draft.patrols.length>=15?'Máximo 15 Patrullas por Protocolo':patrolDraft.scheduleType!=='PROGRAMMED'?'Solo las Patrullas Programadas tienen un horario para duplicar':'Duplicar la Patrulla cambiando únicamente su horario'}><Copy size={14}/>Duplicar patrulla</button>}</div></div>
          <div className="bit-step-tabs-rail"><div className="bit-step-tabs" ref={stepTabsRef}>{TABS.map(item=><button type="button" key={item.key} className={tab===item.key?'active':''} onClick={()=>setTab(item.key)}><b>{item.short}</b>{item.label}</button>)}</div></div><div className="bit-version-lock"><ShieldCheck size={14}/><span>{isDraft?'Borrador editable. Al publicar, la versión queda inmutable.':'Versión publicada e inmutable en contenido. La activación por Puesto sí puede modificarse desde Definición sin crear una nueva versión.'}</span></div>
          {tab==='DEFINICION'?<div className="bit-detail-body"><ProtocolDefinitionTab draft={draft} posts={point.posts} editableContent={canEditDraft} selectedPostIsInactive={selectedPostIsInactive} scopeBusy={scopeBusy} update={updateDraft} onTogglePost={toggleProtocolPost}/></div>:<fieldset className="bit-detail-body bit-version-fieldset" disabled={!canEditDraft}>
            {tab==='PATRULLA'&&(patrolDraft?<PatrolTab patrol={patrolDraft} setPatrol={setPatrolDraft} onSave={()=>void savePatrol()} onDelete={requestDeletePatrol} onRequestOpen={requestOpenPatrol}/>:<EmptyTab title="Cree o seleccione una Patrulla" help="El Protocolo puede contener hasta 15 Patrullas."/>)}
            {tab==='HITOS'&&(patrolDraft?<HitsTab patrol={patrolDraft} selectedCheckpointId={selectedCheckpointId} ats={ats} planUrl={planUrl} isDraft={!!isDraft} onChoose={selectCheckpoint} onPlacement={mode=>{setError('');setPlacementMode(mode)}} onField={addFieldCheckpoint}/>:<EmptyTab title="Seleccione una Patrulla" help="Los Hitos pertenecen a una Patrulla específica."/>)}
            {tab==='REGLAS'&&(!selectedCheckpoint?<EmptyTab title="Seleccione un Hito" help="Las reglas se configuran Hito por Hito."/>:<CheckpointEditor cp={selectedCheckpoint} update={updateCheckpoint} toggleRule={toggleRule} onSave={()=>void saveCheckpoint()} onDelete={requestDeleteCheckpoint} onCaptureGps={captureGpsForSelected} onLinkPlan={()=>{setError('');setPlacementMode('LINK_SELECTED')}} onPhoto={()=>photoInput.current?.click()} onRemovePhoto={id=>void removePhoto(id)}/>)}
            {tab==='EVIDENCIAS'&&<EvidenceTab evidence={evidence} onOpen={cp=>{selectCheckpoint(cp);setTab('REGLAS')}}/>}
            {tab==='TRAZABILIDAD'&&<TraceabilityTab protocol={draft} patrol={patrolDraft} onHistory={()=>void showHistory()}/>} 
          </fieldset>}
        </>}
      </section>
    </div>

    {placementMode&&isDraft&&patrolDraft&&<PatrolPlanPicker planUrl={planUrl} checkpoints={patrolDraft.checkpoints} selectedId={placementMode==='LINK_SELECTED'?selectedCheckpoint?.id:undefined} error={error} onCancel={()=>setPlacementMode(null)} onConfirm={onPlanClick}/>}
    <input ref={photoInput} type="file" accept="image/png,image/jpeg,image/webp" multiple hidden onChange={e=>{const files=Array.from(e.currentTarget.files??[]);e.currentTarget.value='';void uploadPhotos(files)}}/>
    {patrolToDuplicate&&<DuplicatePatrolDialog patrol={patrolToDuplicate} busy={saving} onCancel={()=>!saving&&setPatrolToDuplicate(null)} onConfirm={duplicatePatrol}/>}
    {libraryMode&&selectedPost&&<ProtocolLibraryModal module="patrols" mode={libraryMode} postId={selectedPost.postId} postLabel={`${selectedPost.postCode} · ${selectedPost.postName}`} companyName={point.companyName} source={draft?{id:draft.id,code:draft.code,name:draft.name,versionNo:draft.versionNo}:undefined} onClose={()=>setLibraryMode(null)} onImported={async imported=>{await load(imported.id,imported.patrols[0]?.id);setTab('DEFINICION');setNotice(`${imported.code} importado como borrador. Revise las ubicaciones y publique cuando esté listo.`)}} onExported={entry=>setNotice(entry.alreadyExported?'La versión ya estaba exportada.':`Versión exportada a ${entry.scope==='COMPANY'?'Modelos de Compañía':'Estándares Cajamarca'}.`)}/>}
    {history&&<div className="pat-modal-backdrop" onClick={()=>setHistory(null)}><section className="pat-history-modal" onClick={e=>e.stopPropagation()}><header><div><h3>Historial · {draft?.code}</h3><span>Snapshots publicados del Protocolo de Patrullas.</span></div><button type="button" onClick={()=>setHistory(null)}><X size={18}/></button></header><div>{history.map(v=><article key={v.id}><div><strong>v{v.versionNo}</strong><span className={`bit-protocol-state ${v.status.toLowerCase()}`}>{statusLabel(v.status)}</span></div><div><b>{v.name}</b><small>{v.patrols.length} patrullas · {v.patrols.reduce((s,p)=>s+p.checkpoints.length,0)} hitos</small></div><small>{v.lastPublishedAt?new Date(v.lastPublishedAt).toLocaleString('es-EC'):'Borrador no publicado'}</small></article>)}</div></section></div>}
    {confirmState&&<ConfirmDialog title={confirmState.title} body={<p>{confirmState.message}</p>} confirmLabel={confirmState.confirmLabel} tone={confirmState.tone==='danger'?'danger':'primary'} busy={confirmBusy} error={confirmError} onCancel={()=>{setConfirmState(null);setConfirmError('')}} onConfirm={()=>void runConfirm()}/>} 
  </div>;
}

function ProtocolDefinitionTab({draft,posts,editableContent,selectedPostIsInactive,scopeBusy,update,onTogglePost}:{draft:Protocol;posts:PointPost[];editableContent:boolean;selectedPostIsInactive:boolean;scopeBusy:boolean;update:<K extends keyof Protocol>(key:K,value:Protocol[K])=>void;onTogglePost:(postId:string,checked:boolean)=>void}){
  const selected=new Set(applicablePosts(draft));
  return <div className="bit-section"><div className="bit-section-title"><div><b>Definición del Protocolo</b><span>El contenido versionado permanece inmutable después de publicar. La activación por Puesto puede ajustarse en cualquier momento.</span></div></div><div className="bit-definition-grid"><label><span>Código</span><input value={draft.code} disabled/></label><label className="wide"><span>Nombre del protocolo</span><input value={draft.name} disabled={!editableContent} onChange={e=>update('name',e.target.value)}/></label><label className="full"><span>Descripción</span><textarea value={draft.description} disabled={!editableContent} onChange={e=>update('description',e.target.value)} placeholder="Describa el alcance general del protocolo…"/></label><div className="full bit-applicability-block"><div className="bit-applicability-head"><span>Activación por Puesto</span><small>Marque los Puestos donde este Protocolo debe estar activo. Desmarcar un Puesto inactiva únicamente ese Puesto.</small></div><div className="bit-applicability-grid">{posts.map(post=>{const checked=selected.has(post.postId);return <label key={post.postId} className={`bit-applicability-option ${checked?'selected':''} ${scopeBusy?'busy':''}`}><input type="checkbox" checked={checked} disabled={scopeBusy||selectedPostIsInactive||post.state==='INACTIVE'} onChange={e=>onTogglePost(post.postId,e.target.checked)}/><div><strong>{post.postCode}</strong><span>{post.postName}</span><small>{checked?(draft.status==='BORRADOR'?'Se activará al publicar':'Activo en este Puesto'):'Inactivo en este Puesto'}</small></div></label>})}</div></div></div><div className="bit-info-box"><Info size={15}/><span>Un mismo Protocolo puede estar activo simultáneamente en varios Puestos del Punto. El contenido se versiona una sola vez; su activación operativa se controla por Puesto.</span></div></div>;
}

function PatrolTab({patrol,setPatrol,onSave,onDelete,onRequestOpen}:{patrol:Patrol;setPatrol:(p:Patrol)=>void;onSave:()=>void;onDelete:()=>void;onRequestOpen:()=>void}){
  return <div className="bit-section"><div className="bit-section-title"><div><b>Patrulla</b><span>Defina la ruta o recorrido operativo de la Patrulla.</span></div><button type="button" className="bit-accreditation-delete" onClick={onDelete}><Trash2 size={14}/>Eliminar patrulla</button></div><div className="bit-definition-grid bit-accreditation-grid"><label><span>Código</span><input value={patrol.code} disabled/></label><label className="wide"><span>Nombre de la patrulla</span><input value={patrol.name} onChange={e=>setPatrol({...patrol,name:e.target.value})}/></label><label className="full"><span>Descripción</span><textarea value={patrol.description} onChange={e=>setPatrol({...patrol,description:e.target.value})} placeholder="Describa el recorrido operativo…"/></label></div><div className="pat-mode-grid"><section><strong>Modalidad espacial</strong><span>Define si el recorrido usa Hitos predefinidos.</span><div><button type="button" className={patrol.structureType==='CLOSED'?'active':''} onClick={()=>setPatrol({...patrol,structureType:'CLOSED',sequenceType:patrol.sequenceType??'STRICT'})}>Cerrada</button><button type="button" className={patrol.structureType==='OPEN'?'active':''} onClick={onRequestOpen}>Abierta</button></div></section><section><strong>Modalidad temporal</strong><span>Define cómo inicia la ejecución.</span><div><button type="button" className={patrol.scheduleType==='PROGRAMMED'?'active':''} onClick={()=>setPatrol({...patrol,scheduleType:'PROGRAMMED',windowStart:patrol.windowStart??'22:00',windowEnd:patrol.windowEnd??'22:45'})}>Programada</button><button type="button" className={patrol.scheduleType==='UNPROGRAMMED'?'active':''} onClick={()=>setPatrol({...patrol,scheduleType:'UNPROGRAMMED',windowStart:null,windowEnd:null})}>No programada</button></div></section></div>{patrol.scheduleType==='PROGRAMMED'?<div className="pat-programming-card"><div className="pat-section-heading"><Clock/><div><strong>Ventana de ejecución</strong><span>Máximo 1 hora. La Patrulla debe finalizar dentro de la ventana para ser puntual.</span></div></div><div className="pat-time-row"><label><span>Desde</span><input type="time" value={patrol.windowStart??''} onChange={e=>setPatrol({...patrol,windowStart:e.target.value})}/></label><label><span>Hasta</span><input type="time" value={patrol.windowEnd??''} onChange={e=>setPatrol({...patrol,windowEnd:e.target.value})}/></label></div></div>:<div className="pat-programming-card"><div className="pat-section-heading"><RefreshCcw/><div><strong>No Programada</strong><span>Puede iniciarse según necesidad operacional.</span></div></div><label className="pat-small-input"><span>Ejecuciones requeridas</span><input type="number" min={1} value={patrol.repetitions} onChange={e=>setPatrol({...patrol,repetitions:Math.max(1,Number(e.target.value)||1)})}/></label></div>}{patrol.structureType==='CLOSED'&&<div className="pat-sequence"><span>Secuencia de Hitos</span><button type="button" className={patrol.sequenceType==='STRICT'?'active':''} onClick={()=>setPatrol({...patrol,sequenceType:'STRICT'})}>Estricta</button><button type="button" className={patrol.sequenceType==='FLEXIBLE'?'active':''} onClick={()=>setPatrol({...patrol,sequenceType:'FLEXIBLE'})}>Flexible</button></div>}<div className="bit-accreditation-flow"><article><b>1</b><strong>Patrulla</strong><span>Ruta y modalidad</span></article><ChevronRight/><article><b>2</b><strong>Hitos</strong><span>Puntos del recorrido</span></article><ChevronRight/><article><b>3</b><strong>Reglas</strong><span>Qué validar</span></article><ChevronRight/><article><b>4</b><strong>Evidencias</strong><span>Qué registrar</span></article></div><div className="pat-save-row"><button type="button" className="primary" onClick={onSave}><Save size={14}/>Guardar patrulla</button></div></div>;
}

function HitsTab({patrol,selectedCheckpointId,ats,planUrl,isDraft,onChoose,onPlacement,onField}:{patrol:Patrol;selectedCheckpointId:string;ats:AtsMeta|null;planUrl:string;isDraft:boolean;onChoose:(cp:Checkpoint)=>void;onPlacement:(mode:'NEW_ATS'|'LINK_SELECTED'|null)=>void;onField:()=>void}){
  const [mapOpen,setMapOpen]=useState(false);
  if(patrol.structureType==='OPEN')return <div className="bit-section"><div className="pat-open-card"><Route/><strong>Patrulla Abierta</strong><span>No tiene Hitos predefinidos. El Agente crea y cierra Hitos durante cada ejecución concreta.</span></div></div>;
  return <div className="bit-section">{mapOpen&&<PatrolPlanPicker planUrl={planUrl} checkpoints={patrol.checkpoints} selectedId={selectedCheckpointId} error="" readOnly onCancel={()=>setMapOpen(false)} onAddPlan={isDraft&&ats?()=>{setMapOpen(false);onPlacement('NEW_ATS')}:undefined} onAddField={isDraft?()=>{setMapOpen(false);onField()}:undefined}/>}<div className="bit-section-title"><div><b>Hitos de la Patrulla ({patrol.checkpoints.length}/25)</b><span>Defina el orden de los Hitos que componen este recorrido.</span></div><div className="pat-hit-actions"><button type="button" onClick={()=>setMapOpen(true)} disabled={!planUrl}><MapIcon size={14}/>Ampliar mapa</button><button type="button" onClick={()=>onPlacement('NEW_ATS')} disabled={!ats||!isDraft}><MapIcon size={14}/>Agregar hito en plano</button><button type="button" className="primary" onClick={onField} disabled={!isDraft}><Smartphone size={14}/>Agregar hito en campo</button></div></div><div className="pat-map-grid"><div className="pat-hit-list">{patrol.checkpoints.map(cp=><button type="button" key={cp.id} className={cp.id===selectedCheckpointId?'selected':''} onClick={()=>onChoose(cp)}><MapPin size={15}/><div><b>{cp.code}</b><span>{cp.name}</span></div><em className={cp.originMode.toLowerCase()}>{cp.originMode==='ATS'?'Plano ATS':cp.originMode==='FIELD'?'Campo':'Mixto'}</em></button>)}</div><div className="pat-map"><PatrolPlan planUrl={planUrl} checkpoints={patrol.checkpoints} selectedId={selectedCheckpointId} onChoose={id=>{const cp=patrol.checkpoints.find(c=>c.id===id);if(cp)onChoose(cp)}}/></div></div><div className="bit-info-box"><Info size={15}/><span>Modo mixto: cada Hito conserva si nació en Plano ATS, Campo o fue enriquecido por ambos métodos.</span></div></div>;
}


function CheckpointEditor({cp,update,toggleRule,onSave,onDelete,onCaptureGps,onLinkPlan,onPhoto,onRemovePhoto}:{cp:Checkpoint;update:<K extends keyof Checkpoint>(k:K,v:Checkpoint[K])=>void;toggleRule:(k:RuleType,v:boolean)=>void;onSave:()=>void;onDelete:()=>void;onCaptureGps:()=>void;onLinkPlan:()=>void;onPhoto:()=>void;onRemovePhoto:(id:string)=>void}){
  return <div className="bit-section pat-checkpoint-config"><div className="bit-section-title"><div><b>Reglas del Hito</b><span>{cp.code} · {cp.name} · Origen {cp.originMode==='ATS'?'Plano ATS':cp.originMode==='FIELD'?'Campo':'Mixto'}</span></div><div className="pat-head-actions"><button type="button" onClick={onSave}><Save size={14}/>Guardar Hito</button><button type="button" className="danger-ghost" onClick={onDelete}><Trash2 size={14}/>Eliminar</button></div></div><div className="pat-checkpoint-grid"><section><label><span>Nombre del Hito</span><input value={cp.name} onChange={e=>update('name',e.target.value)}/></label><label><span>Descripción</span><textarea value={cp.description} onChange={e=>update('description',e.target.value)}/></label><label><span>Tipo de control</span><select value={cp.controlType} onChange={e=>update('controlType',e.target.value as RuleType)}>{Object.entries(RULE_LABEL).map(([v,l])=><option key={v} value={v}>{l}</option>)}</select></label><label className="pat-check"><input type="checkbox" checked={cp.requiresEvidence} onChange={e=>update('requiresEvidence',e.target.checked)}/><span>Requiere evidencia</span></label><div className="pat-location-actions"><button type="button" onClick={onLinkPlan}><MapIcon size={14}/>{cp.atsX!=null?'Reubicar en plano':'Vincular en plano ATS'}</button><button type="button" onClick={onCaptureGps}><Navigation size={14}/>{cp.latitude!=null?'Actualizar GPS':'Capturar GPS en campo'}</button></div><div className="pat-coordinates"><span>ATS: {cp.atsX!=null?`${(cp.atsX*100).toFixed(1)}%, ${((cp.atsY??0)*100).toFixed(1)}%`:'—'}</span><span>GPS: {cp.latitude!=null?`${cp.latitude.toFixed(6)}, ${cp.longitude?.toFixed(6)}`:'—'}{cp.gpsAccuracyM!=null?` · ±${Math.round(cp.gpsAccuracyM)} m`:''}</span></div>
<div className="pat-gps-inputs"><label><span>Latitud</span><input type="number" step="0.000001" min={-90} max={90} placeholder="-2.170998" value={cp.latitude??''} onChange={e=>{update('latitude',e.target.value===''?null:Number(e.target.value));update('gpsAccuracyM',null)}}/></label>
<label><span>Longitud</span><input type="number" step="0.000001" min={-180} max={180} placeholder="-79.922359" value={cp.longitude??''} onChange={e=>{update('longitude',e.target.value===''?null:Number(e.target.value));update('gpsAccuracyM',null)}}/></label>
<RadiusField className="full" value={cp.radiusM} onChange={v=>update('radiusM',v)}/><small>Escríbalas o péguelas (p. ej. desde Google Maps) y pulse «Guardar Hito». Si la foto del agente llega a más del radio, Operación lo muestra como aviso; nunca bloquea el registro.</small></div></section><section><strong>Reglas del Hito</strong><div className="pat-rule-list">{(Object.keys(RULE_LABEL) as RuleType[]).map(kind=>{const r=cp.rules.find(x=>x.ruleType===kind);return <label key={kind} className={`pat-rule-option ${r?.required?'selected':''}`}><input type="checkbox" checked={!!r?.required} onChange={e=>toggleRule(kind,e.target.checked)}/><span>{RULE_LABEL[kind]}</span></label>})}</div><div className="pat-standard"><div className="pat-standard-title"><strong>Fotos estándar</strong><span>{cp.requiresEvidence?'Al menos 1 y hasta 5. VISINT compara la foto del agente con cada una.':'Hasta 5.'}</span></div><StandardGallery images={cp.standardImages} load={id=>api.patrolStandardImage(cp.id,id) as Promise<Blob>} onAdd={onPhoto} onRemove={onRemovePhoto}/><MatchThresholdField value={cp.matchThreshold} onChange={v=>update('matchThreshold',v)} disabled={!cp.requiresEvidence} disabledReason="Marca «Requiere evidencia» para que VISINT compare la foto del agente."/><label><span>Notas del estándar</span><textarea value={cp.standardImageNotes??''} onChange={e=>update('standardImageNotes',e.target.value)} placeholder="Ej. equipo completo visible, panel frontal legible…"/></label></div></section></div></div>;
}

function EvidenceTab({evidence,onOpen}:{evidence:Checkpoint[];onOpen:(cp:Checkpoint)=>void}){
  const withStandard=evidence.filter(cp=>cp.hasStandardImage).length;

  return <div className="bit-section"><div className="bit-section-title"><div><b>Evidencias</b><span>Resumen derivado de las reglas de los Hitos; no se configura nuevamente aquí.</span></div></div><div className="bit-evidence-summary"><article><Camera/><strong>{evidence.length}</strong><span>Hitos con evidencia requerida</span></article><article><FileImage/><strong>{withStandard}</strong><span>con foto estándar</span></article><article><ShieldCheck/><strong>{evidence.length-withStandard}</strong><span>pendientes de estándar</span></article></div><div className="pat-evidence-list">{evidence.map(cp=><button type="button" key={cp.id} onClick={()=>onOpen(cp)}><span><Camera size={16}/></span><div><strong>{cp.code} · {cp.name}</strong><small>{cp.hasStandardImage?`${cp.standardImages.length} foto(s) estándar`:'Sin foto estándar'}</small></div><em className={cp.hasStandardImage?'ready':'pending'}>{cp.hasStandardImage?'Preparado':'Pendiente'}</em></button>)}{!evidence.length&&<p>No existen Hitos con evidencia requerida.</p>}</div></div>;
}

function TraceabilityTab({protocol,patrol,onHistory}:{protocol:Protocol;patrol:Patrol|null;onHistory:()=>void}){
  const items=[`Protocolo ${protocol.code} · v${protocol.versionNo}`,`${protocol.patrols.length} Patrullas en el Protocolo`,patrol?`${patrol.code} · v${patrol.versionNo}`:'Sin Patrulla seleccionada',patrol?`${patrol.checkpoints.length} Hitos`:'—',protocol.updatedBy?`Último usuario: ${protocol.updatedBy}`:'Usuario no disponible'];
  return <div className="bit-section"><div className="bit-section-title"><div><b>Trazabilidad</b><span>Resumen de versión, autoría y estructura del Protocolo de Patrullas.</span></div></div><div className="bit-trace-grid">{items.map(item=><div key={item}><Check size={14}/><span>{item}</span></div>)}</div><div className="pat-version-card"><History/><div><strong>Versionado inmutable</strong><p>Publicar congela el contenido del Protocolo con todas sus Patrullas, Hitos, Reglas, ubicaciones y Fotos estándar. Para editar contenido publicado, cree una nueva versión.</p><button type="button" onClick={onHistory}><History size={14}/>Ver historial de versiones</button></div></div></div>;
}

function DuplicatePatrolDialog({patrol,busy,onCancel,onConfirm}:{patrol:Patrol;busy:boolean;onCancel:()=>void;onConfirm:(windowStart:string,windowEnd:string)=>Promise<void>}){
  const [windowStart,setWindowStart]=useState(patrol.windowStart??'');
  const [windowEnd,setWindowEnd]=useState(patrol.windowEnd??'');
  const problem=duplicateWindowProblem(patrol,windowStart,windowEnd);
  return <div className="pat-modal-backdrop" onMouseDown={e=>{if(e.target===e.currentTarget&&!busy)onCancel()}}><section className="bit-export-modal pat-duplicate-modal" role="dialog" aria-modal="true" aria-labelledby="patrol-duplicate-title"><header><div><h3 id="patrol-duplicate-title">Duplicar patrulla</h3><span>{patrol.code} · {patrol.name}</span></div><button type="button" aria-label="Cerrar" disabled={busy} onClick={onCancel}><X size={18}/></button></header><div className="bit-export-body"><p>Se copiarán la definición, Hitos, reglas y fotos estándar. Ingrese únicamente el horario de la nueva Patrulla.</p><div className="pat-duplicate-times"><label><span>Desde</span><input type="time" value={windowStart} disabled={busy} onChange={e=>setWindowStart(e.target.value)}/></label><label><span>Hasta</span><input type="time" value={windowEnd} disabled={busy} onChange={e=>setWindowEnd(e.target.value)}/></label></div><small>Horario original: {patrol.windowStart}–{patrol.windowEnd}. La ventana nueva puede cruzar medianoche y debe durar máximo una hora.</small>{problem&&<p className="bit-import-error" role="alert">{problem}</p>}</div><footer><button type="button" disabled={busy} onClick={onCancel}>Cancelar</button><button type="button" className="primary" disabled={busy||!!problem} onClick={()=>void onConfirm(windowStart,windowEnd)}><Copy size={14}/>{busy?'Duplicando…':'Duplicar patrulla'}</button></footer></section></div>;
}

function EmptyTab({title,help}:{title:string;help:string}){return <div className="bit-detail-empty"><Route size={28}/><strong>{title}</strong><span>{help}</span></div>}
