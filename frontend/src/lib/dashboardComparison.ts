/** Relative change, not percentage points. A zero base never produces a fabricated percentage. */
export function dashboardComparison(current:number|null|undefined,previous:number|null|undefined){
  if(current==null||previous==null||!Number.isFinite(current)||!Number.isFinite(previous)||previous<0)return {direction:'unavailable',text:'Sin comparación disponible'} as const;
  if(previous===0&&current!==0)return {direction:current>0?'up':'down',text:`${current>0?'▲':'▼'} Sin base porcentual`} as const;
  const change=previous===0?0:(current-previous)*100/previous;
  const rounded=Math.round(Math.abs(change)*10)/10;
  const direction=rounded===0?'same':change>0?'up':'down';
  return {direction,text:`${direction==='up'?'▲':direction==='down'?'▼':'—'} ${rounded.toFixed(1)}%`} as const;
}
