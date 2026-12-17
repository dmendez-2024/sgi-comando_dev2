import {useCallback,useEffect,useRef,useState,type ReactNode} from 'react';
import {CircleCheck,ChevronRight,Clock,FilterX,Gauge,Search,TriangleAlert,UserMinus,Users} from 'lucide-react';
import {api,getUser} from '../api';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/DescriptionList.css';
import TablePagination,{PAGE_SIZE} from '../components/TablePagination';
import FilterAccordion from '../components/FilterAccordion';
import SidePanel from '../ui/SidePanel';
import {KpiCard,KpiGrid} from '../ui/KpiCard';
import {NumberInput,TextInput} from '../ui/Field';
import SearchableSelect from '../ui/SearchableSelect';
import {StatusBadge} from '../ui/StatusBadge';
import FeedbackNotice from '../ui/FeedbackNotice';
import DataTable,{type DataTableColumn} from '../ui/DataTable';
import type {Tone} from '../ui/statusCatalog';
import {errorMessage as describeError} from '../lib/errors';
import {formatNumber} from '../lib/format';
import {UTIL_FILTER_OPTIONS,UTIL_STATUS,utilBadge,utilCutNotices,utilNoteText,utilOtherNotes,utilStatusDetail,type UtilCut} from '../lib/utilization';
import './Subutilization.css';

type Company={id:string;name:string};
type Shift={shiftId:string;postName:string;startsAt:string;endsAt:string;hours:number};
type Employee={employeeId:string;fullName:string;roleCode:string;companyName:string;posts:string[];rotation:string|null;
  capacityHours:number|null;scheduledHours:number;verifiedHours:number|null;unassignedHours:number|null;
  utilizationPct:number|null;status:string;level:string|null;classification:string;publishedDays:number;emptyDays:string[];reasons:string[];shifts:Shift[]};
type Report={from:string;to:string;page:number;size:number;total:number;
  summary:{evaluated:number;underutilized:number;inReview:number;unassignedHours:number;validatedCapacityHours:number};items:Employee[];cut:UtilCut|null};
type Filters={companyId:string;q:string;classification:string;role:string;rotation:string;
  province:string;city:string;client:string;point:string;minUtilization:string;maxUtilization:string};

/** El período lo fija el backend: de hoy (00:00 en Ecuador) a 56 días, igual que Recurso Humano. */
const initialFilters:Filters={companyId:'',q:'',classification:'',role:'',rotation:'',
  province:'',city:'',client:'',point:'',minUtilization:'',maxUtilization:''};
const hours=(value:number|null)=>value==null?'—':`${value.toLocaleString('es-EC',{maximumFractionDigits:2})} h`;
const dateTime=(value:string)=>new Intl.DateTimeFormat('es-EC',{dateStyle:'short',timeStyle:'short',timeZone:'America/Guayaquil'}).format(new Date(value));
const ROLE_LABEL:Record<string,string>={RESPONSABLE_PUNTO:'Responsable de Punto',SUPERVISOR_SEGURIDAD:'Supervisor de Seguridad',ESCOLTA_LIDER:'Escolta Líder',AGENTE_SEGURIDAD:'Agente de Seguridad'};
const roleLabel=(code:string)=>ROLE_LABEL[code]??code;
const utilizationText=(value:number|null)=>value==null?'—':`${value.toLocaleString('es-EC')} %`;

const STATE_OPTIONS=UTIL_FILTER_OPTIONS;

const ROLE_OPTIONS=[{value:'',label:'Todos los cargos'},{value:'AGENTE_SEGURIDAD',label:'Agente de Seguridad'},{value:'RESPONSABLE_PUNTO',label:'Responsable de Punto'},
  {value:'SUPERVISOR_SEGURIDAD',label:'Supervisor de Seguridad'},{value:'ESCOLTA_LIDER',label:'Escolta Líder'}];
const ROTATION_OPTIONS=[{value:'',label:'Todas'},...['6-2','5-2','6-1','4-2','14-7'].map(value=>({value,label:value.replace('-','–')}))];

