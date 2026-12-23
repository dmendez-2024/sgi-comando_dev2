import {useEffect, useMemo, useState, type ChangeEvent, type ReactNode} from 'react';
import {
  AlertTriangle, CalendarClock, CheckCircle2, CircleAlert, ClipboardCheck, Clock3,
  FileText, ImagePlus, Info, MapPin, OctagonAlert, Save, Send, ShieldAlert,
  Search, Trash2, UserCheck, Users, X
} from 'lucide-react';
import {Checkbox, RadioGroup, TextInput, Textarea} from '../ui/Field';
import {HiddenFileInput} from '../ui/HiddenFileInput';
import {formatGuayaquilDateTime, formatNumericDate} from '../lib/format';
import {api,ApiError} from '../api';
import SearchableSelect from '../ui/SearchableSelect';
import PathArrow from '../ui/PathArrow';
import {appendReglamentoDescription,sanctionReglamentoOption,type DhoReglamento} from '../lib/sanctionReglamento';

import {errorMessage as describeError} from '../lib/errors';
export type IncidentCategory='SERVICE'|'SECURITY'|'ADMINISTRATIVE';
export type IncidentSeverity='INFORMATIVE'|'MINOR'|'MODERATE'|'MAJOR'|'CRITICAL';
export type IncidentLifecycle='DRAFT'|'FINALIZED';
export type AttachmentMeta={id:string;name:string;size:number;type:string;stored?:boolean;file?:File};
export type LocationOption={clientId:string;client:string;pointId:string;point:string;postId:string;postCode:string;post:string;companyId:string|null;company:string;companyCode:string;city:string};
type IncidentCatalogType={id:string;name:string};
type IncidentCatalogSubcategory={id:string;name:string;incidentTypes:IncidentCatalogType[]};
type IncidentCatalogCategory={id:string;systemKey:string;name:string;subcategories:IncidentCatalogSubcategory[]};
type IncidentCatalogSeverity={id:string;systemKey:string;name:string};
type IncidentCatalog={categories:IncidentCatalogCategory[];severities:IncidentCatalogSeverity[]};

export type IncidentRecord={
  id:string;
  operationalReportId:string;
  code:string;
  title:string;
  categoryCatalogId:string;
  category:IncidentCategory|'';
  categoryName:string;
  subcategoryCatalogId:string;
  subcategory:string;
  incidentTypeCatalogId:string;
  incidentType:string;
  severityCatalogId:string;
  severity:IncidentSeverity|'';
  severityName:string;
  client:string;
  clientId?:string;
  point:string;
  pointId?:string;
  post:string;
  postId?:string;
  company:string;
  companyId?:string;
  companyCode:string;
  city:string;
  collaboratorIds:string[];
  collaboratorNames:string[];
  description:string;
  descriptionImages:AttachmentMeta[];
  resolution:string;
  resolutionImages:AttachmentMeta[];
  sanction:boolean;
  sanctionDescription:string;
  /** Evidencia de la sanción (hasta 3), la que se envía a DHO. Sin la lista (incidentes anteriores) se usan las de la descripción. */
  sanctionImages?:AttachmentMeta[];
  /** Criticidad de la sanción (flujo v2): Leve/Media van a RRHH; Grave se revisa antes en Novedades. */
  sanctionSeverity?:''|'LOW'|'MEDIUM'|'HIGH';
  /** Reglamento infringido elegido del catálogo de RRHH (SIC:DHO) al registrar la sanción. */
  sanctionReglamentoId?:string;
  /** Sanciones ya registradas para este incidente (una por colaborador) con su estado. */
  sanctionRegistry?:{id:string;employeeId:string;severity:'LOW'|'MEDIUM'|'HIGH';status:string}[];
  /** Sugerencia para la sanción (p. ej. desde un incumplimiento): se aplica solo al elegir "Sí" y si esos campos están vacíos. */
  sanctionSuggestion?:{severity:'LOW'|'MEDIUM'|'HIGH';description:string};
  /** Excepción de VISINT (Consola) desde la que se generó el incidente para sancionar. */
  visintReviewId?:string;
  /** Incumplimiento (Consola) desde el que se notificó el incidente: sirve para mostrarlo como gestionado en el listado. */
  nonComplianceId?:string;
  /** Sanción automática del sistema ya generada por el incumplimiento: la sección se ve en «Sí» solo como referencia y no se crea otra. */
  automaticSanction?:{status:string};
  /** Etiqueta actual del relevo, acorde con el título. No cambia el tipo del catálogo. */
  reliefLabel?:string;
  sanctionRequestId?:string;
  sanctionDeliveryStatus?:'NOT_REQUIRED'|'PENDING'|'SENT'|'FAILED';
  sanctionEventId?:string;
  sanctionDeliveryAttempts?:number;
  sanctionSentAt?:string;
  absenceMode:''|'PROGRAMMED'|'EFFECTIVE';
  targetShiftId:string;
  targetShiftLabel:string;
  replacementEmployeeId:string;
  replacementEmployeeName:string;
  coverageAssignmentId?:string;
  coverageAppliedAt?:string;
  status:IncidentLifecycle;
  createdAt:string;
  updatedAt:string;
};

type Props={
  initial?:IncidentRecord|null;
  nextCode:string;
  locations:LocationOption[];
  locationsLoading:boolean;
  locationsError:string;
  onRetryLocations:()=>void;
  onCancel:()=>void;
  onSave:(record:IncidentRecord,keepEditing?:boolean)=>Promise<IncidentRecord>;
};

type UpcomingShift={assignmentId:string;shiftId:string;startsAt:string;endsAt:string;shiftName?:string|null;postCode:string;postName:string};
type ReplacementCandidate={employeeId:string;fullName:string;roleCode:string;mobilePhone?:string|null;group:number;lastPoint:string;lastPost:string;upcoming?:UpcomingShift[]};
type CoverageShift={id:string;startsAt:string;endsAt:string;shiftName?:string|null;candidates:ReplacementCandidate[]};
type CoverageOptions={currentShift:CoverageShift|null;nextShifts:CoverageShift[];currentShiftAllowed:boolean;futureShiftAllowed:boolean};

type CollaboratorRow={employeeId:string;fullName:string;roleCode:string;postName:string;lastAt:string;shiftId?:string;source:'EXECUTION'|'PUBLISHED_SHIFT'|'CURRENT_SHIFT'|'UPCOMING_SHIFT'|'CURRENT_EFFECTIVE_SHIFT'};
type EffectiveAbsenceCollaborator={assignmentId:string;shiftId:string;employeeId:string;fullName:string;roleCode:string;postId:string;postCode:string;postName:string;shiftName?:string|null;startsAt:string;endsAt:string};

const CATEGORY_META:Record<IncidentCategory,{icon:ReactNode;description:string}>={
  SERVICE:{icon:<ClipboardCheck size={24}/>,description:'Cumplimiento del servicio y desempeño operativo.'},
  SECURITY:{icon:<ShieldAlert size={24}/>,description:'Eventos que afectan personas, bienes o instalaciones.'},
  ADMINISTRATIVE:{icon:<FileText size={24}/>,description:'Asuntos administrativos, logísticos o tecnológicos.'}
};

