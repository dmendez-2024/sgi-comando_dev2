import {useCallback,useEffect,useRef,useState} from 'react';
import {api} from '../api';
import TablePagination,{PAGE_SIZE} from '../components/TablePagination';
import FilterAccordion from '../components/FilterAccordion';
import {Search,FilterX} from 'lucide-react';
import SidePanel from '../ui/SidePanel';
import {errorMessage as describeError} from '../lib/errors';
import '../ui/OperationalPage.css';
import './Subutilization.css';

type Company={id:string;name:string};
type Shift={shiftId:string;postName:string;startsAt:string;endsAt:string;hours:number};
type Employee={employeeId:string;fullName:string;roleCode:string;companyName:string;posts:string[];rotation:string|null;
  capacityHours:number|null;scheduledHours:number;verifiedHours:number|null;unassignedHours:number|null;
  utilizationPct:number|null;classification:string;reasons:string[];shifts:Shift[]};
type Report={from:string;to:string;page:number;size:number;total:number;
  summary:{evaluated:number;underutilized:number;inReview:number;unassignedHours:number;validatedCapacityHours:number};items:Employee[]};
type Filters={companyId:string;from:string;to:string;q:string;classification:string;role:string;rotation:string;
  province:string;city:string;client:string;point:string;minUtilization:string;maxUtilization:string};

const today=()=>new Date().toLocaleDateString('sv-SE',{timeZone:'America/Guayaquil'});
const minusDays=(iso:string,days:number)=>{const date=new Date(`${iso}T12:00:00Z`);date.setUTCDate(date.getUTCDate()-days);return date.toISOString().slice(0,10)};
const initialTo=minusDays(today(),1);
const initialFilters:Filters={companyId:'',from:minusDays(initialTo,55),to:initialTo,q:'',classification:'',role:'',rotation:'',
  province:'',city:'',client:'',point:'',minUtilization:'',maxUtilization:''};
const hours=(value:number|null)=>value==null?'—':`${value.toLocaleString('es-EC',{maximumFractionDigits:2})} h`;
const dateTime=(value:string)=>new Intl.DateTimeFormat('es-EC',{dateStyle:'short',timeStyle:'short',timeZone:'America/Guayaquil'}).format(new Date(value));
const statusLabel:Record<string,string>={SUBUTILIZADO:'Subutilizado',NORMAL:'Dentro del rango',SOBREASIGNADO:'Sobreasignado',REVISAR_DATOS_O_REGLAS:'En revisión',SIN_PLAN_COMPLETO:'Plan incompleto'};

