import {useId, useRef, useState, type ReactNode} from 'react';
import {ArrowRight, BellRing, Boxes, ChevronRight, FilterX, Inbox, Layers, Package, Tag, Wrench, MessageSquare, PackageCheck, PackageX, ScanLine, Search, Truck, Upload, UserCheck} from 'lucide-react';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/DescriptionList.css';
import '../ui/Timeline.css';
import './RecursoMaterial.css';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import {Button} from '../ui/Button';
import {Checkbox, NumberInput, TextInput} from '../ui/Field';
import {type SelectOption} from '../ui/Select';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import {StatusBadge} from '../ui/StatusBadge';
import {Tabs} from '../ui/Tabs';
import {DateInput} from '../ui/DateInput';
import {HiddenFileInput} from '../ui/HiddenFileInput';
import FeedbackNotice from '../ui/FeedbackNotice';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import SidePanel from '../ui/SidePanel';
import type {Tone} from '../ui/statusCatalog';
import {formatDateTime, formatNumber, formatNumericDate} from '../lib/format';

/**
 * Recurso Material · maqueta (solo diseño, sin datos reales ni lógica).
 * Basada en las capturas de «Control de Activos» de SIC: Recursos Materiales y en los componentes
 * del kit CAJ-STD-UI-001 del proyecto. Los datos de esta pantalla son de ejemplo y las acciones no
 * hacen nada todavía; se conectan cuando se defina el contrato con SIC: Recursos Materiales.
 */

type View='identificados'|'fungibles'|'loteados'|'servicios';
type SearchBy='codigo'|'serie'|'producto'|'tag';
type Match='contiene'|'exacta';
type AssetState='DISPONIBLE'|'ASIGNADO'|'EN_TRANSITO'|'INDISPONIBLE';
type Asset={code:string;category:string;product:string;model:string;serial:string|null;state:AssetState;attention:boolean;location:string;lastRelief:string;condition:string|null;movement:string;movementType:string};
type Stock={product:string;productCode:string;variant:string;variantCode:string;warehouse:string;quantity:number};

const STATE:Record<AssetState,{label:string;tone:Tone}>={
  DISPONIBLE:{label:'Disponible',tone:'success'},
  ASIGNADO:{label:'Asignado',tone:'info'},
  EN_TRANSITO:{label:'En tránsito',tone:'accent'},
  INDISPONIBLE:{label:'Indisponible',tone:'warning'},
};

const VIEWS:ReadonlyArray<{value:View;label:string;icon:ReactNode}>=[
  {value:'identificados',label:'Identificados',icon:<Tag size={14}/>},{value:'fungibles',label:'Fungibles',icon:<Package size={14}/>},
  {value:'loteados',label:'Loteados',icon:<Layers size={14}/>},{value:'servicios',label:'Servicios',icon:<Wrench size={14}/>},
];
const SEARCH_BY:ReadonlyArray<{value:SearchBy;label:string;field:string;placeholder:string}>=[
  {value:'codigo',label:'Código',field:'Código del activo',placeholder:'Ej. ACT-UAT-A15-01'},
  {value:'serie',label:'Serie',field:'Serie del activo',placeholder:'Ej. DSJ-842C26221109'},
  {value:'producto',label:'Producto',field:'Producto',placeholder:'Ej. Body Camera'},
  {value:'tag',label:'Tag',field:'Tag del activo',placeholder:'Ej. TAG-000123'},
];
const MATCHES:ReadonlyArray<{value:Match;label:string}>=[{value:'contiene',label:'Contiene'},{value:'exacta',label:'Exacta'}];

