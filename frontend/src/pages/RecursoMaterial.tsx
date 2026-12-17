import {useEffect,useId,useRef,useState,type KeyboardEvent,type ReactNode} from 'react';
import {createPortal} from 'react-dom';
import {ArrowRight,Boxes,Camera,Download,Eye,Inbox,Package,Radio,ScanLine,Search,SearchX,Shield,TriangleAlert,Wrench,X} from 'lucide-react';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/Dialog.css';
import '../ui/ThemeSelect.css';
import './RecursoMaterial.css';
import {api,ApiError,getUser} from '../api';
import {materialResources,MATERIAL_CONDITIONS,ASSET_STATUS,MOVEMENT_TYPES,MOVEMENT_STATUS,ALERT_SOURCES,DOCUMENT_TYPES,type AssetAlert,type AssetDetail,type AssetList,type AssetMetrics,type AssetQuery,type MaterialDetail,type MaterialFilters,type MaterialItem,type MaterialList,type MaterialPost,type MaterialReport,type RrmmAsset} from '../lib/materialResources';
import {KpiCard,KpiGrid} from '../ui/KpiCard';
import {Button} from '../ui/Button';
import {Checkbox,TextInput} from '../ui/Field';
import SearchableSelect from '../ui/SearchableSelect';
import {StatusBadge} from '../ui/StatusBadge';
import {Tabs} from '../ui/Tabs';
import FeedbackNotice from '../ui/FeedbackNotice';
import DataTable,{type DataTableColumn} from '../ui/DataTable';
import TablePagination,{PAGE_SIZE} from '../components/TablePagination';
import {useModal} from '../ui/useModal';
import {formatNumber} from '../lib/format';
import {exportCsvInBatches} from '../utils/exportCsv';

/**
 * Recurso Material · diseño tomado de «Control de Activos» de SIC: Recursos Materiales. Solo consulta.
 * Identificados: Control de Activos de SIC: RRMM (SGI_COM_SIC_RRMM_0004 listado y 0005 ficha) a través de la API de
 * Comando (/api/material-resources/assets), solo los activos asignados a puestos dentro del alcance del usuario.
 * Fungibles y loteados: copia local por puesto (/api/material-resources). La condición del último relevo y el
 * histórico de relevos salen de Comando.
 */

type View='IDENTIFIED'|'FUNGIBLE'|'LOTTED'|'SERVICE';
type SearchBy='code'|'serial'|'product'|'tag';
type Match='contains'|'exact';
const VIEWS:ReadonlyArray<{value:View;label:string;disabled?:boolean}>=[{value:'IDENTIFIED',label:'Identificados'},{value:'FUNGIBLE',label:'Fungibles'},{value:'LOTTED',label:'Loteados'},{value:'SERVICE',label:'Servicios',disabled:true}];
const SEARCH_BY:ReadonlyArray<{value:SearchBy;label:string;field:string;placeholder:string}>=[
 {value:'code',label:'Código',field:'Código del activo',placeholder:'Ej. ACT-UAT-A15-01'},
 {value:'serial',label:'Serie',field:'Serie del activo',placeholder:'Ej. GTQ4237'},
 {value:'product',label:'Producto',field:'Producto',placeholder:'Ej. Auto'},
 {value:'tag',label:'Tag',field:'Tag del activo',placeholder:'Ej. Vehículos'},
];
const MATCHES:ReadonlyArray<{value:Match;label:string}>=[{value:'contains',label:'Contiene'},{value:'exact',label:'Exacta'}];
const DELIVERY:Record<string,string>={PENDING:'Pendiente de envío',DELIVERED:'Enviado a RRMM',FAILED:'Envío fallido',NOT_REQUIRED:'No requiere envío'};
const NO_DATA='Sin dato de RRMM';
const ONLY_POSTS='Comando muestra solo los activos asignados a puestos';
const date=(value:string|null|undefined)=>value?new Date(value).toLocaleString('es-EC',{day:'numeric',month:'short',year:'numeric',hour:'numeric',minute:'2-digit'}):'Sin consulta';
/** Fecha sin hora (AAAA-MM-DD) en el día local, sin desfase de zona. */
const day=(value:string)=>{const [y,m,d]=value.slice(0,10).split('-').map(Number);return new Date(y,m-1,d).toLocaleDateString('es-EC',{day:'numeric',month:'short',year:'numeric'})};
const todayIso=()=>new Date().toLocaleDateString('en-CA');
const quantity=new Intl.NumberFormat('es-EC',{maximumFractionDigits:4});
const km=new Intl.NumberFormat('es-EC',{maximumFractionDigits:1});
function ago(value:string){const days=Math.floor((Date.now()-new Date(value).getTime())/86_400_000);return days<=0?'Hoy':`Hace ${days} d`}
const errorMessage=(error:unknown)=>error instanceof ApiError&&error.status===403?'Su usuario no tiene acceso a esta consulta.':error instanceof ApiError&&error.status===404?'El registro ya no está disponible o está fuera de su alcance.':error instanceof ApiError&&error.status===502?'SIC: Recursos Materiales no respondió. Intente nuevamente.':'No se pudo cargar la información. Intente nuevamente.';
function Condition({value}:{value:string|null}){return value?<StatusBadge label={MATERIAL_CONDITIONS[value]??value} tone={value==='GOOD'?'success':value==='DAMAGED'||value==='MISSING'?'danger':'warning'}/>:<span className="cj-rm-muted">—</span>}
/** Fungibles y loteados: en Comando solo llegan tenencias asignadas a un puesto (SGI_COM_SIC_RRMM_0001: status=ASSIGNED). */
function AssetState({item}:{item:MaterialItem}){return item.current?<StatusBadge label="Asignado" tone="info"/>:<StatusBadge label="Solo histórico" tone="neutral"/>}
/** Estado logístico que entrega SIC: RRMM. */
function RrmmStatus({asset}:{asset:RrmmAsset}){
 if(asset.historical)return <StatusBadge label="Egresado / de baja" tone="neutral"/>;
 const status=asset.status??'';
 const badge=<StatusBadge label={ASSET_STATUS[status]??(status||'—')} tone={status==='AVAILABLE'?'success':status==='ASSIGNED'?'info':status==='IN_TRANSIT'?'warning':status==='UNAVAILABLE'?'danger':'neutral'}/>;
 return asset.unavailableReason?<span title={asset.unavailableReason}>{badge}</span>:badge;
}
/** Por atender: alertas abiertas en SIC: RRMM (documentos vencidos, novedades de relevo, etc.). */
function AssetAttention({count}:{count:number}){return count>0?<StatusBadge label={`Sí · ${count}`} tone="danger"/>:<StatusBadge label="No" tone="neutral"/>}
/** Por atender en fungibles/loteados: el último relevo reportó novedad. */
const hasNovelty=(condition:string|null|undefined)=>!!condition&&condition!=='GOOD';
/** Alerta armada desde un relevo con novedad (origen SGI: Operador). */
function ReliefAlert({report,resolved}:{report:MaterialReport;resolved?:boolean}){
 const label=MATERIAL_CONDITIONS[report.condition]??report.condition,danger=report.condition==='DAMAGED'||report.condition==='MISSING';
 return <div className={`cj-rm-alert ${danger?'':'cj-rm-alert--warning'} ${resolved?'cj-rm-alert--resolved':''}`.trim()} role="note">
  <div className="cj-rm-alert__body"><strong>Novedad reportada en relevo: {report.observation||label}</strong><small>{label} · SGI: Operador · {report.reporterName} · {date(report.reportedAt)}</small></div>
  {resolved!==undefined&&<StatusBadge label={resolved?'Resuelta':'Abierta'} tone={resolved?'success':'warning'}/>}
 </div>;
}
/** Alerta de SIC: RRMM; la severidad define el color de la tarjeta. */
function RrmmAlert({alert,showStatus}:{alert:AssetAlert;showStatus?:boolean}){
 const danger=alert.severity==='HIGH'||alert.severity==='CRITICAL',resolved=alert.status==='RESOLVED';
 const source=alert.sourceSystem?ALERT_SOURCES[alert.sourceSystem]??alert.sourceSystem:null;
 return <div className={`cj-rm-alert ${danger?'':'cj-rm-alert--warning'} ${resolved?'cj-rm-alert--resolved':''}`.trim()} role="note">
  <div className="cj-rm-alert__body"><strong>{alert.description||alert.alertType||'Alerta'}</strong>
   <small>{[source,`Creada ${date(alert.createdAt)}`,resolved&&alert.resolvedAt?`Resuelta ${date(alert.resolvedAt)}`:null].filter(Boolean).join(' · ')}</small>
   {resolved&&alert.resolutionNote&&<small>{alert.resolutionNote}</small>}</div>
  {showStatus&&<StatusBadge label={resolved?'Resuelta':'Abierta'} tone={resolved?'success':'warning'}/>}
 </div>;
}
function Field({label,children}:{label:string;children:ReactNode}){return <div className="nov-field"><span>{label}</span>{children}</div>}
function options(posts:MaterialPost[],field:'company'|'client'|'point'|'post'){
 const out=new Map<string,string>();for(const post of posts){const id=post[`${field}Id`],name=post[`${field}Name`];if(id&&name)out.set(id,name);}
 return [{value:'',label:'Todos'},...Array.from(out,([value,label])=>({value,label})).sort((a,b)=>a.label.localeCompare(b.label))];
}
const movementLabel=(type:string|null)=>type?MOVEMENT_TYPES[type]??type:'—';

