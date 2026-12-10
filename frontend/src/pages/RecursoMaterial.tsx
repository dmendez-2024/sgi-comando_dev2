import {useEffect,useRef,useState,type ReactNode} from 'react';
import {Boxes,ChevronRight,FilterX,Layers,Package,Search,Tag,RefreshCw} from 'lucide-react';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/DescriptionList.css';
import './RecursoMaterial.css';
import {api,ApiError,getUser} from '../api';
import {materialResources,MATERIAL_CONDITIONS,type MaterialDetail,type MaterialFilters,type MaterialItem,type MaterialList,type MaterialPost,type MaterialQuery,type MaterialReport} from '../lib/materialResources';
import {KpiCard,KpiGrid} from '../ui/KpiCard';
import {Button} from '../ui/Button';
import {TextInput} from '../ui/Field';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import {StatusBadge} from '../ui/StatusBadge';
import {Tabs} from '../ui/Tabs';
import FeedbackNotice from '../ui/FeedbackNotice';
import DataTable,{type DataTableColumn} from '../ui/DataTable';
import TablePagination,{PAGE_SIZE} from '../components/TablePagination';
import SidePanel from '../ui/SidePanel';
import {formatNumber} from '../lib/format';

const VIEWS=[{value:'IDENTIFIED',label:'Identificados',icon:<Tag size={14}/>},{value:'FUNGIBLE',label:'Fungibles',icon:<Package size={14}/>},{value:'LOTTED',label:'Loteados',icon:<Layers size={14}/>}];
const DELIVERY:Record<string,string>={PENDING:'Pendiente de envío',DELIVERED:'Enviado a RRMM',FAILED:'Envío fallido',NOT_REQUIRED:'No requiere envío'};
const date=(value:string|null)=>value?new Date(value).toLocaleString('es-EC'):'Sin consulta';
const quantity=new Intl.NumberFormat('es-EC',{maximumFractionDigits:4});
const errorMessage=(error:unknown)=>error instanceof ApiError&&error.status===403?'Su usuario no tiene acceso a esta consulta.':error instanceof ApiError&&error.status===404?'El registro ya no está disponible o está fuera de su alcance.':'No se pudo cargar la información. Intente nuevamente.';
function Condition({value}:{value:string|null}){return <StatusBadge label={value?MATERIAL_CONDITIONS[value]??value:'Sin verificación'} tone={!value?'neutral':value==='GOOD'?'success':value==='DAMAGED'||value==='MISSING'?'danger':'warning'}/>}
function Field({label,children}:{label:string;children:ReactNode}){return <div className="nov-field"><span>{label}</span>{children}</div>}
function options(posts:MaterialPost[],field:'company'|'client'|'point'|'post'){
 const out=new Map<string,string>();for(const post of posts){const id=post[`${field}Id`],name=post[`${field}Name`];if(id&&name)out.set(id,name);}
 return [{value:'',label:'Todos'},...Array.from(out,([value,label])=>({value,label})).sort((a,b)=>a.label.localeCompare(b.label))];
}

