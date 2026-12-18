export type DhoReglamento={id:number;nombre?:string|null;descripcion?:string|null;nivelFalta?:string|null;porcentajeDescuento:number|null};

/** Texto visible y buscable del reglamento; la identidad sigue siendo el id de DHO. */
export function sanctionReglamentoOption(reglamento:DhoReglamento){
  const details=[reglamento.nombre?.trim(),reglamento.descripcion?.trim()].filter(Boolean);
  const severity=[reglamento.nivelFalta?.trim(),reglamento.porcentajeDescuento!=null?`(${reglamento.porcentajeDescuento}%)`:''].filter(Boolean).join(' ');
  if(!details.length)details.push(`Reglamento #${reglamento.id}`);
  return {value:String(reglamento.id),label:[...details,severity].filter(Boolean).join(' · ')};
}