/** Control segmentado (§5.8): radiogroup con flechas; las opciones sin soporte en Comando quedan deshabilitadas. */
function Segmented<V extends string>({label,items,value,onChange}:{label:string;items:ReadonlyArray<{value:V;label:string;disabled?:boolean}>;value:V;onChange:(value:V)=>void}){
 const refs=useRef<Array<HTMLButtonElement|null>>([]);
 const enabled=items.map((item,index)=>({item,index})).filter(entry=>!entry.item.disabled);
 function onKeyDown(event:KeyboardEvent<HTMLButtonElement>,index:number){
  const position=enabled.findIndex(entry=>entry.index===index);let next:number;
  if(event.key==='ArrowRight')next=(position+1)%enabled.length;else if(event.key==='ArrowLeft')next=(position-1+enabled.length)%enabled.length;else return;
  event.preventDefault();const target=enabled[next];onChange(target.item.value);refs.current[target.index]?.focus();
 }
 return <div className="cj-segmented cj-segmented--sm" role="radiogroup" aria-label={label}>{items.map((item,index)=><button key={item.value} ref={element=>{refs.current[index]=element}} type="button" role="radio" className="cj-segmented__option" aria-checked={item.value===value} disabled={item.disabled} title={item.disabled?'Aún no disponible en Comando':undefined} tabIndex={item.value===value?0:-1} onClick={()=>onChange(item.value)} onKeyDown={event=>onKeyDown(event,index)}>{item.label}</button>)}</div>;
}

type Selected={kind:'asset';row:RrmmAsset}|{kind:'stock';row:MaterialItem};
const LOCATION_KEYS=['companyId','clientId','pointId','postId'] as const;

