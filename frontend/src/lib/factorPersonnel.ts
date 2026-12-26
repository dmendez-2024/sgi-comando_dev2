import {hrCertified,type HrPerson,type HrReport} from './humanResources';

/** Estado de una persona del factor hombre: trabajando (relevo ejecutado), excluida por indisponibilidad o asignada. */
export type FactorPersonStatus='WORKING'|'ASSIGNED'|'EXCLUDED';
export type FactorPersonnelItem={employeeId:string;status:FactorPersonStatus;post:string|null};
/** Respuesta de /api/dashboard/human-factor/personnel: mismo conjunto de personas que la tarjeta, en vivo. */
export type FactorPersonnelReport={calculatedAt:string;available:boolean;items:FactorPersonnelItem[]};

export const FACTOR_UTILIZATION_LIMIT=80;
export const FACTOR_STATUS_LABEL:Record<FactorPersonStatus,string>={
  WORKING:'Trabajando',ASSIGNED:'Asignado',EXCLUDED:'Excluido por indisponibilidad'};
export const FACTOR_UNAVAILABILITY_LABEL:Record<string,string>={VACATION:'Vacaciones',MEDICAL_LEAVE:'Permiso médico',PERMISSION:'Permiso'};

export type FactorRow={person:HrPerson;status:FactorPersonStatus;post:string|null;pct:number};
export type FactorRows={rows:FactorRow[];withoutPct:number;missing:number};

/**
 * Personas del factor hombre con % oficial de 56 días menor a 80 %, de menor a mayor. Sin % oficial no se ordenan
 * ni se muestran (se cuentan aparte); una persona sin dato en el corte de Recurso Humano también se cuenta aparte.
 */
export function factorRows(factor:FactorPersonnelReport,people:HrPerson[]):FactorRows{
  const byId=new Map(people.map(person=>[person.id,person]));
  const rows:FactorRow[]=[];
  let withoutPct=0,missing=0;
  for(const item of factor.items){
    const person=byId.get(item.employeeId);
    if(!person){missing++;continue}
    const pct=person.utilization.p56.utilization;
    if(!hrCertified(person.utilization)||pct==null){withoutPct++;continue}
    if(pct>=FACTOR_UTILIZATION_LIMIT)continue;
    rows.push({person,status:item.status,post:item.post,pct});
  }
  rows.sort((a,b)=>a.pct-b.pct||a.person.name.localeCompare(b.person.name,'es'));
  return {rows,withoutPct,missing};
}

const MAX_PAGES=100;
/** Todas las páginas de Recurso Humano del mismo corte (la misma regla que la exportación). */
export async function loadHrPeople(fetchPage:(page:number)=>Promise<HrReport>,sameCut:(report:HrReport)=>void){
  const people:HrPerson[]=[];
  let report:HrReport|null=null;
  for(let page=0;page<MAX_PAGES;page++){
    const result=await fetchPage(page);
    sameCut(result);
    if(!report)report=result;
    people.push(...result.items);
    if(!result.items.length||people.length>=result.total)break;
  }
  return {people,report};
}
