import {useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {
  Building2, Briefcase, CalendarDays, CarFront, Clock3, Container, Upload, Eye, FileSearch2,
  FilterX, MapPin, Search, ShieldCheck, UserRound, ChevronRight
} from 'lucide-react';
import {ApiError, api, getUser} from '../api';
import {PhotoEvidenceGallery, ReferenceImageGallery} from '../components/PhotoEvidenceGallery';
import SearchableSelect from '../components/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './BitacoraGlobal.css';
import {downloadCsv} from '../utils/exportCsv';
import TablePagination, {PAGE_SIZE,pageSlice} from '../components/TablePagination';
import {DateInput} from '../ui/DateInput';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';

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

const EMPTY_FILTERS:Filters={
  type:'ALL',query:'',firstName:'',lastName:'',identifier:'',city:'',client:'',company:'ALL',point:'',status:'ALL',dateFrom:'',dateTo:''
};

const typeLabel=(type:RecordType)=>type==='PERSON'?'Persona':type==='VEHICLE'?'Vehículo':'Contenedor';
const statusLabel=(status:RecordStatus)=>({AUTHORIZED:'Autorizado',REGISTERED:'Ingreso',RELEASED:'Salida',UNDER_REVIEW:'En revisión',RETAINED:'Retenido'}[status]);
const statusClass=(status:RecordStatus)=>({AUTHORIZED:'success',REGISTERED:'info',RELEASED:'success',UNDER_REVIEW:'warning',RETAINED:'danger'}[status]);
const iconByType=(type:RecordType)=>type==='PERSON'?<UserRound size={16}/>:type==='VEHICLE'?<CarFront size={16}/>:<Container size={16}/>;

function formatDateTime(value:string){
  return new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value));
}
function dateOnly(value:string){return value.slice(0,10)}