export default function RecursoMaterial(){
 const user=getUser();
 const [filters,setFilters]=useState<MaterialFilters|null>(null),[filterError,setFilterError]=useState('');
 const [draft,setDraft]=useState<AssetQuery>({type:'IDENTIFIED',searchBy:'code'}),[applied,setApplied]=useState<AssetQuery>({type:'IDENTIFIED',searchBy:'code'});
 const searchRef=useRef<HTMLInputElement>(null),openSingle=useRef(false);
 const [quickOpen,setQuickOpen]=useState(false),[quickCode,setQuickCode]=useState(''),[exporting,setExporting]=useState<string|null>(null),[exportNotice,setExportNotice]=useState('');
 const [assets,setAssets]=useState<AssetList|null>(null),[data,setData]=useState<MaterialList|null>(null),[kpi,setKpi]=useState<AssetMetrics|null>(null);
 const [loading,setLoading]=useState(true),[error,setError]=useState('');
 const [page,setPage]=useState(0),[size,setSize]=useState(PAGE_SIZE),[revision,setRevision]=useState(0);
 const [selected,setSelected]=useState<Selected|null>(null),trigger=useRef<HTMLButtonElement|null>(null);
 const appliedIdentified=(applied.type??'IDENTIFIED')==='IDENTIFIED';
 useEffect(()=>{let active=true;setFilters(null);setFilterError('');materialResources.filters().then(value=>{if(active)setFilters(value)}).catch(e=>{if(active)setFilterError(errorMessage(e))});return()=>{active=false}},[user,revision]);
 useEffect(()=>{
  // Se conservan los resultados visibles mientras llega la consulta nueva (sin vaciar la tabla ni los indicadores al
  // cambiar un filtro o la página); solo se descarta la lista del otro tipo de recurso.
  let active=true;setLoading(true);setError('');if(appliedIdentified)setData(null);else setAssets(null);
  const job=appliedIdentified
   ?materialResources.assets(applied,page,size).then(value=>{if(active)setAssets(value)})
   :materialResources.list(applied,page,size).then(value=>{if(active)setData(value)});
  job.catch(e=>{if(active)setError(errorMessage(e))}).finally(()=>{if(active)setLoading(false)});
  return()=>{active=false};
 },[applied,appliedIdentified,page,size,user,revision]);
 // En Fungibles y Loteados los indicadores siguen siendo de activos identificados (RRMM), con los filtros de ubicación.
 const locationKey=LOCATION_KEYS.map(key=>applied[key]??'').join('|');
 useEffect(()=>{
  if(appliedIdentified){setKpi(null);return}
  let active=true;
  const query:AssetQuery={};for(const key of LOCATION_KEYS)query[key]=applied[key];
  materialResources.assets(query,0,1).then(value=>{if(active)setKpi(value.metrics)}).catch(()=>undefined);
  return()=>{active=false};
  // eslint-disable-next-line react-hooks/exhaustive-deps
 },[appliedIdentified,locationKey,user,revision]);
 useEffect(()=>{setSelected(null)},[user]);
 // Escaneo: si el código leído deja un solo activo, se abre su detalle.
 useEffect(()=>{if(!openSingle.current||loading||!assets)return;openSingle.current=false;if(assets.items.length===1){trigger.current=null;setSelected({kind:'asset',row:assets.items[0]})}},[assets,loading]);
 const type=(draft.type??'IDENTIFIED') as View,identified=type==='IDENTIFIED';
 const searchBy=(draft.searchBy&&draft.searchBy!=='any'?draft.searchBy:'code') as SearchBy;
 const field=SEARCH_BY.find(item=>item.value===searchBy)??SEARCH_BY[0];
 const posts=filters?.posts??[],companyPosts=posts.filter(p=>!draft.companyId||p.companyId===draft.companyId),clientPosts=companyPosts.filter(p=>!draft.clientId||p.clientId===draft.clientId),pointPosts=clientPosts.filter(p=>!draft.pointId||p.pointId===draft.pointId);
 function update(key:keyof AssetQuery,value:string){setDraft(previous=>({...previous,[key]:value,...(key==='companyId'?{clientId:'',pointId:'',postId:''}:key==='clientId'?{pointId:'',postId:''}:key==='pointId'?{postId:''}:{})}))}
 // Filtra sin botón, como en SIC: espera un momento después de escribir o de elegir un filtro.
 useEffect(()=>{const timer=window.setTimeout(()=>{setApplied(previous=>JSON.stringify(previous)===JSON.stringify(draft)?previous:{...draft});setPage(0)},350);return()=>window.clearTimeout(timer)},[draft]);
 function changeView(next:View){const value={...draft,type:next,condition:''};setDraft(value);setApplied(value);setPage(0)}
 /** Escanear código: abre «Lectura rápida»; el lector USB/Bluetooth escribe como teclado en ese campo y envía Enter. */
 function startScan(){setQuickOpen(true);requestAnimationFrame(()=>{searchRef.current?.focus();searchRef.current?.select()})}
 /** Consultar: busca el código o la serie leída y, si queda un solo activo, abre su detalle. */
 function consult(){
  const code=quickCode.trim();if(!code)return;
  const next={...draft,type:'IDENTIFIED',q:code,searchBy:'any',exact:''};setDraft(next);setApplied(next);setPage(0);openSingle.current=true;
  // El texto queda seleccionado: la siguiente lectura lo reemplaza.
  requestAnimationFrame(()=>searchRef.current?.select());
 }
 async function exportCsv(){
  if(exporting!==null)return;setExportNotice('');setExporting('');
  const query={...applied},type=(query.type??'IDENTIFIED') as View,BATCH=100;
  const progress=(done:number,all:number)=>setExporting(`${formatNumber(done)} de ${formatNumber(all)}`);
  try{
   const result=type==='IDENTIFIED'?await exportCsvInBatches<RrmmAsset>({
    filename:'recurso-material-identificados.csv',
    header:['Código','Categoría','Producto','Modelo','Serie','Estado','Alertas abiertas','Compañía','Cliente','Punto','Puesto','Último relevo','Condición','Observación','Último movimiento','Tipo de movimiento','Fecha del movimiento'],
    fetchPage:async offset=>{const block=await materialResources.assets(query,Math.floor(offset/BATCH),BATCH);return {items:block.items,total:block.total}},
    batchSize:BATCH,
    idOf:row=>row.id,
    toRows:row=>[[row.assetCode,row.category??'',row.productName??'',row.variantName??'',row.serialNumber??'',row.historical?'Egresado / de baja':ASSET_STATUS[row.status??'']??row.status??'',row.openAlerts,row.companyName,row.clientName??'',row.pointName,`${row.postCode} · ${row.postName}`,row.reportedAt?date(row.reportedAt):'Sin verificación',row.condition?MATERIAL_CONDITIONS[row.condition]??row.condition:'',row.observation??'',row.lastMovementCode??'',row.lastMovementType?movementLabel(row.lastMovementType):'',row.lastMovementAt?date(row.lastMovementAt):'']],
    onProgress:progress,
   }):await exportCsvInBatches<MaterialItem>({
    filename:`recurso-material-${type==='FUNGIBLE'?'fungibles':'loteados'}.csv`,
    header:['Código','Producto','Serie / lote','Cantidad','Compañía','Cliente','Punto','Puesto','En copia vigente','Última consulta a RRMM'],
    fetchPage:async offset=>{const block=await materialResources.list(query,Math.floor(offset/BATCH),BATCH);return {items:block.items,total:block.total}},
    batchSize:BATCH,
    idOf:row=>row.id,
    toRows:row=>[[row.code,row.description,row.lotCode??row.serialNumber??'',quantity.format(row.quantity),row.companyName,row.clientName??'',row.pointName,`${row.postCode} · ${row.postName}`,row.current?'Sí':'No',row.fetchedAt?date(row.fetchedAt):'']],
    onProgress:progress,
   });
   if(result.truncated)setExportNotice(`Se exportaron ${formatNumber(result.exported)} de ${formatNumber(result.total)} registros (máximo por archivo). Acote los filtros para exportar el resto.`);
  }catch{setExportNotice('No fue posible exportar los materiales.')}
  finally{setExporting(null)}
 }
 function open(next:Selected,element:HTMLButtonElement|null){trigger.current=element;setSelected(next)}
 function close(){setSelected(null);requestAnimationFrame(()=>trigger.current?.focus())}
 const viewButton=(next:Selected,code:string,postCode:string)=><button type="button" className="cj-rm-view" aria-haspopup="dialog" aria-label={`Ver material ${code} en ${postCode}`} onClick={event=>{event.stopPropagation();open(next,event.currentTarget)}}><Eye size={14} aria-hidden="true"/>Ver</button>;
 /** Ubicación: ancho limitado; un nombre de punto largo se corta con «…» y se lee completo al pasar el mouse. */
 const location=(row:{postCode:string;companyName:string;pointName:string})=>{const place=`${row.companyName} · ${row.pointName}`;return <><span className="cj-rm-clip" title={`Puesto · ${row.postCode}`}>Puesto · {row.postCode}</span><small className="cj-rm-clip" title={place}>{place}</small></>};
 const identifiedColumns:DataTableColumn<RrmmAsset>[]=[
  {id:'code',header:'Código',rowHeader:true,cell:row=><><strong>{row.assetCode}</strong><small>{row.category??'Sin categoría'}</small></>},
  {id:'product',header:'Producto',cell:row=><><span>{row.productName??'—'}</span><small>{row.variantName??row.productCode??'—'}</small></>},
  {id:'serial',header:'Serie',cell:row=>row.serialNumber??<span className="cj-rm-muted">—</span>},
  {id:'state',header:'Estado',cell:row=><RrmmStatus asset={row}/>},
  {id:'attention',header:'Por atender',cell:row=><AssetAttention count={row.openAlerts}/>},
  {id:'location',header:'Ubicación actual / Asignado a',cell:location},
  {id:'relief',header:'Último relevo',cell:row=>row.reportedAt?<><span className="cj-rm-link">{ago(row.reportedAt)}</span><small>{date(row.reportedAt)}</small></>:<><span className="cj-rm-link">Sin verificación</span><small>—</small></>},
  {id:'condition',header:'Condición',cell:row=><Condition value={row.condition}/>},
  {id:'movement',header:'Último movimiento',cell:row=>row.lastMovementCode?<><span>{row.lastMovementCode}</span><small>{movementLabel(row.lastMovementType)}{row.lastMovementAt?` · ${date(row.lastMovementAt)}`:''}</small></>:<span className="cj-rm-muted">—</span>},
  {id:'action',header:'Acción',cell:row=>viewButton({kind:'asset',row},row.assetCode,row.postCode)},
 ];
 const stockColumns:DataTableColumn<MaterialItem>[]=[
  {id:'code',header:'Código',rowHeader:true,cell:row=><><strong>{row.code}</strong><small>{row.current?'En última copia':'Solo histórico'}</small></>},
  {id:'product',header:'Producto',cell:row=><><span>{row.description}</span><small>Consulta: {date(row.fetchedAt)}</small></>},
  {id:'lot',header:type==='LOTTED'?'Lote':'Serie / lote',cell:row=>row.lotCode??row.serialNumber??<span className="cj-rm-muted">—</span>},
  {id:'location',header:'Ubicación actual',cell:location},
  {id:'quantity',header:'Cantidad',align:'end',cell:row=>quantity.format(row.quantity)},
  {id:'action',header:'Acción',cell:row=>viewButton({kind:'stock',row},row.code,row.postCode)},
 ];
 const metrics=appliedIdentified?assets?.metrics??null:kpi;
 const metric=(key:keyof AssetMetrics)=>!metrics?'—':formatNumber(metrics[key]);
 const total=appliedIdentified?assets?.total:data?.total;
 const showTable=appliedIdentified===identified;
 /** Primera carga de esta vista: todavía no hay resultados que mostrar. Después se actualiza sobre la tabla visible. */
 const firstLoad=loading&&!(appliedIdentified?assets:data);
 const emptyStock=filters&&filters.consultedPosts<filters.totalPosts?`No hay materiales guardados que coincidan con los filtros. Puestos con consulta guardada: ${formatNumber(filters.consultedPosts)} de ${formatNumber(filters.totalPosts)}; los puestos sin consulta todavía no tienen inventario confirmado.`:'No hay materiales guardados que coincidan con los filtros.';
 return <div className="nov-page cj-pilot cj-rm-page">
  <div className="nov-topbar cj-rm-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Recurso Material</h1><p>Materiales por puesto y verificaciones de los relevos dentro de su alcance.</p></div></div>
  <div className="cj-rm-topbar__actions">
   <Button icon={Download} aria-disabled={exporting!==null||undefined} aria-busy={exporting!==null||undefined} onClick={exportCsv}>{exporting!==null?`Exportando${exporting?` ${exporting}`:'…'}`:'Exportar'}</Button>
   <Button variant="primary" icon={ScanLine} aria-expanded={quickOpen} aria-controls="cj-rm-quick" onClick={startScan}>Escanear código</Button>
  </div>
  {quickOpen&&<section id="cj-rm-quick" className="nov-main-card cj-rm-quick" aria-labelledby="cj-rm-quick-title">
   <div className="cj-rm-quick__text"><h2 id="cj-rm-quick-title">Lectura rápida</h2><p>Use cámara/lector conectado o escriba el código del activo/serie.</p></div>
   <form className="cj-rm-quick__form" onSubmit={event=>{event.preventDefault();consult()}}>
    <TextInput ref={searchRef} label="Código del activo o serie" hideLabel placeholder="Ej. ACT-UAT-A15-01" autoComplete="off" value={quickCode} onChange={event=>setQuickCode(event.currentTarget.value)} maxLength={200}/>
    <Button type="submit" variant="primary">Consultar</Button>
   </form>
  </section>}
  {!appliedIdentified&&<FeedbackNotice tone="info" message="Se muestran las últimas consultas guardadas a RRMM y el historial local de relevos. La fecha de consulta indica la antigüedad de la copia."/>}
  {filterError&&<FeedbackNotice tone="error" message={filterError}/>}
  {exportNotice&&<FeedbackNotice tone={exportNotice.startsWith('No fue posible')?'error':'info'} message={exportNotice} onDismiss={()=>setExportNotice('')}/>}
  <KpiGrid className="cj-rm-kpis" label="Indicadores de los resultados filtrados">
   <KpiCard icon={Boxes} label="Total Activos (Tags)" value={metric('total')} detail="Resultados filtrados" tone="info"/>
   <KpiCard icon={Shield} label="Armamento" value={metric('armament')} detail="Categoría en SIC: RRMM" tone="neutral"/>
   <KpiCard icon={Radio} label="Comunicaciones" value={metric('communications')} detail="Categoría en SIC: RRMM" tone="neutral"/>
   <KpiCard icon={Package} label="Otros" value={metric('other')} detail="Categoría en SIC: RRMM" tone="neutral"/>
   <KpiCard icon={TriangleAlert} label="Con novedad" value={metric('withIssue')} detail="Último relevo de hoy" tone="warning"/>
   <KpiCard icon={Wrench} label="Dañado" value={metric('damaged')} detail="Último relevo de hoy" tone="danger"/>
   <KpiCard icon={SearchX} label="No encontrado" value={metric('missing')} detail="Último relevo de hoy" tone="danger"/>
  </KpiGrid>

  <section className="nov-main-card cj-rm-filters" aria-labelledby="cj-rm-filters-title">
   <div className="cj-rm-inline"><span className="cj-rm-inline__label" id="cj-rm-view-label">Ver</span><Segmented label="Tipo de recurso" items={VIEWS} value={type} onChange={changeView}/></div>
   <div className="cj-rm-filters__head"><h2 id="cj-rm-filters-title">Filtros de búsqueda</h2><p>Elija primero cómo quiere localizar el activo; los demás filtros se combinan con la búsqueda.</p></div>
   <form onSubmit={event=>{event.preventDefault();setApplied({...draft});setPage(0)}}>
    {identified&&<div className="cj-rm-searchby"><div className="cj-rm-inline"><span className="cj-rm-inline__label">Buscar por</span><Segmented label="Buscar por" items={SEARCH_BY} value={searchBy} onChange={value=>update('searchBy',value)}/></div><Segmented label="Coincidencia" items={MATCHES} value={draft.exact==='true'?'exact':'contains'} onChange={value=>update('exact',value==='exact'?'true':'')}/></div>}
    <div className={`cj-rm-grid ${identified?'cj-rm-grid--assets':'cj-rm-grid--stock'}`}>
     <div><TextInput label={identified?field.field:'Buscar material'} startIcon={Search} placeholder={identified?field.placeholder:'Código, producto, serie o lote'} value={draft.q??''} onChange={event=>update('q',event.currentTarget.value)} maxLength={200}/></div>
     {identified&&<>
      <Field label="Estado del activo"><SearchableSelect ariaLabel="Estado del activo" showSearch={false} options={[{value:'',label:'Todos los estados'},...Object.entries(ASSET_STATUS).map(([value,label])=>({value,label}))]} value={draft.status??''} onChange={value=>update('status',value)}/></Field>
      <Field label="Alerta (Por atender)"><SearchableSelect ariaLabel="Alerta (Por atender)" showSearch={false} options={[{value:'',label:'Todos'},{value:'true',label:'Con alertas abiertas'},{value:'false',label:'Sin alertas abiertas'}]} value={draft.attention??''} onChange={value=>update('attention',value)}/></Field>
     </>}
     <Field label="Bodega"><SearchableSelect ariaLabel="Bodega" disabled title={identified?ONLY_POSTS:NO_DATA} options={[{value:'',label:'Todas las bodegas'}]} value="" onChange={()=>undefined}/></Field>
    </div>
    <div className="cj-rm-grid cj-rm-grid--location">
     <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" options={options(posts,'company')} value={draft.companyId??''} onChange={value=>update('companyId',value)}/></Field>
     <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" options={options(companyPosts,'client')} value={draft.clientId??''} onChange={value=>update('clientId',value)}/></Field>
     <Field label="Punto"><SearchableSelect ariaLabel="Punto" options={options(clientPosts,'point')} value={draft.pointId??''} onChange={value=>update('pointId',value)}/></Field>
     <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" options={options(pointPosts,'post')} value={draft.postId??''} onChange={value=>update('postId',value)}/></Field>
     {identified&&<Field label="Condición último relevo"><SearchableSelect ariaLabel="Condición último relevo" showSearch={false} options={[{value:'',label:'Todas'},{value:'NOVELTY',label:'Cualquier novedad'},{value:'UNVERIFIED',label:'Sin verificación'},...Object.entries(MATERIAL_CONDITIONS).map(([value,label])=>({value,label}))]} value={draft.condition??''} onChange={value=>update('condition',value)}/></Field>}
    </div>
    {identified&&<Checkbox className="cj-rm-retired" label="Incluir egresados y dados de baja" checked={draft.includeHistorical==='true'} onChange={event=>update('includeHistorical',event.currentTarget.checked?'true':'')}/>}
   </form>
  </section>

  {error&&<FeedbackNotice tone="error" message={error} action={{label:'Reintentar',onClick:()=>setRevision(value=>value+1)}}/>}
  <section className="nov-main-card cj-rm-results" aria-busy={loading} aria-labelledby="cj-rm-results-title">
   <div className="cj-rm-results__head"><h2 id="cj-rm-results-title">Activos registrados</h2><p>{total!==undefined?`${formatNumber(total)} registro(s) · página ${page+1}`:'—'}</p>{appliedIdentified&&assets&&<small className="cj-rm-caption">Activos en puestos de su alcance · SIC: RRMM, consultado el {date(assets.rrmmFetchedAt)}</small>}</div>
   {loading&&!firstLoad&&<p className="cj-visually-hidden" role="status">Actualizando materiales…</p>}
   {firstLoad||!showTable?<p className="cj-rm-pad" role="status">Cargando materiales…</p>:!error&&<><div className="nov-table-wrap">{appliedIdentified
    ?<DataTable caption="Activos identificados dentro de su alcance" className="cj-rm-table" columns={identifiedColumns} rows={assets?.items??[]} getRowId={row=>row.id} emptyMessage="No hay activos de SIC: RRMM en puestos de su alcance que coincidan con los filtros." onRowClick={(row,element)=>open({kind:'asset',row},element.querySelector<HTMLButtonElement>('.cj-rm-view'))}/>
    :<DataTable caption="Materiales dentro de su alcance" className="cj-rm-table" columns={stockColumns} rows={data?.items??[]} getRowId={row=>row.id} emptyMessage={emptyStock} onRowClick={(row,element)=>open({kind:'stock',row},element.querySelector<HTMLButtonElement>('.cj-rm-view'))}/>}
   </div><TablePagination total={total??0} page={page} size={size} onChange={setPage} onSizeChange={value=>{setSize(value);setPage(0)}}/></>}
  </section>
  {selected?.kind==='asset'&&<AssetDetailDialog key={`${user}:${selected.row.id}`} item={selected.row} onClose={close}/>}
  {selected?.kind==='stock'&&<MaterialDetailDialog key={`${user}:${selected.row.id}`} item={selected.row} onClose={close}/>}
 </div>;
}

