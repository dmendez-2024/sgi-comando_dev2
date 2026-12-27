import {utilCertified,type UtilCut,type UtilLevelKey,type UtilStatus} from './utilization';

/** Estado de una persona del factor hombre: trabajando (relevo ejecutado), excluida por indisponibilidad o asignada. */
export type FactorPersonStatus='WORKING'|'ASSIGNED'|'EXCLUDED';

/** Utilización de 56 días del último corte. SIN_CORTE cuando la persona no está en el corte: sin % (nunca 0 %). */
export type FactorTableUtilization={status:UtilStatus;level:UtilLevelKey|null;utilization:number|null;scheduled:number|null;capacity:number|null};
export type FactorTablePerson={employeeId:string;name:string;role:string;company:string;status:FactorPersonStatus;post:string|null;
  utilization:FactorTableUtilization;unavailability:{type:string;startsAt:string;endsAt:string}|null};
/** Respuesta de /api/dashboard/human-factor/table: el mismo personal de la tarjeta, con nombre y % del último corte. */
export type FactorTableReport={available:boolean;utilizationStart:string;end56:string;cut:UtilCut|null;items:FactorTablePerson[]};

export const FACTOR_UTILIZATION_LIMIT=80;
export const FACTOR_STATUS_LABEL:Record<FactorPersonStatus,string>={
  WORKING:'Trabajando',ASSIGNED:'Asignado',EXCLUDED:'Excluido por indisponibilidad'};
export const FACTOR_UNAVAILABILITY_LABEL:Record<string,string>={VACATION:'Vacaciones',MEDICAL_LEAVE:'Permiso médico',PERMISSION:'Permiso'};

export type FactorRow={person:FactorTablePerson;pct:number};
export type FactorRows={rows:FactorRow[];withoutPct:number};

/** Porcentaje oficial de 56 días: calculado o sobreasignado, con capacidad positiva (la misma regla de Recursos Humanos). */
export function factorCertified(u:FactorTableUtilization){
  return utilCertified(u.status,u.utilization)&&u.capacity!=null&&Number.isFinite(u.capacity)&&u.capacity>0
    &&u.utilization!=null&&Number.isFinite(u.utilization)&&u.utilization>=0;
}

/**
 * Personas del factor hombre con % oficial de 56 días menor a 80 %, de menor a mayor. Sin % oficial no se ordenan
 * ni se muestran: se cuentan aparte.
 */
export function factorRows(report:FactorTableReport):FactorRows{
  const rows:FactorRow[]=[];
  let withoutPct=0;
  for(const person of report.items){
    const pct=person.utilization.utilization;
    if(!factorCertified(person.utilization)||pct==null){withoutPct++;continue}
    if(pct>=FACTOR_UTILIZATION_LIMIT)continue;
    rows.push({person,pct});
  }
  rows.sort((a,b)=>a.pct-b.pct||a.person.name.localeCompare(b.person.name,'es'));
  return {rows,withoutPct};
}