const SEVERITY_META:Record<IncidentSeverity,{tone:string;icon:ReactNode}>={
  INFORMATIVE:{tone:'informative',icon:<Info size={26}/>},
  MINOR:{tone:'minor',icon:<CheckCircle2 size={26}/>},
  MODERATE:{tone:'moderate',icon:<AlertTriangle size={26}/>},
  MAJOR:{tone:'major',icon:<CircleAlert size={26}/>},
  CRITICAL:{tone:'critical',icon:<OctagonAlert size={26}/>},
};
const categoryMeta=(key:string)=>CATEGORY_META[key as IncidentCategory]??{icon:<ClipboardCheck size={24}/>,description:'Clasificación operativa del incidente.'};
const severityMeta=(key:string)=>SEVERITY_META[key as IncidentSeverity]??{tone:'informative',icon:<Info size={26}/>};

const emptyRecord=(nextCode:string):IncidentRecord=>({
  id:'',operationalReportId:'',code:nextCode,title:'',categoryCatalogId:'',category:'',categoryName:'',subcategoryCatalogId:'',subcategory:'',incidentTypeCatalogId:'',incidentType:'',severityCatalogId:'',severity:'',severityName:'',client:'',clientId:'',point:'',pointId:'',post:'',postId:'',company:'',companyId:'',companyCode:'',city:'',
  collaboratorIds:[],collaboratorNames:[],description:'',descriptionImages:[],resolution:'',resolutionImages:[],sanction:true,
  sanctionDescription:'',sanctionSeverity:'',sanctionReglamentoId:'',absenceMode:'',targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:'',
  status:'DRAFT',createdAt:'',updatedAt:''
});

/**
 * Inasistencia efectiva: sanción en «Sí» y criticidad Grave por defecto (el monitorista puede cambiarlas). No aplica si el caso
 * ya tiene sanción (automática del sistema o la de este incidente ya registrada).
 */
const withEffectiveAbsenceSanction=(record:IncidentRecord):IncidentRecord=>record.automaticSanction||record.sanctionEventId?record
  :{...record,sanction:true,sanctionSeverity:'HIGH'};
const absenceModeFromIncidentType=(incidentType:string)=>incidentType==='Inasistencia programada'?'PROGRAMMED':incidentType==='Inasistencia efectiva'?'EFFECTIVE':'';
const COVERAGE_COLLABORATOR_ERROR='Seleccione un solo colaborador para Cobertura / Reasignación.';
const uniq=<T,>(values:T[])=>Array.from(new Set(values));
const fmtDate=(value:string)=>formatNumericDate(new Date(value));
const collaboratorActivityLabel=(source:CollaboratorRow['source'])=>source==='EXECUTION'?'Actividad confirmada':source==='CURRENT_EFFECTIVE_SHIFT'?'Asignación efectiva en curso':source==='UPCOMING_SHIFT'?'Turno próximo (futuro)':'Turno publicado';

const PLAN_CHANGED_MESSAGE='El plan de asignaciones cambió y el turno elegido ya no está disponible. Se actualizó la lista: elija el turno y el agente de nuevo.';
const PLAN_CHANGED_PATTERN=/ya no forma parte del plan publicado|no pertenece al plan|plan publicado que admita cobertura/i;
const saveErrorMessage=(error:unknown)=>describeError(error,{action:'guardar la novedad',network:'No se pudo contactar al servidor de SGI: Comando.'});

const fmtShift=(shift:CoverageShift,prefix:string)=>{
  const date=(value:string)=>formatGuayaquilDateTime(new Date(value));
  return `${prefix}${shift.shiftName?` · ${shift.shiftName}`:''} · ${date(shift.startsAt)}–${date(shift.endsAt)}`;
};

function reconcileCatalog(record:IncidentRecord,catalog:IncidentCatalog):IncidentRecord{
  const category=catalog.categories.find(item=>item.id===record.categoryCatalogId)||catalog.categories.find(item=>item.systemKey===record.category);
  const subcategory=category?.subcategories.find(item=>item.id===record.subcategoryCatalogId)||category?.subcategories.find(item=>item.name===record.subcategory);
  const incidentType=subcategory?.incidentTypes.find(item=>item.id===record.incidentTypeCatalogId)||subcategory?.incidentTypes.find(item=>item.name===record.incidentType);
  const severity=catalog.severities.find(item=>item.id===record.severityCatalogId)||catalog.severities.find(item=>item.systemKey===record.severity);
  return {...record,
    categoryCatalogId:category?.id??'',category:category?(category.systemKey as IncidentCategory):record.category,categoryName:category?.name??record.categoryName,
    subcategoryCatalogId:subcategory?.id??'',subcategory:subcategory?.name??record.subcategory,
    incidentTypeCatalogId:incidentType?.id??'',incidentType:incidentType?.name??record.incidentType,
    severityCatalogId:severity?.id??'',severity:severity?(severity.systemKey as IncidentSeverity):record.severity,severityName:severity?.name??record.severityName,
  };
}

