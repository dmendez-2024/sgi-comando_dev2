import {MENU_BLUR_CLOSE_MS, NEXT_TASK_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import {useCallback,useEffect,useMemo,useState} from 'react';
import {Activity,AlertTriangle,ChevronDown,FileText,MapPin,Search,ShieldAlert,UserCheck,Settings,UserX,Clock,ClipboardList,Route,Users,UserRoundMinus,Star} from 'lucide-react';
import {api,getUser,type OperationalNotification,type UatUser} from '../api';
import {formatNumber,formatPercent} from '../lib/format';
import {DashboardProvinceMap,type DashboardProvinceCount,type DashboardProvinceSubdivision} from './Territory';
import SearchableSelect from '../components/SearchableSelect';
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
type Coverage={weekStart:string;uncoveredPoints:number;evaluatedPoints:number;uncoveredShifts:number;evaluatedShifts:number;coveragePct:number|null;previousUncoveredPoints:number;previousEvaluatedPoints:number};
type PointLocation={id:string;province?:string;city?:string};
type Province={code:string;name:string;status?:string;geometryJson?:string;coreSubdivisionId?:string;coreDatasetVersion?:string};
type DashboardMetrics={calculatedAt:string;idAverage:number|null;icAverage:number|null;idSamples:number;icSamples:number;lateReliefs:number;recordedReliefs:number;reliefsOverThreeHours:number;previousLateReliefs:number};
type Suitability={pointsBelowIdMinimum:number;idEvaluatedPoints:number;idGapPct:number|null;pointsBelowFullCompatibility:number;icEvaluatedPoints:number;icGapPct:number|null};
type ConsignmentAttention={pointId:string;clientName:string;pointName:string;date:string;nonCompliant:number};
type ConsignmentCompliance={nonCompliant:number;activeConsignments:number;expectedExecutions:number;nonCompliancePct:number|null;attention?:ConsignmentAttention[]};
type SupervisionRouteCompliance={nonCompliantRoutes:number;evaluatedRoutes:number;nonCompliancePct:number|null};
type MissedReliefs={missedShifts:number;assignedShifts:number};
type CriticalIncidents={reportedCriticalIncidents:number};
type PersonnelRotation={resignations:number;dismissals:number;pointClosureExclusions:number;totalPersonnel:number;rotationPct:number|null};
type AttentionItem={id:string;target:'Consola'|'Consignas'|'Novedades'|'Comunicación';source:string;title:string;client:string;point:string;at:string;status:string;pointId:string;companyId?:string};
type RiskTrendPoint={date:string;scheduledPoints:number;uncoveredPoints:number;riskIndex:number|null};
type DashboardData={companies:Company[];rows:ServiceRow[];coverage:Coverage|null;metrics:DashboardMetrics|null;suitability:Suitability|null;consignments:ConsignmentCompliance|null;supervisionRoute:SupervisionRouteCompliance|null;missedReliefs:MissedReliefs|null;criticalIncidents:CriticalIncidents|null;rotation:PersonnelRotation|null;notifications:OperationalNotification[];locations:PointLocation[];provinces:Province[];errors:string[]};
type DashboardField=Exclude<keyof DashboardData,'errors'>;
type DashboardRequest={field:DashboardField;request:()=>Promise<unknown>;message:string;valid?:(value:any)=>boolean};
const metricFields:DashboardField[]=['coverage','metrics','suitability','consignments','supervisionRoute','missedReliefs','criticalIncidents','rotation'];

function hasNumber(value:unknown):value is number{return typeof value==='number'&&Number.isFinite(value)}
function hasMetrics(value:unknown):value is DashboardMetrics{return typeof value==='object'&&value!==null&&typeof (value as Partial<DashboardMetrics>).calculatedAt==='string'&&hasNumber((value as Partial<DashboardMetrics>).lateReliefs)&&hasNumber((value as Partial<DashboardMetrics>).recordedReliefs)&&hasNumber((value as Partial<DashboardMetrics>).reliefsOverThreeHours)&&hasNumber((value as Partial<DashboardMetrics>).previousLateReliefs)}
function hasCoverage(value:unknown):value is Coverage{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<Coverage>).uncoveredPoints)&&hasNumber((value as Partial<Coverage>).previousUncoveredPoints)}
function comparison(current:number,previous:number){if(previous===0)return current===0?'0%':`+${formatNumber(current)}`;const change=Math.round((current-previous)*1000/previous)/10;return `${change>0?'+':''}${formatPercent(change)}`}
function hasSuitability(value:unknown):value is Suitability{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<Suitability>).pointsBelowIdMinimum)&&hasNumber((value as Partial<Suitability>).idEvaluatedPoints)&&hasNumber((value as Partial<Suitability>).pointsBelowFullCompatibility)&&hasNumber((value as Partial<Suitability>).icEvaluatedPoints)}
function hasConsignmentCompliance(value:unknown):value is ConsignmentCompliance{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<ConsignmentCompliance>).nonCompliant)&&hasNumber((value as Partial<ConsignmentCompliance>).expectedExecutions)}
function hasSupervisionRouteCompliance(value:unknown):value is SupervisionRouteCompliance{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<SupervisionRouteCompliance>).nonCompliantRoutes)&&hasNumber((value as Partial<SupervisionRouteCompliance>).evaluatedRoutes)}
function hasMissedReliefs(value:unknown):value is MissedReliefs{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<MissedReliefs>).missedShifts)&&hasNumber((value as Partial<MissedReliefs>).assignedShifts)}
function hasCriticalIncidents(value:unknown):value is CriticalIncidents{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<CriticalIncidents>).reportedCriticalIncidents)}
function hasPersonnelRotation(value:unknown):value is PersonnelRotation{return typeof value==='object'&&value!==null&&hasNumber((value as Partial<PersonnelRotation>).resignations)&&hasNumber((value as Partial<PersonnelRotation>).dismissals)&&hasNumber((value as Partial<PersonnelRotation>).totalPersonnel)}
function metricPercent(value:number|null|undefined){return hasNumber(value)?formatPercent(value):'0'}