export default function Subutilization({initialCompanyId=''}:{initialCompanyId?:string}){
  const [companies,setCompanies]=useState<Company[]>([]);
  const [draft,setDraft]=useState<Filters>({...initialFilters,companyId:initialCompanyId});
  const [applied,setApplied]=useState<Filters|null>(null);
  const [page,setPage]=useState(0);
  const [size,setSize]=useState(PAGE_SIZE);
  const [report,setReport]=useState<Report|null>(null);
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState('');
  const [selected,setSelected]=useState<Employee|null>(null);
  const generation=useRef(0);

  useEffect(()=>{let alive=true;api.assignmentCompanies().then((rows:Company[])=>{
    if(!alive)return;setCompanies(rows);if(rows.length)setDraft(current=>({...current,companyId:current.companyId||rows[0].id}));
  }).catch(()=>{if(alive)setError('No se pudieron cargar las compañías disponibles.')});return()=>{alive=false}},[]);

  const load=useCallback(async(filters:Filters,targetPage:number,targetSize:number)=>{
    const token=++generation.current;
    setLoading(true);setError('');
    try{
      const params=new URLSearchParams({...filters,page:String(targetPage),size:String(targetSize)});
      const result=await api.utilization(params) as Report;
      if(token===generation.current)setReport(result);
    }catch(e){if(token===generation.current){setReport(null);setError(describeError(e,{fallback:'No se pudo consultar la subutilización.'}))}}
    finally{if(token===generation.current)setLoading(false)}
  },[]);

  const search=()=>{
    if(!draft.companyId){setError('Seleccione una compañía.');return}
    if(draft.from>draft.to){setError('La fecha desde debe ser anterior a la fecha hasta.');return}
    const days=Math.round((Date.parse(draft.to)-Date.parse(draft.from))/86400000)+1;
    if(days<1||days>56){setError('Seleccione un intervalo de hasta 56 días.');return}
    const next={...draft};setApplied(next);setPage(0);setSelected(null);void load(next,0,size);
  };
  const changePage=(next:number)=>{if(!applied)return;setPage(next);void load(applied,next,size)};
  const changeSize=(next:number)=>{if(!applied)return;setSize(next);setPage(0);void load(applied,0,next)};
  const clear=()=>{setDraft({...initialFilters,companyId:draft.companyId});setApplied(null);setReport(null);setPage(0);setError('')};

  return <main className="subutil-page nov-page cj-pilot">
    <header className="subutil-heading nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Subutilización</h1>
      <p>Consulta la capacidad y programación del personal por compañía.</p></div></header>
    <section className="subutil-search-card nov-main-card" aria-label="Consulta de subutilización">
      <div className="subutil-card-title"><Search size={20}/><h2>Búsqueda de personal</h2></div>
      <FilterAccordion id="subutil-filters">
      <div className="subutil-filter">
      <label className="subutil-wide">Colaborador<input value={draft.q} onChange={e=>setDraft({...draft,q:e.target.value})} onKeyDown={e=>{if(e.key==='Enter')search()}} placeholder="Buscar por nombre"/></label>
      <label>Compañía<select value={draft.companyId} onChange={e=>setDraft({...draft,companyId:e.target.value})}>
        <option value="">Seleccione compañía</option>{companies.map(c=><option key={c.id} value={c.id}>{c.name}</option>)}</select></label>
      <label>Desde<input type="date" value={draft.from} onChange={e=>setDraft({...draft,from:e.target.value})}/></label>
      <label>Hasta<input type="date" value={draft.to} onChange={e=>setDraft({...draft,to:e.target.value})}/></label>
      <label>Estado<select value={draft.classification} onChange={e=>setDraft({...draft,classification:e.target.value})}>
        <option value="">Todos</option><option value="SUBUTILIZADO">Subutilizado</option><option value="NORMAL">Dentro del rango</option>
        <option value="SOBREASIGNADO">Sobreasignado</option><option value="REVISAR_DATOS_O_REGLAS">En revisión</option><option value="SIN_PLAN_COMPLETO">Plan incompleto</option></select></label>
      <label>Rol<select value={draft.role} onChange={e=>setDraft({...draft,role:e.target.value})}><option value="">Todos los cargos</option>
        <option value="AGENTE_SEGURIDAD">Agente de Seguridad</option><option value="RESPONSABLE_PUNTO">Responsable de Punto</option>
        <option value="SUPERVISOR_SEGURIDAD">Supervisor de Seguridad</option><option value="ESCOLTA_LIDER">Escolta Líder</option></select></label>
      <label>Rotación<select value={draft.rotation} onChange={e=>setDraft({...draft,rotation:e.target.value})}><option value="">Todas</option><option value="6-2">6–2</option></select></label>
      <label>Provincia<input value={draft.province} onChange={e=>setDraft({...draft,province:e.target.value})} placeholder="Provincia"/></label>
      <label>Ciudad<input value={draft.city} onChange={e=>setDraft({...draft,city:e.target.value})} placeholder="Ciudad"/></label>
      <label>Cliente<input value={draft.client} onChange={e=>setDraft({...draft,client:e.target.value})} placeholder="Cliente"/></label>
      <label>Punto<input value={draft.point} onChange={e=>setDraft({...draft,point:e.target.value})} placeholder="Punto"/></label>
      <label>Utilización desde (%)<input type="number" min="0" max="1000" value={draft.minUtilization} onChange={e=>setDraft({...draft,minUtilization:e.target.value})}/></label>
      <label>Utilización hasta (%)<input type="number" min="0" max="1000" value={draft.maxUtilization} onChange={e=>setDraft({...draft,maxUtilization:e.target.value})}/></label>
      </div>
      <div className="subutil-actions nov-actions"><button type="button" className="subutil-primary primary" onClick={search} disabled={loading}><Search size={16}/>Buscar</button><button type="button" className="subutil-clear" onClick={clear}><FilterX size={16}/>Limpiar filtros</button></div>
      </FilterAccordion>
    {error&&<p className="subutil-error" role="alert">{error}</p>}
    {!report&&!loading&&!error&&<div className="subutil-empty">Selecciona los filtros y pulsa «Buscar» para ver los colaboradores.</div>}
    {report&&<>
      <p className="subutil-period" role="status">Período consultado: {report.from} al {report.to}. El umbral del 85 % es provisional y requiere aprobación.</p>
      <section className="subutil-metrics" aria-label="Resumen">
        <div><span>Colaboradores evaluados</span><strong>{report.summary.evaluated}</strong></div>
        <div><span>Subutilizados</span><strong>{report.summary.underutilized}</strong></div>
        <div><span>Capacidad no asignada</span><strong>{hours(report.summary.unassignedHours)}</strong></div>
        <div><span>Capacidad calculada</span><strong>{hours(report.summary.validatedCapacityHours)}</strong></div>
        <div><span>Casos en revisión</span><strong>{report.summary.inReview}</strong></div>
      </section>
      <section className="subutil-results nov-results-card" aria-busy={loading}>
        <div className="nov-results-head"><h2>Colaboradores ({report.total})</h2><span>Ordenado por <strong>utilización</strong></span></div>
        <div className="subutil-scroll"><table><thead><tr><th>Colaborador</th><th>Compañía</th><th>Rol</th><th>Puestos</th><th>Rotación</th>
          <th>Capacidad</th><th>Programadas</th><th>Verificadas</th><th>Utilización</th><th>No asignadas</th><th>Estado</th><th>Acción</th></tr></thead>
          <tbody>{report.items.map(item=><tr key={item.employeeId}><td><strong>{item.fullName}</strong></td><td>{item.companyName}</td>
            <td>{{RESPONSABLE_PUNTO:'Responsable de Punto',SUPERVISOR_SEGURIDAD:'Supervisor de Seguridad',ESCOLTA_LIDER:'Escolta Líder',AGENTE_SEGURIDAD:'Agente de Seguridad'}[item.roleCode]??item.roleCode}</td><td>{item.posts.join(', ')||'—'}</td>
            <td>{item.rotation??'—'}</td><td>{hours(item.capacityHours)}</td><td>{hours(item.scheduledHours)}</td>
            <td>{hours(item.verifiedHours)}</td><td>{item.utilizationPct==null?'—':`${item.utilizationPct.toLocaleString('es-EC')} %`}</td>
            <td>{hours(item.unassignedHours)}</td><td><span className={`subutil-state ${item.classification.toLowerCase()}`}>{statusLabel[item.classification]??item.classification}</span></td>
            <td><button type="button" onClick={()=>setSelected(item)}>Ver detalle</button></td></tr>)}</tbody></table>
          {!report.items.length&&<p className="subutil-empty">No hay colaboradores para los filtros aplicados.</p>}</div>
        <TablePagination total={report.total} page={page} size={size} onChange={changePage} onSizeChange={changeSize} loading={loading}/>
      </section>
    </>}
    </section>
    {selected&&<SidePanel id="subutilization-detail" title={selected.fullName} description="Diagnóstico individual" mode="modal" size="lg" onClose={()=>setSelected(null)}>
      <div className="subutil-detail">
        <dl><div><dt>Capacidad asignable</dt><dd>{hours(selected.capacityHours)}</dd></div><div><dt>Programadas</dt><dd>{hours(selected.scheduledHours)}</dd></div>
          <div><dt>Sin asignar</dt><dd>{hours(selected.unassignedHours)}</dd></div><div><dt>Utilización</dt><dd>{selected.utilizationPct==null?'—':`${selected.utilizationPct} %`}</dd></div></dl>
        {selected.reasons.length>0&&<section><h3>Motivos de revisión</h3><ul>{selected.reasons.map(reason=><li key={reason}>{reason}</li>)}</ul></section>}
        {report&&<section><h3>Calendario del período</h3><div className="subutil-calendar">
          {Array.from({length:Math.round((Date.parse(report.to)-Date.parse(report.from))/86400000)+1},(_,index)=>{
            const day=new Date(`${report.from}T12:00:00Z`);day.setUTCDate(day.getUTCDate()+index);
            const key=day.toISOString().slice(0,10);
            const assigned=selected.shifts.filter(shift=>new Intl.DateTimeFormat('sv-SE',{timeZone:'America/Guayaquil'}).format(new Date(shift.startsAt))===key);
            return <div key={key} className={assigned.length?'assigned':''} title={assigned.map(s=>s.postName).join(', ')||'Sin asignación publicada'}>
              <small>{new Intl.DateTimeFormat('es-EC',{weekday:'short',timeZone:'UTC'}).format(day)}</small><strong>{day.getUTCDate()}</strong><span>{assigned.length?'Programado':'—'}</span>
            </div>})}</div><p className="subutil-note">«Sin asignación publicada» no confirma descanso ni disponibilidad para otro puesto.</p></section>}
        <section><h3>Asignaciones publicadas en el período</h3>{selected.shifts.length?<ol>{selected.shifts.map(shift=><li key={shift.shiftId}>
          <strong>{shift.postName}</strong><span>{dateTime(shift.startsAt)} → {dateTime(shift.endsAt)} · {hours(shift.hours)}</span></li>)}</ol>:<p>Sin asignaciones publicadas en el período.</p>}</section>
        <p className="subutil-note">La ejecución real queda sin verificar hasta conciliar relevos y sincronizaciones de SGI Operador. Las horas no asignadas no garantizan compatibilidad con una vacante.</p>
      </div></SidePanel>}
  </main>;
}
