/**
 * Badge de estado (§5.4): píldora de 24 px con punto o ícono y el nombre del estado.
 * No es un botón. Por código del catálogo (anexo B), por código de un catálogo de dominio
 * (`catalog`, UI_SPEC §1.9), con una definición (`definition`) o con texto y tono.
 */
import type { LucideIcon } from 'lucide-react'
import { cx } from './cx'
import { Icon } from './Icon'
import { getStatus, statusFrom, type StatusDefinition, type Tone } from './statusCatalog'
import './StatusBadge.css'

export type StatusBadgeProps =
  /** Código del anexo B; con `catalog`, código del catálogo del dominio (desconocido = el código en tono neutro). */
  | {
      status: string
      catalog?: Readonly<Partial<Record<string, StatusDefinition>>>
      label?: string
      tone?: never
      icon?: never
      definition?: never
      className?: string
    }
  /** Definición ya resuelta (`defineStatus`, `statusFrom`); `label` la cambia («Vence hoy»). */
  | { definition: StatusDefinition; status?: never; catalog?: never; label?: string; tone?: never; icon?: never; className?: string }
  | { status?: never; catalog?: never; definition?: never; label: string; tone: Tone; icon?: LucideIcon | null; className?: string }

export function StatusBadge(props: StatusBadgeProps) {
  const fromCatalog = props.definition ?? (props.status ? (props.catalog ? statusFrom(props.catalog, props.status) : getStatus(props.status)) : undefined)
  const label = props.label ?? fromCatalog?.label ?? props.status ?? ''
  const tone: Tone = props.tone ?? fromCatalog?.tone ?? 'neutral'
  const icon = props.icon !== undefined ? props.icon : (fromCatalog?.icon ?? null)
  return (
    <span className={cx('cj-badge', `cj-badge--${tone}`, props.className)}>
      {icon ? <Icon icon={icon} size="xs" className="cj-badge__icon" /> : <span className="cj-badge__dot" aria-hidden="true" />}
      <span className="cj-badge__label">{label}</span>
    </span>
  )
}