const STATE_OPTIONS:SelectOption[]=[{value:'',label:'Todos los estados'},...Object.entries(STATE).map(([value,item])=>({value,label:item.label}))];
const ALERT_OPTIONS:SelectOption[]=[{value:'',label:'Todos'},{value:'si',label:'Sí'},{value:'no',label:'No'}];
const RELIEF_OPTIONS:SelectOption[]=[{value:'',label:'Todas'},{value:'sin',label:'Sin verificación'},{value:'conforme',label:'Conforme'},{value:'observaciones',label:'Con observaciones'}];
const WAREHOUSE_OPTIONS:SelectOption[]=[{value:'',label:'Todas las bodegas'},{value:'matriz',label:'Bodega Matriz'}];

// Datos de ejemplo para la maqueta.
const ASSETS:Asset[]=[
  {code:'ACT-00000001',category:'Vehículos',product:'Auto',model:'Auto KIA Río',serial:'GTQ4237',state:'INDISPONIBLE',attention:true,location:'Bodega Matriz',lastRelief:'Sin verificación',condition:null,movement:'ING-000002',movementType:'Ingreso'},
  {code:'ACT-00000014',category:'Vehículos',product:'Motocicleta',model:'Moto Suzuki GN125',serial:'MTA0921',state:'EN_TRANSITO',attention:false,location:'Entre custodios',lastRelief:'Sin verificación',condition:null,movement:'TRA-000009',movementType:'Traspaso'},
  {code:'ACT-00002280',category:'Comunicaciones, Equipamiento',product:'Body Camera',model:'Body Camera Dahua DH-MPT220 16GB',serial:'BBOA3DFPAJ64CDE',state:'ASIGNADO',attention:false,location:'Colaborador · 0900000001',lastRelief:'Sin verificación',condition:null,movement:'ASI-000341',movementType:'Asignación'},
  {code:'ACT-00002282',category:'Comunicaciones, Equipamiento',product:'Body Camera',model:'Body Camera Dahua DH-MPT220 16GB',serial:null,state:'DISPONIBLE',attention:false,location:'Bodega Matriz',lastRelief:'Sin verificación',condition:null,movement:'ING-000335',movementType:'Ingreso'},
  {code:'ACT-00002301',category:'Comunicaciones, Equipamiento',product:'Radio portátil',model:'Radio Motorola DEP450',serial:'RMT-55821',state:'DISPONIBLE',attention:false,location:'Bodega Matriz',lastRelief:'Sin verificación',condition:null,movement:'ING-002422',movementType:'Ingreso'},
  {code:'ACT-00002459',category:'Comunicaciones, Equipamiento',product:'Body Camera',model:'Body Camera Boblov',serial:'DSJ-842C26221109',state:'ASIGNADO',attention:false,location:'Colaborador · 0900000002',lastRelief:'Sin verificación',condition:null,movement:'ASI-000719',movementType:'Asignación'},
  {code:'ACT-00002460',category:'Comunicaciones, Equipamiento',product:'Body Camera',model:'Body Camera Boblov',serial:'DSJ-842C26220189',state:'ASIGNADO',attention:false,location:'Colaborador · 0900000002',lastRelief:'Sin verificación',condition:null,movement:'ASI-000719',movementType:'Asignación'},
];
const STOCK:Stock[]=[
  {product:'Accesorios Audiovisuales MKT',productCode:'BF-ACC02',variant:'Adaptador USB-C para SD Card',variantCode:'BF-ACC02-0010',warehouse:'Bodega Matriz',quantity:1},
  {product:'Equipo de protección',productCode:'BF-EPP01',variant:'Guante nitrilo talla M',variantCode:'BF-EPP01-0002',warehouse:'Bodega Matriz',quantity:240},
  {product:'Equipo de protección',productCode:'BF-EPP01',variant:'Mascarilla quirúrgica',variantCode:'BF-EPP01-0005',warehouse:'Bodega Matriz',quantity:1200},
  {product:'Uniformes',productCode:'BF-UNI03',variant:'Camisa manga larga talla L',variantCode:'BF-UNI03-0014',warehouse:'Bodega Matriz',quantity:36},
];
const TOTALS={
  registered:ASSETS.length,
  available:ASSETS.filter(asset=>asset.state==='DISPONIBLE').length,
  assigned:ASSETS.filter(asset=>asset.state==='ASIGNADO').length,
  transit:ASSETS.filter(asset=>asset.state==='EN_TRANSITO').length,
  unavailable:ASSETS.filter(asset=>asset.state==='INDISPONIBLE').length,
  attention:ASSETS.filter(asset=>asset.attention).length,
  stock:STOCK.length,
};

