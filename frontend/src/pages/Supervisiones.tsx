import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {AlertTriangle, Briefcase, Building2, CalendarDays, Camera, ChevronRight, CircleAlert, ClipboardCheck, ClipboardList, Eye, FileText, FilterX, Gavel, MapPin, MapPinned, MessageSquareText, Package, Search, ShieldCheck, Sparkles, Upload, UserCheck, UserRound} from 'lucide-react';
import {api} from '../api';
import FilterAccordion from '../components/FilterAccordion';
import {downloadCsv} from '../utils/exportCsv';
import {formatDateTime, formatNumber, toLocalDateKey} from '../lib/format';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import {DateInput} from '../ui/DateInput';
import SidePanel from '../ui/SidePanel';
import {RecordText, RecordView} from '../ui/RecordView';
import {RecordCard, RecordCardFields} from '../ui/RecordCard';
import {ExecutionSummaryCard} from './ExecutionSummaryCard';
import SearchableSelect from '../ui/SearchableSelect';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './Supervisiones.css';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import {errorMessage as describeError} from '../lib/errors';

type Level='LOW'|'MEDIUM'|'HIGH'|'VERY_HIGH';
type Row={id:string;capturedAt:string;companyId:string;companyName:string|null;pointId:string;pointName:string;clientName:string;postId:string;postCode:string;postName:string;
  supervisorEmployeeId:string;supervisorName:string;agentEmployeeId:string;agentName:string;vigilanceLevel:Level;cleanlinessLevel:Level;consignmentKnowledgeLevel:Level;situationalLevel:Level;inventoryOverallState:string;status:string};
type Detail={row:Row;supervisorComments:string|null;pointPostNotes:string|null;inventoryComments:string|null;consignmentVersion:number|null;consignmentSnapshot:string|null;hasPhoto:boolean;createdBy:string;createdAt:string;sanctionApplies:boolean;sanctionSeverity:'LOW'|'MEDIUM'|'HIGH'|null;sanctionDescription:string|null;sanctionImageCount:number;
  inventory:{assetId:string;description:string;observedState:string;comment:string|null}[];
  decisions:{noveltyId:string;noveltyType:string;title:string;severity:string|null;occurredAt:string|null;decision:string;decidedBy:string;decidedAt:string}[]};
type Option={id:string;name:string;parentId:string|null};
type Options={companies:Option[];points:Option[];posts:Option[];supervisors:Option[];agents:Option[]};
type Filters={companyId:string;pointId:string;postId:string;supervisorEmployeeId:string;agentEmployeeId:string;from:string;to:string};

const EXPORT_SIZE=200; // máximo que acepta el backend por página
const today=new Date();const monthAgo=new Date(today);monthAgo.setDate(monthAgo.getDate()-30);
const EMPTY_FILTERS:Filters={companyId:'',pointId:'',postId:'',supervisorEmployeeId:'',agentEmployeeId:'',from:toLocalDateKey(monthAgo),to:toLocalDateKey(today)};
const EMPTY_OPTIONS:Options={companies:[],points:[],posts:[],supervisors:[],agents:[]};
const LEVELS:Record<Level,string>={LOW:'Bajo',MEDIUM:'Medio',HIGH:'Alto',VERY_HIGH:'Muy alto'};
const INVENTORY:Record<string,string>={COMPLETE:'Completo',OBSERVATIONS:'Con observaciones',INCOMPLETE:'Incompleto',CRITICAL:'Crítico'};
const ITEM_STATES:Record<string,string>={GOOD:'Bueno',DAMAGED:'Dañado',MISSING:'Faltante',NOT_VERIFIED:'No verificado'};
const NOVELTY_TYPES:Record<string,string>={FINDING:'Hallazgo',VULNERABILITY:'Vulnerabilidad',INCIDENT:'Incidente'};
const inventoryClass=(s:string)=>s==='COMPLETE'?'approved':s==='OBSERVATIONS'?'pending':'critical';
const UUID_PATTERN=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const levelsOf=(r:Row):Level[]=>[r.vigilanceLevel,r.cleanlinessLevel,r.consignmentKnowledgeLevel,r.situationalLevel];
const errorText=(e:unknown,fallback:string)=>describeError(e,{fallback});

