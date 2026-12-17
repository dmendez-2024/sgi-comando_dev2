/**
 * Utilización por turno (Recurso Humano y Subutilización). El backend calcula el porcentaje, el estado y el nivel con
 * una sola regla (UtilizationLevels, diapositiva 15); aquí solo se traducen a texto y color.
 */
export type UtilStatus='CALCULADO'|'PROYECCION_INCOMPLETA'|'CAPACIDAD_NO_DETERMINADA'|'NO_APLICA'|'SOBREASIGNACION'|'REVISAR_CONFLICTO'|'SIN_CORTE';
/** Último corte automático (02:00 o 14:00) que muestran las pantallas; lastFailed*: intento posterior que falló. */
export type UtilCut={id:string;cutDate:string;slot:string;periodStart:string;periodEnd:string;calculatedAt:string;processed:number;failed:number;
  lastFailedDate:string|null;lastFailedSlot:string|null;lastFailedAt:string|null};
export type UtilLevelKey='none'|'critical'|'significant'|'moderate'|'adequate'|'over';
type UtilTone='danger'|'warning'|'success'|'neutral'|'info';
/** Un período (7 o 56 días): capacidad, horas de los turnos, % y horas sin programar. utilization es null sin % válido. */
export type UtilPeriod={from:string;to:string;days:number;publishedDays:number;capacity:number|null;scheduled:number;
  utilization:number|null;underutilization:number|null;unscheduled:number|null;status:UtilStatus};

export const UTIL_LEVELS:Record<UtilLevelKey,{label:string;note:string;range:string;tone:UtilTone}>={
  none:{label:'Sin utilización',note:'Intervención inmediata',range:'0 %',tone:'danger'},
  critical:{label:'Subutilización crítica',note:'Prioridad muy alta',range:'más de 0 % y menos de 50 %',tone:'danger'},
  significant:{label:'Subutilización significativa',note:'Prioridad alta',range:'50 % a menos de 80 %',tone:'warning'},
  moderate:{label:'Subutilización moderada',note:'Capacidad aprovechable',range:'80 % a menos de 95 %',tone:'warning'},
  adequate:{label:'Utilización adecuada',note:'Monitoreo ordinario',range:'95 % a 100 %',tone:'success'},
  over:{label:'Sobreasignación',note:'Utilización mayor a 100 %',range:'más de 100 %',tone:'danger'},
};

/** short: texto de la columna de la tabla; label: texto completo (ficha, filtros y ayuda al pasar el mouse). */
export const UTIL_STATUS:Record<UtilStatus,{label:string;short:string;note:string;tone:UtilTone}>={
  CALCULADO:{label:'Calculado',short:'Calculado',note:'Plan publicado completo y sin conflictos.',tone:'success'},
  PROYECCION_INCOMPLETA:{label:'Proyección incompleta',short:'Incompleta',note:'Hay días del período sin plan publicado: no se calcula el % de los 56 días.',tone:'warning'},
  CAPACIDAD_NO_DETERMINADA:{label:'Capacidad no determinada',short:'No determinada',note:'Sin turnos en el período o sin rotación conocida: no se inventa capacidad.',tone:'neutral'},
  NO_APLICA:{label:'No aplica',short:'No aplica',note:'Sin capacidad en el período (vigencia laboral o indisponibilidades).',tone:'neutral'},
  SOBREASIGNACION:{label:'Sobreasignación',short:'Sobreasignación',note:'Más horas asignadas que capacidad: se muestra el % real.',tone:'danger'},
  REVISAR_CONFLICTO:{label:'Revisar conflicto',short:'Revisar',note:'Turnos cruzados, horas en días sin capacidad o rotaciones incompatibles.',tone:'danger'},
  SIN_CORTE:{label:'Sin corte',short:'Sin corte',note:'No está en el último corte (ingreso o cambio posterior): se calcula en el próximo corte de las 02:00 o 14:00.',tone:'neutral'},
};

