import {ASSIGNMENTS_AUTOSAVE_MS,ASSIGNMENTS_PRELOAD_DELAY_MS,ASSIGNMENTS_WEEK_DEBOUNCE_MS,ASSIGNMENTS_DAY_CHECK_MS,NOTICE_AUTO_CLOSE_MS, NEXT_TASK_MS} from '../../ui/timing';
import {lazy,Suspense,useCallback,useEffect,useMemo,useRef,useState,useTransition} from 'react';
import {ShieldCheck} from 'lucide-react';
import PageToasts from '../../ui/PageToasts';
import {useViewportTop} from '../../ui/useViewportTop';
import {useConfirm} from '../../ui/ConfirmDialog';
import {api,getUser,isReadOnly} from '../../api';
import {COORDINATION_CLIENT,COORDINATION_POINT_ID,DAY_WIDTH,HORIZONTAL_DAY_RADIUS,INITIAL_VERTICAL_POINT_COUNT,KAIBIL_LEADERSHIP_USERS,POINT_BAND_HEIGHT,POST_MIN_HEIGHT,ROLE_LABEL,SHIFT_ROW_HEIGHT,VIRTUAL_BUFFER_DAYS,VIRTUAL_RENDER_DAYS,WINDOW_DAYS} from './constants';
import {addDays,clampIso,dayName,formatDate,formatDateTime,monday,mondayOf,time,todayIso} from './lib/dates';
import {dominantDayNightBand,durationMinutes,plansAround,scheduleText,shiftSlotKey,scheduleGroups} from './lib/shifts';
import {DRAFT_CLOSED_CODE,errorMessage,formatAssignmentWarning,formatIdOutOf100,normalizeName,problemCode,verticalPointRange} from './lib/rules';
import {readDragPayload,writeDragPayload} from './lib/dragPayload';
import {horizonProblems,horizonSummary,projectionProblems,projectionSummary} from './lib/projection';
import {useLatest,useStableHandlers} from './lib/useStableHandlers';
import {useAssignmentWeeks} from './hooks/useAssignmentWeeks';
import {usePersonnel} from './hooks/usePersonnel';
import {useEvaluation} from './hooks/useEvaluation';
import {useSpreadsheet} from './hooks/useSpreadsheet';
import AssignmentsToolbar from './components/AssignmentsToolbar';
import WeeklySummary from './components/WeeklySummary';
import PersonnelPanel from './components/PersonnelPanel';
import MatrixTopBar from './components/MatrixTopBar';
import AssignmentMatrix from './components/AssignmentMatrix';
import AssignmentReasonDialog from './modals/AssignmentReasonDialog';
import '@fontsource-variable/inter';
import '../../ui/base.css';
import '../../ui/OperationalPage.css';
import '../Assignments.css';
import {pendingPublication,pendingWeeksLabel,usePendingPublication,type PendingWeek} from './hooks/usePendingPublication';
import type {Assignment,AssignmentReasonContext,AssignmentReasonRequest,CellCoord,ClientOption,Company,DragPayload,Evaluation,Personnel,Plan,PointLayout,Post,RowDef,Shift,SnapshotCell,TransferDecision} from './types';

// Modales: solo se descargan al abrirlos (y se precargan en segundo plano cuando la página ya está pintada).
const loadCompatibility=()=>import('./modals/CompatibilityModal');
const loadEmployee=()=>import('./modals/EmployeeModal');
const loadTransfer=()=>import('./modals/TransferModal');
const loadTransferSend=()=>import('./modals/TransferSendConfirm');
const loadTransferReview=()=>import('./modals/TransferReviewModal');
const loadTransferDecision=()=>import('./modals/TransferDecisionModal');
const loadTransferHistory=()=>import('./modals/TransferHistoryModal');
const loadInspector=()=>import('./modals/AssignmentInspectorModal');
const loadPostDetails=()=>import('./modals/PostDetailsModal');
const CompatibilityModal=lazy(loadCompatibility);
const EmployeeModal=lazy(loadEmployee);
const TransferModal=lazy(loadTransfer);
const TransferSendConfirm=lazy(loadTransferSend);
const TransferReviewModal=lazy(loadTransferReview);
const TransferDecisionModal=lazy(loadTransferDecision);
const TransferHistoryModal=lazy(loadTransferHistory);
const AssignmentInspectorModal=lazy(loadInspector);
const PostDetailsModal=lazy(loadPostDetails);
const preloadModals=()=>{for(const load of [loadInspector,loadEmployee,loadPostDetails,loadCompatibility,loadTransfer,loadTransferSend,loadTransferReview,loadTransferDecision,loadTransferHistory])void load().catch(()=>{})};

// Última Compañía consultada: permite pedir semanas y personal en paralelo con la lista de Compañías.
const companyKey=(user:string)=>`sgi-asg-company:${user}`;
function readStoredCompany(user:string){try{return sessionStorage.getItem(companyKey(user))||''}catch{return ''}}
function storeCompany(user:string,id:string){try{if(id)sessionStorage.setItem(companyKey(user),id)}catch{}}

const NO_PENDING:PendingWeek[]=[];

