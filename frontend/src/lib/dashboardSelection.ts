import {toGuayaquilDateKey} from './format';

export type DashboardTimeSelection={view:'week'|'shift';shiftStart?:string};
export const SHIFT_MS=12*60*60*1000;
const SHIFT_ANCHOR=Date.parse('1970-01-01T07:00:00-05:00');
const shiftDateFormat=new Intl.DateTimeFormat('es-EC',{timeZone:'America/Guayaquil',day:'2-digit',month:'short',year:'numeric'});

export function currentShiftStart(now=new Date()){
  return new Date(SHIFT_ANCHOR+Math.floor((now.getTime()-SHIFT_ANCHOR)/SHIFT_MS)*SHIFT_MS).toISOString();
}
export function currentWeekStart(now=new Date()){
  const date=new Date(`${toGuayaquilDateKey(now)}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate()-(date.getUTCDay()+6)%7);
  return date.toISOString().slice(0,10);
}
export function shiftLabel(start:string){
  const date=new Date(start);
  const isDayShift=date.getUTCHours()===12;
  return `${shiftDateFormat.format(date)} · ${isDayShift?'Diurno · 07:00–18:59':'Nocturno · 19:00–06:59'}`;
}
function shiftOptionLabel(start:string){
  const date=new Date(start);
  const isDayShift=date.getUTCHours()===12;
  return `${shiftDateFormat.format(date)} · ${isDayShift?'Diurno':'Nocturno'}`;
}
export function coverageShiftOptions(now=new Date()){
  const current=Date.parse(currentShiftStart(now));
  // Solo pasado y turno actual: sin turnos futuros que aún no ocurren.
  return Array.from({length:7},(_,index)=>{
    const offset=index-6,value=new Date(current+offset*SHIFT_MS).toISOString();
    return {value,label:`${offset===0?'Turno actual · ':''}${shiftOptionLabel(value)}`};
  });
}
export function dashboardWindow(weekStart:string,selection:DashboardTimeSelection){
  const from=selection.view==='shift'?Date.parse(selection.shiftStart!):Date.parse(`${weekStart}T00:00:00-05:00`);
  return {from,to:from+(selection.view==='shift'?SHIFT_MS:7*24*60*60*1000)};
}