export const utilLevel=(key?:string|null)=>key&&key in UTIL_LEVELS?UTIL_LEVELS[key as UtilLevelKey]:null;
export const utilStatus=(status?:string|null)=>status&&status in UTIL_STATUS?UTIL_STATUS[status as UtilStatus]:null;
/** El % es oficial solo calculado o sobreasignado (sin conflictos ni plan incompleto). */
export const utilCertified=(status?:string|null,pct?:number|null)=>pct!=null&&(status==='CALCULADO'||status==='SOBREASIGNACION');
/** Texto y color del resultado: el nivel cuando el % es oficial; si no, el estado. */
export function utilBadge(status:string|null|undefined,level:string|null|undefined,pct:number|null|undefined){
  const l=utilLevel(level),s=utilStatus(status);
  if(utilCertified(status,pct)&&l)return {key:level as UtilLevelKey,label:l.label,short:l.label,note:l.note,tone:l.tone};
  return {key:null,label:s?.label??'Sin dato',short:s?.short??'Sin dato',note:s?.note??'',tone:s?.tone??'neutral'};
}
/** Opciones del filtro de estado de Subutilización: niveles y estados sin % oficial. */
export const UTIL_FILTER_OPTIONS=[{value:'',label:'Todos'},
  ...(Object.keys(UTIL_LEVELS) as UtilLevelKey[]).map(key=>({value:key,label:`${UTIL_LEVELS[key].label} (${UTIL_LEVELS[key].range})`})),
  ...(['PROYECCION_INCOMPLETA','CAPACIDAD_NO_DETERMINADA','NO_APLICA','REVISAR_CONFLICTO','SIN_CORTE'] as UtilStatus[]).map(key=>({value:key,label:UTIL_STATUS[key].label}))];
const civilDate=(iso:string)=>iso.split('-').reverse().join('/');
/** Fecha y hora de Ecuador en 24 h (p. ej. 17/12/2026, 14:03), igual que las franjas 02:00 y 14:00. */
const ecDateTime=(iso:string)=>new Intl.DateTimeFormat('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit',hourCycle:'h23',timeZone:'America/Guayaquil'}).format(new Date(iso));
/**
 * Avisos del corte, en una línea corta: info (último cálculo, período y próxima actualización) y, si el corte siguiente
 * falló, un aviso de que se muestra el anterior. Sin cortes todavía: solo el aviso de espera. Las pantallas no recalculan.
 */
export function utilCutNotices(cut:UtilCut|null|undefined):{info:string;warning:string|null}{
  if(!cut)return {info:'Utilización en preparación: el primer cálculo se hace al iniciar el sistema; luego, a las 02:00 y 14:00.',warning:null};
  const next=cut.slot==='02:00'?'14:00':'02:00';
  const info=`Último cálculo: ${ecDateTime(cut.calculatedAt)} · Período: ${civilDate(cut.periodStart)} al ${civilDate(cut.periodEnd)} · Próxima actualización: ${next}`;
  const warning=cut.lastFailedSlot&&cut.lastFailedDate?`No se pudo actualizar a las ${cut.lastFailedSlot} del ${civilDate(cut.lastFailedDate)}; se muestra el cálculo anterior.`:null;
  return {info,warning};
}

/** Notas del cálculo que el aviso específico ya explica: no se repiten debajo de él. */
const EXPLAINED=[/^Sin asignación · capacidad horaria no determinada$/,/^Puesto sin rotación: /,/^Vigencia laboral inválida$/,/^Todavía no hay un corte/,/^No está en el último corte/];
export const utilOtherNotes=(notes:string[])=>notes.filter(note=>!EXPLAINED.some(rule=>rule.test(note)));
/**
 * Aviso de la ficha cuando no hay % oficial: dice la causa concreta de ese colaborador (con fechas y datos), en lugar
 * de la descripción general del estado. null cuando el % es oficial.
 */
