import {OBSINT_REPORT_URL_REVOKE_MS} from '../ui/timing';
import DataTable from '../ui/DataTable';
import {DateInput} from '../ui/DateInput';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/RemainingPages.css';
import SearchableSelect from '../ui/SearchableSelect';
import {useEffect, useMemo, useState} from 'react';
import {ChevronLeft, ChevronRight, ClipboardList, FileDown, RefreshCw, Search, ShieldCheck} from 'lucide-react';
import {binaryRequest, getUser, request} from '../api';
import {identEnabled, identRoles} from '../security/identAuth';
import {errorText} from './obsintApi';
import './obsint-reports.css';
import {dateFormatter, localeString} from '../lib/format';

/** Un "Informe Diario de Consignas": un Punto en un día (yyyy-MM-dd). compliance: 0–1, null si solo hubo respuestas Incierto. */
export type ObsintReport={pointId:string;date:string;client:string;point:string;executed:number;compliance:number|null};

/** Fecha de hoy en Ecuador como yyyy-MM-dd, desplazada days días. */
const ecuadorDay=(days=0)=>{
  const parts=dateFormatter('en-CA',{timeZone:'America/Guayaquil',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date());
  const d=new Date(`${parts}T12:00:00`);d.setDate(d.getDate()+days);
  return `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`;
};
const showDate=(day:string)=>localeString(new Date(`${day}T12:00:00`),'date','es-EC',{day:'numeric',month:'short',year:'numeric'}).replace('.','');
/** Páginas a mostrar: 1 2 3 4 5 … 25, con la actual siempre visible. */
const pageList=(current:number,total:number):(number|'…')[]=>{
  if(total<=7)return Array.from({length:total},(_,i)=>i+1);
  const start=Math.max(1,Math.min(current-2,total-5)),end=Math.min(total-1,start+4);
  const list:(number|'…')[]=[];
  for(let p=start;p<=end;p++)list.push(p);
  if(end<total-1)list.push('…');
  list.push(total);
  if(start>1)list.unshift(...(start>2?[1,'…' as const]:[1]));
  return list;
};

export function canViewObsintReports(){
  return identEnabled()
    ?identRoles().some(role=>role==='PRESIDENTE'||role==='DIRECTOR_NACIONAL'||role==='DIRECTOR_OPERACIONES_NACIONAL')
    :getUser()==='presidente'||getUser()==='dnacional'||getUser()==='don';
}

/** Reportes OBSINT (diapositiva 12): un informe diario por Cliente y Punto, con filtros y descarga en PDF (diapositiva 13). */
export default function ObsintReports({onBack}:{onBack:()=>void}){
  const initial={client:'',point:'',from:ecuadorDay(-29),to:ecuadorDay()};
  const [reports,setReports]=useState<ObsintReport[]>([]);
  const [loading,setLoading]=useState(true);
  const [error,setError]=useState('');
  const [client,setClient]=useState('');
  const [point,setPoint]=useState('');
  const [from,setFrom]=useState(initial.from);
  const [to,setTo]=useState(initial.to);
  const [dateReset,setDateReset]=useState(0);
  const [applied,setApplied]=useState(initial);
  const [page,setPage]=useState(1);
  const [pageSize,setPageSize]=useState(10);
  const [downloading,setDownloading]=useState('');

  // El rango de fechas se consulta al servidor; cliente y punto se filtran aquí.
  useEffect(()=>{
    if(!canViewObsintReports()){setError('No tiene acceso a los reportes OBSINT.');setLoading(false);return}
    let active=true;
    setLoading(true);
    const query=new URLSearchParams({from:applied.from,to:applied.to});
    void request<ObsintReport[]>(`/api/obsint/reports?${query}`).then(rows=>{if(active){setReports(rows);setError('')}})
      .catch(cause=>{if(active)setError(errorText(cause))}).finally(()=>{if(active)setLoading(false)});
    return()=>{active=false};
  },[applied.from,applied.to]);

  const clients=useMemo(()=>[...new Set(reports.map(report=>report.client))].sort((a,b)=>a.localeCompare(b,'es')),[reports]);
  const points=useMemo(()=>[...new Set(reports.filter(report=>!client||report.client===client).map(report=>report.point))].sort((a,b)=>a.localeCompare(b,'es')),[reports,client]);
  const filtered=useMemo(()=>reports.filter(report=>(!applied.client||report.client===applied.client)&&(!applied.point||report.point===applied.point)),[reports,applied]);
  const totalPages=Math.max(1,Math.ceil(filtered.length/pageSize));
  const currentPage=Math.min(page,totalPages);
  const rows=filtered.slice((currentPage-1)*pageSize,currentPage*pageSize);
  const rangeError=!from||!to?'Indique la fecha desde y hasta.':from>to?'La fecha inicial no puede ser posterior a la final.':'';

  function clear(){setDateReset(value=>value+1);setClient('');setPoint('');setFrom(initial.from);setTo(initial.to);setApplied(initial);setPage(1)}
  async function download(report:ObsintReport){
    const key=`${report.pointId}:${report.date}`;
    setDownloading(key);setError('');
    try{
      const blob=await binaryRequest(`/api/obsint/reports/points/${encodeURIComponent(report.pointId)}/days/${report.date}/pdf`);
      const url=URL.createObjectURL(blob);
      const link=document.createElement('a');link.href=url;link.download=`obsint-${report.point.replace(/[^\p{L}\p{N}]+/gu,'-').toLowerCase()}-${report.date}.pdf`;link.click();
      window.setTimeout(()=>URL.revokeObjectURL(url),OBSINT_REPORT_URL_REVOKE_MS);
    }catch(cause){setError(errorText(cause))}finally{setDownloading('')}
  }

  if(!canViewObsintReports())return <div className="obs-page nov-page cj-pilot ux-remaining-pilot"><div className="obs-error">No tiene acceso a los reportes OBSINT.</div><button type="button" className="obs-reports-back" onClick={onBack}>Volver a Consola</button></div>;
  return <div className="obs-page nov-page cj-pilot ux-remaining-pilot obs-reports">
    <div className="obs-reports-titlebar">
      <div className="obs-hero"><h1 id="cj-page-title" tabIndex={-1}>Reportes OBSINT</h1><p>Listado de reportes generados por los monitores de OBSINT.</p><small>Consulte, filtre y descargue los reportes en formato PDF.</small></div>
      <div className="obs-reports-title-actions"><button type="button" disabled title="Modelos de Compañía no disponible"><ClipboardList size={15}/>Modelos de Compañía</button><button type="button" disabled title="Estándares Cajamarca no disponible"><ShieldCheck size={15}/>Estándares Cajamarca</button></div>
    </div>
    <section className="obs-card obs-reports-filters">
      <label>Cliente<SearchableSelect className="nov-field" ariaLabel={"Cliente"} value={String((client)??'')} onChange={selectedValue=>{setClient(selectedValue);setPoint('')}} showSearch={true} options={[({value:String(""),label:"Todos los clientes"}),...(clients.map(value=>({value:String(value),label:(value)})))]}/></label>
      <label>Punto<SearchableSelect className="nov-field" ariaLabel={"Punto"} value={String((point)??'')} onChange={selectedValue=>setPoint(selectedValue)} showSearch={true} options={[({value:String(""),label:"Todos los puntos"}),...(points.map(value=>({value:String(value),label:(value)})))]}/></label>
      <DateInput key={`from-${dateReset}`} mode="date" label="Fecha desde" value={from||null} onValueChange={value=>setFrom(value??'')}/>
      <DateInput key={`to-${dateReset}`} mode="date" label="Fecha hasta" value={to||null} onValueChange={value=>setTo(value??'')}/>
      <button type="button" className="obs-reports-apply" disabled={Boolean(rangeError)} onClick={()=>{setApplied({client,point,from,to});setPage(1)}}><Search size={15}/>Aplicar filtros</button>
      <button type="button" className="obs-reports-clear" onClick={clear}><RefreshCw size={15}/>Limpiar</button>
    </section>
    {rangeError&&<div className="obs-error">{rangeError}</div>}
    {error&&<div className="obs-error" role="alert">{error}</div>}
    <section className="obs-card obs-reports-list">
      <header><h3>Reportes ({filtered.length})</h3><p>Lista de reportes generados en base a la ejecución de consignas OBSINT.</p></header>
      <div className="obs-reports-table-wrap"><DataTable caption="Reportes OBSINT"
        rows={rows} getRowId={report => `${report.pointId}:${report.date}`}
        emptyMessage="No hay reportes que coincidan con los filtros."
        loadingMessage={loading?'Cargando reportes…':undefined}
        columns={[
          {id: "number", header: "#", cell: (report, index) => (currentPage-1)*pageSize+index+1},
          {id: "client", header: "Cliente", cell: report => <strong>{report.client}</strong>},
          {id: "point", header: "Punto", cell: report => report.point},
          {id: "date", header: "Fecha", cell: report => showDate(report.date)},
          {id: "file", header: "Archivo", cell: report => { const key=`${report.pointId}:${report.date}`; return <button type="button" className="obs-reports-download" disabled={Boolean(downloading)} onClick={()=>void download(report)}><FileDown size={15}/>{downloading===key?'Descargando…':'Descargar PDF'}</button>; }}
        ]}/></div>
      <footer><span>Mostrando {filtered.length?(currentPage-1)*pageSize+1:0} a {Math.min(currentPage*pageSize,filtered.length)} de {filtered.length} reportes</span>
        <div><button type="button" aria-label="Página anterior" disabled={currentPage===1} onClick={()=>setPage(currentPage-1)}><ChevronLeft size={16} aria-hidden="true"/></button>
          {pageList(currentPage,totalPages).map((p,i)=>p==='…'?<span key={`gap-${i}`} className="obs-reports-gap">…</span>
            :<button type="button" key={p} className={p===currentPage?'active':''} aria-current={p===currentPage?'page':undefined} onClick={()=>setPage(p)}>{p}</button>)}
          <button type="button" aria-label="Página siguiente" disabled={currentPage===totalPages} onClick={()=>setPage(currentPage+1)}><ChevronRight size={16} aria-hidden="true"/></button>
          <SearchableSelect className="nov-field" ariaLabel={"Reportes por página"} value={String((pageSize)??'')} onChange={selectedValue=>{setPageSize(Number(selectedValue));setPage(1)}} showSearch={false} options={[({value:String(10),label:"10 por página"}),({value:String(20),label:"20 por página"}),({value:String(50),label:"50 por página"})]}/></div>
      </footer>
    </section>
  </div>;
}
