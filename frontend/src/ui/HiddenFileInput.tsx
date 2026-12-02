/**
 * Selector de archivo oculto que abre un botón propio de la pantalla (zona de carga,
 * «Adjuntar imágenes»). Mantiene el `<input type="file">` dentro de `ui/` (regla 7) hasta
 * adoptar `FileDrop` del kit, que además valida tipo y tamaño antes de subir (§5.12).
 */
import type { InputHTMLAttributes, Ref } from 'react'

export type HiddenFileInputProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'type' | 'hidden'> & { ref?: Ref<HTMLInputElement> }

export function HiddenFileInput({ ref, ...rest }: HiddenFileInputProps) {
  return <input {...rest} ref={ref} type="file" hidden />
}
