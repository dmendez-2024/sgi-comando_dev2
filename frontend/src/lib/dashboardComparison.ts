/** Relative change for absolute counts. A zero previous value has no relative percentage base. */
export function dashboardComparison(current:number|null|undefined,previous:number|null|undefined){
  if(current==null||previous==null||!Number.isFinite(current)||!Number.isFinite(previous)||previous<0)return {direction:'unavailable',text:'Sin comparación disponible'} as const;
  if(previous===0){
    const increase=current-previous;
    const direction=increase===0?'same':increase>0?'up':'down';
    return {direction,text:`${direction==='up'?'▲':direction==='down'?'▼':'—'} ${increase>0?'+':''}${Number(increase.toFixed(1)).toLocaleString('es-EC')} · S/D`} as const;
  }
  const change=(current-previous)*100/previous;
  const rounded=Math.round(Math.abs(change)*10)/10;
  const direction=rounded===0?'same':change>0?'up':'down';
  return {direction,text:`${direction==='up'?'▲':direction==='down'?'▼':'—'} ${rounded.toFixed(1)}%`} as const;
}
