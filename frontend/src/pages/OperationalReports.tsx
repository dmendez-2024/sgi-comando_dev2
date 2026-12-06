import {OBJECT_URL_REVOKE_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import {DialogSurface} from '../ui/DialogSurface';
import SidePanel from '../ui/SidePanel';
import {RecordFields, RecordSection, RecordSummary, RecordText, RecordView} from '../ui/RecordView';
import {DateInput} from '../ui/DateInput';
import {useEffect,useState} from 'react';
import {CalendarClock,CalendarDays,ChevronLeft,ChevronRight,Clock3,Download,Eye,FileText,Gauge,Hash,Layers,MapPin,RefreshCw,Search,X} from 'lucide-react';
import {Checkbox, NumberInput} from '../ui/Field';
import {formatGuayaquilMediumDateTime, formatOneDecimal, toGuayaquilDateKey} from '../lib/format';
import {ApiError,binaryRequest,request} from '../api';
import SearchableSelect from '../ui/SearchableSelect';
import './operational-reports.css';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import './OperationalReportsPilot.css';

type Options={national:boolean;companies:{id:string;name:string}[]};
type Report={jobId:string;id:string|null;reportCode:string;scopeLabel:string;operationalDate:string;shiftType:string;status:string;reportVersion:number|null;generatedAt:string|null;ndo:number|null;reason:string|null;reasons?:string[]};
const states:Record<string,string>={PENDING:'Pendiente',GENERATING:'Generando',AVAILABLE:'Disponible',INCOMPLETE:'Incompleto',FAILED:'Error de generación',REPLACED:'Reemplazado'};
const localDate=(offset=0)=>{const date=new Date();date.setDate(date.getDate()+offset);return toGuayaquilDateKey(date)};
const stamp=(value:string|null)=>value?formatGuayaquilMediumDateTime(new Date(value)):'Pendiente';

export default function OperationalReports(){
  const [options,setOptions]=useState<Options|null>(null),[tab,setTab]=useState<'SHIFT'|'WEEK'>('SHIFT');
  const [from,setFrom]=useState(()=>localDate(-29)),[to,setTo]=useState(()=>localDate());
  const [fromValid,setFromValid]=useState(true),[toValid,setToValid]=useState(true);
  const [type,setType]=useState(''),[scope,setScope]=useState(''),[company,setCompany]=useState(''),[status,setStatus]=useState(''),[version,setVersion]=useState('');
  const [history,setHistory]=useState(false),[page,setPage]=useState(0),[more,setMore]=useState(false),[revision,setRevision]=useState(0);
  const [rows,setRows]=useState<Report[]>([]),[loading,setLoading]=useState(true),[error,setError]=useState(''),[denied,setDenied]=useState(false),[busy,setBusy]=useState('');
  const [pdfError,setPdfError]=useState('');
  const [preview,setPreview]=useState<{url:string;title:string}|null>(null);
  const [selected,setSelected]=useState<Report|null>(null);
  useEffect(()=>{let active=true;void request<Options>('/api/reports/operational/options').then(value=>{if(active){setDenied(false);setOptions(value)}}).catch(e=>{if(active){setDenied(e instanceof ApiError&&e.status===403);setError('No se pudo consultar el acceso a los reportes.');setLoading(false)}});return()=>{active=false}},[revision]);
  useEffect(()=>{if(!options)return;
    if(!fromValid||!toValid){setLoading(false);return}
    let active=true;setLoading(true);setError('');
    if(tab==='WEEK'&&!options.national){setRows([]);setLoading(false);return;}
    const query=new URLSearchParams({from,to,page:String(page),history:String(history),frequency:tab});
    if(tab==='WEEK')query.set('type','WEEK');else if(type)query.set('type',type);
    if(scope)query.set('scope',scope);if(company)query.set('companyId',company);if(status)query.set('status',status);if(version)query.set('version',version);
    void request<{items:Report[];hasMore:boolean}>(`/api/reports/operational?${query}`).then(result=>{if(active){setRows(result.items);setMore(result.hasMore)}}).catch(e=>{if(active){setRows([]);setError(e instanceof ApiError&&e.status===400?'Revise las fechas: el rango máximo es de 366 días.':'No se pudieron cargar los reportes. Puede reintentar.')}}).finally(()=>{if(active)setLoading(false)});
    return()=>{active=false};
  },[options,tab,from,to,fromValid,toValid,type,scope,company,status,version,history,page,revision]);
  useEffect(()=>()=>{if(preview)URL.revokeObjectURL(preview.url)},[preview]);
  useEffect(()=>{const handler=(e:KeyboardEvent)=>{if(e.key==='Escape'){setPreview(null);setSelected(null)}};window.addEventListener('keydown',handler);return()=>window.removeEventListener('keydown',handler)},[]);
  useEffect(()=>{setSelected(current=>current?rows.find(row=>row.jobId===current.jobId&&row.id===current.id)??null:null)},[rows]);
  const filter=(set:(v:string)=>void)=>(event:React.ChangeEvent<HTMLInputElement|HTMLSelectElement>)=>{set(event.target.value);setPage(0)};
  const filterSelection=(set:(v:string)=>void)=>(value:string|null)=>{set(value??'');setPage(0)};
  const open=async(row:Report,download:boolean)=>{if(!row.id)return;setBusy(row.id);setPdfError('');try{
    const blob=await binaryRequest(`/api/reports/operational/${encodeURIComponent(row.id)}/pdf?download=${download}`);const url=URL.createObjectURL(blob);
    if(download){const a=document.createElement('a');a.href=url;a.download=`${row.reportCode}-${row.operationalDate}-${row.shiftType}-v${row.reportVersion}.pdf`;a.click();setTimeout(()=>URL.revokeObjectURL(url),OBJECT_URL_REVOKE_MS)}
    else setPreview({url,title:`${row.scopeLabel} · ${row.operationalDate} · v${row.reportVersion}`});
  }catch{setPdfError('No se pudo abrir el PDF. Verifique su conexión y permisos.')}finally{setBusy('')}};
  if(denied)return <div className="opr-library cns-page nov-page cj-pilot reports-pilot"><header className="opr-heading cns-topbar nov-topbar"><div><div className="page-backline">Reportes / Reportería Ad-Hoc</div><h1 id="cj-page-title" tabIndex={-1}>Reportería Ad-Hoc</h1><p>Consulta informes operacionales programados, sus estados y versiones disponibles.</p></div></header><div role="alert" className="opr-message">Su perfil no tiene acceso a la reportería operacional.</div></div>;
  return <div className="opr-library cns-page nov-page cj-pilot reports-pilot">
    <header className="opr-heading cns-topbar nov-topbar"><div><div className="page-backline">Reportes / Reportería Ad-Hoc</div><h1 id="cj-page-title" tabIndex={-1}>Reportería Ad-Hoc</h1><p>Consulta informes operacionales programados, sus estados y versiones disponibles.</p></div><button type="button" className="opr-button opr-refresh" onClick={()=>setRevision(v=>v+1)} disabled={loading}><RefreshCw size={16}/>Actualizar</button></header>
    <div className="opr-schedule"><CalendarClock size={22}/><div><strong>Publicación automática · Ecuador</strong><span>Nocturno 07:50 · Diurno 19:50 · Semanal lunes, tras consolidar el nocturno del domingo.</span></div></div>
    <section className="opr-search-card cns-main-card nov-main-card">
      <div className="opr-search-head cns-card-head"><div className="opr-search-title"><div className="cns-title"><Search size={20}/><h3>Búsqueda de informes</h3></div><span className="opr-filter-hint">Los resultados se actualizan al cambiar los filtros.</span></div><div className="opr-tabs cns-tabs" role="tablist" aria-label="Tipo de reporte"><button type="button" className={tab==='SHIFT'?'active':''} role="tab" aria-selected={tab==='SHIFT'} onClick={()=>{setTab('SHIFT');setPage(0)}}>Por Turno</button>{options?.national&&<button type="button" className={tab==='WEEK'?'active':''} role="tab" aria-selected={tab==='WEEK'} onClick={()=>{setTab('WEEK');setType('');setPage(0)}}>Semanal</button>}</div></div>
      <div className="opr-filters cns-filter-grid nov-filter-grid">
        <DateInput mode="date" label="Desde" value={from||null} onValueChange={filterSelection(setFrom)} onDateValidityChange={setFromValid}/>
        <DateInput mode="date" label="Hasta" value={to||null} onValueChange={filterSelection(setTo)} onDateValidityChange={setToValid}/>
        {tab==='SHIFT'&&<label className="cns-field"><span>Turno</span><SearchableSelect className="nov-field" ariaLabel="Turno" showSearch={false} value={type} onChange={filterSelection(setType)} options={[{value:'',label:'Todos'},{value:'DAY',label:'Diurno'},{value:'NIGHT',label:'Nocturno'}]}/></label>}
        {options?.national&&<label className="cns-field"><span>Ámbito</span><SearchableSelect className="nov-field" ariaLabel="Ámbito" showSearch={false} value={scope} onChange={filterSelection(setScope)} options={[{value:'',label:'Todos'},{value:'NATIONAL',label:'Nacional'},{value:'COMPANY',label:'Compañía'}]}/></label>}
        <label className="cns-field"><span>Compañía</span><SearchableSelect className="nov-field" ariaLabel="Compañía" value={company} onChange={filterSelection(setCompany)} searchPlaceholder="Buscar compañía…" options={[{value:'',label:'Todas las autorizadas'},...(options?.companies??[]).map(c=>({value:c.id,label:c.name}))]}/></label>
        <label className="cns-field"><span>Estado</span><SearchableSelect className="nov-field" ariaLabel="Estado" showSearch={false} value={status} onChange={filterSelection(setStatus)} options={[{value:'',label:'Todos'},...Object.entries(states).map(([value,label])=>({value,label}))]}/></label>
        <NumberInput integer label="Versión" placeholder="Todas" value={version} onChange={filter(setVersion)}/>
        <Checkbox className="opr-check" label="Incluir versiones anteriores" checked={history} onChange={e=>{setHistory(e.target.checked);setPage(0)}}/>
      </div>
    </section>
    {pdfError&&<div role="alert" className="opr-message error">{pdfError}</div>}
    <div className="opr-table-wrap cns-results-card nov-results-card" aria-busy={loading}><div className="opr-results-head cns-results-head nov-results-head"><h3>Informes ({loading?'…':rows.length})</h3><div>Ordenados por: <strong>Período operativo</strong></div></div><div className="opr-table-scroll cns-table-wrap nov-table-wrap"><DataTable caption="Informes operativos" className="cns-table nov-table opr-report-table"
      rows={rows} getRowId={row => `${row.jobId}-${row.id??'pending'}`}
      emptyMessage="No hay informes para estos filtros. Los reportes aparecerán después de su generación programada."
      loadingMessage={loading?'Consultando informes…':undefined}
      rowClassName={row => selected?.jobId===row.jobId&&selected?.id===row.id?'selected':''}
      onRowClick={(row, element) => { element.querySelector<HTMLButtonElement>('.cj-data-table__row-action')?.focus({preventScroll: true}); setSelected(row); }}
      error={!loading?error||undefined:undefined} onRetry={()=>setRevision(value=>value+1)}
      columns={[
        {id: "period", header: "Período operativo", mobileLabel: "Período operativo", cell: row => <><button type="button" className="cj-data-table__row-action" aria-pressed={selected?.jobId===row.jobId&&selected?.id===row.id} onClick={()=>setSelected(row)}>{row.operationalDate}</button><small>{row.shiftType==='DAY'?'Diurno':row.shiftType==='NIGHT'?'Nocturno':'Semana lunes–domingo'}</small></>},
        {id: "report", header: "Informe", mobileLabel: "Informe", cell: row => <>{row.reportCode}<small>{row.reportVersion?`Versión ${row.reportVersion}`:'Esperando generación'}</small></>},
        {id: "scope", header: "Ámbito", mobileLabel: "Ámbito", cell: row => row.scopeLabel},
        {id: "score", header: <><span title="Puntaje agregado que informa el reporte">NDO</span><small>Puntaje</small></>, mobileLabel: "NDO · puntaje", cell: row => <><strong>{row.ndo==null?'ND':formatOneDecimal(row.ndo)}</strong><small>{row.ndo==null?'No evaluable':'/ 100'}</small></>},
        {id: "status", header: "Estado", mobileLabel: "Estado", cell: row => <><span className={`opr-status ${row.status.toLowerCase()}`}>{states[row.status]??row.status}</span>{(row.reasons?.length||row.reason)&&<small>Seleccione para ver el motivo</small>}</>},
        {id: "generated", header: "Generado", mobileLabel: "Generado", cell: row => stamp(row.generatedAt)},
        {id: "pdf", header: "PDF", mobileLabel: "PDF", cell: row => <div className="opr-actions"><button type="button" className="opr-button" disabled={!row.id||busy===row.id} onClick={event=>{event.stopPropagation();void open(row,false)}} title="Previsualizar PDF" aria-label={`Previsualizar ${row.scopeLabel}`}><Eye size={15}/><span>Ver PDF</span></button><button type="button" className="opr-button" disabled={!row.id||busy===row.id} onClick={event=>{event.stopPropagation();void open(row,true)}} title="Descargar PDF" aria-label={`Descargar ${row.scopeLabel}`}><Download size={15}/><span>Descargar</span></button></div>}
      ]}/></div></div>
    <footer className="opr-pagination"><span>{rows.length?`Mostrando ${page*50+1}–${page*50+rows.length} informes${more?" · hay más resultados":""}`:"No hay informes en esta página"}</span><div className="opr-page-controls"><button type="button" className="opr-button" aria-label="Página anterior" title="Página anterior" disabled={page===0||loading} onClick={()=>setPage(v=>v-1)}><ChevronLeft size={16}/></button><span>Página <strong>{page+1}</strong></span><button type="button" className="opr-button" aria-label="Página siguiente" title="Página siguiente" disabled={!more||loading} onClick={()=>setPage(v=>v+1)}><ChevronRight size={16}/></button></div></footer>
    {selected&&<SidePanel id="opr-report-detail" mode="modal" size="lg" title={`Detalle del informe ${selected.reportCode}`} description={selected.scopeLabel} onClose={()=>setSelected(null)}
      actions={<>
        <button type="button" disabled={!selected.id||busy===selected.id} onClick={()=>void open(selected,false)}><Eye size={15} aria-hidden="true"/>Ver PDF</button>
        <button type="button" className="cj-side-panel__primary" disabled={!selected.id||busy===selected.id} onClick={()=>void open(selected,true)}><Download size={15} aria-hidden="true"/>Descargar</button>
      </>}>
      <RecordView className="opr-detail-body">
        <RecordSummary type="Informe" typeIcon={<FileText size={16} aria-hidden="true"/>} title={selected.reportCode}
          status={<span className={`opr-status ${selected.status.toLowerCase()}`}>{states[selected.status]??selected.status}</span>}/>
        <RecordFields items={[
          {icon:Gauge,label:'NDO',value:selected.ndo==null?'ND · NDO no evaluable':`${formatOneDecimal(selected.ndo)} / 100`},
          {icon:CalendarDays,label:'Período operativo',value:selected.operationalDate},
          {icon:Clock3,label:'Turno',value:selected.shiftType==='DAY'?'Diurno':selected.shiftType==='NIGHT'?'Nocturno':'Semana lunes–domingo'},
          {icon:MapPin,label:'Ámbito',value:selected.scopeLabel},
          {icon:Layers,label:'Versión',value:selected.reportVersion?`Versión ${selected.reportVersion}`:'Esperando generación'},
          {icon:CalendarClock,label:'Generado',value:stamp(selected.generatedAt)},
          {icon:Hash,label:'Identificador del proceso',value:<span className="mono">{selected.jobId}</span>},
        ]}/>
        {(selected.reasons?.length||selected.reason)&&<RecordSection title="Motivos del estado">{selected.reasons?.map(reason=><RecordText key={reason}>{reason}</RecordText>)}{selected.reason&&<RecordText>{selected.reason}</RecordText>}</RecordSection>}
        {!selected.reasons?.length&&!selected.reason&&<RecordSection title="Integridad del informe"><RecordText>No se registraron observaciones para esta versión.</RecordText></RecordSection>}
      </RecordView>
    </SidePanel>}
    {preview&&<DialogSurface className="opr-modal" label={preview.title} onClose={()=>setPreview(null)}><div className="opr-preview"><header><strong>{preview.title}</strong><button type="button" className="opr-button" onClick={()=>setPreview(null)} aria-label="Cerrar previsualización"><X size={20}/></button></header><iframe title={preview.title} src={preview.url}/></div></DialogSurface>}
  </div>;
}