export default function IncidentNotificationPanel({initial,nextCode,locations,locationsLoading,locationsError,onRetryLocations,onCancel,onSave}:Props){
  const [form,setForm]=useState<IncidentRecord>(()=>{
    const start:IncidentRecord=initial?{...emptyRecord(nextCode),...(initial.id?{}:{sanctionImages:[]}),...structuredClone(initial)}:{...emptyRecord(nextCode),sanctionImages:[]};
    // Incidente nuevo que llega precargado como Inasistencia efectiva.
    return !start.id&&absenceModeFromIncidentType(start.incidentType)==='EFFECTIVE'?withEffectiveAbsenceSanction(start):start;
  });
  const [error,setError]=useState('');
  const [fileError,setFileError]=useState('');
  const [saving,setSaving]=useState(false);
  const [collaborators,setCollaborators]=useState<CollaboratorRow[]>([]);
  const [collaboratorsLoading,setCollaboratorsLoading]=useState(false);
  const [collaboratorsError,setCollaboratorsError]=useState('');
  const [collaboratorsRefresh,setCollaboratorsRefresh]=useState(0);
  const [coverage,setCoverage]=useState<CoverageOptions|null>(null);
  const [coverageLoading,setCoverageLoading]=useState(false);
  const [coverageError,setCoverageError]=useState('');
  const [coverageRefresh,setCoverageRefresh]=useState(0);
  const [candidateQuery,setCandidateQuery]=useState('');
  const [catalog,setCatalog]=useState<IncidentCatalog|null>(null);
  const [catalogLoading,setCatalogLoading]=useState(true);
  const [catalogError,setCatalogError]=useState('');
  const [catalogRefresh,setCatalogRefresh]=useState(0);
  const [reglamentos,setReglamentos]=useState<DhoReglamento[]>([]);
  const [reglamentosLoading,setReglamentosLoading]=useState(false);

  useEffect(()=>{
    let current=true;
    setCatalogLoading(true);setCatalogError('');
    void api.incidentCatalog().then(value=>{
      if(!current)return;
      const next=value as IncidentCatalog;
      if(!next.categories?.length||!next.severities?.length)throw new Error('El catálogo de incidentes no tiene registros activos.');
      setCatalog(next);
    }).catch(error=>{if(current){setCatalog(null);setCatalogError(describeError(error,{fallback:'No se pudo cargar el catálogo de incidentes.'}))}})
      .finally(()=>{if(current)setCatalogLoading(false)});
    return ()=>{current=false};
  },[catalogRefresh]);

  useEffect(()=>{if(catalog)setForm(previous=>reconcileCatalog(previous,catalog))},[catalog]);

  useEffect(()=>{
    if(!form.sanction){setReglamentos([]);setReglamentosLoading(false);return;}
    let current=true;
    setReglamentosLoading(true);
    void api.incidentDhoCatalog().then(value=>{
      if(current)setReglamentos(value as DhoReglamento[]);
    }).catch(()=>{if(current)setReglamentos([])})
      .finally(()=>{if(current)setReglamentosLoading(false)});
    return ()=>{current=false};
  },[form.sanction]);

  useEffect(()=>{
    const mode=absenceModeFromIncidentType(form.incidentType);
    const effectiveAbsence=mode==='EFFECTIVE';
    if(!form.pointId||effectiveAbsence&&!form.postId){setCollaborators([]);setCollaboratorsError('');setCollaboratorsLoading(false);return;}
    let current=true;
    setCollaborators([]);
    setCollaboratorsLoading(true);
    setCollaboratorsError('');
    const request=effectiveAbsence
      ?api.operationEffectiveAbsenceOptions(form.pointId,form.postId!).then(rows=>(rows as EffectiveAbsenceCollaborator[]).map(person=>({...person,lastAt:person.startsAt,source:'CURRENT_EFFECTIVE_SHIFT' as const})))
      :mode==='PROGRAMMED'?api.operationProgrammedAbsenceOptions(form.pointId) as Promise<CollaboratorRow[]>
      :api.operationCollaborators(form.pointId) as Promise<CollaboratorRow[]>;
    void request.then(rows=>{if(current)setCollaborators(rows as CollaboratorRow[])})
      .catch(()=>{if(current)setCollaboratorsError(effectiveAbsence?'No se pudo cargar la asignación vigente del Puesto.':mode==='PROGRAMMED'?'No se pudieron cargar los colaboradores con turnos futuros publicados.':'No se pudo cargar el personal de este Punto.')})
      .finally(()=>{if(current)setCollaboratorsLoading(false)});
    return ()=>{current=false};
  },[form.pointId,form.postId,form.incidentType,collaboratorsRefresh]);

  /**
   * Inasistencia efectiva: el turno a cubrir es el de la persona ausente. Un Puesto puede tener varios turnos
   * simultáneos (uno por guardia) y "el primero que empezó" puede ser otro, vacío, que el servidor rechaza al finalizar.
   */
  const absentShiftId=absenceModeFromIncidentType(form.incidentType)==='EFFECTIVE'&&form.collaboratorIds.length===1
    ?collaborators.find(person=>person.employeeId===form.collaboratorIds[0])?.shiftId:undefined;
  /** Inasistencia programada: los "próximos dos turnos" son los de la persona ausente, no otros simultáneos del Puesto. */
  const absentEmployeeId=absenceModeFromIncidentType(form.incidentType)==='PROGRAMMED'&&form.collaboratorIds.length===1
    ?form.collaboratorIds[0]:undefined;
  useEffect(()=>{
    if(!form.pointId||!form.postId||form.coverageAssignmentId){setCoverage(null);setCoverageError('');setCoverageLoading(false);return;}
    let current=true;
    setCoverage(null);setCoverageLoading(true);setCoverageError('');
    void api.operationCoverageOptions(form.pointId,form.postId,absentShiftId,absentEmployeeId).then(value=>{if(current)setCoverage(value as CoverageOptions)})
      .catch(()=>{if(current)setCoverageError('No se pudieron consultar los turnos y agentes de este Puesto.')})
      .finally(()=>{if(current)setCoverageLoading(false)});
    return ()=>{current=false};
  },[form.pointId,form.postId,form.coverageAssignmentId,absentShiftId,absentEmployeeId,coverageRefresh]);

  const clients=useMemo(()=>Array.from(new Map(locations.map(x=>[x.clientId,{id:x.clientId,name:x.client}])).values()),[locations]);
  const points=useMemo(()=>Array.from(new Map(locations.filter(x=>x.clientId===form.clientId).map(x=>[x.pointId,{id:x.pointId,name:x.point}])).values()),[locations,form.clientId]);
  const posts=useMemo(()=>locations.filter(x=>x.pointId===form.pointId).map(x=>({id:x.postId,name:`${x.postCode} - ${x.post}`})),[locations,form.pointId]);
  const categories=catalog?.categories??[];
  const selectedCategory=categories.find(item=>item.id===form.categoryCatalogId);
  const subcategories=selectedCategory?.subcategories??[];
  const selectedSubcategory=subcategories.find(item=>item.id===form.subcategoryCatalogId);
  const incidentTypes=selectedSubcategory?.incidentTypes??[];
  const severities=catalog?.severities??[];
  const absenceMode=absenceModeFromIncidentType(form.incidentType);
  const coverageApplied=!!form.coverageAssignmentId;
  const collaboratorLocked=coverageApplied&&form.collaboratorIds.length===1;

  const selectedLocation=useMemo(()=>locations.find(x=>x.clientId===form.clientId&&x.pointId===form.pointId&&(form.postId?x.postId===form.postId:true)),[locations,form.clientId,form.pointId,form.postId]);
  const targetShift=absenceMode==='EFFECTIVE'?coverage?.currentShift:coverage?.nextShifts.find(x=>x.id===form.targetShiftId);
  const replacementCandidates=(targetShift?.candidates??[]).filter(person=>!form.collaboratorIds.includes(person.employeeId));
  /** Buscador del listado: nombre, rol, contacto, Puesto/Punto de origen y turnos futuros asignados. */
  const visibleCandidates=useMemo(()=>{
    const q=candidateQuery.trim().toLowerCase();
    if(!q)return replacementCandidates;
    return replacementCandidates.filter(person=>[person.fullName,person.roleCode,person.mobilePhone,person.lastPost,person.lastPoint,
      ...(person.upcoming??[]).flatMap(u=>[u.postCode,u.postName,u.shiftName])].filter(Boolean).join(' ').toLowerCase().includes(q));
  },[replacementCandidates,candidateQuery]);
  const selectedAdvance=replacementCandidates.find(person=>person.employeeId===form.replacementEmployeeId&&!!person.upcoming?.length);

  function patch<K extends keyof IncidentRecord>(key:K,value:IncidentRecord[K]){setForm(prev=>({...prev,[key]:value}));}
  function chooseCategory(value:string){const selected=categories.find(item=>item.id===value);if(!selected)return;setForm(prev=>({...prev,categoryCatalogId:selected.id,category:selected.systemKey as IncidentCategory,categoryName:selected.name,subcategoryCatalogId:'',subcategory:'',incidentTypeCatalogId:'',incidentType:'',absenceMode:'',targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:''}));}
  function chooseClient(value:string){const loc=locations.find(x=>x.clientId===value);setForm(prev=>({...prev,clientId:value,client:loc?.client??'',pointId:'',point:'',postId:'',post:'',collaboratorIds:[],collaboratorNames:[],companyId:'',company:'',companyCode:'',city:'',replacementEmployeeId:'',replacementEmployeeName:'',targetShiftId:'',targetShiftLabel:''}));}
  function choosePoint(value:string){
    const loc=locations.find(x=>x.clientId===form.clientId&&x.pointId===value);
    setForm(prev=>({...prev,pointId:value,point:loc?.point??'',postId:'',post:'',collaboratorIds:[],collaboratorNames:[],companyId:loc?.companyId??'',company:loc?.company??'',companyCode:loc?.companyCode??'',city:loc?.city??'',targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:''}));
  }
  function choosePost(value:string){const loc=locations.find(x=>x.pointId===form.pointId&&x.postId===value);setForm(prev=>({...prev,postId:value,post:loc?.post??'',targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:'',...(absenceModeFromIncidentType(prev.incidentType)==='EFFECTIVE'?{collaboratorIds:[],collaboratorNames:[]}:{})}));}
  function toggleCollaborator(person:CollaboratorRow){
    setError(previous=>previous===COVERAGE_COLLABORATOR_ERROR?'':previous);
    setForm(prev=>{
      if(absenceModeFromIncidentType(prev.incidentType))return {...prev,
        collaboratorIds:[person.employeeId],collaboratorNames:[person.fullName],
        ...(prev.replacementEmployeeId===person.employeeId?{replacementEmployeeId:'',replacementEmployeeName:''}:{}),
        // En la programada los turnos a cubrir dependen de la persona ausente: otro ausente invalida el turno elegido.
        ...(absenceModeFromIncidentType(prev.incidentType)==='PROGRAMMED'&&prev.collaboratorIds[0]!==person.employeeId
          ?{targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:''}:{})};
      const selected=prev.collaboratorIds.includes(person.employeeId);
      return {...prev,collaboratorIds:selected?prev.collaboratorIds.filter(x=>x!==person.employeeId):[...prev.collaboratorIds,person.employeeId],collaboratorNames:selected?prev.collaboratorNames.filter(x=>x!==person.fullName):[...prev.collaboratorNames,person.fullName]};
    });
  }
  function chooseSubcategory(value:string){
    const selected=subcategories.find(item=>item.id===value);
    setForm(prev=>({...prev,subcategoryCatalogId:selected?.id??'',subcategory:selected?.name??'',incidentTypeCatalogId:'',incidentType:'',absenceMode:'',targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:''}));
  }
  function chooseIncidentType(value:string){
    setError(previous=>previous===COVERAGE_COLLABORATOR_ERROR?'':previous);
    const selected=incidentTypes.find(item=>item.id===value);const mode=absenceModeFromIncidentType(selected?.name??'');
    setForm(prev=>{
      const next:IncidentRecord={...prev,incidentTypeCatalogId:selected?.id??'',incidentType:selected?.name??'',absenceMode:mode,targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:'',...(mode==='EFFECTIVE'?{collaboratorIds:[],collaboratorNames:[]}:{})};
      return mode==='EFFECTIVE'?withEffectiveAbsenceSanction(next):next;
    });
  }
  function chooseSeverity(value:string){const selected=severities.find(item=>item.id===value);if(!selected)return;setForm(prev=>({...prev,severityCatalogId:selected.id,severity:selected.systemKey as IncidentSeverity,severityName:selected.name}));}
  function chooseShift(value:string){
    const shift=coverage?.nextShifts.find(x=>x.id===value);
    setForm(prev=>({...prev,targetShiftId:value,targetShiftLabel:shift?fmtShift(shift,'Turno a cubrir'):'',replacementEmployeeId:'',replacementEmployeeName:''}));
  }
  function chooseReplacement(person:ReplacementCandidate){setForm(prev=>prev.replacementEmployeeId===person.employeeId?{...prev,replacementEmployeeId:'',replacementEmployeeName:''}:{...prev,replacementEmployeeId:person.employeeId,replacementEmployeeName:person.fullName});}
  function addImages(key:ImageKey,event:ChangeEvent<HTMLInputElement>){
    const files=Array.from(event.target.files??[]); event.target.value=''; setFileError('');
    const invalid=files.find(file=>!['image/jpeg','image/png','image/webp'].includes(file.type)||file.size===0||file.size>5*1024*1024);
    if(invalid){setFileError('Solo imágenes JPEG, PNG o WebP de hasta 5 MiB por archivo.');return;}
    const max=IMAGE_MAX[key]; const current=form[key]??[]; const remaining=max-current.length;
    if(remaining<=0){setFileError(`El máximo es ${max} imágenes en esta sección.`);return;}
    if(files.length>remaining)setFileError(`Solo se agregaron ${remaining} imagen(es): el máximo es ${max} en esta sección.`);
    const metas=files.slice(0,remaining).map(file=>({id:crypto.randomUUID(),name:file.name,size:file.size,type:file.type,file,stored:false}));
    setForm(prev=>({...prev,[key]:[...(prev[key]??[]),...metas]}));
  }
  function removeImage(key:ImageKey,id:string){setForm(prev=>({...prev,[key]:(prev[key]??[]).filter(x=>x.id!==id)}));}
  function validateFinal(){
    if(catalogLoading)return 'Espere a que termine de cargar el catálogo de incidentes.';
    if(catalogError)return 'No se puede finalizar mientras el catálogo de incidentes no esté disponible.';
    if(!form.title.trim())return 'Ingrese un título.';
    if(!form.categoryCatalogId)return 'Seleccione una categoría.';
    if(!form.subcategoryCatalogId)return 'Seleccione una subcategoría.';
    if(!form.incidentTypeCatalogId)return 'Seleccione el tipo de incidente.';
    if(!form.severityCatalogId)return 'Seleccione una criticidad.';
    if(!form.client||!form.point)return 'Cliente y Punto son obligatorios.';
    if(absenceMode&&form.collaboratorIds.length!==1)return COVERAGE_COLLABORATOR_ERROR;
    if(absenceMode==='PROGRAMMED'&&!coverageApplied){
      if(collaboratorsLoading)return 'Espere a que se carguen los colaboradores con turnos futuros publicados.';
      if(collaboratorsError)return 'No se puede finalizar sin consultar los colaboradores con turnos futuros publicados.';
      if(!collaborators.some(person=>person.employeeId===form.collaboratorIds[0]))return 'Seleccione un colaborador con un turno futuro publicado en los próximos 14 días.';
    }
    if(!form.collaboratorIds.length)return 'Seleccione uno o más colaboradores involucrados.';
    if(!form.description.trim())return 'Ingrese la descripción del incidente.';
    if(!coverageApplied&&absenceMode==='EFFECTIVE'&&coverage?.currentShiftAllowed===false)return 'Su perfil solo puede cubrir turnos futuros.';
    if(!coverageApplied&&absenceMode==='PROGRAMMED'&&coverage?.futureShiftAllowed===false)return 'Su perfil no puede cubrir turnos futuros desde Consola.';
    if(!coverageApplied&&absenceMode==='PROGRAMMED'&&!targetShift)return 'Seleccione uno de los próximos dos turnos.';
    if(!coverageApplied&&absenceMode==='EFFECTIVE'&&!targetShift)return 'No hay un turno en curso para el Puesto seleccionado.';
    if(!coverageApplied&&absenceMode&&form.replacementEmployeeId&&!replacementCandidates.some(person=>person.employeeId===form.replacementEmployeeId))return 'Seleccione un agente que siga disponible para este turno.';
    if(!coverageApplied&&absenceMode==='PROGRAMMED'&&!form.replacementEmployeeId)return 'Seleccione un Agente disponible para la reasignación.';
    if(!form.resolution.trim())return 'Ingrese la resolución antes de finalizar.';
    if(form.sanction&&!form.sanctionEventId&&!form.sanctionSeverity)return 'Seleccione la criticidad de la sanción (Leve, Media o Grave).';
    if(form.sanction&&!form.sanctionEventId&&reglamentosLoading)return 'Espere a que termine de cargar el catálogo de reglamentos de RRHH.';
    if(form.sanction&&!form.sanctionEventId&&!form.sanctionReglamentoId&&reglamentos.length)return 'Seleccione el reglamento infringido (catálogo de RRHH).';
    if(form.sanction&&!form.sanctionDescription.trim())return 'Escriba la descripción o fundamento de la sanción.';
    return '';
  }
  async function submit(status:IncidentLifecycle){
    if(saving)return;
    setError('');
    if(absenceMode&&form.collaboratorIds.length>1){setError(COVERAGE_COLLABORATOR_ERROR);return;}
    if(status==='FINALIZED'){const validation=validateFinal();if(validation){setError(validation);return;}}
    // Antes de finalizar con cobertura se vuelve a consultar el plan: si el turno o el agente elegidos ya no están, se avisa y se refresca la lista.
    const targetId=absenceMode==='EFFECTIVE'?coverage?.currentShift?.id:form.targetShiftId;
    if(status==='FINALIZED'&&absenceMode&&!coverageApplied&&targetId&&form.pointId&&form.postId){
      setSaving(true);
      try{
        const fresh=await api.operationCoverageOptions(form.pointId,form.postId,absenceMode==='EFFECTIVE'?absentShiftId:undefined,absenceMode==='PROGRAMMED'?absentEmployeeId:undefined) as CoverageOptions;
        const shift=[...(fresh.currentShift?[fresh.currentShift]:[]),...fresh.nextShifts].find(x=>x.id===targetId);
        if(!shift||(form.replacementEmployeeId&&!shift.candidates.some(person=>person.employeeId===form.replacementEmployeeId))){
          setCoverage(fresh);
          setForm(prev=>({...prev,targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:''}));
          setError(PLAN_CHANGED_MESSAGE);
          return;
        }
      }catch{/* Sin conexión para validar: el servidor vuelve a validar al guardar. */}
      finally{setSaving(false)}
    }
    const now=new Date().toISOString();
    const location=selectedLocation;
    const sanctionRequestId=form.sanction?(form.sanctionRequestId||form.id||crypto.randomUUID()):undefined;
    if(sanctionRequestId!==form.sanctionRequestId)setForm(previous=>({...previous,sanctionRequestId}));
    setSaving(true);
    try{
      let working:IncidentRecord={...form,sanctionRequestId,code:form.code||nextCode,status,absenceMode,targetShiftId:coverageApplied?form.targetShiftId:targetShift?.id??form.targetShiftId,targetShiftLabel:coverageApplied?form.targetShiftLabel:targetShift?fmtShift(targetShift,'Turno a cubrir'):form.targetShiftLabel,companyId:location?.companyId??form.companyId,company:location?.company??form.company,companyCode:location?.companyCode??form.companyCode,city:location?.city??form.city,createdAt:form.createdAt||now,updatedAt:now};
      // Sin sanción no se envía evidencia de sanción (la lista queda vacía).
      if(!working.sanction&&working.sanctionImages?.length)working={...working,sanctionImages:[]};
      const pending=IMAGE_SECTIONS.some(([,key])=>(working[key]??[]).some(x=>x.file));
      if(pending){
        // Persist the draft first; a failed upload must never finalize or lose the selected files.
        const withoutNew=Object.fromEntries(IMAGE_SECTIONS.filter(([,key])=>working[key]).map(([,key])=>[key,(working[key]??[]).filter(x=>!x.file)]));
        const draft=await onSave({...working,status:coverageApplied?'FINALIZED':'DRAFT',...withoutNew},true);
        working={...working,...draft,descriptionImages:working.descriptionImages,resolutionImages:working.resolutionImages,sanctionImages:working.sanctionImages};
        setForm(working);
        for(const [section,key] of IMAGE_SECTIONS){
          for(const item of working[key]??[])if(item.file){
            const stored:AttachmentMeta=await api.uploadIncidentImage(working.id,section,item.id,item.file);
            working={...working,[key]:(working[key]??[]).map(x=>x.id===item.id?stored:x)};
            setForm(working);
          }
        }
      }
      const saved=await onSave({...working,status});
      setForm(saved);
    }catch(error){
      const detail=saveErrorMessage(error);
      if(PLAN_CHANGED_PATTERN.test(detail)){
        // El plan cambió mientras se llenaba el formulario: se refrescan los turnos y se pide elegir de nuevo.
        setCoverageRefresh(x=>x+1);
        setForm(prev=>({...prev,targetShiftId:'',targetShiftLabel:'',replacementEmployeeId:'',replacementEmployeeName:''}));
        setError(PLAN_CHANGED_MESSAGE);
      }else setError(`No se pudo ${status==='FINALIZED'?'finalizar':'guardar'} el incidente: ${detail}`);
    }
    finally{setSaving(false);}
  }

  return <aside className="csl-detail-card csl-incident-panel" aria-label="Notificación de Incidente">
    <div className="csl-incident-head">
      <div className="csl-incident-brand"><span className="csl-incident-brand-icon" aria-hidden="true"><AlertTriangle size={24}/></span><div><span>Incidentes</span><h3>Notificación de Incidente</h3><small>{initial?.id?`${initial.code} · Editar`:initial?.visintReviewId?'Sanción por excepción de VISINT':'Nuevo caso operativo'}</small></div></div>
      <button type="button" className="csl-icon-button" aria-label="Cerrar" onClick={onCancel}><X size={18}/></button>
    </div>

    <div className="csl-incident-scroll">
      <TextInput label="Título" required value={form.title} maxLength={140} onChange={e=>patch('title',e.target.value)} placeholder="Título del incidente"/>

      <section className="csl-incident-section"><SectionTitle step="1" title="Categoría"/>{catalogLoading&&<div className="csl-inline-empty"><ClipboardCheck size={17}/>Cargando catálogo de incidentes…</div>}{catalogError&&<div className="csl-incident-error"><AlertTriangle size={16}/>{catalogError}<button type="button" onClick={()=>setCatalogRefresh(value=>value+1)}>Reintentar</button></div>}<div className="csl-incident-categories">{categories.map(item=>{const meta=categoryMeta(item.systemKey);return <button type="button" key={item.id} className={form.categoryCatalogId===item.id?'selected':''} disabled={coverageApplied||catalogLoading||!!catalogError} onClick={()=>chooseCategory(item.id)}><span className="csl-category-symbol" aria-hidden="true">{meta.icon}</span><strong>{item.name}</strong><small>{meta.description}</small><i aria-hidden="true"/></button>})}</div></section>

      <section className="csl-incident-section"><SectionTitle step="2" title="Subcategoría"/><Field label=""><SearchableSelect ariaLabel="Subcategoría" value={form.subcategoryCatalogId} disabled={!form.categoryCatalogId||coverageApplied||catalogLoading||!!catalogError} onChange={chooseSubcategory} showSearch={false} options={[{value:'',label:form.categoryCatalogId?'Seleccione una subcategoría':'Seleccione primero una categoría'},...(subcategories.map(item=>({value:item.id,label:item.name})))]}/></Field></section>

      <section className="csl-incident-section"><SectionTitle step="3" title="Incidente"/><Field label=""><SearchableSelect ariaLabel="Incidente" value={form.incidentTypeCatalogId} disabled={!form.subcategoryCatalogId||coverageApplied||catalogLoading||!!catalogError} onChange={chooseIncidentType} showSearch={false} options={[{value:'',label:form.subcategoryCatalogId?'Seleccione el incidente':'Seleccione primero una subcategoría'},...(incidentTypes.map(item=>({value:item.id,label:item.name})))]}/></Field>{form.category==='SERVICE'&&form.subcategory==='Asistencia y Puntualidad'&&<p className="csl-incident-hint">Inasistencia programada e Inasistencia efectiva activan el flujo especial de cobertura/reasignación.</p>}</section>

      <section className="csl-incident-section"><SectionTitle step="4" title="Criticidad"/><div className="csl-severity-grid">{severities.map(item=>{const meta=severityMeta(item.systemKey);return <button key={item.id} type="button" className={`${meta.tone} ${form.severityCatalogId===item.id?'selected':''}`} aria-pressed={form.severityCatalogId===item.id} disabled={catalogLoading||!!catalogError} onClick={()=>chooseSeverity(item.id)}><span className="csl-severity-icon" aria-hidden="true">{meta.icon}</span><strong>{item.name}</strong><i className="csl-severity-dot" aria-hidden="true"/></button>})}</div></section>

      <section className="csl-incident-section"><SectionTitle step="5" title="Ubicación"/>{locationsError&&<div className="csl-incident-error"><AlertTriangle size={16}/>{locationsError}<button type="button" onClick={onRetryLocations}>Reintentar</button></div>}<div className="csl-incident-grid two"><Field label="Cliente *"><SearchableSelect ariaLabel="Cliente" value={form.clientId??''} disabled={coverageApplied||locationsLoading||!!locationsError} onChange={chooseClient} searchPlaceholder="Buscar cliente…" options={[{value:'',label:locationsLoading?'Cargando clientes…':locationsError?'Clientes no disponibles':clients.length?'Seleccione cliente':'No hay clientes en su alcance'},...clients.map(x=>({value:x.id,label:x.name}))]}/></Field><Field label="Punto *"><SearchableSelect ariaLabel="Punto" value={form.pointId??''} disabled={coverageApplied||!form.clientId||locationsLoading||!!locationsError} onChange={choosePoint} searchPlaceholder="Buscar punto…" options={[{value:'',label:form.clientId?'Seleccione punto':'Seleccione cliente primero'},...points.map(x=>({value:x.id,label:x.name}))]}/></Field></div><Field label={absenceMode?'Puesto *':'Puesto (opcional)'}><SearchableSelect ariaLabel="Puesto" value={form.postId??''} disabled={coverageApplied||!form.pointId||locationsLoading||!!locationsError} onChange={choosePost} searchPlaceholder="Buscar puesto…" options={[{value:'',label:'Todos / No aplica'},...posts.map(x=>({value:x.id,label:x.name}))]}/></Field></section>

      <section className="csl-incident-section"><SectionTitle step="6" title="Colaboradores involucrados"/>
        {/* Con la cobertura aplicada, el ausente es el que se reemplazó en Asignaciones: ya no se cambia desde el incidente. */}
        {collaboratorLocked?<>
          <div className="csl-current-shift"><Users size={16}/>{form.collaboratorNames[0]||'Colaborador registrado'}</div>
          <p className="csl-incident-hint">No se puede cambiar: la cobertura ya se aplicó en Asignaciones.</p>
        </>:<>
        <p className="csl-incident-hint">{absenceMode==='EFFECTIVE'?'Solo se muestran las personas efectivamente asignadas ahora al turno en curso del Puesto seleccionado.':absenceMode==='PROGRAMMED'?'Solo personas asignadas a turnos futuros publicados en este Punto durante los próximos 14 días. Cada persona aparece una sola vez, con su turno más próximo.':'Personas con actividad confirmada en los últimos 14 días o con turnos publicados en este Punto hasta los próximos 14 días. Cada persona aparece una sola vez.'}</p>
        <div className="csl-collaborator-list">
          {form.pointId&&(absenceMode?<RadioGroup label="Colaborador involucrado" hideLabel name="incident-coverage-collaborator" variant="card" required
            help="Seleccione un solo colaborador: la persona que será reemplazada."
            error={form.collaboratorIds.length>1?COVERAGE_COLLABORATOR_ERROR:null}
            value={form.collaboratorIds.length===1?form.collaboratorIds[0]:null}
            onChange={value=>{const person=collaborators.find(item=>item.employeeId===value);if(person)toggleCollaborator(person)}}
            options={collaborators.map(person=>({value:person.employeeId,label:person.fullName,
              description:<>{person.roleCode||'Personal'} · {collaboratorActivityLabel(person.source)}: {absenceMode==='PROGRAMMED'?formatGuayaquilDateTime(new Date(person.lastAt)):fmtDate(person.lastAt)} · {person.postName}</>}))}/>
            :collaborators.map(person=><Checkbox key={person.employeeId} className={form.collaboratorIds.includes(person.employeeId)?'selected':''} label={person.fullName} checked={form.collaboratorIds.includes(person.employeeId)} onChange={()=>toggleCollaborator(person)} description={<>{person.roleCode||'Personal'} · {collaboratorActivityLabel(person.source)}: {fmtDate(person.lastAt)} · {person.postName}</>}/>))}
          {form.pointId&&collaboratorsLoading&&<div className="csl-inline-empty"><Users size={17}/>{absenceMode==='EFFECTIVE'?'Cargando la asignación vigente del Puesto…':'Cargando colaboradores del Punto…'}</div>}
          {form.pointId&&collaboratorsError&&<div className="csl-inline-empty"><AlertTriangle size={17}/>{collaboratorsError}<button type="button" onClick={()=>setCollaboratorsRefresh(value=>value+1)}>Reintentar</button></div>}
          {form.pointId&&!collaboratorsLoading&&!collaboratorsError&&!collaborators.length&&<div className="csl-inline-empty"><Users size={17}/>{absenceMode==='EFFECTIVE'?'No hay personal asignado al turno en curso de este Puesto.':absenceMode==='PROGRAMMED'?'No hay colaboradores asignados a turnos futuros publicados en este Punto durante los próximos 14 días.':'No hay actividad confirmada ni turnos publicados para este Punto en el período consultado.'}</div>}
          {!form.pointId&&<div className="csl-inline-empty"><MapPin size={17}/>Seleccione Cliente y Punto para obtener la lista.</div>}
        </div>
        </>}
      </section>

      <section className="csl-incident-section csl-description-section"><SectionTitle step="7" title="Descripción *"/><Textarea label="Descripción" hideLabel value={form.description} onChange={e=>patch('description',e.target.value)} placeholder="Describa lo ocurrido con el mayor detalle posible…"/><ImagePicker label="Evidencia de descripción" items={form.descriptionImages} onAdd={e=>addImages('descriptionImages',e)} onRemove={id=>removeImage('descriptionImages',id)}/></section>

      {absenceMode&&<section className="csl-incident-section csl-reassignment-section">
        <SectionTitle step="8" title="Cobertura / Reasignación"/>
        <div className="csl-special-flow"><CalendarClock size={18}/><div>
          <strong>{absenceMode==='PROGRAMMED'?'Inasistencia Programada':'Inasistencia Efectiva'}</strong>
          <span>{absenceMode==='PROGRAMMED'?'Seleccione uno de los dos próximos turnos publicados del colaborador ausente en este Puesto.':'Se utiliza el turno actualmente en curso para este Puesto.'}</span>
        </div></div>
        {coverageApplied&&<div className="csl-current-shift"><CheckCircle2 size={16}/>Cobertura aplicada en Asignaciones: {form.replacementEmployeeName||'agente seleccionado'} · {form.targetShiftLabel||'turno seleccionado'}.</div>}
        {!coverageApplied&&!form.postId&&<div className="csl-inline-empty"><MapPin size={17}/>Seleccione un Puesto en Ubicación para consultar turnos y agentes.</div>}
        {!coverageApplied&&form.postId&&coverageLoading&&<div className="csl-inline-empty"><CalendarClock size={17}/>Cargando turnos y disponibilidad...</div>}
        {!coverageApplied&&form.postId&&coverageError&&<div className="csl-inline-empty"><AlertTriangle size={17}/>{coverageError}<button type="button" onClick={()=>setCoverageRefresh(x=>x+1)}>Reintentar</button></div>}
        {!coverageApplied&&form.postId&&!coverageLoading&&!coverageError&&absenceMode==='PROGRAMMED'&&coverage?.futureShiftAllowed===false&&<div className="csl-inline-empty"><AlertTriangle size={17}/>Su perfil no puede cubrir turnos futuros desde Consola.</div>}
        {!coverageApplied&&form.postId&&!coverageLoading&&!coverageError&&absenceMode==='PROGRAMMED'&&coverage?.futureShiftAllowed!==false&&<Field label="Turno a cubrir *"><SearchableSelect ariaLabel="Turno a cubrir" value={form.targetShiftId} onChange={chooseShift} showSearch={false} options={[{value:'',label:coverage?.nextShifts.length?'Seleccione turno':absentEmployeeId?'El colaborador no tiene turnos publicados en este Puesto':'No hay próximos turnos registrados'},...(coverage?.nextShifts.map((shift,index)=>({value:shift.id,label:fmtShift(shift,index===0?'Siguiente turno':'Segundo turno')}))??[])]}/></Field>}
        {!coverageApplied&&form.postId&&!coverageLoading&&!coverageError&&absenceMode==='EFFECTIVE'&&<div className="csl-current-shift"><Clock3 size={16}/>{coverage?.currentShiftAllowed===false?'Su perfil solo puede cubrir turnos futuros.':coverage?.currentShift?fmtShift(coverage.currentShift,'Turno en curso'):'No hay un turno en curso registrado para este Puesto.'}</div>}
        {!coverageApplied&&<div className="csl-reassignment-title"><UserCheck size={17}/><div><strong>Agentes Disponibles para Reasignación</strong><small>Prelación: mismo Puesto <PathArrow/> mismo Punto <PathArrow/> misma Compañía.</small></div></div>}
        {!coverageApplied&&targetShift&&!!replacementCandidates.length&&<TextInput className="csl-candidate-search" label="Buscar agente disponible" hideLabel startIcon={Search}
          value={candidateQuery} onChange={event=>setCandidateQuery(event.target.value)} placeholder="Buscar por nombre, rol, contacto o Puesto…"
          help={candidateQuery.trim()?`${visibleCandidates.length} de ${replacementCandidates.length} agentes`:undefined}
          end={candidateQuery?<button type="button" aria-label="Limpiar búsqueda de agentes" title="Limpiar" onClick={()=>setCandidateQuery('')}><X size={15}/></button>:undefined}/>}
        {!coverageApplied&&<div className="csl-candidate-list">
          {targetShift&&visibleCandidates.map(person=><button type="button" key={person.employeeId} className={form.replacementEmployeeId===person.employeeId?'selected':''} onClick={()=>chooseReplacement(person)}>
            <span className={`rank rank-${person.group}`}>{person.group}</span><div><strong>{person.fullName}</strong>
            <small>{person.roleCode}</small>
            <small className="candidate-contact"><b>Contacto:</b> {person.mobilePhone?.trim()||'Sin contacto registrado'}</small>
            {!!person.upcoming?.length&&<small className="candidate-upcoming">Asignado {person.upcoming.map(u=>`${new Date(u.startsAt).toLocaleDateString('es-EC',{weekday:'long',day:'numeric',month:'short'})}${u.shiftName?` · ${u.shiftName}`:''} · Puesto: ${u.postCode} - ${u.postName}`).join(' | ')}</small>}
            <small>{[person.upcoming?.length?'Adelanto':'Libre',person.group===1?`mismo Puesto (${person.lastPost})`:person.group===2?`mismo Punto (${person.lastPost})`:person.lastPoint?`último Punto: ${person.lastPoint}`:''].filter(Boolean).join(' · ')}</small></div><i/>
          </button>)}
          {form.postId&&!coverageLoading&&!coverageError&&!targetShift&&<div className="csl-inline-empty"><CalendarClock size={17}/>{absenceMode==='PROGRAMMED'?'Seleccione un turno para consultar disponibilidad.':'No hay turno en curso para este Puesto.'}</div>}
          {targetShift&&!replacementCandidates.length&&<div className="csl-inline-empty"><Users size={17}/>No hay agentes libres según las asignaciones publicadas y las indisponibilidades registradas.</div>}
          {targetShift&&!!replacementCandidates.length&&!visibleCandidates.length&&<div className="csl-inline-empty"><Users size={17}/>Ningún agente coincide con la búsqueda.</div>}
        </div>}
        {selectedAdvance&&<div className="csl-inline-empty candidate-advance-warning" role="status"><AlertTriangle size={17}/>Se quitará su turno futuro ({selectedAdvance.upcoming!.map(u=>`${u.postCode} - ${u.postName}${u.shiftName?`, ${u.shiftName}`:''}`).join('; ')}). Quedará libre y se registrará como adelanto de turno.</div>}
        {!coverageApplied&&<p className="csl-incident-hint">{absenceMode==='EFFECTIVE'?'Puede registrar la inasistencia efectiva sin reemplazo. Si selecciona el agente marcado, vuelva a hacer clic para quitarlo; si elige un agente, se aplicará la cobertura en Asignaciones.':'Disponibilidad calculada para el turno a cubrir y el turno previo, con asignaciones publicadas e indisponibilidades registradas. Al finalizar, la cobertura se aplicará en Asignaciones.'}</p>}
      </section>}

      <section className="csl-incident-section csl-resolution-section"><SectionTitle step={absenceMode?'9':'8'} title="Resolución *"/><Textarea label="Resolución" hideLabel value={form.resolution} onChange={e=>patch('resolution',e.target.value)} placeholder="Detalle cómo se resolvió o gestionó el incidente…"/><ImagePicker label="Evidencia de resolución" items={form.resolutionImages} onAdd={e=>addImages('resolutionImages',e)} onRemove={id=>removeImage('resolutionImages',id)}/></section>

      <section className={`csl-incident-section csl-sanction-section${form.sanction?' active':''}`}><SectionTitle step={absenceMode?'10':'9'} title="Sanción"/><RadioGroup className="csl-sanction-choice" label="¿Aplica una sanción?" name="sanction" value={form.sanction||form.automaticSanction?'SI':'NO'} disabled={!!form.automaticSanction||coverageApplied}
        help={form.automaticSanction?`El sistema ya generó la sanción automática (${SANCTION_STATUS_LABEL[form.automaticSanction.status]??form.automaticSanction.status.toLowerCase()}). Este incidente no crea otra; se sigue en Consola › Sanciones.`:coverageApplied?'No se puede cambiar: la decisión se tomó al finalizar el incidente con la cobertura aplicada.':undefined} onChange={value=>{if(value==='NO')patch('sanction',false);else setForm(previous=>({...previous,sanction:true,
        sanctionSeverity:previous.sanctionSeverity||previous.sanctionSuggestion?.severity||'',
        sanctionDescription:previous.sanctionDescription||previous.sanctionSuggestion?.description||''}))}} options={[{value:'NO',label:'No'},{value:'SI',label:'Sí'}]}/>
        {form.sanction&&<><span className="csl-sanction-label">Criticidad de la sanción *</span><div className="csl-sanction-severity" role="radiogroup" aria-label="Criticidad de la sanción">{SANCTION_SEVERITIES.map(([value,label])=><button key={value} type="button" role="radio" aria-checked={form.sanctionSeverity===value} className={`${SANCTION_SEVERITY_TONE[value]}${form.sanctionSeverity===value?' selected':''}`} disabled={!!form.sanctionEventId} onClick={()=>patch('sanctionSeverity',value)}><i aria-hidden="true"/>{label}</button>)}</div>
        <Field label="Reglamento infringido (RRHH) *"><SearchableSelect ariaLabel="Reglamento infringido" value={form.sanctionReglamentoId??''} onChange={value=>{const reglamento=reglamentos.find(r=>String(r.id)===value);setForm(previous=>({...previous,sanctionReglamentoId:value,
          sanctionDescription:appendReglamentoDescription(previous.sanctionDescription,reglamento,SANCTION_DESCRIPTION_MAX)}))}} searchPlaceholder="Buscar por nombre o descripción…" disabled={!!form.sanctionEventId||reglamentosLoading||!reglamentos.length} options={[{value:'',label:reglamentosLoading?'Cargando reglamentos…':reglamentos.length?'Seleccione…':'Sin catálogo disponible'},...reglamentos.map(sanctionReglamentoOption)]}/></Field>
        <Textarea label="Descripción / fundamento" required value={form.sanctionDescription} maxLength={SANCTION_DESCRIPTION_MAX} onChange={e=>patch('sanctionDescription',e.target.value)} placeholder="Describa el hecho, contexto y sustento de la sanción…"/>
        <ImagePicker label="Evidencia de la sanción (opcional)" max={IMAGE_MAX.sanctionImages} buttonLabel={`Adjuntar imágenes (máx. ${IMAGE_MAX.sanctionImages})`} items={form.sanctionImages??[]} onAdd={e=>addImages('sanctionImages',e)} onRemove={id=>removeImage('sanctionImages',id)}/></>}
        {!!form.sanctionRegistry?.length&&<p className="csl-sanction-rule"><strong>Sanción registrada:</strong> {form.sanctionRegistry.map(s=>`${SANCTION_SEVERITY_LABEL[s.severity]} · ${SANCTION_STATUS_LABEL[s.status]??s.status}`).join(' | ')}. El estado se sigue en Consola › Sanciones.</p>}</section>

      {fileError&&<div className="csl-incident-warning"><AlertTriangle size={16}/>{fileError}</div>}
      {error&&<div className="csl-incident-error"><AlertTriangle size={16}/>{error}</div>}
    </div>

    <div className="csl-incident-footer"><button type="button" className="draft" disabled={saving||coverageApplied||catalogLoading||!!catalogError} onClick={()=>void submit('DRAFT')}><Save size={16}/>{saving?'Guardando…':'Guardar borrador'}</button><button type="button" className="finalize" disabled={saving||catalogLoading||!!catalogError} onClick={()=>void submit('FINALIZED')}><Send size={16}/>{initial?.status==='FINALIZED'?'Guardar finalizado':'Finalizar'}</button></div>
  </aside>
}

