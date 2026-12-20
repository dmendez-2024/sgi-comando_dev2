export type DhoReglamento={id:number;nombre?:string|null;descripcion?:string|null;nivelFalta?:string|null;porcentajeDescuento:number|null};

/**
 * La opción muestra solo el nombre (si no hay, la descripción; si tampoco, el id); la identidad sigue siendo el id de DHO.
 * La descripción queda como texto buscable aunque no se muestre.
 */
export function sanctionReglamentoOption(reglamento:DhoReglamento){
  const nombre=reglamento.nombre?.trim();
  const descripcion=reglamento.descripcion?.trim();
  return {value:String(reglamento.id),label:nombre||descripcion||`Reglamento #${reglamento.id}`,
    searchText:nombre&&descripcion?descripcion:undefined};
}

/** Suma la descripción del reglamento elegido al texto ya escrito, sin borrarlo ni repetirla; respeta el tope del campo. */
export function appendReglamentoDescription(current:string,reglamento:DhoReglamento|undefined,max:number){
  const descripcion=reglamento?.descripcion?.trim();
  if(!descripcion||current.includes(descripcion))return current;
  const base=current.trimEnd();
  return (base?`${base}\n${descripcion}`:descripcion).slice(0,max);
}
