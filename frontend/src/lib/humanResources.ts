import {UTIL_LEVELS,UTIL_STATUS,utilBadge,utilCertified,type UtilCut,type UtilLevelKey,type UtilPeriod,type UtilStatus} from './utilization';
export type HrOption={value:string;label:string};
export type HrSkill={code:string;label:string;level:number|null};
/** Utilización por turno de hoy a 7 y 56 días (horas de los turnos / capacidad del calendario del colaborador). */
export type HrUtilization={rotation:string|null;anchor:string|null;targetHours:number|null;unassigned:boolean;status:UtilStatus;level:UtilLevelKey|null;
  p7:UtilPeriod;p56:UtilPeriod;published:UtilPeriod|null;posts:{post:string;name:string;hours:number}[];emptyDays:string[];conflicts:string[];notes:string[]};
export type HrPerson={id:string;name:string;identificationNumber:string|null;role:string;companyId:string;company:string;
  corporateEmail:string|null;mobilePhone:string|null;idScore:number|null;assignedHours:number;scheduledShifts:number;available:boolean;
  cities:string[];skills:HrSkill[];unavailability:{type:string;startsAt:string;endsAt:string;reason:string|null}[];transferPending:boolean;
  birthDate?:string|null;employmentStartDate?:string|null;ageYears?:number|null;serviceDays?:number|null;serviceMonths?:number|null;serviceYears?:number|null;utilization:HrUtilization;genero?:string|null};
/** Cliente, Punto y Puesto donde hay turnos publicados de hoy a 56 días (filtros en cascada). */
export type HrPlace={clientId:string|null;client:string|null;pointId:string;point:string;postId:string;post:string};
export type HrFilters={weekStart:string;query:string;companyId:string;clientId:string;pointId:string;postId:string;role:string;city:string;idFrom:string;idTo:string;skill:string;skillFrom:string;skillTo:string;availability:string;
  ageFrom:string;ageTo:string;serviceFrom:string;serviceTo:string;serviceUnit:string;gender:string};
export type HrReport={weekStart:string;weekEnd:string;utilizationStart:string;end56:string;referenceHours:number;total:number;page:number;size:number;
  summary:{people:number;available:number;idAverage:number|null;utilization56:number|null;unassigned:number;overloaded:number;
    undetermined:number;incomplete:number;conflicts:number;unscheduled56:number};
  options:{companies:HrOption[];roles:HrOption[];cities:HrOption[];skills:HrOption[];genders?:HrOption[];places?:HrPlace[]};items:HrPerson[];cut:UtilCut|null};
export type HrDetail={person:HrPerson;history:{post:string;startsAt:string;endsAt:string;status:string}[]};
export function hrParams(filters:HrFilters,page:number,size:number){
  const {query,...rest}=filters;
  return new URLSearchParams({...rest,q:query,page:String(page),size:String(size)});
}
/** Límites de los rangos decimales: ID de 0 a 10 y nivel de habilidad de 0 a 5. */
export const HR_ID_MAX=10,HR_SKILL_MAX=5;
/** Al escribir: deja el número dentro de 0..max (un valor mayor queda en el máximo); vacío se respeta. */
export function hrClamp(value:string,max:number){
  if(value.trim()==='')return '';
  const n=Number(value.replace(',','.'));
  return Number.isNaN(n)?value:n>max?String(max):n<0?'0':value;
}
function decimalRangeError(from:string|undefined,to:string|undefined,max:number,label:string){
  const f=(from??'').trim().replace(',','.'),t=(to??'').trim().replace(',','.');
  for(const value of [f,t]){
    if(value!==''&&(!/^\d{1,2}(\.\d{1,2})?$/.test(value)||Number(value)>max))return `${label}: Desde y Hasta deben ser números de 0 a ${max} con hasta dos decimales.`;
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
const hr2=(x:number|null|undefined)=>x==null?'':Math.round(x*100)/100;
/** Utilización (%) de 56 días para exportar: el % oficial (2 decimales) o el estado cuando no lo hay. */
export const hrUtilizationValue=(u:HrUtilization)=>utilCertified(u.status,u.p56.utilization)?hr2(u.p56.utilization):(UTIL_STATUS[u.status]?.label??'');
export function hrCsvRow(p:HrPerson,report:Pick<HrReport,'weekStart'|'weekEnd'>){
  return [report.weekStart,report.weekEnd,hrCsvText(p.name),hrCsvText(p.identificationNumber),hrCsvText(p.role),hrCsvText(p.company),
    hrCsvText(p.cities.join(', ')),p.idScore??'',p.assignedHours,p.scheduledShifts,
    hrUtilizationValue(p.utilization),p.available?'Sí':'No',hrCsvText(p.skills.filter(s=>s.level!=null&&s.level>0).map(s=>`${s.label}: ${s.level}`).join('; ')),
    hrCsvText(p.unavailability.map(u=>u.reason||u.type).join('; ')),p.transferPending?'Sí':'No',
    p.birthDate??'',p.employmentStartDate??'',p.ageYears??'',p.serviceDays??'',p.serviceMonths??'',p.serviceYears??'',p.genero?hrGenderLabel(p.genero):''];
}
