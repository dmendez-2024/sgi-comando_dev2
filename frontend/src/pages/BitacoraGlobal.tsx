import {useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {formatDateTime, formatNumber, formatTime, formatWeekdayDate} from '../lib/format';
import {
  Building2, Briefcase, CalendarDays, CarFront, Clock3, Container, Upload, Eye, FileSearch2,
  FilterX, MapPin, Search, ShieldCheck, UserRound, ChevronRight, LayoutList, Tag
} from 'lucide-react';
import {ApiError, api, getUser} from '../api';
import {PhotoEvidenceGallery, ReferenceImageGallery} from '../components/PhotoEvidenceGallery';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/OperationalDetail.css';
import './BitacoraGlobal.css';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import {Tabs} from '../ui/Tabs';
import {TextInput} from '../ui/Field';
import {StatusBadge} from '../ui/StatusBadge';
import {defineStatus, type StatusCatalog} from '../ui/statusCatalog';
import {exportCsvInBatches} from '../utils/exportCsv';
import {countryDaysAgo, countryToday, validateDayRange} from '../utils/countryDate';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import {DateInput} from '../ui/DateInput';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';
import {errorMessage as describeError} from '../lib/errors';

type RecordType='PERSON'|'VEHICLE'|'CONTAINER';
type RecordStatus='AUTHORIZED'|'REGISTERED'|'RELEASED'|'UNDER_REVIEW'|'RETAINED';

type TimelineEvent={id:string;at:string;title:string;place:string};
type DynamicField={fieldId:string;name:string;value:string};

type BitRecord={
  id:string;
  photoCount?:number;
  /** Salida no registrada a tiempo, cerrada después con su motivo. */
  lateExit?:boolean;
  lateExitReason?:string;
  type:RecordType;
  identifier:string;
  label:string;
  /** Nombre de la persona según los campos «Nombres» / «Apellidos» de su acreditación; vacío si no los tiene. */
  personName?:string;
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
  /** Lo que el Agente llenó al registrar la salida; no llega si la persona sigue adentro. */
  exitFields?:DynamicField[];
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
/** Salida tardía: la salida no se registró a tiempo y se cerró después; se distingue de una salida normal. */
const RecordStatusBadge=({record}:{record:BitRecord})=>record.lateExit&&record.status==='RELEASED'
  ? <StatusBadge label="Salida tardía" tone="warning"/>
  : <StatusBadge status={record.status} catalog={RECORD_STATUS}/>;

/** Resultado del registro con su tono del estándar (StatusBadge, §5.4). */
const RECORD_STATUS:StatusCatalog<RecordStatus>={AUTHORIZED:defineStatus('Autorizado','success'),REGISTERED:defineStatus('Ingreso','info'),RELEASED:defineStatus('Salida','success'),UNDER_REVIEW:defineStatus('En revisión','warning'),RETAINED:defineStatus('Retenido','danger')};
const iconByType=(type:RecordType)=>type==='PERSON'?<UserRound size={16}/>:type==='VEHICLE'?<CarFront size={16}/>:<Container size={16}/>;

export default function BitacoraGlobal(){
  const [userRevision,setUserRevision]=useState(0);
  const [filters,setFilters]=useState<Filters>(emptyFilters);
  const [appliedFilters,setAppliedFilters]=useState<Filters>(()=>filters);
  const [invalidDates,setInvalidDates]=useState({dateFrom:false,dateTo:false});
  const [dateReset,setDateReset]=useState(0);
  const [showDateError,setShowDateError]=useState(false);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [viewedId,setViewedId]=useState('');
  const detailTrigger=useRef<HTMLButtonElement|null>(null);
  const resultsHeading=useRef<HTMLHeadingElement>(null);
  const [pageData,setPageData]=useState<{items:BitRecord[];total:number;people:number;vehicles:number;containers:number;lastAt:string|null}>({items:[],total:0,people:0,vehicles:0,containers:0,lastAt:null});
  const [liveLoaded,setLiveLoaded]=useState(false);
  const [loadError,setLoadError]=useState('');
  const [loadAttempt,setLoadAttempt]=useState(0);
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
      .catch(error=>{if(active){setPageData({items:[],total:0,people:0,vehicles:0,containers:0,lastAt:null});setLiveLoaded(true);setLoadError(describeError(error,{fallback:'No se pudo consultar Bitácora'}))}});
    return()=>{active=false};
  },[user,userRevision,appliedFilters,appliedError,page,pageSize,loadAttempt]);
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
  const metrics={total:pageData.total,people:pageData.people,vehicles:pageData.vehicles,containers:pageData.containers,lastUpdate:pageData.lastAt ?? null};

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function selectType(type:Filters['type']){set('type',type);setAppliedFilters(previous=>({...previous,type}));setPage(0)}
  function search(){
    const invalid=invalidDates.dateFrom||invalidDates.dateTo||Boolean(dateError);
    setShowDateError(invalid);
    if(invalid)return;
    setAppliedFilters({...filters});setPage(0);
  }
  function clear(){const empty=emptyFilters();setFilters(empty);setAppliedFilters(empty);setInvalidDates({dateFrom:false,dateTo:false});setDateReset(value=>value+1);setShowDateError(false);setPage(0)}
  /** Todos los registros con los filtros aplicados, pedidos al servidor por bloques; una fila por ingreso y por salida. */
  async function exportCsv(){
    if(exportProgress!==null)return;
    setExportNotice('');setExportProgress('');
    try{
      const result=await exportCsvInBatches<BitRecord>({
        filename:'bitacora_global.csv',
        header:['Tipo','Identificador','Nombre / Descripción','Acreditación','Cliente','Compañía','Ciudad','Punto','Evento','Fecha / Hora','Resultado'],
        fetchPage:(offset,limit)=>api.logbookPage({...serverParams(appliedFilters),offset,limit}).then(page=>({items:page.items as BitRecord[],total:page.total})),
        idOf:r=>r.id,
        toRows:r=>r.timeline.map(event=>[typeLabel(r.type),r.identifier,r.label,r.detailTag,r.client,r.company,r.city,r.point,event.title,formatDateTime(event.at,{keepTimeTogether:false}),event.id==='entry'?'Ingreso':event.id==='exit'?(r.lateExit?'Salida tardía':'Salida'):statusLabel(r.status)]),
        onProgress:(done,all)=>setExportProgress(`${formatNumber(done)} de ${formatNumber(all)}`),
      });
      if(result.truncated)setExportNotice(`Se exportaron los ${formatNumber(result.exported)} registros más recientes de ${formatNumber(result.total)} (máximo por archivo). Acote las fechas o los filtros para exportar el resto.`);
    }catch(error){setExportNotice(describeError(error,{fallback:'No se pudo exportar'}))}
    finally{setExportProgress(null)}
  }

  const columns: DataTableColumn<BitRecord>[] = [
    {id:'identifier',header:'Identificador',rowHeader:true,cell:row=>row.identifier},
    {id:'type',header:'Tipo',cell:row=><span className={`bit-global-type type-${row.type.toLowerCase()}`}>{iconByType(row.type)} {typeLabel(row.type)}</span>},
    {id:'name',header:'Nombre / Descripción',cell:row=><><strong>{row.label}</strong><small>{row.personName?`${row.detailTag} · ${row.company}`:row.company}</small></>},
    {id:'client',header:'Cliente',cell:row=>row.client},
    {id:'city',header:'Ciudad',cell:row=>row.city},
    {id:'point',header:'Punto',cell:row=>row.point},
    {id:'date',header:'Fecha / Hora',cell:row=>formatDateTime(row.at)},
    {id:'status',header:'Resultado',cell:row=><RecordStatusBadge record={row}/>},
    {id:'detail',header:'Detalle',cell:row=><button type="button" className="bit-global-view"
      aria-label={`Ver registro ${row.identifier}`} aria-haspopup="dialog"
      aria-expanded={viewed?.id===row.id} aria-controls={viewed?.id===row.id?'bit-global-record':undefined}
      onClick={event=>openRecord(row.id,event.currentTarget)}>Ver <ChevronRight size={13} aria-hidden="true"/></button>},
  ];

  return <div className="bit-global-page nov-page cj-pilot" data-detail-open={viewed?'':undefined}>
    <div className="bit-global-topbar nov-topbar">
      <div>
        <h1 id="cj-page-title" tabIndex={-1}>Bitácora</h1>
        <p>Buscador global de registros operativos</p>
      </div>
      <div className="bit-global-scope nov-scope"><ShieldCheck size={16}/><span>Alcance operativo del usuario</span></div>
    </div>

    <KpiGrid label="Indicadores de bitácora">
      <KpiCard icon={FileSearch2} label="Resultados" value={formatNumber(metrics.total)} detail="registros encontrados" tone="info"/>
      <KpiCard icon={UserRound} label="Personas" value={formatNumber(metrics.people)} detail="registros" tone="success"/>
      <KpiCard icon={CarFront} label="Vehículos" value={formatNumber(metrics.vehicles)} detail="registros" tone="success"/>
      <KpiCard icon={Container} label="Contenedores" value={formatNumber(metrics.containers)} detail="registros" tone="accent"/>
      <KpiCard icon={Clock3} label="Último movimiento" value={metrics.lastUpdate?formatTime(metrics.lastUpdate):'Sin registros'} detail={metrics.lastUpdate?formatWeekdayDate(metrics.lastUpdate):'Sin datos'} tone="neutral"/>
    </KpiGrid>

    <div className="bit-global-layout">
      <section className="bit-global-search-card nov-main-card nov-tabs-end">
        <div className="bit-global-card-head">
          <div className="bit-global-card-title"><Search size={20}/><h3>Búsqueda global</h3></div>
        </div>

        <Tabs label="Tipo de registro" value={appliedFilters.type} onChange={selectType}
          items={[{value:'ALL',label:'Todos',icon:<LayoutList size={14}/>},{value:'PERSON',label:'Personas',icon:<UserRound size={14}/>},{value:'VEHICLE',label:'Vehículos',icon:<CarFront size={14}/>},{value:'CONTAINER',label:'Contenedores',icon:<Container size={14}/>}]}>
        <FilterAccordion id="bit-global-search-filters">
          <TextInput label="Buscar en bitácora" hideLabel startIcon={Search} value={filters.query} onChange={e=>set('query',e.target.value)} placeholder="Buscar por nombre, apellido, identificación, placa, contenedor…"/>

          <div className="cj-pilot__filters">
            <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={[{value:'',label:'Todas'},...cityOptions.map(c=>({value:c,label:c}))]}/></Field>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.company} onChange={value=>set('company',value)} searchPlaceholder="Buscar compañía…" options={[{value:'ALL',label:'Todas'},...companyOptions.map(c=>({value:c,label:c}))]}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.client} onChange={value=>setFilters(previous=>({...previous,client:value,point:''}))} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos'},...clientOptions.map(c=>({value:c,label:c}))]}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.point} onChange={value=>set('point',value)} disabled={!filters.client} placeholder={filters.client?'Seleccione un punto':'Seleccione un cliente primero'} searchPlaceholder="Buscar punto…" options={[{value:'',label:'Todos los puntos'},...pointOptions.map(point=>({value:point,label:point}))]}/></Field>
            <Field label="Estado / Resultado"><SearchableSelect ariaLabel="Estado / Resultado" showSearch={false} value={filters.status} onChange={value=>set('status',value as Filters['status'])} options={[{value:'ALL',label:'Todos'},{value:'AUTHORIZED',label:'Autorizado'},{value:'REGISTERED',label:'Registrado'},{value:'RELEASED',label:'Liberado'},{value:'UNDER_REVIEW',label:'En revisión'},{value:'RETAINED',label:'Retenido'}]}/></Field>
            <TextInput label="Nombres" value={filters.firstName} onChange={e=>set('firstName',e.target.value)} placeholder="Ej. Juan"/>
            <TextInput label="Apellidos" value={filters.lastName} onChange={e=>set('lastName',e.target.value)} placeholder="Ej. Pérez"/>
            <TextInput label="Identificación" value={filters.identifier} onChange={e=>set('identifier',e.target.value)} placeholder="CI / Placa / Contenedor"/>
            <DateInput key={`from-${dateReset}`} mode="date" label="Fecha desde" value={filters.dateFrom||null}
              dateError={showDateError&&invalidDates.dateFrom?'Ingrese una fecha válida.':undefined}
              onValueChange={value=>set('dateFrom',value??'')}
              onDateValidityChange={valid=>setInvalidDates(previous=>({...previous,dateFrom:!valid}))}/>
            <DateInput key={`to-${dateReset}`} mode="date" label="Fecha hasta" value={filters.dateTo||null}
              dateError={showDateError&&invalidDates.dateTo?'Ingrese una fecha válida.':undefined}
              onValueChange={value=>set('dateTo',value??'')}
              onDateValidityChange={valid=>setInvalidDates(previous=>({...previous,dateTo:!valid}))}/>
          </div>
          {dateError&&<div className="form-error" role="alert">{dateError}</div>}
          {exportNotice&&<div className="form-error" role="status">{exportNotice}</div>}

          <div className="bit-global-search-actions nov-actions">
            <button className="primary" type="button" onClick={search} disabled={!!dateError}><Search size={16}/>Buscar</button>
            <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
            <button type="button" className="export" onClick={()=>void exportCsv()} disabled={exportProgress!==null||!pageData.total}><Upload size={16}/>{exportProgress!==null?`Exportando${exportProgress?` ${exportProgress}`:''}…`:'Exportar'}</button>
          </div>
        </FilterAccordion>

        <div className="bit-global-results-card nov-results-card">
          <div className="bit-global-results-head nov-results-head">
            <h3 ref={resultsHeading} tabIndex={-1}>{liveLoaded?`Resultados (${pageData.total})`:'Resultados'}</h3>
            {rows.length>0&&<span>Ordenado por <strong>Fecha más reciente</strong></span>}
          </div>
          <DataTable caption="Registros de Bitácora" className="bit-global-results-table" columns={columns}
            rows={rows} getRowId={row=>row.id}
            onRowClick={(row,element)=>openRecord(row.id,element.querySelector<HTMLButtonElement>('.bit-global-view'))}
            loadingMessage={!liveLoaded&&!loadError?'Cargando registros de bitácora…':undefined}
            emptyMessage="No se encontraron registros con los filtros aplicados."
            error={loadError} onRetry={()=>{setLoadError('');setLoadAttempt(attempt=>attempt+1)}}/>
          <TablePagination total={pageData.total} page={Math.min(page,lastPage)} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
        </div>
        </Tabs>
      </section>


    </div>
    {viewed&&<SidePanel id="bit-global-record" mode="modal" size="lg" title={`${viewed.identifier} · ${typeLabel(viewed.type)}`}
      description="Detalle del registro · Solo lectura" onClose={()=>setViewedId('')}>
      <div className="bit-global-record">
        <div className="record-view-summary">
          <span className={`bit-global-type type-${viewed.type.toLowerCase()}`}>{iconByType(viewed.type)}{typeLabel(viewed.type)}</span>
          <strong>{viewed.label}</strong>
          <RecordStatusBadge record={viewed}/>
        </div>
        <dl className="bit-global-detail-list record-view-details">
          <div><dt><Building2 size={15}/>Cliente</dt><dd>{viewed.client}</dd></div>
          <div><dt><Briefcase size={15}/>Compañía</dt><dd>{viewed.company}</dd></div>
          <div><dt><MapPin size={15}/>Ciudad</dt><dd>{viewed.city}</dd></div>
          <div><dt><MapPin size={15}/>Punto</dt><dd>{viewed.point}</dd></div>
          <div><dt><Eye size={15}/>Identificador</dt><dd>{viewed.identifier}</dd></div>
          <div><dt><Tag size={15}/>Acreditación</dt><dd>{viewed.detailTag}</dd></div>
          <div><dt><CalendarDays size={15}/>Fecha / Hora</dt><dd>{formatDateTime(viewed.at)}</dd></div>
          <div><dt><ShieldCheck size={15}/>Estado</dt><dd>{viewed.lateExit&&viewed.status==='RELEASED'?'Salida tardía':statusLabel(viewed.status)}</dd></div>
          {viewed.lateExit ? <div><dt><ShieldCheck size={15}/>Motivo de salida tardía</dt><dd>{viewed.lateExitReason||'—'}</dd></div> : null}
        </dl>
        {viewed.dynamicFields?.length ? <div className="bit-global-timeline record-view-timeline">
          <h4>{viewed.exitFields?.length?'Campos del ingreso':'Campos registrados'}</h4>
          {viewed.dynamicFields.map(field=><article key={field.fieldId}>
            <i/><div><strong>{field.name}</strong><small>{field.value||'-'}</small></div>
          </article>)}
        </div> : null}
        {viewed.exitFields?.length ? <div className="bit-global-timeline record-view-timeline">
          <h4>Campos de la salida</h4>
          {viewed.exitFields.map(field=><article key={field.fieldId}>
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

function Field({label,children}:{label:string;children:ReactNode}){
  return <label className="bit-global-field nov-field"><span>{label}</span>{children}</label>
}
function ReadOnlyField({label,value}:{label:string;value:string}){
  return <TextInput label={label} value={value} disabled readOnly/>
}
