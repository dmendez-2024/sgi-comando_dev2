import {useEffect, useRef, type RefObject} from 'react';
import {activateModal} from './modalScope';

/** Una sola capa recibe teclado; al desmontar se restauran foco, inert y scroll. */
export function useModal(dialogRef: RefObject<HTMLElement | null>, initialFocusRef: RefObject<HTMLElement | null>, onClose: () => void, enabled = true) {
  const closeRef = useRef(onClose);
  closeRef.current = onClose;
  useEffect(() => {
    if (!enabled || !dialogRef.current) return;
    return activateModal(dialogRef.current, initialFocusRef.current, () => closeRef.current());
  }, [enabled, dialogRef, initialFocusRef]);
}