export default function RecursoMaterial(){
  const [view,setView]=useState<View>('identificados');
  const [searchBy,setSearchBy]=useState<SearchBy>('codigo');
  const [match,setMatch]=useState<Match>('contiene');
  const [query,setQuery]=useState('');
  const [state,setState]=useState('');
  const [alert,setAlert]=useState('');
  const [relief,setRelief]=useState('');
  const [warehouse,setWarehouse]=useState('');
  const [includeRetired,setIncludeRetired]=useState(false);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selected,setSelected]=useState<Asset|null>(null);
  const trigger=useRef<HTMLButtonElement|null>(null);
  const field=SEARCH_BY.find(item=>item.value===searchBy)??SEARCH_BY[0];

  const total=view==='identificados'?TOTALS.registered:view==='fungibles'?TOTALS.stock:0;
  function changeView(next:View){setView(next);setQuery('');setPage(0)}
  function clear(){setSearchBy('codigo');setMatch('contiene');setQuery('');setState('');setAlert('');setRelief('');setWarehouse('');setIncludeRetired(false);setPage(0)}
  function open(asset:Asset,element:HTMLButtonElement|null){trigger.current=element;setSelected(asset)}
  function close(){setSelected(null);requestAnimationFrame(()=>trigger.current?.focus())}

  const assetColumns:DataTableColumn<Asset>[]=[
    {id:'code',header:'Código',rowHeader:true,cell:row=><><strong>{row.code}</strong><small>{row.category}</small></>},
    {id:'product',header:'Producto',cell:row=><><strong>{row.product}</strong><small>{row.model}</small></>},
    {id:'serial',header:'Serie',cell:row=>row.serial??<span className="cj-missing">Sin serie</span>},
    {id:'state',header:'Estado',cell:row=><StatusBadge label={STATE[row.state].label} tone={STATE[row.state].tone}/>},
    {id:'attention',header:'Por atender',cell:row=><StatusBadge label={row.attention?'Sí':'No'} tone={row.attention?'danger':'neutral'}/>},
    {id:'location',header:'Ubicación actual / Asignado a',cell:row=>row.location},
    {id:'relief',header:'Último relevo',cell:row=><><span>{row.lastRelief}</span><small>—</small></>},
    {id:'condition',header:'Condición',cell:row=>row.condition??<span className="cj-missing">Sin dato</span>},
    {id:'movement',header:'Último movimiento',cell:row=><><strong>{row.movement}</strong><small>{row.movementType}</small></>},
    {id:'action',header:'Acción',cell:row=><button type="button" className="cj-rm-view" aria-haspopup="dialog" aria-label={`Ver activo ${row.code}`}
      onClick={event=>{event.stopPropagation();open(row,event.currentTarget)}}>Ver<ChevronRight size={14} aria-hidden="true"/></button>},
  ];
  const stockColumns:DataTableColumn<Stock>[]=[
    {id:'product',header:'Producto',rowHeader:true,cell:row=><><strong>{row.product}</strong><small>{row.productCode}</small></>},
    {id:'variant',header:'Variante',cell:row=><><span>{row.variant}</span><small>{row.variantCode}</small></>},
    {id:'warehouse',header:'Bodega',cell:row=>row.warehouse},
    {id:'quantity',header:'Cantidad',align:'end',cell:row=>formatNumber(row.quantity)},
  ];

  return <div className="nov-page cj-pilot cj-rm-page">
    <div className="nov-topbar cj-rm-topbar">
      <div>
        <h1 id="cj-page-title" tabIndex={-1}>Recurso Material</h1>
        <p>Consulta ubicación, custodia, alertas, documentación y última verificación física de cada activo identificado.</p>
      </div>
      <div className="cj-rm-topbar__actions">
        <Button variant="primary" icon={ScanLine}>Escanear código</Button>
      </div>
    </div>

    <KpiGrid label="Indicadores de recurso material">
      <KpiCard icon={Boxes} label="Registrados" value={formatNumber(TOTALS.registered)} detail="Activos operativos" tone="info"/>
      <KpiCard icon={PackageCheck} label="Disponibles" value={formatNumber(TOTALS.available)} detail="En bodega" tone="success"/>
      <KpiCard icon={UserCheck} label="Asignados" value={formatNumber(TOTALS.assigned)} detail="Persona o puesto" tone="info"/>
      <KpiCard icon={Truck} label="En tránsito" value={formatNumber(TOTALS.transit)} detail="Entre custodios" tone="accent"/>
      <KpiCard icon={PackageX} label="Indisponibles" value={formatNumber(TOTALS.unavailable)} detail="No disponibles para uso" tone="warning"/>
      <KpiCard icon={BellRing} label="Por atender" value={formatNumber(TOTALS.attention)} detail="Con alertas abiertas" tone="danger"/>
    </KpiGrid>

    <section className="nov-main-card nov-tabs-end">
      <Tabs label="Tipo de recurso" items={VIEWS} value={view} onChange={changeView}>
        <FilterAccordion id="cj-rm-search-filters">
          {view==='identificados'?<>
            <TextInput label={field.field} hideLabel startIcon={Search} placeholder={field.placeholder} value={query} onChange={event=>setQuery(event.currentTarget.value)}/>
            <div className="cj-pilot__filters">
              <Field label="Buscar por"><SearchableSelect ariaLabel="Buscar por" showSearch={false} value={searchBy} onChange={value=>{setSearchBy(value as SearchBy);setQuery('')}} options={SEARCH_BY.map(item=>({value:item.value,label:item.label}))}/></Field>
              <Field label="Coincidencia"><SearchableSelect ariaLabel="Coincidencia" showSearch={false} value={match} onChange={value=>setMatch(value as Match)} options={MATCHES.map(item=>({value:item.value,label:item.label}))}/></Field>
              <Field label="Estado del activo"><SearchableSelect ariaLabel="Estado del activo" showSearch={false} value={state} onChange={setState} options={STATE_OPTIONS}/></Field>
              <Field label="Alerta (Por atender)"><SearchableSelect ariaLabel="Alerta (Por atender)" showSearch={false} value={alert} onChange={setAlert} options={ALERT_OPTIONS}/></Field>
              <Field label="Condición último relevo"><SearchableSelect ariaLabel="Condición último relevo" showSearch={false} value={relief} onChange={setRelief} options={RELIEF_OPTIONS}/></Field>
              <Field label="Bodega"><SearchableSelect ariaLabel="Bodega" value={warehouse} onChange={setWarehouse} searchPlaceholder="Buscar bodega…" options={WAREHOUSE_OPTIONS}/></Field>
            </div>
            <Checkbox className="cj-rm-retired" label="Incluir egresados y dados de baja" checked={includeRetired} onChange={event=>setIncludeRetired(event.currentTarget.checked)}/>
            <FeedbackNotice tone="info" message="Elija primero cómo quiere localizar el activo; los demás filtros se combinan con la búsqueda."/>
          </>:<>
            <TextInput label="Producto o variante" hideLabel startIcon={Search} placeholder="Ej. Guante nitrilo talla M" value={query} onChange={event=>setQuery(event.currentTarget.value)}/>
            <div className="cj-pilot__filters">
              <Field label="Bodega"><SearchableSelect ariaLabel="Bodega" value={warehouse} onChange={setWarehouse} searchPlaceholder="Buscar bodega…" options={WAREHOUSE_OPTIONS}/></Field>
            </div>
            <div className="cj-rm-notice"><FeedbackNotice tone="info" message={VIEW_NOTICE[view]}/></div>
          </>}
          <div className="nov-actions">
            <button type="button" className="primary"><Search size={16}/>Buscar</button>
            <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
            <button type="button" className="export"><Upload size={16}/>Exportar</button>
          </div>
        </FilterAccordion>

        <div className="nov-results-card">
          <div className="nov-results-head"><h3>{RESULTS_TITLE[view]} ({formatNumber(total)})</h3><span>Ordenado por <strong>{view==='identificados'?'Código':'Producto'}</strong></span></div>
          <div className="nov-table-wrap">
            {view==='identificados'
              ?<DataTable caption="Activos registrados" className="cj-rm-table" columns={assetColumns} rows={ASSETS} getRowId={row=>row.code}
                onRowClick={(row,element)=>open(row,element.querySelector<HTMLButtonElement>('.cj-rm-view'))}
                emptyMessage="No se encontraron activos con los filtros aplicados."/>
              :<DataTable caption={RESULTS_TITLE[view]} className="cj-rm-table" columns={stockColumns} rows={view==='fungibles'?STOCK:[]} getRowId={row=>row.variantCode}
                emptyMessage="No se encontraron registros con los filtros aplicados."/>}
          </div>
          <TablePagination total={total} page={page} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
        </div>
      </Tabs>
    </section>

    {selected&&<AssetDetail asset={selected} onClose={close}/>}
  </div>;
}