type DetailTab='summary'|'reliefs'|'documents'|'history'|'odometer';

/** Marco común del diálogo de detalle: centrado, con pestañas, como «Control de Activos» de SIC. */
function DetailFrame({title,subtitle,status,onClose,children}:{title:string;subtitle:string;status:ReactNode;onClose:()=>void;children:ReactNode}){
 const titleId=useId(),dialogRef=useRef<HTMLDivElement>(null),titleRef=useRef<HTMLHeadingElement>(null);
 useModal(dialogRef,titleRef,onClose);
 return createPortal(<div className="cj-dialog__layer">
  <div className="cj-dialog__backdrop" data-state="open" onMouseDown={onClose}/>
  <div ref={dialogRef} className="cj-dialog cj-rm-dialog" data-state="open" role="dialog" aria-modal="true" aria-labelledby={titleId}>
   <header className="cj-rm-dialog__header">
    <div><h2 id={titleId} ref={titleRef} tabIndex={-1} className="cj-dialog__title">{title}</h2><p>{subtitle}</p></div>
    <div className="cj-rm-dialog__aside"><button type="button" className="cj-rm-dialog__close" aria-label="Cerrar detalle del material" onClick={onClose}><X size={18} aria-hidden="true"/></button>{status}</div>
   </header>
   <div className="cj-dialog__body cj-rm-dialog__body">{children}</div>
  </div>
 </div>,document.getElementById('cj-layers')??document.body);
}

