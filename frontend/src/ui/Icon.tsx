/**
 * Envoltorio de los íconos de Lucide (§5.21): trazo 1,75, tamaño por token y
 * `aria-hidden` salvo que el ícono tenga significado propio (`label`).
 */
import type { LucideIcon } from 'lucide-react'
import { cx } from './cx'
import './Icon.css'

export type IconSize = 'xs' | 'sm' | 'md' | 'lg' | 'xl'

export interface IconProps {
  icon: LucideIcon
  /** `xs` 14 · `sm` 16 · `md` 20 · `lg` 24 · `xl` 32 px. */
  size?: IconSize
  /** Nombre accesible si el ícono tiene significado y no hay texto al lado. */
  label?: string
  className?: string
}

export function Icon({ icon: Glyph, size = 'sm', label, className }: IconProps) {
  return (
    <Glyph
      className={cx('cj-icon', `cj-icon--${size}`, className)}
      strokeWidth={1.75}
      focusable="false"
      aria-hidden={label ? undefined : true}
      role={label ? 'img' : undefined}
      aria-label={label}
    />
  )
}