const RESULTS_TITLE:Record<View,string>={identificados:'Activos registrados',fungibles:'Existencias fungibles',loteados:'Existencias loteadas',servicios:'Servicios'};
const VIEW_NOTICE:Record<Exclude<View,'identificados'>,string>={
  fungibles:'Fungibles: existencias por producto, variante y bodega; no generan seriales individuales.',
  loteados:'Loteados: existencias por producto, lote y bodega.',
  servicios:'Servicios: contratos y servicios vinculados a la operación; no tienen existencias en bodega.',
};

function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}

type DetailTab='resumen'|'relevos'|'documentos'|'historial'|'odometro';

/**
 * Detalle del activo: panel lateral §5.13 (detalle de un registro; no es una decisión de alto impacto, que es lo que
 * reserva §5.14 al diálogo). Tamaño lg porque Documentos y Odómetro tienen formularios de varias líneas.
 * Modo modal, como el resto de paneles de detalle del proyecto (Supervisiones, Bitácora, Consola…).
 */
function AssetDetail({asset,onClose}:{asset:Asset;onClose:()=>void}){
  const [tab,setTab]=useState<DetailTab>('resumen');
  const status=STATE[asset.state];
  const vehicle=asset.category==='Vehículos';
  const tabs=[
    {value:'resumen' as const,label:'Resumen'},
    {value:'relevos' as const,label:'Relevos',count:0},
    {value:'documentos' as const,label:'Documentos'},
    {value:'historial' as const,label:'Historial'},
    ...(vehicle?[{value:'odometro' as const,label:'Odómetro'}]:[]),
  ];
  return <SidePanel id="cj-rm-asset-detail" mode="modal" size="lg" title={`${asset.code} · ${asset.product}`}
    description={`${asset.model}${asset.serial?` · Serie ${asset.serial}`:''}`} onClose={onClose}>
    <div className="cj-rm-detail">
      <div className="cj-rm-detail__status"><StatusBadge label={status.label} tone={status.tone}/></div>
      <Tabs label="Secciones del activo" items={tabs} value={tab} onChange={setTab}>
        {tab==='resumen'&&<SummaryTab asset={asset}/>}
        {tab==='relevos'&&<Card title="Histórico de relevos" description="Texto y metadata se conservan indefinidamente. SIC: Recursos Materiales mantiene únicamente las 10 fotos más recientes por activo.">
          <Empty message="Sin relevos registrados."/></Card>}
        {tab==='documentos'&&<DocumentsTab/>}
        {tab==='historial'&&<HistoryTab asset={asset}/>}
        {tab==='odometro'&&<OdometerTab/>}
      </Tabs>
    </div>
  </SidePanel>;
}

