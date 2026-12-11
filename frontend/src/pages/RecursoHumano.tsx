import {useEffect,useRef,useState,type ReactNode} from 'react';
import {Award,ChevronRight,FilterX,Gauge,Search,TriangleAlert,Upload,UserCheck,UserX,Users} from 'lucide-react';
import {api} from '../api';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/DescriptionList.css';
import './RecursoHumano.css';
import {KpiCard,KpiGrid} from '../ui/KpiCard';
import {TextInput} from '../ui/Field';
import {DateInput} from '../ui/DateInput';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import {StatusBadge} from '../ui/StatusBadge';
import FeedbackNotice from '../ui/FeedbackNotice';
import DataTable,{type DataTableColumn} from '../ui/DataTable';
import TablePagination,{PAGE_SIZE} from '../components/TablePagination';
import SidePanel from '../ui/SidePanel';
import type {Tone} from '../ui/statusCatalog';
import {formatNumber,formatOneDecimal,formatPercent,formatGuayaquilDateTime} from '../lib/format';
import {currentWeekStart} from '../lib/dashboardSelection';
import {errorMessage} from '../lib/errors';
import {exportCsvInBatches} from '../utils/exportCsv';
import {hrParams,hrCsvRow,hrRangeError,hrCivilDate,type HrPerson,type HrReport,type HrDetail,type HrFilters,type HrOption} from '../lib/humanResources';

const initialFilters=():HrFilters=>({weekStart:currentWeekStart(),query:'',companyId:'',role:'',city:'',id:'',skill:'',availability:'',ageFrom:'',ageTo:'',serviceFrom:'',serviceTo:'',serviceUnit:'YEARS'});
const ID_OPTIONS=[{value:'',label:'Todos'},{value:'9.5',label:'9,5 o más'},{value:'8.5',label:'8,5 o más'},
  {value:'7.5',label:'7,5 o más'},{value:'6.5',label:'6,5 o más'},{value:'0',label:'Menos de 6,5'}];
const AVAILABILITY=[{value:'',label:'Todos'},{value:'AVAILABLE',label:'Disponibles'},{value:'UNAVAILABLE',label:'Sin disponibilidad semanal'},
  {value:'UNASSIGNED',label:'Sin asignación'},{value:'OVERLOADED',label:'Sobre la referencia semanal'}];
const all=(options:HrOption[]=[])=>[{value:'',label:'Todos'},...options];
const absent='No disponible';
const hours=(value:number)=>`${formatOneDecimal(value)} h`;
const score=(value:number|null)=>value==null?'—':formatOneDecimal(value);
function tone(value:number):Tone{return value>1?'danger':value>=0.75?'success':value>=0.5?'warning':'neutral'}
const absenceLabel:Record<string,string>={VACATION:'Vacaciones',MEDICAL_LEAVE:'Permiso médico',PERMISSION:'Permiso'};

