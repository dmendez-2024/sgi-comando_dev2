import {UTIL_LEVELS,UTIL_STATUS,utilBadge,utilCertified,utilNoteText,utilOtherNotes,utilStatusDetail,type UtilCut,type UtilLevelKey,type UtilPeriod,type UtilStatus} from './utilization';
export type HrOption={value:string;label:string};
export type HrSkill={code:string;label:string;level:number|null};
/** Habilidades que se muestran: solo con puntaje mayor a 0 (con los tres decimales que ve el usuario). */
export const hrVisibleSkills=(skills:HrSkill[])=>skills.filter(s=>s.level!=null&&Math.round(s.level*1000)>0);
/** Utilización por turno de hoy a 7 y 56 días (horas de los turnos / capacidad del calendario del colaborador). */
export type HrUtilization={rotation:string|null;anchor:string|null;targetHours:number|null;unassigned:boolean;status:UtilStatus;level:UtilLevelKey|null;
  p7:UtilPeriod;p56:UtilPeriod;published:UtilPeriod|null;posts:{post:string;name:string;hours:number}[];emptyDays:string[];conflicts:string[];notes:string[]};
export type HrPerson={id:string;name:string;identificationNumber:string|null;role:string;companyId:string;company:string;
  corporateEmail:string|null;mobilePhone:string|null;idScore:number|null;assignedHours:number;scheduledShifts:number;available:boolean;
  cities:string[];skills:HrSkill[];unavailability:{type:string;startsAt:string;endsAt:string;reason:string|null}[];transferPending:boolean;
  birthDate?:string|null;employmentStartDate?:string|null;ageYears?:number|null;serviceDays?:number|null;serviceMonths?:number|null;serviceYears?:number|null;utilization:HrUtilization;genero?:string|null;
  skillsSource?:{system:string;eventId:string;cutoffDate:string;periodId:string;calculatedAt:string}|null;availability?:HrAvailability;availabilityReason?:string|null};
/** Disponibilidad de hoy a 56 días (backend; Disponible: utilización ≤ 95 % y sin restricciones). Solo AVAILABLE equivale a available = true. */
export type HrAvailability='AVAILABLE'|'TO_VERIFY'|'UNAVAILABLE';
/** Cliente, Punto y Puesto donde hay turnos publicados de hoy a 56 días (filtros en cascada). */
export type HrPlace={clientId:string|null;client:string|null;pointId:string;point:string;postId:string;post:string};
export type HrFilters={weekStart:string;query:string;companyId:string;clientId:string;pointId:string;postId:string;role:string;city:string;idFrom:string;idTo:string;skill:string;skillFrom:string;skillTo:string;availability:string;
  ageFrom:string;ageTo:string;serviceFrom:string;serviceTo:string;serviceUnit:string;gender:string};
export type HrReport={weekStart:string;weekEnd:string;utilizationStart:string;end56:string;referenceHours:number;total:number;page:number;size:number;
  summary:{people:number;available:number;idAverage:number|null;utilization56:number|null;unassigned:number;overloaded:number;
    undetermined:number;incomplete:number;conflicts:number;unscheduled56:number;evaluable?:number;toVerify?:number};
  options:{companies:HrOption[];roles:HrOption[];cities:HrOption[];skills:HrOption[];genders?:HrOption[];places?:HrPlace[]};items:HrPerson[];cut:UtilCut|null};