function SummaryTab({asset}:{asset:Asset}){
  const status=STATE[asset.state];
  const [unavailable,setUnavailable]=useState(asset.state==='INDISPONIBLE');
  return <div className="cj-rm-stack">
    <section className="cj-rm-section" aria-labelledby="cj-rm-summary-state">
      <h3 id="cj-rm-summary-state">Estado logístico</h3>
      <StatusBadge label={status.label} tone={status.tone}/>
      <Checkbox label="Indisponible" checked={unavailable} onChange={event=>setUnavailable(event.currentTarget.checked)}/>
      {asset.state==='INDISPONIBLE'&&<p className="cj-rm-note"><MessageSquare size={14} aria-hidden="true"/>Devuelto a rentadora previamente asignado a cliente Coral. Finalización de contrato de renta.</p>}
    </section>
    <dl className="cj-description-list">
      <div className="cj-description-list__item"><dt className="cj-description-list__label">Ubicación / custodia</dt><dd className="cj-description-list__value">{asset.location}</dd></div>
      <div className="cj-description-list__item"><dt className="cj-description-list__label">Último movimiento</dt><dd className="cj-description-list__value">{asset.movement} · {asset.movementType}</dd></div>
      <div className="cj-description-list__item"><dt className="cj-description-list__label">Última verificación física</dt><dd className="cj-description-list__value">Sin verificación</dd></div>
    </dl>
    <Card title="Último relevo de inventario" description="SIC: Recursos Materiales conserva el registro; SGI: Comando es solo el puente.">
      <Empty message="Aún no existe verificación desde SGI."/>
    </Card>
    <Card title="Por atender" description="Las alertas son independientes del estado operativo.">
      {asset.attention?<AlertItem/>:<Empty message="Sin alertas abiertas."/>}
    </Card>
  </div>;
}