export default function AssignmentsPage(){
  const user=getUser();const [today,setToday]=useState(todayIso);
  useEffect(()=>{const update=()=>setToday(todayIso());const timer=window.setInterval(update,ASSIGNMENTS_DAY_CHECK_MS);window.addEventListener('focus',update);return()=>{window.clearInterval(timer);window.removeEventListener('focus',update)}},[]);
  const isKaibilLeadership=KAIBIL_LEADERSHIP_USERS.includes(user);

  // ---------- Mensajes ----------
  const [error,setError]=useState('');const [notice,setNotice]=useState('');
  // Confirmaciones con el diálogo del estándar (§5.14) en lugar de confirm() nativo.
  const {confirm,confirmDialog}=useConfirm();
  // Error y avisos de resultado: toasts (ui/PageToasts); el aviso de información se cierra solo a los 5 s.
  useEffect(()=>{if(!error)return;const id=window.setTimeout(()=>setError(''),NOTICE_AUTO_CLOSE_MS);return()=>window.clearTimeout(id)},[error]);

  // ---------- Compañías ----------
  const [companies,setCompanies]=useState<Company[]>([]);
  const [companiesLoaded,setCompaniesLoaded]=useState(false);
  const [companyId,setCompanyIdState]=useState(()=>readStoredCompany(user));
  const companiesLoadedRef=useLatest(companiesLoaded);
  const companyIdRef=useLatest(companyId);
  // Con la Compañía guardada se pide la data antes de confirmar la lista: si esa Compañía ya no aplica, su error no se muestra.
  const reportError=useCallback((message:string)=>{if(companiesLoadedRef.current)setError(message)},[companiesLoadedRef]);
  const changeCompany=useCallback((id:string)=>{setCompanyIdState(id);storeCompany(user,id)},[user]);
  useEffect(()=>{
    let cancelled=false;setCompanies([]);setCompaniesLoaded(false);setCompanyIdState(readStoredCompany(user));
    void api.assignmentCompanies().then((list:Company[])=>{
      if(cancelled)return;setCompanies(list);setCompaniesLoaded(true);
      if(!list.length){setCompanyIdState('');return}
      const current=companyIdRef.current;if(current&&list.some(c=>c.id===current))return;
      const kaibil=list.find(c=>c.alwaysActive||c.companyType==='COORDINATION'||normalizeName(c.name)==='kaibil');
      changeCompany(isKaibilLeadership&&kaibil?kaibil.id:list[0].id);
    }).catch(e=>{if(!cancelled){setCompaniesLoaded(true);setError(errorMessage(e))}});
    return()=>{cancelled=true};
  // eslint-disable-next-line react-hooks/exhaustive-deps
  },[user]);
  const selectedCompany=useMemo(()=>companies.find(c=>c.id===companyId),[companies,companyId]);
  const canEdit=!isReadOnly()&&companiesLoaded&&Boolean(selectedCompany)&&(selectedCompany?.alwaysActive?isKaibilLeadership:['coord','asistente'].includes(user));

  // ---------- Semana, filtros y ventana del timeline ----------
  const [weekStart,setWeekStart]=useState(monday());
  const [clientFilter,setClientFilter]=useState('');const [pointFilter,setPointFilter]=useState('');
  const [,startTransition]=useTransition();
  const [virtualStart,setVirtualStart]=useState(Math.max(0,HORIZONTAL_DAY_RADIUS-VIRTUAL_BUFFER_DAYS));
  const [verticalRange,setVerticalRange]=useState({start:0,end:INITIAL_VERTICAL_POINT_COUNT});
  const timelineStart=useMemo(()=>addDays(today,-HORIZONTAL_DAY_RADIUS),[today]);
  const timelineEnd=useMemo(()=>addDays(today,HORIZONTAL_DAY_RADIUS),[today]);
  const minWeekStart=useMemo(()=>mondayOf(timelineStart),[timelineStart]);
  const maxWeekStart=useMemo(()=>mondayOf(timelineEnd),[timelineEnd]);
  const days=useMemo(()=>Array.from({length:WINDOW_DAYS},(_,i)=>addDays(timelineStart,i)),[timelineStart]);
  const dayIndexByDate=useMemo(()=>new Map(days.map((d,i)=>[d,i])),[days]);
  // Días que se dibujan a la vez: los que caben en el ancho de la grilla más el margen a cada lado. Con un número fijo
  // (17), al alejar el zoom del navegador (50 %) cabían más días de los dibujados y quedaba un hueco vacío a la derecha.
  const [renderDayCount,setRenderDayCount]=useState(VIRTUAL_RENDER_DAYS);
  const renderDayCountRef=useRef(renderDayCount);renderDayCountRef.current=renderDayCount;
  const virtualEnd=Math.min(days.length,virtualStart+renderDayCount);
  const renderDays=useMemo(()=>days.slice(virtualStart,virtualEnd),[days,virtualStart,virtualEnd]);
  const leftSpacerWidth=virtualStart*DAY_WIDTH;
  const rightSpacerWidth=Math.max(0,(days.length-virtualEnd)*DAY_WIDTH);
  const requiredWeekKey=useMemo(()=>{const set=new Set<string>([weekStart]);for(const d of renderDays)set.add(mondayOf(d));return Array.from(set).filter(d=>d>=minWeekStart&&d<=maxWeekStart).sort().join('|')},[weekStart,renderDays,minWeekStart,maxWeekStart]);
  const visibleStarts=useMemo(()=>requiredWeekKey.split('|').filter(Boolean),[requiredWeekKey]);
  // Pedir red tras una pausa de scroll; la semana elegida se pide siempre de inmediato.
  const [requestedWeekKey,setRequestedWeekKey]=useState(requiredWeekKey);
  useEffect(()=>{const id=window.setTimeout(()=>setRequestedWeekKey(requiredWeekKey),ASSIGNMENTS_WEEK_DEBOUNCE_MS);return()=>window.clearTimeout(id)},[requiredWeekKey]);
  const fetchStarts=useMemo(()=>Array.from(new Set([weekStart,...requestedWeekKey.split('|').filter(Boolean)])),[weekStart,requestedWeekKey]);

  // ---------- Datos ----------
  const {windowData,week,pendingWeeks,load:loadWeeks,patchAssignments,patchPlan,patchReliefDone,fetching}=useAssignmentWeeks({companyId,user,currentWeek:weekStart,visibleStarts,fetchStarts,onError:reportError});
  const personnelState=usePersonnel({companyId,weekStart,user,onError:reportError});
  const {personnel,setPersonnel}=personnelState;
  const evaluation=useEvaluation({windowData,onError:reportError});
  const {selectedEmployeeId,evaluations}=evaluation;

  const allShifts=useMemo(()=>windowData.flatMap(w=>w.shifts),[windowData]);
  const historicalShifts=useMemo(()=>windowData.flatMap(w=>w.historicalShifts??[]),[windowData]);
  const historicalSlots=useMemo(()=>new Set(historicalShifts.map(s=>`${s.postId}|${shiftSlotKey(s,false)}`)),[historicalShifts]);
  // Old versions establish display rows first. Only allShifts supplies editable cells/coverage.
  const rowShifts=useMemo(()=>[...historicalShifts,...allShifts],[historicalShifts,allShifts]);
  const allAssignments=useMemo(()=>windowData.flatMap(w=>w.assignments),[windowData]);
  const loadedPlanKey=useMemo(()=>windowData.map(w=>w.plan.id).sort().join('|'),[windowData]);
  const assignmentsByShift=useMemo(()=>new Map(allAssignments.map(a=>[a.shiftOccurrenceId,a])),[allAssignments]);
  const shiftById=useMemo(()=>new Map(allShifts.map(s=>[s.id,s])),[allShifts]);
  const planByShift=useMemo(()=>{const m=new Map<string,Plan>();for(const w of windowData)for(const s of w.shifts)m.set(s.id,w.plan);return m},[windowData]);
  const selectedPerson=useMemo(()=>personnel.find(p=>p.employeeId===selectedEmployeeId),[personnel,selectedEmployeeId]);
  const showCompanyFilter=isKaibilLeadership||!canEdit||companies.length>1;
  const coordinationPosts=useMemo(()=>(week?.posts??[]).filter(p=>p.targetType==='COORDINATION'),[week]);
  const clients=useMemo(()=>{const byId=new Map<string,ClientOption>();for(const point of week?.points??[]){if(point.clientId&&!byId.has(point.clientId))byId.set(point.clientId,{id:point.clientId,name:point.clientName})}if(coordinationPosts.length)byId.set(COORDINATION_CLIENT,{id:COORDINATION_CLIENT,name:COORDINATION_CLIENT});return Array.from(byId.values()).sort((a,b)=>a.name.localeCompare(b.name,'es'))},[week,coordinationPosts]);
  const selectedClient=useMemo(()=>clients.find(client=>client.id===clientFilter),[clients,clientFilter]);
  const filterablePoints=useMemo(()=>{const points=clientFilter&&clientFilter!==COORDINATION_CLIENT?(week?.points??[]).filter(p=>p.clientId===clientFilter):clientFilter===COORDINATION_CLIENT?[]:[...(week?.points??[])];if((!clientFilter||clientFilter===COORDINATION_CLIENT)&&coordinationPosts.length)points.push({id:COORDINATION_POINT_ID,name:'Puestos de Coordinación',clientId:COORDINATION_CLIENT,clientName:COORDINATION_CLIENT,city:selectedCompany?.name??''});return points},[week,clientFilter,coordinationPosts,selectedCompany]);
  const visiblePoints=useMemo(()=>pointFilter?filterablePoints.filter(point=>point.id===pointFilter):filterablePoints,[filterablePoints,pointFilter]);
  const selectedPoint=useMemo(()=>filterablePoints.find(point=>point.id===pointFilter),[filterablePoints,pointFilter]);
  const visiblePointIds=useMemo(()=>new Set(visiblePoints.map(p=>p.id)),[visiblePoints]);
  const visiblePosts=useMemo(()=>(week?.posts??[]).filter(p=>visiblePointIds.has(p.targetType==='COORDINATION'?COORDINATION_POINT_ID:p.pointId??'')),[week,visiblePointIds]);
  const visiblePostIds=useMemo(()=>new Set(visiblePosts.map(p=>p.id)),[visiblePosts]);
  const postsByPoint=useMemo(()=>{const m=new Map<string,Post[]>();for(const p of visiblePosts){const pointId=p.targetType==='COORDINATION'?COORDINATION_POINT_ID:p.pointId??'';const list=m.get(pointId);if(list)list.push(p);else m.set(pointId,[p])}return m},[visiblePosts]);
  const shiftsByPost=useMemo(()=>{const m=new Map<string,Shift[]>();for(const shift of rowShifts){const list=m.get(shift.postId);if(list)list.push(shift);else m.set(shift.postId,[shift])}return m},[rowShifts]);
  const semanticSlotsByPost=useMemo(()=>{const m=new Map<string,boolean>();for(const [postId,shifts] of shiftsByPost){const codes=new Set(shifts.map(s=>s.shiftCode));let safe=codes.size<=2;const occupied=new Set<string>();for(const shift of shifts){const band=dominantDayNightBand(shift);const key=band?`${shift.localDate}|${band}`:'';if(!band||occupied.has(key)){safe=false;break}occupied.add(key)}m.set(postId,safe)}return m},[shiftsByPost]);
  const rows=useMemo<RowDef[]>(()=>{
    const out:RowDef[]=[];let idx=0;
    for(const point of visiblePoints)for(const post of postsByPoint.get(point.id)??[]){
      const groups=scheduleGroups(shiftsByPost.get(post.id)??[],semanticSlotsByPost.get(post.id)??false);
      for(const [slotKey,group] of groups){const representative=group[0],schedules=Array.from(new Set(group.map(scheduleText)));out.push({rowKey:`${post.id}|${slotKey}`,post,slotKey,representative,variableSchedule:schedules.length>1,scheduleTitle:schedules.join(' / '),rowIndex:idx++,superseded:historicalSlots.has(`${post.id}|${slotKey}`)})}
    }
    return out;
  },[visiblePoints,postsByPoint,shiftsByPost,semanticSlotsByPost,historicalSlots]);
  const rowKeyByPostSlot=useMemo(()=>new Map(rows.map(row=>[`${row.post.id}|${row.slotKey}`,row.rowKey])),[rows]);
  const shiftAt=useMemo(()=>{const m=new Map<string,Shift>();for(const shift of allShifts){if(!dayIndexByDate.has(shift.localDate))continue;const slotKey=shiftSlotKey(shift,semanticSlotsByPost.get(shift.postId)??false),rowKey=rowKeyByPostSlot.get(`${shift.postId}|${slotKey}`);if(rowKey)m.set(`${rowKey}|${shift.localDate}`,shift)}return m},[allShifts,dayIndexByDate,rowKeyByPostSlot,semanticSlotsByPost]);
  const rowByKey=useMemo(()=>new Map(rows.map(r=>[r.rowKey,r])),[rows]);
  const coordByShift=useMemo(()=>{const m=new Map<string,CellCoord>();for(const [key,shift] of shiftAt){const split=key.lastIndexOf('|');const rowKey=key.slice(0,split);const date=key.slice(split+1);const row=rowByKey.get(rowKey),dayIndex=dayIndexByDate.get(date);if(row&&dayIndex!=null)m.set(shift.id,{rowIndex:row.rowIndex,dayIndex,rowKey,date})}return m},[shiftAt,rowByKey,dayIndexByDate]);
  const rowsByPost=useMemo(()=>{const m=new Map<string,RowDef[]>();for(const row of rows){const list=m.get(row.post.id);if(list)list.push(row);else m.set(row.post.id,[row])}return m},[rows]);
  const pointLayouts=useMemo<PointLayout[]>(()=>{let top=0;return visiblePoints.map(point=>{const posts=postsByPoint.get(point.id)??[];const height=POINT_BAND_HEIGHT+1+posts.reduce((sum,post)=>sum+1+Math.max(POST_MIN_HEIGHT,(rowsByPost.get(post.id)?.length??0)*SHIFT_ROW_HEIGHT),0);const layout={point,top,height,bottom:top+height};top=layout.bottom;return layout})},[visiblePoints,postsByPoint,rowsByPost]);
  const pointLayoutsRef=useLatest(pointLayouts);
  const totalPointHeight=pointLayouts.length?pointLayouts[pointLayouts.length-1].bottom:0;
  const renderedPointLayouts=pointLayouts.slice(verticalRange.start,verticalRange.end);
  const renderedPoints=useMemo(()=>renderedPointLayouts.map(l=>l.point),[pointLayouts,verticalRange.start,verticalRange.end]);// eslint-disable-line react-hooks/exhaustive-deps
  const topPointSpacer=renderedPointLayouts.length?renderedPointLayouts[0].top:0;
  const bottomPointSpacer=renderedPointLayouts.length?Math.max(0,totalPointHeight-renderedPointLayouts[renderedPointLayouts.length-1].bottom):0;
  const shiftByCoord=useMemo(()=>{const m=new Map<string,Shift>();for(const [id,c] of coordByShift){const shift=shiftById.get(id);if(shift)m.set(`${c.rowIndex}|${c.dayIndex}`,shift)}return m},[coordByShift,shiftById]);

  const displaySummary=useMemo(()=>{
    const shifts=(week?.shifts??[]).filter(s=>visiblePostIds.has(s.postId));const shiftIds=new Set(shifts.map(s=>s.id));const visibleAssignments=(week?.assignments??[]).filter(a=>shiftIds.has(a.shiftOccurrenceId));const assignedIds=new Set(visibleAssignments.map(a=>a.shiftOccurrenceId));const icValues=visibleAssignments.map(a=>a.ic).filter((v):v is number=>typeof v==='number');const idValues=visibleAssignments.map(a=>a.idScore).filter((v):v is number=>typeof v==='number');const requiredShifts=shifts.length;const assignedShifts=assignedIds.size;const unassignedShifts=Math.max(0,requiredShifts-assignedShifts);const coveragePct=requiredShifts?Math.round((assignedShifts/requiredShifts)*1000)/10:100;const plannedIcAvg=icValues.length?Math.round((icValues.reduce((sum,v)=>sum+v,0)/icValues.length)*10)/10:0;const plannedIdAvg=idValues.length?idValues.reduce((sum,v)=>sum+v,0)/idValues.length:0;return{requiredShifts,assignedShifts,unassignedShifts,coveragePct,plannedIcAvg,plannedIdAvg}
  },[week,visiblePostIds]);
  const currentWeekShiftIds=useMemo(()=>new Set((week?.shifts??[]).map(s=>s.id)),[week?.shifts]);
  /** Turnos sin asignar de toda la semana (sin los filtros de Cliente/Punto), con los cambios hechos en pantalla: es lo que se publica. */
  const weekUnassignedShifts=useMemo(()=>{if(!week)return 0;const assigned=new Set(week.assignments.map(a=>a.shiftOccurrenceId));return week.shifts.filter(s=>!assigned.has(s.id)).length},[week]);
  const pointCoverageById=useMemo(()=>{const out=new Map<string,{required:number;assigned:number;pct:number}>();const pointByPost=new Map(visiblePosts.map(p=>[p.id,p.targetType==='COORDINATION'?COORDINATION_POINT_ID:p.pointId]));for(const point of visiblePoints)out.set(point.id,{required:0,assigned:0,pct:100});for(const shift of week?.shifts??[]){const pointId=pointByPost.get(shift.postId);if(!pointId)continue;const current=out.get(pointId);if(!current)continue;current.required++;if(assignmentsByShift.has(shift.id))current.assigned++}for(const current of out.values())current.pct=current.required?Math.round(1000*current.assigned/current.required)/10:100;return out},[week?.shifts,visiblePosts,visiblePoints,assignmentsByShift]);
  const postMetricsById=useMemo(()=>{const out=new Map<string,{ic:number|null;id:number|null;hours:number}>();for(const post of visiblePosts){let hours=0,icSum=0,icCount=0,idSum=0,idCount=0;for(const shift of shiftsByPost.get(post.id)??[]){if(!currentWeekShiftIds.has(shift.id))continue;hours+=durationMinutes(shift)/60;const assignment=assignmentsByShift.get(shift.id);if(assignment?.ic!=null){icSum+=assignment.ic;icCount++}if(assignment?.idScore!=null){idSum+=assignment.idScore*10;idCount++}}out.set(post.id,{ic:icCount?Math.round(icSum/icCount):null,id:idCount?Math.round(idSum/idCount):null,hours:Math.round(hours)})}return out},[visiblePosts,shiftsByPost,currentWeekShiftIds,assignmentsByShift]);

  // ---------- Reglas de edición y cambios locales ----------
  /** Un turno se cambia desde Asignaciones hasta el margen de la base (assignments.edit_margin_minutes) antes de su inicio. */
  const beforeCutoff=(shift:Shift,plan:Plan)=>new Date(shift.startsAt).getTime()>=Date.now()+(plan.editMarginMinutes??60)*60_000;
  // Un turno vacío se puede cubrir mientras no termine; uno ocupado solo se cambia antes del margen previo a su inicio.
  const fillable=(shift:Shift,plan:Plan)=>assignmentsByShift.has(shift.id)?beforeCutoff(shift,plan):new Date(shift.endsAt).getTime()>Date.now();
  const shiftEditable=useCallback((shift:Shift)=>{const plan=planByShift.get(shift.id);// Con turnos en conflicto el Borrador se sigue editando: reasignarlos lo resuelve; solo Publicar queda bloqueado.
  if(!canEdit||!plan||plan.status==='CLOSED'||!fillable(shift,plan))return false;return true},[canEdit,planByShift,assignmentsByShift]);
  const bulkEditable=useCallback((shift:Shift)=>{const plan=planByShift.get(shift.id);if(!canEdit||plan?.status!=='DRAFT'||!beforeCutoff(shift,plan))return false;return true},[canEdit,planByShift]);
  const applyPersonnelHourDiff=useCallback((before:SnapshotCell[],after:SnapshotCell[])=>{const beforeByShift=new Map(before.map(x=>[x.shiftId,x.employeeId]));const afterByShift=new Map(after.map(x=>[x.shiftId,x.employeeId]));const deltas=new Map<string,number>();const shiftIds=new Set([...beforeByShift.keys(),...afterByShift.keys()]);for(const shiftId of shiftIds){const shift=shiftById.get(shiftId);if(!shift)continue;const hours=durationMinutes(shift)/60;const previous=beforeByShift.get(shiftId),next=afterByShift.get(shiftId);if(previous&&previous!==next)deltas.set(previous,(deltas.get(previous)??0)-hours);if(next&&next!==previous)deltas.set(next,(deltas.get(next)??0)+hours)}if(!deltas.size)return;setPersonnel(prev=>prev.map(person=>deltas.has(person.employeeId)?{...person,assignedHours:Math.max(0,person.assignedHours+(deltas.get(person.employeeId)??0))}:person))},[shiftById,setPersonnel]);

  const sheet=useSpreadsheet({today,rows,rowsByPost,visiblePosts,personnel,shiftAt,shiftById,shiftByCoord,coordByShift,assignmentsByShift,planByShift,bulkEditable,patchAssignments,applyPersonnelHourDiff,setNotice,setError,onDraftClosed:message=>void draftClosed(message)});

  // ---------- Estado de UI ----------
  const [personnelCollapsed,setPersonnelCollapsed]=useState(false);
  const [refreshing,setRefreshing]=useState(false);const [publishing,setPublishing]=useState(false);const [saving,setSaving]=useState(false);
  const [dragOver,setDragOver]=useState('');
  const dragPayloadRef=useRef<DragPayload|null>(null);
  const [assignmentReasonRequest,setAssignmentReasonRequest]=useState<AssignmentReasonRequest|null>(null);const [assignmentReason,setAssignmentReason]=useState('');
  const [selectedEmployee,setSelectedEmployee]=useState<any|null>(null);
  const [transferModal,setTransferModal]=useState<any|null>(null);const [transferSendConfirm,setTransferSendConfirm]=useState(false);const [transferSendError,setTransferSendError]=useState('');
  const [reviewTransfer,setReviewTransfer]=useState<any|null>(null);const [transferDecision,setTransferDecision]=useState<TransferDecision|null>(null);const [transferDecisionError,setTransferDecisionError]=useState('');
  const [transferHistory,setTransferHistory]=useState<any[]|null>(null);const [transferReasons,setTransferReasons]=useState<any[]>([]);const [transferDestinations,setTransferDestinations]=useState<any[]>([]);const [transferBusy,setTransferBusy]=useState(false);
  const [compatibility,setCompatibility]=useState<any|null>(null);const [postDetails,setPostDetails]=useState<any|null>(null);const [assignmentInspector,setAssignmentInspector]=useState<any|null>(null);
  const matrixRef=useRef<HTMLDivElement|null>(null);const freezePaneRef=useRef<HTMLDivElement|null>(null);const mainTopRef=useRef<HTMLDivElement|null>(null);const workspaceRef=useRef<HTMLDivElement|null>(null);
  // Distancia del área de trabajo al inicio del documento: en escritorio (≥ 1280 px) el área ocupa el resto del viewport
  // y la matriz y el personal desplazan dentro de ella, sin scroll de la página (CSS: --asi-workspace-top).
  const workspaceTop=useViewportTop(workspaceRef);
  const suppressAssignmentClickRef=useRef(false);const matrixScrollFrameRef=useRef<number|null>(null);const matrixScrollSnapshotRef=useRef({left:0,top:0,height:0});
  const [freezePaneOffset,setFreezePaneOffset]=useState(0);const [mainTopOffset,setMainTopOffset]=useState(0);

  // Al cambiar de Compañía o semana se limpian selección, persona y filtros.
  useEffect(()=>{evaluation.clear();sheet.reset();startTransition(()=>{setClientFilter('');setPointFilter('')})},[companyId,weekStart]);// eslint-disable-line react-hooks/exhaustive-deps
  useEffect(()=>{if(pointFilter&&!filterablePoints.some(point=>point.id===pointFilter))setPointFilter('')},[filterablePoints,pointFilter]);
  useEffect(()=>{if(weekStart<minWeekStart||weekStart>maxWeekStart)setWeekStart(prev=>clampIso(prev,minWeekStart,maxWeekStart))},[weekStart,minWeekStart,maxWeekStart]);
  useEffect(()=>{if(selectedEmployeeId&&!selectedPerson?.transfer)window.setTimeout(()=>void evaluation.evaluate(selectedEmployeeId),NEXT_TASK_MS)},[requestedWeekKey,loadedPlanKey]);// eslint-disable-line react-hooks/exhaustive-deps
  useEffect(()=>{const update=()=>setFreezePaneOffset(freezePaneRef.current?.offsetHeight??0);update();window.addEventListener('resize',update);return()=>window.removeEventListener('resize',update)},[week?.plan.status,clientFilter,pointFilter,error,notice,selectedEmployeeId,canEdit,sheet.selectedShiftIds.size,sheet.copyMode,companiesLoaded]);
  useEffect(()=>{const update=()=>setMainTopOffset(mainTopRef.current?.offsetHeight??0);update();window.addEventListener('resize',update);return()=>window.removeEventListener('resize',update)},[selectedEmployeeId,canEdit,week?.plan.status,sheet.selectedShiftIds.size,sheet.copyMode,sheet.history.length,sheet.redoStack.length]);
  useEffect(()=>{
    const el=matrixRef.current;if(!el)return;
    const measure=()=>{const visible=Math.ceil(el.clientWidth/DAY_WIDTH)+2*VIRTUAL_BUFFER_DAYS;setRenderDayCount(Math.min(WINDOW_DAYS,Math.max(VIRTUAL_RENDER_DAYS,visible)))};
    measure();
    const observer=typeof ResizeObserver==='undefined'?null:new ResizeObserver(measure);observer?.observe(el);
    window.addEventListener('resize',measure);
    return()=>{observer?.disconnect();window.removeEventListener('resize',measure)};
  },[Boolean(week)]);// eslint-disable-line react-hooks/exhaustive-deps
  useEffect(()=>{const el=matrixRef.current;if(!el)return;const next=verticalPointRange(pointLayouts,el.scrollTop,el.clientHeight);setVerticalRange(current=>current.start===next.start&&current.end===next.end?current:next)},[pointLayouts,workspaceTop]);
  useEffect(()=>()=>{if(matrixScrollFrameRef.current!=null)window.cancelAnimationFrame(matrixScrollFrameRef.current)},[]);
  // Precarga de modales en segundo plano una vez pintada la primera semana: el primer clic abre al instante.
  const hasWeek=Boolean(week);
  useEffect(()=>{if(!hasWeek)return;const id=window.setTimeout(preloadModals,ASSIGNMENTS_PRELOAD_DELAY_MS);return()=>window.clearTimeout(id)},[hasWeek]);

  // ---------- Acciones ----------
  // Las semanas a la vista se leen al recargar: publicar tarda y mientras tanto se puede desplazar la grilla.
  const shownStartsRef=useLatest(Array.from(new Set([...visibleStarts,...fetchStarts])));
  const reloadAll=async()=>{await Promise.all([loadWeeks(shownStartsRef.current,true),personnelState.reload()])};
  /** El Borrador que se veía ya no existe: se muestra lo vigente con el motivo, para no seguir editando sobre algo cerrado. */
  const draftClosed=async(message:string)=>{sheet.reset();evaluation.clear();setError(message);await reloadAll()};
  const reloadAtMidnight=useRef(today);
  useEffect(()=>{if(reloadAtMidnight.current===today)return;reloadAtMidnight.current=today;sheet.reset();evaluation.clear();void loadWeeks(Array.from(new Set([...visibleStarts,...fetchStarts])),true)},[today]);// eslint-disable-line react-hooks/exhaustive-deps
  const openRevision=async()=>{if(!week||!canEdit)return;setSaving(true);try{await api.assignmentOpenRevision(week.plan.id);sheet.reset();evaluation.clear();await reloadAll();setNotice(`Borrador abierto en todas las semanas publicadas hasta el ${formatDate(addDays(today,55))}. La publicación vigente continúa en operación; puede editar los turnos que aún no empiezan.`)}catch(e){setError(errorMessage(e))}finally{setSaving(false)}};
  const discardRevision=async()=>{if(!week||!canEdit)return;const pendingIds=new Set(week.plan.revisionShiftIds??[]);const otherPending=pendingWeeks.filter(w=>w.weekStart!==week.plan.weekStart);const covered=week.assignments.filter(a=>pendingIds.has(a.shiftOccurrenceId)&&a.status==='DRAFT'&&!a.originalEmployeeId).length;
    if(!await confirm({title:'¿Descartar el Borrador?',body:<p>{pendingIds.size===0?`El Borrador de la semana ${weekLabel} no tiene cambios pendientes.`:`Se descartarán ${pendingIds.size===1?'1 cambio sin publicar':`${pendingIds.size} cambios sin publicar`} de la semana ${weekLabel}${covered?` (incluye ${covered===1?'1 turno vacío cubierto':`${covered} turnos vacíos cubiertos`}, que volverán a quedar vacíos)`:''}.`} Se conservará la publicación vigente y el registro de los cambios descartados.{otherPending.length?` Los cambios de ${pendingWeeksLabel(otherPending)} siguen en Borrador.`:''}</p>,confirmLabel:'Descartar Borrador'}))return;setSaving(true);try{await api.assignmentDiscardRevision(week.plan.id);sheet.reset();evaluation.clear();await reloadAll();setNotice('Borrador descartado. La publicación vigente se conserva.')}catch(e){setError(errorMessage(e))}finally{setSaving(false)}};
  const refreshAssignments=async()=>{if(!companyId||refreshing||saving||publishing)return;setRefreshing(true);try{await reloadAll()}finally{setRefreshing(false)}};
  const saveDraft=async(auto=false)=>{if(!week||week.plan.status!=='DRAFT'||!canEdit||auto&&(saving||publishing))return;setSaving(true);try{const r=await api.assignmentSaveDraft(week.plan.id);patchPlan(week.plan.id,{draftSavedAt:r.savedAt,draftSavedBy:r.savedBy});if(auto)return;
    // Solo «Guardar Borrador» proyecta a 56 días; el guardado automático no.
    const p=await api.assignmentProject(week.plan.id);const changed=p.assigned+p.removed;
    if(changed||p.failed)await reloadAll();
    setNotice(`Borrador guardado ${formatDateTime(r.savedAt)}.${projectionSummary(p)}`);
    if(p.failed||p.skipped.length)setError(projectionProblems(p))}catch(e){if(problemCode(e)==='PLAN_NO_BORRADOR')await draftClosed('El Borrador de esta semana ya se publicó o se descartó. Pulse Preparar Borrador para seguir editando.');else setError(errorMessage(e))}finally{setSaving(false)}};
  const saveDraftRef=useLatest(saveDraft);
  // El check de relevo lo pone el agente desde SGI Operador: cada 60 s se consulta solo qué asignaciones ya hicieron el relevo (consulta liviana, sin recargar la semana). Solo con la pestaña visible.
  const pollReliefRef=useLatest(()=>{if(!companyId||document.hidden)return;for(const ws of visibleStarts)api.assignmentReliefDone(companyId,ws).then(ids=>patchReliefDone(ws,ids)).catch(()=>{})});
  useEffect(()=>{if(!hasWeek)return;const id=window.setInterval(()=>pollReliefRef.current(),60000);return()=>window.clearInterval(id)},[hasWeek,pollReliefRef]);
  useEffect(()=>{if(!week||week.plan.status!=='DRAFT'||!canEdit)return;const id=window.setInterval(()=>{void saveDraftRef.current(true)},ASSIGNMENTS_AUTOSAVE_MS);return()=>window.clearInterval(id)},[week?.plan.id,week?.plan.status,canEdit,saveDraftRef]);// eslint-disable-line react-hooks/exhaustive-deps
  const publish=async()=>{if(!week||!canEdit)return;const until=formatDate(addDays(today,55));
    if(!(await confirm({title:`¿Publicar hasta el ${until}?`,body:<p>Se proyectarán los últimos cambios y se publicará cada semana desde hoy hasta el {until} (día 56). Los turnos que no cumplan las validaciones quedarán vacíos con su motivo.{weekUnassignedShifts>0?` En la semana del ${weekLabel} quedan ${weekUnassignedShifts} turnos sin asignar.`:''}</p>,confirmLabel:'Publicar asignaciones'})))return;
    setPublishing(true);setError('');try{const r=await api.assignmentPublishHorizon(week.plan.id);setNotice(horizonSummary(r));const issues=horizonProblems(r);if(issues)setError(issues);await reloadAll()}catch(e){setError(errorMessage(e))}finally{setPublishing(false)}};

  const finishAssignmentReason=(reason:string|null)=>{const request=assignmentReasonRequest;if(!request)return;setAssignmentReasonRequest(null);request.resolve(reason)};
  /** Datos que muestra el diálogo de motivo: a quién se asigna, en qué turno y a quién reemplaza. */
  const reasonContext=(shift:Shift,payload:DragPayload):AssignmentReasonContext=>{
    const person=personnel.find(p=>p.employeeId===payload.employeeId);
    const source=payload.sourceAssignmentId?allAssignments.find(a=>a.id===payload.sourceAssignmentId):undefined;
    const post=windowData.flatMap(w=>w.posts).find(p=>p.id===shift.postId);
    const point=post?.pointId?windowData.flatMap(w=>w.points).find(p=>p.id===post.pointId):undefined;
    const previous=assignmentsByShift.get(shift.id);
    const role=person?ROLE_LABEL[person.roleCode]??person.roleCode:'';
    const idScore=person?.idScore??source?.idScore;
    return{
      employeeId:payload.employeeId,photoKey:person?.photoKey,
      employeeName:person?.fullName??source?.employeeName??'Colaborador',
      employeeDetail:[role,idScore!=null?`ID ${formatIdOutOf100(idScore)}`:''].filter(Boolean).join(' · ')||'—',
      postTitle:post?`${post.code} · ${post.name}`:shift.shiftName,
      shiftDetail:[`${dayName(shift.localDate)} ${formatDate(shift.localDate)}`,shift.shiftName,scheduleText(shift),point?.name].filter(Boolean).join(' · '),
      previousEmployeeName:previous&&previous.effectiveEmployeeId!==payload.employeeId?previous.employeeName:undefined,
    };
  };
  const drop=async(shift:Shift,payload:DragPayload)=>{
    const plan=planByShift.get(shift.id);if(!plan||!shiftEditable(shift))return;setDragOver('');setNotice('');setError('');const before=sheet.snapshotFor([shift.id]);
    try{
      let reason:string|undefined;
      if(plan.status==='PUBLISHED'){const hasAssignment=assignmentsByShift.has(shift.id);const entered=await new Promise<string|null>(resolve=>{setAssignmentReason(hasAssignment?'Reasignación posterior a publicación':'Asignación posterior a publicación');setAssignmentReasonRequest({hasAssignment,context:reasonContext(shift,payload),resolve})});if(entered===null)return;reason=entered.trim()||undefined}
      const a:Assignment=await api.assignmentAssign({planId:plan.id,shiftOccurrenceId:shift.id,employeeId:payload.employeeId,sourceAssignmentId:payload.sourceAssignmentId,reason,draft:plan.status==='DRAFT'});
      patchAssignments([a]);applyPersonnelHourDiff(before,[{shiftId:shift.id,employeeId:a.effectiveEmployeeId,sourceAssignmentId:a.id}]);
      for(const previous of before)if(previous.employeeId&&previous.employeeId!==a.effectiveEmployeeId)evaluation.invalidate(previous.employeeId);
      // La pantalla mostraba la semana publicada, pero otra persona abrió un Borrador: el cambio quedó en él y no en lo vigente.
      const draftOpened=plan.status==='PUBLISHED'&&a.status==='DRAFT';
      const saved=draftOpened?'Esta semana ya tenía un Borrador abierto: el cambio quedó guardado en él. Falta pulsar Publicar.':a.status==='DRAFT'&&plan.revisionId?'Guardado en el Borrador. Falta pulsar Publicar.':'Asignación guardada correctamente.';
      setNotice(a.warnings?.length?`${draftOpened?`${saved} `:''}Asignación permitida con alerta: ${a.warnings.map(formatAssignmentWarning).join(' · ')}`:saved);if(draftOpened)void reloadAll();evaluation.refresh(payload.employeeId,new Set([plan.id,...plansAround(windowData,shift)]));
    }catch(e){if(problemCode(e)===DRAFT_CLOSED_CODE)await draftClosed(errorMessage(e));else setError(errorMessage(e))}
  };
  const remove=async(a:Assignment)=>{const shift=shiftById.get(a.shiftOccurrenceId);const plan=shift?planByShift.get(shift.id):undefined;if(!shift||!plan||!bulkEditable(shift))return;const before=sheet.snapshotFor([shift.id]);try{await api.assignmentRemove(a.id);patchAssignments([],[shift.id]);applyPersonnelHourDiff(before,[{shiftId:shift.id}]);setNotice('Asignación removida del borrador.')}catch(e){setNotice('');if(problemCode(e)===DRAFT_CLOSED_CODE)await draftClosed(errorMessage(e));else setError(errorMessage(e))}};

  const openEmployee=async(employeeId:string)=>{try{setSelectedEmployee(await api.assignmentEmployee(employeeId,weekStart,companyId))}catch(e){setError(errorMessage(e))}};
  const openPost=async(postId:string)=>{try{setPostDetails(await api.assignmentPostDetails(postId))}catch(e){setError(errorMessage(e))}};
  const openAssignmentInspector=async(a:Assignment)=>{if(!a.effectiveEmployeeId)return;try{const [employee,cp]=await Promise.all([api.assignmentEmployee(a.effectiveEmployeeId,weekStart,companyId),api.assignmentCompatibility(a.id)]);setAssignmentInspector({assignment:a,employee,compatibility:cp})}catch(e){setError(errorMessage(e))}};
  const openTransferDialog=async()=>{if(!selectedEmployee)return;try{const [reasons,dests]=await Promise.all([api.transferReasons(),api.transferDestinations(selectedEmployee.companyId)]);setTransferReasons(reasons);setTransferDestinations(dests);setTransferModal({employee:selectedEmployee,destinationCompanyId:'',reasonCode:'',observations:''})}catch(e){setError(errorMessage(e))}};
  const requestSendTransfer=()=>{if(!transferModal)return;if(!transferModal.destinationCompanyId||!transferModal.reasonCode||!transferModal.observations.trim()){setError('Compañía destino, Motivo y Observaciones son obligatorios.');return}setTransferSendError('');setTransferSendConfirm(true)};
  const executeSendTransfer=async()=>{if(!transferModal)return;setTransferBusy(true);setTransferSendError('');try{await api.createCompanyTransfer({employeeId:transferModal.employee.employeeId,destinationCompanyId:transferModal.destinationCompanyId,reasonCode:transferModal.reasonCode,observations:transferModal.observations});setTransferSendConfirm(false);setTransferModal(null);setSelectedEmployee(null);setNotice('Transferencia enviada. Queda pendiente de aceptación por la Compañía destino.');await reloadAll()}catch(e){const message=errorMessage(e);setTransferSendError(message);setError(message)}finally{setTransferBusy(false)}};
  const requestTransferDecision=(kind:TransferDecision['kind'],transfer:any)=>{setTransferDecisionError('');setTransferDecision({kind,transfer})};
  const executeTransferDecision=async()=>{if(!transferDecision)return;const {kind,transfer}=transferDecision;setTransferBusy(true);setTransferDecisionError('');try{if(kind==='ACCEPT'){const result=await api.acceptCompanyTransfer(transfer.id);setReviewTransfer(null);setSelectedEmployee(null);setNotice(result?.status==='ACCEPTED_PENDING_EFFECTIVE'?`Transferencia aceptada. Será efectiva ${formatDateTime(result.effectiveAt)} al finalizar el turno en curso.`:'Transferencia aceptada y efectiva. El colaborador ya pertenece a la Compañía destino.');await reloadAll()}else if(kind==='REJECT'){await api.rejectCompanyTransfer(transfer.id);setReviewTransfer(null);setSelectedEmployee(null);setNotice('Transferencia rechazada. El colaborador permanece en la Compañía de origen.');await personnelState.reload()}else{await api.cancelCompanyTransfer(transfer.id);setSelectedEmployee(null);setNotice('Transferencia anulada. El colaborador vuelve a estar disponible en la Compañía origen.');await personnelState.reload()}setTransferDecision(null)}catch(e){const message=errorMessage(e);setTransferDecisionError(message);setError(message)}finally{setTransferBusy(false)}};
  const showTransferHistory=async()=>{if(!selectedEmployee)return;try{setTransferHistory(await api.companyTransferHistory(selectedEmployee.employeeId))}catch(e){setError(errorMessage(e))}};

  // ---------- Scroll y virtualización ----------
  const scrollToDate=(date:string)=>{const idx=Math.max(0,Math.min(days.length-1,dayIndexByDate.get(date)??0));const start=Math.max(0,Math.min(days.length-renderDayCountRef.current,idx-VIRTUAL_BUFFER_DAYS));setVirtualStart(start);window.requestAnimationFrame(()=>{if(matrixRef.current)matrixRef.current.scrollLeft=idx*DAY_WIDTH})};
  const setWeekAndScroll=(target:string)=>{const clamped=clampIso(target,minWeekStart,maxWeekStart);setWeekStart(clamped);scrollToDate(clamped)};
  useEffect(()=>{scrollToDate(weekStart)},[weekStart,companyId]);// eslint-disable-line react-hooks/exhaustive-deps
  const handleMatrixScroll=useCallback((e:React.UIEvent<HTMLDivElement>)=>{const el=e.currentTarget;matrixScrollSnapshotRef.current={left:el.scrollLeft||0,top:el.scrollTop||0,height:el.clientHeight};if(matrixScrollFrameRef.current!=null)return;matrixScrollFrameRef.current=window.requestAnimationFrame(()=>{matrixScrollFrameRef.current=null;const snapshot=matrixScrollSnapshotRef.current;const first=Math.max(0,Math.min(WINDOW_DAYS-1,Math.floor(snapshot.left/DAY_WIDTH)));const next=Math.max(0,Math.min(WINDOW_DAYS-renderDayCountRef.current,first-VIRTUAL_BUFFER_DAYS));setVirtualStart(current=>current===next?current:next);const vertical=verticalPointRange(pointLayoutsRef.current,snapshot.top,snapshot.height);setVerticalRange(current=>current.start===vertical.start&&current.end===vertical.end?current:vertical)})},[pointLayoutsRef]);

  // ---------- Handlers estables para componentes con memo ----------
  const cellActions=useStableHandlers({
    hover:(date:string)=>sheet.hover(date),
    cellMouseDown:(shift:Shift,e:React.MouseEvent)=>sheet.beginCellSelection(shift,e),
    cellMouseEnter:(shift:Shift)=>sheet.dragSelectionAcross(shift),
    dragOverCell:(shiftId:string)=>setDragOver(shiftId),
    dragLeaveCell:(shiftId:string)=>setDragOver(v=>v===shiftId?'':v),
    dropOnCell:(shift:Shift,ev:Evaluation|undefined,e:React.DragEvent)=>{const localPayload=dragPayloadRef.current;dragPayloadRef.current=null;setDragOver('');if(ev?.state==='RED'){setError(ev.blockers.map(x=>x.message).join(' · ')||'No se puede asignar este colaborador a este turno.');return}try{void drop(shift,readDragPayload(localPayload,e.dataTransfer))}catch{setError('No se pudo leer el elemento arrastrado.')}},
    cardClick:(a:Assignment)=>{if(suppressAssignmentClickRef.current)return;void openAssignmentInspector(a)},
    cardDragStart:(a:Assignment,e:React.DragEvent)=>{e.stopPropagation();if(!a.effectiveEmployeeId){e.preventDefault();setError('No se pudo identificar al colaborador de esta asignación.');return}suppressAssignmentClickRef.current=true;const payload:DragPayload={employeeId:a.effectiveEmployeeId,sourceAssignmentId:a.id};dragPayloadRef.current=payload;writeDragPayload(payload,e.dataTransfer)},
    cardDragEnd:()=>{dragPayloadRef.current=null;window.setTimeout(()=>{suppressAssignmentClickRef.current=false},NEXT_TASK_MS)},
    removeAssignment:(a:Assignment)=>{void remove(a)},
    startFill:(e:React.MouseEvent)=>sheet.startFill(e),
  });
  const personnelActions=useStableHandlers({
    rowClick:(p:Personnel)=>{if(p.transfer){evaluation.clear();void openEmployee(p.employeeId);return}if(!windowData.length||selectedEmployeeId===p.employeeId)return;setError('');evaluation.select(p.employeeId)},
    rowDragStart:(p:Personnel,e:React.DragEvent)=>{e.stopPropagation();const payload:DragPayload={employeeId:p.employeeId};dragPayloadRef.current=payload;writeDragPayload(payload,e.dataTransfer);if(selectedEmployeeId!==p.employeeId)window.setTimeout(()=>evaluation.select(p.employeeId),NEXT_TASK_MS)},
    rowDragEnd:()=>{dragPayloadRef.current=null},
    openEmployee:(employeeId:string)=>{void openEmployee(employeeId)},
  });
  // Cambios del Borrador sin publicar: se avisa al salir, recargar o cambiar de semana o Compañía.
  const allowLeave=usePendingPublication(canEdit?pendingWeeks:NO_PENDING,confirm);
  const leaveWeek=(go:()=>void)=>{void allowLeave().then(ok=>{if(ok)go()})};
  // Al cambiar de semana solo se pregunta si la que se deja tiene cambios; los de otras semanas siguen en la cabecera.
  const changeWeek=(go:()=>void)=>{if(pendingPublication(week?.plan))leaveWeek(go);else go()};
  const pageActions=useStableHandlers({
    postClick:(post:Post)=>{if(post.targetType==='COORDINATION')setNotice(`${post.code} · ${post.coordinationType==='SUPERVISION'?`Ruta activa: ${post.routeName??'sin ruta'}`:'Puesto interno de Monitoreo'} · Rol requerido: ${ROLE_LABEL[post.requiredRoleCode??'']??post.requiredRoleCode}`);else void openPost(post.id)},
    toggleCollapsed:()=>setPersonnelCollapsed(v=>!v),
    company:(id:string)=>{if(id===companyId)return;leaveWeek(()=>{setSelectedEmployee(null);changeCompany(id)})},
    client:(value:string)=>startTransition(()=>{setClientFilter(value);setPointFilter('')}),
    point:(value:string)=>startTransition(()=>setPointFilter(value)),
  });

  const weekLabel=`${formatDate(weekStart)} – ${formatDate(addDays(weekStart,6))}`;
  const busy=refreshing||(fetching&&!week);
  const matrixLoading=!week&&(Boolean(companyId)||!companiesLoaded);
  const inspectorTier=assignmentInspector?visiblePosts.find(p=>p.id===shiftById.get(assignmentInspector.assignment.shiftOccurrenceId)?.postId)?.tier:undefined;
  // Dónde está asignada la persona del detalle: Punto, Puesto, turno y fecha (se muestra en el detalle de la asignación).
  const inspectorLocation=useMemo(()=>{
    if(!assignmentInspector)return null;
    const shift=shiftById.get(assignmentInspector.assignment.shiftOccurrenceId);if(!shift)return null;
    const post=(week?.posts??[]).find(p=>p.id===shift.postId);
    const point=post?.pointId?windowData.flatMap(w=>w.points).find(p=>p.id===post.pointId):undefined;
    return {point:point?.name??(post?.targetType==='COORDINATION'?'Coordinación':''),client:point?.clientName??'',post:post?`${post.code} · ${post.name}`:'',shift:shift.shiftName,date:formatDate(shift.localDate),time:`${time(shift.startsAt)} – ${time(shift.endsAt)}`};
  },[assignmentInspector,shiftById,week,windowData]);
  const editingDraft=canEdit&&week?.plan.status==='DRAFT';
  // Semanas a la vista que siguen publicadas sin Borrador (p. ej. un Borrador anterior de una sola semana): se pueden abrir también.
  const closedWeeks=windowData.some(w=>w.plan.status==='PUBLISHED'&&w.plan.weekStart<=addDays(today,55)&&(w.plan.editableFrom??today)<=addDays(w.plan.weekStart,6));

  return <div className="cj-pilot asi-page assignments-page assignments-v05 assignments-v06 assignments-asi-v01 assignments-asi-v02 assignments-asi-v03 assignments-asi-v04 assignments-asi-v05 assignments-asi-v06 assignments-asi-v062 assignments-asi-v063 assignments-asi-v064 assignments-asi-v065 assignments-asi-v066" style={{['--asi-day-count' as any]:String(days.length),['--freeze-pane-offset' as any]:`${freezePaneOffset}px`,['--main-top-offset' as any]:`${mainTopOffset}px`,['--asi-workspace-top' as any]:`${workspaceTop}px`}}>
    <div className="assignments-freeze-pane" ref={freezePaneRef}>
      <AssignmentsToolbar companyName={selectedCompany?.name??''} plan={week?.plan??null} canEdit={canEdit} pendingWeeks={pendingWeeks} closedWeeks={closedWeeks}
        showCompanyFilter={showCompanyFilter} companies={companies} companyId={companyId} selectedCompany={selectedCompany} onCompany={pageActions.company}
        clients={clients} clientFilter={clientFilter} onClient={pageActions.client}
        points={filterablePoints} pointFilter={pointFilter} selectedPoint={selectedPoint} onPoint={pageActions.point}
        weekStart={weekStart} minWeekStart={minWeekStart} maxWeekStart={maxWeekStart} onWeek={delta=>changeWeek(()=>setWeekAndScroll(addDays(weekStart,delta)))} onToday={()=>{if(monday()===weekStart){scrollToDate(today);return}changeWeek(()=>{setWeekStart(monday());scrollToDate(today)})}}
        saving={saving} onSaveDraft={()=>void saveDraft(false)} publishing={publishing} onPublish={()=>void publish()}
        onOpenRevision={()=>void openRevision()} onDiscardRevision={()=>void discardRevision()}
        busy={busy} refreshDisabled={!companyId||busy||saving||publishing} onRefresh={()=>void refreshAssignments()}/>
      {/* Error y avisos de resultado: toasts en #cj-layers, no ocupan espacio y la grilla no cambia de alto. */}
      {confirmDialog}
      <PageToasts error={error} notice={notice} onCloseError={()=>setError('')} onCloseNotice={()=>setNotice('')}/>
      {companiesLoaded&&!companies.length&&<div className="assignment-message notice">No tiene compañías asociadas para consultar Asignaciones.</div>}
      {companiesLoaded&&companyId&&!canEdit&&<div className="read-only-banner"><ShieldCheck size={15}/>Vista de solo lectura según alcance territorial.</div>}
      {week&&<WeeklySummary weekStart={weekStart} clientLabel={selectedClient?.name??'Todos los clientes'} pointLabel={selectedPoint?.name??'Todos los puntos'} summary={displaySummary} draw={{planId:week.plan.id,planStatus:week.plan.status,points:week.points,refreshKey:week.assignments.length}}/>}
    </div>

    <div ref={workspaceRef} className={`assignment-workspace spreadsheet-workspace compact-workspace ${personnelCollapsed?'pool-collapsed':''}`}>
      <PersonnelPanel weekLabel={week?weekLabel:'Cargando…'} collapsed={personnelCollapsed} onToggleCollapsed={pageActions.toggleCollapsed}
        query={personnelState.query} onQuery={personnelState.setQuery} role={personnelState.role} onRole={personnelState.setRole} roles={personnelState.roles}
        availability={personnelState.availability} onAvailability={personnelState.setAvailability} sort={personnelState.sort} onSort={personnelState.changeSort}
        personnel={personnel} loading={personnelState.loadingFirst||(!companiesLoaded&&!companyId)} selectedEmployeeId={selectedEmployeeId} canEdit={canEdit}
        listRef={personnelState.listRef} onScroll={personnelState.handleScroll} actions={personnelActions}/>

      <div className="assignments-main-panel">
        <MatrixTopBar barRef={mainTopRef} selectedPerson={selectedPerson} evaluating={evaluation.evaluating} onClearPerson={evaluation.clear}
          showTools={Boolean(editingDraft)} selectedCount={sheet.selectedShiftIds.size} hasClipboard={Boolean(sheet.clipboard)} canUndo={sheet.history.length>0} canRedo={sheet.redoStack.length>0} copyMode={sheet.copyMode}
          onCopy={()=>sheet.copySelected(false)} onPaste={()=>void sheet.pasteSelected()} onCopyDay={sheet.startCopyDay} onCopyCycle={sheet.startCopyCycle} onCopySelection={sheet.startCopySelection}
          onClear={()=>void sheet.deleteSelected()} onUndo={()=>void sheet.undo()} onRedo={()=>void sheet.redo()} onCancelCopy={sheet.cancelCopyMode}/>
        <AssignmentMatrix matrixRef={matrixRef} onScroll={handleMatrixScroll} today={today} renderDays={renderDays} leftSpacerWidth={leftSpacerWidth} rightSpacerWidth={rightSpacerWidth}
          dayHeaderClass={sheet.dayHeaderClass} onDayHeaderClick={sheet.onDayHeaderClick}
          loading={matrixLoading} topPointSpacer={topPointSpacer} bottomPointSpacer={bottomPointSpacer} renderedPoints={renderedPoints}
          pointCoverage={pointCoverageById} postsByPoint={postsByPoint} rowsByPost={rowsByPost} postMetrics={postMetricsById} companyName={selectedCompany?.name??''} onPostClick={pageActions.postClick}
          shiftAt={shiftAt} coordByShift={coordByShift} assignmentsByShift={assignmentsByShift} evaluations={selectedEmployeeId?evaluations:null}
          selectedShiftIds={sheet.selectedShiftIds} bounds={sheet.selectionBounds()} dragOverId={dragOver} fillDragging={sheet.fillDragging} fillTargetId={sheet.fillTargetId}
          copyClass={sheet.copyClass} shiftEditable={shiftEditable} bulkEditable={bulkEditable} canEdit={canEdit} cellActions={cellActions}/>
      </div>
    </div>

    <Suspense fallback={null}>
      {compatibility&&<CompatibilityModal data={compatibility} onClose={()=>setCompatibility(null)}/>}
      {selectedEmployee&&<EmployeeModal employee={selectedEmployee} canEdit={canEdit} transferBusy={transferBusy} assignedHours={personnel.find(p=>p.employeeId===selectedEmployee.employeeId)?.assignedHours??0}
        onClose={()=>setSelectedEmployee(null)} onTransfer={()=>void openTransferDialog()} onReview={()=>setReviewTransfer({transfer:selectedEmployee.transfer,employee:selectedEmployee})}
        onCancelTransfer={()=>requestTransferDecision('CANCEL',selectedEmployee.transfer)} onHistory={()=>void showTransferHistory()}/>}
      {transferModal&&<TransferModal modal={transferModal} onChange={setTransferModal} destinations={transferDestinations} reasons={transferReasons} busy={transferBusy} onClose={()=>setTransferModal(null)} onSubmit={requestSendTransfer}/>}
      {transferSendConfirm&&transferModal&&<TransferSendConfirm modal={transferModal} destinations={transferDestinations} busy={transferBusy} error={transferSendError} onBack={()=>setTransferSendConfirm(false)} onConfirm={()=>void executeSendTransfer()}/>}
      {reviewTransfer&&<TransferReviewModal review={reviewTransfer} busy={transferBusy} onClose={()=>setReviewTransfer(null)} onReject={()=>requestTransferDecision('REJECT',reviewTransfer.transfer)} onAccept={()=>requestTransferDecision('ACCEPT',reviewTransfer.transfer)}/>}
      {transferDecision&&<TransferDecisionModal decision={transferDecision} employeeName={reviewTransfer?.employee?.fullName} busy={transferBusy} error={transferDecisionError} onBack={()=>setTransferDecision(null)} onConfirm={()=>void executeTransferDecision()}/>}
      {transferHistory&&<TransferHistoryModal history={transferHistory} onClose={()=>setTransferHistory(null)}/>}
      {assignmentInspector&&<AssignmentInspectorModal inspector={assignmentInspector} postTier={inspectorTier} location={inspectorLocation} onClose={()=>setAssignmentInspector(null)}/>}
      {postDetails&&<PostDetailsModal details={postDetails} onClose={()=>setPostDetails(null)}/>}
    </Suspense>
    {assignmentReasonRequest&&<AssignmentReasonDialog hasAssignment={assignmentReasonRequest.hasAssignment} context={assignmentReasonRequest.context} reason={assignmentReason} onReason={setAssignmentReason} onFinish={finishAssignmentReason}/>}
  </div>;
}
