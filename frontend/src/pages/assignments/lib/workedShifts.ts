import type {Tone} from '../../../ui/statusCatalog';
import {toGuayaquilDateKey} from '../../../lib/format';
import {dayName,formatDate,time} from './dates';

export type WorkedShift={postCode:string;postName:string;shiftName:string;startsAt:string|null;assignmentStatus:string;clientName?:string|null;pointName?:string|null};
export type WorkedDay={date:string;hour:string;status:string;tone:Tone};
export type WorkedShiftGroup={key:string;postCode:string;postName:string;shiftName:string;clientName:string;pointName:string;dates:string;days:WorkedDay[]};

const STATUS=new Map<string,{label:string;tone:Tone}>([
  ['PUBLISHED',{label:'Publicado',tone:'success'}],
  ['REASSIGNED',{label:'Reasignado',tone:'info'}],
  ['POST_PUBLISH_ASSIGNED',{label:'Asignado después de publicar',tone:'accent'}],
  ['DRAFT',{label:'Borrador',tone:'neutral'}],
]);
/** Un código que la pantalla no conoce no se muestra tal cual: saldría en inglés. */
const UNKNOWN={label:'Sin estado',tone:'neutral' as Tone};

const dayKey=(s:WorkedShift)=>s.startsAt?toGuayaquilDateKey(new Date(s.startsAt)):'';

/** «10 dic – 18 dic» en hora de Ecuador, o una sola fecha si todos los turnos son del mismo día. */
function dateRange(shifts:WorkedShift[]):string{
  const days=shifts.map(dayKey).filter(Boolean).sort();
  if(!days.length)return '—';
  const first=days[0],last=days[days.length-1];
  return first===last?formatDate(first):`${formatDate(first)} – ${formatDate(last)}`;
}

function workedDay(s:WorkedShift):WorkedDay{
  const day=dayKey(s),{label,tone}=STATUS.get(s.assignmentStatus)??UNKNOWN;
  return{date:day?`${dayName(day)} ${formatDate(day)}`:'—',hour:s.startsAt?time(s.startsAt):'—',status:label,tone};
}

/** Turnos trabajados de la ficha del agente, por Cliente, Punto, Puesto y Turno: primero el grupo del turno más reciente y, dentro, el día más reciente. */
export function groupWorkedShifts(shifts:WorkedShift[]):WorkedShiftGroup[]{
  const at=(s:WorkedShift)=>s.startsAt?Date.parse(s.startsAt):0;
  const groups=new Map<string,WorkedShift[]>();
  for(const s of [...shifts].sort((a,b)=>at(b)-at(a))){
    const key=JSON.stringify([s.clientName,s.pointName,s.postCode,s.postName,s.shiftName]);
    const group=groups.get(key);
    if(group)group.push(s);else groups.set(key,[s]);
  }
  return [...groups].map(([key,group])=>({key,postCode:group[0].postCode,postName:group[0].postName,shiftName:group[0].shiftName,
    clientName:group[0].clientName||'',pointName:group[0].pointName||'—',    dates:dateRange(group),days:group.map(workedDay)}));
}