function DocumentsTab(){
  return <Card title="Documentos del activo" description="Los tipos vienen de CAT-01; archivo y caducidad pertenecen a esta unidad física.">
    <div className="cj-rm-stack cj-rm-stack--padded">
      <DocumentGroup name="Matrícula" meta="Permiso · Caducidad: Sí" expires file="ANEXO ITEM 17 - RENOVACION - CAJAMARCA.pdf" fileMeta={`Caduca: ${formatNumericDate(new Date('2026-10-31T12:00:00-05:00'))}`}/>
      <DocumentGroup name="Seguro vehicular" meta="Póliza · Caducidad: No" file="POLIZA SEGURO VEHICULAR.pdf" fileMeta="Sin caducidad"/>
    </div>
  </Card>;
}

function DocumentGroup({name,meta,file,fileMeta,expires=false}:{name:string;meta:string;file:string;fileMeta:string;expires?:boolean}){
  const input=useRef<HTMLInputElement>(null);
  return <section className="cj-rm-doc" aria-label={name}>
    <div className="cj-rm-doc__head"><div><h4>{name}</h4><small>{meta}</small></div><span>1 archivo</span></div>
    <div className="cj-rm-doc__file">
      <div><a href="#" onClick={event=>event.preventDefault()}>{file}</a><small>{fileMeta}</small></div>
      <Button variant="danger-ghost" size="sm">Quitar</Button>
    </div>
    <div className="cj-rm-doc__upload">
      <div className="cj-rm-field"><span className="cj-rm-field__label">Archivo</span>
        <HiddenFileInput ref={input} aria-label={`Archivo de ${name}`}/>
        <Button icon={Upload} onClick={()=>input.current?.click()}>Seleccionar archivo</Button></div>
      {expires&&<DateInput mode="date" label="Fecha de caducidad" value={null} onValueChange={()=>undefined}/>}
      <Button disabled>Subir</Button>
    </div>
  </section>;
}

