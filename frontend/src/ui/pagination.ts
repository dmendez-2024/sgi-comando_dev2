export const PAGE_SIZE=20;
export const PAGE_SIZES=[20,50,100] as const;

export function pageRange(total:number,page:number,size=PAGE_SIZE){
  const count=Number.isFinite(total)?Math.max(0,Math.trunc(total)):0;
  const safeSize=Number.isFinite(size)&&size>=1?Math.trunc(size):PAGE_SIZE;
  const pages=Math.max(1,Math.ceil(count/safeSize));
  const current=Math.max(0,Math.min(Number.isFinite(page)?Math.trunc(page):0,pages-1));
  return {current,pages,size:safeSize,from:count?current*safeSize+1:0,to:Math.min((current+1)*safeSize,count)};
}

export function pageSlice<T>(rows:T[],page:number,size=PAGE_SIZE){
  const range=pageRange(rows.length,page,size);
  return {...range,items:rows.slice(range.current*range.size,(range.current+1)*range.size)};
}

/** Índices desde cero; null representa un tramo omitido. */
export function pageNumbers(current:number,pages:number):(number|null)[]{
  if(pages<=7)return Array.from({length:pages},(_,index)=>index);
  const visible=[...new Set([0,current-1,current,current+1,pages-1].filter(page=>page>=0&&page<pages))].sort((a,b)=>a-b);
  const result:(number|null)[]=[];
  visible.forEach((page,index)=>{if(index&&page-visible[index-1]>1)result.push(null);result.push(page)});
  return result;
}
