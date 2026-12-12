/** Colores por categoría (mapa de Tareas): Consignas azul, Hallazgos turquesa, Vulnerabilidades amarillo, Incidentes naranja. */
export type TrayTone = 'consigna' | 'hallazgo' | 'vulnerabilidad' | 'incidente' | 'neutral';
/** Tipos que pertenecen a la familia Consignas aunque la bandeja los agrupe bajo Incidente. */
const CONSIGNA_FAMILY = new Set(['Relevo', 'Bitácora', 'Patrulla', 'Consigna ad hoc']);
export const categoryTone = (category: string): TrayTone =>
  category === 'Consigna' ? 'consigna' : category === 'Incidente' ? 'incidente' : category === 'Hallazgo' ? 'hallazgo' : category === 'Vulnerabilidad' ? 'vulnerabilidad' : 'neutral';
export const typeTone = (category: string, type: string): TrayTone => CONSIGNA_FAMILY.has(type) ? 'consigna' : categoryTone(category);