export default function BitacoraGlobal(){
  const [userRevision,setUserRevision]=useState(0);
  const [filters,setFilters]=useState<Filters>(EMPTY_FILTERS);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(EMPTY_FILTERS);
  const [invalidDates,setInvalidDates]=useState({dateFrom:false,dateTo:false});
  const [dateReset,setDateReset]=useState(0);
  const [showDateError,setShowDateError]=useState(false);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [viewedId,setViewedId]=useState('');
  const detailTrigger=useRef<HTMLButtonElement|null>(null);
  const resultsHeading=useRef<HTMLHeadingElement>(null);
  const [liveData,setLiveData]=useState<BitRecord[]>([]);
  const [liveLoaded,setLiveLoaded]=useState(false);
  const [loadError,setLoadError]=useState('');
  const [loadAttempt,setLoadAttempt]=useState(0);

  useEffect(()=>{
    const onStorage=()=>setUserRevision(x=>x+1);
    window.addEventListener('storage',onStorage);
    return ()=>window.removeEventListener('storage',onStorage);
  },[]);

  const user=getUser();
  useEffect(()=>{
    let active=true;
    setLiveData([]);
    setLiveLoaded(false);
    setLoadError('');
    api.logbookRecords()
      .then(records=>{if(active){setLiveData(records as BitRecord[]);setLiveLoaded(true)}})
      .catch(error=>{
        if(!active)return;
        if(error instanceof ApiError&&error.status===401)setLoadError('La sesión venció. Inicie sesión para consultar la bitácora.');
        else if(error instanceof ApiError&&error.status===403)setLoadError('No tiene permisos para consultar los registros de bitácora.');
        else setLoadError('No se pudieron cargar los registros de bitácora. Vuelva a intentar.');
      });
    return()=>{active=false};
  },[user,userRevision,loadAttempt]);
  const scopedData=liveData;

  const companyOptions=useMemo(()=>Array.from(new Map(scopedData.map(r=>[r.companyCode,r.company])).values()),[scopedData]);
  const cityOptions=useMemo(()=>Array.from(new Set(scopedData.map(r=>r.city))).sort(),[scopedData]);
  const clientOptions=useMemo(()=>Array.from(new Set(scopedData.map(r=>r.client))).sort(),[scopedData]);
  const pointOptions=useMemo(()=>Array.from(new Set(scopedData
    .filter(record=>record.client===filters.client)
    .map(record=>record.point))).sort(),[scopedData,filters.client]);

  const rows=useMemo(()=>scopedData.filter(record=>{
    if(appliedFilters.type!=='ALL' && record.type!==appliedFilters.type) return false;
    const q=appliedFilters.query.trim().toLowerCase();
    if(q){
      const haystack=`${record.label} ${record.identifier} ${record.client} ${record.point} ${record.city}`.toLowerCase();
      if(!haystack.includes(q)) return false;
    }
    if(appliedFilters.firstName && !(record.firstName??'').toLowerCase().includes(appliedFilters.firstName.toLowerCase())) return false;
    if(appliedFilters.lastName && !(record.lastName??'').toLowerCase().includes(appliedFilters.lastName.toLowerCase())) return false;
    if(appliedFilters.identifier && !record.identifier.toLowerCase().includes(appliedFilters.identifier.toLowerCase())) return false;
    if(appliedFilters.city && record.city!==appliedFilters.city) return false;
    if(appliedFilters.client && record.client!==appliedFilters.client) return false;
    if(appliedFilters.company!=='ALL' && record.company!==appliedFilters.company) return false;
    if(appliedFilters.point && record.point!==appliedFilters.point) return false;
    if(appliedFilters.status!=='ALL' && record.status!==appliedFilters.status) return false;
    if(appliedFilters.dateFrom && dateOnly(record.at) < appliedFilters.dateFrom) return false;
    if(appliedFilters.dateTo && dateOnly(record.at) > appliedFilters.dateTo) return false;
    return true;
  }).sort((a,b)=>b.at.localeCompare(a.at)),[scopedData,appliedFilters]);
  const pagedRows=useMemo(()=>pageSlice(rows,page,pageSize),[rows,page,pageSize]);
  useEffect(()=>{if(page!==pagedRows.current)setPage(pagedRows.current)},[page,pagedRows.current]);

  const viewed=scopedData.find(r=>r.id===viewedId) ?? null;
  useEffect(()=>{
    if(viewed||!detailTrigger.current)return;
    const trigger=detailTrigger.current;
    detailTrigger.current=null;
    (trigger.isConnected?trigger:resultsHeading.current)?.focus();
  },[viewed]);

  const openRecord=(id:string,trigger:HTMLButtonElement|null)=>{
    detailTrigger.current=trigger;
    setViewedId(id);
  };
  const metrics=useMemo(()=>({
    total:rows.length,
    people:rows.filter(r=>r.type==='PERSON').length,
    vehicles:rows.filter(r=>r.type==='VEHICLE').length,
    containers:rows.filter(r=>r.type==='CONTAINER').length,
    lastUpdate:rows[0]?.at,
  }),[rows]);

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function selectType(type:Filters['type']){set('type',type);setAppliedFilters(previous=>({...previous,type}));setPage(0)}
  const invertedRange=Boolean(filters.dateFrom&&filters.dateTo&&filters.dateFrom>filters.dateTo);
  function search(){
    const invalid=invalidDates.dateFrom||invalidDates.dateTo||invertedRange;
    setShowDateError(invalid);
    if(invalid)return;
    setAppliedFilters({...filters});setPage(0);
  }
  function clear(){setFilters(EMPTY_FILTERS);setAppliedFilters(EMPTY_FILTERS);setInvalidDates({dateFrom:false,dateTo:false});setDateReset(value=>value+1);setShowDateError(false);setPage(0)}
  function exportCsv(){
    const header=['Tipo','Identificador','Nombre / Descripción','Cliente','Compañía','Ciudad','Punto','Evento','Fecha / Hora','Resultado'];
    const body=rows.flatMap(r=>r.timeline.map(event=>[typeLabel(r.type),r.identifier,r.label,r.client,r.company,r.city,r.point,event.title,formatDateTime(event.at),event.id==='entry'?'Ingreso':event.id==='exit'?'Salida':statusLabel(r.status)]));
    downloadCsv('bitacora_global.csv',[header,...body]);
  }

  const columns: DataTableColumn<BitRecord>[] = [
    {id:'identifier',header:'Identificador',rowHeader:true,cell:row=>row.identifier},
    {id:'type',header:'Tipo',cell:row=><span className={`bit-global-type type-${row.type.toLowerCase()}`}>{iconByType(row.type)} {typeLabel(row.type)}</span>},
    {id:'name',header:'Nombre / Descripción',cell:row=><><strong>{row.label}</strong><small>{row.company}</small></>},
    {id:'client',header:'Cliente',cell:row=>row.client},
    {id:'city',header:'Ciudad',cell:row=>row.city},
    {id:'point',header:'Punto',cell:row=>row.point},
    {id:'date',header:'Fecha / Hora',cell:row=>formatDateTime(row.at)},
    {id:'status',header:'Resultado',cell:row=><span className={`bit-global-status ${statusClass(row.status)}`}>{statusLabel(row.status)}</span>},
    {id:'detail',header:'Detalle',cell:row=><button type="button" className="bit-global-view"
      aria-label={`Ver registro ${row.identifier}`} aria-haspopup="dialog"
      aria-expanded={viewed?.id===row.id} aria-controls={viewed?.id===row.id?'bit-global-record':undefined}
      onClick={event=>openRecord(row.id,event.currentTarget)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>},
  ];

  return <div className="bit-global-page nov-page cj-pilot" data-detail-open={viewed?'':undefined}>
    <div className="bit-global-topbar nov-topbar">
      <div>
        <div className="page-backline">Operaciones / Bitácora</div>
        <h2>Bitácora</h2>
        <p>Buscador global de registros operativos</p>
      </div>
      <div className="bit-global-scope nov-scope"><ShieldCheck size={16}/><span>Alcance operativo del usuario</span></div>
    </div>

    <div className="cj-pilot__kpis">
      <Metric icon={<FileSearch2 size={22}/>} label="Resultados" value={metrics.total} subtitle="registros encontrados" tone="blue"/>
      <Metric icon={<UserRound size={22}/>} label="Personas" value={metrics.people} subtitle="registros" tone="green"/>
      <Metric icon={<CarFront size={22}/>} label="Vehículos" value={metrics.vehicles} subtitle="registros" tone="green"/>
      <Metric icon={<Container size={22}/>} label="Contenedores" value={metrics.containers} subtitle="registros" tone="purple"/>
      <Metric icon={<Clock3 size={22}/>} label="Última actualización" value={metrics.lastUpdate?new Intl.DateTimeFormat('es-EC',{hour:'2-digit',minute:'2-digit'}).format(new Date(metrics.lastUpdate)):'—'} subtitle={metrics.lastUpdate?new Intl.DateTimeFormat('es-EC',{weekday:'long',day:'2-digit',month:'short'}).format(new Date(metrics.lastUpdate)):'Sin datos'} tone="gray"/>
    </div>

    <div className="bit-global-layout">
      <section className="bit-global-search-card nov-main-card">
        <div className="bit-global-card-head">
          <div className="bit-global-card-title"><Search size={20}/><h3>Búsqueda global</h3></div>
          <div className="bit-global-tabs nov-tabs">
            <button type="button" className={appliedFilters.type==='ALL'?'active':''} onClick={()=>selectType('ALL')}>Todos</button>
            <button type="button" className={appliedFilters.type==='PERSON'?'active':''} onClick={()=>selectType('PERSON')}>Personas</button>
            <button type="button" className={appliedFilters.type==='VEHICLE'?'active':''} onClick={()=>selectType('VEHICLE')}>Vehículos</button>
            <button type="button" className={appliedFilters.type==='CONTAINER'?'active':''} onClick={()=>selectType('CONTAINER')}>Contenedores</button>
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
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha desde" value={filters.dateFrom||null}
              dateError={showDateError&&invalidDates.dateFrom?'Ingrese una fecha válida.':undefined}
              onValueChange={value=>set('dateFrom',value??'')}
              onDateValidityChange={valid=>setInvalidDates(previous=>({...previous,dateFrom:!valid}))}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha hasta" value={filters.dateTo||null}
              dateError={showDateError?(invalidDates.dateTo?'Ingrese una fecha válida.':invertedRange?'Ingrese una fecha igual o posterior a Fecha desde.':undefined):undefined}
              onValueChange={value=>set('dateTo',value??'')}
              onDateValidityChange={valid=>setInvalidDates(previous=>({...previous,dateTo:!valid}))}/>
          </div>

          <div className="bit-global-search-actions nov-actions">
            <button className="primary" type="button" onClick={search}><Search size={16}/>Buscar</button>
            <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
            <button type="button" className="export" onClick={exportCsv}><Upload size={16}/>Exportar</button>
          </div>
        </FilterAccordion>

        <div className="bit-global-results-card nov-results-card">
          <div className="bit-global-results-head nov-results-head">
            <h3 ref={resultsHeading} tabIndex={-1}>{liveLoaded?`Resultados (${rows.length})`:'Resultados'}</h3>
            {rows.length>0&&<span>Ordenado por <strong>Fecha más reciente</strong></span>}
          </div>
          <DataTable caption="Registros de Bitácora" className="bit-global-results-table" columns={columns}
            rows={pagedRows.items} getRowId={row=>row.id}
            onRowClick={(row,element)=>openRecord(row.id,element.querySelector<HTMLButtonElement>('.bit-global-view'))}
            loadingMessage={!liveLoaded&&!loadError?'Cargando registros de bitácora…':undefined}
            emptyMessage={scopedData.length?'No se encontraron registros con los filtros aplicados.':'No hay registros de bitácora disponibles.'}
            error={loadError} onRetry={()=>{setLoadError('');setLoadAttempt(attempt=>attempt+1)}}/>
          <TablePagination total={rows.length} page={pagedRows.current} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
        </div>
      </section>


    </div>
    {viewed&&<SidePanel id="bit-global-record" title={`${viewed.identifier} · ${typeLabel(viewed.type)}`}
      description="Detalle del registro · Solo lectura" onClose={()=>setViewedId('')}>
      <div className="bit-global-record">
        <div className="record-view-summary">
          <span className={`bit-global-type type-${viewed.type.toLowerCase()}`}>{iconByType(viewed.type)}{typeLabel(viewed.type)}</span>
          <strong>{viewed.label}</strong>
          <span className={`bit-global-status ${statusClass(viewed.status)}`}>{statusLabel(viewed.status)}</span>
        </div>
        <dl className="bit-global-detail-list record-view-details">
          <div><dt><Building2 size={15}/>Cliente</dt><dd>{viewed.client}</dd></div>
          <div><dt><Briefcase size={15}/>Compañía</dt><dd>{viewed.company}</dd></div>
          <div><dt><MapPin size={15}/>Ciudad</dt><dd>{viewed.city}</dd></div>
          <div><dt><MapPin size={15}/>Punto</dt><dd>{viewed.point}</dd></div>
          <div><dt><Eye size={15}/>Identificador</dt><dd>{viewed.identifier}</dd></div>
          <div><dt><CalendarDays size={15}/>Fecha / Hora</dt><dd>{formatDateTime(viewed.at)}</dd></div>
          <div><dt><ShieldCheck size={15}/>Estado</dt><dd>{statusLabel(viewed.status)}</dd></div>
        </dl>
        {viewed.dynamicFields?.length ? <div className="bit-global-timeline record-view-timeline">
          <h4>Campos registrados</h4>
          {viewed.dynamicFields.map(field=><article key={field.fieldId}>
            <i/><div><strong>{field.name}</strong><small>{field.value||'-'}</small></div>
          </article>)}
        </div> : null}
        <PhotoEvidenceGallery eventId={liveLoaded?viewed.id:undefined} declaredCount={viewed.photoCount}/>
        <ReferenceImageGallery eventId={liveLoaded?viewed.id:undefined}/>
        <div className="bit-global-timeline record-view-timeline">
          <h4>Ingreso y salida</h4>
          {viewed.timeline.map((event,index)=><article key={event.id}>
            <i className={index===0?'active':''}/>
            <div><span>{formatDateTime(event.at)}</span><strong>{event.title}</strong><small>{event.place}</small></div>
          </article>)}
        </div>
      </div>
    </SidePanel>}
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
