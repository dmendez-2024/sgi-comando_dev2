import type {LucideIcon} from 'lucide-react';
import {categoryTone, typeTone} from './trayTones';
import {
  BellRing, BriefcaseBusiness, Brush, Car, Cctv, ClipboardList, DoorClosed, DoorOpen, Eye, Fence, FileText, House, Info,
  Settings, ShieldAlert, Siren, SquarePen, TriangleAlert, Users, Wrench,
} from 'lucide-react';

/** Íconos del mapa de Tareas (categoría y tipo), los mismos en la bandeja, el detalle y Reincidencias. */
const CATEGORY_ICON: Record<string, LucideIcon> = {
  Consigna: ClipboardList, Hallazgo: Eye, Vulnerabilidad: ShieldAlert, Incidente: TriangleAlert,
};
const TYPE_ICON: Record<string, LucideIcon> = {
  // Consignas
  Relevo: SquarePen, 'Bitácora': FileText, Patrulla: Users, 'Consigna ad hoc': Info,
  // Hallazgos
  Orden: DoorClosed, Limpieza: Brush, Mantenimiento: Settings, Estacionamiento: Car,
  'Componente de seguridad': Cctv, 'Componentes de seguridad': Cctv,
  // Vulnerabilidades
  Acceso: DoorOpen, 'Perímetro': Fence, Interno: House,
  // Incidentes
  Servicio: Wrench, Seguridad: Siren, Administrativo: BriefcaseBusiness, Alarma: BellRing,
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
