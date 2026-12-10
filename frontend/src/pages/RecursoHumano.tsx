import {useRef, useState, type ReactNode} from 'react';
import {Award, ChevronRight, FilterX, Gauge, GraduationCap, MapPin, Search, TriangleAlert, Upload, UserCheck, UserX, Users} from 'lucide-react';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/DescriptionList.css';
import './RecursoHumano.css';
import {KpiCard, KpiGrid} from '../ui/KpiCard';
import {TextInput} from '../ui/Field';
import {type SelectOption} from '../ui/Select';
import SearchableSelect from '../ui/SearchableSelect';
import FilterAccordion from '../components/FilterAccordion';
import {StatusBadge} from '../ui/StatusBadge';
import FeedbackNotice from '../ui/FeedbackNotice';
import DataTable, {type DataTableColumn} from '../ui/DataTable';
import TablePagination, {PAGE_SIZE} from '../components/TablePagination';
import SidePanel from '../ui/SidePanel';
import type {Tone} from '../ui/statusCatalog';
import {formatNumber, formatOneDecimal, formatPercent} from '../lib/format';

/**
 * Recurso Humano · maqueta (solo diseño, sin datos reales ni lógica).
 * Buscador de personal con filtros (Género, Ciudad, ID, Habilidades, Rango de edad, Rango de servicio), tabla con
 * utilización (%) y botón «Ver» que abre el panel lateral con la información de la persona (§5.13, modo modal como
 * el resto de paneles de detalle del proyecto). Los datos son de ejemplo; se conectan con SIC: Recursos Humanos.
 */

type Gender='F'|'M';
type Skill={label:string;level:number};
type Person={id:string;name:string;role:string;gender:Gender;age:number;city:string;company:string;serviceMonths:number;idScore:number;
  assignedHours:number;scheduledShifts:number;skills:Skill[];courses:string[];points:string[]};

const WEEKLY_HOURS=44;
const WEEKLY_SHIFTS=6;
const PERIOD_LABEL='1–7 dic 2026';
const GENDER_LABEL:Record<Gender,string>={F:'Femenino',M:'Masculino'};

const GENDER_OPTIONS:SelectOption[]=[{value:'',label:'Todos'},{value:'F',label:'Femenino'},{value:'M',label:'Masculino'}];
const CITY_OPTIONS:SelectOption[]=[{value:'',label:'Todas'},...['Guayaquil','Quito','Cuenca','Manta','Machala'].map(city=>({value:city,label:city}))];
const ID_OPTIONS:SelectOption[]=[{value:'',label:'Todos'},{value:'9.5',label:'9,5 o más'},{value:'8.5',label:'8,5 o más'},{value:'7.5',label:'7,5 o más'},{value:'6.5',label:'6,5 o más'},{value:'0',label:'Menos de 6,5'}];
const SKILL_OPTIONS:SelectOption[]=[{value:'',label:'Todas'},...['Control de accesos','Primeros auxilios','Atención al cliente','Manejo de crisis','Vigilancia electrónica','Conducción defensiva'].map(skill=>({value:skill,label:skill}))];
const AGE_OPTIONS:SelectOption[]=[{value:'',label:'Todas'},{value:'18-25',label:'18 a 25 años'},{value:'26-35',label:'26 a 35 años'},{value:'36-45',label:'36 a 45 años'},{value:'46+',label:'46 años o más'}];
const SERVICE_OPTIONS:SelectOption[]=[{value:'',label:'Todos'},{value:'0-1',label:'Menos de 1 año'},{value:'1-3',label:'1 a 3 años'},{value:'3-5',label:'3 a 5 años'},{value:'5+',label:'5 años o más'}];

