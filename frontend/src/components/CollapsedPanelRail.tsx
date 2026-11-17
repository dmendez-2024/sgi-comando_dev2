import type {ReactNode} from 'react';
import {ChevronRight} from 'lucide-react';

/**
 * Riel que reemplaza a un panel lateral contraído (Categorías de tareas / Tareas OBSINT).
 * En escritorio se muestra como una franja vertical; en móvil como una barra de acordeón.
 * Todo el riel es clicable para volver a expandir el panel.
 */
export default function CollapsedPanelRail({label,detail,icon,controls,onExpand}:{label:string;detail?:string;icon:ReactNode;controls:string;onExpand:()=>void}){
  return <button type="button" className="obs-collapsed-rail" aria-expanded={false} aria-controls={controls} aria-label={`Expandir panel ${label}${detail?` (${detail})`:''}`} title={`Expandir ${label}`} onClick={onExpand}>
    <span className="obs-rail-chevron"><ChevronRight size={16}/></span>
    <span className="obs-rail-icon">{icon}</span>
    <span className="obs-rail-label">{label}</span>
    {detail&&<span className="obs-rail-chip">{detail}</span>}
  </button>;
}