export type HrDetail={person:HrPerson;history:{post:string;startsAt:string;endsAt:string;status:string}[]};
export function hrParams(filters:HrFilters,page:number,size:number){
  const {query,...rest}=filters;
  return new URLSearchParams({...rest,q:query,page:String(page),size:String(size)});
}
/** Límites de los rangos decimales: ID de 0 a 10 y nivel de habilidad de 0 a 5. */
export const HR_ID_MAX=10,HR_SKILL_MAX=5;
/** Tope en años de los filtros Rango de edad y Rango de servicio. */
export const HR_AGE_MAX=99,HR_SERVICE_MAX=60;
/** Al escribir: deja el número dentro de 0..max (un valor mayor queda en el máximo); vacío se respeta. */
export function hrClamp(value:string,max:number){
  if(value.trim()==='')return '';
  const n=Number(value.replace(',','.'));
  return Number.isNaN(n)?value:n>max?String(max):n<0?'0':value;
}
function decimalRangeError(from:string|undefined,to:string|undefined,max:number,label:string){
  const f=(from??'').trim().replace(',','.'),t=(to??'').trim().replace(',','.');
  for(const value of [f,t]){
    if(value!==''&&(!new RegExp(`^\\d{1,2}(\\.\\d{1,${max===5?3:2}})?$`).test(value)||Number(value)>max))return `${label}: Desde y Hasta deben ser números de 0 a ${max} con hasta ${max===5?'tres':'dos'} decimales.`;
  }
  if(f!==''&&t!==''&&Number(f)>Number(t))return `Rango de ${label}: Desde no puede superar Hasta.`;
  return '';
}
export function hrRangeError(filters:Pick<HrFilters,'ageFrom'|'ageTo'|'serviceFrom'|'serviceTo'|'serviceUnit'>&Partial<Pick<HrFilters,'idFrom'|'idTo'|'skill'|'skillFrom'|'skillTo'>>){
  const idError=decimalRangeError(filters.idFrom,filters.idTo,HR_ID_MAX,'ID');if(idError)return idError;
  const skillError=decimalRangeError(filters.skillFrom,filters.skillTo,HR_SKILL_MAX,'habilidad');if(skillError)return skillError;
  if(((filters.skillFrom??'').trim()!==''||(filters.skillTo??'').trim()!=='')&&!(filters.skill??''))return 'Seleccione la habilidad para filtrar por nivel.';
  for(const value of [filters.ageFrom,filters.ageTo,filters.serviceFrom,filters.serviceTo]){
    if(value!==''&&(!/^\d+$/.test(value)||Number(value)>2147483647))return 'Desde y Hasta deben ser números enteros no negativos.';
  }
  if([filters.ageFrom,filters.ageTo].some(v=>Number(v)>HR_AGE_MAX))return `Rango de edad: Desde y Hasta deben ser de 0 a ${HR_AGE_MAX} años.`;
  if(filters.serviceUnit==='YEARS'&&[filters.serviceFrom,filters.serviceTo].some(v=>Number(v)>HR_SERVICE_MAX))return `Rango de servicio: Desde y Hasta deben ser de 0 a ${HR_SERVICE_MAX} años.`;
  if(filters.ageFrom!==''&&filters.ageTo!==''&&Number(filters.ageFrom)>Number(filters.ageTo))return 'Rango de edad: Desde no puede superar Hasta.';
  if(filters.serviceFrom!==''&&filters.serviceTo!==''&&Number(filters.serviceFrom)>Number(filters.serviceTo))return 'Rango de servicio: Desde no puede superar Hasta.';
  if(!['DAYS','MONTHS','YEARS'].includes(filters.serviceUnit))return 'Seleccione la unidad de Rango de servicio.';
  return '';
}
/** DHO envía el código de género sin traducir: M y F se muestran en español; otro código se muestra tal cual. */
export const hrGenderLabel=(code?:string|null)=>{const c=(code??'').trim();return c.toUpperCase()==='M'?'Masculino':c.toUpperCase()==='F'?'Femenino':c||'No disponible'};
export const hrGenderOptions=(options:HrOption[]=[])=>options.map(o=>({value:o.value,label:hrGenderLabel(o.value)}));
export const hrCivilDate=(value?:string|null)=>value?value.split('-').reverse().join('/'):'No disponible';
// Preserve untrusted spreadsheet text instead of allowing formula execution.
export function hrCsvText(value:string|null){return value!=null&&/^[\s]*[=+@\-]/.test(value)?`'${value}`:value??''}
/** Niveles de utilización de Gerencia (diapositiva 15); la clasificación la hace el backend. */
export const HR_LEVELS=UTIL_LEVELS;
export const HR_STATUS=UTIL_STATUS;
/** Texto y color del resultado de 56 días: el nivel con % oficial; si no, el estado. */
export const hrUtilBadge=(u:HrUtilization)=>utilBadge(u.status,u.level,u.p56.utilization);
/** Rotación del agente: «Sin puesto» sin turnos en los 56 días; «Sin determinar» con turnos pero sin una rotación válida. */
export const hrRotationLabel=(u:HrUtilization)=>u.rotation??(u.unassigned?'Sin puesto':'Sin determinar');
const hr2=(x:number|null|undefined)=>x==null||!Number.isFinite(x)?'':Math.round(x*100)/100;
/**
 * % oficial de 56 días: estado calculado o sobreasignado, con capacidad positiva y % finito no negativo. Un 0 % sin
 * capacidad es desconocido, no cero.
 */