export default function Supervisiones(){
  const [options,setOptions]=useState<Options>(EMPTY_OPTIONS);
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [applied,setApplied]=useState<Filters>(EMPTY_FILTERS);
  const [dateReset,setDateReset]=useState(0);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const loadRevision=useRef(0);
  const [data,setData]=useState<{items:Row[];total:number}>({items:[],total:0});
  const [loading,setLoading]=useState(true);
  const [error,setError]=useState('');
  const [exportError,setExportError]=useState('');
  const [selected,setSelected]=useState<Row|null>(null);
  const detailTrigger=useRef<HTMLButtonElement|null>(null);
  const resultsHeading=useRef<HTMLHeadingElement>(null);

  useEffect(()=>{
    if(selected||!detailTrigger.current)return;
    const trigger=detailTrigger.current;
    detailTrigger.current=null;
    (trigger.isConnected?trigger:resultsHeading.current)?.focus();
  },[selected]);

  function openEvaluation(row:Row,trigger:HTMLButtonElement|null){
    detailTrigger.current=trigger;
    setSelected(row);
  }

  useEffect(()=>{api.supervisionFilters().then(setOptions).catch(()=>setOptions(EMPTY_OPTIONS))},[]);
  const load=useCallback(async(f:Filters,p:number)=>{
    const revision=++loadRevision.current;
    setLoading(true);
    setError('');
    try{
      const res=await api.supervisionEvaluations({...f,page:p,size:pageSize});
      if(revision!==loadRevision.current)return;
      const last=Math.max(0,Math.ceil(res.total/pageSize)-1);
      if(p>last){setPage(last);return}
      setData({items:res.items,total:res.total});
    }
    catch(e){if(revision===loadRevision.current){setData({items:[],total:0});setError(errorText(e,'No fue posible consultar las evaluaciones de supervisión.'))}}
    finally{if(revision===loadRevision.current)setLoading(false)}
  },[pageSize]);
  useEffect(()=>{void load(applied,page);return()=>{loadRevision.current++}},[load,applied,page]);

  const dateError=!filters.from||!filters.to?'Debe elegir una fecha inicio y una fecha fin.':filters.to<filters.from?'La fecha fin no puede ser menor que la fecha inicio.':'';
  const points=useMemo(()=>options.points.filter(x=>!filters.companyId||x.parentId===filters.companyId),[options.points,filters.companyId]);
  const posts=useMemo(()=>options.posts.filter(x=>x.parentId===filters.pointId),[options.posts,filters.pointId]);
  const metrics=useMemo(()=>({posts:new Set(data.items.map(x=>x.postId)).size,agents:new Set(data.items.map(x=>x.agentEmployeeId)).size,
    observations:data.items.filter(x=>x.inventoryOverallState==='OBSERVATIONS').length,
    critical:data.items.filter(x=>x.inventoryOverallState==='CRITICAL'||x.inventoryOverallState==='INCOMPLETE').length,
    low:data.items.filter(x=>levelsOf(x).includes('LOW')).length}),[data.items]);
  // Los indicadores de detalle se calculan sobre las filas cargadas: si hay más de una página, se aclara.
  const scopeDetail=data.total>data.items.length?'en esta página':'en los resultados';
  const [exporting,setExporting]=useState(false);

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function search(){if(dateError)return;setExportError('');setPage(0);setApplied({...filters})}
  function clear(){setExportError('');setFilters(EMPTY_FILTERS);setDateReset(value=>value+1);setPage(0);setApplied(EMPTY_FILTERS)}
  /** Exporta todas las evaluaciones de los filtros aplicados (no solo la página visible), en lotes de 200. */
  async function exportCsv(){
    setExporting(true);
    setExportError('');
    try{
      const all:Row[]=[];
      for(let p=0;;p++){const res=await api.supervisionEvaluations({...applied,page:p,size:EXPORT_SIZE});all.push(...res.items);if(!res.items.length||all.length>=res.total)break}
      const header=['Fecha / Hora','Compañía','Cliente','Punto','Código Puesto','Puesto','Supervisor','Agente','Vigilancia','Limpieza','Conocimiento de consigna','Situacional','Inventario'];
      const body=all.map(r=>[formatDateTime(r.capturedAt,{keepTimeTogether:false}),r.companyName??'',r.clientName,r.pointName,r.postCode,r.postName,r.supervisorName,r.agentName,
        LEVELS[r.vigilanceLevel]??r.vigilanceLevel,LEVELS[r.cleanlinessLevel]??r.cleanlinessLevel,LEVELS[r.consignmentKnowledgeLevel]??r.consignmentKnowledgeLevel,LEVELS[r.situationalLevel]??r.situationalLevel,
        INVENTORY[r.inventoryOverallState]??r.inventoryOverallState]);
      downloadCsv(`supervisiones_${applied.from}_${applied.to}.csv`,[header,...body]);
    }catch(e){setExportError(errorText(e,'No fue posible exportar las evaluaciones de supervisión.'))}
    finally{setExporting(false)}
  }

  const columns:DataTableColumn<Row>[]=[
    {id:'date',header:'Fecha / Hora',sortDirection:'descending',cell:row=>formatDateTime(row.capturedAt)},
    {id:'point',header:'Cliente / Punto',cell:row=><><strong>{row.clientName}</strong><small>{row.pointName}</small></>},
    {id:'post',header:'Puesto',cell:row=><><strong>{row.postCode}</strong><small>{row.postName}</small></>},
    {id:'supervisor',header:'Supervisor',cell:row=>row.supervisorName},
    {id:'agent',header:'Agente',cell:row=>row.agentName},
    {id:'vigilance',header:'Vigilancia',cell:row=><LevelChip level={row.vigilanceLevel}/>},
    {id:'cleanliness',header:'Limpieza',cell:row=><LevelChip level={row.cleanlinessLevel}/>},
    {id:'consignment',header:'Consigna',cell:row=><LevelChip level={row.consignmentKnowledgeLevel}/>},
    {id:'situational',header:'Situacional',cell:row=><LevelChip level={row.situationalLevel}/>},
    {id:'inventory',header:'Inventario',cell:row=><span className={`nov-status ${inventoryClass(row.inventoryOverallState)}`} data-inventory={row.inventoryOverallState}>
      {INVENTORY[row.inventoryOverallState]??row.inventoryOverallState}
    </span>},
    {id:'view',header:'Acción',cell:row=><button type="button" className="sup-view" aria-label={`Ver evaluación de ${row.postCode}`} aria-haspopup="dialog"
      aria-expanded={selected?.id===row.id} aria-controls={selected?.id===row.id?'sup-evaluation-detail':undefined}
      onClick={event=>openEvaluation(row,event.currentTarget)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>},
  ];

  return <div className="nov-page cj-pilot sup-page">
    <div className="nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Supervisiones</h1><p>Evaluaciones de Puesto registradas por los Supervisores desde SGI: Operador · Solo lectura</p></div><div className="nov-scope"><ShieldCheck size={16}/>Según el alcance territorial del usuario</div></div>

    <KpiGrid label="Indicadores de supervisiones">
      <KpiCard icon={ClipboardCheck} label="Evaluaciones" value={formatNumber(data.total)} detail="con los filtros aplicados" tone="info"/>
      <KpiCard icon={MapPinned} label="Puestos evaluados" value={formatNumber(metrics.posts)} detail={scopeDetail} tone="accent"/>
      <KpiCard icon={UserCheck} label="Agentes evaluados" value={formatNumber(metrics.agents)} detail={scopeDetail} tone="success"/>
      <KpiCard icon={ClipboardList} label="Inventario con observaciones" value={formatNumber(metrics.observations)} detail={scopeDetail} tone="warning"/>
      <KpiCard icon={AlertTriangle} label="Inventario incompleto o crítico" value={formatNumber(metrics.critical)} detail={scopeDetail} tone="danger"/>
      <KpiCard icon={CircleAlert} label="Con algún nivel bajo" value={formatNumber(metrics.low)} detail={scopeDetail} tone="danger"/>
    </KpiGrid>

    <section className="nov-main-card">
      <FilterAccordion id="sup-search-filters">
      <div className="cj-pilot__filters">
        <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.companyId} onChange={value=>setFilters(prev=>({...prev,companyId:value,pointId:'',postId:''}))} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas'},...options.companies.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.pointId} onChange={value=>setFilters(prev=>({...prev,pointId:value,postId:''}))} searchPlaceholder="Buscar punto…" options={[{value:'',label:'Todos'},...points.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.postId} onChange={value=>set('postId',value)} disabled={!filters.pointId} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.pointId?'Todos':'Seleccione punto primero'},...posts.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Supervisor"><SearchableSelect ariaLabel="Supervisor" value={filters.supervisorEmployeeId} onChange={value=>set('supervisorEmployeeId',value)} searchPlaceholder="Buscar supervisor…" options={[{value:'',label:'Todos'},...options.supervisors.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Agente"><SearchableSelect ariaLabel="Agente" value={filters.agentEmployeeId} onChange={value=>set('agentEmployeeId',value)} searchPlaceholder="Buscar agente…" options={[{value:'',label:'Todos'},...options.agents.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <DateInput key={`from-${dateReset}`} mode="date" label="Fecha inicio" value={filters.from||null} onValueChange={value=>set('from',value??'')}/>
        <DateInput key={`to-${dateReset}`} mode="date" label="Fecha fin" value={filters.to||null} onValueChange={value=>set('to',value??'')}/>
      </div>
      <div className="nov-rule-note"><CircleAlert size={15}/><span>Para filtrar por Puesto primero seleccione un Punto. Las fechas son obligatorias. Se muestran solo las evaluaciones de las compañías dentro de su alcance territorial.</span></div>
      {dateError&&<div className="nov-validation"><AlertTriangle size={16}/>{dateError}</div>}
      {exportError&&<div className="nov-validation" role="alert"><AlertTriangle size={16}/>{exportError}</div>}
      <div className="nov-actions"><button type="button" className="primary" disabled={!!dateError||loading} onClick={search}><Search size={16}/>Buscar</button><button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={()=>void exportCsv()} disabled={exporting||loading||!data.total}><Upload size={16}/>{exporting?'Exportando…':'Exportar'}</button></div>
      </FilterAccordion>

      <div className="nov-results-card">
        <div className="nov-results-head"><h3 ref={resultsHeading} tabIndex={-1}>Evaluaciones ({data.total})</h3><span>Ordenado por <strong>Fecha más reciente</strong></span></div>
        <DataTable caption="Evaluaciones de supervisión" className="sup-results-table" columns={columns}
          rows={data.items} getRowId={row=>row.id}
          onRowClick={(row,element)=>openEvaluation(row,element.querySelector<HTMLButtonElement>('.sup-view'))}
          loadingMessage={loading&&!data.items.length?'Consultando evaluaciones…':undefined}
          emptyMessage="No se encontraron evaluaciones con los filtros aplicados."
          error={error||undefined}
          onRetry={()=>{resultsHeading.current?.focus();void load(applied,page)}}/>
        <TablePagination total={data.total} page={page} onChange={setPage} size={pageSize} loading={loading} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
      </div>
    </section>

    {selected&&<EvaluationPanel key={selected.id} evaluation={selected} onClose={()=>setSelected(null)}/>}
  </div>
}