/** Detalle de un activo identificado: ficha de SIC: RRMM (0005) + relevos de Comando. */
function AssetDetailDialog({item,onClose}:{item:RrmmAsset;onClose:()=>void}){
 const [tab,setTab]=useState<DetailTab>('summary');
 const [page,setPage]=useState(0),[size,setSize]=useState(20),[revision,setRevision]=useState(0),[data,setData]=useState<AssetDetail|null>(null),[latest,setLatest]=useState<MaterialReport|null>(null),[error,setError]=useState('');
 // El componente se monta de nuevo por activo (key): al cambiar de página de relevos se conserva el detalle visible.
 useEffect(()=>{let active=true;setError('');materialResources.asset(item.id,page,size).then(value=>{if(!active)return;setData(value);if(page===0)setLatest(value.reports[0]??null)}).catch(e=>{if(active)setError(errorMessage(e))});return()=>{active=false}},[item.id,page,size,revision]);
 const current=data?.item??item;
 const files=data?data.documents.reduce((count,doc)=>count+doc.files.length,0):undefined;
 const tabs=[{value:'summary' as const,label:'Resumen'},{value:'reliefs' as const,label:'Relevos',count:data?.total},{value:'documents' as const,label:'Documentos',count:files},{value:'history' as const,label:'Historial'},...(data?.odometer.hasOdometer?[{value:'odometer' as const,label:'Odómetro'}]:[])];
 const subtitle=[[current.productName,current.variantName].filter(Boolean).join(' · '),current.serialNumber?`Serie ${current.serialNumber}`:null].filter(Boolean).join(' · ');
 return <DetailFrame title={`${current.assetCode} · ${current.productName??''}`} subtitle={subtitle} status={<RrmmStatus asset={current}/>} onClose={onClose}>
  <Tabs label="Secciones del material" items={tabs} value={tab} onChange={setTab}>
   {error?<FeedbackNotice tone="error" message={error} action={{label:'Reintentar',onClick:()=>setRevision(value=>value+1)}}/>:!data?<p role="status">Cargando detalle…</p>:<>
    {tab==='summary'&&<AssetSummary item={current} latest={latest} alerts={data.alerts}/>}
    {tab==='reliefs'&&<Card title="Histórico de relevos" description="Texto y metadata se conservan indefinidamente. SIC: RRMM mantiene únicamente las 10 fotos más recientes por activo.">
     <div className="cj-rm-pad cj-rm-stack">{data.reports.map(report=><ReportCard key={report.id} report={report} postCode={current.postCode}/>)}{!data.reports.length&&<Empty message="Sin verificaciones registradas para este material en el puesto."/>}</div>
     {data.total>size&&<TablePagination total={data.total} page={page} size={size} onChange={setPage} onSizeChange={value=>{setSize(value);setPage(0)}}/>}
    </Card>}
    {tab==='documents'&&<Documents detail={data}/>}
    {tab==='history'&&<div className="cj-rm-stack">
     <Card title="Historial de estado" description="Cambios Disponible / Indisponible y observaciones por estado hechas en Control de Activos."><Events entries={data.statusHistory} empty="Sin cambios de estado registrados." kind="status"/></Card>
     <Card title="Historial de movimientos" description="La ubicación/custodia actual no se edita aquí: proviene de OPS-01.">{data.movements.length?<div className="cj-rm-pad cj-rm-stack">{data.movements.map(movement=><article key={movement.id} className="cj-rm-report"><div className="cj-rm-report__body">
      <StatusBadge label={movementLabel(movement.movementType)} tone="info"/>
      <strong className="cj-rm-report__date">{movement.code??'—'} · {date(movement.occurredAt)}</strong>
      <span className="cj-rm-transition">{movement.origin??'—'}<ArrowRight size={14} aria-label="hacia"/>{movement.destination??'—'}</span>
      {movement.movementReason&&<small>Motivo: {movement.movementReason}</small>}
      {movement.notes&&<p className="cj-rm-observation">{movement.notes}</p>}
      {movement.status&&<small>{MOVEMENT_STATUS[movement.status]??movement.status}</small>}
     </div></article>)}</div>:<Empty message="Sin movimientos recibidos de RRMM."/>}</Card>
     <Card title="Historial de alertas" description="Las alertas resueltas permanecen trazables.">{data.alerts.length?<div className="cj-rm-pad cj-rm-stack">{data.alerts.map(alert=><RrmmAlert key={alert.id} alert={alert} showStatus/>)}</div>:<Empty message="Sin alertas registradas."/>}</Card>
    </div>}
    {tab==='odometer'&&<div className="cj-rm-stack">
     <Card title="Odómetro" description="Inicial manual; actual preparado para importaciones de otros módulos.">
      <div className="cj-rm-odometer">
       <div className="cj-rm-odometer__current"><span className="cj-rm-field__label">Kilometraje inicial</span><strong>{data.odometer.initialOdometerKm!=null?`${km.format(data.odometer.initialOdometerKm)} km`:'Pendiente'}</strong><small>{data.odometer.initialOdometerKm!=null?'Registrado en SIC: RRMM':NO_DATA}</small></div>
       <div className="cj-rm-odometer__current"><span className="cj-rm-field__label">Kilometraje actual</span><strong>{data.odometer.currentOdometerKm!=null?`${km.format(data.odometer.currentOdometerKm)} km`:'Pendiente'}</strong><small>{data.odometer.odometerUpdatedAt?`${date(data.odometer.odometerUpdatedAt)}${data.odometer.odometerSourceSystem?` · ${data.odometer.odometerSourceSystem}`:''}`:'Sin actualización externa'}</small></div>
      </div>
     </Card>
     <Card title="Historial de kilometraje"><Events entries={data.odometer.events} empty="Sin eventos de odómetro." kind="odometer"/></Card>
    </div>}
   </>}
  </Tabs>
 </DetailFrame>;
}

