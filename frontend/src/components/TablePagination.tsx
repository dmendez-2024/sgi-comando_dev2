import {ChevronLeft,ChevronRight} from 'lucide-react';
import {Select} from '../ui/Select';
import {PAGE_SIZE,PAGE_SIZES,pageRange,pageNumbers} from '../ui/pagination';
import '../ui/Pagination.css';
export {PAGE_SIZE,pageSlice} from '../ui/pagination';

type Props={total:number;page:number;onChange:(page:number)=>void;size:number;/** Sin esta función el tamaño es fijo y no se muestra «Filas por página». */onSizeChange?:(size:number)=>void;loading?:boolean};
export default function TablePagination({total,page,onChange,size=PAGE_SIZE,onSizeChange,loading=false}:Props){
  const {current,pages,from,to}=pageRange(total,page,size);
  if(!total)return null;
  return <footer className="table-pagination cj-pagination" aria-busy={loading}>
    <span className="cj-pagination__range" role="status" aria-live="polite" aria-atomic="true">{loading?'Cargando resultados…':`${from}–${to} de ${total} resultados`}</span>
    {onSizeChange&&<div className="cj-pagination__settings"><span>Filas por página</span><Select ariaLabel="Filas por página" value={String(size)} disabled={loading}
      options={PAGE_SIZES.map(value=>({value:String(value),label:String(value)}))} onChange={value=>onSizeChange(Number(value))}/></div>}
    {pages>1&&<nav className="cj-pagination__pages" aria-label="Paginación">
      <button type="button" aria-label="Página anterior" disabled={loading||current===0} onClick={()=>onChange(current-1)}><ChevronLeft size={16} aria-hidden="true"/></button>
      {pageNumbers(current,pages).map((number,index)=>number===null?<span key={`gap-${index}`} aria-hidden="true">…</span>:
        <button key={number} type="button" aria-label={`Página ${number+1}`} aria-current={number===current?'page':undefined} disabled={loading}
          onClick={()=>{if(number!==current)onChange(number)}}>{number+1}</button>)}
      <button type="button" aria-label="Página siguiente" disabled={loading||current>=pages-1} onClick={()=>onChange(current+1)}><ChevronRight size={16} aria-hidden="true"/></button>
    </nav>}
  </footer>;
}
