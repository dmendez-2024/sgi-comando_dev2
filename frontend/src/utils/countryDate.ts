
import {dateFormatter} from '../lib/format';/**
 * Días de calendario del país de la instancia (Ecuador, Perú, …). La zona llega de CORE en /api/context; hasta entonces
 * se usa America/Guayaquil. Los filtros por fecha comparan el día del país, no el día UTC: en Ecuador un registro de las
 * 20:00 del 17 viaja como "…-18T01:00Z" y debe contar como del 17.
 */
const DEFAULT_ZONE='America/Guayaquil';
let zone=DEFAULT_ZONE;
const formatters=new Map<string,ReturnType<typeof dateFormatter>>();
const formatter=()=>{let f=formatters.get(zone);if(!f){f=dateFormatter('en-CA',{timeZone:zone,year:'numeric',month:'2-digit',day:'2-digit'});formatters.set(zone,f)}return f};

/** Fija la zona del país; un valor vacío o inválido deja America/Guayaquil. */
export function setCountryTimeZone(value?:string|null){
  const next=(value??'').trim();
  try{if(next){dateFormatter('en-CA',{timeZone:next});zone=next;return}}catch{/* zona inválida */}
  zone=DEFAULT_ZONE;
}
export const countryTimeZone=()=>zone;

/** YYYY-MM-DD del país para un instante; un valor sin zona (solo fecha u hora local) se toma tal cual. */
export function countryDay(value:string|Date|null|undefined){
  if(!value)return '';
  if(value instanceof Date)return formatter().format(value);
  return /([zZ]|[+-]\d{2}:?\d{2})$/.test(value)?formatter().format(new Date(value)):value.slice(0,10);
}
export const countryToday=()=>countryDay(new Date());
export function countryDaysAgo(days:number,from=countryToday()){
  const d=new Date(`${from}T12:00:00Z`);d.setUTCDate(d.getUTCDate()-days);return d.toISOString().slice(0,10);
}
/** Mismas reglas que el resto de filtros: fechas obligatorias, fin ≥ inicio y máximo 1 año. */
export function validateDayRange(from:string,to:string){
  if(!from||!to)return 'Debe elegir siempre una fecha inicio y una fecha fin.';
  if(to<from)return 'La fecha fin no puede ser menor que la fecha inicio.';
  const max=new Date(`${from}T00:00:00`);max.setFullYear(max.getFullYear()+1);
  return new Date(`${to}T23:59:59`)>max?'El período consultado no puede ser mayor a 1 año.':'';
}
