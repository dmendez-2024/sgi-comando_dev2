
import {dateFormatter} from '../../../lib/format';export function monday(date=new Date()){const d=new Date(date);d.setHours(12,0,0,0);const day=(d.getDay()+6)%7;d.setDate(d.getDate()-day);return d.toISOString().slice(0,10)}
export function mondayOf(iso:string){return monday(new Date(`${iso}T12:00:00`))}
export function addDays(iso:string,n:number){const d=new Date(`${iso}T12:00:00`);d.setDate(d.getDate()+n);return d.toISOString().slice(0,10)}
const DATE_FMT=dateFormatter('es-EC',{day:'numeric',month:'short'});
const DATE_TIME_FMT=dateFormatter('es-EC',{day:'2-digit',month:'short',hour:'2-digit',minute:'2-digit'});
const WEEKDAY_FMT=dateFormatter('es-EC',{weekday:'short'});
const TIME_FMT=dateFormatter('es-EC',{hour:'2-digit',minute:'2-digit',hour12:false,timeZone:'America/Guayaquil'});
const TODAY_FMT=dateFormatter('en-CA',{timeZone:'America/Guayaquil',year:'numeric',month:'2-digit',day:'2-digit'});
export function formatDate(iso:string){return DATE_FMT.format(new Date(`${iso}T12:00:00`))}
export function formatDateTime(iso?:string){if(!iso)return '—';return DATE_TIME_FMT.format(new Date(iso))}
export function dayName(iso:string){return WEEKDAY_FMT.format(new Date(`${iso}T12:00:00`)).replace('.','').slice(0,3)}
/** Hora local de operación (America/Guayaquil). Se memoriza porque se pide miles de veces por render. */
const timeCache=new Map<string,string>();
export function time(iso:string){let v=timeCache.get(iso);if(v===undefined){v=TIME_FMT.format(new Date(iso));if(timeCache.size>20000)timeCache.clear();timeCache.set(iso,v)}return v}
export function todayIso(){return TODAY_FMT.format(new Date())}
/** Período SMC "2026-11" -> "nov 2026". */
const PERIOD_MONTHS=['ene','feb','mar','abr','may','jun','jul','ago','sep','oct','nov','dic'];
export function formatPeriod(periodId:string){const [y,m]=periodId.split('-');const mes=PERIOD_MONTHS[Number(m)-1];return mes?`${mes} ${y}`:periodId}
export function clampIso(date:string,min:string,max:string){return date<min?min:date>max?max:date}
export function inDateRange(date:string,start:string,length:number){return date>=start&&date<addDays(start,length)}
/** Antigüedad legible ("2 años 3 meses") a partir de la fecha de ingreso; sin dato -> "—". */
export function formatTenure(employmentStartDate?:string|null){
  if(!employmentStartDate)return '—';
  const start=new Date(`${employmentStartDate}T12:00:00`),today=new Date();
  if(Number.isNaN(start.getTime())||start>today)return '—';
  let months=(today.getFullYear()-start.getFullYear())*12+(today.getMonth()-start.getMonth());
  if(today.getDate()<start.getDate())months--;
  months=Math.max(0,months);
  const years=Math.floor(months/12),remainder=months%12;
  if(years===0&&remainder===0)return 'Menos de 1 mes';
  const parts=[];
  if(years>0)parts.push(`${years} ${years===1?'año':'años'}`);
  if(remainder>0)parts.push(`${remainder} ${remainder===1?'mes':'meses'}`);
  return parts.join(' ');
}
