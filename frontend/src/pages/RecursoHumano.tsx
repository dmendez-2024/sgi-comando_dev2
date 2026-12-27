import {formatSkillPh,skillSourceText} from '../lib/format';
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
import {utilCutNotices,utilNoteText,utilOtherNotes,utilStatusDetail} from '../lib/utilization';
import {exportCsvInBatches} from '../utils/exportCsv';
import {hrParams,hrVisibleSkills,hrCsvRow,HR_CSV_HEADER,hrCutGuard,HrCutChangedError,HR_AVAILABILITY,hrAvailabilityState,hrUnavailableLabel,hrCoverage,hrRangeError,hrCivilDate,hrUtilBadge,hrRotationLabel,hrGenderLabel,hrGenderOptions,hrClamp,HR_ID_MAX,HR_SKILL_MAX,HR_AGE_MAX,HR_SERVICE_MAX,HR_STATUS,type HrPlace,type HrPerson,type HrReport,type HrDetail,type HrFilters,type HrOption,type HrUtilization} from '../lib/humanResources';

const initialFilters=():HrFilters=>({weekStart:currentWeekStart(),query:'',companyId:'',clientId:'',pointId:'',postId:'',role:'',city:'',idFrom:'',idTo:'',skill:'',skillFrom:'',skillTo:'',availability:'',ageFrom:'',ageTo:'',serviceFrom:'',serviceTo:'',serviceUnit:'YEARS',gender:''});
/** Opciones de Cliente, Punto o Puesto a partir de los puestos con turnos; sin repetir y en orden alfabético. */
function placeOptions(places:HrPlace[],id:'clientId'|'pointId'|'postId',name:'client'|'point'|'post'){
  const out=new Map<string,string>();for(const place of places){const value=place[id];if(value)out.set(value,place[name]??value)}
  return [{value:'',label:'Todos'},...Array.from(out,([value,label])=>({value,label})).sort((a,b)=>a.label.localeCompare(b.label))];
}
const AVAILABILITY=[{value:'',label:'Todos'},{value:'AVAILABLE',label:'Disponibles'},{value:'UNAVAILABLE',label:'Sin disponibilidad semanal'},
  {value:'TO_VERIFY',label:'Por verificar'},  {value:'UNASSIGNED',label:'Sin asignación'},{value:'OVERLOADED',label:'Sobreasignación (más de 100 %)'}];
const all=(options:HrOption[]=[])=>[{value:'',label:'Todos'},...options];
const absent='No disponible';
const hours=(value:number)=>`${formatOneDecimal(value)} h`;
const score=(value:number|null)=>value==null?'—':formatOneDecimal(value);
/** Utilización de 56 días: el % con el color de su nivel cuando es oficial; si no, el estado (sin clasificar la falta de datos). */
function IuBadge({u}:{u:HrUtilization}){
  const badge=hrUtilBadge(u),pct=u.p56.utilization;
  const title=[`${badge.label}${badge.note?` · ${badge.note}`:''}`,...u.conflicts,...u.notes].join(' · ');
  if(badge.key&&pct!=null)return <span title={title}><StatusBadge label={formatPercent(pct)} tone={badge.tone as Tone} className={`cj-rh-iu cj-rh-iu--${badge.key}`}/></span>;
  // Texto corto en la tabla (p. ej. «No determinada»); el estado completo y su explicación quedan en la ayuda y en la ficha.
  return <span title={title}><StatusBadge label={badge.short} tone={badge.tone as Tone}/></span>;
}
const absenceLabel:Record<string,string>={VACATION:'Vacaciones',MEDICAL_LEAVE:'Permiso médico',PERMISSION:'Permiso'};

