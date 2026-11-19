import {useEffect, useState, type RefObject} from 'react';

/**
 * Distancia (px) de un elemento al inicio del documento, para que un área de trabajo ocupe el resto del viewport con
 * `height: calc(100dvh - <top> - var(--cj-page-pad))` y sus listas desplacen dentro (sin scroll de la página).
 * Se recalcula al cambiar el tamaño de la ventana o el zoom, y cuando cambia de alto algo que está encima (avisos,
 * filtros, indicadores): por eso observa los ancestros y sus hermanos previos. El desplazamiento lo hace <body>, no
 * window, así que se suma el scroll de cada contenedor. `enabled` vuelve a medir cuando el elemento aparece tarde
 * (por ejemplo, después de una carga).
 */
export function useViewportTop(ref: RefObject<HTMLElement | null>, enabled = true) {
  const [top, setTop] = useState(0);
  useEffect(() => {
    if (!enabled) return;
    const measure = () => {
      const el = ref.current;
      if (!el) return;
      let value = el.getBoundingClientRect().top + window.scrollY;
      for (let n = el.parentElement; n; n = n.parentElement) value += n.scrollTop;
      setTop(Math.round(value));
    };
    measure();
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(measure);
    if (observer) {
      for (let n: Element | null = ref.current; n && n !== document.body; n = n.parentElement) {
        if (n !== ref.current) observer.observe(n);
        for (let s = n.previousElementSibling; s; s = s.previousElementSibling) observer.observe(s);
      }
    }
    window.addEventListener('resize', measure);
    return () => { observer?.disconnect(); window.removeEventListener('resize', measure); };
  }, [ref, enabled]);
  return top;
}
