/**
 * Botón del kit (CAJ-STD-UI-001 §5.1), versión reducida para SGI: Comando.
 *
 * Mismo marcado y clases que `Button` del kit (`cj-button`, variantes y tamaños de
 * `Button.css`). Se omiten `ButtonLink`/`TextLink` (requieren react-router, que el
 * proyecto no usa) y el estado `loading` con anuncio (requiere `LiveAnnouncer`);
 * se incorporan cuando se adopten esas dependencias (decisión pendiente, ver
 * docs/UI_UX_PENDIENTES_CAJ_STD_2026-11-24.md).
 */
import type { ButtonHTMLAttributes, ReactNode, Ref } from 'react'
import type { LucideIcon } from 'lucide-react'
import { cx } from './cx'
import { Icon } from './Icon'
import './Button.css'

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger' | 'danger-ghost'
export type ButtonSize = 'sm' | 'md' | 'lg'

export interface ButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'children'> {
  variant?: ButtonVariant
  size?: ButtonSize
  icon?: LucideIcon
  iconEnd?: LucideIcon
  fullWidth?: boolean
  ref?: Ref<HTMLButtonElement>
  children: ReactNode
}

export function Button({ variant = 'secondary', size = 'md', icon, iconEnd, fullWidth = false, type = 'button', className, children, ref, ...rest }: ButtonProps) {
  return (
    <button
      {...rest}
      ref={ref}
      type={type}
      className={cx('cj-button', `cj-button--${variant}`, `cj-button--${size}`, fullWidth && 'cj-button--full', className)}
    >
      <span className="cj-button__stack">
        <span className="cj-button__face">
          {icon ? <Icon icon={icon} size="sm" /> : null}
          <span className="cj-button__label">{children}</span>
          {iconEnd ? <Icon icon={iconEnd} size="sm" /> : null}
        </span>
      </span>
    </button>
  )
}