export default function RecursoHumano({initialEmployeeId=''}:{initialEmployeeId?:string}){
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
  // Enlace desde el dashboard (Factor hombre): abre la ficha de esa persona sin depender de los filtros de la lista.
  useEffect(()=>{
    if(!initialEmployeeId)return;
    let active=true;
    api.humanResourceDetail(initialEmployeeId,applied.weekStart).then(result=>{if(active)setSelected(result.person)})
      .catch(e=>{if(active)setError(errorMessage(e,{fallback:'No se pudo abrir la ficha del colaborador.'}))});
    return()=>{active=false};
  },[initialEmployeeId]);
  function set<K extends keyof HrFilters>(key:K,value:HrFilters[K]){setFilters(prev=>({...prev,[key]:value}))}
  /** Cliente → Punto → Puesto: al cambiar uno se limpian los que dependen de él. */
  function setPlace(key:'clientId'|'pointId'|'postId',value:string){setFilters(prev=>({...prev,[key]:value,...(key==='clientId'?{pointId:'',postId:''}:key==='pointId'?{postId:''}:{})}))}
  const places=report?.options.places??[],clientPlaces=places.filter(x=>!filters.clientId||x.clientId===filters.clientId),pointPlaces=clientPlaces.filter(x=>!filters.pointId||x.pointId===filters.pointId);
  function search(){if(!filters.weekStart){setError('Seleccione una fecha para la semana.');return}const rangeError=hrRangeError(filters);if(rangeError){setError(rangeError);return}setSelected(null);setPage(0);setApplied({...filters});setExportMessage('')}
  function clear(){const next=initialFilters();setFilters(next);setApplied(next);setPage(0);setSelected(null);setExportMessage('')}
  function open(person:HrPerson,element:HTMLButtonElement|null){trigger.current=element;setDetail(null);setDetailError('');setDetailLoading(true);setSelected(person)}
  function close(){setSelected(null);requestAnimationFrame(()=>trigger.current?.focus())}
  async function exportAll(){
    if(!report||loading||exporting)return;
    const snapshot={...applied},metadata=report;
    setExporting(true);setExportMessage('Preparando exportación…');
    const sameCut=hrCutGuard();sameCut(metadata);
    try{
      const result=await exportCsvInBatches<HrPerson>({filename:`recurso_humano_${metadata.weekStart}.csv`,
        header:HR_CSV_HEADER,
        // Todos los lotes del mismo corte: si el cálculo cambia a mitad de la descarga, se detiene.
        batchSize:500,fetchPage:async(offset,limit)=>{const page=await api.humanResources(hrParams(snapshot,Math.floor(offset/500),limit));sameCut(page);return page},
        idOf:p=>p.id,toRows:p=>[hrCsvRow(p,metadata)],onProgress:(done,total)=>{if(mounted.current)setExportMessage(`Exportando ${done} de ${total}…`)}});
      if(mounted.current)setExportMessage(result.truncated?`Se exportaron ${result.exported} de ${result.total}. Acote los filtros para exportar el resto.`:`Se exportaron ${result.exported} colaboradores.`);
    }catch(e){if(mounted.current)setExportMessage(e instanceof HrCutChangedError?e.message:errorMessage(e,{fallback:'No se pudo exportar el personal. Intente nuevamente.'}))}
    finally{if(mounted.current)setExporting(false)}
  }
  const summary=report?.summary;
  const kpi=(value:number|undefined)=>loading?'…':value==null?'—':formatNumber(value);
  const columns:DataTableColumn<HrPerson>[]=[
    {id:'person',header:'Persona / Rol',rowHeader:true,cell:p=><><strong>{p.name}</strong><small>{p.role}</small><small>{p.identificationNumber??'Sin cédula recibida'}</small></>},
    {id:'city',header:'Ciudad de asignación',cell:p=>p.cities.join(', ')||'—'},
    {id:'company',header:'Compañía',cell:p=>p.company},
    {id:'gender',header:'Género',cell:p=>p.genero?hrGenderLabel(p.genero):'—'},
    {id:'id',header:'ID',align:'end',cell:p=>score(p.idScore)},
    {id:'skills',header:'Habilidades',cell:p=>{const skills=hrVisibleSkills(p.skills);return <><span>{skills[0]?.label??(p.skills.some(s=>s.level!=null)?'Sin puntajes mayores a 0':'Sin puntajes de SMC')}</span>{skills.length>1&&<small>+{skills.length-1} más</small>}</>}},
    {id:'hours',header:'Horas asignadas',align:'end',cell:p=>hours(p.assignedHours)},
    {id:'shifts',header:'Turnos programados',align:'end',cell:p=>formatNumber(p.scheduledShifts)},
    {id:'utilization',header:'Utilización (%)',align:'end',cell:p=><IuBadge u={p.utilization}/>},
    {id:'availability',header:'Disponibilidad',cell:p=>{const state=hrAvailabilityState(p);
      return <span title={p.availabilityReason??undefined}><StatusBadge label={state==='UNAVAILABLE'?hrUnavailableLabel(p):HR_AVAILABILITY[state].label} tone={HR_AVAILABILITY[state].tone}/></span>}},
    {id:'action',header:'Acción',cell:p=><button type="button" className="cj-rh-view" aria-haspopup="dialog" aria-label={`Ver a ${p.name}`} onClick={e=>{e.stopPropagation();open(p,e.currentTarget)}}>Ver<ChevronRight size={14} aria-hidden="true"/></button>},
  ];
  return <div className="nov-page cj-pilot cj-rh">
    <div className="nov-topbar"><div><h1 id="cj-page-title" tabIndex={-1}>Recurso Humano</h1><p>Personal activo, desempeño y asignaciones publicadas dentro de su alcance.</p></div></div>
    <KpiGrid label="Indicadores de recurso humano">
      <KpiCard icon={Users} label="Personal activo" value={kpi(summary?.people)} detail="Resultados con los filtros aplicados" tone="info"/>
      <KpiCard icon={UserCheck} label="Disponibles" value={kpi(summary?.available)} detail={`Utilización ≤ 95 % en 56 días, sin permisos ni transferencias${summary?.toVerify?` · ${formatNumber(summary.toVerify)} por verificar`:''}`} tone="success"/>
      <KpiCard icon={Award} label="ID promedio" value={loading?'…':score(summary?.idAverage??null)} detail="Del personal filtrado con ID recibido" tone="accent"/>
      <KpiCard icon={Gauge} label="Utilización promedio" value={loading?'…':summary?.utilization56==null?(summary?.evaluable===0?'Sin datos':'—'):formatPercent(summary.utilization56)} detail={`Horas asignadas / horas disponibles (56 días)${hrCoverage(summary)?` · ${hrCoverage(summary)}`:''}`} tone="warning"/>
      <KpiCard icon={UserX} label="Sin asignación" value={kpi(summary?.unassigned)} detail="Sin turnos publicados en los 56 días" tone="neutral"/>
      <KpiCard icon={TriangleAlert} label="Sobreasignación" value={summary?.evaluable===0&&!loading?'Sin datos':kpi(summary?.overloaded)} detail={summary?.evaluable===0?'Sin datos calculables para comparar con el 100 %':'Utilización mayor a 100 %'} tone="danger"/>
    </KpiGrid>
    <section className="nov-main-card">
      <FilterAccordion id="cj-rh-search-filters">
        <form onSubmit={e=>{e.preventDefault();search()}}>
          <TextInput label="Buscar personal" hideLabel startIcon={Search} placeholder="Buscar por nombre, apellido o cédula…" value={filters.query} onChange={e=>set('query',e.currentTarget.value)}/>
          {/* Dos filas (referencia de diseño): perfil y rangos arriba; ubicación, cargo y disponibilidad abajo. En pantallas angostas bajan a más filas. */}
          <div className="cj-rh-filters cj-rh-filters--profile">
            <Field label="Género"><SearchableSelect ariaLabel="Género" showSearch={false} value={filters.gender} onChange={v=>set('gender',v)} options={all(hrGenderOptions(report?.options.genders))}/></Field>
            <Field label="Ciudad de asignación"><SearchableSelect ariaLabel="Ciudad de asignación" value={filters.city} onChange={v=>set('city',v)} options={all(report?.options.cities)}/></Field>
            <fieldset className="cj-rh-range" title="De 0 a 10. Excluye a quien no tiene ID recibido."><legend className="cj-field__label">Rango de ID</legend><div className="cj-rh-range__controls">
              <TextInput label="Desde · ID" hideLabel type="number" inputMode="decimal" min={0} max={HR_ID_MAX} step={0.1} placeholder="Desde" value={filters.idFrom} onChange={e=>set('idFrom',hrClamp(e.currentTarget.value,HR_ID_MAX))}/>
              <span className="cj-rh-range__sep" aria-hidden="true">–</span>
              <TextInput label="Hasta · ID" hideLabel type="number" inputMode="decimal" min={0} max={HR_ID_MAX} step={0.1} placeholder="Hasta" value={filters.idTo} onChange={e=>set('idTo',hrClamp(e.currentTarget.value,HR_ID_MAX))}/>
            </div><small className="cj-visually-hidden">De 0 a 10. Excluye a quien no tiene ID recibido.</small></fieldset>
            <Field label="Habilidades"><SearchableSelect ariaLabel="Habilidades" value={filters.skill} onChange={v=>setFilters(prev=>({...prev,skill:v,...(v?{}:{skillFrom:'',skillTo:''})}))} options={all(report?.options.skills)}/></Field>
            <fieldset className="cj-rh-range" disabled={!filters.skill} title={filters.skill?'De 0 a 5, de la habilidad elegida.':'Elija primero una habilidad.'}><legend className="cj-field__label">Nivel de habilidad</legend><div className="cj-rh-range__controls">
              <TextInput label="Desde · Nivel de habilidad" hideLabel type="number" inputMode="decimal" min={0} max={HR_SKILL_MAX} step={0.001} placeholder="Desde" value={filters.skillFrom} onChange={e=>set('skillFrom',hrClamp(e.currentTarget.value,HR_SKILL_MAX))}/>
              <span className="cj-rh-range__sep" aria-hidden="true">–</span>
              <TextInput label="Hasta · Nivel de habilidad" hideLabel type="number" inputMode="decimal" min={0} max={HR_SKILL_MAX} step={0.001} placeholder="Hasta" value={filters.skillTo} onChange={e=>set('skillTo',hrClamp(e.currentTarget.value,HR_SKILL_MAX))}/>
            </div><small className="cj-visually-hidden">{filters.skill?'De 0 a 5, de la habilidad elegida.':'Elija primero una habilidad.'}</small></fieldset>
            <fieldset className="cj-rh-range" title="De 0 a 99 años cumplidos. Excluye a quien no tiene fecha en RRHH."><legend className="cj-field__label">Rango de edad (años)</legend><div className="cj-rh-range__controls">
              <TextInput label="Desde · Rango de edad" hideLabel type="number" inputMode="numeric" min={0} max={HR_AGE_MAX} step={1} placeholder="Desde" value={filters.ageFrom} onChange={e=>set('ageFrom',hrClamp(e.currentTarget.value,HR_AGE_MAX))}/>
              <span className="cj-rh-range__sep" aria-hidden="true">–</span>
              <TextInput label="Hasta · Rango de edad" hideLabel type="number" inputMode="numeric" min={0} max={HR_AGE_MAX} step={1} placeholder="Hasta" value={filters.ageTo} onChange={e=>set('ageTo',hrClamp(e.currentTarget.value,HR_AGE_MAX))}/>
            </div><small className="cj-visually-hidden">De 0 a 99 años cumplidos. Excluye a quien no tiene fecha en RRHH.</small></fieldset>
            <fieldset className="cj-rh-range" title="De 0 a 60 años completos desde el ingreso. Excluye a quien no tiene fecha en RRHH."><legend className="cj-field__label">Rango de servicio (años)</legend><div className="cj-rh-range__controls">
              <TextInput label="Desde · Rango de servicio" hideLabel type="number" inputMode="numeric" min={0} max={HR_SERVICE_MAX} step={1} placeholder="Desde" value={filters.serviceFrom} onChange={e=>set('serviceFrom',hrClamp(e.currentTarget.value,HR_SERVICE_MAX))}/>
              <span className="cj-rh-range__sep" aria-hidden="true">–</span>
              <TextInput label="Hasta · Rango de servicio" hideLabel type="number" inputMode="numeric" min={0} max={HR_SERVICE_MAX} step={1} placeholder="Hasta" value={filters.serviceTo} onChange={e=>set('serviceTo',hrClamp(e.currentTarget.value,HR_SERVICE_MAX))}/>
            </div><small className="cj-visually-hidden">De 0 a 60 años completos desde el ingreso. Excluye a quien no tiene fecha en RRHH.</small></fieldset>
          </div>
          <div className="cj-rh-filters cj-rh-filters--location">
            <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={filters.companyId} onChange={v=>set('companyId',v)} options={all(report?.options.companies)}/></Field>
            <Field label="Cliente"><SearchableSelect ariaLabel="Cliente" value={filters.clientId} onChange={v=>setPlace('clientId',v)} options={placeOptions(places,'clientId','client')}/></Field>
            <Field label="Punto"><SearchableSelect ariaLabel="Punto" value={filters.pointId} onChange={v=>setPlace('pointId',v)} options={placeOptions(clientPlaces,'pointId','point')}/></Field>
            <Field label="Puesto"><SearchableSelect ariaLabel="Puesto" value={filters.postId} onChange={v=>setPlace('postId',v)} options={placeOptions(pointPlaces,'postId','post')}/></Field>
            <Field label="Cargo"><SearchableSelect ariaLabel="Cargo" value={filters.role} onChange={v=>set('role',v)} options={all(report?.options.roles)}/></Field>
            <Field label="Disponibilidad"><SearchableSelect ariaLabel="Disponibilidad" showSearch={false} value={filters.availability} onChange={v=>set('availability',v)} options={AVAILABILITY}/></Field>
          </div>
          <div className="nov-actions"><button type="submit" className="primary" disabled={exporting}><Search size={16}/>Buscar</button><button type="button" onClick={clear} disabled={exporting}><FilterX size={16}/>Limpiar filtros</button><button type="button" className="export" onClick={()=>void exportAll()} disabled={loading||exporting||!report?.total}><Upload size={16}/>{exporting?'Exportando…':'Exportar'}</button></div>
        </form>
      </FilterAccordion>
      {report?<div className="cj-rh-notice"><FeedbackNotice tone="info" message={`${utilCutNotices(report.cut).info} · Horas de la semana: ${hrCivilDate(report.weekStart)} al ${hrCivilDate(report.weekEnd)}`}/>
        {utilCutNotices(report.cut).warning&&<FeedbackNotice tone="error" message={utilCutNotices(report.cut).warning!}/>}</div>:null}
      {error&&<div role="alert"><FeedbackNotice tone="error" message={error}/><button type="button" onClick={()=>setReload(n=>n+1)}>Reintentar</button></div>}
      {exportMessage&&<div role="status"><FeedbackNotice tone="info" message={exportMessage}/></div>}
      <div className="nov-results-card" aria-busy={loading}>
        <div className="nov-results-head"><h3>Personal ({loading?'…':formatNumber(report?.total??0)})</h3><span>Ordenado por <strong>Nombre</strong></span></div>
        <div className="nov-table-wrap"><DataTable caption="Personal" className="cj-rh-table" columns={columns} rows={report?.items??[]} getRowId={p=>p.id} onRowClick={(p,element)=>open(p,element.querySelector<HTMLButtonElement>('.cj-rh-view'))} emptyMessage={loading?'Cargando personal…':error?'No se pudo consultar el personal.':'No hay personal que coincida con los filtros en su alcance.'}/></div>
        <TablePagination total={report?.total??0} page={page} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}} loading={loading||exporting}/>
      </div>
    </section>
    {selected&&<PersonDetail person={detail?.person??selected} detail={detail} loading={detailLoading} error={detailError} period={`${report?.weekStart??applied.weekStart} al ${report?.weekEnd??''}`} onClose={close} onRetry={()=>setDetailReload(n=>n+1)}/>}
  </div>;
}
function Field({label,children}:{label:string;children:ReactNode}){return <div className="nov-field"><span>{label}</span>{children}</div>}
function PersonDetail({person:p,detail,loading,error,period,onClose,onRetry}:{person:HrPerson;detail:HrDetail|null;loading:boolean;error:string;period:string;onClose:()=>void;onRetry:()=>void}){
  const u=p.utilization,pct=u.p56.utilization,badge=hrUtilBadge(u),bar=Math.max(0,Math.min(pct??0,100));
  const h=(value:number|null|undefined)=>value==null?'—':hours(value);
  const sub=u.published;
  const visibleSkills=hrVisibleSkills(p.skills);
  return <SidePanel id="cj-rh-person-detail" mode="modal" size="lg" title={p.name} description={`${p.role} · ${p.company}`} onClose={onClose}>
    <div className="cj-rh-detail" aria-busy={loading}>
      {loading&&<p role="status">Cargando ficha del colaborador…</p>}
      {error&&<div role="alert"><FeedbackNotice tone="error" message={error}/><button type="button" onClick={onRetry}>Reintentar ficha</button></div>}
      <Section title="Utilización del período"><p className="cj-rh-period">Del {hrCivilDate(u.p56.from)} al {hrCivilDate(u.p56.to)} (56 días) · {formatNumber(u.p56.publishedDays)} de {formatNumber(u.p56.days)} días con plan publicado</p>
        {badge.key&&pct!=null?<>
          <div className="cj-rh-progress" data-tone={badge.tone} data-level={badge.key} role="progressbar" aria-label="Utilización" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(bar)} aria-valuetext={formatPercent(pct)}><span className="cj-rh-progress__bar" style={{width:`${bar}%`}}/></div>
          <strong className="cj-rh-progress__value">Utilización {formatPercent(pct)} · {badge.label}</strong>
          <p className="cj-rh-period">{badge.note}</p>
        </>:<FeedbackNotice tone={u.status==='REVISAR_CONFLICTO'?'error':'info'} message={utilStatusDetail({status:u.status,unassigned:u.unassigned,from:u.p56.from,to:u.p56.to,days:u.p56.days,publishedDays:u.p56.publishedDays,company:p.company,notes:u.notes,published:sub})??badge.note}/>}
        {u.conflicts.length>0&&<FeedbackNotice tone="error" message={u.conflicts.map(utilNoteText).join(' ')}/>}
        {utilOtherNotes(u.notes).length>0&&<FeedbackNotice tone="info" message={utilOtherNotes(u.notes).map(utilNoteText).join(' ')}/>}
        <dl className="cj-description-list">
          <Item label="Estado" value={HR_STATUS[u.status]?.label??u.status}/><Item label="Rotación" value={hrRotationLabel(u)}/>
          <Item label="Fecha ancla del ciclo" value={u.anchor?hrCivilDate(u.anchor):'—'}/><Item label="Horas objetivo por día activo" value={h(u.targetHours)}/>
          <Item label="Capacidad 7 días" value={h(u.p7.capacity)}/><Item label="Capacidad 56 días" value={h(u.p56.capacity)}/>
          <Item label="Horas asignadas 7 días" value={h(u.p7.scheduled)}/><Item label="Horas asignadas 56 días" value={h(u.p56.scheduled)}/>
          <Item label="Horas sin programar 7 días" value={h(u.p7.unscheduled)}/><Item label="Horas sin programar 56 días" value={h(u.p56.unscheduled)}/>
          <Item label="Subutilización 56 días" value={u.p56.underutilization==null?'—':formatPercent(u.p56.underutilization)}/><Item label="Jornadas completas sin programar" value={formatNumber(u.emptyDays.length)}/>
          <Item label="Horas asignadas en la semana" value={hours(p.assignedHours)}/><Item label="Turnos programados en la semana" value={formatNumber(p.scheduledShifts)}/>
          <Item label="Disponibilidad" value={`${HR_AVAILABILITY[hrAvailabilityState(p)].label}${p.availabilityReason?` · ${p.availabilityReason}`:''}`}/>
        </dl>
      </Section>
      <Section title="Horas por puesto (56 días)">{u.posts.length?<ul className="cj-rh-skills">{u.posts.map(x=><li key={x.post} className="cj-rh-skills__item"><span>{x.name}</span><strong>{h(x.hours)}</strong></li>)}</ul>:<p>Sin turnos publicados en los 56 días.</p>}</Section>
      {u.emptyDays.length>0&&<Section title="Jornadas completas sin programar"><p>{u.emptyDays.map(hrCivilDate).join(', ')}</p></Section>}
      <Section title="Datos del colaborador"><dl className="cj-description-list">
        <Item label="Estado" value="Activo"/><Item label="Cédula" value={p.identificationNumber??absent}/><Item label="Correo corporativo" value={p.corporateEmail??absent}/><Item label="Celular" value={p.mobilePhone??absent}/><Item label="ID (Índice de Desempeño)" value={score(p.idScore)}/><Item label="Ciudades de asignación" value={p.cities.join(', ')||'Sin asignaciones en la semana'}/><Item label="Género" value={hrGenderLabel(p.genero)}/><Item label="Fecha de nacimiento" value={hrCivilDate(p.birthDate)}/><Item label="Edad" value={p.ageYears==null?absent:`${formatNumber(p.ageYears)} años`}/><Item label="Fecha de ingreso" value={hrCivilDate(p.employmentStartDate)}/><Item label="Rango de servicio" value={p.serviceDays==null?absent:`${formatNumber(p.serviceYears??0)} años completos (${formatNumber(p.serviceDays)} días totales)`}/><Item label="Transferencia pendiente" value={p.transferPending?'Sí':'No'}/>
      </dl></Section>
      <Section title="Permisos e indisponibilidades">{p.unavailability.length?<ul className="cj-rh-list">{p.unavailability.map((u,index)=><li key={index}>{u.reason||absenceLabel[u.type]||u.type} · {formatGuayaquilDateTime(new Date(u.startsAt))} a {formatGuayaquilDateTime(new Date(u.endsAt))}</li>)}</ul>:<p>Sin permisos activos en la semana.</p>}</Section>
      <Section title="Habilidades (0–5)"><p>{skillSourceText(p.skillsSource)}</p>{visibleSkills.length?<ul className="cj-rh-skills">{visibleSkills.map(s=><li key={s.code} className="cj-rh-skills__item"><span>{s.label}</span><strong>{formatSkillPh(s.level)}</strong></li>)}</ul>:<p>{p.skills.some(s=>s.level!=null)?'Sin habilidades con puntaje mayor a 0.':'No se han recibido puntajes de SMC para este colaborador.'}</p>}</Section>
      <Section title="Cursos realizados"><p>No disponibles en la fuente actual de RRHH.</p></Section>
      <Section title="Puntos y puestos donde ha trabajado">{detail?.history.length?<ul className="cj-rh-list">{detail.history.map((h,index)=><li key={index}>{h.post} · {formatGuayaquilDateTime(new Date(h.startsAt))} a {formatGuayaquilDateTime(new Date(h.endsAt))}</li>)}</ul>:!loading&&!error&&<p>Sin asignaciones publicadas anteriores en su alcance.</p>}</Section>
    </div>
  </SidePanel>;
}
function Section({title,children}:{title:string;children:ReactNode}){return <section className="cj-rh-section"><h3>{title}</h3>{children}</section>}
function Item({label,value}:{label:string;value:ReactNode}){return <div className="cj-description-list__item"><dt className="cj-description-list__label">{label}</dt><dd className="cj-description-list__value">{value}</dd></div>}