function CardSparkline({values,color}:{values:number[];color:string}){
  const hasHistory=values.length>=2;
  const series=hasHistory?values:[0,0];
  const min=Math.min(...series),span=Math.max(1,Math.max(...series)-min);
  const path=series.map((value,index)=>`${index?'L':'M'}${(index*70/(series.length-1)).toFixed(1)} ${(25-(value-min)*19/span).toFixed(1)}`).join(' ');
  const label=hasHistory?'Tendencia histórica':'Sin histórico disponible: línea en 0 por defecto';
  return <svg className="dash-v6-kpi-spark spark" viewBox="0 0 72 32" role="img" aria-label={label}><title>{label}</title><path d={path} stroke={color}/></svg>;
}

function dateAtLocalNoon(value:Date){return new Date(value.getFullYear(),value.getMonth(),value.getDate(),12)}
function weekStartIso(offset=0){
  const date=dateAtLocalNoon(new Date());
  const mondayOffset=(date.getDay()+6)%7;
  date.setDate(date.getDate()-mondayOffset+offset*7);
  return `${date.getFullYear()}-${String(date.getMonth()+1).padStart(2,'0')}-${String(date.getDate()).padStart(2,'0')}`;
}
function shiftDate(value:string,days:number){const [year,month,day]=value.split('-').map(Number);const date=new Date(year,month-1,day,12);date.setDate(date.getDate()+days);return date}
function dateLabel(date:Date){return new Intl.DateTimeFormat('es-EC',{day:'numeric',month:'short'}).format(date)}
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

