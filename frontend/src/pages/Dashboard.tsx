import {MENU_BLUR_CLOSE_MS, NEXT_TASK_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import {FactorPersonnelTable,type FactorTableState} from '../components/FactorPersonnelTable';
import {FACTOR_UTILIZATION_LIMIT,factorRows,loadHrPeople} from '../lib/factorPersonnel';
import {hrCutGuard} from '../lib/humanResources';
import {errorMessage} from '../lib/errors';
import {useCallback,useEffect,useMemo,useState} from 'react';
import {Activity,AlertTriangle,ChevronDown,ChevronRight,FileText,MapPin,Search,ShieldAlert,UserCheck,Settings,UserX,Clock,ClipboardList,Route,Users,UserRoundMinus,Star,X} from 'lucide-react';
import {api,getUser,type OperationalNotification,type UatUser} from '../api';
import {dateFormatter, formatNumber, formatPercent} from '../lib/format';
import {coverageShiftOptions,currentShiftStart,currentWeekStart,dashboardWindow,shiftLabel,SHIFT_MS,type DashboardTimeSelection} from '../lib/dashboardSelection';
import {dashboardComparison} from '../lib/dashboardComparison';
import {LineChart} from '../ui/Chart';
import {TextInput} from '../ui/Field';
import {Sparkline} from '../ui/Sparkline';
import {DashboardProvinceMap,type DashboardProvinceCount,type DashboardProvinceSubdivision} from '../ui/TerritoryMaps';
import SearchableSelect from '../ui/SearchableSelect';
import TablePagination,{PAGE_SIZE,pageSlice} from '../components/TablePagination';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import './DashboardPilot.css';

type Company={id:string;name:string};
type ServiceRow={
  serviceId:string;pointId:string;postId:string;companyId:string|null;companyName:string;
  clientId:string;clientName:string;pointName:string;postCode:string;postName:string;tier:string;
  idAverage:number|null;icAverage:number|null;pendingNews:number;
  state:'ACTIVE'|'INACTIVE'|'TO_CONFIGURE'|'PENDING_ASSIGNMENT';assignmentStatus:string;atsLoaded:boolean;
};
type Coverage={weekStart:string;uncoveredPosts:number;evaluatedPosts:number;uncoveredShifts:number;evaluatedShifts:number;coveragePct:number|null;previousUncoveredPosts:number;previousEvaluatedPosts:number};
type PointLocation={id:string;province?:string;city?:string};
type Province={code:string;name:string;status?:string;geometryJson?:string;coreSubdivisionId?:string;coreDatasetVersion?:string};
type DashboardMetrics={calculatedAt:string;idAverage:number|null;icAverage:number|null;idSamples:number;icSamples:number;lateReliefs:number;requiredReliefs:number;lateReliefPct:number|null;reliefsOverThreeHours:number;previousLateReliefs:number;previousRequiredReliefs:number;previousLateReliefPct:number|null};
type Suitability={pointsBelowIdMinimum:number;idEvaluatedPoints:number;idGapPct:number|null;pointsMeetingIdMinimum:number;idCoveragePct:number|null;pointsBelowFullCompatibility:number;icEvaluatedPoints:number;icGapPct:number|null;pointsWithFullCompatibility:number;icCoveragePct:number|null};
type ConsignmentAttention={pointId:string;clientName:string;pointName:string;date:string;nonCompliant:number};
type ConsignmentCompliance={nonCompliant:number;activeConsignments:number;expectedExecutions:number;nonCompliancePct:number|null;attention?:ConsignmentAttention[]};
type SupervisionRouteCompliance={missedPointVisits:number;expectedPointVisits:number;nonCompliancePct:number|null;twoShiftMissedPointVisits?:number|null;twoShiftExpectedPointVisits?:number|null;twoShiftNonCompliancePct?:number|null;twoShiftWindowFrom?:string|null;twoShiftWindowTo?:string|null};
type ConfirmedAbsences={confirmedAbsences:number;assignedAgentShifts:number;confirmedAbsenceRatePct:number|null;tprMinutes?:number|null;resolvedCases?:number;openCases?:number};
type CriticalIncidents={reportedCriticalIncidents:number;activePanicAlarms:number;unresolvedCriticalIncidents:number;available?:boolean;previousReportedCriticalIncidents?:number|null;previousOpenReportedCriticalIncidents?:number|null;openReportedCriticalIncidents?:number;previousAvailable?:boolean;cutoff?:string;previousCutoff?:string;historyFrom?:string;twoShiftReportedCriticalIncidents?:number|null;twoShiftOpenReportedCriticalIncidents?:number|null;twoShiftWindowFrom?:string|null;twoShiftWindowTo?:string|null};
type PersonnelRotation={resignations:number;dismissals:number;closures:number;otherDepartures:number;totalDepartures:number;averagePersonnel:number;rotationPct:number|null};
type HumanFactor={calculatedAt:string;requiredPersonnel:number|null;workingPersonnel:number|null;assignedPersonnel:number|null;balance:number|null;available:boolean};
type AttentionTone='success'|'info'|'danger';
type AttentionItem={id:string;target:'Consola'|'Consignas'|'Novedades'|'Comunicación';source:string;title:string;client:string;point:string;at:string;status:string;priority:string;pointId:string;companyId?:string};
type RiskTrendPoint={date:string;label?:string;scheduledPosts:number;uncoveredPosts:number;riskIndex:number|null};
type LateReliefHistogram={from0to10:number;from10to20:number;from20to30:number;from30to60:number;over60:number;total:number;tprMinutes:number|null};
type DashboardData={companies:Company[];rows:ServiceRow[];coverage:Coverage|null;metrics:DashboardMetrics|null;suitability:Suitability|null;consignments:ConsignmentCompliance|null;previousConsignments:ConsignmentCompliance|null;supervisionRoute:SupervisionRouteCompliance|null;previousSupervisionRoute:SupervisionRouteCompliance|null;confirmedAbsences:ConfirmedAbsences|null;criticalIncidents:CriticalIncidents|null;rotation:PersonnelRotation|null;humanFactor:HumanFactor|null;previousHumanFactor:HumanFactor|null;previousSuitability:Suitability|null;previousAbsences:ConfirmedAbsences|null;previousRotation:PersonnelRotation|null;lateReliefHistogram:LateReliefHistogram|null;notifications:OperationalNotification[];locations:PointLocation[];provinces:Province[];errors:string[]};
type DashboardField=Exclude<keyof DashboardData,'errors'>;
type DashboardRequest={field:DashboardField;request:()=>Promise<unknown>;message:string;valid?:(value:any)=>boolean};
const metricFields:DashboardField[]=['coverage','metrics','suitability','consignments','previousConsignments','supervisionRoute','previousSupervisionRoute','confirmedAbsences','criticalIncidents','rotation','humanFactor','previousHumanFactor','previousSuitability','previousAbsences','previousRotation','lateReliefHistogram'];

function hasNumber(value:unknown):value is number{return typeof value==='number'&&Number.isFinite(value)}
function hasPositiveNumber(value:unknown):value is number{return hasNumber(value)&&value>0}
function hasMetrics(value:unknown):value is DashboardMetrics{const v=value as Partial<DashboardMetrics>|null;return v!=null&&typeof v.calculatedAt==='string'&&hasNumber(v.lateReliefs)&&hasNumber(v.requiredReliefs)&&(v.lateReliefPct===null||hasNumber(v.lateReliefPct))&&hasNumber(v.reliefsOverThreeHours)&&hasNumber(v.previousLateReliefs)&&hasNumber(v.previousRequiredReliefs)&&(v.previousLateReliefPct===null||hasNumber(v.previousLateReliefPct))}
function hasCoverage(value:unknown):value is Coverage{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<Coverage>).uncoveredPosts)&&hasNumber((value as Partial<Coverage>).previousUncoveredPosts)}
function comparison(current:number,previous:number){return dashboardComparison(current,previous).text}
function hasSuitability(value:unknown):value is Suitability{const v=value as Partial<Suitability>|null;return v!=null&&hasNumber(v.pointsBelowIdMinimum)&&hasNumber(v.idEvaluatedPoints)&&(v.idGapPct===null||hasNumber(v.idGapPct))&&hasNumber(v.pointsMeetingIdMinimum)&&hasNumber(v.pointsBelowFullCompatibility)&&hasNumber(v.icEvaluatedPoints)&&(v.icGapPct===null||hasNumber(v.icGapPct))&&hasNumber(v.pointsWithFullCompatibility)&&(v.idCoveragePct===null||hasNumber(v.idCoveragePct))&&(v.icCoveragePct===null||hasNumber(v.icCoveragePct))}
function hasConsignmentCompliance(value:unknown):value is ConsignmentCompliance{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<ConsignmentCompliance>).nonCompliant)&&hasNumber((value as Partial<ConsignmentCompliance>).expectedExecutions)}
function hasSupervisionRouteCompliance(value:unknown):value is SupervisionRouteCompliance{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<SupervisionRouteCompliance>).missedPointVisits)&&hasNumber((value as Partial<SupervisionRouteCompliance>).expectedPointVisits)}
function hasConfirmedAbsences(value:unknown):value is ConfirmedAbsences{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<ConfirmedAbsences>).confirmedAbsences)&&hasNumber((value as Partial<ConfirmedAbsences>).assignedAgentShifts)}
function hasCriticalIncidents(value:unknown):value is CriticalIncidents{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<CriticalIncidents>).reportedCriticalIncidents)&&hasNumber((value as Partial<CriticalIncidents>).activePanicAlarms)&&hasNumber((value as Partial<CriticalIncidents>).unresolvedCriticalIncidents)}
function hasPersonnelRotation(value:unknown):value is PersonnelRotation{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<PersonnelRotation>).totalDepartures)&&hasNumber((value as Partial<PersonnelRotation>).averagePersonnel)}
function hasLateReliefHistogram(value:unknown):value is LateReliefHistogram{const v=value as Partial<LateReliefHistogram>|null;return v!=null&&hasNumber(v.from0to10)&&hasNumber(v.from10to20)&&hasNumber(v.from20to30)&&hasNumber(v.from30to60)&&hasNumber(v.over60)&&hasNumber(v.total)}
function metricPercent(value:number|null|undefined){return hasNumber(value)?`${Number(value.toFixed(1))}%`:'0'}
/** Por qué «Incidentes críticos abiertos» puede sumar más que «Críticas» de la Consola (misma aclaración que Novedades · Críticas). */
const CRITICAL_CONSOLE_NOTE='Incluye incidentes ya finalizados en la Consola que esperan aprobación para enviarse a STC; por eso la Consola puede mostrar menos.';
/** Nota del "dos turnos" aislado (sección 3, regla 5, PROVISIONAL, pendiente de ratificación de Gerencia):
 * solo aparece cuando el backend la calculó (vista semana); nunca sustituye el número de la semana completa. */
