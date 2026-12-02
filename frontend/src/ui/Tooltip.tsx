/**
 * Tooltip (§5.16, WCAG 1.4.13): aparece con el puntero y con el foco, se mantiene
 * mientras el puntero está sobre el disparador o sobre el tooltip, no desaparece solo y
 * se cierra con Escape sin mover el foco. Se monta por portal en `#cj-layers`.
 *
 * Por defecto solo repite a la vista un nombre que ya tiene el disparador (botón de
 * ícono, ítem del menú colapsado): no se enlaza con `aria-describedby`. Con `describe`
 * sí se enlaza (motivo de un botón deshabilitado, dato que el tooltip amplía): el texto
 * vive siempre en el documento, oculto, y el disparador lo referencia desde el primer
 * momento, así el lector lo anuncia al llegar con Tab aunque el tooltip aún no se vea.
 *
 * - `content` vacío (`null`, `''`): sin tooltip, pero el envoltorio se conserva; así un
 *   botón que pasa de habilitado a deshabilitado no se vuelve a montar (no pierde el foco).
 * - `focusable`: el envoltorio entra en el orden de Tab, para que un dato truncado que no
 *   es un control también muestre su tooltip con el teclado.
 */
import {
  cloneElement,
  isValidElement,
  useCallback,
  useEffect,
  useId,
  useRef,
  useState,
  type ReactElement,
  type ReactNode,
} from 'react'
import { cx } from './cx'
import { useAnchoredPosition, type Placement } from './hooks'
import { useEscapeLayer } from './layers'
import { Portal } from './Portal'
import { TOOLTIP_HIDE_GRACE_MS, TOOLTIP_SHOW_DELAY_MS } from './timing'
import './Tooltip.css'

export interface TooltipProps {
  /** Texto del tooltip; vacío (`null`, `undefined`, `''`, `false`) = sin tooltip. */
  content: ReactNode
  children: ReactNode
  placement?: Placement
  /**
   * Enlaza el texto con `aria-describedby` en el disparador (el hijo, si es un elemento,
   * o el envoltorio cuando es `focusable`), siempre presente aunque el tooltip esté cerrado.
   */
  describe?: boolean
  /** Sin tooltip (por ejemplo, menú expandido donde el texto ya se ve). */
  disabled?: boolean
  /**
   * El envoltorio recibe el foco (`tabIndex=0`): para ampliar un dato truncado que no es
   * un control. No se usa con un hijo que ya es enfocable.
   */
  focusable?: boolean
  className?: string
}

function isEmpty(content: ReactNode): boolean {
  return content === null || content === undefined || content === false || content === ''
}

export function Tooltip({ content, children, placement = 'top', describe = false, disabled = false, focusable = false, className }: TooltipProps) {
  const id = useId()
  const descriptionId = `${id}-descripcion`
  const anchorRef = useRef<HTMLSpanElement>(null)
  const tipRef = useRef<HTMLDivElement>(null)
  const [open, setOpen] = useState(false)
  const showTimer = useRef<number | undefined>(undefined)
  const hideTimer = useRef<number | undefined>(undefined)
  const inactive = disabled || isEmpty(content)

  const clearTimers = useCallback(() => {
    window.clearTimeout(showTimer.current)
    window.clearTimeout(hideTimer.current)
  }, [])

  useEffect(() => clearTimers, [clearTimers])

  // Si el contenido se vacía con el tooltip abierto (el botón vuelve a habilitarse), se cierra.
  useEffect(() => {
    if (inactive) {
      clearTimers()
      setOpen(false)
    }
  }, [inactive, clearTimers])

  const show = useCallback(
    (immediate: boolean) => {
      if (inactive) return
      clearTimers()
      if (immediate) setOpen(true)
      else showTimer.current = window.setTimeout(() => setOpen(true), TOOLTIP_SHOW_DELAY_MS)
    },
    [clearTimers, inactive],
  )

  const hideSoon = useCallback(() => {
    clearTimers()
    hideTimer.current = window.setTimeout(() => setOpen(false), TOOLTIP_HIDE_GRACE_MS)
  }, [clearTimers])

  const hideNow = useCallback(() => {
    clearTimers()
    setOpen(false)
  }, [clearTimers])

  const visible = open && !inactive
  useEscapeLayer('tooltip', visible, hideNow)
  const position = useAnchoredPosition(anchorRef, tipRef, visible, placement)

  const described = describe && !inactive
  // El hijo enfocable (botón) lleva la descripción; con `focusable`, el envoltorio.
  let trigger: ReactNode = children
  if (described && !focusable && isValidElement(children)) {
    const element = children as ReactElement<{ 'aria-describedby'?: string }>
    const own = element.props['aria-describedby']
    trigger = cloneElement(element, { 'aria-describedby': [own, descriptionId].filter(Boolean).join(' ') })
  }
  const anchorDescribedBy = described && (focusable || !isValidElement(children)) ? descriptionId : undefined

  return (
    <>
      <span
        ref={anchorRef}
        className={cx('cj-tooltip__anchor', focusable && 'cj-tooltip__anchor--focusable', className)}
        tabIndex={focusable ? 0 : undefined}
        aria-describedby={anchorDescribedBy}
        onPointerEnter={() => show(false)}
        onPointerLeave={hideSoon}
        onFocus={() => show(true)}
        onBlur={hideNow}
      >
        {trigger}
        {described ? (
          <span id={descriptionId} hidden>
            {content}
          </span>
        ) : null}
      </span>
      {visible ? (
        <Portal>
          <div
            ref={tipRef}
            id={id}
            role="tooltip"
            className="cj-tooltip"
            data-placement={position?.placement ?? placement}
            data-placed={position ? 'true' : 'false'}
            style={position ? { top: position.top, left: position.left } : undefined}
            onPointerEnter={clearTimers}
            onPointerLeave={hideSoon}
          >
            {content}
          </div>
        </Portal>
      ) : null}
    </>
  )
}
