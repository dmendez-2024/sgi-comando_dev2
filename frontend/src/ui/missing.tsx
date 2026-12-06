import type {ReactNode} from 'react';
import './missing.css';

/**
 * Datos que no existen: se muestran con un texto claro y atenuado («Sin Puesto», «Sin asignar», «Sin identificar») en lugar de un
 * «—» suelto, que parece un fallo de carga. Solo cambia lo que se ve; los valores internos (filtros, exportaciones) no se tocan.
 */
export const isMissing=(value?:string|null)=>!value||['—','Sin dato'].includes(value.trim());

export const missingText=(value:string|null|undefined,label:string):ReactNode=>isMissing(value)?<span className="cj-missing">{label}</span>:value;