function twoShiftNote(twoShiftValue:number|null|undefined,fullWeekValue:number|null|undefined,from:string|null|undefined,to:string|null|undefined,percent:boolean){
  if(!hasNumber(twoShiftValue)||!from||!to)return'';
  const fmt=(iso:string)=>new Date(iso).toLocaleString('es-EC',{day:'2-digit',month:'short',hour:'2-digit',minute:'2-digit'});
  const unit=percent?'%':'';
  const value=percent?Number(twoShiftValue.toFixed(1)):twoShiftValue;
  const delta=hasNumber(fullWeekValue)?(percent?Number((twoShiftValue-fullWeekValue).toFixed(1)):twoShiftValue-fullWeekValue):null;
  const deltaText=delta==null?'':` · Δ ${delta>0?'+':''}${delta}${percent?' pp':''} vs semana completa`;
  return ` · Dos turnos (provisional, ${fmt(from)} – ${fmt(to)}): ${value}${unit}${deltaText}`;
}
function hasHumanFactor(value:any):value is HumanFactor{return value!=null&&typeof value.calculatedAt==='string'&&typeof value.available==='boolean'&&(!value.available||['requiredPersonnel','assignedPersonnel','balance'].every(key=>hasNumber(value[key])))}

function CardSparkline({values,color}:{values:number[];color:string}){
  return <Sparkline className="dash-v6-kpi-spark spark" values={values} color={color}/>;
}
function sparkPair(current:number|null|undefined,previous:number|null|undefined){
  return hasNumber(previous)&&hasNumber(current)?[previous,current]:[];
}