function EvaluationPanel({evaluation,onClose}:{evaluation:Row;onClose:()=>void}){
  const {id}=evaluation;
  const [detail,setDetail]=useState<Detail|null>(null);
  const [photo,setPhoto]=useState('');
  const [photoFailed,setPhotoFailed]=useState(false);
  const [sanctionImages,setSanctionImages]=useState<string[]|null>(null);
  const [error,setError]=useState('');
  useEffect(()=>{let url='';let live=true;const sanctionUrls:string[]=[];
    api.supervisionEvaluation(id).then(d=>{if(!live)return;setDetail(d);
      // Imágenes de la sanción en orden; una que falle no impide mostrar las demás.
      Promise.all(Array.from({length:d.sanctionImageCount??0},(_,i)=>api.supervisionSanctionImage(id,i+1).then(b=>{
        if(!live)return '';
        const u=URL.createObjectURL(b);sanctionUrls.push(u);return u;
      }).catch(()=>''))).then(urls=>{if(live)setSanctionImages(urls.filter(Boolean))});
      if(d.hasPhoto)api.supervisionPhoto(id).then(b=>{if(live){url=URL.createObjectURL(b);setPhoto(url)}}).catch(()=>{if(live){setPhotoFailed(true);setError('No fue posible cargar la foto del Agente.')}})})
      .catch(e=>live&&setError(errorText(e,'No fue posible cargar la evaluación.')));
    return ()=>{live=false;if(url)URL.revokeObjectURL(url);sanctionUrls.forEach(u=>URL.revokeObjectURL(u))}},[id]);
  const r=detail?.row;
  // created_by/decided_by guardan el usuario de IDENT del Supervisor (un UUID): se muestra su nombre.
  const person=(value:string)=>r&&detail&&value===detail.createdBy?r.supervisorName:UUID_PATTERN.test(value)?'Usuario de SGI Operador':value;
  const titleDateTime = formatDateTime(evaluation.capturedAt);
  return <SidePanel id="sup-evaluation-detail" mode="modal" size="lg" title={`Supervisión ${evaluation.postCode} · ${titleDateTime}`}
    description="Registro recibido desde SGI Operador · Solo lectura" onClose={onClose}>
    <RecordView className="sup-detail cj-record-cards">
      {error&&<div className="nov-modal-error" role="alert"><AlertTriangle size={15} aria-hidden="true"/>{error}</div>}
      {!detail&&!error&&<div className="nov-results-footer" role="status">Cargando evaluación…</div>}
      {r&&detail&&<>
        <ExecutionSummaryCard label="Datos de la supervisión" type="Supervisión" typeIcon={<ClipboardCheck size={18}/>} title={r.agentName}
          left={[
            {icon:Building2,label:'Cliente',value:r.clientName||'—'},
            {icon:MapPin,label:'Punto',value:r.pointName||'—'},
            {icon:UserCheck,label:'Supervisor',value:r.supervisorName||'—'},
            {icon:CalendarDays,label:'Fecha / Hora',value:titleDateTime},
          ]}
          right={[
            {icon:Briefcase,label:'Compañía',value:r.companyName??'—'},
            {icon:MapPin,label:'Puesto',value:`${r.postCode} · ${r.postName}`},
            {icon:UserRound,label:'Agente evaluado',value:r.agentName||'—'},
          ]}/>
        <RecordCard icon={ShieldCheck} title="Evaluación" count="5 criterios">
          <RecordCardFields items={[
            {label:'Vigilancia',value:<LevelChip level={r.vigilanceLevel}/>},
            {label:'Limpieza',value:<LevelChip level={r.cleanlinessLevel}/>},
            {label:'Conocimiento de consigna',value:<LevelChip level={r.consignmentKnowledgeLevel}/>},
            {label:'Situacional',value:<LevelChip level={r.situationalLevel}/>},
            {label:'Inventario',value:<span className={`nov-status ${inventoryClass(r.inventoryOverallState)}`}>{INVENTORY[r.inventoryOverallState]??r.inventoryOverallState}</span>},
          ]}/>
        </RecordCard>
        <RecordCard icon={Camera} title="Foto del Agente">
          <div className="sup-photo">{photo?<img src={photo} alt={`Foto de ${r.agentName}`}/>:<span><Camera size={26}/>{!detail.hasPhoto?'Sin foto':photoFailed?'Foto no disponible':'Cargando foto…'}</span>}</div>
        </RecordCard>
        <RecordCard icon={MessageSquareText} title="Comentarios del Supervisor"><CardText value={detail.supervisorComments} empty="Sin comentarios"/></RecordCard>
        <RecordCard icon={FileText} title="Notas del Punto / Puesto"><CardText value={detail.pointPostNotes} empty="Sin notas"/></RecordCard>
        <RecordCard icon={ClipboardList} title="Consigna vigente" count={detail.consignmentVersion?`Versión ${detail.consignmentVersion}`:undefined}><CardText value={detail.consignmentSnapshot} empty="Sin consigna registrada"/></RecordCard>

        <RecordCard icon={Package} title="Inventario revisado" count={`${detail.inventory.length} ${detail.inventory.length===1?'ítem':'ítems'}`}>
          {detail.inventoryComments&&<RecordText>{detail.inventoryComments}</RecordText>}
          {detail.inventory.length?<DataTable caption="Inventario revisado" className="nov-table"
            rows={detail.inventory} getRowId={x => x.assetId}
            emptyMessage="Sin ítems de inventario registrados."
            columns={[
              {id: "asset", header: "Activo", cell: x => x.description},
              {id: "status", header: "Estado", cell: x => <span className={`nov-status ${x.observedState==='GOOD'?'approved':x.observedState==='NOT_VERIFIED'?'discarded':'pending'}`}>{ITEM_STATES[x.observedState]??x.observedState}</span>},
              {id: "comment", header: "Comentario", cell: x => x.comment||'—'}
            ]}/>:<span className="cj-record-card-note">Sin ítems de inventario registrados.</span>}
        </RecordCard>

        <RecordCard icon={Search} title="Novedades del Agente revisadas" count={`${detail.decisions.length} ${detail.decisions.length===1?'novedad':'novedades'}`}>
          {detail.decisions.length?
            <DataTable caption="Novedades del agente revisadas" className="nov-table sup-decisions-table"
              rows={detail.decisions} getRowId={x => x.noveltyId}
              emptyMessage="El Supervisor no revisó novedades del Agente en esta evaluación."
              columns={[
                {id: "title", header: "Novedad", cell: x => <><strong>{x.title}</strong>{x.occurredAt&&<small>{formatDateTime(x.occurredAt)}</small>}</>},
                {id: "type", header: "Tipo", cell: x => NOVELTY_TYPES[x.noveltyType]??x.noveltyType},
                {id: "decision", header: "Decisión", cell: x => <span className={`nov-status ${x.decision==='CONFIRMED'?'approved':'discarded'}`}>{x.decision==='CONFIRMED'?'Confirmada':'Descartada'}</span>},
                {id: "actor", header: "Decidida por", cell: x => <><strong>{person(x.decidedBy)}</strong><small>{formatDateTime(x.decidedAt)}</small></>}
              ]}/>
          :<span className="cj-record-card-note">El Supervisor no revisó novedades del Agente en esta evaluación.</span>}
        </RecordCard>
        <RecordCard icon={Gavel} title="Sanción">
          <RecordCardFields items={[
            {label:'¿Aplica una sanción?',value:detail.sanctionApplies?'Sí':'No'},
            ...(detail.sanctionApplies?[{label:'Criticidad',value:detail.sanctionSeverity?{LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'}[detail.sanctionSeverity]:'No registrada'}]:[]),
          ]}/>
          {detail.sanctionApplies&&detail.sanctionDescription&&<RecordText>{detail.sanctionDescription}</RecordText>}
          {detail.sanctionApplies&&detail.sanctionImageCount>0&&<div className="sup-sanction-images">{sanctionImages===null?<span className="sup-note">Cargando imágenes…</span>:sanctionImages.length?sanctionImages.map((u,i)=><img key={u} src={u} alt={`Imagen ${i+1} de la sanción`}/>):<span className="sup-note">Imágenes no disponibles</span>}</div>}
        </RecordCard>
        <p className="cj-record-card-note">Registrada por {person(detail.createdBy)} el {formatDateTime(detail.createdAt)}.</p>
      </>}
    </RecordView>
  </SidePanel>
}

function ReadOnlyDetail({label,value,empty}:{label:string;value?:string|null;empty:string}){
  return <section className="sup-readonly-field"><h4>{label}</h4><p className={value?.trim()?'sup-readonly-copy':'sup-readonly-copy empty'}>{value?.trim()||empty}</p></section>
}

function CardText({value,empty}:{value?:string|null;empty:string}){return value?.trim()?<RecordText>{value}</RecordText>:<span className="cj-record-card-note">{empty}</span>}
function LevelChip({level}:{level:Level}){return <span className={`sup-level ${level.toLowerCase()}`}>{LEVELS[level]??level}</span>}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}
