import {useCallback,useContext,useEffect,useRef} from 'react';
import {NavigationContext} from '../../../app/navigationContext';
import type {ConfirmOptions} from '../../../ui/ConfirmDialog';
import {addDays,formatDate} from '../lib/dates';
import type {Plan} from '../types';

/** Turnos cambiados en el Borrador de un plan publicado que todavía no se publican. */
export function pendingPublication(plan?:Plan|null):number{return plan?.revisionId?(plan.revisionShiftIds?.length??0):0}
export type PendingWeek={weekStart:string;count:number};
/** Dónde están los cambios sin publicar: «la semana 11 ene – 17 ene», «las semanas … y …» o «5 semanas (4 ene – 7 feb)». */
export function pendingWeeksLabel(weeks:PendingWeek[]):string{
  const range=(from:PendingWeek,to:PendingWeek)=>`${formatDate(from.weekStart)} – ${formatDate(addDays(to.weekStart,6))}`;
  if(weeks.length>2)return `${weeks.length} semanas (${range(weeks[0],weeks[weeks.length-1])})`;
  const names=weeks.map(w=>range(w,w));
  return names.length===1?`la semana ${names[0]}`:`las semanas ${names.join(' y ')}`;
}
export function pendingPublicationLabel(count:number):string{return count===1?'1 cambio sin publicar':`${count} cambios sin publicar`}

/**
 * Recuerda publicar. Los cambios del Borrador ya están guardados y no se pierden, pero no llegan al teléfono ni a
 * Consola hasta pulsar Publicar: al recargar, salir de Asignaciones o cambiar de semana o Compañía con cambios
 * pendientes se pide confirmación. Devuelve la pregunta para usarla antes de cambiar de semana o Compañía.
 * El Borrador abarca varias semanas: weeks trae todas las que tienen cambios, no solo la elegida.
 */
export function usePendingPublication(weeks:PendingWeek[],confirm:(options:ConfirmOptions)=>Promise<boolean>){
  const asking=useRef(false);
  const pending=weeks.reduce((sum,w)=>sum+w.count,0);const where=pending?pendingWeeksLabel(weeks):'';
  const navigation=useContext(NavigationContext);
  useEffect(()=>{
    if(!pending)return;
    const beforeUnload=(event:BeforeUnloadEvent)=>{event.preventDefault();event.returnValue=''};
    window.addEventListener('beforeunload',beforeUnload);
    return()=>window.removeEventListener('beforeunload',beforeUnload);
  },[pending]);
  const allowLeave=useCallback(async()=>{
    if(!pending)return true;
    if(asking.current)return false;
    asking.current=true;
    try{
      return await confirm({
        title:`Tiene ${pendingPublicationLabel(pending)}`,
        body:`Quedan guardados en el Borrador de ${where}, pero no llegan al teléfono ni a Consola hasta pulsar Publicar.`,
        confirmLabel:'Salir sin publicar',cancelLabel:'Quedarme',
      });
    }finally{asking.current=false}
  },[pending,where,confirm]);
  const registerBlocker=navigation?.registerBlocker;
  useEffect(()=>{if(pending&&registerBlocker)return registerBlocker(allowLeave)},[pending,registerBlocker,allowLeave]);
  return allowLeave;
}