export default function Subutilization({initialCompanyId=''}:{initialCompanyId?:string}){
  const canSeeAllCompanies=['presidente','don','dnacional'].includes(getUser());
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
  const initialSearchStarted=useRef(false);

  const load=useCallback(async(filters:Filters,targetPage:number,targetSize:number)=>{
    const token=++generation.current;
    setLoading(true);setError('');
    try{
      const params=new URLSearchParams({...filters,page:String(targetPage),size:String(targetSize)});
      if(!filters.companyId)params.delete('companyId');
      const result=await api.utilization(params) as Report;
      if(token===generation.current)setReport(result);
    }catch(e){if(token===generation.current){setReport(null);setError(describeError(e,{fallback:'No se pudo consultar la subutilización.'}))}}
    finally{if(token===generation.current)setLoading(false)}
  },[]);

  useEffect(()=>{let alive=true;api.assignmentCompanies().then((rows:Company[])=>{
    if(!alive)return;
    setCompanies(rows);
    if(!rows.length||initialSearchStarted.current)return;
    initialSearchStarted.current=true;
    const companyId=initialCompanyId||(canSeeAllCompanies?'':rows[0].id);
    const defaults={...initialFilters,companyId};
    setDraft(defaults);setApplied(defaults);void load(defaults,0,PAGE_SIZE);
  }).catch(()=>{if(alive)setError('No se pudieron cargar las compañías disponibles.')});return()=>{alive=false}},[canSeeAllCompanies,initialCompanyId,load]);

  const search=()=>{
    if(!draft.companyId&&!canSeeAllCompanies){setError('Seleccione una compañía.');return}
    const next={...draft};setApplied(next);setPage(0);setSelected(null);void load(next,0,size);
  };
  const changePage=(next:number)=>{if(!applied)return;setPage(next);void load(applied,next,size)};
  const changeSize=(next:number)=>{if(!applied)return;setSize(next);setPage(0);void load(applied,0,next)};
  const clear=()=>{setDraft({...initialFilters,companyId:draft.companyId});setApplied(null);setReport(null);setPage(0);setError('')};
  function set<K extends keyof Filters>(key:K,value:Filters[K]){setDraft(prev=>({...prev,[key]:value}))}

  const columns:DataTableColumn<Employee>[]=[
    {id:'employee',header:'Colaborador',rowHeader:true,cell:item=><strong>{item.fullName}</strong>},
    {id:'company',header:'Compañía',cell:item=>item.companyName},
    {id:'role',header:'Rol',cell:item=>roleLabel(item.roleCode)},
    {id:'posts',header:'Puestos',cell:item=>item.posts.join(', ')||'—'},
    {id:'rotation',header:'Rotación',cell:item=>item.rotation??'—'},
    {id:'capacity',header:'Capacidad',align:'end',cell:item=>hours(item.capacityHours)},
    {id:'scheduled',header:'Programadas',align:'end',cell:item=>hours(item.scheduledHours)},
    {id:'verified',header:'Verificadas',align:'end',cell:item=>hours(item.verifiedHours)},
    {id:'utilization',header:'Utilización',align:'end',cell:item=>utilizationText(item.utilizationPct)},
    {id:'unassigned',header:'No asignadas',align:'end',cell:item=>hours(item.unassignedHours)},
    {id:'state',header:'Estado',cell:item=>{const badge=utilBadge(item.status,item.level,item.utilizationPct);
      return <span title={`${badge.label}${badge.note?` · ${badge.note}`:''}`}><StatusBadge label={badge.short} tone={badge.tone as Tone}/></span>}},
    {id:'action',header:'Acción',cell:item=><button type="button" className="subutil-view" aria-haspopup="dialog" aria-label={`Ver detalle de ${item.fullName}`}
      onClick={event=>{event.stopPropagation();setSelected(item)}}>Ver detalle<ChevronRight size={14} aria-hidden="true"/></button>},
  ];
  const summary=report?.summary;

  return <div className="nov-page cj-pilot subutil-page">
    <div className="nov-topbar">
      <div>
        <h1 id="cj-page-title" tabIndex={-1}>Subutilización</h1>
        <p>Consulta la capacidad y programación del personal por compañía.</p>
      </div>
    </div>

    <KpiGrid label="Resumen">
      <KpiCard icon={Users} label="Colaboradores evaluados" value={summary?formatNumber(summary.evaluated):'—'} tone="info"/>
      <KpiCard icon={UserMinus} label="Subutilizados" value={summary?formatNumber(summary.underutilized):'—'} tone="warning"/>
      <KpiCard icon={Clock} label="Capacidad no asignada" value={summary?hours(summary.unassignedHours):'—'} tone="accent"/>
      <KpiCard icon={Gauge} label="Capacidad calculada" value={summary?hours(summary.validatedCapacityHours):'—'} tone="success"/>
      <KpiCard icon={TriangleAlert} label="Casos en revisión" value={summary?formatNumber(summary.inReview):'—'} tone="danger"/>
    </KpiGrid>

    <section className="nov-main-card" aria-label="Consulta de subutilización">
      <div className="subutil-card-title"><Search size={20} aria-hidden="true"/><h2>Búsqueda de personal</h2></div>
      <FilterAccordion id="subutil-search-filters">
        <TextInput label="Colaborador" hideLabel startIcon={Search} placeholder="Buscar por nombre" value={draft.q}
          onChange={event=>set('q',event.currentTarget.value)} onKeyDown={event=>{if(event.key==='Enter')search()}}/>
        <div className="cj-pilot__filters">
          <Field label="Compañía"><SearchableSelect ariaLabel="Compañía" value={draft.companyId} onChange={value=>set('companyId',value)} searchPlaceholder="Buscar compañía…"
            options={[{value:'',label:canSeeAllCompanies?'Todas las compañías':'Seleccione compañía'},...companies.map(c=>({value:c.id,label:c.name}))]}/></Field>
          <Field label="Estado"><SearchableSelect ariaLabel="Estado" showSearch={false} value={draft.classification} onChange={value=>set('classification',value)} options={STATE_OPTIONS}/></Field>
          <Field label="Rol"><SearchableSelect ariaLabel="Rol" showSearch={false} value={draft.role} onChange={value=>set('role',value)} options={ROLE_OPTIONS}/></Field>
          <Field label="Rotación"><SearchableSelect ariaLabel="Rotación" showSearch={false} value={draft.rotation} onChange={value=>set('rotation',value)} options={ROTATION_OPTIONS}/></Field>
          <TextInput label="Provincia" placeholder="Provincia" value={draft.province} onChange={event=>set('province',event.currentTarget.value)}/>
          <TextInput label="Ciudad" placeholder="Ciudad" value={draft.city} onChange={event=>set('city',event.currentTarget.value)}/>
          <TextInput label="Cliente" placeholder="Cliente" value={draft.client} onChange={event=>set('client',event.currentTarget.value)}/>
          <TextInput label="Punto" placeholder="Punto" value={draft.point} onChange={event=>set('point',event.currentTarget.value)}/>
          <NumberInput label="Utilización desde (%)" value={draft.minUtilization} onChange={event=>set('minUtilization',event.currentTarget.value)}/>
          <NumberInput label="Utilización hasta (%)" value={draft.maxUtilization} onChange={event=>set('maxUtilization',event.currentTarget.value)}/>
        </div>
        {report&&<div className="subutil-notice" role="status"><FeedbackNotice tone="info" message={utilCutNotices(report.cut).info}/>
          {utilCutNotices(report.cut).warning&&<FeedbackNotice tone="error" message={utilCutNotices(report.cut).warning!}/>}</div>}
        {error&&<div className="subutil-notice" role="alert"><FeedbackNotice tone="error" message={error}/></div>}
        <div className="nov-actions">
          <button type="button" className="primary" onClick={search} disabled={loading}><Search size={16}/>Buscar</button>
          <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
        </div>
      </FilterAccordion>

      <div className="nov-results-card" aria-busy={loading}>
        <div className="nov-results-head"><h3>Colaboradores{report?` (${formatNumber(report.total)})`:''}</h3><span>Ordenado por <strong>utilización</strong></span></div>
        <div className="nov-table-wrap">
          <DataTable caption="Colaboradores" className="subutil-table" columns={columns} rows={report?.items??[]} getRowId={item=>item.employeeId}
            onRowClick={item=>setSelected(item)}
            loadingMessage={loading&&!report?'Consultando subutilización…':undefined}
            emptyMessage={report?'No hay colaboradores para los filtros aplicados.':'Selecciona los filtros y pulsa «Buscar» para ver los colaboradores.'}/>
        </div>
        {report&&<TablePagination total={report.total} page={page} size={size} onChange={changePage} onSizeChange={changeSize} loading={loading}/>}
      </div>
    </section>

    {selected&&<SidePanel id="subutilization-detail" title={selected.fullName} description="Diagnóstico individual" mode="modal" size="lg" onClose={()=>setSelected(null)}>
      <div className="subutil-detail">
        <Section title="Capacidad del período">
          <dl className="cj-description-list">
            <Item label="Capacidad asignable" value={hours(selected.capacityHours)}/>
            <Item label="Programadas" value={hours(selected.scheduledHours)}/>
            <Item label="Sin asignar" value={hours(selected.unassignedHours)}/>
            <Item label="Utilización" value={selected.utilizationPct==null?'—':`${selected.utilizationPct} %`}/>
            <Item label="Estado" value={utilBadge(selected.status,selected.level,selected.utilizationPct).label}/>
            <Item label="Días con plan publicado" value={`${formatNumber(selected.publishedDays)} de 56`}/>
            <Item label="Jornadas completas sin programar" value={formatNumber(selected.emptyDays.length)}/>
          </dl>
        </Section>
        {UTIL_STATUS[selected.status as keyof typeof UTIL_STATUS]&&!['CALCULADO','SOBREASIGNACION'].includes(selected.status)&&<FeedbackNotice tone={selected.status==='REVISAR_CONFLICTO'?'error':'info'} message={(report&&utilStatusDetail({status:selected.status,from:report.from,to:report.to,days:56,publishedDays:selected.publishedDays,company:selected.companyName,notes:selected.reasons}))||UTIL_STATUS[selected.status as keyof typeof UTIL_STATUS].note}/>}
        {utilOtherNotes(selected.reasons).length>0&&<Section title="Motivos de revisión"><ul className="subutil-list">{utilOtherNotes(selected.reasons).map(reason=><li key={reason}>{utilNoteText(reason)}</li>)}</ul></Section>}
        {report&&<Section title="Calendario del período"><div className="subutil-calendar">
          {Array.from({length:Math.round((Date.parse(report.to)-Date.parse(report.from))/86400000)+1},(_,index)=>{
            const day=new Date(`${report.from}T12:00:00Z`);day.setUTCDate(day.getUTCDate()+index);
            const key=day.toISOString().slice(0,10);
            const assigned=selected.shifts.filter(shift=>new Intl.DateTimeFormat('sv-SE',{timeZone:'America/Guayaquil'}).format(new Date(shift.startsAt))===key);
            return <div key={key} className={assigned.length?'assigned':''} title={assigned.map(s=>s.postName).join(', ')||'Sin asignación publicada'}>
              <small>{new Intl.DateTimeFormat('es-EC',{weekday:'short',timeZone:'UTC'}).format(day)}</small><strong>{day.getUTCDate()}</strong>
              <span className="subutil-day-status">{assigned.length?<CircleCheck size={16} aria-hidden="true"/>:<span aria-hidden="true">—</span>}<span className="cj-visually-hidden">{assigned.length?'Programado':'Sin asignación publicada'}</span></span>
            </div>})}</div>
          <ul className="subutil-legend" aria-label="Leyenda del calendario">
            <li><span className="subutil-legend__swatch assigned"><CircleCheck size={14} aria-hidden="true"/></span>Programado</li>
            <li><span className="subutil-legend__swatch" aria-hidden="true">—</span>Sin asignación publicada</li>
          </ul><p className="subutil-note">«Sin asignación publicada» no confirma descanso ni disponibilidad para otro puesto.</p></Section>}
        <Section title="Asignaciones publicadas en el período">{selected.shifts.length?<ol className="subutil-shifts">{selected.shifts.map(shift=><li key={shift.shiftId}>
          <strong>{shift.postName}</strong><span>{dateTime(shift.startsAt)} → {dateTime(shift.endsAt)} · {hours(shift.hours)}</span></li>)}</ol>:<p className="subutil-note">Sin asignaciones publicadas en el período.</p>}</Section>
        <FeedbackNotice tone="info" message="La ejecución real queda sin verificar hasta conciliar relevos y sincronizaciones de SGI Operador. Las horas no asignadas no garantizan compatibilidad con una vacante."/>
      </div></SidePanel>}
  </div>;
}

function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}

function Section({title,children}:{title:string;children:ReactNode}){
  return <section className="subutil-section"><h3>{title}</h3>{children}</section>;
}

function Item({label,value}:{label:string;value:ReactNode}){
  return <div className="cj-description-list__item"><dt className="cj-description-list__label">{label}</dt><dd className="cj-description-list__value">{value}</dd></div>;
}
