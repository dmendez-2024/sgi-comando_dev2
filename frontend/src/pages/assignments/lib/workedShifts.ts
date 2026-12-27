import {toGuayaquilDateKey} from '../../../lib/format';
import {formatDate} from './dates';

export type WorkedShift={postCode:string;postName:string;shiftName:string;startsAt:string|null;assignmentStatus:string};
export type WorkedShiftGroup={postCode:string;postName:string;shiftName:string;count:number;dates:string;status:string};

const STATUS_LABEL=new Map([['PUBLISHED','Publicado'],['REASSIGNED','Reasignado'],['POST_PUBLISH_ASSIGNED','Asignado después de publicar'],['DRAFT','Borrador']]);

/** «10 dic – 18 dic» en hora de Ecuador, o una sola fecha si todos los turnos son del mismo día. */
function dateRange(shifts:WorkedShift[]):string{
  const days=shifts.flatMap(s=>s.startsAt?[toGuayaquilDateKey(new Date(s.startsAt))]:[]).sort();
  if(!days.length)return '—';
  const first=days[0],last=days[days.length-1];
  return first===last?formatDate(first):`${formatDate(first)} – ${formatDate(last)}`;
}

/** Un solo estado: su nombre. Varios: cada uno con su cantidad, del más frecuente al menos frecuente. */
function statusSummary(shifts:WorkedShift[]):string{
  const counts=new Map<string,number>();
  for(const s of shifts){const label=STATUS_LABEL.get(s.assignmentStatus)??'Sin estado';counts.set(label,(counts.get(label)??0)+1)}
  if(counts.size===1)return [...counts.keys()][0];
  return [...counts].sort((a,b)=>b[1]-a[1]).map(([label,n])=>`${label} (${n})`).join(' · ');
}

/** Turnos trabajados de la ficha del agente: una fila por Puesto y Turno, primero la del turno más reciente. */
export function groupWorkedShifts(shifts:WorkedShift[]):WorkedShiftGroup[]{
  const time=(s:WorkedShift)=>s.startsAt?Date.parse(s.startsAt):0;
  const groups=new Map<string,WorkedShift[]>();
  for(const s of [...shifts].sort((a,b)=>time(b)-time(a))){
    const key=JSON.stringify([s.postCode,s.postName,s.shiftName]);
    const group=groups.get(key);
    if(group)group.push(s);else groups.set(key,[s]);
  }
  return [...groups.values()].map(group=>({postCode:group[0].postCode,postName:group[0].postName,shiftName:group[0].shiftName,
    count:group.length,dates:dateRange(group),status:statusSummary(group)}));
}