// Datos de ejemplo para la maqueta (nombres ficticios).
const PEOPLE:Person[]=[
  {id:'P-0001',name:'Andrea Paola Vera Moreira',role:'Agente de Seguridad',gender:'F',age:29,city:'Guayaquil',company:'Kaibil',serviceMonths:20,idScore:9.1,assignedHours:40,scheduledShifts:5,
    skills:[{label:'Control de accesos',level:4.5},{label:'Atención al cliente',level:4},{label:'Primeros auxilios',level:3.5}],courses:['Control de Accesos Avanzado','Primeros Auxilios'],points:['Centro Comercial Norte · Acceso principal']},
  {id:'P-0002',name:'Carlos Javier Mendoza Ruiz',role:'Supervisor de Seguridad',gender:'M',age:41,city:'Quito',company:'Kaibil',serviceMonths:86,idScore:9.6,assignedHours:44,scheduledShifts:6,
    skills:[{label:'Manejo de crisis',level:5},{label:'Control de accesos',level:4.5}],courses:['Liderazgo Operativo','Manejo de Crisis'],points:['Planta Industrial Sur · Garita 1','Edificio Corporativo · Recepción']},
  {id:'P-0003',name:'María Fernanda Torres León',role:'Agente de Seguridad',gender:'F',age:24,city:'Cuenca',company:'Cajamarca',serviceMonths:8,idScore:7.4,assignedHours:24,scheduledShifts:3,
    skills:[{label:'Atención al cliente',level:4},{label:'Vigilancia electrónica',level:3}],courses:['Procedimientos Operativos'],points:[]},
  {id:'P-0004',name:'Luis Alberto Castillo Paz',role:'Escolta de Seguridad',gender:'M',age:35,city:'Guayaquil',company:'Kaibil',serviceMonths:52,idScore:8.7,assignedHours:48,scheduledShifts:6,
    skills:[{label:'Conducción defensiva',level:5},{label:'Manejo de crisis',level:4}],courses:['Conducción Defensiva','Protección Ejecutiva'],points:['Ruta ejecutiva Samborondón']},
  {id:'P-0005',name:'Jorge Enrique Salazar Vite',role:'Agente de Seguridad',gender:'M',age:52,city:'Manta',company:'Cajamarca',serviceMonths:130,idScore:6.2,assignedHours:16,scheduledShifts:2,
    skills:[{label:'Control de accesos',level:3},{label:'Primeros auxilios',level:2.5}],courses:['Primeros Auxilios'],points:['Puerto Pesquero · Muelle 3']},
  {id:'P-0006',name:'Gabriela Estefanía Ríos Mora',role:'Agente de Seguridad',gender:'F',age:31,city:'Machala',company:'Kaibil',serviceMonths:34,idScore:8.9,assignedHours:36,scheduledShifts:5,
    skills:[{label:'Vigilancia electrónica',level:4.5},{label:'Control de accesos',level:4}],courses:['Vigilancia Electrónica','Control de Accesos Avanzado'],points:['Bodega Central · Monitoreo']},
];
const TOTALS={
  people:PEOPLE.length,
  available:PEOPLE.filter(person=>person.assignedHours<WEEKLY_HOURS).length,
  idAverage:PEOPLE.length?PEOPLE.reduce((sum,person)=>sum+person.idScore,0)/PEOPLE.length:0,
  utilization:PEOPLE.length?PEOPLE.reduce((sum,person)=>sum+person.assignedHours,0)/(PEOPLE.length*WEEKLY_HOURS):0,
  unassigned:PEOPLE.filter(person=>person.assignedHours===0).length,
  overloaded:PEOPLE.filter(person=>person.assignedHours>WEEKLY_HOURS).length,
};

const utilization=(person:Person)=>person.assignedHours/WEEKLY_HOURS;
const unscheduledShifts=(person:Person)=>Math.max(WEEKLY_SHIFTS-person.scheduledShifts,0);
const unscheduledHours=(person:Person)=>Math.max(WEEKLY_HOURS-person.assignedHours,0);
const shiftsText=(count:number)=>`${formatNumber(count)} ${count===1?'turno':'turnos'}`;
function utilizationTone(value:number):Tone{return value>1?'danger':value>=0.75?'success':value>=0.5?'warning':'neutral'}
function serviceText(months:number){
  const years=Math.floor(months/12),rest=months%12;
  const y=years?`${years} ${years===1?'año':'años'}`:'';
  const m=rest?`${rest} ${rest===1?'mes':'meses'}`:'';
  return [y,m].filter(Boolean).join(' ')||'Menos de 1 mes';
}

type Filters={query:string;gender:string;city:string;id:string;skill:string;age:string;service:string};
const EMPTY:Filters={query:'',gender:'',city:'',id:'',skill:'',age:'',service:''};

