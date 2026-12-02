import {useCallback, useId, useRef, useState, type ReactNode} from 'react';
import {createPortal} from 'react-dom';
import {TriangleAlert} from 'lucide-react';
import {useModal} from './useModal';
import FeedbackNotice from './FeedbackNotice';
import './Dialog.css';
import './Button.css';
import './ConfirmDialog.css';

/**
 * Diálogo de confirmación genérico (CAJ-STD-UI-001 §5.14, kit de adopción `ConfirmDialog`). Reemplaza a `confirm()`
 * nativo, que el estándar prohíbe (§14.2 regla 6).
 * - El título es la pregunta («¿Publicar con 12 turnos sin asignar?»); el cuerpo dice la consecuencia; el botón repite
 *   el verbo («Publicar asignaciones»).
 * - role="alertdialog", tamaño sm (420 px), montado en #cj-layers. Escape o «Cancelar» responden «no».
 * - Con tono «danger», el foco inicial va a «Cancelar» para que Enter no confirme por accidente.
 * - `busy`: la acción está en curso. El botón muestra `busyLabel` («Procesando…»), queda `aria-disabled` y no se
 *   puede cerrar el diálogo hasta que termine (§5.1, bloqueo de doble envío).
 * - `error`: si la acción falla, el mensaje se ve dentro del diálogo (no detrás de él) y se puede reintentar.
 */
export type ConfirmOptions = {
  title: string;
  body?: ReactNode;
  confirmLabel: string;
  cancelLabel?: string;
  tone?: 'primary' | 'danger';
};

type ConfirmDialogProps = ConfirmOptions & {
  onConfirm: () => void;
  onCancel: () => void;
  busy?: boolean;
  busyLabel?: string;
  error?: string;
};

export function ConfirmDialog({
  title, body, confirmLabel, cancelLabel = 'Cancelar', tone = 'primary', onConfirm, onCancel,
  busy = false, busyLabel = 'Procesando…', error,
}: ConfirmDialogProps) {
  const titleId = useId();
  const bodyId = useId();
  const dialogRef = useRef<HTMLDivElement>(null);
  const titleRef = useRef<HTMLHeadingElement>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);
  const cancel = () => { if (!busy) onCancel(); };
  const confirm = () => { if (!busy) onConfirm(); };
  useModal(dialogRef, tone === 'danger' ? cancelRef : titleRef, cancel);

  return createPortal(
    <div className="cj-dialog__layer">
      <div className="cj-dialog__backdrop" data-cj-modal-backdrop="" data-state="open" onMouseDown={cancel}/>
      <div
        ref={dialogRef}
        className="cj-dialog cj-dialog--sm cj-confirm"
        data-state="open"
        role="alertdialog"
        aria-modal="true"
        aria-labelledby={titleId}
        aria-describedby={body ? bodyId : undefined}
        aria-busy={busy || undefined}
      >
        <div className="cj-dialog__header cj-confirm__header">
          {tone === 'danger' && <TriangleAlert size={24} className="cj-dialog__icon" aria-hidden="true"/>}
          <h2 id={titleId} ref={titleRef} tabIndex={-1} className="cj-dialog__title">{title}</h2>
        </div>
        {(body || error) && <div className="cj-dialog__body cj-confirm__body">
          {body && <div id={bodyId}>{body}</div>}
          {error && <FeedbackNotice tone="error" message={error}/>}
        </div>}
        <div className="cj-dialog__footer">
          <button ref={cancelRef} type="button" className="cj-button cj-button--secondary" aria-disabled={busy || undefined} onClick={cancel}>{cancelLabel}</button>
          <button type="button" className={`cj-button cj-button--${tone === 'danger' ? 'danger' : 'primary'}`} aria-disabled={busy || undefined} aria-busy={busy || undefined} onClick={confirm}>{busy ? busyLabel : confirmLabel}</button>
        </div>
      </div>
    </div>,
    document.getElementById('cj-layers') ?? document.body,
  );
}

/**
 * Uso como `confirm()`, pero con el diálogo del estándar:
 *   const {confirm, confirmDialog} = useConfirm();
 *   if (!(await confirm({title: '¿…?', confirmLabel: '…'}))) return;
 *   …y en el JSX: {confirmDialog}
 */
export function useConfirm() {
  const [request, setRequest] = useState<(ConfirmOptions & {resolve: (ok: boolean) => void}) | null>(null);
  const confirm = useCallback((options: ConfirmOptions) => new Promise<boolean>(resolve => setRequest({...options, resolve})), []);
  const answer = (ok: boolean) => {
    if (!request) return;
    setRequest(null);
    request.resolve(ok);
  };
  const confirmDialog = request
    ? <ConfirmDialog {...request} onConfirm={() => answer(true)} onCancel={() => answer(false)}/>
    : null;
  return {confirm, confirmDialog};
}