export default function RecursoHumano(){
  const [filters,setFilters]=useState<HrFilters>(initialFilters);
  const [applied,setApplied]=useState<HrFilters>(initialFilters);
  const [page,setPage]=useState(0),[pageSize,setPageSize]=useState(PAGE_SIZE);
  const [report,setReport]=useState<HrReport|null>(null);
  const [loading,setLoading]=useState(true),[error,setError]=useState('');
  const [reload,setReload]=useState(0);
  const [selected,setSelected]=useState<HrPerson|null>(null),[detail,setDetail]=useState<HrDetail|null>(null);
  const [detailError,setDetailError]=useState(''),[detailLoading,setDetailLoading]=useState(false),[detailReload,setDetailReload]=useState(0);
  const [exporting,setExporting]=useState(false),[exportMessage,setExportMessage]=useState('');
  const trigger=useRef<HTMLButtonElement|null>(null),mounted=useRef(true);
  useEffect(()=>{mounted.current=true;return()=>{mounted.current=false}},[]);
  useEffect(()=>{
    let active=true;setLoading(true);setError('');setReport(null);
    api.humanResources(hrParams(applied,page,pageSize)).then(result=>{if(active)setReport(result)})
      .catch(e=>{if(active)setError(errorMessage(e,{fallback:'No se pudo cargar el personal.'}))})
      .finally(()=>{if(active)setLoading(false)});
    return()=>{active=false};
  },[applied,page,pageSize,reload]);
  useEffect(()=>{
    if(!selected)return;
    let active=true;setDetail(null);setDetailError('');setDetailLoading(true);
    api.humanResourceDetail(selected.id,report?.weekStart??applied.weekStart).then(result=>{if(active)setDetail(result)})
      .catch(e=>{if(active)setDetailError(errorMessage(e,{fallback:'No se pudo cargar la ficha del colaborador.'}))})
      .finally(()=>{if(active)setDetailLoading(false)});
    return()=>{active=false};
  },[selected,applied.weekStart,report?.weekStart,detailReload]);
  function set<K extends keyof HrFilters>(key:K,value:HrFilters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function search(){if(!filters.weekStart){setError('Seleccione una fecha para la semana.');return}const rangeError=hrRangeError(filters);if(rangeError){setError(rangeError);return}setSelected(null);setPage(0);setApplied({...filters});setExportMessage('')}
  function clear(){const next=initialFilters();setFilters(next);setApplied(next);setPage(0);setSelected(null);setExportMessage('')}
  function open(person:HrPerson,element:HTMLButtonElement|null){trigger.current=element;setDetail(null);setDetailError('');setDetailLoading(true);setSelected(person)}
  function close(){setSelected(null);requestAnimationFrame(()=>trigger.current?.focus())}
  async function exportAll(){
    if(!report||loading||exporting)return;
    const snapshot={...applied},metadata=report;
    setExporting(true);setExportMessage('Preparando exportación…');
    try{
      const result=await exportCsvInBatches<HrPerson>({filename:`recurso_humano_${metadata.weekStart}.csv`,
        header:['Desde','Hasta','Colaborador','Cédula','Cargo','Compañía','Ciudades de asignación','ID','Horas asignadas','Turnos programados','Utilización (%)','Disponible','Habilidades','Permisos','Transferencia pendiente','Fecha de nacimiento','Fecha de ingreso','Edad (años)','Servicio (días completos)','Servicio (meses completos)','Servicio (años completos)'],
        batchSize:500,fetchPage:(offset,limit)=>api.humanResources(hrParams(snapshot,Math.floor(offset/500),limit)),
        idOf:p=>p.id,toRows:p=>[hrCsvRow(p,metadata)],onProgress:(done,total)=>{if(mounted.current)setExportMessage(`Exportando ${done} de ${total}…`)}});
      if(mounted.current)setExportMessage(result.truncated?`Se exportaron ${result.exported} de ${result.total}. Acote los filtros para exportar el resto.`:`Se exportaron ${result.exported} colaboradores.`);
    }catch(e){if(mounted.current)setExportMessage(errorMessage(e,{fallback:'No se pudo exportar el personal. Intente nuevamente.'}))}
    finally{if(mounted.current)setExporting(false)}
  }
  const reference=report?.referenceHours??44,summary=report?.summary;
  const kpi=(value:number|undefined)=>loading?'…':value==null?'—':formatNumber(value);
  const columns:DataTableColumn<HrPerson>[]=[
    {id:'person',header:'Persona / Rol',rowHeader:true,cell:p=><><strong>{p.name}</strong><small>{p.role}</small><small>{p.identificationNumber??'Sin cédula recibida'}</small></>},
    {id:'city',header:'Ciudad de asignación',cell:p=>p.cities.join(', ')||'—'},
    {id:'company',header:'Compañía',cell:p=>p.company},
    {id:'id',header:'ID',align:'end',cell:p=>score(p.idScore)},
    {id:'skills',header:'Habilidades',cell:p=>{const skills=p.skills.filter(s=>s.level!=null&&s.level>0);return <><span>{skills[0]?.label??'Sin habilidades recibidas'}</span>{skills.length>1&&<small>+{skills.length-1} más</small>}</>}},
    {id:'hours',header:'Horas asignadas',align:'end',cell:p=>hours(p.assignedHours)},
    {id:'shifts',header:'Turnos programados',align:'end',cell:p=>formatNumber(p.scheduledShifts)},
    {id:'utilization',header:'Utilización (%)',align:'end',cell:p=><StatusBadge label={formatPercent(p.assignedHours/reference*100)} tone={tone(p.assignedHours/reference)}/>},
    {id:'availability',header:'Disponibilidad',cell:p=><StatusBadge label={p.available?'Disponible':p.unavailability.length?'Con permisos':p.transferPending?'Transferencia pendiente':'Sin horas libres'} tone={p.available?'success':'warning'}/>},
    {id:'action',header:'Acción',cell:p=><button type="button" className="cj-rh-view" aria-haspopup="dialog" aria-label={`Ver a ${p.name}`} onClick={e=>{e.stopPropagation();open(p,e.currentTarget)}}>Ver<ChevronRight size={14} aria-hidden="true"/></button>},
  ];
  return <div className="nov-page cj-pilot cj-rh">
    <div className="nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Recurso Humano</h1><p>Personal activo, desempeño y asignaciones publicadas dentro de su alcance.</p></div></div>
    <KpiGrid label="Indicadores de recurso humano">
      <KpiCard icon={Users} label="Personal activo" value={kpi(summary?.people)} detail="Resultados con los filtros aplicados" tone="info"/>
      <KpiCard icon={UserCheck} label="Disponibles" value={kpi(summary?.available)} detail="Con horas libres, sin permisos ni transferencias" tone="success"/>
      <KpiCard icon={Award} label="ID promedio" value={loading?'…':score(summary?.idAverage??null)} detail="Del personal filtrado con ID recibido" tone="accent"/>
      <KpiCard icon={Gauge} label="Utilización promedio" value={loading?'…':summary?.utilization==null?'—':formatPercent(summary.utilization*100)} detail={`Referencia: ${reference} h semanales`} tone="warning"/>
      <KpiCard icon={UserX} label="Sin asignación" value={kpi(summary?.unassigned)} detail="0 h publicadas en la semana" tone="neutral"/>
      <KpiCard icon={TriangleAlert} label={`Sobre ${reference} h`} value={kpi(summary?.overloaded)} detail="Utilización mayor a 100 %" tone="danger"/>
    </KpiGrid>
    <section className="nov-main-card">
      <FilterAccordion id="cj-rh-search-filters">
        <form onSubmit={e=>{e.preventDefault();search()}}>
          <TextInput label="Buscar personal" hideLabel startIcon={Search} placeholder="Buscar por nombre, apellido o cédula…" value={filters.query} onChange={e=>set('query',e.currentTarget.value)}/>
          <div className="cj-pilot__filters">
            <DateInput label="Semana" mode="date" value={filters.weekStart} onValueChange={v=>set('weekStart',v??'')}/>
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.companyId} onChange={v=>set('companyId',v)} options={all(report?.options.companies)}/></Field>
            <Field label="Cargo"><SearchableSelect ariaLabel="Cargo" value={filters.role} onChange={v=>set('role',v)} options={all(report?.options.roles)}/></Field>
            <Field label="Ciudad de asignación"><SearchableSelect ariaLabel="Ciudad de asignación" value={filters.city} onChange={v=>set('city',v)} options={all(report?.options.cities)}/></Field>
            <Field label="ID"><SearchableSelect ariaLabel="ID" showSearch={false} value={filters.id} onChange={v=>set('id',v)} options={ID_OPTIONS}/></Field>
            <Field label="Habilidades"><SearchableSelect ariaLabel="Habilidades" value={filters.skill} onChange={v=>set('skill',v)} options={all(report?.options.skills)}/></Field>
            <Field label="Disponibilidad"><SearchableSelect ariaLabel="Disponibilidad" showSearch={false} value={filters.availability} onChange={v=>set('availability',v)} options={AVAILABILITY}/></Field>
            <Field label="Género"><SearchableSelect ariaLabel="Género" disabled showSearch={false} value="" onChange={()=>{}} options={[{value:'',label:absent}]} title="Dato no recibido desde RRHH"/></Field>
            <div className="cj-rh-ranges">
              <fieldset className="cj-rh-range"><legend>Rango de edad</legend><div className="cj-rh-range__controls">
                <TextInput label="Desde" aria-label="Desde · Rango de edad" type="number" inputMode="numeric" min={0} max={2147483647} step={1} placeholder="Sin mínimo" value={filters.ageFrom} onChange={e=>set('ageFrom',e.currentTarget.value)}/>
                <TextInput label="Hasta" aria-label="Hasta · Rango de edad" type="number" inputMode="numeric" min={0} max={2147483647} step={1} placeholder="Sin máximo" value={filters.ageTo} onChange={e=>set('ageTo',e.currentTarget.value)}/>
              </div><small>Años completos. Puede escribir el número o usar las flechas.</small></fieldset>
              <fieldset className="cj-rh-range"><legend>Rango de servicio</legend><div className="cj-rh-range__controls">
                <TextInput label="Desde" aria-label="Desde · Rango de servicio" type="number" inputMode="numeric" min={0} max={2147483647} step={1} placeholder="Sin mínimo" value={filters.serviceFrom} onChange={e=>set('serviceFrom',e.currentTarget.value)}/>
                <TextInput label="Hasta" aria-label="Hasta · Rango de servicio" type="number" inputMode="numeric" min={0} max={2147483647} step={1} placeholder="Sin máximo" value={filters.serviceTo} onChange={e=>set('serviceTo',e.currentTarget.value)}/>
                <div className="cj-rh-range__unit"><Field label="Unidad"><SearchableSelect ariaLabel="Unidad · Rango de servicio" showSearch={false} value={filters.serviceUnit} onChange={v=>set('serviceUnit',v)} options={[{value:'DAYS',label:'Días'},{value:'MONTHS',label:'Meses'},{value:'YEARS',label:'Años'}]}/></Field></div>
              </div><small>Unidades completas desde la fecha de ingreso.</small></fieldset>
            </div>
          </div>
          <div className="cj-rh-notice"><FeedbackNotice tone="info" message="Edad y servicio se calculan al día actual de Ecuador. Los rangos incluyen Desde y Hasta; puede dejar un límite vacío. Al aplicar un rango se excluyen las personas sin la fecha correspondiente recibida de RRHH. La ciudad corresponde al punto de asignación."/></div>
          <div className="nov-actions"><button type="submit" className="primary" disabled={exporting}><Search size={16}/>Buscar</button><button type="button" onClick={clear} disabled={exporting}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={()=>void exportAll()} disabled={loading||exporting||!report?.total}><Upload size={16}/>{exporting?'Exportando…':'Exportar'}</button></div>
        </form>
      </FilterAccordion>
      <div className="cj-rh-notice"><FeedbackNotice tone="info" message={report?`Semana ${report.weekStart} al ${report.weekEnd}. Utilización sobre ${reference} h de referencia; no representa una jornada contractual. Solo asignaciones publicadas o cerradas en su alcance. La disponibilidad semanal no garantiza compatibilidad con un turno concreto.`:'Consulte el personal sincronizado desde RRHH y su planificación semanal.'}/></div>
      {error&&<div role="alert"><FeedbackNotice tone="error" message={error}/><button type="button" onClick={()=>setReload(n=>n+1)}>Reintentar</button></div>}
      {exportMessage&&<div role="status"><FeedbackNotice tone="info" message={exportMessage}/></div>}
      <div className="nov-results-card" aria-busy={loading}>
        <div className="nov-results-head"><h3>Personal ({loading?'…':formatNumber(report?.total??0)})</h3><span>Ordenado por <strong>Nombre</strong></span></div>
        <div className="nov-table-wrap"><DataTable caption="Personal" className="cj-rh-table" columns={columns} rows={report?.items??[]} getRowId={p=>p.id} onRowClick={(p,element)=>open(p,element.querySelector<HTMLButtonElement>('.cj-rh-view'))} emptyMessage={loading?'Cargando personal…':error?'No se pudo consultar el personal.':'No hay personal que coincida con los filtros en su alcance.'}/></div>
        <TablePagination total={report?.total??0} page={page} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}} loading={loading||exporting}/>
      </div>
    </section>
    {selected&&<PersonDetail person={detail?.person??selected} detail={detail} loading={detailLoading} error={detailError} reference={reference} period={`${report?.weekStart??applied.weekStart} al ${report?.weekEnd??''}`} onClose={close} onRetry={()=>setDetailReload(n=>n+1)}/>}
  </div>;
}
function Field({label,children}:{label:string;children:ReactNode}){return <div className="nov-field"><span>{label}</span>{children}</div>}
function PersonDetail({person:p,detail,loading,error,reference,period,onClose,onRetry}:{person:HrPerson;detail:HrDetail|null;loading:boolean;error:string;reference:number;period:string;onClose:()=>void;onRetry:()=>void}){
  const value=p.assignedHours/reference;
  return <SidePanel id="cj-rh-person-detail" mode="modal" size="lg" title={p.name} description={`${p.role} · ${p.company}`} onClose={onClose}>
    <div className="cj-rh-detail" aria-busy={loading}>
      {loading&&<p role="status">Cargando ficha del colaborador…</p>}
      {error&&<div role="alert"><FeedbackNotice tone="error" message={error}/><button type="button" onClick={onRetry}>Reintentar ficha</button></div>}
      <Section title="Utilización del período"><p className="cj-rh-period">Semana {period}</p>
        <div className="cj-rh-progress" data-tone={tone(value)} role="progressbar" aria-label="Utilización del período" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(Math.min(value,1)*100)} aria-valuetext={formatPercent(value*100)}><span className="cj-rh-progress__bar" style={{width:`${Math.min(value,1)*100}%`}}/></div>
        <strong className="cj-rh-progress__value">{formatPercent(value*100)}</strong>
        <dl className="cj-description-list"><Item label="Referencia semanal" value={hours(reference)}/><Item label="Horas asignadas" value={hours(p.assignedHours)}/><Item label="Turnos programados" value={formatNumber(p.scheduledShifts)}/><Item label="Horas hasta la referencia" value={hours(Math.max(reference-p.assignedHours,0))}/><Item label="Disponibilidad semanal" value={p.available?'Disponible':'Sin disponibilidad semanal'}/></dl>
      </Section>
      <Section title="Datos del colaborador"><dl className="cj-description-list">
        <Item label="Estado" value="Activo"/><Item label="Cédula" value={p.identificationNumber??absent}/><Item label="Correo corporativo" value={p.corporateEmail??absent}/><Item label="Celular" value={p.mobilePhone??absent}/><Item label="ID (Índice de Desempeño)" value={score(p.idScore)}/><Item label="Ciudades de asignación" value={p.cities.join(', ')||'Sin asignaciones en la semana'}/><Item label="Género" value={absent}/><Item label="Fecha de nacimiento" value={hrCivilDate(p.birthDate)}/><Item label="Edad" value={p.ageYears==null?absent:`${formatNumber(p.ageYears)} años`}/><Item label="Fecha de ingreso" value={hrCivilDate(p.employmentStartDate)}/><Item label="Rango de servicio" value={p.serviceDays==null?absent:`${formatNumber(p.serviceYears??0)} años completos (${formatNumber(p.serviceDays)} días totales)`}/><Item label="Transferencia pendiente" value={p.transferPending?'Sí':'No'}/>
      </dl></Section>
      <Section title="Permisos e indisponibilidades">{p.unavailability.length?<ul className="cj-rh-list">{p.unavailability.map((u,index)=><li key={index}>{u.reason||absenceLabel[u.type]||u.type} · {formatGuayaquilDateTime(new Date(u.startsAt))} a {formatGuayaquilDateTime(new Date(u.endsAt))}</li>)}</ul>:<p>Sin permisos activos en la semana.</p>}</Section>
      <Section title="Habilidades (0–5)">{p.skills.length?<ul className="cj-rh-skills">{p.skills.map(s=><li key={s.code} className="cj-rh-skills__item"><span>{s.label}</span><strong>{score(s.level)}</strong></li>)}</ul>:<p>No se han recibido habilidades de este colaborador.</p>}</Section>
      <Section title="Cursos realizados"><p>No disponibles en la fuente actual de RRHH.</p></Section>
      <Section title="Puntos y puestos donde ha trabajado">{detail?.history.length?<ul className="cj-rh-list">{detail.history.map((h,index)=><li key={index}>{h.post} · {formatGuayaquilDateTime(new Date(h.startsAt))} a {formatGuayaquilDateTime(new Date(h.endsAt))}</li>)}</ul>:!loading&&!error&&<p>Sin asignaciones publicadas anteriores en su alcance.</p>}</Section>
    </div>
  </SidePanel>;
}
function Section({title,children}:{title:string;children:ReactNode}){return <section className="cj-rh-section"><h3>{title}</h3>{children}</section>}
function Item({label,value}:{label:string;value:ReactNode}){return <div className="cj-description-list__item"><dt className="cj-description-list__label">{label}</dt><dd className="cj-description-list__value">{value}</dd></div>}
