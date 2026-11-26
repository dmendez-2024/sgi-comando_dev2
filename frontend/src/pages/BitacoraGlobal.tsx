import {useEffect, useMemo, useState, type ReactNode} from 'react';
import {
  Building2, Briefcase, CalendarDays, CarFront, Clock3, Container, Upload, Eye, FileSearch2,
  FilterX, MapPin, Search, ShieldCheck, UserRound, X, ChevronRight
} from 'lucide-react';
import {api, getUser} from '../api';
import {PhotoEvidenceGallery, ReferenceImageGallery} from '../components/PhotoEvidenceGallery';
import SearchableSelect from '../components/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './BitacoraGlobal.css';
import {exportCsvInBatches} from '../utils/exportCsv';
import {countryDaysAgo, countryToday, validateDayRange} from '../utils/countryDate';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';

type RecordType='PERSON'|'VEHICLE'|'CONTAINER';
type RecordStatus='AUTHORIZED'|'REGISTERED'|'RELEASED'|'UNDER_REVIEW'|'RETAINED';

type TimelineEvent={id:string;at:string;title:string;place:string};
type DynamicField={fieldId:string;name:string;value:string};

type BitRecord={
  id:string;
  photoCount?:number;
  type:RecordType;
  identifier:string;
  label:string;
  firstName?:string;
  lastName?:string;
  client:string;
  company:string;
  companyCode:string;
  city:string;
  point:string;
  region:string;
  zone:string;
  status:RecordStatus;
  at:string;
  detailTag:string;
  subtitle:string;
  timeline:TimelineEvent[];
  dynamicFields?:DynamicField[];
  applicationType?:'INGRESO'|'EGRESO'|'AMBOS';
};

type Filters={
  type:'ALL'|RecordType;
  query:string;
  firstName:string;
  lastName:string;
  identifier:string;
  city:string;
  client:string;
  company:string;
  point:string;
  status:'ALL'|RecordStatus;
  dateFrom:string;
  dateTo:string;
};

/** Últimos 30 días del país; se calcula al limpiar para que "hoy" sea el día actual. */
const emptyFilters=():Filters=>({
  type:'ALL',query:'',firstName:'',lastName:'',identifier:'',city:'',client:'',company:'ALL',point:'',status:'ALL',dateFrom:countryDaysAgo(30),dateTo:countryToday()
});

const typeLabel=(type:RecordType)=>type==='PERSON'?'Persona':type==='VEHICLE'?'Vehículo':'Contenedor';
const statusLabel=(status:RecordStatus)=>({AUTHORIZED:'Autorizado',REGISTERED:'Ingreso',RELEASED:'Salida',UNDER_REVIEW:'En revisión',RETAINED:'Retenido'}[status]);
const statusClass=(status:RecordStatus)=>({AUTHORIZED:'success',REGISTERED:'info',RELEASED:'success',UNDER_REVIEW:'warning',RETAINED:'danger'}[status]);
const iconByType=(type:RecordType)=>type==='PERSON'?<UserRound size={16}/>:type==='VEHICLE'?<CarFront size={16}/>:<Container size={16}/>;

function formatDateTime(value:string){
  return new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value));
}

