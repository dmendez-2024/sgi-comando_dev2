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
export type HrFilters={weekStart:string;query:string;companyId:string;role:string;city:string;id:string;skill:string;availability:string;
  ageFrom:string;ageTo:string;serviceFrom:string;serviceTo:string;serviceUnit:string;gender:string};
export type HrReport={weekStart:string;weekEnd:string;utilizationStart:string;end56:string;referenceHours:number;total:number;page:number;size:number;
  summary:{people:number;available:number;idAverage:number|null;utilization7:number|null;utilization56:number|null;unassigned:number;overloaded:number;invalid:number;free7:number;pool7:number};
  options:{companies:HrOption[];roles:HrOption[];cities:HrOption[];skills:HrOption[];genders?:HrOption[]};items:HrPerson[];utilizationErrors:string[]};
export type HrDetail={person:HrPerson;history:{post:string;startsAt:string;endsAt:string;status:string}[]};
export function hrParams(filters:HrFilters,page:number,size:number){
  const {query,...rest}=filters;
  return new URLSearchParams({...rest,q:query,page:String(page),size:String(size)});
}
export function hrRangeError(filters:Pick<HrFilters,'ageFrom'|'ageTo'|'serviceFrom'|'serviceTo'|'serviceUnit'>){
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
/** Columnas del Motor de Utilización en la exportación (mismas que el CSV de la calculadora). */
export const HR_UTILIZATION_HEADER=['Rotación','IU-7 est. (%)','IU-56 (%)','Capacidad 7d (h)','Saldo 7d (h)','Pool 6-2 7d (h)','Exceso 7d (h)',
  'Capacidad 56d (h)','Saldo 56d (h)','Pool 6-2 56d (h)','Exceso 56d (h)','Aporte total','Alertas','Errores'];
export function hrUtilizationCells(u:HrUtilization){
  const v=(x:number|null|undefined)=>x??'';
  return [u.rotation??'Sin puesto',v(u.m7?.iu),v(u.m56?.iu),v(u.m7?.cap),v(u.m7?.free),v(u.m7?.pool),v(u.m7?.extra),
    v(u.m56?.cap),v(u.m56?.free),v(u.m56?.pool),v(u.m56?.extra),u.fraction,hrCsvText(u.alerts.join(' | ')),hrCsvText(u.issues.join(' | '))];
}
export function hrCsvRow(p:HrPerson,report:Pick<HrReport,'weekStart'|'weekEnd'>){
  return [report.weekStart,report.weekEnd,hrCsvText(p.name),hrCsvText(p.identificationNumber),hrCsvText(p.role),hrCsvText(p.company),
    hrCsvText(p.cities.join(', ')),p.idScore??'',p.assignedHours,p.scheduledShifts,
    ...hrUtilizationCells(p.utilization),p.available?'Sí':'No',hrCsvText(p.skills.filter(s=>s.level!=null&&s.level>0).map(s=>`${s.label}: ${s.level}`).join('; ')),
    hrCsvText(p.unavailability.map(u=>u.reason||u.type).join('; ')),p.transferPending?'Sí':'No',
    p.birthDate??'',p.employmentStartDate??'',p.ageYears??'',p.serviceDays??'',p.serviceMonths??'',p.serviceYears??'',p.genero?hrGenderLabel(p.genero):''];
}
