import {UNAV_LABEL} from '../constants';
import type {Shift,Unavailability} from '../types';
import {time} from './dates';

export function minutesOf(iso:string){const t=time(iso);const [h,m]=t.split(':').map(Number);return h*60+m}
export function durationMinutes(s:Shift){const a=minutesOf(s.startsAt),b=minutesOf(s.endsAt);const d=(b-a+1440)%1440;return d===0?1440:d}
export function crossesMidnight(s:Shift){return durationMinutes(s)<1440&&minutesOf(s.endsAt)<=minutesOf(s.startsAt)}
/** Minutos del turno [start,start+dur) que caen en la franja horaria [from,to); una franja con to<=from cruza la medianoche. */
function bandMinutes(start:number,dur:number,from:number,to:number){
  const end=to<=from?to+1440:to;let total=0;
  for(const shift of [-1440,0,1440])total+=Math.max(0,Math.min(start+dur,end+shift)-Math.max(start,from+shift));
  return total;
}
export function dominantDayNightBand(s:Shift){
  const dur=durationMinutes(s),day=bandMinutes(minutesOf(s.startsAt),dur,360,1080),night=dur-day;
  return day===night?null:day>night?'DAY':'NIGHT';
}
export function shiftSlotKey(s:Shift,semanticSlots:boolean){
  // Contract revisions must never collapse into one DAY/NIGHT or shift-code row.
  // Time/version also distinguish legacy occurrences created before template versioning.
  if(s.templateId)return `TEMPLATE:${s.templateId}|VERSION:${s.commercialVersion}|TIME:${scheduleText(s)}`;
  const band=semanticSlots?dominantDayNightBand(s):null;return band?`BAND:${band}`:`CODE:${s.shiftCode}`;
}
/** Prior revisions first, then the current revision immediately below the same contractual shift. */
export function scheduleGroups(shifts:Shift[],semanticSlots:boolean){
  const groups=new Map<string,Shift[]>();
  for(const shift of shifts){const key=shiftSlotKey(shift,semanticSlots);const group=groups.get(key);if(group)group.push(shift);else groups.set(key,[shift])}
  return Array.from(groups.entries()).sort((a,b)=>(a[1][0].shiftCode??'').localeCompare(b[1][0].shiftCode??''));
}
export function scheduleText(s:Shift){return `${time(s.startsAt)} – ${time(s.endsAt)}${crossesMidnight(s)?' +1':''}`}
export function shiftLabel(s:Shift,rowCount:number){
  const start=minutesOf(s.startsAt),dur=durationMinutes(s);
  if(rowCount<=2){const band=dominantDayNightBand(s);return band==='DAY'?'Turno Diurno':band==='NIGHT'?'Turno Nocturno':s.shiftName}
  const bands=[['Turno Mañana',300,720],['Turno Tarde',720,1020],['Turno Noche',1020,0],['Turno Madrugada',0,300]] as const;
  const counts=bands.map(b=>bandMinutes(start,dur,b[1],b[2]));
  const max=Math.max(...counts);if(counts.filter(x=>x===max).length>1)return s.shiftName;return bands[counts.indexOf(max)][0];
}
export function unavailabilityDays(u:Unavailability){const a=new Date(u.startsAt),b=new Date(u.endsAt);return Math.max(1,Math.ceil((b.getTime()-a.getTime())/86400000))}
export function unavailabilityLabel(u:Unavailability){const reason=u.sourceReasonLabel?.trim().replace(/-+$/,'').trim();return u.type==='PERMISSION'&&reason?reason:(UNAV_LABEL[u.type]??u.type)}
/**
 * Semanas cargadas cuya evaluación puede cambiar por un cambio en este turno: la del turno y, si está a menos de un día
 * del borde, la vecina (un cruce o un relevo pueden caer en la otra semana). Guayaquil no tiene horario de verano.
 */
export function plansAround(weeks:{plan:{id:string;weekStart:string}}[],shift:Shift):Set<string>{
  const DAY=86400000,start=Date.parse(shift.startsAt)-DAY,end=Date.parse(shift.endsAt)+DAY;
  return new Set(weeks.filter(w=>{const from=Date.parse(`${w.plan.weekStart}T00:00:00-05:00`);return start<from+7*DAY&&end>from}).map(w=>w.plan.id));
}
