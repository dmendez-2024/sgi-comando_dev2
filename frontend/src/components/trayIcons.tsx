import type {LucideIcon} from 'lucide-react';
import {categoryTone, typeTone} from './trayTones';
import {
  BellRing, BrushCleaning, Car, Cctv, ClipboardList, Eye, FileText, Info, ShieldAlert, SquarePen, TriangleAlert,
} from 'lucide-react';
import {
  ClipboardAlert, DocumentBriefcase, DoorShield, FenceShield, GearWrench, HouseShield, PatrolRoute, ShieldSiren, StackedBoxes,
} from './trayTaskIcons';

/**
 * Íconos del mapa de Tareas (categoría y tipo), los mismos en la bandeja, el detalle y Reincidencias. Los tipos siguen los íconos
 * de la presentación de Sistemas (diapositivas 5 a 8); los que Lucide no trae están dibujados en trayTaskIcons.ts.
 */
const CATEGORY_ICON: Record<string, LucideIcon> = {
  Consigna: ClipboardList, Hallazgo: Eye, Vulnerabilidad: ShieldAlert, Incidente: TriangleAlert,
};
const TYPE_ICON: Record<string, LucideIcon> = {
  // Consignas
  Relevo: SquarePen, 'Bitácora': FileText, Patrulla: PatrolRoute, 'Consigna ad hoc': Info,
  // Hallazgos
  Orden: StackedBoxes, Limpieza: BrushCleaning, Mantenimiento: GearWrench, Estacionamiento: Car,
  'Componente de seguridad': Cctv, 'Componentes de seguridad': Cctv,
  // Vulnerabilidades
  Acceso: DoorShield, 'Perímetro': FenceShield, Interno: HouseShield,
  // Incidentes
  Servicio: ClipboardAlert, Seguridad: ShieldSiren, Administrativo: DocumentBriefcase, Alarma: BellRing,
};

/** Ícono del mapa: círculo sólido del color de la categoría (colores tomados de la imagen) con el trazo en blanco. */
function Glyph({icon: Icon, tone, size}: {icon?: LucideIcon; tone: string; size: number}) {
  if (!Icon) return null;
  return <span className={`tray-glyph tray-glyph--${tone}`} style={{width: size, height: size}} aria-hidden="true">
    <Icon size={Math.round(size * 0.62)} strokeWidth={2.5}/>
  </span>;
}

export function CategoryIcon({category, size = 18}: {category: string; size?: number}) {
  return <Glyph icon={CATEGORY_ICON[category]} tone={categoryTone(category)} size={size}/>;
}

export function TypeIcon({category, type, size = 18}: {category: string; type: string; size?: number}) {
  return <Glyph icon={TYPE_ICON[type]} tone={typeTone(category, type)} size={size}/>;
}

export const hasCategoryIcon = (category: string) => !!CATEGORY_ICON[category];
