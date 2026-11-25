import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {AlertTriangle, Camera, ChevronRight, CircleAlert, ClipboardCheck, ClipboardList, FilterX, MapPinned, Search, ShieldCheck, Upload, UserCheck} from 'lucide-react';
import {api} from '../api';
import FilterAccordion from '../components/FilterAccordion';
import {downloadCsv} from '../utils/exportCsv';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import SidePanel from '../ui/SidePanel';
import SearchableSelect from '../components/SearchableSelect';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './Supervisiones.css';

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
const localDate=(d:Date)=>`${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`;
const EMPTY_FILTERS:Filters={companyId:'',pointId:'',postId:'',supervisorEmployeeId:'',agentEmployeeId:'',from:localDate(monthAgo),to:localDate(today)};
const EMPTY_OPTIONS:Options={companies:[],points:[],posts:[],supervisors:[],agents:[]};
const LEVELS:Record<Level,string>={LOW:'Bajo',MEDIUM:'Medio',HIGH:'Alto',VERY_HIGH:'Muy alto'};
const INVENTORY:Record<string,string>={COMPLETE:'Completo',OBSERVATIONS:'Con observaciones',INCOMPLETE:'Incompleto',CRITICAL:'Crítico'};
const ITEM_STATES:Record<string,string>={GOOD:'Bueno',DAMAGED:'Dañado',MISSING:'Faltante',NOT_VERIFIED:'No verificado'};
const NOVELTY_TYPES:Record<string,string>={FINDING:'Hallazgo',VULNERABILITY:'Vulnerabilidad',INCIDENT:'Incidente'};
const inventoryClass=(s:string)=>s==='COMPLETE'?'approved':s==='OBSERVATIONS'?'pending':'critical';
const formatDateTime=(value:string)=>new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value));
const UUID_PATTERN=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const levelsOf=(r:Row):Level[]=>[r.vigilanceLevel,r.cleanlinessLevel,r.consignmentKnowledgeLevel,r.situationalLevel];
const errorText=(e:unknown,fallback:string)=>e instanceof Error&&e.message?`${fallback} (${e.message.slice(0,160)})`:fallback;