export default function RecursoMaterial(){
 const user=getUser();
 const [filters,setFilters]=useState<MaterialFilters|null>(null),[filterError,setFilterError]=useState('');
 const [draft,setDraft]=useState<MaterialQuery>({type:'IDENTIFIED'}),[applied,setApplied]=useState<MaterialQuery>({type:'IDENTIFIED'});
 const [data,setData]=useState<MaterialList|null>(null),[loading,setLoading]=useState(true),[error,setError]=useState('');
 const [page,setPage]=useState(0),[size,setSize]=useState(PAGE_SIZE),[revision,setRevision]=useState(0);
 const [selected,setSelected]=useState<MaterialItem|null>(null),trigger=useRef<HTMLButtonElement|null>(null);
 useEffect(()=>{let active=true;setFilters(null);setFilterError('');materialResources.filters().then(value=>{if(active)setFilters(value)}).catch(e=>{if(active)setFilterError(errorMessage(e))});return()=>{active=false}},[user,revision]);
 useEffect(()=>{let active=true;setLoading(true);setData(null);setError('');materialResources.list(applied,page,size).then(value=>{if(active)setData(value)}).catch(e=>{if(active)setError(errorMessage(e))}).finally(()=>{if(active)setLoading(false)});return()=>{active=false}},[applied,page,size,user,revision]);
 useEffect(()=>{setSelected(null)},[user]);
 const posts=filters?.posts??[],companyPosts=posts.filter(p=>!draft.companyId||p.companyId===draft.companyId),clientPosts=companyPosts.filter(p=>!draft.clientId||p.clientId===draft.clientId),pointPosts=clientPosts.filter(p=>!draft.pointId||p.pointId===draft.pointId);
 function update(key:keyof MaterialQuery,value:string){setDraft(previous=>({...previous,[key]:value,...(key==='companyId'?{clientId:'',pointId:'',postId:''}:key==='clientId'?{pointId:'',postId:''}:key==='pointId'?{postId:''}:{})}))}
 function open(row:MaterialItem,element:HTMLButtonElement|null){trigger.current=element;setSelected(row)}
 function close(){setSelected(null);requestAnimationFrame(()=>trigger.current?.focus())}
 const columns:DataTableColumn<MaterialItem>[]=[
  {id:'code',header:'Código',rowHeader:true,cell:row=><><strong>{row.code}</strong><small>{row.description}</small></>},
  {id:'location',header:'Ubicación',cell:row=><><strong>{row.companyName}</strong><small>{row.clientName??'Sin cliente'} · {row.pointName}</small><small>{row.postCode} · {row.postName}</small></>},
  {id:'quantity',header:'Cantidad',align:'end',cell:row=>quantity.format(row.quantity)},
  {id:'serial',header:'Serie / lote',cell:row=>row.serialNumber??row.lotCode??'—'},
  {id:'condition',header:'Última verificación',cell:row=>row.recordType==='IDENTIFIED'?<><Condition value={row.condition}/><small>{row.reportedAt?date(row.reportedAt):'Sin relevo registrado'}</small></>:'No aplica'},
  {id:'snapshot',header:'Consulta a RRMM',cell:row=><><StatusBadge label={row.current?'En última copia':'Solo histórico'} tone={row.current?'info':'neutral'}/><small>{date(row.fetchedAt)}</small></>},
  {id:'action',header:'Detalle',cell:row=><button type="button" className="cj-rm-view" aria-haspopup="dialog" aria-label={`Ver material ${row.code} en ${row.postCode}`} onClick={event=>{event.stopPropagation();open(row,event.currentTarget)}}>Ver<ChevronRight size={14} aria-hidden="true"/></button>},
 ];
 return <div className="nov-page cj-pilot cj-rm-page">
  <div className="nov-topbar cj-rm-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Recurso Material</h1><p>Materiales por puesto y verificaciones de los relevos dentro de su alcance.</p></div><Button icon={RefreshCw} onClick={()=>{setSelected(null);setRevision(value=>value+1)}}>Actualizar vista</Button></div>
  <FeedbackNotice tone="info" message="Se muestran las últimas consultas guardadas a RRMM y el historial local de relevos. La fecha de consulta indica la antigüedad de la copia."/>
  {filterError&&<FeedbackNotice tone="error" message={filterError}/>}
  {filters&&<p role="status">Puestos con consulta guardada: {formatNumber(filters.consultedPosts)} de {formatNumber(filters.totalPosts)}. {filters.totalPosts>filters.consultedPosts?'Los puestos sin consulta todavía no tienen inventario confirmado.':''}</p>}
  <KpiGrid label="Indicadores de los resultados filtrados">{[['Registros','records'],['Identificados','identified'],['Fungibles','fungible'],['Loteados','lotted'],['Última verificación con novedad','novelties'],['Sin verificación','unverified']].map(([label,key])=><KpiCard key={key} icon={Boxes} label={label} value={loading||!data?'—':formatNumber(data.metrics[key as keyof typeof data.metrics])} detail="Resultados filtrados" tone="info"/>)}</KpiGrid>
  <section className="nov-main-card nov-tabs-end"><Tabs label="Tipo de recurso" items={VIEWS} value={draft.type??'IDENTIFIED'} onChange={type=>{const next={...draft,type,condition:''};setDraft(next);setApplied(next);setPage(0)}}>
   <form onSubmit={event=>{event.preventDefault();setApplied({...draft});setPage(0)}}><FilterAccordion id="cj-rm-search-filters">
    <TextInput label="Buscar material" startIcon={Search} placeholder="Código, producto, serie o lote" value={draft.q??''} onChange={event=>update('q',event.currentTarget.value)} maxLength={200}/>
    <div className="cj-pilot__filters">
     <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" options={options(posts,'company')} value={draft.companyId??''} onChange={value=>update('companyId',value)}/></Field>
     <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" options={options(companyPosts,'client')} value={draft.clientId??''} onChange={value=>update('clientId',value)}/></Field>
     <Field label="Punto"><SearchableSelect ariaLabel="Punto" options={options(clientPosts,'point')} value={draft.pointId??''} onChange={value=>update('pointId',value)}/></Field>
     <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" options={options(pointPosts,'post')} value={draft.postId??''} onChange={value=>update('postId',value)}/></Field>
     {draft.type==='IDENTIFIED'&&<Field label="Última condición"><SearchableSelect ariaLabel="Última condición" showSearch={false} options={[{value:'',label:'Todas'},{value:'NOVELTY',label:'Con novedad'},{value:'UNVERIFIED',label:'Sin verificación'},...Object.entries(MATERIAL_CONDITIONS).map(([value,label])=>({value,label}))]} value={draft.condition??''} onChange={value=>update('condition',value)}/></Field>}
    </div><div className="nov-actions"><button type="submit" className="primary"><Search size={16}/>Buscar</button><button type="button" onClick={()=>{const next={type:draft.type};setDraft(next);setApplied(next);setPage(0)}}><FilterX size={16}/>Limpiar filtros</button></div>
   </FilterAccordion></form>
   {error&&<FeedbackNotice tone="error" message={error} action={{label:'Reintentar',onClick:()=>setRevision(value=>value+1)}}/>}
   <div className="nov-results-card" aria-busy={loading}><div className="nov-results-head"><h3>Materiales {data?`(${formatNumber(data.total)})`:''}</h3></div>
    {loading?<p role="status">Cargando materiales…</p>:!error&&<><div className="nov-table-wrap"><DataTable caption="Materiales dentro de su alcance" className="cj-rm-table" columns={columns} rows={data?.items??[]} getRowId={row=>row.id} emptyMessage="No hay materiales guardados que coincidan con los filtros." onRowClick={(row,element)=>open(row,element.querySelector<HTMLButtonElement>('.cj-rm-view'))}/></div><TablePagination total={data?.total??0} page={page} size={size} onChange={setPage} onSizeChange={value=>{setSize(value);setPage(0)}}/></>}
   </div>
  </Tabs></section>
  {selected&&<MaterialDetailPanel key={`${user}:${selected.id}`} id={selected.id} title={`${selected.code} · ${selected.description}`} onClose={close}/>}
 </div>;
}

