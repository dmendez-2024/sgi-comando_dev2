import {ArrowRight} from 'lucide-react';

/**
 * Flecha de una ruta dentro de un texto («Servicios → Consignas → Alcance»). STD §15.2 regla 8: las flechas son
 * íconos de lucide, no caracteres. Es decorativa: el texto que la rodea ya nombra cada paso.
 */
export default function PathArrow(){
  return <ArrowRight className="cj-path-arrow" size={12} aria-hidden="true" focusable="false"/>;
}
