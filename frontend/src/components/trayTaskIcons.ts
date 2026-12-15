import {createLucideIcon} from 'lucide-react';

/**
 * Íconos nuevos del mapa de Tareas (presentación de Sistemas, diapositivas 5 a 8) que Lucide no trae: se dibujan en la misma
 * grilla de 24×24 y con el mismo trazo que Lucide, así que se usan igual que los demás (círculo de color de .tray-glyph).
 */

/** Patrulla: guardia caminando y ruta hacia un punto de control. */
export const PatrolRoute = createLucideIcon('PatrolRoute', [
  ['circle', {cx: '7', cy: '4', r: '2', key: 'head'}],
  ['path', {d: 'M7.5 8 6 14', key: 'body'}],
  ['path', {d: 'm4 10.5 3.4-2.6 3 2.6', key: 'arms'}],
  ['path', {d: 'M6 14 9 21', key: 'leg-front'}],
  ['path', {d: 'M6 14 3 21', key: 'leg-back'}],
  ['path', {d: 'M17.5 11s3-2.8 3-5a3 3 0 0 0-6 0c0 2.2 3 5 3 5Z', key: 'pin'}],
  ['path', {d: 'M17.5 14v1a2.5 2.5 0 0 1-2.5 2.5h-1.25a1.75 1.75 0 0 0 0 3.5H21', key: 'route'}],
]);

/** Orden: cajas apiladas. */
export const StackedBoxes = createLucideIcon('StackedBoxes', [
  ['rect', {x: '9', y: '2.5', width: '6', height: '5.5', rx: '1', key: 'top'}],
  ['rect', {x: '5.5', y: '9.5', width: '6', height: '5.5', rx: '1', key: 'mid-left'}],
  ['rect', {x: '12.5', y: '9.5', width: '6', height: '5.5', rx: '1', key: 'mid-right'}],
  ['rect', {x: '2', y: '16.5', width: '6', height: '5.5', rx: '1', key: 'bottom-left'}],
  ['rect', {x: '9', y: '16.5', width: '6', height: '5.5', rx: '1', key: 'bottom-mid'}],
  ['rect', {x: '16', y: '16.5', width: '6', height: '5.5', rx: '1', key: 'bottom-right'}],
]);

/** Mantenimiento: engranaje con llave. */
export const GearWrench = createLucideIcon('GearWrench', [
  ['circle', {cx: '12', cy: '12', r: '6.5', key: 'ring'}],
  ['path', {d: 'M12 2v3.5', key: 't1'}], ['path', {d: 'M12 18.5V22', key: 't2'}],
  ['path', {d: 'M2 12h3.5', key: 't3'}], ['path', {d: 'M18.5 12H22', key: 't4'}],
  ['path', {d: 'm4.9 4.9 2.5 2.5', key: 't5'}], ['path', {d: 'm16.6 16.6 2.5 2.5', key: 't6'}],
  ['path', {d: 'm4.9 19.1 2.5-2.5', key: 't7'}], ['path', {d: 'm16.6 7.4 2.5-2.5', key: 't8'}],
  ['path', {d: 'm9.5 14.5 2.6-2.6', key: 'handle'}],
  ['path', {d: 'M12.1 11.9a2.3 2.3 0 0 0 2.8-3.1l-1.3 1.3-1-.3-.3-1 1.3-1.3a2.3 2.3 0 0 0-1.5 4.4', key: 'jaw'}],
]);

/** Escudo con signo de exclamación (como ShieldAlert), de ancho {@code w} y alto {@code h}, con la punta superior en (cx, top). */
const shieldAlert = (cx: number, top: number, w: number, h: number, key: string): [string, Record<string, string>][] => {
  const n = (v: number) => String(Math.round(v * 100) / 100);
  const half = w / 2, bottom = top + h, shoulder = top + h * 0.15, side = top + h * 0.45;
  return [
    ['path', {d: `M${n(cx)} ${n(bottom)}c${n(half * 0.6)} ${n(-h * 0.09)} ${n(half)} ${n(-h * 0.3)} ${n(half)} ${n(-h * 0.55)}`
      + `V${n(shoulder)}L${n(cx)} ${n(top)} ${n(cx - half)} ${n(shoulder)}V${n(side)}`
      + `c0 ${n(h * 0.25)} ${n(half * 0.4)} ${n(h * 0.46)} ${n(half)} ${n(h * 0.55)}Z`, key: `${key}-shield`}],
    ['path', {d: `M${n(cx)} ${n(top + h * 0.3)}v${n(h * 0.27)}`, key: `${key}-bang`}],
    ['path', {d: `M${n(cx)} ${n(top + h * 0.78)}h.01`, key: `${key}-dot`}],
  ];
};