function SectionTitle({step,title}:{step:string;title:string}){return <div className="csl-section-title"><span>{step}</span><strong>{title}</strong></div>}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="csl-incident-field nov-field">{label&&<span>{label}</span>}{children}</label>}
const SANCTION_SEVERITIES:[NonNullable<IncidentRecord['sanctionSeverity']>,string][]=[['LOW','Leve'],['MEDIUM','Media'],['HIGH','Grave']];
const SANCTION_SEVERITY_TONE:Record<string,string>={LOW:'low',MEDIUM:'medium',HIGH:'high'};
const SANCTION_DESCRIPTION_MAX=500;
type ImageKey='descriptionImages'|'resolutionImages'|'sanctionImages';
/** Secciones con imágenes del incidente: la de sanción admite 3 (lo que se envía a DHO). */
const IMAGE_SECTIONS:['description'|'resolution'|'sanction',ImageKey][]=[['description','descriptionImages'],['resolution','resolutionImages'],['sanction','sanctionImages']];
const IMAGE_MAX:Record<ImageKey,number>={descriptionImages:5,resolutionImages:5,sanctionImages:3};
const SANCTION_SEVERITY_LABEL:Record<string,string>={LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'};
const SANCTION_STATUS_LABEL:Record<string,string>={PENDING_APPROVAL:'pendiente de revisión en Novedades',APPROVED:'enviando a RRHH',REJECTED:'rechazada',
  REGISTERED:'registrada en RRHH',IMPUGNED:'impugnada',FIRM:'firme',ANNULLED:'anulada'};

function ImagePicker({label,items,onAdd,onRemove,max=5,buttonLabel='Adjuntar imágenes'}:{label:string;items:AttachmentMeta[];onAdd:(event:ChangeEvent<HTMLInputElement>)=>void;onRemove:(id:string)=>void;max?:number;buttonLabel?:string}){return <div className="csl-image-picker"><div><strong>{label}</strong><span>{items.length}/{max} imágenes</span></div><label className={items.length>=max?'disabled':''}><ImagePlus size={16}/>{buttonLabel}<HiddenFileInput accept="image/jpeg,image/png,image/webp" multiple disabled={items.length>=max} onChange={onAdd}/></label>{items.length>0&&<div className="csl-image-list">{items.map(item=><div key={item.id}><span>{item.stored?<CheckCircle2 size={14}/>:<Info size={14}/>} {item.name}<small>{Math.max(1,Math.round(item.size/1024))} KB · {item.file?'Pendiente de guardar':item.stored?'Guardada':'Archivo no disponible; vuelva a adjuntar'}</small></span><button type="button" aria-label={`Quitar ${item.name}`} onClick={()=>onRemove(item.id)}><Trash2 size={14}/></button></div>)}</div>}</div>}