function AssetSummary({item,latest,alerts}:{item:RrmmAsset;latest:MaterialReport|null;alerts:AssetAlert[]}){
 const open=alerts.filter(alert=>alert.status!=='RESOLVED');
 return <div className="cj-rm-stack">
  <div className="cj-rm-summary">
   <div><span>Estado logístico</span><div className="cj-rm-summary__value"><RrmmStatus asset={item}/>{item.unavailableReason&&<small>{item.unavailableReason}</small>}</div></div>
   <div><span>Ubicación / custodia</span><div className="cj-rm-summary__value"><strong>Puesto · {item.postCode}</strong><small>{item.companyName} · {item.clientName??'Sin cliente'} · {item.pointName}</small></div></div>
   <div><span>Último movimiento</span><div className="cj-rm-summary__value">{item.lastMovementCode?<><strong>{item.lastMovementCode}</strong><small>{movementLabel(item.lastMovementType)}{item.lastMovementAt?` · ${date(item.lastMovementAt)}`:''}</small></>:<span className="cj-rm-muted">—</span>}</div></div>
   <div><span>Última verificación física</span><div className="cj-rm-summary__value">{item.reportedAt?<><strong>{ago(item.reportedAt)}</strong><small>{date(item.reportedAt)}</small></>:<strong>Sin verificación</strong>}</div></div>
  </div>
  <div className="cj-rm-columns">
   <Card title="Último relevo de inventario" description="SIC: RRMM conserva el registro; SGI: Comando es solo el puente."><div className="cj-rm-pad">{latest?<ReportCard report={latest} postCode={item.postCode}/>:item.condition&&item.conditionSource==='RRMM'?<article className="cj-rm-report"><div className="cj-rm-report__body">
    <Condition value={item.condition}/>
    <strong className="cj-rm-report__date">{item.reportedAt?date(item.reportedAt):'—'}</strong>
    <p className="cj-rm-observation">{item.observation||'Sin observación.'}</p>
    <small className="cj-rm-report__meta">Registrado en SIC: RRMM</small>
   </div></article>:<Empty message="Aún no existe verificación desde SGI."/>}</div></Card>
   <Card title="Por atender" description="Las alertas son independientes del estado operativo.">{open.length?<div className="cj-rm-pad cj-rm-stack">{open.map(alert=><RrmmAlert key={alert.id} alert={alert}/>)}</div>:<Empty message="Sin alertas abiertas."/>}</Card>
  </div>
 </div>;
}