function MaterialDetailPanel({id,title,onClose}:{id:string;title:string;onClose:()=>void}){
 const [page,setPage]=useState(0),[size,setSize]=useState(20),[revision,setRevision]=useState(0),[data,setData]=useState<MaterialDetail|null>(null),[error,setError]=useState('');
 useEffect(()=>{let active=true;setData(null);setError('');materialResources.detail(id,page,size).then(value=>{if(active)setData(value)}).catch(e=>{if(active)setError(errorMessage(e))});return()=>{active=false}},[id,page,size,revision]);
 return <SidePanel id="cj-rm-asset-detail" mode="modal" size="lg" title={title} description="Inventario local e historial de verificaciones del puesto" onClose={onClose}>
  {error?<FeedbackNotice tone="error" message={error} action={{label:'Reintentar',onClick:()=>setRevision(value=>value+1)}}/>:!data?<p role="status">Cargando detalle…</p>:<div className="cj-rm-stack">
   <dl className="cj-description-list">{[['Compañía',data.item.companyName],['Cliente',data.item.clientName??'Sin cliente'],['Punto',data.item.pointName],['Puesto',`${data.item.postCode} · ${data.item.postName}`],['Cantidad',quantity.format(data.item.quantity)],['Serie / lote',data.item.serialNumber??data.item.lotCode??'—'],['Última consulta a RRMM',date(data.item.fetchedAt)],['Presencia en copia',data.item.current?'En última copia válida':'Solo aparece en el historial']].map(([label,value])=><div className="cj-description-list__item" key={label}><dt className="cj-description-list__label">{label}</dt><dd className="cj-description-list__value">{value}</dd></div>)}</dl>
   {data.item.recordType==='IDENTIFIED'?<><h2>Verificaciones de relevos</h2><p>Una novedad registrada no implica una alerta abierta. Se incluyen verificaciones conformes y reportes pendientes de envío.</p>{data.reports.map(report=><Report key={report.id} report={report}/>)}{!data.reports.length&&<p>Sin verificaciones registradas para este material en el puesto.</p>}<TablePagination total={data.total} page={page} size={size} onChange={setPage} onSizeChange={value=>{setSize(value);setPage(0)}}/></>:<FeedbackNotice tone="info" message="Este material se registra como saldo por puesto. No tiene verificaciones individuales de relevo."/>}
  </div>}
 </SidePanel>;
}
function Report({report}:{report:MaterialReport}){
 const [photos,setPhotos]=useState(false);
 return <article className="cj-rm-card"><div className="cj-rm-card__head"><h3>{date(report.reportedAt)}</h3><p>{report.reporterName}</p></div><div className="cj-rm-pad cj-rm-stack"><Condition value={report.condition}/>{report.previousCondition&&<p>Condición anterior: {MATERIAL_CONDITIONS[report.previousCondition]??report.previousCondition}</p>}<p className="cj-rm-observation">{report.observation||'Sin observación.'}</p><StatusBadge label={DELIVERY[report.deliveryStatus]??report.deliveryStatus} tone={report.deliveryStatus==='FAILED'?'danger':report.deliveryStatus==='DELIVERED'?'success':'neutral'}/>{report.deliveryStatus==='FAILED'&&<p>Intentos de envío: {report.deliveryAttempts}. El reporte permanece guardado en Comando.</p>}{report.photoIds.length?<><Button aria-expanded={photos} onClick={()=>setPhotos(value=>!value)}>{photos?'Ocultar fotos':`Ver fotos (${report.photoIds.length})`}</Button>{photos&&<div className="cj-rm-photos">{report.photoIds.map(photo=><MaterialPhoto key={photo} eventId={report.eventId} photoId={photo}/>)}</div>}</>:<p>Sin fotos adjuntas.</p>}</div></article>;
}
function MaterialPhoto({eventId,photoId}:{eventId:string;photoId:string}){
 const [url,setUrl]=useState(''),[error,setError]=useState(''),[revision,setRevision]=useState(0);
 useEffect(()=>{let active=true,objectUrl='';setUrl('');setError('');api.operationalEventEvidenceImage(eventId,photoId).then(blob=>{if(active){objectUrl=URL.createObjectURL(blob);setUrl(objectUrl)}}).catch(e=>{if(active)setError(errorMessage(e))});return()=>{active=false;if(objectUrl)URL.revokeObjectURL(objectUrl)}},[eventId,photoId,revision]);
 return error?<FeedbackNotice tone="error" message={error} action={{label:'Reintentar foto',onClick:()=>setRevision(value=>value+1)}}/>:url?<img src={url} alt="Foto del material adjunta al relevo"/>:<p role="status">Cargando foto…</p>;
}