export default function BitacoraGlobal(){
  const [userRevision,setUserRevision]=useState(0);
  const [filters,setFilters]=useState<Filters>(emptyFilters);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(()=>filters);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [viewedId,setViewedId]=useState('');
  const [pageData,setPageData]=useState<{items:BitRecord[];total:number;people:number;vehicles:number;containers:number;lastAt:string|null}>({items:[],total:0,people:0,vehicles:0,containers:0,lastAt:null});
  const [liveLoaded,setLiveLoaded]=useState(false);
  const [loadError,setLoadError]=useState('');
  const [catalog,setCatalog]=useState<{company:string;client:string;city:string;point:string}[]>([]);
  const [exportNotice,setExportNotice]=useState('');
  const [exportProgress,setExportProgress]=useState<string|null>(null);

  useEffect(()=>{
    const onStorage=()=>setUserRevision(x=>x+1);
    window.addEventListener('storage',onStorage);
    return ()=>window.removeEventListener('storage',onStorage);
  },[]);

  const user=getUser();
  /** Filtros como los entiende el servidor: vacío o "ALL" no filtra. */
  const serverParams=(f:Filters)=>({dateFrom:f.dateFrom,dateTo:f.dateTo,type:f.type,query:f.query.trim(),firstName:f.firstName.trim(),lastName:f.lastName.trim(),
    identifier:f.identifier.trim(),city:f.city,client:f.client,company:f.company,point:f.point,status:f.status});
  const appliedError=validateDayRange(appliedFilters.dateFrom,appliedFilters.dateTo);
  useEffect(()=>{
    let active=true;
    setLiveLoaded(false);
    setLoadError('');
    if(appliedError){setPageData({items:[],total:0,people:0,vehicles:0,containers:0,lastAt:null});setLiveLoaded(true);return}
    api.logbookPage({...serverParams(appliedFilters),offset:page*pageSize,limit:pageSize})
      .then(result=>{if(active){setPageData({...result,items:result.items as BitRecord[]});setLiveLoaded(true)}})
      .catch(error=>{if(active){setPageData({items:[],total:0,people:0,vehicles:0,containers:0,lastAt:null});setLiveLoaded(true);setLoadError(error instanceof Error?error.message:'No se pudo consultar Bitácora')}});
    return()=>{active=false};
  },[user,userRevision,appliedFilters,appliedError,page,pageSize]);
  useEffect(()=>{
    let active=true;
    api.logbookCatalog().then(rows=>{if(active)setCatalog(rows)}).catch(()=>{if(active)setCatalog([])});
    return()=>{active=false};
  },[user,userRevision]);
  const dateError=validateDayRange(filters.dateFrom,filters.dateTo);

  const sorted=(values:string[])=>Array.from(new Set(values.filter(Boolean))).sort((a,b)=>a.localeCompare(b,'es'));
  const companyOptions=useMemo(()=>sorted(catalog.map(r=>r.company)),[catalog]);
  const cityOptions=useMemo(()=>sorted(catalog.map(r=>r.city)),[catalog]);
  const clientOptions=useMemo(()=>sorted(catalog.map(r=>r.client)),[catalog]);
  const pointOptions=useMemo(()=>sorted(catalog.filter(r=>r.client===filters.client).map(r=>r.point)),[catalog,filters.client]);

  const rows=pageData.items;
  const lastPage=Math.max(0,Math.ceil(pageData.total/pageSize)-1);
  useEffect(()=>{if(liveLoaded&&page>lastPage)setPage(lastPage)},[liveLoaded,page,lastPage]);

  const viewed=rows.find(r=>r.id===viewedId) ?? null;
  const metrics={total:pageData.total,people:pageData.people,vehicles:pageData.vehicles,containers:pageData.containers,lastUpdate:pageData.lastAt ?? new Date().toISOString()};

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function selectType(type:Filters['type']){set('type',type);setAppliedFilters(previous=>({...previous,type}));setPage(0)}
  function search(){if(dateError)return;setAppliedFilters({...filters});setPage(0)}
  function clear(){const empty=emptyFilters();setFilters(empty);setAppliedFilters(empty);setPage(0)}
  /** Todos los registros con los filtros aplicados, pedidos al servidor por bloques; una fila por ingreso y por salida. */
  async function exportCsv(){
    if(exportProgress!==null)return;
    setExportNotice('');setExportProgress('');
    try{
      const result=await exportCsvInBatches<BitRecord>({
        filename:'bitacora_global.csv',
        header:['Tipo','Identificador','Nombre / Descripción','Cliente','Compañía','Ciudad','Punto','Evento','Fecha / Hora','Resultado'],
        fetchPage:(offset,limit)=>api.logbookPage({...serverParams(appliedFilters),offset,limit}).then(page=>({items:page.items as BitRecord[],total:page.total})),
        idOf:r=>r.id,
        toRows:r=>r.timeline.map(event=>[typeLabel(r.type),r.identifier,r.label,r.client,r.company,r.city,r.point,event.title,formatDateTime(event.at),event.id==='entry'?'Ingreso':event.id==='exit'?'Salida':statusLabel(r.status)]),
        onProgress:(done,all)=>setExportProgress(`${done.toLocaleString('es-EC')} de ${all.toLocaleString('es-EC')}`),
      });
      if(result.truncated)setExportNotice(`Se exportaron los ${result.exported.toLocaleString('es-EC')} registros más recientes de ${result.total.toLocaleString('es-EC')} (máximo por archivo). Acote las fechas o los filtros para exportar el resto.`);
    }catch(error){setExportNotice(error instanceof Error?`No se pudo exportar: ${error.message}`:'No se pudo exportar')}
    finally{setExportProgress(null)}
  }

  return <div className="bit-global-page nov-page cj-pilot">
    <div className="bit-global-topbar nov-topbar">
      <div>
        <div className="page-backline">Operaciones / Bitácora</div>
        <h2>Bitácora</h2>
        <p>Buscador global de registros operativos</p>
      </div>
      <div className="bit-global-scope nov-scope"><ShieldCheck size={16}/><span>Alcance operativo del usuario</span></div>
    </div>
    {loadError&&<div className="form-error">No fue posible cargar los registros reales: {loadError}</div>}

    <div className="cj-pilot__kpis">
      <Metric icon={<FileSearch2 size={22}/>} label="Resultados" value={metrics.total} subtitle="registros encontrados" tone="blue"/>
      <Metric icon={<UserRound size={22}/>} label="Personas" value={metrics.people} subtitle="registros" tone="green"/>
      <Metric icon={<CarFront size={22}/>} label="Vehículos" value={metrics.vehicles} subtitle="registros" tone="green"/>
      <Metric icon={<Container size={22}/>} label="Contenedores" value={metrics.containers} subtitle="registros" tone="purple"/>
      <Metric icon={<Clock3 size={22}/>} label="Última actualización" value={new Intl.DateTimeFormat('es-EC',{hour:'2-digit',minute:'2-digit'}).format(new Date(metrics.lastUpdate))} subtitle={new Intl.DateTimeFormat('es-EC',{weekday:'long',day:'2-digit',month:'short'}).format(new Date(metrics.lastUpdate))} tone="gray"/>
    </div>

    <div className="bit-global-layout">
      <section className="bit-global-search-card nov-main-card">
        <div className="bit-global-card-head">
          <div className="bit-global-card-title"><Search size={20}/><h3>Búsqueda global</h3></div>
          <div className="bit-global-tabs nov-tabs">
            <button className={appliedFilters.type==='ALL'?'active':''} onClick={()=>selectType('ALL')}>Todos</button>
            <button className={appliedFilters.type==='PERSON'?'active':''} onClick={()=>selectType('PERSON')}>Personas</button>
            <button className={appliedFilters.type==='VEHICLE'?'active':''} onClick={()=>selectType('VEHICLE')}>Vehículos</button>
            <button className={appliedFilters.type==='CONTAINER'?'active':''} onClick={()=>selectType('CONTAINER')}>Contenedores</button>
          </div>
        </div>

        <FilterAccordion id="bit-global-search-filters">
          <label className="bit-global-main-search nov-main-search"><Search size={18}/><input value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por nombre, apellido, identificación, placa, contenedor…"/></label>

          <div className="cj-pilot__filters">
            <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cityOptions.map(c=>({value:c,label:c}))]}/></Field>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={value=>set('company',value)} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companyOptions.map(c=>({value:c,label:c}))]}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={value=>setFilters(previous=>({...previous,client:value,point:''}))} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clientOptions.map(c=>({value:c,label:c}))]}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={value=>set('point',value)} disabled={!filters.client} placeholder={filters.client?'Seleccione un punto':'Seleccione un cliente primero'} searchPlaceholder="Buscar punto…" options={[{value:'',label:'Todos los puntos'},...pointOptions.map(point=>({value:point,label:point}))]}/></Field>
            <Field label="Estado / Resultado"><SearchableSelect ariaLabel="Estado / Resultado" showSearch={false} value={filters.status} onChange={value=>set('status',value as Filters['status'])} options={[{value:'ALL',label:'Todos'},{value:'AUTHORIZED',label:'Autorizado'},{value:'REGISTERED',label:'Registrado'},{value:'RELEASED',label:'Liberado'},{value:'UNDER_REVIEW',label:'En revisión'},{value:'RETAINED',label:'Retenido'}]}/></Field>
            <Field label="Nombres"><input value={filters.firstName} onChange={e=>set('firstName',e.target.value)} placeholder="Ej. Juan"/></Field>
            <Field label="Apellidos"><input value={filters.lastName} onChange={e=>set('lastName',e.target.value)} placeholder="Ej. Pérez"/></Field>
            <Field label="Identificación"><input value={filters.identifier} onChange={e=>set('identifier',e.target.value)} placeholder="CI / Placa / Contenedor"/></Field>
            <Field label="Fecha desde"><input type="date" value={filters.dateFrom} onChange={e=>set('dateFrom',e.target.value)}/></Field>
            <Field label="Fecha hasta"><input type="date" value={filters.dateTo} onChange={e=>set('dateTo',e.target.value)}/></Field>
          </div>
          {dateError&&<div className="form-error" role="alert">{dateError}</div>}
          {exportNotice&&<div className="form-error" role="status">{exportNotice}</div>}

          <div className="bit-global-search-actions nov-actions">
            <button className="primary" type="button" onClick={search} disabled={!!dateError}><Search size={16}/>Buscar</button>
            <button onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
            <button className="export" onClick={()=>void exportCsv()} disabled={exportProgress!==null||!pageData.total}><Upload size={16}/>{exportProgress!==null?`Exportando${exportProgress?` ${exportProgress}`:''}…`:'Exportar'}</button>
          </div>
        </FilterAccordion>

        <div className="bit-global-results-card nov-results-card">
          <div className="bit-global-results-head nov-results-head">
            <h3>Resultados ({pageData.total})</h3>
            <span>Ordenado por <strong>Fecha más reciente</strong></span>
          </div>
          <div className="bit-global-table-wrap nov-table-wrap">
            <table className="bit-global-table nov-table">
              <thead><tr><th>Tipo</th><th>Identificador</th><th>Nombre / Descripción</th><th>Cliente</th><th>Ciudad</th><th>Punto</th><th>Fecha / Hora</th><th>Resultado</th><th></th></tr></thead>
              <tbody>
                {rows.map(row=><tr key={row.id} onClick={()=>setViewedId(row.id)}>
                  <td><span className={`bit-global-type type-${row.type.toLowerCase()}`}>{iconByType(row.type)} {typeLabel(row.type)}</span></td>
                  <td>{row.identifier}</td>
                  <td><strong>{row.label}</strong><small>{row.company}</small></td>
                  <td>{row.client}</td>
                  <td>{row.city}</td>
                  <td>{row.point}</td>
                  <td>{formatDateTime(row.at)}</td>
                  <td><span className={`bit-global-status ${statusClass(row.status)}`}>{statusLabel(row.status)}</span></td>
                  <td><button onClick={e=>{e.stopPropagation();setViewedId(row.id)}}>Ver <ChevronRight size={13}/></button></td>
                </tr>)}
                {liveLoaded&&!rows.length&&<tr><td colSpan={9} className="empty">No se encontraron registros con los filtros aplicados.</td></tr>}
              </tbody>
            </table>
          </div>
          <TablePagination total={pageData.total} page={Math.min(page,lastPage)} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
        </div>
      </section>


    </div>
    {viewed&&<div className="nov-modal-backdrop record-view-backdrop" onClick={()=>setViewedId('')}><aside className="nov-modal record-view-modal" role="dialog" aria-modal="true" aria-labelledby="record-view-title" onClick={e=>e.stopPropagation()}><header><div><h3 id="record-view-title">{viewed.identifier} · {typeLabel(viewed.type)}</h3><span>Detalle del registro · Solo lectura</span></div><button aria-label="Cerrar detalle" onClick={()=>setViewedId('')}><X size={19}/></button></header><div className="nov-modal-body record-view-body"><div className="record-view-summary"><span className={`bit-global-type type-${viewed.type.toLowerCase()}`}>{iconByType(viewed.type)}{typeLabel(viewed.type)}</span><strong>{viewed.label}</strong><span className={`bit-global-status ${statusClass(viewed.status)}`}>{statusLabel(viewed.status)}</span></div><dl className="bit-global-detail-list record-view-details"><div><dt><Building2 size={15}/>Cliente</dt><dd>{viewed.client}</dd></div><div><dt><Briefcase size={15}/>Compañía</dt><dd>{viewed.company}</dd></div><div><dt><MapPin size={15}/>Ciudad</dt><dd>{viewed.city}</dd></div><div><dt><MapPin size={15}/>Punto</dt><dd>{viewed.point}</dd></div><div><dt><Eye size={15}/>Identificador</dt><dd>{viewed.identifier}</dd></div><div><dt><CalendarDays size={15}/>Fecha / Hora</dt><dd>{formatDateTime(viewed.at)}</dd></div><div><dt><ShieldCheck size={15}/>Estado</dt><dd>{statusLabel(viewed.status)}</dd></div></dl>{Boolean(viewed.dynamicFields?.length)&&<div className="bit-global-timeline record-view-timeline"><h4>Campos registrados</h4>{viewed.dynamicFields!.map(field=><article key={field.fieldId}><i/><div><strong>{field.name}</strong><small>{field.value||'—'}</small></div></article>)}</div>}<PhotoEvidenceGallery eventId={liveLoaded?viewed.id:undefined} declaredCount={viewed.photoCount}/><ReferenceImageGallery eventId={liveLoaded?viewed.id:undefined}/><div className="bit-global-timeline record-view-timeline"><h4>Ingreso y salida</h4>{viewed.timeline.map((event,index)=><article key={event.id}><i className={index===0?'active':''}/><div><span>{formatDateTime(event.at)}</span><strong>{event.title}</strong><small>{event.place}</small></div></article>)}</div></div><footer><button className="close" onClick={()=>setViewedId('')}><X size={15}/>Cerrar</button></footer></aside></div>}
  </div>
}

function Metric({icon,label,value,subtitle,tone}:{icon:ReactNode;label:string;value:string|number;subtitle:string;tone:'blue'|'green'|'purple'|'gray'}){
  return <article><span className={tone}>{icon}</span><div><small>{label}</small><strong>{value}</strong><em>{subtitle}</em></div></article>
}
function Field({label,children}:{label:string;children:ReactNode}){
  return <label className="bit-global-field nov-field"><span>{label}</span>{children}</label>
}
function ReadOnlyField({label,value}:{label:string;value:string}){
  return <label className="nov-modal-field"><span>{label}</span><input value={value} disabled readOnly/></label>
}