function RiskTrendChart({points,mode}:{points:RiskTrendPoint[];mode:'risk'|'uncovered'}){
  const left=40,right=590,top=24,bottom=158;
  const labelStep=Math.max(1,Math.ceil((points.length-1)/4));
  const markerStep=Math.max(1,Math.ceil(points.length/30));
  const maximum=mode==='risk'?100:Math.max(4,...points.map(point=>point.uncoveredPoints));
  const ticks=mode==='risk'?[0,25,50,75,100]:[0,.25,.5,.75,1].map(fraction=>Math.round(maximum*fraction));
  const plotted=points.map((point,index)=>({
    ...point,
    x:left+(right-left)*index/Math.max(1,points.length-1),
    y:point.riskIndex==null?null:bottom-(bottom-top)*(mode==='risk'?point.riskIndex:point.uncoveredPoints)/maximum
  }));
  const path=plotted.map((point,index)=>point.y==null?'':`${index===0||plotted[index-1].y==null?'M':'L'}${point.x.toFixed(1)} ${point.y.toFixed(1)}`).filter(Boolean).join(' ');
  return <div className="dash-v6-line-chart">
    <div className="dash-v6-line-legend"><i/>{mode==='risk'?'Riesgo operacional':'Puntos sin cobertura'}</div>
    <svg viewBox="0 0 610 188" role="img" aria-label={mode==='risk'?'Índice de riesgo operacional fijado en cero':'Puntos sin cobertura por semana'}>
      {ticks.map((value,index)=>{
        const y=bottom-(bottom-top)*index/4;
        return <g key={index}><line className="dash-v6-line-grid" x1={left} x2={right} y1={y} y2={y}/><text className="dash-v6-line-tick" x={left-10} y={y+3} textAnchor="end">{value}</text></g>;
      })}
      <line className="dash-v6-line-axis" x1={left} x2={left} y1={top} y2={bottom}/>
      <line className="dash-v6-line-axis" x1={left} x2={right} y1={bottom} y2={bottom}/>
      <text className="dash-v6-line-unit" transform="translate(10 102) rotate(-90)">{mode==='risk'?'/ 100':'puntos'}</text>
      <path className="dash-v6-line-path" d={path}/>
      {plotted.map((point,index)=>point.y==null||index%markerStep!==0&&index!==plotted.length-1?null:<circle className="dash-v6-line-point" key={point.date} cx={point.x} cy={point.y} r={index===plotted.length-1?3:2.5}>
        <title>{mode==='risk'?`${dateLabel(shiftDate(point.date,0))}: índice 0/100`:`Semana del ${dateLabel(shiftDate(point.date,0))}: ${point.uncoveredPoints} de ${point.scheduledPoints} puntos sin cobertura`}</title>
      </circle>)}
      {plotted.map((point,index)=>index%labelStep!==0&&index!==plotted.length-1?null:<text className="dash-v6-line-date" key={point.date} x={point.x} y={177} textAnchor={index===0?'start':index===plotted.length-1?'end':'middle'}>{dateLabel(shiftDate(point.date,0))}</text>)}
    </svg>
  </div>;
}

const cardCatalog=[
  {id:'coverageGap',label:'Puntos sin cobertura',tone:'red',icon:ShieldAlert},
  {id:'nonIdealPerformance',label:'Puntos sin cobertura idónea',sub:'Índice de Desempeño',tone:'green',icon:UserCheck},
  {id:'nonIdealCompat',label:'Puntos sin cobertura idónea',sub:'Índice de Compatibilidad',tone:'blue',icon:Settings},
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
  presidente:'Dashboard Nacional',ggeneral:'Dashboard Nacional',dlatam:'Dashboard LATAM',don:'Dashboard Nacional',dnacional:'Dashboard Nacional',
  dzonal:'Dashboard Zonal',jregional:'Dashboard Regional',coord:'Dashboard de Compañía',asistente:'Dashboard de Compañía',
  supervisor:'Dashboard de Supervisión',agente:'Dashboard de Puesto',cliente:'Dashboard Cliente',monitor:'Consola',
};