function Documents({detail}:{detail:AssetDetail}){
 const today=todayIso();
 return <Card title="Documentos del activo" description="Los tipos vienen de CAT-01; archivo y caducidad pertenecen a esta unidad física.">
  {detail.documents.length?<div className="cj-rm-pad cj-rm-stack">
   {detail.documents.map((doc,index)=><section key={doc.id??index} className="cj-rm-doc">
    <div className="cj-rm-doc__head"><div><h4>{doc.name??'Documento'}</h4><small>{[doc.documentType?DOCUMENT_TYPES[doc.documentType]??doc.documentType:null,doc.requiresExpiryDate?'Requiere fecha de caducidad':null].filter(Boolean).join(' · ')||'—'}</small></div><span>{doc.files.length} archivo(s)</span></div>
    <div className="cj-rm-doc__files">
     {doc.files.map(file=>{const expired=!!file.expiryDate&&file.expiryDate.slice(0,10)<today;return <div key={file.id} className="cj-rm-doc__file">
      <div><span>{file.label??file.originalFilename??'Archivo'}</span><small>Cargado {date(file.createdAt)}{file.expiryDate?` · Caduca ${day(file.expiryDate)}`:''}{file.active?'':' · Inactivo'}</small></div>
      {file.expiryDate&&<StatusBadge label={expired?'Vencido':'Vigente'} tone={expired?'danger':'success'}/>}
     </div>})}
     {!doc.files.length&&<div className="cj-rm-doc__file"><small>Sin archivo cargado.</small></div>}
    </div>
   </section>)}
   <small className="cj-rm-muted">La descarga del archivo aún no está disponible desde Comando.</small>
  </div>:<Empty message="Este activo no tiene documentos en SIC: RRMM."/>}
 </Card>;
}

