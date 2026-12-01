import {useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode} from 'react';
import {createPortal} from 'react-dom';
import {X} from 'lucide-react';
import {useModal} from './useModal';
import './SidePanel.css';

const WIDE_VIEWPORT = '(min-width: 1280px)';

type Props = {
  id: string;
  title: string;
  description?: string;
  mode?: 'responsive' | 'modal';
  /** md = 440 px (detalle); lg = 560 px (formularios de varias líneas o contenido ancho). CAJ-STD-UI-001 §5.13. */
  size?: 'md' | 'lg';
  className?: string;
  actions?: ReactNode;
  onClose: () => void;
  children: ReactNode;
};

export default function SidePanel({id, title, description, mode = 'responsive', size = 'md', className, actions, onClose, children}: Props) {
  const titleId = useId();
  const panel = useRef<HTMLElement>(null);
  const closeButton = useRef<HTMLButtonElement>(null);
  const [compact, setCompact] = useState(() => !window.matchMedia(WIDE_VIEWPORT).matches);
  const modal = mode === 'modal' || compact;

  useEffect(() => {
    if (mode === 'modal') return;
    const media = window.matchMedia(WIDE_VIEWPORT);
    const updateMode = () => {
      observer.disconnect();
      const blockedLayer = panel.current?.closest('[inert]');
      if (blockedLayer) {
        // El visor de evidencia conserva el foco si cambia el ancho mientras está abierto.
        observer.observe(blockedLayer, {attributeFilter: ['inert']});
        return;
      }
      setCompact(!media.matches);
    };
    const observer = new MutationObserver(updateMode);
    updateMode();
    media.addEventListener('change', updateMode);
    return () => {
      observer.disconnect();
      media.removeEventListener('change', updateMode);
    };
  }, [mode]);

  useModal(panel, closeButton, onClose, modal);

  useLayoutEffect(() => {
    if (modal) return;
    const root = document.documentElement;
    const previous = root.getAttribute('data-drawer');
    root.setAttribute('data-drawer', size);
    return () => {
      if (previous === null) root.removeAttribute('data-drawer');
      else root.setAttribute('data-drawer', previous);
    };
  }, [modal, size]);

  useEffect(() => {
    if (!modal && !panel.current?.closest('[inert]')) {
      closeButton.current?.focus({preventScroll: true});
    }
  }, [modal, title]);

  useEffect(() => {
    if (modal) return;
    const handleEscape = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !event.defaultPrevented && !panel.current?.closest('[inert]')) {
        event.preventDefault();
        onClose();
      }
    };
    window.addEventListener('keydown', handleEscape);
    return () => window.removeEventListener('keydown', handleEscape);
  }, [modal, onClose]);

  return createPortal(
    <div className={`cj-side-panel-layer cj-pilot${className ? ` ${className}` : ''}`} data-modal={modal ? '' : undefined}>
      {modal && <div className="cj-side-panel__backdrop" data-cj-modal-backdrop aria-hidden="true" onClick={onClose}/>}
      <aside id={id} ref={panel} className="cj-side-panel" data-size={size} role="dialog"
        aria-modal={modal || undefined} aria-labelledby={titleId} tabIndex={-1}>
        <header className="cj-side-panel__header">
          <div>
            <h3 id={titleId}>{title}</h3>
            {description && <p>{description}</p>}
          </div>
          <button ref={closeButton} type="button" aria-label="Cerrar detalle" onClick={onClose}>
            <X size={19} aria-hidden="true"/>
          </button>
        </header>
        <div className="cj-side-panel__body">{children}</div>
        <footer className="cj-side-panel__footer">
          <button type="button" onClick={onClose}>Cerrar</button>
          {actions}
        </footer>
      </aside>
    </div>,
    document.getElementById('cj-layers') ?? document.body,
  );
}
