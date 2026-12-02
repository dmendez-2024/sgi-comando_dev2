/**
 * Pestañas (§5.8): `role="tablist"`, flechas izquierda/derecha (y Inicio/Fin) para
 * moverse; la pestaña enfocada se activa. Contador opcional en badge neutro con una coma
 * oculta para el lector («Programados, 12»).
 */
import { useId, useRef, type KeyboardEvent, type ReactNode } from 'react'
import { cx } from './cx'
import './Tabs.css'

export interface TabItem<V extends string = string> {
  value: V
  label: string
  count?: number
  /** Ícono opcional antes del texto. */
  icon?: ReactNode
}

export interface TabsProps<V extends string = string> {
  /** Nombre accesible de la lista de pestañas. */
  label: string
  items: ReadonlyArray<TabItem<V>>
  value: V
  onChange: (value: V) => void
  /** Contenido de la pestaña activa. */
  children?: ReactNode
  /** Formato del contador (por defecto, entero con `String`). */
  formatCount?: (count: number) => string
  className?: string
}

export function Tabs<V extends string = string>({ label, items, value, onChange, children, formatCount = String, className }: TabsProps<V>) {
  const base = useId()
  const refs = useRef<Array<HTMLButtonElement | null>>([])
  const activeIndex = Math.max(
    0,
    items.findIndex((item) => item.value === value),
  )

  function move(index: number) {
    const count = items.length
    const next = ((index % count) + count) % count
    const item = items[next]
    if (!item) return
    onChange(item.value)
    refs.current[next]?.focus()
  }

  function onKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    if (event.key === 'ArrowRight') move(index + 1)
    else if (event.key === 'ArrowLeft') move(index - 1)
    else if (event.key === 'Home') move(0)
    else if (event.key === 'End') move(items.length - 1)
    else return
    event.preventDefault()
  }

  const tabId = (i: number) => `${base}-tab-${i}`
  const panelId = `${base}-panel`

  return (
    <div className={cx('cj-tabs', className)}>
      <div className="cj-tabs__list" role="tablist" aria-label={label}>
        {items.map((item, i) => {
          const selected = i === activeIndex
          return (
            <button
              key={item.value}
              ref={(el) => {
                refs.current[i] = el
              }}
              id={tabId(i)}
              type="button"
              role="tab"
              className="cj-tabs__tab"
              aria-selected={selected}
              aria-controls={panelId}
              tabIndex={selected ? 0 : -1}
              onClick={() => onChange(item.value)}
              onKeyDown={(event) => onKeyDown(event, i)}
            >
              {item.icon ? <span className="cj-tabs__icon" aria-hidden="true">{item.icon}</span> : null}
              <span className="cj-tabs__label">{item.label}</span>
              {item.count !== undefined ? (
                <>
                  <span className="cj-visually-hidden">, </span>
                  <span className="cj-tabs__count">{formatCount(item.count)}</span>
                </>
              ) : null}
            </button>
          )
        })}
      </div>
      {children !== undefined ? (
        <div id={panelId} role="tabpanel" aria-labelledby={tabId(activeIndex)} className="cj-tabs__panel">
          {children}
        </div>
      ) : null}
    </div>
  )
}