export default function RecursoHumano(){
  const [filters,setFilters]=useState<Filters>(EMPTY);
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [selected,setSelected]=useState<Person|null>(null);
  const trigger=useRef<HTMLButtonElement|null>(null);

  function set<K extends keyof Filters>(key:K,value:Filters[K]){setFilters(prev=>({...prev,[key]:value}))}
  function clear(){setFilters(EMPTY);setPage(0)}
  function open(person:Person,element:HTMLButtonElement|null){trigger.current=element;setSelected(person)}
  function close(){setSelected(null);requestAnimationFrame(()=>trigger.current?.focus())}

  const columns:DataTableColumn<Person>[]=[
    {id:'person',header:'Persona / Rol',rowHeader:true,cell:row=><><strong>{row.name}</strong><small>{row.role}</small></>},
    {id:'gender',header:'Género',cell:row=>GENDER_LABEL[row.gender]},
    {id:'age',header:'Edad',align:'end',cell:row=>`${formatNumber(row.age)} años`},
    {id:'city',header:'Ciudad',cell:row=>row.city},
    {id:'company',header:'Compañía',cell:row=>row.company},
    {id:'service',header:'Tiempo de servicio',cell:row=>serviceText(row.serviceMonths)},
    {id:'id',header:'ID',align:'end',cell:row=>formatOneDecimal(row.idScore)},
    {id:'skills',header:'Habilidades',cell:row=><><span>{row.skills[0]?.label??'Sin habilidades'}</span>{row.skills.length>1&&<small>+{row.skills.length-1} más</small>}</>},
    {id:'utilization',header:'Utilización (%)',align:'end',cell:row=><StatusBadge label={formatPercent(utilization(row)*100)} tone={utilizationTone(utilization(row))}/>},
    {id:'unscheduledShifts',header:'Turnos sin programar',align:'end',cell:row=>shiftsText(unscheduledShifts(row))},
    {id:'action',header:'Acción',cell:row=><button type="button" className="cj-rh-view" aria-haspopup="dialog" aria-label={`Ver a ${row.name}`}
      onClick={event=>{event.stopPropagation();open(row,event.currentTarget)}}>Ver<ChevronRight size={14} aria-hidden="true"/></button>},
  ];

  return <div className="nov-page cj-pilot cj-rh">
    <div className="nov-topbar">
      <div>
        <h1 id="cj-page-title" tabIndex={-1}>Recurso Humano</h1>
        <p>Busque al personal por sus datos, ID, habilidades y tiempo de servicio, y revise su utilización.</p>
      </div>
    </div>

    <KpiGrid label="Indicadores de recurso humano">
      <KpiCard icon={Users} label="Personal activo" value={formatNumber(TOTALS.people)} detail="Según el alcance del usuario" tone="info"/>
      <KpiCard icon={UserCheck} label="Disponibles" value={formatNumber(TOTALS.available)} detail="Con horas libres esta semana" tone="success"/>
      <KpiCard icon={Award} label="ID promedio" value={formatOneDecimal(TOTALS.idAverage)} detail="Del personal activo" tone="accent"/>
      <KpiCard icon={Gauge} label="Utilización promedio" value={formatPercent(TOTALS.utilization*100)} detail={`Sobre ${WEEKLY_HOURS} h semanales`} tone="warning"/>
      <KpiCard icon={UserX} label="Sin asignación" value={formatNumber(TOTALS.unassigned)} detail="0 h asignadas esta semana" tone="neutral"/>
      <KpiCard icon={TriangleAlert} label={`Sobre ${WEEKLY_HOURS} h`} value={formatNumber(TOTALS.overloaded)} detail="Utilización mayor a 100 %" tone="danger"/>
    </KpiGrid>

    <section className="nov-main-card">
      <FilterAccordion id="cj-rh-search-filters">
        <TextInput label="Buscar personal" hideLabel startIcon={Search} placeholder="Buscar por nombre, apellido o cédula…" value={filters.query} onChange={event=>set('query',event.currentTarget.value)}/>
        <div className="cj-pilot__filters">
          <Field label="Género"><SearchableSelect ariaLabel="Género" showSearch={false} value={filters.gender} onChange={value=>set('gender',value)} options={GENDER_OPTIONS}/></Field>
          <Field label="Ciudad"><SearchableSelect ariaLabel="Ciudad" value={filters.city} onChange={value=>set('city',value)} searchPlaceholder="Buscar ciudad…" options={CITY_OPTIONS}/></Field>
          <Field label="ID"><SearchableSelect ariaLabel="ID" showSearch={false} value={filters.id} onChange={value=>set('id',value)} options={ID_OPTIONS}/></Field>
          <Field label="Habilidades"><SearchableSelect ariaLabel="Habilidades" value={filters.skill} onChange={value=>set('skill',value)} searchPlaceholder="Buscar habilidad…" options={SKILL_OPTIONS}/></Field>
          <Field label="Rango de edad"><SearchableSelect ariaLabel="Rango de edad" showSearch={false} value={filters.age} onChange={value=>set('age',value)} options={AGE_OPTIONS}/></Field>
          <Field label="Rango de servicio"><SearchableSelect ariaLabel="Rango de servicio" showSearch={false} value={filters.service} onChange={value=>set('service',value)} options={SERVICE_OPTIONS}/></Field>
        </div>
        <div className="cj-rh-notice"><FeedbackNotice tone="info" message={`La utilización es el porcentaje de horas asignadas en la semana sobre ${WEEKLY_HOURS} h de referencia. Datos de SIC: Recursos Humanos, solo lectura.`}/></div>
        <div className="nov-actions">
          <button type="button" className="primary"><Search size={16}/>Buscar</button>
          <button type="button" onClick={clear}><FilterX size={16}/>Limpiar filtros</button>
          <button type="button" className="export"><Upload size={16}/>Exportar</button>
        </div>
      </FilterAccordion>

      <div className="nov-results-card">
        <div className="nov-results-head"><h3>Personal ({formatNumber(TOTALS.people)})</h3><span>Ordenado por <strong>Nombre</strong></span></div>
        <div className="nov-table-wrap">
          <DataTable caption="Personal" className="cj-rh-table" columns={columns} rows={PEOPLE} getRowId={row=>row.id}
            onRowClick={(row,element)=>open(row,element.querySelector<HTMLButtonElement>('.cj-rh-view'))}
            emptyMessage="No se encontró personal con los filtros aplicados."/>
        </div>
        <TablePagination total={TOTALS.people} page={page} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
      </div>
    </section>

    {selected&&<PersonDetail person={selected} onClose={close}/>}
  </div>;
}