export const hrCertified=(u:HrUtilization)=>utilCertified(u.status,u.p56.utilization)&&u.p56.capacity!=null&&Number.isFinite(u.p56.capacity)&&u.p56.capacity>0
  &&Number.isFinite(u.p56.utilization as number)&&(u.p56.utilization as number)>=0;
/** Utilización (%) de 56 días para exportar: el % oficial con 2 decimales, o vacío. El motivo va en su propia columna. */
export const hrUtilizationValue=(u:HrUtilization)=>hrCertified(u)?hr2(u.p56.utilization):'';
/** Estado y texto de disponibilidad. Sin estado explícito (API anterior) se deduce del booleano. */
export const HR_AVAILABILITY:Record<HrAvailability,{label:string;tone:'success'|'warning'|'neutral'}>={
  AVAILABLE:{label:'Disponible',tone:'success'},TO_VERIFY:{label:'Por verificar',tone:'neutral'},UNAVAILABLE:{label:'Sin disponibilidad',tone:'warning'}};
export const hrAvailabilityState=(p:Pick<HrPerson,'available'|'availability'>):HrAvailability=>p.availability??(p.available?'AVAILABLE':'UNAVAILABLE');
/** Etiqueta corta de «Sin disponibilidad» en la tabla, según el motivo del backend (detalle completo en el title). */
export function hrUnavailableLabel(p:Pick<HrPerson,'transferPending'|'unavailability'|'availabilityReason'>):string{
  const reason=p.availabilityReason??'';
  if(p.transferPending||reason.startsWith('Transferencia'))return 'Transferencia pendiente';
  if(p.unavailability.length||reason.startsWith('Vacaciones'))return 'Con permisos';
  if(reason.startsWith('Utilización mayor'))return 'Utilización > 95 %';
  if(reason.startsWith('Sin días de trabajo'))return 'Sin días de trabajo';
  return 'Sin disponibilidad';
}
/** Motivo del cálculo cuando no hay % oficial: la causa concreta (la misma de la ficha) y las notas que no explica. */
export function hrStatusReason(p:Pick<HrPerson,'company'|'utilization'>){
  const u=p.utilization;if(hrCertified(u))return '';
  const detail=utilStatusDetail({status:u.status,unassigned:u.unassigned,from:u.p56.from,to:u.p56.to,days:u.p56.days,publishedDays:u.p56.publishedDays,
    company:p.company,notes:u.notes??[],published:u.published??null});
  const parts=[detail??UTIL_STATUS[u.status]?.note??'',...(u.conflicts??[]).map(utilNoteText),...utilOtherNotes(u.notes??[]).map(utilNoteText)];
  return parts.filter(Boolean).join(' ');
}
/** Cobertura del % general: cuántos tienen % oficial sobre el total filtrado. */
export function hrCoverage(summary:Pick<HrReport['summary'],'people'|'evaluable'>|undefined){
  if(!summary||summary.evaluable==null)return '';
  return summary.evaluable?`${summary.evaluable.toLocaleString('es-EC')} de ${summary.people.toLocaleString('es-EC')} con % calculado`
    :`Sin datos calculables · 0 de ${summary.people.toLocaleString('es-EC')}`;
}
/** Encabezados del CSV, en el mismo orden que {@link hrCsvRow}. Las columnas nuevas van al final. */
export const HR_CSV_HEADER=['Desde','Hasta','Colaborador','Cédula','Cargo','Compañía','Ciudades de asignación','ID','Horas asignadas','Turnos programados',
  'Utilización (%)','Disponible','Habilidades','Permisos','Transferencia pendiente','Fecha de nacimiento','Fecha de ingreso','Edad (años)',
  'Servicio (días completos)','Servicio (meses completos)','Servicio (años completos)','Género',
  'Inicio 7 días','Fin 7 días','Capacidad 7 días (h)','Horas libres 7 días (h)','Estado de disponibilidad','Motivo de disponibilidad',
  'Inicio 56 días','Fin 56 días','Capacidad 56 días (h)','Horas asignadas 56 días (h)','Horas sin programar 56 días (h)','Subutilización 56 días (%)',
  'Nivel de utilización','Estado del cálculo','Motivo del cálculo','Fecha de corte','Franja del corte','Identificador del corte','Fuente de habilidades','Corte de habilidades','Período de habilidades','Evento de habilidades'] as const;
