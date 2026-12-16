import {useEffect, useId, useLayoutEffect, useRef, useState, type CSSProperties} from 'react';
import {createPortal} from 'react-dom';
import {ChevronDown, LogOut, UserRound} from 'lucide-react';
import {Select} from '../ui/Field';
import ThemeSelect from '../ui/ThemeSelect';
import './UserMenu.css';

/**
 * Menú de usuario de la barra superior (CAJ-STD-UI-001 §2.4 punto 6, kit de adopción app/UserMenu.tsx).
 * Es un popover (role="dialog") y no un role="menu" porque contiene el control segmentado «Tema».
 * Se monta por portal en #cj-layers con position:fixed (§3.9): ningún overflow de la página lo recorta.
 */
/** Margen mínimo del popover con el borde del viewport (--cj-space-6, 16 px). */
const VIEWPORT_GUTTER = 16;
type UatOption ={value: string; label: string};
type Props = {
  /** Nombre visible: el Rol de SGI (IDENT no publica el nombre de la persona). */
  roleLabel: string;
  /** Correo de IDENT; vacío en la sesión simulada de UAT. */
  email: string;
  simulated: boolean;
  /** Código corto de la Instancia-País (p. ej. «ECU-CM»). */
  instanceCode?: string;
  /** Nombre completo de la instancia para el detalle (p. ej. «Ecuador - Cajamarca (ECU-CM)»). */
  instanceLabel?: string;
  /** Fecha de operación ya formateada en la zona de la instancia. */
  operationDate?: string;
  onSignOut?: () => void;
  /** Sesión simulada: perfil de prueba activo y opciones. */
  uatUser?: string;
  uatOptions?: UatOption[];
  onUatUserChange?: (value: string) => void;
};

export default function UserMenu({roleLabel, email, simulated, instanceCode, instanceLabel, operationDate, onSignOut, uatUser, uatOptions = [], onUatUserChange}: Props) {
  const [open, setOpen] = useState(false);
  const [anchor, setAnchor] = useState<{top: number; right: number} | null>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const popoverRef = useRef<HTMLDivElement>(null);
  const popoverId = useId();
  const profileId = useId();
  const subtitle = simulated ? 'Perfil de prueba (UAT)' : email;
  const session = simulated ? 'Sesión simulada (UAT)' : 'Sesión IDENT';
  // Cabecera del menú: el Rol y la instancia donde trabaja; el correo ya va en el botón.
  const headerSubtitle = instanceCode ? `Instancia ${instanceCode}` : subtitle;

  // Posición anclada al botón: debajo y alineada a su borde derecho, sin salirse del viewport (en móvil el botón
  // queda a la izquierda); se recalcula con scroll y cambio de tamaño.
  useLayoutEffect(() => {
    if (!open) return;
    const place = () => {
      const rect = triggerRef.current?.getBoundingClientRect();
      if (!rect) return;
      const width = popoverRef.current?.offsetWidth ?? 0;
      const maxRight = Math.max(VIEWPORT_GUTTER, window.innerWidth - width - VIEWPORT_GUTTER);
      setAnchor({top: rect.bottom, right: Math.min(Math.max(VIEWPORT_GUTTER, window.innerWidth - rect.right), maxRight)});
    };
    place();
    window.addEventListener('resize', place);
    window.addEventListener('scroll', place, true);
    return () => {window.removeEventListener('resize', place); window.removeEventListener('scroll', place, true);};
  }, [open]);

  // Al abrir, el foco entra al popover; Escape o un clic fuera lo cierran (Escape devuelve el foco al botón).
  useEffect(() => {
    if (!open) return;
    popoverRef.current?.focus();
    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as Node;
      if (popoverRef.current?.contains(target) || triggerRef.current?.contains(target)) return;
      setOpen(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      event.stopPropagation();
      setOpen(false);
      triggerRef.current?.focus();
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown, true);
    return () => {document.removeEventListener('pointerdown', onPointerDown); document.removeEventListener('keydown', onKeyDown, true);};
  }, [open]);

  const style = anchor ? ({'--user-menu-top': `${anchor.top}px`, '--user-menu-right': `${anchor.right}px`} as CSSProperties) : undefined;
  const layer = document.getElementById('cj-layers') ?? document.body;

  return <>
    <button
      ref={triggerRef}
      type="button"
      className="cj-user-menu__trigger"
      aria-haspopup="dialog"
      aria-expanded={open}
      aria-controls={open ? popoverId : undefined}
      aria-label={`Menú de usuario: ${roleLabel}`}
      onClick={() => setOpen(value => !value)}
    >
      <span className="cj-user-menu__avatar" aria-hidden="true"><UserRound size={16}/></span>
      <span className="cj-user-menu__identity">
        <span className="cj-user-menu__name">{roleLabel}</span>
        {subtitle && <span className="cj-user-menu__role">{subtitle}</span>}
      </span>
      <ChevronDown size={16} className="cj-user-menu__chevron" aria-hidden="true"/>
    </button>

    {open && createPortal(
      <div
        ref={popoverRef}
        id={popoverId}
        role="dialog"
        aria-label="Menú de usuario"
        tabIndex={-1}
        className="cj-user-menu"
        data-placed={anchor ? 'true' : 'false'}
        style={style}
      >
        <div className="cj-user-menu__header">
          <span className="cj-user-menu__avatar cj-user-menu__avatar--md" aria-hidden="true"><UserRound size={20}/></span>
          <div className="cj-user-menu__header-text">
            <p className="cj-user-menu__header-name">{roleLabel}</p>
            {headerSubtitle && <p className="cj-user-menu__header-role">{headerSubtitle}</p>}
          </div>
        </div>
        <dl className="cj-user-menu__facts">
          {instanceLabel && <div className="cj-user-menu__fact"><dt>Instancia</dt><dd>{instanceLabel}</dd></div>}
          {operationDate && <div className="cj-user-menu__fact"><dt>Fecha de operación</dt><dd>{operationDate}</dd></div>}
          <div className="cj-user-menu__fact"><dt>Sesión</dt><dd>{session}</dd></div>
        </dl>
        {simulated && onUatUserChange && (
          <div className="cj-user-menu__section">
            <Select id={profileId} className="cj-user-menu__profile" label="Perfil de prueba" value={uatUser} onChange={event => {setOpen(false); onUatUserChange(event.target.value);}} options={uatOptions.map(option => ({value: option.value, label: option.label}))} />
          </div>
        )}
        <div className="cj-user-menu__section">
          {/* El nombre accesible del grupo ya es «Tema»: el rótulo visible no se repite al lector. */}
          <span className="cj-user-menu__label" aria-hidden="true">Tema</span>
          <ThemeSelect/>
        </div>
        {onSignOut && (
          <div className="cj-user-menu__actions">
            {onSignOut && <button type="button" className="cj-user-menu__action" onClick={() => {setOpen(false); onSignOut();}}><LogOut size={16} aria-hidden="true"/>Cerrar sesión</button>}
          </div>
        )}
      </div>,
      layer,
    )}
  </>;
}