export function utilStatusDetail(x:{status:string;unassigned?:boolean;from:string;to:string;days:number;publishedDays:number;company?:string|null;notes:string[];
  published?:UtilPeriod|null}):string|null{
  const period=`del ${civilDate(x.from)} al ${civilDate(x.to)}`;
  const company=x.company?x.company:'Su compañía';
  switch(x.status){
    case 'CAPACIDAD_NO_DETERMINADA':{
      const noRotation=x.notes.find(note=>note.startsWith('Puesto sin rotación: '));
      if(noRotation){
        const posts=noRotation.slice('Puesto sin rotación: '.length),many=posts.includes(', ');
        return `${many?'Los puestos':'El puesto'} ${posts} no ${many?'tienen':'tiene'} rotación configurada (ni en la planificación ni por su formato). Sin rotación no se puede calcular su capacidad ni su %.`;
      }
      if(x.notes.includes('Vigencia laboral inválida'))return 'Las fechas de ingreso o salida recibidas de RRHH no son válidas. Sin vigencia laboral no se puede calcular su capacidad ni su %.';
      if(x.publishedDays===0)return `${company} no tiene plan de asignaciones publicado ${period}, y el colaborador no tiene turnos en ese período. Sin turnos no se conoce su rotación, así que no se calcula su capacidad ni su %.`;
      return `No tiene turnos publicados ${period} (su compañía tiene plan publicado en ${x.publishedDays} de ${x.days} días). Sin turnos no se conoce su rotación, así que no se calcula su capacidad ni su %.`;
    }
    case 'PROYECCION_INCOMPLETA':{
      const sub=x.published,hours=(value:number)=>`${Math.round(value*10)/10} h`.replace('.',',');
      const until=sub?`Solo hay turnos publicados hasta el ${civilDate(sub.to)} (${x.publishedDays} de ${x.days} días).`:`Solo hay turnos publicados en ${x.publishedDays} de ${x.days} días.`;
      const sofar=sub&&sub.capacity!=null&&sub.capacity>0?` Hasta esa fecha tiene ${hours(sub.scheduled)} asignadas de ${hours(sub.capacity)} disponibles.`:'';
      return `${until} El porcentaje se calculará cuando se publiquen las semanas que faltan.${sofar}`;
    }
    case 'NO_APLICA':return `No tiene jornadas disponibles ${period}: su fecha de ingreso es posterior o sus permisos cubren todas sus jornadas.`;
    case 'REVISAR_CONFLICTO':return 'Sus turnos tienen conflictos (detalle abajo): el % no es oficial hasta corregirlos.';
    case 'SIN_CORTE':return x.notes.find(note=>/^(Todavía no hay un corte|No está en el último corte)/.test(note))??UTIL_STATUS.SIN_CORTE.note;
    default:return null;
  }
}
/**
 * Notas y conflictos del cálculo en lenguaje del usuario (sin fórmulas ni fechas ISO). Lo que no se reconoce se
 * muestra tal cual.
 */
export function utilNoteText(note:string):string{
  const isoDates=(text:string)=>text.replace(/\b(\d{4})-(\d{2})-(\d{2})\b/g,(_,y,m,d)=>`${d}/${m}/${y}`);
  if(note.startsWith('Puesto observado: ')){
    const post=note.slice('Puesto observado: '.length).replace(/\s*\(formato o FHE fuera de la regla.*\)\s*$/,'');
    return `El puesto ${post} tiene su configuración por revisar. No afecta la utilización de este colaborador.`;
  }
  const crossed=/^Turnos cruzados: ([\d.]+) h/.exec(note);
  if(crossed)return `Tiene turnos que se cruzan en el horario: ${crossed[1].replace(/\.?0+$/,'').replace('.',',')} h se cuentan una sola vez.`;
  if(note.startsWith('Turnos en días sin capacidad'))return `Tiene turnos en días de descanso, de permiso o fuera de su contrato: ${isoDates(note.slice(note.indexOf('):')+2).trim())}.`;
  if(note.startsWith('Rotaciones incompatibles: '))return `Tiene turnos en puestos con rotaciones distintas (${note.slice('Rotaciones incompatibles: '.length)}): no se puede saber cuál es su calendario.`;
  return isoDates(note);
}