export default function Supervisiones(){
  const [options,setOptions]=useState<Options>(EMPTY_OPTIONS);
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [applied,setApplied]=useState<Filters>(EMPTY_FILTERS);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const loadRevision=useRef(0);
  const [data,setData]=useState<{items:Row[];total:number}>({items:[],total:0});
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState('');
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
    try{
      const res=await api.supervisionEvaluations({...f,page:p,size:pageSize});
      if(revision!==loadRevision.current)return;
      const last=Math.max(0,Math.ceil(res.total/pageSize)-1);
      if(p>last){setPage(last);return}
      setData({items:res.items,total:res.total});setError('');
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
  function search(){if(dateError)return;setPage(0);setApplied({...filters})}
  function clear(){setFilters(EMPTY_FILTERS);setPage(0);setApplied(EMPTY_FILTERS)}
  /** Exporta todas las evaluaciones de los filtros aplicados (no solo la página visible), en lotes de 200. */
  async function exportCsv(){
    setExporting(true);
    try{
      const all:Row[]=[];
      for(let p=0;;p++){const res=await api.supervisionEvaluations({...applied,page:p,size:EXPORT_SIZE});all.push(...res.items);if(!res.items.length||all.length>=res.total)break}
      const header=['Fecha / Hora','Compañía','Cliente','Punto','Código Puesto','Puesto','Supervisor','Agente','Vigilancia','Limpieza','Conocimiento de consigna','Situacional','Inventario'];
      const body=all.map(r=>[formatDateTime(r.capturedAt),r.companyName??'',r.clientName,r.pointName,r.postCode,r.postName,r.supervisorName,r.agentName,
        LEVELS[r.vigilanceLevel]??r.vigilanceLevel,LEVELS[r.cleanlinessLevel]??r.cleanlinessLevel,LEVELS[r.consignmentKnowledgeLevel]??r.consignmentKnowledgeLevel,LEVELS[r.situationalLevel]??r.situationalLevel,
        INVENTORY[r.inventoryOverallState]??r.inventoryOverallState]);
      downloadCsv(`supervisiones_${applied.from}_${applied.to}.csv`,[header,...body]);
      setError('');
    }catch(e){setError(errorText(e,'No fue posible exportar las evaluaciones de supervisión.'))}
    finally{setExporting(false)}
  }

  return <div className="nov-page cj-pilot sup-page">
    <div className="nov-topbar"><div><div className="page-backline">Operaciones / Supervisiones</div><h2>Supervisiones</h2><p>Evaluaciones de Puesto registradas por los Supervisores desde SGI: Operador · Solo lectura</p></div><div className="nov-scope"><ShieldCheck size={16}/>Según el alcance territorial del usuario</div></div>

    <div className="cj-pilot__kpis">
      <Metric icon={<ClipboardCheck size={21}/>} label="Evaluaciones" detail="con los filtros aplicados" value={data.total} tone="blue"/>
      <Metric icon={<MapPinned size={21}/>} label="Puestos evaluados" detail={scopeDetail} value={metrics.posts} tone="teal"/>
      <Metric icon={<UserCheck size={21}/>} label="Agentes evaluados" detail={scopeDetail} value={metrics.agents} tone="green"/>
      <Metric icon={<ClipboardList size={21}/>} label="Inventario con observaciones" detail={scopeDetail} value={metrics.observations} tone="amber"/>
      <Metric icon={<AlertTriangle size={21}/>} label="Inventario incompleto o crítico" detail={scopeDetail} value={metrics.critical} tone="red"/>
      <Metric icon={<CircleAlert size={21}/>} label="Con algún nivel bajo" detail={scopeDetail} value={metrics.low} tone="red"/>
    </div>

    <section className="nov-main-card">
      <FilterAccordion id="sup-search-filters">
      <div className="cj-pilot__filters">
        <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.companyId} onChange={value=>setFilters(prev=>({...prev,companyId:value,pointId:'',postId:''}))} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas'},...options.companies.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.pointId} onChange={value=>setFilters(prev=>({...prev,pointId:value,postId:''}))} searchPlaceholder="Buscar punto…" options={[{value:'',label:'Todos'},...points.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.postId} onChange={value=>set('postId',value)} disabled={!filters.pointId} searchPlaceholder="Buscar puesto…" options={[{value:'',label:filters.pointId?'Todos':'Seleccione punto primero'},...posts.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Supervisor"><SearchableSelect ariaLabel="Supervisor" value={filters.supervisorEmployeeId} onChange={value=>set('supervisorEmployeeId',value)} searchPlaceholder="Buscar supervisor…" options={[{value:'',label:'Todos'},...options.supervisors.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Agente"><SearchableSelect ariaLabel="Agente" value={filters.agentEmployeeId} onChange={value=>set('agentEmployeeId',value)} searchPlaceholder="Buscar agente…" options={[{value:'',label:'Todos'},...options.agents.map(x=>({value:x.id,label:x.name}))]}/></Field>
        <Field label="Fecha inicio"><input type="date" value={filters.from} onChange={e=>set('from',e.target.value)}/></Field>
        <Field label="Fecha fin"><input type="date" value={filters.to} onChange={e=>set('to',e.target.value)}/></Field>
      </div>
      <div className="nov-rule-note"><CircleAlert size={15}/><span>Para filtrar por Puesto primero seleccione un Punto. Las fechas son obligatorias. Se muestran solo las evaluaciones de las compañías dentro de su alcance territorial.</span></div>
      {dateError&&<div className="nov-validation"><AlertTriangle size={16}/>{dateError}</div>}
      {error&&<div className="nov-validation"><AlertTriangle size={16}/>{error}</div>}
      <div className="nov-actions"><button type="button" className="primary" disabled={!!dateError||loading} onClick={search}><Search size={16}/>Buscar</button><button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={()=>void exportCsv()} disabled={exporting||loading||!data.total}><Upload size={16}/>{exporting?'Exportando…':'Exportar'}</button></div>
      </FilterAccordion>

      <div className="nov-results-card">
        <div className="nov-results-head"><h3 ref={resultsHeading} tabIndex={-1}>Evaluaciones ({data.total})</h3><span>Ordenado por <strong>Fecha más reciente</strong></span></div>
        <div className="nov-table-wrap"><table className="nov-table"><caption className="sr-only">Evaluaciones de supervisión</caption><thead><tr><th>Fecha / Hora</th><th>Cliente / Punto</th><th>Puesto</th><th>Supervisor</th><th>Agente</th><th>Vigilancia</th><th>Limpieza</th><th>Consigna</th><th>Situacional</th><th>Inventario</th><th></th></tr></thead><tbody>
          {data.items.map(row=><tr key={row.id} className={row.inventoryOverallState==='CRITICAL'?'critical':''}
            onClick={event=>openEvaluation(row,event.currentTarget.querySelector<HTMLButtonElement>('button'))}>
            <td>{formatDateTime(row.capturedAt)}</td><td><strong>{row.clientName}</strong><small>{row.pointName}</small></td><td><strong>{row.postCode}</strong><small>{row.postName}</small></td>
            <td>{row.supervisorName}</td><td>{row.agentName}</td>
            <td><LevelChip level={row.vigilanceLevel}/></td><td><LevelChip level={row.cleanlinessLevel}/></td><td><LevelChip level={row.consignmentKnowledgeLevel}/></td><td><LevelChip level={row.situationalLevel}/></td>
            <td><span className={`nov-status ${inventoryClass(row.inventoryOverallState)}`}>{INVENTORY[row.inventoryOverallState]??row.inventoryOverallState}</span></td>
            <td><button type="button" aria-label={`Ver evaluación de ${row.postCode}`} aria-haspopup="dialog"
              aria-expanded={selected?.id===row.id} aria-controls={selected?.id===row.id?'sup-evaluation-detail':undefined}
              onClick={event=>{event.stopPropagation();openEvaluation(row,event.currentTarget)}}>Ver <ChevronRight size={13} aria-hidden="true"/></button></td></tr>)}
          {!data.items.length&&<tr><td colSpan={11} className="empty">{loading?'Consultando evaluaciones…':'No se encontraron evaluaciones con los filtros aplicados.'}</td></tr>}
        </tbody></table></div>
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
  const titleDateTime = formatDateTime(evaluation.capturedAt)
    .replace(/\d{1,2}:\d{2}.*$/, time => time.replace(/\s+/g, '\u00a0'));
  return <SidePanel id="sup-evaluation-detail" mode="modal" title={`Supervisión ${evaluation.postCode} · ${titleDateTime}`}
    description="Registro recibido desde SGI Operador · Solo lectura" onClose={onClose}>
    <div className="sup-detail">
      {error&&<div className="nov-modal-error" role="alert"><AlertTriangle size={15} aria-hidden="true"/>{error}</div>}
      {!detail&&!error&&<div className="nov-results-footer" role="status">Cargando evaluación…</div>}
      {r&&detail&&<>
        <div className="sup-head">
          <div className="sup-photo">{photo?<img src={photo} alt={`Foto de ${r.agentName}`}/>:<span><Camera size={26}/>{!detail.hasPhoto?'Sin foto':photoFailed?'Foto no disponible':'Cargando foto…'}</span>}</div>
          <dl className="sup-fields">
            <DetailField label="Compañía" value={r.companyName??'—'}/>
            <DetailField label="Cliente" value={r.clientName}/>
            <DetailField label="Punto" value={r.pointName}/>
            <DetailField label="Puesto" value={`${r.postCode} · ${r.postName}`}/>
            <DetailField label="Supervisor" value={r.supervisorName}/>
            <DetailField label="Agente evaluado" value={r.agentName}/>
          </dl>
        </div>
        <div className="sup-levels">
          {([['Vigilancia',r.vigilanceLevel],['Limpieza',r.cleanlinessLevel],['Conocimiento de consigna',r.consignmentKnowledgeLevel],['Situacional',r.situationalLevel]] as [string,Level][]).map(([label,level])=><article key={label}><small>{label}</small><LevelChip level={level}/></article>)}
          <article><small>Inventario</small><span className={`nov-status ${inventoryClass(r.inventoryOverallState)}`}>{INVENTORY[r.inventoryOverallState]??r.inventoryOverallState}</span></article>
        </div>
        <DetailNote label="Comentarios del Supervisor" value={detail.supervisorComments||'Sin comentarios'}/>
        <DetailNote label="Notas del Punto / Puesto" value={detail.pointPostNotes||'Sin notas'}/>
        <DetailNote label={`Consigna vigente${detail.consignmentVersion?` (versión ${detail.consignmentVersion})`:''}`}
          value={detail.consignmentSnapshot||'Sin consigna registrada'}/>

        <div className="nov-photo-block"><div className="nov-section-title"><strong>Inventario revisado ({detail.inventory.length})</strong></div>
          {detail.inventoryComments&&<p className="sup-note">{detail.inventoryComments}</p>}
          {detail.inventory.length?<table className="nov-table"><caption className="sr-only">Inventario revisado</caption><thead><tr><th>Activo</th><th>Estado</th><th>Comentario</th></tr></thead><tbody>
            {detail.inventory.map(x=><tr key={x.assetId}><td>{x.description}</td><td><span className={`nov-status ${x.observedState==='GOOD'?'approved':x.observedState==='NOT_VERIFIED'?'discarded':'pending'}`}>{ITEM_STATES[x.observedState]??x.observedState}</span></td><td>{x.comment||'—'}</td></tr>)}
          </tbody></table>:<p className="sup-note">Sin ítems de inventario registrados.</p>}
        </div>

        <div className="nov-photo-block"><div className="nov-section-title"><strong id="sup-decisions-title">Novedades del Agente revisadas ({detail.decisions.length})</strong></div>
          {detail.decisions.length?<div className="sup-table-scroll" tabIndex={0} role="region" aria-labelledby="sup-decisions-title">
            <table className="nov-table sup-decisions-table"><caption className="sr-only">Novedades del agente revisadas</caption><thead><tr><th>Novedad</th><th>Tipo</th><th>Decisión</th><th>Decidida por</th></tr></thead><tbody>
            {detail.decisions.map(x=><tr key={x.noveltyId}><td><strong>{x.title}</strong>{x.occurredAt&&<small>{formatDateTime(x.occurredAt)}</small>}</td><td>{NOVELTY_TYPES[x.noveltyType]??x.noveltyType}</td>
              <td><span className={`nov-status ${x.decision==='CONFIRMED'?'approved':'discarded'}`}>{x.decision==='CONFIRMED'?'Confirmada':'Descartada'}</span></td><td><strong>{person(x.decidedBy)}</strong><small>{formatDateTime(x.decidedAt)}</small></td></tr>)}
            </tbody></table>
          </div>:<p className="sup-note">El Supervisor no revisó novedades del Agente en esta evaluación.</p>}
        </div>
        <div className="nov-photo-block"><div className="nov-section-title"><strong>Sanción</strong></div>
          <p className="sup-note">¿Aplica una sanción? <strong>{detail.sanctionApplies?'Sí':'No'}</strong></p>
          {detail.sanctionApplies&&<><p className="sup-note">Criticidad: <strong>{detail.sanctionSeverity?{LOW:'Leve',MEDIUM:'Media',HIGH:'Grave'}[detail.sanctionSeverity]:'No registrada'}</strong></p>
          <p className="sup-note">{detail.sanctionDescription}</p></>}
          {detail.sanctionApplies&&detail.sanctionImageCount>0&&<div className="sup-sanction-images">{sanctionImages===null?<span className="sup-note">Cargando imágenes…</span>:sanctionImages.length?sanctionImages.map((u,i)=><img key={u} src={u} alt={`Imagen ${i+1} de la sanción`}/>):<span className="sup-note">Imágenes no disponibles</span>}</div>}
        </div>
        <p className="sup-note">Registrada por {person(detail.createdBy)} el {formatDateTime(detail.createdAt)}.</p>
      </>}
    </div>
  </SidePanel>
}

function LevelChip({level}:{level:Level}){return <span className={`sup-level ${level.toLowerCase()}`}>{LEVELS[level]??level}</span>}
function Metric({icon,label,detail,value,tone}:{icon:ReactNode;label:string;detail:string;value:number;tone:'blue'|'teal'|'green'|'amber'|'red'}){return <article><span className={tone}>{icon}</span><div><small>{label}</small><strong>{value}</strong><em>{detail}</em></div></article>}
function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}
function DetailField({label,value}:{label:string;value:string}){
  return <div className="sup-field"><dt>{label}</dt><dd>{value}</dd></div>
}
function DetailNote({label,value}:{label:string;value:string}){
  return <div className="sup-field"><h4>{label}</h4><p>{value}</p></div>
}
