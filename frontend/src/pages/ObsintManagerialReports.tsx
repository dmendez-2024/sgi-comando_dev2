import {OBJECT_URL_REVOKE_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import {DialogSurface} from '../ui/DialogSurface';
import SidePanel from '../ui/SidePanel';
import {RecordFields, RecordSection, RecordSummary, RecordText, RecordView} from '../ui/RecordView';
import {DateInput} from '../ui/DateInput';
import {useEffect, useMemo, useState} from 'react';
import {CalendarClock, CalendarDays, ChevronLeft, ChevronRight, Clock3, Download, Eye, FileText, Gauge, MapPin, RefreshCw, Search, X} from 'lucide-react';
import {Checkbox} from '../ui/Field';
import {formatGuayaquilMediumDateTime, formatPercent, toGuayaquilDateKey} from '../lib/format';
import {ApiError, binaryRequest, request} from '../api';
import SearchableSelect from '../ui/SearchableSelect';
import './operational-reports.css';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import './OperationalReportsPilot.css';

type Point={id:string;name:string};
type Client={name:string;points:Point[]};
type Options={scheduleEnabled:boolean;proposedWeeklyCut:string;clients:Client[]};
type Report={id:string;periodicity:'WEEK'|'MONTH';reportType:string;periodStart:string;periodEnd:string;periodLabel:string;scopeLabel:string;status:string;reportVersion:number;generatedAt:string;executed:number;compliance:number|null;verifiability:number|null;focus:string;yes:number;no:number;uncertain:number;averageSeconds:number|null};
const states:Record<string,string>={AVAILABLE:'Disponible',SIN_VERIFICACIONES:'Sin verificaciones',INCOMPLETE:'Incompleto',REPLACED:'Reemplazado'};
const localDate=(offset=0)=>{const date=new Date();date.setDate(date.getDate()+offset);return toGuayaquilDateKey(date)};
const stamp=(value:string|null)=>value?formatGuayaquilMediumDateTime(new Date(value)):'Pendiente';
const percent=(value:number|null)=>value==null?'N/A':formatPercent(value*100);

/** Reportes → Reportería OBSINT. Misma consulta que Ad-Hoc, para el consolidado semanal y mensual. */
export default function ObsintManagerialReports(){
  const [options,setOptions]=useState<Options|null>(null);
  const [tab,setTab]=useState<'WEEK'|'MONTH'>('WEEK');
  const [from,setFrom]=useState(()=>localDate(-29)),[to,setTo]=useState(()=>localDate());
  const [fromValid,setFromValid]=useState(true),[toValid,setToValid]=useState(true);
  const [client,setClient]=useState(''),[point,setPoint]=useState(''),[status,setStatus]=useState(''),[history,setHistory]=useState(false);
  const [page,setPage]=useState(0),[more,setMore]=useState(false),[revision,setRevision]=useState(0);
  const [rows,setRows]=useState<Report[]>([]),[loading,setLoading]=useState(true),[error,setError]=useState(''),[denied,setDenied]=useState(false),[busy,setBusy]=useState('');
  const [pdfError,setPdfError]=useState('');
  const [preview,setPreview]=useState<{url:string;title:string}|null>(null);
  const [selected,setSelected]=useState<Report|null>(null);
  const points=useMemo(()=>{
    const source=client?options?.clients.filter(item=>item.name===client):options?.clients;
    return (source??[]).flatMap(item=>item.points.map(row=>({...row,client:item.name})));
  },[options,client]);
  useEffect(()=>{
    let active=true;
    void request<Options>('/api/reports/obsint/options').then(value=>{if(active){setDenied(false);setOptions(value)}}).catch(e=>{if(active){setDenied(e instanceof ApiError&&e.status===403);setError('No se pudo consultar el acceso a Reportería OBSINT.');setLoading(false)}});
    return()=>{active=false};
  },[revision]);
  useEffect(()=>{
    if(!options)return;
    if(!fromValid||!toValid){setLoading(false);return}
    let active=true;setLoading(true);setError('');
    const query=new URLSearchParams({from,to,page:String(page),history:String(history),periodicity:tab});
    if(client)query.set('client',client);if(point)query.set('pointId',point);if(status)query.set('status',status);
    void request<{items:Report[];hasMore:boolean}>(`/api/reports/obsint?${query}`).then(result=>{if(active){setRows(result.items);setMore(result.hasMore)}}).catch(e=>{if(active){setRows([]);setError(e instanceof ApiError&&e.status===400?'Revise las fechas: el rango máximo es de 366 días.':'No se pudieron cargar los reportes. Puede reintentar.')}}).finally(()=>{if(active)setLoading(false)});
    return()=>{active=false};
  },[options,tab,from,to,fromValid,toValid,client,point,status,history,page,revision]);
  useEffect(()=>()=>{if(preview)URL.revokeObjectURL(preview.url)},[preview]);
  useEffect(()=>{const handler=(e:KeyboardEvent)=>{if(e.key==='Escape'){setPreview(null);setSelected(null)}};window.addEventListener('keydown',handler);return()=>window.removeEventListener('keydown',handler)},[]);
  useEffect(()=>{setSelected(current=>current?rows.find(row=>row.id===current.id)??null:null)},[rows]);
  const choose=(set:(value:string)=>void)=>(value:string|null)=>{set(value??'');setPage(0)};
  const clear=()=>{setClient('');setPoint('');setStatus('');setHistory(false);setFrom(localDate(-29));setTo(localDate());setPage(0)};
  const open=async(row:Report,download:boolean)=>{setBusy(row.id);setPdfError('');try{
    const blob=await binaryRequest(`/api/reports/obsint/${encodeURIComponent(row.id)}/pdf?download=${download}`);const url=URL.createObjectURL(blob);
    if(download){const a=document.createElement('a');a.href=url;a.download=`${row.periodicity==='WEEK'?'obs-s':'obs-m'}-${row.periodStart}-v${row.reportVersion}.pdf`;a.click();setTimeout(()=>URL.revokeObjectURL(url),OBJECT_URL_REVOKE_MS)}
    else setPreview({url,title:`${row.scopeLabel} · ${row.periodLabel} · v${row.reportVersion}`});
  }catch{setPdfError('No se pudo abrir el PDF. Verifique su conexión y permisos.')}finally{setBusy('')}};
  if(denied)return <div className="opr-library cns-page nov-page cj-pilot reports-pilot"><header className="opr-heading cns-topbar nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Reportería OBSINT</h1><p>Consulta los consolidados semanales y mensuales de verificaciones OBSINT.</p></div></header><div role="alert" className="opr-message">Su perfil no tiene acceso a Reportería OBSINT.</div></div>;
  return <div className="opr-library cns-page nov-page cj-pilot reports-pilot">
    <header className="opr-heading cns-topbar nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Reportería OBSINT</h1><p>Consulta los consolidados semanales y mensuales de verificaciones OBSINT.</p></div><button type="button" className="opr-button opr-refresh" onClick={()=>setRevision(v=>v+1)} disabled={loading}><RefreshCw size={16}/>Actualizar</button></header>
    <div className="opr-schedule"><CalendarClock size={22}/><div><strong>Cortes cerrados · {options?.proposedWeeklyCut??'lunes 07:50'}</strong><span>{options?.scheduleEnabled?'La publicación automática está activa.':'La publicación automática queda pendiente de confirmación de Operaciones. Un corte ya cerrado se consolida al consultarlo.'}</span></div></div>
    <section className="opr-search-card cns-main-card nov-main-card">
      <div className="opr-search-head cns-card-head"><div className="opr-search-title"><div className="cns-title"><Search size={20}/><h3>Búsqueda de informes</h3></div><span className="opr-filter-hint">Los resultados se actualizan al cambiar los filtros.</span></div><div className="opr-tabs cns-tabs" role="tablist" aria-label="Periodicidad"><button type="button" className={tab==='WEEK'?'active':''} role="tab" aria-selected={tab==='WEEK'} onClick={()=>{setTab('WEEK');setPage(0)}}>Semanal</button><button type="button" className={tab==='MONTH'?'active':''} role="tab" aria-selected={tab==='MONTH'} onClick={()=>{setTab('MONTH');setPage(0)}}>Mensual</button></div></div>
      <div className="opr-filters obs-mgr-filters">
        <DateInput mode="date" label="Desde" value={from||null} onValueChange={choose(setFrom)} onDateValidityChange={setFromValid}/>
        <DateInput mode="date" label="Hasta" value={to||null} onValueChange={choose(setTo)} onDateValidityChange={setToValid}/>
        <label className="cns-field"><span>Cliente</span><SearchableSelect className="nov-field" ariaLabel="Cliente" value={client} onChange={value=>{setClient(value??'');setPoint('');setPage(0)}} searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos los autorizados'},...(options?.clients??[]).map(item=>({value:item.name,label:item.name}))]}/></label>
        <label className="cns-field"><span>Punto</span><SearchableSelect className="nov-field" ariaLabel="Punto" value={point} onChange={choose(setPoint)} searchPlaceholder="Buscar punto…" options={[{value:'',label:'Todos los puntos'},...points.map(item=>({value:item.id,label:client?item.name:`${item.client} · ${item.name}`}))]} /></label>
        <label className="cns-field"><span>Estado</span><SearchableSelect className="nov-field" ariaLabel="Estado" showSearch={false} value={status} onChange={choose(setStatus)} options={[{value:'',label:'Todos'},...Object.entries(states).map(([value,label])=>({value,label}))]}/></label>
        <div className="obs-mgr-filter-tail">
          <Checkbox className="opr-check" label="Incluir versiones anteriores" checked={history} onChange={e=>{setHistory(e.target.checked);setPage(0)}}/>
          <button type="button" className="opr-button obs-mgr-clear" onClick={clear}>Limpiar</button>
        </div>
      </div>
    </section>
    {pdfError&&<div role="alert" className="opr-message error">{pdfError}</div>}
    <div className="opr-table-wrap cns-results-card nov-results-card" aria-busy={loading}><div className="opr-results-head cns-results-head nov-results-head"><h3>Informes ({loading?'…':rows.length})</h3><div>Ordenados por: <strong>Período operativo</strong></div></div><div className="opr-table-scroll cns-table-wrap nov-table-wrap"><DataTable caption="Informes OBSINT" className="cns-table nov-table opr-report-table obs-mgr-table"
      rows={rows} getRowId={row=>row.id}
      emptyMessage="No hay informes para estos filtros. Los cortes abiertos aparecen cuando cierra el período."
      loadingMessage={loading?'Consultando informes…':undefined}
      rowClassName={row=>selected?.id===row.id?'selected':''}
      onRowClick={(row, element)=>{element.querySelector<HTMLButtonElement>('.cj-data-table__row-action')?.focus({preventScroll:true});setSelected(row)}}
      error={!loading?error||undefined:undefined} onRetry={()=>setRevision(value=>value+1)}
      columns={[
        {id:'period', header:'Período operativo', mobileLabel:'Período operativo', className:'obs-mgr-lead', cell:row=>(<button type="button" className="cj-data-table__row-action" aria-pressed={selected?.id===row.id} onClick={()=>setSelected(row)}>{row.periodLabel}</button>)},
        {id:'report', header:'Informe', mobileLabel:'Informe', className:'obs-mgr-lead', cell:row=>(<>{row.reportType}<small>Versión {row.reportVersion}</small></>)},
        {id:'scope', header:'Ámbito', mobileLabel:'Ámbito', className:'obs-mgr-scope', cell:row=>row.scopeLabel},
        {id:'executed', header:'Verificaciones', mobileLabel:'Verificaciones', className:'obs-mgr-metric', cell:row=>(<strong className="obs-mgr-num">{row.executed}</strong>)},
        {id:'compliance', header:'Cumplimiento', mobileLabel:'Cumplimiento', className:'obs-mgr-metric', cell:row=>(<strong className="obs-mgr-num">{percent(row.compliance)}</strong>)},
        {id:'status', header:'Estado', mobileLabel:'Estado', className:'obs-mgr-status', cell:row=>(<span className={`opr-status ${row.status.toLowerCase()}`}>{states[row.status]??row.status}</span>)},
        {id:'generated', header:'Generado', mobileLabel:'Generado', className:'obs-mgr-when', cell:row=>stamp(row.generatedAt)},
        {id:'pdf', header:'PDF', mobileLabel:'PDF', className:'obs-mgr-pdf', cell:row=><div className="opr-actions"><button type="button" className="opr-button" disabled={busy===row.id} onClick={event=>{event.stopPropagation();void open(row,false)}} title="Previsualizar PDF" aria-label={`Previsualizar ${row.scopeLabel}`}><Eye size={15}/><span>Ver PDF</span></button><button type="button" className="opr-button" disabled={busy===row.id} onClick={event=>{event.stopPropagation();void open(row,true)}} title="Descargar PDF" aria-label={`Descargar ${row.scopeLabel}`}><Download size={15}/><span>Descargar</span></button></div>}
      ]}/></div>
      <footer className="opr-pagination"><span>{rows.length?`Mostrando ${page*50+1}–${page*50+rows.length} informes${more?' · hay más resultados':''}`:'No hay informes en esta página'}</span><div className="opr-page-controls"><button type="button" className="opr-button" aria-label="Página anterior" title="Página anterior" disabled={page===0||loading} onClick={()=>setPage(v=>v-1)}><ChevronLeft size={16}/></button><span>Página <strong>{page+1}</strong></span><button type="button" className="opr-button" aria-label="Página siguiente" title="Página siguiente" disabled={!more||loading} onClick={()=>setPage(v=>v+1)}><ChevronRight size={16}/></button></div></footer>
    </div>
    {selected&&<SidePanel id="obs-report-detail" mode="modal" size="lg" title={`${selected.reportType} · versión ${selected.reportVersion}`} description={selected.scopeLabel} onClose={()=>setSelected(null)}
      actions={<>
        <button type="button" disabled={busy===selected.id} onClick={()=>void open(selected,false)}><Eye size={15} aria-hidden="true"/>Ver PDF</button>
        <button type="button" className="cj-side-panel__primary" disabled={busy===selected.id} onClick={()=>void open(selected,true)}><Download size={15} aria-hidden="true"/>Descargar</button>
      </>}>
      <RecordView className="opr-detail-body">
        <RecordSummary type="Informe" typeIcon={<FileText size={16} aria-hidden="true"/>} title={selected.periodLabel}
          status={<span className={`opr-status ${selected.status.toLowerCase()}`}>{states[selected.status]??selected.status}</span>}/>
        <RecordFields items={[
          {icon:Gauge,label:'Cumplimiento',value:percent(selected.compliance)},
          {icon:Gauge,label:'Verificabilidad',value:percent(selected.verifiability)},
          {icon:CalendarDays,label:'Período operativo',value:selected.periodLabel},
          {icon:Clock3,label:'Tipo',value:selected.reportType},
          {icon:MapPin,label:'Ámbito',value:selected.scopeLabel},
          {icon:CalendarClock,label:'Generado',value:stamp(selected.generatedAt)},
        ]}/>
        <RecordSection title="Resultado"><RecordText>{selected.executed} verificaciones · {selected.yes} cumplidas · {selected.no} incumplidas · {selected.uncertain} inciertas.</RecordText><RecordText>{selected.focus}</RecordText></RecordSection>
      </RecordView>
    </SidePanel>}
    {preview&&<DialogSurface className="opr-modal" label={preview.title} onClose={()=>setPreview(null)}><div className="opr-preview"><header><strong>{preview.title}</strong><button type="button" className="opr-button" onClick={()=>setPreview(null)} aria-label="Cerrar previsualización"><X size={20}/></button></header><iframe title={preview.title} src={preview.url}/></div></DialogSurface>}
  </div>;
}