/** Historial de estado y de odómetro: RRMM todavía no publica su formato; se muestran los campos conocidos. */
const pick=(entry:Record<string,unknown>,keys:string[])=>{for(const key of keys){const value=entry[key];if(value!==undefined&&value!==null&&value!=='')return String(value)}return null};
function Events({entries,empty,kind}:{entries:Record<string,unknown>[];empty:string;kind:'status'|'odometer'}){
 if(!entries.length)return <Empty message={empty}/>;
 return <div className="cj-rm-pad cj-rm-stack">{entries.map((entry,index)=>{
  const when=pick(entry,['changedAt','recordedAt','occurredAt','createdAt','updatedAt']),who=pick(entry,['changedByName','recordedByName','changedBy','recordedBy','createdBy','sourceSystem']),note=pick(entry,['observation','notes','reason','description']);
  const from=pick(entry,['fromStatus','fromState','previousStatus']),to=pick(entry,['toStatus','toState','newStatus','status']),value=pick(entry,['km','odometerKm','value','reading']);
  return <article key={pick(entry,['id'])??index} className="cj-rm-report"><div className="cj-rm-report__body">
   {kind==='status'?<span className="cj-rm-transition">{from?ASSET_STATUS[from]??from:'—'}<ArrowRight size={14} aria-label="hacia"/>{to?ASSET_STATUS[to]??to:'—'}</span>:<strong className="cj-rm-report__date">{value?`${km.format(Number(value))} km`:'—'}</strong>}
   <strong className="cj-rm-report__date">{when?date(when):'—'}</strong>
   {note&&<p className="cj-rm-observation">{note}</p>}
   {who&&<small>{who}</small>}
  </div></article>;
 })}</div>;
}

/** Detalle de fungibles y loteados (copia local por puesto). */
function MaterialDetailDialog({item,onClose}:{item:MaterialItem;onClose:()=>void}){
 const [tab,setTab]=useState<'summary'>('summary');
 const [revision,setRevision]=useState(0),[data,setData]=useState<MaterialDetail|null>(null),[error,setError]=useState('');
 useEffect(()=>{let active=true;setData(null);setError('');materialResources.detail(item.id,0,20).then(value=>{if(active)setData(value)}).catch(e=>{if(active)setError(errorMessage(e))});return()=>{active=false}},[item.id,revision]);
 const current=data?.item??item;
 const subtitle=[current.description,current.serialNumber?`Serie ${current.serialNumber}`:current.lotCode?`Lote ${current.lotCode}`:null].filter(Boolean).join(' · ');
 return <DetailFrame title={`${current.code} · ${current.description}`} subtitle={subtitle} status={<AssetState item={current}/>} onClose={onClose}>
  <Tabs label="Secciones del material" items={[{value:'summary' as const,label:'Resumen'}]} value={tab} onChange={setTab}>
   {error?<FeedbackNotice tone="error" message={error} action={{label:'Reintentar',onClick:()=>setRevision(value=>value+1)}}/>:!data?<p role="status">Cargando detalle…</p>:<div className="cj-rm-stack">
    <div className="cj-rm-summary">
     <div><span>Estado logístico</span><div className="cj-rm-summary__value"><AssetState item={current}/></div></div>
     <div><span>Ubicación / custodia</span><div className="cj-rm-summary__value"><strong>Puesto · {current.postCode}</strong><small>{current.companyName} · {current.clientName??'Sin cliente'} · {current.pointName}</small></div></div>
     <div><span>Cantidad</span><div className="cj-rm-summary__value"><strong>{quantity.format(current.quantity)}</strong></div></div>
     <div><span>Última consulta a RRMM</span><div className="cj-rm-summary__value"><strong>{date(current.fetchedAt)}</strong></div></div>
    </div>
    <FeedbackNotice tone="info" message="Este material se registra como saldo por puesto. No tiene verificaciones individuales de relevo."/>
   </div>}
  </Tabs>
 </DetailFrame>;
}

function ReportCard({report,postCode}:{report:MaterialReport;postCode:string}){
 return <article className="cj-rm-report">
  <div className="cj-rm-report__body">
   <Condition value={report.condition}/>
   <strong className="cj-rm-report__date">{date(report.reportedAt)}</strong>
   <span className="cj-rm-report__who">{postCode} · {report.reporterName}</span>
   {report.previousCondition&&<small>Condición anterior: {MATERIAL_CONDITIONS[report.previousCondition]??report.previousCondition}</small>}
   <p className="cj-rm-observation">{report.observation||'Sin observación.'}</p>
   <small className="cj-rm-report__meta">{report.eventId} · {DELIVERY[report.deliveryStatus]??report.deliveryStatus}{report.deliveryStatus==='FAILED'?` · ${report.deliveryAttempts} intento(s); el reporte permanece guardado en Comando`:''}</small>
  </div>
  {report.photoIds.length>0&&<div className="cj-rm-report__photos">{report.photoIds.slice(0,1).map(photo=><MaterialPhoto key={photo} eventId={report.eventId} photoId={photo}/>)}{report.photoIds.length>1&&<small>+{report.photoIds.length-1} foto(s)</small>}</div>}
 </article>;
}

function MaterialPhoto({eventId,photoId}:{eventId:string;photoId:string}){
 const [url,setUrl]=useState(''),[failed,setFailed]=useState(false);
 useEffect(()=>{let active=true,objectUrl='';setUrl('');setFailed(false);api.operationalEventEvidenceImage(eventId,photoId).then(blob=>{if(active){objectUrl=URL.createObjectURL(blob);setUrl(objectUrl)}}).catch(()=>{if(active)setFailed(true)});return()=>{active=false;if(objectUrl)URL.revokeObjectURL(objectUrl)}},[eventId,photoId]);
 return url?<a href={url} target="_blank" rel="noreferrer" className="cj-rm-thumb"><img src={url} alt="Foto del material adjunta al relevo"/></a>:<div className="cj-rm-thumb cj-rm-thumb--empty" role="status"><Camera size={20} aria-hidden="true"/><small>{failed?'Foto no disponible':'Cargando foto…'}</small></div>;
}

function Card({title,description,children}:{title:string;description?:string;children:ReactNode}){
 const id=useId();
 return <section className="cj-rm-card" aria-labelledby={id}><div className="cj-rm-card__head"><h3 id={id}>{title}</h3>{description&&<p>{description}</p>}</div>{children}</section>;
}
function Empty({message}:{message:string}){return <div className="cj-rm-empty"><Inbox size={32} aria-hidden="true"/><p>{message}</p></div>}
