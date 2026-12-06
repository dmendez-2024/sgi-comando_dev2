import {useCallback,useContext,useEffect, useRef} from 'react';
import {useConfirm} from './ConfirmDialog';
import {NavigationContext} from '../app/navigationContext';

/** Protege el cierre del editor y la recarga; el guardado exitoso usa su cierre original. */
export function useUnsavedChanges(dirty: boolean, onDiscard: () => void, busy = false, cancelLabel?: string) {
  const {confirm, confirmDialog} = useConfirm();
  const asking = useRef(false);
  const navigation=useContext(NavigationContext);
  useEffect(() => {
    if (!dirty) return;
    const beforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', beforeUnload);
    return () => window.removeEventListener('beforeunload', beforeUnload);
  }, [dirty]);

  const allowDiscard=useCallback(async()=>{
    if (busy || asking.current) return false;
    if (!dirty) return true;
    asking.current = true;
    try {
      return await confirm({title:'¿Descartar los cambios?', body:'Los cambios que no guardó se perderán.', confirmLabel:'Descartar cambios', cancelLabel, tone:'danger'});
    } finally { asking.current = false; }
  },[busy,dirty,confirm,cancelLabel]);
  const registerBlocker=navigation?.registerBlocker;
  useEffect(()=>{if((dirty||busy)&&registerBlocker)return registerBlocker(allowDiscard)},[dirty,busy,registerBlocker,allowDiscard]);
  const requestClose=async()=>{if(await allowDiscard())onDiscard()};
  return {allowDiscard, requestClose, confirmDialog};
}