function HistoryTab({asset}:{asset:Asset}){
  return <div className="cj-rm-stack">
    <Card title="Historial de estado" description="Cambios Disponible / Indisponible y observaciones por estado hechas en Recurso Material.">
      <ol className="cj-timeline cj-rm-timeline">
        <li className="cj-timeline__item"><span className="cj-timeline__dot cj-timeline__dot--info" aria-hidden="true"/>
          <div className="cj-timeline__content">
            <span className="cj-rm-transition"><StatusBadge label="Disponible" tone="success"/><ArrowRight size={14} aria-label="cambió a"/><StatusBadge label="Indisponible" tone="warning"/></span>
            <span className="cj-timeline__detail">Devuelto a rentadora previamente asignado a cliente Coral. Finalización de contrato de renta.</span>
            <span className="cj-timeline__meta">{formatDateTime('2026-11-27T20:52:00-05:00')} · logistica@cajamarca.ec</span>
          </div></li>
      </ol>
    </Card>
    <Card title="Historial de movimientos" description="La ubicación y custodia actual no se edita aquí: proviene de OPS-01.">
      <ol className="cj-timeline cj-rm-timeline">
        <li className="cj-timeline__item"><span className="cj-timeline__dot cj-timeline__dot--info" aria-hidden="true"/>
          <div className="cj-timeline__content">
            <span className="cj-timeline__title">{asset.movement} · {asset.movementType} <StatusBadge label="Confirmado" tone="neutral"/></span>
            <span className="cj-timeline__detail">Sin orden de compra <ArrowRight size={12} aria-label="hacia"/> {asset.location}</span>
            <span className="cj-timeline__meta">{formatDateTime('2026-09-24T17:11:00-05:00')}</span>
          </div></li>
      </ol>
    </Card>
    <Card title="Historial de alertas" description="Las alertas resueltas permanecen trazables.">
      <div className="cj-rm-pad">{asset.attention?<AlertItem/>:<Empty message="Sin alertas registradas."/>}</div>
    </Card>
  </div>;
}

function OdometerTab(){
  const [initial,setInitial]=useState('');
  return <div className="cj-rm-stack">
    <Card title="Odómetro" description="Inicial manual; actual preparado para importaciones de otros módulos.">
      <div className="cj-rm-odometer">
        <NumberInput label="Kilometraje inicial (km)" integer value={initial} onChange={event=>setInitial(event.currentTarget.value)}/>
        <div className="cj-rm-odometer__current"><span className="cj-rm-field__label">Kilometraje actual</span><strong>Pendiente</strong><small>Sin actualización externa</small></div>
        <Button variant="primary">Guardar inicial</Button>
      </div>
    </Card>
    <Card title="Historial de kilometraje"><Empty message="Sin eventos de odómetro."/></Card>
  </div>;
}

function Card({title,description,children}:{title:string;description?:string;children:ReactNode}){
  const id=useId();
  return <section className="cj-rm-card" aria-labelledby={id}>
    <div className="cj-rm-card__head"><h3 id={id}>{title}</h3>{description&&<p>{description}</p>}</div>
    {children}
  </section>;
}

function Empty({message}:{message:string}){
  return <div className="cj-rm-empty"><Inbox size={32} aria-hidden="true"/><p>{message}</p></div>;
}

function AlertItem(){
  return <div className="cj-rm-alert" role="note">
    <strong>Matrícula vencida el {formatNumericDate(new Date('2026-10-31T12:00:00-05:00'))}</strong>
    <small>SIC: Recursos Materiales · {formatDateTime('2026-12-07T17:30:00-05:00')}</small>
  </div>;
}