/** La exportación por lotes se detiene si cambia el corte de utilización entre lotes (corridas de las 02:00 y 14:00). */
export class HrCutChangedError extends Error{constructor(){super('El cálculo de utilización se actualizó durante la exportación. Vuelva a exportar para obtener datos de un solo corte.')}}
export function hrCutGuard(){
  let first:string|null|undefined;
  return (report:Pick<HrReport,'cut'>)=>{const id=report.cut?.id??null;if(first===undefined)first=id;else if(id!==first)throw new HrCutChangedError();};
}
export function hrCsvRow(p:HrPerson,report:Pick<HrReport,'weekStart'|'weekEnd'>&Partial<Pick<HrReport,'cut'>>){
  const u=p.utilization,state=hrAvailabilityState(p),ok=hrCertified(u),cut=report.cut??null;
  return [report.weekStart,report.weekEnd,hrCsvText(p.name),hrCsvText(p.identificationNumber),hrCsvText(p.role),hrCsvText(p.company),
    hrCsvText(p.cities.join(', ')),p.idScore??'',p.assignedHours,p.scheduledShifts,
    hrUtilizationValue(u),state==='AVAILABLE'?'Sí':'No',hrCsvText(p.skills.filter(s=>s.level!=null).map(s=>`${s.label}: ${s.level}`).join('; ')),
    hrCsvText(p.unavailability.map(u=>u.reason||u.type).join('; ')),p.transferPending?'Sí':'No',
    p.birthDate??'',p.employmentStartDate??'',p.ageYears??'',p.serviceDays??'',p.serviceMonths??'',p.serviceYears??'',p.genero?hrGenderLabel(p.genero):'',
    u.p7?.from??'',u.p7?.to??'',hr2(u.p7?.capacity),hr2(u.p7?.unscheduled),HR_AVAILABILITY[state].label,hrCsvText(p.availabilityReason??''),
    u.p56.from??'',u.p56.to??'',hr2(u.p56.capacity),u.p56.capacity==null?'':hr2(u.p56.scheduled),hr2(u.p56.unscheduled),ok?hr2(u.p56.underutilization):'',
    ok&&u.level?UTIL_LEVELS[u.level]?.label??'':'',UTIL_STATUS[u.status]?.label??u.status,hrCsvText(hrStatusReason(p)),
    cut?.cutDate??'',cut?.slot??'',cut?.id??'',p.skillsSource?.system??'',p.skillsSource?.cutoffDate??'',p.skillsSource?.periodId??'',p.skillsSource?.eventId??''];
}