function Field({label,children}:{label:string;children:ReactNode}){return <label className="nov-field"><span>{label}</span>{children}</label>}

function PersonDetail({person,onClose}:{person:Person;onClose:()=>void}){
  const value=utilization(person);
  return <SidePanel id="cj-rh-person-detail" mode="modal" size="lg" title={person.name} description={`${person.role} · ${person.company}`} onClose={onClose}>
    <div className="cj-rh-detail">
      <Section title="Utilización del período">
        <p className="cj-rh-period">{PERIOD_LABEL} · Datos de ejemplo</p>
        <div className="cj-rh-progress" data-tone={utilizationTone(value)} role="progressbar" aria-label="Utilización del período"
          aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(Math.min(value,1)*100)} aria-valuetext={formatPercent(value*100)}>
          <span className="cj-rh-progress__bar" style={{width:`${Math.min(value,1)*100}%`}}/>
        </div>
        <strong className="cj-rh-progress__value">{formatPercent(value*100)}</strong>
        <dl className="cj-description-list">
          <Item label="Capacidad asignable" value={`${shiftsText(WEEKLY_SHIFTS)} · ${formatNumber(WEEKLY_HOURS)} h`}/>
          <Item label="Programados" value={`${shiftsText(person.scheduledShifts)} · ${formatNumber(person.assignedHours)} h`}/>
          <Item label="Sin programar" value={`${shiftsText(unscheduledShifts(person))} · ${formatNumber(unscheduledHours(person))} h`}/>
        </dl>
      </Section>

      <Section title="Datos del colaborador">
        <dl className="cj-description-list">
          <Item label="ID (Índice de Desempeño)" value={formatOneDecimal(person.idScore)}/>
          <Item label="Tiempo de servicio" value={serviceText(person.serviceMonths)}/>
          <Item label="Género" value={GENDER_LABEL[person.gender]}/>
          <Item label="Edad" value={`${formatNumber(person.age)} años`}/>
          <Item label="Ciudad" value={person.city}/>
        </dl>
      </Section>

      <Section title="Habilidades (0–5)">
        <ul className="cj-rh-skills">{person.skills.map(skill=><li key={skill.label} className="cj-rh-skills__item">
          <span>{skill.label}</span><strong>{formatOneDecimal(skill.level)}</strong>
        </li>)}</ul>
      </Section>

      <Section title="Cursos realizados">
        {person.courses.length?<ul className="cj-rh-list">{person.courses.map(course=><li key={course}><GraduationCap size={14} aria-hidden="true"/>{course}</li>)}</ul>
          :<p className="cj-rh-empty">Sin cursos registrados.</p>}
      </Section>

      <Section title="Puntos y puestos donde ha trabajado">
        {person.points.length?<ul className="cj-rh-list">{person.points.map(point=><li key={point}><MapPin size={14} aria-hidden="true"/>{point}</li>)}</ul>
          :<FeedbackNotice tone="info" message="Sin asignaciones recientes."/>}
      </Section>
    </div>
  </SidePanel>;
}

function Section({title,children}:{title:string;children:ReactNode}){
  return <section className="cj-rh-section"><h3>{title}</h3>{children}</section>;
}

function Item({label,value}:{label:string;value:ReactNode}){
  return <div className="cj-description-list__item"><dt className="cj-description-list__label">{label}</dt><dd className="cj-description-list__value">{value}</dd></div>;
}