/** Acceso: puerta con escudo de alerta. */
export const DoorShield = createLucideIcon('DoorShield', [
  ['path', {d: 'M13 9V4a1 1 0 0 0-1-1H5a1 1 0 0 0-1 1v17', key: 'door'}],
  ['path', {d: 'M2 21h8', key: 'floor'}],
  ['path', {d: 'M8 12h.01', key: 'knob'}],
  ...shieldAlert(17, 11, 9, 11, 'access'),
]);

/** Perímetro: cerca con alambre de púas y escudo de alerta. */
export const FenceShield = createLucideIcon('FenceShield', [
  ['path', {d: 'M2 5.5c1.2-1.6 2.3 1.6 3.5 0s2.3 1.6 3.5 0 2.3 1.6 3.5 0 2.3 1.6 3.5 0 2.3 1.6 3.5 0', key: 'wire'}],
  ['path', {d: 'M3 8v13', key: 'post-left'}],
  ['path', {d: 'M21 8v13', key: 'post-right'}],
  ['path', {d: 'M3 12h4.5', key: 'rail-1'}], ['path', {d: 'M16.5 12H21', key: 'rail-2'}],
  ['path', {d: 'M3 17h4.5', key: 'rail-3'}], ['path', {d: 'M16.5 17H21', key: 'rail-4'}],
  ...shieldAlert(12, 10, 9, 11.5, 'perimeter'),
]);

/** Interno: casa con escudo de alerta. */
export const HouseShield = createLucideIcon('HouseShield', [
  ['path', {d: 'M2.5 10.5 12 3l9.5 7.5', key: 'roof'}],
  ['path', {d: 'M5 9v12h14V9', key: 'walls'}],
  ...shieldAlert(12, 11, 7, 8.5, 'internal'),
]);

/** Servicio: lista de control con triángulo de alerta. */
export const ClipboardAlert = createLucideIcon('ClipboardAlert', [
  ['rect', {x: '9', y: '2', width: '6', height: '4', rx: '1', key: 'clip'}],
  ['path', {d: 'M15 4h1a2 2 0 0 1 2 2v4', key: 'board-right'}],
  ['path', {d: 'M9 4H8a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h3', key: 'board-left'}],
  ['path', {d: 'm8.5 11 1.2 1.2 2.3-2.3', key: 'check-1'}],
  ['path', {d: 'm8.5 16 1.2 1.2 2.3-2.3', key: 'check-2'}],
  ['path', {d: 'M17.9 13.2a1 1 0 0 0-1.8 0l-4 7.3A1 1 0 0 0 13 22h8a1 1 0 0 0 .9-1.5z', key: 'triangle'}],
  ['path', {d: 'M17 16v2.3', key: 'bang'}],
  ['path', {d: 'M17 20h.01', key: 'dot'}],
]);

/** Seguridad: escudo de alerta y sirena. */
export const ShieldSiren = createLucideIcon('ShieldSiren', [
  ['path', {d: 'M10.5 21C5.8 19.5 3 16 3 11.5V5.5l7.5-3 7.5 3V9', key: 'shield'}],
  ['path', {d: 'M10.5 7.5v4', key: 'bang'}],
  ['path', {d: 'M10.5 14.5h.01', key: 'dot'}],
  ['path', {d: 'M14 22v-4a3.5 3.5 0 0 1 7 0v4', key: 'siren'}],
  ['path', {d: 'M12.5 22h10', key: 'base'}],
  ['path', {d: 'M17.5 11.5v1', key: 'ray-1'}],
  ['path', {d: 'm21.7 13.3-.7.7', key: 'ray-2'}],
  ['path', {d: 'm13.3 13.3.7.7', key: 'ray-3'}],
]);

/** Administrativo: documento y maletín. */
export const DocumentBriefcase = createLucideIcon('DocumentBriefcase', [
  ['path', {d: 'M7.5 19H4a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1h6l4 4v3.5', key: 'doc'}],
  ['path', {d: 'M6.5 7h3', key: 'line-1'}],
  ['path', {d: 'M6.5 11h2', key: 'line-2'}],
  ['rect', {x: '10', y: '13', width: '12', height: '9', rx: '1.5', key: 'case'}],
  ['path', {d: 'M14 13v-1.5a1 1 0 0 1 1-1h2a1 1 0 0 1 1 1V13', key: 'handle'}],
  ['path', {d: 'M16 17.5h.01', key: 'latch'}],
]);
