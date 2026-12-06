/**
 * Tarjeta de indicador (§5.7) y su rejilla.
 *
 * - Valor a `--cj-kpi-value-fs` según el ancho (la tarjeta es contenedor `inline-size`).
 *   Si aun así no cabe, se muestra `compactValue` con el valor completo en el nombre
 *   accesible y en un tooltip.
 * - La tendencia escribe su juicio («· desfavorable»), visible u oculto a la vista.
 * - Interactiva: `<button>` con `aria-expanded` y `aria-controls` hacia el panel lateral
 *   (`onToggle`), o `<button>` sin `aria-expanded` cuando actúa sin abrir un desglose
 *   (`onClick`: cambia de pestaña, filtra).
 */
import { useLayoutEffect, useRef, useState, type ReactNode, type Ref } from 'react'
import { ChevronRight, Minus, TrendingDown, TrendingUp, type LucideIcon } from 'lucide-react'
import { cx } from './cx'
import { Icon } from './Icon'
import type { Tone } from './statusCatalog'
import { Tooltip } from './Tooltip'
import './KpiCard.css'

export type Judgement = 'favorable' | 'desfavorable' | 'neutral'

export interface KpiTrend {
  direction: 'up' | 'down' | 'flat'
  /** «+4.2% vs. semana anterior» (formateado con `lib/format.ts`). */
  text: string
  judgement: Judgement
  /** El juicio se lee siempre; con `false` va solo para el lector. */
  showJudgement?: boolean
}

export interface KpiCardProps {
  label: string
  /** Valor formateado completo: «$208,950.00». */
  value: string
  /** Formato compacto de respaldo: «$209.0K». */
  compactValue?: string
  negative?: boolean
  detail?: ReactNode
  icon?: LucideIcon
  tone?: Tone
  /** Acento superior de color (tono). */
  accent?: boolean
  trend?: KpiTrend
  /** Abre o cierra un desglose en el panel lateral (`aria-expanded` y `aria-controls`). */
  onToggle?: () => void
  expanded?: boolean
  /** `id` del panel lateral que abre. */
  controls?: string
  /**
   * Acción sin desglose (cambiar de pestaña, aplicar un filtro): `<button>` sin
   * `aria-expanded`. Si también hay `onToggle`, manda `onToggle`.
   */
  onClick?: () => void
  ref?: Ref<HTMLButtonElement>
  className?: string
}

const TREND_ICON: Record<KpiTrend['direction'], LucideIcon> = { up: TrendingUp, down: TrendingDown, flat: Minus }

export function KpiCard({
  label,
  value,
  compactValue,
  negative = false,
  detail,
  icon,
  tone = 'info',
  accent = false,
  trend,
  onToggle,
  expanded = false,
  controls,
  onClick,
  ref,
  className,
}: KpiCardProps) {
  const boxRef = useRef<HTMLSpanElement>(null)
  const measureRef = useRef<HTMLSpanElement>(null)
  const [compact, setCompact] = useState(false)

  useLayoutEffect(() => {
    const box = boxRef.current
    const probe = measureRef.current
    if (!box || !probe || !compactValue) {
      setCompact(false)
      return undefined
    }
    // Una copia invisible del valor completo mide si cabe a la escala actual.
    const measure = () => setCompact(probe.scrollWidth > box.clientWidth)
    measure()
    if (typeof ResizeObserver === 'undefined') return undefined
    const observer = new ResizeObserver(measure)
    observer.observe(box)
    return () => observer.disconnect()
  }, [value, compactValue])

  const shown = compact && compactValue ? compactValue : value
  const disclosure = Boolean(onToggle)
  const interactive = disclosure || Boolean(onClick)

  const content = (
    <>
      <span className="cj-kpi__head">
        {icon ? (
          <span className={cx('cj-kpi__icon', `cj-kpi__icon--${tone}`)}>
            <Icon icon={icon} size="md" />
          </span>
        ) : null}
        <span className="cj-kpi__label">{label}</span>
        {interactive ? <Icon icon={ChevronRight} size="sm" className="cj-kpi__chevron" /> : null}
      </span>
      <span ref={boxRef} className="cj-kpi__value-box">
        {compactValue ? (
          <span ref={measureRef} className="cj-kpi__value cj-kpi__measure" aria-hidden="true">
            {value}
          </span>
        ) : null}
        <span className={cx('cj-kpi__value', negative && 'cj-kpi__value--negative')} aria-hidden={compact ? true : undefined}>
          {shown}
        </span>
        {compact ? <span className="cj-visually-hidden">{value}</span> : null}
      </span>
      {detail ? <span className="cj-kpi__detail">{detail}</span> : null}
      {trend ? (
        <span className={cx('cj-kpi__trend', `cj-kpi__trend--${trend.judgement}`)}>
          <Icon icon={TREND_ICON[trend.direction]} size="sm" />
          <span>
            {trend.text}
            {trend.judgement !== 'neutral' ? (
              <span className={trend.showJudgement === false ? 'cj-visually-hidden' : undefined}> · {trend.judgement}</span>
            ) : null}
          </span>
        </span>
      ) : null}
    </>
  )

  const classes = cx('cj-kpi', accent && `cj-kpi--accent-${tone}`, interactive && 'cj-kpi--interactive', className)
  const card = interactive ? (
    <button
      ref={ref}
      type="button"
      className={classes}
      aria-expanded={disclosure ? expanded : undefined}
      aria-controls={disclosure ? controls : undefined}
      onClick={onToggle ?? onClick}
    >
      {content}
    </button>
  ) : (
    <div className={classes}>{content}</div>
  )
  // Con `compactValue` el envoltorio del tooltip es fijo: al pasar a compacto la tarjeta no se vuelve a montar.
  return compactValue ? <Tooltip content={compact ? value : null}>{card}</Tooltip> : card
}

/** Rejilla de KPIs: `auto-fit` con `--cj-kpi-min`, sin número fijo de columnas. */
export function KpiGrid({ children, label, className }: { children: ReactNode; label?: string; className?: string }) {
  return (
    <div className={cx('cj-kpi-grid', className)} role={label ? 'group' : undefined} aria-label={label}>
      {children}
    </div>
  )
}