function weekStartIso(offset=0){
  const date=new Date(`${currentWeekStart()}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate()+offset*7);
  return date.toISOString().slice(0,10);
}
function shiftDate(value:string,days:number){const [year,month,day]=value.split('-').map(Number);const date=new Date(year,month-1,day,12);date.setDate(date.getDate()+days);return date}
function dateLabel(date:Date){return dateFormatter('es-EC',{day:'numeric',month:'short'}).format(date)}
function weekLabel(value:string){return `${dateLabel(shiftDate(value,0))} – ${dateLabel(shiftDate(value,6))}`}
function normalize(value:string){return value.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLocaleLowerCase('es').trim()}

const attentionStatusLabels:Record<string,string>={
  CONFIRMED:'Confirmada',
  IN_PROGRESS:'En progreso',
  PENDING:'Pendiente',
  REPORTED:'Reportada',
  ACKNOWLEDGED:'Reconocida',
  ESCALATED:'Escalada',
  NEW:'Nueva',
  OPEN:'Abierta',
  FINALIZED:'Finalizada',
  APPROVED:'Aprobada',
  COMPLETED:'Completada',
  RESOLVED:'Resuelta',
  CLOSED:'Cerrada',
  DISCARDED:'Descartada'
};
function attentionStatusLabel(status:string){
  const normalized=status.trim().toUpperCase();
  return attentionStatusLabels[normalized]??status;
}

function cardComparison(cardId:string,current:number|null|undefined,previous:number|null|undefined){
  if(cardId==='factor'){
    if(!hasNumber(current)||!hasNumber(previous))return {direction:'unavailable',text:'Sin comparación disponible'} as const;
    const change=Number((current-previous).toFixed(2));
    return {direction:change===0?'same':change>0?'up':'down',text:`${change>0?'▲':change<0?'▼':'—'} ${Math.abs(change).toLocaleString('es-EC',{minimumFractionDigits:change===0?0:2,maximumFractionDigits:2})} FHE`} as const;
  }
  if(['idCoverage','icCoverage','lateRelief','consignas','route','rotation','critical'].includes(cardId)){
    if(!hasNumber(current)||!hasNumber(previous))return {direction:'unavailable',text:'Sin comparación disponible'} as const;
    const change=Math.round((current-previous)*10)/10;
    return {direction:change===0?'same':change>0?'up':'down',text:`${change>0?'▲':change<0?'▼':'—'} ${Math.abs(change).toFixed(1)} pp`} as const;
  }
  const result=dashboardComparison(current,previous);
  return result;
}
function cardComparisonTitle(cardId:string,current:number|null|undefined,previous:number|null|undefined){
  const values=`Actual: ${current??'sin datos'}; anterior: ${previous??'sin datos'}.`;
  if(['idCoverage','icCoverage','lateRelief','consignas','route','rotation','critical'].includes(cardId))return `Comparación de igual duración y alcance. ${values} Variación expresada en puntos porcentuales.`;
  if(cardId==='factor')return `Comparación de igual duración y alcance. ${values} Diferencia absoluta expresada en FHE.`;
  return `Comparación de igual duración y alcance. ${values} Variación relativa; si el período anterior es cero, se muestra el aumento absoluto y S/D para la variación relativa.`;
}

function attentionStatusTone(item:Pick<AttentionItem,'status'|'priority'>):AttentionTone{
  const status=item.status.trim().toUpperCase();
  const priority=item.priority.trim().toUpperCase();
  if(['CONFIRMED','APPROVED','FINALIZED','COMPLETED','RESOLVED','CLOSED'].includes(status))return 'success';
  if(priority==='CRITICAL'||['ESCALATED','OVERDUE','FAILED'].includes(status))return 'danger';
  return 'info';
}

function RiskTrendChart({points,mode,view}:{points:RiskTrendPoint[];view:'week'|'shift';mode:'risk'|'uncovered'}){
  const title=mode==='risk'?'Riesgo operacional':'Puestos sin cobertura';
  const maximum=mode==='risk'?100:Math.max(4,...points.map(point=>point.uncoveredPosts));
  const categories=points.map(point=>({key:point.date,label:point.label??dateLabel(shiftDate(point.date,0))}));
  const series=[{id:mode,label:title,color:1 as const,points:points.map(point=>({
    value:point.riskIndex==null?null:mode==='risk'?point.riskIndex:point.uncoveredPosts,
    text:mode==='risk'?`${point.label??dateLabel(shiftDate(point.date,0))}: índice 0/100`:`${point.label??dateLabel(shiftDate(point.date,0))}: ${point.uncoveredPosts} de ${point.scheduledPosts} puestos sin cobertura`
  }))}];
  return <LineChart title={title}
    conclusion={mode==='risk'?'Índice de riesgo operacional fijado en cero':`Puestos sin cobertura por ${view==='shift'?'turno':'semana'}`}
    categories={categories} series={series} formatTick={formatNumber} categoryHeader="Fecha"
    domain={[0,maximum]} includeZero height={188}/>;
}

function IndicatorTrendChart({title,current,previous,percent,view}:{title:string;current:number;previous:number;percent:boolean;view:'week'|'shift'}){
  const maximum=percent?100:Math.max(1,current,previous);
  const categories=[{key:'previous',label:view==='shift'?'Anterior':'Anterior'},{key:'current',label:view==='shift'?'Seleccionado':'Seleccionado'}];
  const series=[{id:'indicator',label:title,color:1 as const,points:[
    {value:previous,text:`Anterior: ${percent?`${previous.toFixed(1)}%`:formatNumber(previous)}`},
    {value:current,text:`Seleccionado: ${percent?`${current.toFixed(1)}%`:formatNumber(current)}`}
  ]}];
  return <LineChart title={title} conclusion={`${title} · período seleccionado frente al anterior`} categories={categories} series={series} formatTick={formatNumber} categoryHeader="Período" domain={[0,maximum]} includeZero height={188}/>;
}

function LateReliefHistogramChart({histogram}:{histogram:LateReliefHistogram}){
  const buckets=[
    {key:'b1',label:'(0,10]',value:histogram.from0to10},
    {key:'b2',label:'(10,20]',value:histogram.from10to20},
    {key:'b3',label:'(20,30]',value:histogram.from20to30},
    {key:'b4',label:'(30,60]',value:histogram.from30to60},
    {key:'b5',label:'60+',value:histogram.over60}
  ];
  const maximum=Math.max(1,...buckets.map(b=>b.value));
  const categories=buckets.map(b=>({key:b.key,label:b.label}));
  const series=[{id:'ht',label:'Relevos tardíos ejecutados',color:1 as const,
    points:buckets.map(b=>({value:b.value,text:`${b.label} min: ${b.value}`}))}];
  return <LineChart title="Histograma de minutos de retraso (HT)"
    conclusion={`Total de relevos tardíos ejecutados en el histograma: ${histogram.total}${histogram.tprMinutes!=null?` · TPR: ${histogram.tprMinutes.toFixed(1)} min`:''}`}
    categories={categories} series={series} formatTick={formatNumber} categoryHeader="Minutos de retraso"
    domain={[0,maximum]} includeZero height={188}/>;
}

const cardCatalog=[
  {id:'coverageGap',label:'Puestos sin cobertura',tone:'red',icon:ShieldAlert},
  {id:'idCoverage',label:'Puestos sin cobertura idónea',sub:'Índice de Desempeño',tone:'green',icon:UserCheck},
  {id:'icCoverage',label:'Puestos sin cobertura idónea',sub:'Índice de Compatibilidad',tone:'blue',icon:Settings},
  {id:'faltos',label:'Faltos registrados',tone:'blue',icon:UserX},
  {id:'lateRelief',label:'Relevos tardíos',tone:'orange',icon:Clock},
  {id:'consignas',label:'Incumplimiento de consignas',tone:'red',icon:ClipboardList},
  {id:'critical',label:'Incidentes críticos abiertos',tone:'red',icon:AlertTriangle},
  {id:'route',label:'Incumplimiento ruta de supervisión',tone:'orange',icon:Route},
  {id:'factor',label:'Factor hombre',tone:'blue',icon:Users},
  {id:'rotation',label:'Rotación de personal',tone:'purple',icon:UserRoundMinus},
  {id:'cx',label:'Experiencia del cliente',tone:'yellow',icon:Star},
  {id:'risk',label:'Índice de riesgo operacional',tone:'red',icon:Activity}
] as const;
const provinceAliases:Record<string,string>={
  'azuay':'AZU','bolivar':'BOL','canar':'CAN','carchi':'CAR','chimborazo':'CHI','cotopaxi':'COT',
  'el oro':'EOR','esmeraldas':'ESM','galapagos':'GAL','guayas':'GUA','imbabura':'IMB','loja':'LOJ',
  'los rios':'LRI','manabi':'MAN','morona santiago':'MOS','napo':'NAP','orellana':'ORE','pastaza':'PAS',
  'pichincha':'PIC','santa elena':'SEL','santo domingo de los tsachilas':'SDE','sucumbios':'SUC',
  'tungurahua':'TUN','zamora chinchipe':'ZCH'
};

const dashboardTitleByUser:Record<UatUser,string>={
  presidente:'Comando Nacional',ggeneral:'Comando Nacional',dlatam:'Comando LATAM',don:'Comando Nacional',dnacional:'Comando Nacional',
  dzonal:'Comando Zonal',jregional:'Comando Regional',coord:'Comando de Compañía',asistente:'Comando de Compañía',
  supervisor:'Comando de Supervisión',agente:'Comando de Puesto',cliente:'Comando Cliente',monitor:'Consola',
};

export default function Dashboard({onOpenAttention,onOpenEmployee}:{onOpenAttention?:(target:'Consola'|'Consignas'|'Novedades'|'Comunicación',id:string,companyId?:string)=>void;onOpenEmployee?:(employeeId:string)=>void}){
  const [attentionPage,setAttentionPage]=useState(0);
  const [attentionPageSize,setAttentionPageSize]=useState(PAGE_SIZE);
  const [weekStart,setWeekStart]=useState(()=>weekStartIso());
  const [view,setView]=useState<'week'|'shift'>('week');
  const [shiftStart,setShiftStart]=useState(()=>currentShiftStart());
  const [clock,setClock]=useState(()=>new Date());
  const timeSelection=useMemo<DashboardTimeSelection>(()=>view==='shift'?{view,shiftStart}:{view},[view,shiftStart]);
  const queryWeek=view==='shift'?currentWeekStart(new Date(shiftStart)):weekStart;
  const selectedWindow=useMemo(()=>dashboardWindow(weekStart,timeSelection),[weekStart,timeSelection]);
  const previousFrom=selectedWindow.from-(selectedWindow.to-selectedWindow.from);
  const previousQueryWeek=currentWeekStart(new Date(previousFrom));
  const previousSelection=useMemo<DashboardTimeSelection>(()=>view==='shift'?{view,shiftStart:new Date(previousFrom).toISOString()}:{view},[view,previousFrom]);
  const shiftOptions=useMemo(()=>coverageShiftOptions(clock),[clock]);

  useEffect(()=>{
    let timer:number,anchor=new Date();
    const refresh=()=>{
      window.clearTimeout(timer);
      const now=new Date(),oldShift=currentShiftStart(anchor),oldWeek=currentWeekStart(anchor);
      const currentShift=currentShiftStart(now),currentWeek=currentWeekStart(now);
      const options=coverageShiftOptions(now);
      setClock(now);
      setShiftStart(previous=>previous===oldShift||!options.some(option=>option.value===previous)?currentShift:previous);
      setWeekStart(previous=>previous===oldWeek?currentWeek:previous);
      anchor=now;
      const nextShift=Date.parse(currentShift)+SHIFT_MS;
      const nextWeek=dashboardWindow(currentWeek,{view:'week'}).to;
      timer=window.setTimeout(refresh,Math.min(nextShift,nextWeek)-now.getTime()+20);
    };
    refresh();
    window.addEventListener('focus',refresh);
    return()=>{window.clearTimeout(timer);window.removeEventListener('focus',refresh)};
  },[]);
  const [companyId,setCompanyId]=useState('');
  const [clientId,setClientId]=useState('');
  const [clientSearch,setClientSearch]=useState('');
  const [clientMenuOpen,setClientMenuOpen]=useState(false);
  const [activeCard,setActiveCard]=useState<(typeof cardCatalog)[number]['id']>('coverageGap');
  const [activeTrendMetric,setActiveTrendMetric]=useState<'FR'|'TPR'|'RT'|'HT'>('FR');
  const [pending,setPending]=useState<Set<DashboardField>>(()=>new Set(metricFields));
  const [loadErrors,setLoadErrors]=useState<Partial<Record<DashboardField,string>>>({});
  const [data,setData]=useState<DashboardData>({companies:[],rows:[],coverage:null,metrics:null,suitability:null,consignments:null,previousConsignments:null,supervisionRoute:null,previousSupervisionRoute:null,confirmedAbsences:null,criticalIncidents:null,rotation:null,humanFactor:null,previousHumanFactor:null,previousSuitability:null,previousAbsences:null,previousRotation:null,lateReliefHistogram:null,notifications:[],locations:[],provinces:[],errors:[]});


  const startRequests=useCallback((requests:DashboardRequest[])=>{
    let cancelled=false;
    const fields=new Set(requests.map(item=>item.field));
    setPending(previous=>new Set([...previous,...fields]));
    setLoadErrors(previous=>Object.fromEntries(Object.entries(previous).filter(([field])=>!fields.has(field as DashboardField))));
    // Defer requests so React StrictMode can cancel its discarded initial effect.
    const timer=window.setTimeout(()=>{
      requests.forEach(({field,request,message,valid})=>{
        void Promise.resolve().then(request).then(value=>{
          if(valid&&!valid(value))throw new Error(message);
          if(!cancelled)setData(previous=>({...previous,[field]:value}));
        }).catch(()=>{
          if(cancelled)return;
          setData(previous=>({...previous,[field]:metricFields.includes(field)?null:[]}));
          setLoadErrors(previous=>({...previous,[field]:message}));
        }).finally(()=>{
          if(!cancelled)setPending(previous=>{const next=new Set(previous);next.delete(field);return next});
        });
      });
    },NEXT_TASK_MS);
    return()=>{cancelled=true;window.clearTimeout(timer)};
  },[]);

  useEffect(()=>{
    let overviewPromise:ReturnType<typeof api.serviceOverview>|undefined;
    const overview=()=>overviewPromise??=api.serviceOverview();
    return startRequests([
      {field:'companies',request:()=>api.companies(0,100).then(value=>value.items??[]),message:'No se pudieron cargar las compañías.'},
      {field:'rows',request:()=>overview().then(value=>value.rows??[]),message:'No se pudo cargar el resumen de Servicios.'},
      {field:'provinces',request:()=>api.territory().then(value=>value.provinces??[]),message:'No se pudo cargar el catálogo territorial.'},
      {field:'locations',request:()=>api.dashboardPointLocations(),message:'No se pudieron cargar las ubicaciones de los puntos.'},
      {field:'notifications',request:()=>api.dashboardPendingCases().then(value=>value.items),message:'No se pudieron consultar las acciones pendientes.'}
    ]);
  },[startRequests]);

  useEffect(()=>startRequests([
    {field:'coverage',request:()=>api.dashboardOperationalCoverage(queryWeek,companyId,clientId,timeSelection),valid:hasCoverage,message:'No se pudo cargar la cobertura operativa seleccionada.'},
    {field:'suitability',request:()=>api.dashboardSuitability(queryWeek,companyId,clientId,timeSelection),valid:hasSuitability,message:'No se pudo cargar la idoneidad de ID e IC.'},
    {field:'previousSuitability',request:()=>api.dashboardSuitability(previousQueryWeek,companyId,clientId,previousSelection),valid:hasSuitability,message:'No se pudo cargar la idoneidad del período anterior.'},
    {field:'previousAbsences',request:()=>api.dashboardConfirmedAbsences(previousQueryWeek,companyId,clientId,previousSelection),valid:hasConfirmedAbsences,message:'No se pudieron cargar los faltos del período anterior.'},
    {field:'previousRotation',request:()=>api.dashboardPersonnelRotation(previousQueryWeek,companyId,clientId,undefined,previousSelection),valid:hasPersonnelRotation,message:'No se pudo cargar la rotación del período anterior.'},
    {field:'supervisionRoute',request:()=>api.dashboardSupervisionRouteCompliance(queryWeek,companyId,clientId,timeSelection),valid:hasSupervisionRouteCompliance,message:'No se pudo cargar el incumplimiento de rutas de supervisión.'},
    {field:'previousSupervisionRoute',request:()=>api.dashboardSupervisionRouteCompliance(previousQueryWeek,companyId,clientId,previousSelection),valid:hasSupervisionRouteCompliance,message:'No se pudo cargar el incumplimiento de rutas del período anterior.'},
    {field:'confirmedAbsences',request:()=>api.dashboardConfirmedAbsences(queryWeek,companyId,clientId,timeSelection),valid:hasConfirmedAbsences,message:'No se pudieron cargar las inasistencias confirmadas.'},
    {field:'criticalIncidents',request:()=>api.dashboardCriticalIncidents(queryWeek,companyId,clientId,timeSelection),valid:hasCriticalIncidents,message:'No se pudieron cargar los incidentes críticos.'},
    {field:'humanFactor',request:()=>api.dashboardHumanFactor(queryWeek,companyId,clientId,timeSelection),valid:hasHumanFactor,message:'No se pudo cargar el factor humano.'},
    {field:'previousHumanFactor',request:()=>api.dashboardHumanFactor(previousQueryWeek,companyId,clientId,previousSelection),valid:hasHumanFactor,message:'No se pudo cargar el factor humano del período anterior.'},
    {field:'rotation',request:()=>api.dashboardPersonnelRotation(queryWeek,companyId,clientId,undefined,timeSelection),valid:hasPersonnelRotation,message:'No se pudo cargar la rotación de personal.'}
  ]),[startRequests,queryWeek,companyId,clientId,timeSelection,previousQueryWeek,previousSelection]);

  useEffect(()=>{
    setAttentionPage(0);
    return startRequests([
    {field:'metrics',request:()=>api.dashboardMetrics(queryWeek,companyId,clientId,undefined,timeSelection),valid:hasMetrics,message:'No se pudieron cargar los indicadores de relevos.'},
    {field:'lateReliefHistogram',request:()=>api.dashboardLateReliefHistogram(queryWeek,companyId,clientId,undefined,timeSelection),valid:hasLateReliefHistogram,message:'No se pudo cargar el histograma de relevos tardíos.'},
      {field:'consignments',request:()=>api.dashboardConsignmentCompliance(queryWeek,companyId,clientId,undefined,timeSelection),valid:hasConsignmentCompliance,message:'No se pudo cargar el incumplimiento de consignas.'},
      {field:'previousConsignments',request:()=>api.dashboardConsignmentCompliance(previousQueryWeek,companyId,clientId,undefined,previousSelection),valid:hasConsignmentCompliance,message:'No se pudo cargar el incumplimiento de consignas anterior.'}
    ]);
  },[startRequests,queryWeek,companyId,clientId,timeSelection,previousQueryWeek,previousSelection]);
  const attentionLoading=pending.has('notifications');
  const errors=Object.entries(loadErrors).filter(([field])=>field!=='rotation'&&field!=='previousRotation').map(([,message])=>message);

  const clients=useMemo(()=>{
    const unique=new Map<string,{id:string;name:string}>();
    data.rows.forEach(row=>{if(row.clientId&&row.clientName)unique.set(row.clientId,{id:row.clientId,name:row.clientName})});
    return Array.from(unique.values()).sort((a,b)=>a.name.localeCompare(b.name,'es'));
  },[data.rows]);
  const visibleClients=useMemo(()=>clients.filter(client=>client.name.toLocaleLowerCase('es').includes(clientSearch.toLocaleLowerCase('es'))),[clients,clientSearch]);
  const selectedClient=clients.find(client=>client.id===clientId);
  const filteredRows=useMemo(()=>data.rows.filter(row=>(!companyId||row.companyId===companyId)&&(!clientId||row.clientId===clientId)),[data.rows,companyId,clientId]);
  const pointIds=useMemo(()=>new Set(filteredRows.map(row=>row.pointId)),[filteredRows]);
  const companyOptions=useMemo(()=>data.companies.filter(company=>!clientId||filteredRows.some(row=>row.companyId===company.id)),[data.companies,filteredRows,clientId]);
  const uncoveredPosts=data.coverage?.uncoveredPosts??null;
  const coveragePct=data.coverage?.coveragePct??null;
  const attentionRows=useMemo(()=>{
    const closedStatuses=new Set(['DRAFT','FINALIZED','APPROVED','DISCARDED','COMPLETED','RESOLVED','CLOSED']);
    const alerts:AttentionItem[]=data.notifications
      .filter(row=>row.destination!=='Comunicación'&&!closedStatuses.has(row.status.toUpperCase()))
      .map(row=>({id:row.id,target:row.destination,source:row.type,title:row.title,client:row.clientName,point:row.pointName,pointId:'',companyId:row.companyId,at:row.occurredAt,status:row.status,priority:row.priority}));
    return alerts.filter(row=>{
      if(!row.at)return false;
      const at=Date.parse(row.at);
      if(!Number.isFinite(at)||at<selectedWindow.from||at>=selectedWindow.to)return false;
      if(companyId&&row.companyId!==companyId&&!pointIds.has(row.pointId))return false;
      if(clientId&&row.client!==selectedClient?.name)return false;
      return true;
    }).sort((a,b)=>b.at.localeCompare(a.at));
  },[data.notifications,selectedWindow,companyId,clientId,pointIds,selectedClient]);
  const pagedAttention=useMemo(()=>pageSlice(attentionRows,attentionPage,attentionPageSize),[attentionRows,attentionPage,attentionPageSize]);
  const provinceCounts=useMemo<DashboardProvinceCount[]>(()=>{
    const provinceByName=new Map<string,Province>();
    data.provinces.forEach(province=>{provinceByName.set(normalize(province.name),province);provinceByName.set(normalize(province.code),province)});
    const byPoint=new Map(data.locations.map(point=>[point.id,point]));
    const counts=new Map<string,DashboardProvinceCount>();
    pointIds.forEach(id=>{
      const provinceName=byPoint.get(id)?.province?.trim();if(!provinceName)return;
      const normalized=normalize(provinceName);
      const province=provinceByName.get(normalized);
      const code=province?.code??provinceAliases[normalized];if(!code)return;
      const name=province?.name??provinceName;
      const current=counts.get(code)??{code,name,points:0,status:province?.status,geometryJson:province?.geometryJson};
      counts.set(code,{...current,points:current.points+1});
    });
    return Array.from(counts.values());
  },[data.locations,data.provinces,pointIds]);
  const today=data.metrics?dateFormatter('es-EC',{weekday:'long',day:'numeric',month:'long',year:'numeric',hour:'2-digit',minute:'2-digit',timeZone:'America/Guayaquil'}).format(new Date(data.metrics.calculatedAt)):'pendiente de cargar';
  const humanFactorBalance=data.humanFactor?.balance;
  const humanFactorLabel=humanFactorBalance==null?'Saldo':humanFactorBalance<0?'Déficit':humanFactorBalance>0?'Exceso':'Equilibrio';
  const humanFactorTone=humanFactorBalance!=null&&humanFactorBalance>0?'has-surplus':humanFactorBalance===0?'has-balance':'';
  const idEvaluable=hasPositiveNumber(data.suitability?.idEvaluatedPoints)&&hasNumber(data.suitability?.idGapPct);
  const icEvaluable=hasPositiveNumber(data.suitability?.icEvaluatedPoints)&&hasNumber(data.suitability?.icGapPct);
  const coverageEvaluable=hasPositiveNumber(data.coverage?.evaluatedPosts)&&hasNumber(uncoveredPosts);
  const absencesEvaluable=hasPositiveNumber(data.confirmedAbsences?.assignedAgentShifts)&&hasNumber(data.confirmedAbsences?.confirmedAbsences);
  const reliefsEvaluable=hasPositiveNumber(data.metrics?.requiredReliefs)&&hasNumber(data.metrics?.lateReliefPct);
  const consignmentsEvaluable=hasPositiveNumber(data.consignments?.expectedExecutions)&&hasNumber(data.consignments?.nonCompliancePct);
  const incidentsEvaluable=data.criticalIncidents?.available!==false&&hasPositiveNumber(data.criticalIncidents?.reportedCriticalIncidents)
    &&hasNumber(data.criticalIncidents?.openReportedCriticalIncidents??data.criticalIncidents?.unresolvedCriticalIncidents);
  // Incidentes críticos abiertos (%) = abiertos al corte / (saldo inicial + nuevos) × 100. Sin base, N/A.
  const criticalOpen=data.criticalIncidents?.openReportedCriticalIncidents??data.criticalIncidents?.unresolvedCriticalIncidents;
  const criticalPct=incidentsEvaluable&&hasNumber(criticalOpen)&&hasPositiveNumber(data.criticalIncidents?.reportedCriticalIncidents)
    ?Math.round(criticalOpen/data.criticalIncidents!.reportedCriticalIncidents*1000)/10:null;
  const previousCriticalPct=data.criticalIncidents?.previousAvailable===true&&hasNumber(data.criticalIncidents.previousOpenReportedCriticalIncidents)
    &&hasPositiveNumber(data.criticalIncidents.previousReportedCriticalIncidents)
    ?Math.round(data.criticalIncidents.previousOpenReportedCriticalIncidents/data.criticalIncidents.previousReportedCriticalIncidents*1000)/10:null;
  const routesEvaluable=hasPositiveNumber(data.supervisionRoute?.expectedPointVisits)&&hasNumber(data.supervisionRoute?.nonCompliancePct);
  const rotationEvaluable=hasPositiveNumber(data.rotation?.averagePersonnel)&&hasNumber(data.rotation?.rotationPct);
  const humanFactorEvaluable=!clientId&&data.humanFactor?.available===true
    &&hasNumber(data.humanFactor.requiredPersonnel)&&hasNumber(data.humanFactor.assignedPersonnel)
    &&hasNumber(data.humanFactor.balance)
    &&(data.humanFactor.requiredPersonnel!==0||data.humanFactor.assignedPersonnel!==0);
  const na='N/A';
  const metricValues:Record<(typeof cardCatalog)[number]['id'],{value:string;note:string;available:boolean}>={
    coverageGap:{value:coverageEvaluable?(uncoveredPosts??0).toLocaleString('es-EC'):na,note:coverageEvaluable?`${coveragePct??0}% de puestos cubiertos`:'Indicador no aplicable',available:coverageEvaluable},
    idCoverage:{value:idEvaluable?metricPercent(data.suitability?.idGapPct):na,note:idEvaluable?`${data.suitability!.pointsBelowIdMinimum} de ${data.suitability!.idEvaluatedPoints} puestos evaluados quedaron bajo el ID mínimo de su tier`:'Indicador no aplicable',available:idEvaluable},
    icCoverage:{value:icEvaluable?metricPercent(data.suitability?.icGapPct):na,note:icEvaluable?`${data.suitability!.pointsBelowFullCompatibility} de ${data.suitability!.icEvaluatedPoints} puestos evaluados quedaron bajo el IC mínimo del 100%`:'Indicador no aplicable',available:icEvaluable},
    faltos:{value:absencesEvaluable?data.confirmedAbsences!.confirmedAbsences.toLocaleString('es-EC'):na,note:absencesEvaluable?`Inasistencias efectivas confirmadas en Consola · tasa ${metricPercent(data.confirmedAbsences?.confirmedAbsenceRatePct)} (${data.confirmedAbsences!.confirmedAbsences} de ${data.confirmedAbsences!.assignedAgentShifts} agentes-turno)`:'Indicador no aplicable',available:absencesEvaluable},
    lateRelief:{value:reliefsEvaluable?metricPercent(data.metrics?.lateReliefPct):na,note:reliefsEvaluable?`${data.metrics!.lateReliefs} relevos tardíos · ${data.metrics!.requiredReliefs} relevos exigibles al corte`:'Indicador no aplicable',available:reliefsEvaluable},
    consignas:{value:consignmentsEvaluable?metricPercent(data.consignments?.nonCompliancePct):na,note:consignmentsEvaluable?`${data.consignments!.nonCompliant} de ${data.consignments!.expectedExecutions} ejecuciones`:'Indicador no aplicable',available:consignmentsEvaluable},
    critical:{value:incidentsEvaluable&&criticalPct!==null?metricPercent(criticalPct):na,note:incidentsEvaluable?`${data.criticalIncidents!.openReportedCriticalIncidents??data.criticalIncidents!.unresolvedCriticalIncidents} abiertos de ${data.criticalIncidents!.reportedCriticalIncidents} casos considerados al corte${twoShiftNote(data.criticalIncidents?.twoShiftReportedCriticalIncidents,data.criticalIncidents?.reportedCriticalIncidents,data.criticalIncidents?.twoShiftWindowFrom,data.criticalIncidents?.twoShiftWindowTo,false)}. ${CRITICAL_CONSOLE_NOTE}`:'Indicador no aplicable',available:incidentsEvaluable},
    route:{value:routesEvaluable?metricPercent(data.supervisionRoute?.nonCompliancePct):na,note:routesEvaluable?`${data.supervisionRoute!.missedPointVisits} de ${data.supervisionRoute!.expectedPointVisits} puntos de ruta sin visitar${twoShiftNote(data.supervisionRoute?.twoShiftNonCompliancePct,data.supervisionRoute?.nonCompliancePct,data.supervisionRoute?.twoShiftWindowFrom,data.supervisionRoute?.twoShiftWindowTo,true)}`:'Indicador no aplicable',available:routesEvaluable},
    factor:{value:humanFactorEvaluable?String(data.humanFactor!.balance):na,note:humanFactorEvaluable?'FHE de los puestos frente al personal NARE asignado a la compañía.':'Indicador no aplicable',available:humanFactorEvaluable},
    rotation:{value:rotationEvaluable?metricPercent(data.rotation?.rotationPct):na,note:rotationEvaluable?`${data.rotation!.totalDepartures} bajas: ${data.rotation!.resignations} renuncias, ${data.rotation!.dismissals} despidos, ${data.rotation!.closures} cierres y ${data.rotation!.otherDepartures} otras / dotación promedio ${data.rotation!.averagePersonnel.toLocaleString('es-EC',{maximumFractionDigits:2})}`:'Indicador no aplicable',available:rotationEvaluable},
    cx:{value:'—',note:'Sin evaluaciones',available:false},
    risk:{value:'—',note:'Sin regla de cálculo aprobada',available:false}
  };
  const coverageSpark=data.coverage?[data.coverage.previousUncoveredPosts,data.coverage.uncoveredPosts]:[];
  const periodComparisons:Partial<Record<(typeof cardCatalog)[number]['id'],{current:number|null|undefined;previous:number|null|undefined;field:DashboardField}>>={
    idCoverage:{current:data.suitability?.idGapPct,previous:data.previousSuitability?.idGapPct,field:'previousSuitability'},
    icCoverage:{current:data.suitability?.icGapPct,previous:data.previousSuitability?.icGapPct,field:'previousSuitability'},
    faltos:{current:data.confirmedAbsences?.confirmedAbsences,previous:data.previousAbsences?.confirmedAbsences,field:'previousAbsences'},
    lateRelief:{current:data.metrics?.lateReliefPct,previous:data.metrics?.previousLateReliefPct,field:'metrics'},
    consignas:{current:data.consignments?.nonCompliancePct,previous:data.previousConsignments?.nonCompliancePct,field:'previousConsignments'},
    critical:{current:data.criticalIncidents?.available===false?null:criticalPct,previous:previousCriticalPct,field:'criticalIncidents'},
    route:{current:data.supervisionRoute?.nonCompliancePct,previous:data.previousSupervisionRoute?.nonCompliancePct,field:'previousSupervisionRoute'},
    factor:{current:data.humanFactor?.requiredPersonnel,previous:data.previousHumanFactor?.requiredPersonnel,field:'previousHumanFactor'},
    rotation:{current:data.rotation?.rotationPct,previous:data.previousRotation?.rotationPct,field:'previousRotation'},
  };
  const previousStart=selectedWindow.from-(selectedWindow.to-selectedWindow.from);
  const coverageTrend=data.coverage?[
    {date:new Date(previousStart).toISOString(),label:view==='shift'?shiftLabel(new Date(previousStart).toISOString()):weekLabel(currentWeekStart(new Date(previousStart))),scheduledPosts:data.coverage.previousEvaluatedPosts,uncoveredPosts:data.coverage.previousUncoveredPosts,riskIndex:0},
    {date:new Date(selectedWindow.from).toISOString(),label:view==='shift'?shiftLabel(shiftStart):weekLabel(weekStart),scheduledPosts:data.coverage.evaluatedPosts,uncoveredPosts:data.coverage.uncoveredPosts,riskIndex:0}
  ]:null;
  const activePeriod=periodComparisons[activeCard];
  const activeTrend=metricValues[activeCard].available&&activePeriod&&hasNumber(activePeriod.current)&&hasNumber(activePeriod.previous)?{current:activePeriod.current,previous:activePeriod.previous,percent:['idCoverage','icCoverage','lateRelief','consignas','route','rotation'].includes(activeCard)}:null;
  const activeCardConfig=cardCatalog.find(card=>card.id===activeCard)!;
  const activeCardTitle=`${activeCardConfig.label}${'sub' in activeCardConfig?` — ${activeCardConfig.sub}`:''}`;
  const trendOptions=activeCard==='faltos'?(['FR','TPR'] as const):activeCard==='lateRelief'?(['RT','TPR','HT'] as const):null;
  const selectedTrendMetric=activeCard==='faltos'?(activeTrendMetric==='TPR'?'TPR':'FR'):activeCard==='lateRelief'?(activeTrendMetric==='TPR'||activeTrendMetric==='HT'?activeTrendMetric:'RT'):'FR';
  // Tabla del clic en Factor hombre: personal del mismo alcance (compañía) y % de 56 días del corte de Recurso Humano.
  const [factorTable,setFactorTable]=useState<FactorTableState>({status:'idle',factor:null,people:[],report:null,error:''});
  useEffect(()=>{
    if(activeCard!=='factor'||clientId)return;
    let active=true;
    setFactorTable(prev=>({...prev,status:'loading',error:''}));
    const sameCut=hrCutGuard();
    Promise.all([
      api.dashboardHumanFactorPersonnel(companyId),
      loadHrPeople(page=>api.humanResources(new URLSearchParams({weekStart:currentWeekStart(),...(companyId?{companyId}:{}),page:String(page),size:'500'} as Record<string,string>)),sameCut),
    ]).then(([factor,hr])=>{if(active)setFactorTable({status:'ready',factor,people:hr.people,report:hr.report,error:''})})
      .catch(e=>{if(active)setFactorTable(prev=>({...prev,status:'error',error:errorMessage(e,{fallback:'No se pudo cargar el personal del factor hombre.'})}))});
    return()=>{active=false};
  },[activeCard,companyId,clientId]);
  const factorView=useMemo(()=>factorTable.status==='ready'&&factorTable.factor?factorRows(factorTable.factor,factorTable.people):null,[factorTable]);
  const factorCompanyName=data.companies.find(company=>company.id===companyId)?.name??'';
  const selectCard=(cardId:(typeof cardCatalog)[number]['id'])=>{
    setActiveCard(cardId);
    if(cardId==='faltos')setActiveTrendMetric('FR');
    else if(cardId==='lateRelief')setActiveTrendMetric('RT');
  };
  const dateOptions=useMemo(()=>[-6,-5,-4,-3,-2,-1,0].map(offset=>{
    const value=weekStartIso(offset);
    return {value,label:`${offset===0?'Semana actual · ':''}${weekLabel(value)}`};
  }),[clock]);
  return <div className="dash-v6 cj-pilot dashboard-pilot">
    {errors.length>0&&<div className="dash-v6-error"><AlertTriangle size={16}/><span>{errors.join(' ')}</span></div>}
    <div className="dash-v6-heading">
      <div><h1 id="cj-page-title" tabIndex={-1}>{dashboardTitleByUser[getUser()]??'Comando Operacional'} · Seguridad Física</h1><p><Activity size={14}/>Actualizado {today}{selectedClient&&<span className="dash-v6-scope">Cliente: {selectedClient.name}</span>}</p></div>
      <div className="dash-v6-filters" role="group" aria-label="Filtros del Dashboard">
        <div className="dash-pilot-field"><span className="dash-pilot-label">Compañía</span><SearchableSelect className="dash-v6-searchable nov-field" value={companyId} title={companyOptions.find(company=>company.id===companyId)?.name??'Todas las compañías'} ariaLabel="Filtrar por compañía" onChange={setCompanyId} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas las compañías'},...companyOptions.map(company=>({value:company.id,label:company.name}))]}/></div>
        <div className="dash-pilot-field"><span className="dash-pilot-label">Cliente</span><div className="dash-v6-client-filter"><TextInput label="Buscar cliente" hideLabel startIcon={Search} value={clientSearch} placeholder="Buscar cliente" aria-expanded={clientMenuOpen} onFocus={()=>setClientMenuOpen(true)} onBlur={()=>window.setTimeout(()=>setClientMenuOpen(false),MENU_BLUR_CLOSE_MS)} onChange={event=>{setClientSearch(event.target.value);setClientId('');setCompanyId('');setClientMenuOpen(true)}} onKeyDown={event=>{if(event.key==='Escape')setClientMenuOpen(false)}} end={<>{clientSearch&&<button type="button" aria-label="Limpiar cliente" onMouseDown={event=>event.preventDefault()} onClick={()=>{setClientId('');setCompanyId('');setClientSearch('');setClientMenuOpen(false)}}><X size={14} aria-hidden="true"/></button>}<ChevronDown size={14} aria-hidden="true"/></>}/>{clientMenuOpen&&<div className="dash-v6-client-menu" role="listbox"><button type="button" role="option" aria-selected={!clientId} onMouseDown={event=>event.preventDefault()} onClick={()=>{setClientId('');setCompanyId('');setClientSearch('');setClientMenuOpen(false)}}>Todos los clientes</button>{visibleClients.map(client=><button type="button" role="option" aria-selected={clientId===client.id} key={client.id} onMouseDown={event=>event.preventDefault()} onClick={()=>{setClientId(client.id);setCompanyId('');setClientSearch(client.name);setClientMenuOpen(false)}}>{client.name}</button>)}{visibleClients.length===0&&<span>No hay clientes coincidentes</span>}</div>}</div></div>
        <div className="dash-pilot-field"><span className="dash-pilot-label">Vista</span><SearchableSelect className="nov-field" value={view} ariaLabel="Vista del dashboard" onChange={value=>{setView(value as 'week'|'shift');setClock(new Date());if(value==='shift')setShiftStart(currentShiftStart());else setWeekStart(currentWeekStart())}} showSearch={false} options={[{value:'week',label:'Semana'},{value:'shift',label:'Turno'}]}/></div>
        <div className="dash-pilot-field"><span className="dash-pilot-label">{view==='shift'?'Turno de cobertura':'Semana de cobertura'}</span><SearchableSelect className="nov-field" value={view==='shift'?shiftStart:weekStart} title={view==='shift'?shiftOptions.find(option=>option.value===shiftStart)?.label:dateOptions.find(option=>option.value===weekStart)?.label} ariaLabel={view==='shift'?'Turno de cobertura':'Semana de cobertura'} onChange={view==='shift'?setShiftStart:setWeekStart} showSearch={false} options={view==='shift'?shiftOptions:dateOptions}/></div>
      </div>
    </div>

    <div className="dash-pilot-kpis" aria-label="Indicadores operativos">
      {cardCatalog.map(card=>{const Icon=card.icon;const metric=metricValues[card.id];const field:DashboardField|null=({coverageGap:'coverage',idCoverage:'suitability',icCoverage:'suitability',faltos:'confirmedAbsences',lateRelief:'metrics',consignas:'consignments',critical:'criticalIncidents',route:'supervisionRoute',factor:'humanFactor',rotation:'rotation',cx:null,risk:null} as const)[card.id];const cardLoading=field!==null&&pending.has(field);const denominator=card.id==='coverageGap'?data.coverage?.evaluatedPosts:card.id==='idCoverage'?data.suitability?.idEvaluatedPoints:card.id==='icCoverage'?data.suitability?.icEvaluatedPoints:card.id==='faltos'?data.confirmedAbsences?.assignedAgentShifts:card.id==='lateRelief'?data.metrics?.requiredReliefs:card.id==='consignas'?data.consignments?.expectedExecutions:card.id==='critical'?(data.criticalIncidents?.available===false?null:data.criticalIncidents?.reportedCriticalIncidents):card.id==='route'?data.supervisionRoute?.expectedPointVisits:card.id==='rotation'?data.rotation?.averagePersonnel:null;const spark=card.id==='coverageGap'?coverageSpark:card.id==='idCoverage'?sparkPair(data.suitability?.idGapPct,data.previousSuitability?.idGapPct):card.id==='icCoverage'?sparkPair(data.suitability?.icGapPct,data.previousSuitability?.icGapPct):card.id==='faltos'?sparkPair(data.confirmedAbsences?.confirmedAbsences,data.previousAbsences?.confirmedAbsences):card.id==='lateRelief'?sparkPair(data.metrics?.lateReliefPct,data.metrics?.previousLateReliefPct):card.id==='consignas'?sparkPair(data.consignments?.nonCompliancePct,data.previousConsignments?.nonCompliancePct):card.id==='critical'?sparkPair(data.criticalIncidents?.available===false?null:criticalPct,previousCriticalPct):card.id==='route'?sparkPair(data.supervisionRoute?.nonCompliancePct,data.previousSupervisionRoute?.nonCompliancePct):[];const period=periodComparisons[card.id];const delta=period?cardComparison(card.id,period.current,period.previous):null;return <button type="button" key={card.id} data-kpi={card.id} title={`Clic para visualizar ${card.label.toLocaleLowerCase('es')}. ${metric.note}`} aria-pressed={activeCard===card.id} onClick={()=>selectCard(card.id)} className={`dash-v6-kpi kpi tone-${card.tone} ${activeCard===card.id?'selected':''} ${metric.available?'':'unavailable'}`}>
        <span className="dash-v6-kpi-mark kicon" aria-hidden="true"><Icon size={20}/></span>{metric.available&&hasNumber(denominator)&&<span className="dash-v6-kpi-denominator" aria-label={`${card.id==='rotation'?'Dotación promedio':card.id==='route'?'Puntos de ruta exigibles':'Total evaluado'}: ${denominator}`}>{denominator.toLocaleString('es-EC',{maximumFractionDigits:2})}</span>}
        <span className="dash-v6-kpi-copy kcontent"><span className="dash-v6-kpi-heading"><strong className="ktitle">{card.label}</strong>{'sub' in card&&<span className="dash-v6-kpi-sub ksub">{card.sub}</span>}</span>{card.id==='factor'?(clientId||(!humanFactorEvaluable&&!cardLoading))?<span className="dash-v6-factor-na">N/A — Indicador no aplicable</span>:cardLoading?<span className="dash-v6-factor-na">Cargando…</span>:<span className={`dash-v6-factor factor ${cardLoading||humanFactorBalance==null?'has-balance':humanFactorTone}`}><span>FHE:</span><b>{cardLoading?'…':data.humanFactor?.requiredPersonnel??'—'}</b><span>Personal asignado:</span><b>{cardLoading?'…':data.humanFactor?.assignedPersonnel??'—'}</b><span className="factor-status">{humanFactorLabel}:</span><b className="factor-status-value">{cardLoading?'…':humanFactorBalance==null?'—':Math.abs(humanFactorBalance)}</b></span>:!cardLoading&&metric.value==='N/A'?<><span className="dash-v6-kpi-value-row value-row"><b className="kvalue">N/A</b></span><small className="dash-v6-kpi-na">Indicador no aplicable</small></>:<span className="dash-v6-kpi-value-row value-row"><b className="kvalue">{cardLoading?'…':metric.value}</b>{!cardLoading&&spark.length>1&&<CardSparkline values={spark} color="currentColor"/>}</span>}{period&&delta&&metric.available&&<small className="dash-v6-kpi-delta delta dash-v6-kpi-comparison" title={cardComparisonTitle(card.id,period.current,period.previous)}>{cardLoading||pending.has(period.field)?'Comparando…':delta.direction==='unavailable'?<span className="dash-v6-comparison-badge trend-unavailable">{delta.text}</span>:<><span className={`dash-v6-comparison-badge trend-${card.id==='factor'?'same':delta.direction}`}>{delta.text}</span><span className="dash-v6-comparison-context">vs. período anterior</span></>}</small>}{!period&&metric.available&&card.id!=='idCoverage'&&card.id!=='icCoverage'&&card.id!=='faltos'&&card.id!=='factor'&&card.id!=='critical'&&card.id!=='risk'&&card.id!=='rotation'&&<small className="dash-v6-kpi-delta delta dash-v6-kpi-comparison" title={card.id==='coverageGap'?`Puestos sin cobertura: ${view==='shift'?'turno seleccionado frente al turno anterior':'semana seleccionada frente a la semana anterior'}.`:'Comparación histórica no disponible.'}>{card.id==='coverageGap'&&data.coverage?<><span className={`dash-v6-comparison-badge trend-${dashboardComparison(data.coverage.uncoveredPosts,data.coverage.previousUncoveredPosts).direction}`}>{comparison(data.coverage.uncoveredPosts,data.coverage.previousUncoveredPosts)}</span><span className="dash-v6-comparison-context">vs. {view==='shift'?'turno anterior':'semana anterior'}</span></>:<><span className="dash-v6-comparison-badge trend-unavailable">Sin comparación disponible</span><span className="dash-v6-comparison-context">vs. {view==='shift'?'turno anterior':'semana anterior'}</span></>}</small>}</span>
      </button>})}
    </div>

    <div className="dash-v6-lower">
      {activeCard==='factor'?<section className="dash-v6-panel dash-v6-attention">
        <div className="dash-v6-panel-title dash-v6-attention-title"><span className="attention-icon" aria-hidden="true"><Users size={20}/></span><h3>Personal bajo {FACTOR_UTILIZATION_LIMIT} % de utilización — Factor hombre</h3>{factorTable.status==='ready'&&factorView&&<b aria-label="Personas bajo el umbral">{factorView.rows.length}</b>}</div>
        <FactorPersonnelTable state={factorTable} rows={factorView} clientId={clientId} companyName={factorCompanyName} onOpenEmployee={onOpenEmployee}/>
      </section>:<section className="dash-v6-panel dash-v6-attention">
        <div className="dash-v6-panel-title dash-v6-attention-title"><span className="attention-icon" aria-hidden="true"><AlertTriangle size={20}/></span><h3>Atención requerida</h3><b aria-label="Acciones pendientes">{attentionLoading?'…':attentionRows.length}</b></div>
        <div className="dash-v6-table-wrap"><table aria-label="Atención requerida"><thead><tr><th scope="col">#</th><th scope="col">Origen</th><th scope="col">Caso pendiente</th><th scope="col">Cliente / Punto</th><th scope="col">Fecha</th><th scope="col">Estado</th><th scope="col">Detalle</th></tr></thead><tbody>
          {!attentionLoading&&pagedAttention.items.map((row,index)=><tr key={row.id}><td>{pagedAttention.from+index}</td><td title={row.source}>{row.source}</td><td><span className="dash-v6-clamp" title={row.title}>{row.title}</span></td><td><span className="dash-v6-clamp" title={[row.client,row.point].filter(Boolean).join(' · ')||undefined}>{[row.client,row.point].filter(Boolean).join(' · ')||'—'}</span></td><td>{new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',timeZone:'America/Guayaquil'}).format(new Date(row.at))}</td><td><span className={`dash-v6-state state-${attentionStatusTone(row)}`}>{attentionStatusLabel(row.status)}</span></td><td><button type="button" className="dash-v6-detail-link" onClick={()=>onOpenAttention?.(row.target,row.id,row.companyId)}>Ver <ChevronRight size={13} aria-hidden="true"/></button></td></tr>)}
          {!attentionLoading&&attentionRows.length===0&&<tr><td colSpan={7} className="dash-pilot-empty">No hay acciones pendientes de Consola o Consignas en el período y alcance seleccionados.</td></tr>}
          {attentionLoading&&<tr><td colSpan={7} className="dash-pilot-empty">Cargando acciones pendientes…</td></tr>}
        </tbody></table></div>
        <TablePagination total={attentionRows.length} page={pagedAttention.current} size={attentionPageSize} loading={attentionLoading} onChange={setAttentionPage} onSizeChange={size=>{setAttentionPageSize(size);setAttentionPage(0)}}/>
      </section>}

      <div className="dash-v6-side-stack">
        <section className="dash-v6-panel dash-v6-trend">
          <div className="dash-v6-panel-title">
            <span className="blue-icon"><Activity size={18}/></span>
            <div className="dash-v6-trend-heading"><h3>Tendencia — {activeCardTitle}</h3><small>{activeCard==='coverageGap'?(view==='shift'?'Turno seleccionado y anterior':'Semana seleccionada y anterior'):activeTrend?'Período seleccionado y anterior':'Histórico S/D'}</small></div>
            {trendOptions&&<div className="dash-v6-trend-options" role="group" aria-label="Métrica de tendencia">{trendOptions.map(option=><button type="button" key={option} aria-pressed={selectedTrendMetric===option} onClick={()=>setActiveTrendMetric(option)}>{option}</button>)}</div>}
          </div>
          {activeCard==='coverageGap'?(pending.has('coverage')?<div className="dash-v6-no-history">Cargando cobertura operacional…</div>:!coverageEvaluable?<div className="dash-v6-no-history"><strong>N/A — Indicador no aplicable</strong></div>:coverageTrend&&hasPositiveNumber(data.coverage!.previousEvaluatedPosts)?<RiskTrendChart points={coverageTrend} mode="uncovered" view={view}/>:<div className="dash-v6-no-history"><strong>Sin comparación disponible</strong></div>):activeCard==='faltos'&&selectedTrendMetric==='FR'?hasNumber(data.confirmedAbsences?.confirmedAbsences)&&hasNumber(data.previousAbsences?.confirmedAbsences)?<IndicatorTrendChart title="Faltos registrados (FR)" current={data.confirmedAbsences!.confirmedAbsences} previous={data.previousAbsences!.confirmedAbsences} percent={false} view={view}/>:<div className="dash-v6-no-history"><strong>{absencesEvaluable?'Sin comparación disponible':'N/A — Indicador no aplicable'}</strong></div>:activeCard==='lateRelief'&&selectedTrendMetric==='RT'?hasNumber(data.metrics?.lateReliefs)&&hasNumber(data.metrics?.previousLateReliefs)?<IndicatorTrendChart title="Relevos tardíos (RT)" current={data.metrics!.lateReliefs} previous={data.metrics!.previousLateReliefs} percent={false} view={view}/>:<div className="dash-v6-no-history"><strong>Sin comparación disponible</strong></div>:activeCard==='lateRelief'&&selectedTrendMetric==='HT'?(pending.has('lateReliefHistogram')?<div className="dash-v6-no-history">Cargando histograma…</div>:data.lateReliefHistogram&&data.lateReliefHistogram.total>0?<LateReliefHistogramChart histogram={data.lateReliefHistogram}/>:<div className="dash-v6-no-history"><strong>Sin relevos tardíos ejecutados en el período</strong></div>):activeCard==='faltos'&&selectedTrendMetric==='TPR'?(pending.has('confirmedAbsences')?<div className="dash-v6-no-history">Cargando TPR…</div>:data.confirmedAbsences?.tprMinutes!=null?<div className="dash-v6-no-history"><Activity size={24}/><strong>{data.confirmedAbsences.tprMinutes.toFixed(1)} min</strong><span>TPR — Promedio de los faltos del período: resueltos hasta el relevo del reemplazo y abiertos hasta el corte (fin de la ventana o ahora, lo que ocurra primero). Resueltos: {data.confirmedAbsences.resolvedCases??0} · Abiertos: {data.confirmedAbsences.openCases??0}. Datos desde el 30/11/2026.</span></div>:<div className="dash-v6-no-history"><strong>N/A — Sin faltos en el período</strong></div>):activeCard==='lateRelief'&&selectedTrendMetric==='TPR'?(pending.has('lateReliefHistogram')?<div className="dash-v6-no-history">Cargando TPR…</div>:data.lateReliefHistogram?.tprMinutes!=null?<div className="dash-v6-no-history"><Activity size={24}/><strong>{data.lateReliefHistogram.tprMinutes.toFixed(1)} min</strong><span>TPR — Tiempo Promedio de Resolución del caso de relevo tardío (apertura en T−10, resolución al Efectuado). Provisional, sobre {data.lateReliefHistogram.total} caso{data.lateReliefHistogram.total===1?'':'s'} resuelto{data.lateReliefHistogram.total===1?'':'s'}.</span></div>:<div className="dash-v6-no-history"><strong>N/A — Sin casos resueltos en el período</strong></div>):trendOptions?<div className="dash-v6-no-history"><strong>Sin datos para mostrar</strong></div>:activeTrend?<IndicatorTrendChart title={activeCardTitle} current={activeTrend.current} previous={activeTrend.previous} percent={activeTrend.percent} view={view}/>:<div className="dash-v6-no-history"><Activity size={24}/><strong>{metricValues[activeCard].value==='N/A'?'N/A — Indicador no aplicable':'S/D'}</strong>{metricValues[activeCard].available&&<span>Sin histórico para este indicador.</span>}</div>}
        </section>
        <section className="dash-v6-panel dash-v6-geography">
          <div className="dash-v6-panel-title"><span className="blue-icon"><MapPin size={18}/></span><div><h3>Mapa operacional por provincia</h3><small>{pointIds.size} punto{pointIds.size===1?'':'s'} en el alcance seleccionado</small></div></div>
          <DashboardProvinceMap provinces={provinceCounts} subdivisions={data.provinces as DashboardProvinceSubdivision[]}/>
        </section>
      </div>
    </div>
    <div className="dash-v6-footnote"><FileText size={14}/><span>Cobertura y relevos usan datos registrados del alcance seleccionado. Incidentes críticos cuentan reportes del período que siguen abiertos hasta ahora; sin historial verificable se informa la falta de comparación. Factor humano mantiene su corte actual. La cobertura idónea sin evaluaciones muestra «—»; el índice de riesgo queda sin valor hasta definir su regla.</span></div>
  </div>;
}
