/** Relative change, not percentage points. Without a percentage base, the comparison is shown as zero. */
export function dashboardComparison(current:number|null|undefined,previous:number|null|undefined){
  if(current==null||previous==null||!Number.isFinite(current)||!Number.isFinite(previous)||previous<0)return {direction:'unavailable',text:'Sin comparación disponible'} as const;
  if(previous===0)return {direction:'same',text:'— 0%'} as const;
  const change=previous===0?0:(current-previous)*100/previous;
  const rounded=Math.round(Math.abs(change)*10)/10;
  const direction=rounded===0?'same':change>0?'up':'down';
  return {direction,text:`${direction==='up'?'▲':direction==='down'?'▼':'—'} ${rounded.toFixed(1)}%`} as const;
}