export default function Dashboard({onOpenAttention}:{onOpenAttention?:(target:'Consola'|'Consignas'|'Novedades'|'Comunicación',id:string,companyId?:string)=>void}){
  const [attentionPage,setAttentionPage]=useState(0);
  const [attentionPageSize,setAttentionPageSize]=useState(PAGE_SIZE);
  const [weekStart,setWeekStart]=useState(()=>weekStartIso());
  const [period,setPeriod]=useState<'7d'|'30d'|'6m'>('30d');
  const [companyId,setCompanyId]=useState('');
  const [clientId,setClientId]=useState('');
  const [clientSearch,setClientSearch]=useState('');
  const [clientMenuOpen,setClientMenuOpen]=useState(false);
  const [activeCard,setActiveCard]=useState<(typeof cardCatalog)[number]['id']>('coverageGap');
  const [pending,setPending]=useState<Set<DashboardField>>(()=>new Set(metricFields));
  const [loadErrors,setLoadErrors]=useState<Partial<Record<DashboardField,string>>>({});
  const [data,setData]=useState<DashboardData>({companies:[],rows:[],coverage:null,metrics:null,suitability:null,consignments:null,supervisionRoute:null,missedReliefs:null,criticalIncidents:null,rotation:null,notifications:[],locations:[],provinces:[],errors:[]});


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
    {field:'coverage',request:()=>api.dashboardOperationalCoverage(weekStart,companyId,clientId),valid:hasCoverage,message:'No se pudo cargar la cobertura operativa de la semana.'},
    {field:'suitability',request:()=>api.dashboardSuitability(weekStart,companyId,clientId),valid:hasSuitability,message:'No se pudo cargar la idoneidad de ID e IC.'},
    {field:'supervisionRoute',request:()=>api.dashboardSupervisionRouteCompliance(weekStart,companyId,clientId),valid:hasSupervisionRouteCompliance,message:'No se pudo cargar el incumplimiento de rutas de supervisión.'},
    {field:'missedReliefs',request:()=>api.dashboardMissedReliefs(weekStart,companyId,clientId),valid:hasMissedReliefs,message:'No se pudieron cargar los relevos no realizados.'},
    {field:'criticalIncidents',request:()=>api.dashboardCriticalIncidents(weekStart,companyId,clientId),valid:hasCriticalIncidents,message:'No se pudieron cargar los incidentes críticos.'},
    {field:'rotation',request:()=>api.dashboardPersonnelRotation(weekStart,companyId,clientId,period),valid:hasPersonnelRotation,message:'No se pudo cargar la rotación de personal.'}
  ]),[startRequests,weekStart,companyId,clientId,period]);

  useEffect(()=>{
    setAttentionPage(0);
    return startRequests([
    {field:'metrics',request:()=>api.dashboardMetrics(weekStart,companyId,clientId,period),valid:hasMetrics,message:'No se pudieron cargar los indicadores de relevos.'},
      {field:'consignments',request:()=>api.dashboardConsignmentCompliance(weekStart,companyId,clientId,period),valid:hasConsignmentCompliance,message:'No se pudo cargar el incumplimiento de consignas.'}
    ]);
  },[startRequests,weekStart,companyId,clientId,period]);
  const attentionLoading=pending.has('notifications');
  const errors=Object.values(loadErrors);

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
  const uncoveredPoints=data.coverage?.uncoveredPoints??null;
  const coveragePct=data.coverage?.coveragePct??null;
  const attentionRows=useMemo(()=>{
    const closedStatuses=new Set(['DRAFT','FINALIZED','APPROVED','DISCARDED','COMPLETED','RESOLVED','CLOSED']);
    const alerts:AttentionItem[]=data.notifications.filter(row=>!closedStatuses.has(row.status.toUpperCase())).map(row=>({id:row.id,target:row.destination,source:row.type,title:row.title,client:row.clientName,point:row.pointName,pointId:'',companyId:row.companyId,at:row.occurredAt,status:row.status}));
    const end=shiftDate(weekStart,6),today=dateAtLocalNoon(new Date());if(end>today)end.setTime(today.getTime());
    const start=new Date(end);if(period==='7d')start.setDate(start.getDate()-6);else if(period==='30d')start.setDate(start.getDate()-29);else{start.setMonth(start.getMonth()-6);start.setDate(start.getDate()+1)}
    const from=start.toISOString().slice(0,10),to=end.toISOString().slice(0,10);
    return alerts.filter(row=>{
      if(!row.at)return false;
      const date=new Intl.DateTimeFormat('en-CA',{timeZone:'America/Guayaquil',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date(row.at));
      if(date<from||date>to)return false;
      if(companyId&&row.companyId!==companyId&&!pointIds.has(row.pointId))return false;
      if(clientId&&row.client!==selectedClient?.name)return false;
      return true;
    }).sort((a,b)=>b.at.localeCompare(a.at));
  },[data.notifications,weekStart,period,companyId,clientId,pointIds]);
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
  const today=data.metrics?new Intl.DateTimeFormat('es-EC',{weekday:'long',day:'numeric',month:'long',year:'numeric',hour:'2-digit',minute:'2-digit',timeZone:'America/Guayaquil'}).format(new Date(data.metrics.calculatedAt)):'pendiente de cargar';
  const metricValues:Record<(typeof cardCatalog)[number]['id'],{value:string;note:string;available:boolean}>={
    coverageGap:{value:uncoveredPoints==null?'0':formatNumber(uncoveredPoints),note:coveragePct==null?'Sin turnos terminados':`${formatPercent(coveragePct)} de cobertura`,available:uncoveredPoints!=null},
    nonIdealPerformance:{value:metricPercent(data.suitability?.idGapPct),note:data.suitability?.idEvaluatedPoints?`${formatNumber(data.suitability.pointsBelowIdMinimum)} de ${formatNumber(data.suitability.idEvaluatedPoints)} puntos`:'Sin ID evaluado',available:hasNumber(data.suitability?.idGapPct)},
    nonIdealCompat:{value:metricPercent(data.suitability?.icGapPct),note:data.suitability?.icEvaluatedPoints?`${formatNumber(data.suitability.pointsBelowFullCompatibility)} de ${formatNumber(data.suitability.icEvaluatedPoints)} puntos`:'Sin IC evaluado',available:hasNumber(data.suitability?.icGapPct)},
    faltos:{value:data.missedReliefs?.assignedShifts?formatNumber(data.missedReliefs.missedShifts):'0',note:data.missedReliefs?.assignedShifts?`${formatNumber(data.missedReliefs.missedShifts)} de ${formatNumber(data.missedReliefs.assignedShifts)} relevos`:'Sin turnos terminados',available:!!data.missedReliefs?.assignedShifts},
    lateRelief:{value:data.metrics?formatNumber(data.metrics.lateReliefs):'0',note:data.metrics?`${formatNumber(data.metrics.reliefsOverThreeHours)} >3 h · ${formatNumber(data.metrics.recordedReliefs)} registrados`:'Sin relevos',available:data.metrics!=null},
    consignas:{value:metricPercent(data.consignments?.nonCompliancePct),note:data.consignments?.expectedExecutions?`${formatNumber(data.consignments.nonCompliant)} de ${formatNumber(data.consignments.expectedExecutions)} ejecuciones`:'Sin ejecuciones previstas',available:hasNumber(data.consignments?.nonCompliancePct)},
    critical:{value:data.criticalIncidents?formatNumber(data.criticalIncidents.reportedCriticalIncidents):'0',note:'Críticos sin cierre',available:data.criticalIncidents!=null},
    route:{value:metricPercent(data.supervisionRoute?.nonCompliancePct),note:data.supervisionRoute?.evaluatedRoutes?`${formatNumber(data.supervisionRoute.nonCompliantRoutes)} de ${formatNumber(data.supervisionRoute.evaluatedRoutes)} rutas`:'Sin rutas previstas',available:hasNumber(data.supervisionRoute?.nonCompliancePct)},
    factor:{value:'0',note:'Sin dotación',available:false},
    rotation:{value:metricPercent(data.rotation?.rotationPct),note:data.rotation?`${formatNumber(data.rotation.resignations)} renuncias + ${formatNumber(data.rotation.dismissals)} despidos / ${formatNumber(data.rotation.totalPersonnel)} personal`:'Sin bajas clasificadas',available:data.rotation!=null},
    cx:{value:'0',note:'Sin evaluaciones',available:false},
    risk:{value:'—',note:'Sin regla de cálculo aprobada',available:false}
  };
  const coverageSpark=data.coverage?[data.coverage.previousUncoveredPoints,data.coverage.uncoveredPoints]:[];
  const coverageTrend=data.coverage?[{date:shiftDate(weekStart,-7).toISOString().slice(0,10),scheduledPoints:data.coverage.previousEvaluatedPoints,uncoveredPoints:data.coverage.previousUncoveredPoints,riskIndex:0},{date:weekStart,scheduledPoints:data.coverage.evaluatedPoints,uncoveredPoints:data.coverage.uncoveredPoints,riskIndex:0}]:null;
  const activeCardConfig=cardCatalog.find(card=>card.id===activeCard)!;
  const activeCardTitle=`${activeCardConfig.label}${'sub' in activeCardConfig?` — ${activeCardConfig.sub}`:''}`;
  const dateOptions=useMemo(()=>[-4,-3,-2,-1,0,1,2,3,4].map(offset=>{
    const value=weekStartIso(offset);
    return {value,label:`${offset===0?'Semana actual · ':''}${weekLabel(value)}`};
  }),[]);
  return <div className="dash-v6 cj-pilot dashboard-pilot">
    {errors.length>0&&<div className="dash-v6-error"><AlertTriangle size={16}/><span>{errors.join(' ')}</span></div>}
    <div className="dash-v6-heading">
      <div><h1 id="cj-page-title" tabIndex={-1}>{dashboardTitleByUser[getUser()]??'Dashboard Operacional'} · Seguridad Física</h1><p><Activity size={14}/>Actualizado {today}{selectedClient&&<span className="dash-v6-scope">Cliente: {selectedClient.name}</span>}</p></div>
      <div className="dash-v6-filters" role="group" aria-label="Filtros del Dashboard">
        <div className="dash-pilot-field"><span className="dash-pilot-label">Cliente</span><div className="dash-v6-client-filter"><span className="sr-only">Buscar cliente</span><Search size={16}/><input value={clientSearch} placeholder="Buscar cliente" aria-label="Buscar cliente" aria-expanded={clientMenuOpen} onFocus={()=>setClientMenuOpen(true)} onBlur={()=>window.setTimeout(()=>setClientMenuOpen(false),MENU_BLUR_CLOSE_MS)} onChange={event=>{setClientSearch(event.target.value);setClientId('');setCompanyId('');setClientMenuOpen(true)}} onKeyDown={event=>{if(event.key==='Escape')setClientMenuOpen(false)}}/>{clientSearch&&<button type="button" aria-label="Limpiar cliente" onMouseDown={event=>event.preventDefault()} onClick={()=>{setClientId('');setCompanyId('');setClientSearch('');setClientMenuOpen(false)}}>×</button>}<ChevronDown size={14} aria-hidden="true"/>{clientMenuOpen&&<div className="dash-v6-client-menu" role="listbox"><button type="button" role="option" aria-selected={!clientId} onMouseDown={event=>event.preventDefault()} onClick={()=>{setClientId('');setCompanyId('');setClientSearch('');setClientMenuOpen(false)}}>Todos los clientes</button>{visibleClients.map(client=><button type="button" role="option" aria-selected={clientId===client.id} key={client.id} onMouseDown={event=>event.preventDefault()} onClick={()=>{setClientId(client.id);setCompanyId('');setClientSearch(client.name);setClientMenuOpen(false)}}>{client.name}</button>)}{visibleClients.length===0&&<span>No hay clientes coincidentes</span>}</div>}</div></div>
        <div className="dash-pilot-field"><span className="dash-pilot-label">Compañía</span><SearchableSelect className="dash-v6-searchable nov-field" value={companyId} title={companyOptions.find(company=>company.id===companyId)?.name??'Todas las compañías'} ariaLabel="Filtrar por compañía" onChange={setCompanyId} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas las compañías'},...companyOptions.map(company=>({value:company.id,label:company.name}))]}/></div>
        <div className="dash-pilot-field"><span className="dash-pilot-label">Semana de cobertura</span><SearchableSelect className="nov-field" value={weekStart} title={dateOptions.find(option=>option.value===weekStart)?.label} ariaLabel="Semana de cobertura" onChange={setWeekStart} showSearch={false} options={dateOptions}/></div>
        <div className="dash-pilot-field"><span className="dash-pilot-label">Período</span><SearchableSelect className="nov-field" value={period} ariaLabel="Período de tendencia, consignas y relevos" onChange={value=>setPeriod(value as '7d'|'30d'|'6m')} showSearch={false} options={[{value:'7d',label:'Últimos 7 días'},{value:'30d',label:'Últimos 30 días'},{value:'6m',label:'Últimos 6 meses'}]}/></div>
      </div>
    </div>

    <div className="dash-pilot-kpis" aria-label="Indicadores operativos">
      {cardCatalog.map(card=>{const Icon=card.icon;const metric=metricValues[card.id];const field:DashboardField|null=({coverageGap:'coverage',nonIdealPerformance:'suitability',nonIdealCompat:'suitability',faltos:'missedReliefs',lateRelief:'metrics',consignas:'consignments',critical:'criticalIncidents',route:'supervisionRoute',factor:null,rotation:'rotation',cx:null,risk:null} as const)[card.id];const cardLoading=field!==null&&pending.has(field);const spark=card.id==='coverageGap'?coverageSpark:[];return <button type="button" key={card.id} data-kpi={card.id} title={`Clic para visualizar ${card.label.toLocaleLowerCase('es')}. ${metric.note}`} aria-pressed={activeCard===card.id} onClick={()=>setActiveCard(card.id)} className={`dash-v6-kpi kpi tone-${card.tone} ${activeCard===card.id?'selected':''} ${metric.available?'':'unavailable'}`}>
        <span className="dash-v6-kpi-mark kicon" aria-hidden="true"><Icon size={20}/></span>
        <span className="dash-v6-kpi-copy kcontent"><span className="dash-v6-kpi-heading"><strong className="ktitle">{card.label}</strong>{'sub' in card&&<span className="dash-v6-kpi-sub ksub">{card.sub}</span>}</span>{card.id==='factor'?<span className="dash-v6-factor factor"><span>FHT:</span><b>0</b><span>Disponible:</span><b>0</b><span>Exceso:</span><b>0</b></span>:<span className="dash-v6-kpi-value-row value-row"><b className="kvalue">{cardLoading?'…':metric.value}</b>{!cardLoading&&card.id!=='risk'&&<CardSparkline values={spark} color="currentColor"/>}</span>}{card.id==='coverageGap'&&!cardLoading&&<small className="dash-v6-kpi-coverage">{metric.note}</small>}{card.id!=='critical'&&card.id!=='risk'&&card.id!=='rotation'&&<small className="dash-v6-kpi-delta delta dash-v6-kpi-comparison" title={card.id==='coverageGap'?'Puntos sin cobertura: semana seleccionada frente a la semana anterior.':card.id==='lateRelief'?'Relevos tardíos: rango seleccionado frente al rango anterior de igual duración.':'Comparación histórica no disponible.'}>{card.id==='coverageGap'&&data.coverage?comparison(data.coverage.uncoveredPoints,data.coverage.previousUncoveredPoints):card.id==='lateRelief'&&data.metrics?comparison(data.metrics.lateReliefs,data.metrics.previousLateReliefs):'0%'} <span>vs. {card.id==='coverageGap'?'semana anterior':'período anterior'}</span></small>}</span>
      </button>})}
    </div>

    <div className="dash-v6-lower">
      <section className="dash-v6-panel dash-v6-attention">
        <div className="dash-v6-panel-title dash-v6-attention-title"><span className="attention-icon" aria-hidden="true"><AlertTriangle size={20}/></span><h3>Atención requerida</h3><b aria-label="Acciones pendientes">{attentionLoading?'…':attentionRows.length}</b></div>
        <div className="dash-v6-table-wrap"><DataTable caption="Atención requerida"
          rows={pagedAttention.items} getRowId={row => row.id}
          emptyMessage="No hay acciones pendientes de Consola o Consignas en el período y alcance seleccionados."
          loadingMessage={attentionLoading?'Cargando acciones pendientes…':undefined}
          columns={[
            {id: "number", header: "#", cell: (row, index) => pagedAttention.from+index},
            {id: "origin", header: "Origen", cell: row => row.source},
            {id: "title", header: "Caso pendiente", cell: row => row.title},
            {id: "location", header: "Cliente / Punto", cell: row => [row.client,row.point].filter(Boolean).join(' · ')||'—'},
            {id: "date", header: "Fecha", cell: row => new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',timeZone:'America/Guayaquil'}).format(new Date(row.at))},
            {id: "status", header: "Estado", cell: row => <span className="dash-v6-state state-pending_assignment">{attentionStatusLabel(row.status)}</span>},
            {id: "view", header: "Detalle", cell: row => <button type="button" className="dash-v6-detail-link" onClick={()=>onOpenAttention?.(row.target,row.id)}>Ver</button>}
          ]}/></div>
        <TablePagination total={attentionRows.length} page={pagedAttention.current} size={attentionPageSize} loading={attentionLoading} onChange={setAttentionPage} onSizeChange={size=>{setAttentionPageSize(size);setAttentionPage(0)}}/>
      </section>

      <div className="dash-v6-side-stack">
        <section className="dash-v6-panel dash-v6-trend">
          <div className="dash-v6-panel-title"><span className="blue-icon"><Activity size={18}/></span><div><h3>Tendencia — {activeCardTitle}</h3><small>{activeCard==='coverageGap'?'Semana seleccionada y anterior':'Histórico S/D'}</small></div></div>
          {activeCard==='coverageGap'?(pending.has('coverage')?<div className="dash-v6-no-history">Cargando cobertura operacional…</div>:coverageTrend&&(data.coverage!.evaluatedPoints>0||data.coverage!.previousEvaluatedPoints>0)?<RiskTrendChart points={coverageTrend} mode="uncovered"/>:<div className="dash-v6-no-history">Sin turnos terminados en ambas semanas.</div>):<div className="dash-v6-no-history"><Activity size={24}/><strong>S/D</strong><span>Sin histórico para este indicador.</span></div>}
        </section>
        <section className="dash-v6-panel dash-v6-geography">
          <div className="dash-v6-panel-title"><span className="blue-icon"><MapPin size={18}/></span><div><h3>Mapa operacional por provincia</h3><small>{pointIds.size} punto{pointIds.size===1?'':'s'} en el alcance seleccionado</small></div></div>
          <DashboardProvinceMap provinces={provinceCounts} subdivisions={data.provinces as DashboardProvinceSubdivision[]}/>
        </section>
      </div>
    </div>
    <div className="dash-v6-footnote"><FileText size={14}/><span>Cobertura y relevos usan datos registrados del alcance seleccionado. Los indicadores sin datos muestran 0; el índice de riesgo queda sin valor hasta definir su regla.</span></div>
  </div>;
}
