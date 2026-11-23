import {useEffect, useRef} from 'react';
import {useConfirm} from './ConfirmDialog';

/** Protege el cierre del editor y la recarga; el guardado exitoso usa su cierre original. */
export function useUnsavedChanges(dirty: boolean, onDiscard: () => void, busy = false) {
  const {confirm, confirmDialog} = useConfirm();
  const asking = useRef(false);
  useEffect(() => {
    if (!dirty) return;
    const beforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', beforeUnload);
    return () => window.removeEventListener('beforeunload', beforeUnload);
  }, [dirty]);

  const requestClose = async () => {
    if (busy || asking.current) return;
    if (!dirty) { onDiscard(); return; }
    asking.current = true;
    try {
      if (await confirm({title:'¿Descartar los cambios?', body:'Los cambios que no guardó se perderán.', confirmLabel:'Descartar cambios', tone:'danger'})) onDiscard();
    } finally { asking.current = false; }
  };
  return {requestClose, confirmDialog};
}
