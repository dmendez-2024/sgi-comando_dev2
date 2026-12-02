import type { ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { getLayersRoot } from './layers'

/** Monta su contenido en `#cj-layers`, hermano de `#root` (§3.9). */
export function Portal({ children }: { children: ReactNode }) {
  return createPortal(children, getLayersRoot())
}
