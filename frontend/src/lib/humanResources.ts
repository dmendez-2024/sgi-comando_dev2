export type HrOption={value:string;label:string};
export type HrSkill={code:string;label:string;level:number|null};
/** Motor de Utilización (MUP V1.10): capacidad, horas equivalentes, saldo, pool 6-2, exceso e IU nominal en 7 o 56 días. */
export type HrMetric={cap:number|null;used:number;free:number|null;pool:number|null;extra:number;iu:number|null};
export type HrUtilization={rotation:string|null;anchor:string|null;targetHours:number|null;fraction:number;m7:HrMetric|null;m56:HrMetric|null;
  issues:string[];alerts:string[];posts:{post:string;name:string;fraction:number;hours:number|null}[]};
export type HrPerson={id:string;name:string;identificationNumber:string|null;role:string;companyId:string;company:string;
  corporateEmail:string|null;mobilePhone:string|null;idScore:number|null;assignedHours:number;scheduledShifts:number;available:boolean;
  cities:string[];skills:HrSkill[];unavailability:{type:string;startsAt:string;endsAt:string;reason:string|null}[];transferPending:boolean;
  birthDate?:string|null;employmentStartDate?:string|null;ageYears?:number|null;serviceDays?:number|null;serviceMonths?:number|null;serviceYears?:number|null;utilization:HrUtilization;genero?:string|null};
/** Cliente, Punto y Puesto donde hay turnos publicados de hoy a 56 días (filtros en cascada). */
export type HrPlace={clientId:string|null;client:string|null;pointId:string;point:string;postId:string;post:string};
export type HrFilters={weekStart:string;query:string;companyId:string;clientId:string;pointId:string;postId:string;role:string;city:string;idFrom:string;idTo:string;skill:string;skillFrom:string;skillTo:string;availability:string;
  ageFrom:string;ageTo:string;serviceFrom:string;serviceTo:string;serviceUnit:string;gender:string};
export type HrReport={weekStart:string;weekEnd:string;utilizationStart:string;end56:string;referenceHours:number;total:number;page:number;size:number;
  summary:{people:number;available:number;idAverage:number|null;utilization7:number|null;utilization56:number|null;unassigned:number;overloaded:number;invalid:number;free7:number;pool7:number};
  options:{companies:HrOption[];roles:HrOption[];cities:HrOption[];skills:HrOption[];genders?:HrOption[];places?:HrPlace[]};items:HrPerson[];utilizationErrors:string[]};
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
/** Niveles de utilización de RRHH: 0 %, más de 0 y menos de 50, de 50 a menos de 80, de 80 a menos de 95, de 95 a 100 y más de 100. */
export type HrIuLevel={key:'none'|'critical'|'significant'|'moderate'|'adequate'|'over';label:string;note:string;tone:'danger'|'warning'|'success'};
export function hrIuLevel(iu:number|null|undefined):HrIuLevel|null{
  if(iu==null)return null;
  if(iu>100)return {key:'over',label:'Sobreasignación',note:'Aporte total mayor a 100 %',tone:'danger'};
  if(iu>=95)return {key:'adequate',label:'Utilización adecuada',note:'Monitoreo ordinario',tone:'success'};
  if(iu>=80)return {key:'moderate',label:'Subutilización moderada',note:'Capacidad aprovechable',tone:'warning'};
  if(iu>=50)return {key:'significant',label:'Subutilización significativa',note:'Prioridad alta',tone:'warning'};
  if(iu>0)return {key:'critical',label:'Subutilización crítica',note:'Prioridad muy alta',tone:'danger'};
  return {key:'none',label:'Sin utilización',note:'Intervención inmediata',tone:'danger'};
}
/** Rotación del agente: «Sin determinar» cuando tiene puestos pero no se pudo calcular (Revisar), «Sin puesto» sin turnos. */
export const hrRotationLabel=(u:HrUtilization)=>u.rotation??(u.posts.length?'Sin determinar':'Sin puesto');
const hr2=(x:number|null|undefined)=>x==null?'':Math.round(x*100)/100;
/** Utilización (%) para exportar: el IU del Motor de Utilización (2 decimales) o «Revisar» si no se pudo calcular. */
export const hrUtilizationValue=(u:HrUtilization)=>u.m7?hr2(u.m7.iu):'Revisar';
export function hrCsvRow(p:HrPerson,report:Pick<HrReport,'weekStart'|'weekEnd'>){
  return [report.weekStart,report.weekEnd,hrCsvText(p.name),hrCsvText(p.identificationNumber),hrCsvText(p.role),hrCsvText(p.company),
    hrCsvText(p.cities.join(', ')),p.idScore??'',p.assignedHours,p.scheduledShifts,
    hrUtilizationValue(p.utilization),p.available?'Sí':'No',hrCsvText(p.skills.filter(s=>s.level!=null&&s.level>0).map(s=>`${s.label}: ${s.level}`).join('; ')),
    hrCsvText(p.unavailability.map(u=>u.reason||u.type).join('; ')),p.transferPending?'Sí':'No',
    p.birthDate??'',p.employmentStartDate??'',p.ageYears??'',p.serviceDays??'',p.serviceMonths??'',p.serviceYears??'',p.genero?hrGenderLabel(p.genero):''];
}
