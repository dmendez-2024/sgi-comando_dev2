import {TOAST_AUTO_CLOSE_MS} from './timing';
import {useEffect, useRef, useState} from 'react';
import {createPortal} from 'react-dom';
import {AlertCircle, Info, X} from 'lucide-react';
import './Toast.css';
import './PageToasts.css';

type Props = {
  error: string;
  notice: string;
  onCloseError: () => void;
  onCloseNotice: () => void;
};

/** Tiempo que un aviso de información queda visible (CAJ-STD-UI-001 §5.15: éxito e información, 5 s). */

/**
 * Resultado de las acciones de una página como toasts (CAJ-STD-UI-001 §5.15): abajo a la derecha, en #cj-layers,
 * sin ocupar espacio en la página (un aviso insertado en el contenido movía y cambiaba de alto lo de abajo).
 * - Información: se cierra sola a los 5 s; la cuenta se detiene con el puntero o el foco encima.
 * - Error: queda hasta cerrarlo.
 * - Escape cierra los toasts abiertos sin mover el foco (una capa por pulsación: primero los toasts).
 */
export default function PageToasts({error, notice, onCloseError, onCloseNotice}: Props) {
  const handlers = useRef({onCloseError, onCloseNotice});
  handlers.current = {onCloseError, onCloseNotice};
  const [paused, setPaused] = useState(false);
  const open = Boolean(error || notice);

  useEffect(() => {
    if (!notice) { setPaused(false); return; }
    if (paused) return;
    const id = window.setTimeout(() => handlers.current.onCloseNotice(), TOAST_AUTO_CLOSE_MS);
    return () => window.clearTimeout(id);
  }, [notice, paused]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      event.stopPropagation();
      handlers.current.onCloseError();
      handlers.current.onCloseNotice();
    };
    document.addEventListener('keydown', onKeyDown, true);
    return () => document.removeEventListener('keydown', onKeyDown, true);
  }, [open]);

  return createPortal(
    <div className="cj-toasts" aria-live="polite">
      {error && (
        <div className="cj-toast cj-toast--danger" role="alert">
          <AlertCircle size={20} className="cj-toast__icon" aria-hidden="true"/>
          <div className="cj-toast__body"><p className="cj-toast__message">{error}</p></div>
          <button type="button" className="cj-toast__close" aria-label="Cerrar aviso de error" onClick={onCloseError}><X size={16} aria-hidden="true"/></button>
        </div>
      )}
      {notice && (
        <div
          className="cj-toast cj-toast--info"
          role="status"
          onMouseEnter={() => setPaused(true)}
          onMouseLeave={() => setPaused(false)}
          onFocus={() => setPaused(true)}
          onBlur={() => setPaused(false)}
        >
          <Info size={20} className="cj-toast__icon" aria-hidden="true"/>
          <div className="cj-toast__body"><p className="cj-toast__message">{notice}</p></div>
          <button type="button" className="cj-toast__close" aria-label="Cerrar aviso" onClick={onCloseNotice}><X size={16} aria-hidden="true"/></button>
        </div>
      )}
    </div>,
    document.getElementById('cj-layers') ?? document.body,
  );
}
