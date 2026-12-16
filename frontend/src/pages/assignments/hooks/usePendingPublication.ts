import {useCallback,useContext,useEffect,useRef} from 'react';
import {NavigationContext} from '../../../app/navigationContext';
import type {ConfirmOptions} from '../../../ui/ConfirmDialog';
import type {Plan} from '../types';

/** Turnos cambiados en el Borrador de un plan publicado que todavía no se publican. */
export function pendingPublication(plan?:Plan|null):number{return plan?.revisionId?(plan.revisionShiftIds?.length??0):0}
export function pendingPublicationLabel(count:number):string{return count===1?'1 cambio sin publicar':`${count} cambios sin publicar`}

/**
 * Recuerda publicar. Los cambios del Borrador ya están guardados y no se pierden, pero no llegan al teléfono ni a
 * Consola hasta pulsar Publicar: al recargar, salir de Asignaciones o cambiar de semana o Compañía con cambios
 * pendientes se pide confirmación. Devuelve la pregunta para usarla antes de cambiar de semana o Compañía.
 */
export function usePendingPublication(pending:number,weekLabel:string,confirm:(options:ConfirmOptions)=>Promise<boolean>){
  const asking=useRef(false);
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
        body:`Quedan guardados en el Borrador de la semana ${weekLabel}, pero no llegan al teléfono ni a Consola hasta pulsar Publicar.`,
        confirmLabel:'Salir sin publicar',cancelLabel:'Quedarme',
      });
    }finally{asking.current=false}
  },[pending,weekLabel,confirm]);
  const registerBlocker=navigation?.registerBlocker;
  useEffect(()=>{if(pending&&registerBlocker)return registerBlocker(allowLeave)},[pending,registerBlocker,allowLeave]);
  return allowLeave;
}
