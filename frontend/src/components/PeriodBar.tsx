import {useRef, type KeyboardEvent} from 'react';
import {CalendarDays} from 'lucide-react';
import '../ui/ThemeSelect.css';
import './PeriodBar.css';

/**
 * Período rápido de Consola y Consignas (CAJ-STD-UI-001 §5.8 control segmentado): una opción entre pocas que cambia la vista.
 * role="radiogroup" con una sola parada de Tab y flechas, Inicio y Fin. Si los filtros tienen un rango propio, se marca
 * «Personalizado» (no se puede elegir desde aquí; se sale de él eligiendo otra opción).
 */
export type QuickPeriod='OPERATIVE'|'LAST_7'|'LAST_30';
export type Period=QuickPeriod|'CUSTOM';

const OPTIONS:ReadonlyArray<{value:QuickPeriod;label:string}>=[
  {value:'OPERATIVE',label:'Operativa'},{value:'LAST_7',label:'7 días'},{value:'LAST_30',label:'30 días'},
];

type Props={value:Period;onChange:(period:QuickPeriod)=>void;note:string;label?:string};

export default function PeriodBar({value,onChange,note,label='Período de los indicadores y del listado'}:Props){
  const refs=useRef<Array<HTMLButtonElement|null>>([]);
  const active=OPTIONS.findIndex(option=>option.value===value);
  function move(index:number){
    const next=((index%OPTIONS.length)+OPTIONS.length)%OPTIONS.length;
    onChange(OPTIONS[next].value);
    refs.current[next]?.focus();
  }
  function onKeyDown(event:KeyboardEvent<HTMLButtonElement>,index:number){
    if(event.key==='ArrowRight'||event.key==='ArrowDown')move(index+1);
    else if(event.key==='ArrowLeft'||event.key==='ArrowUp')move(index-1);
    else if(event.key==='Home')move(0);
    else if(event.key==='End')move(OPTIONS.length-1);
    else return;
    event.preventDefault();
  }
  return <div className="cj-period-bar">
    <span className="cj-period-bar__label" id="cj-period-bar-label"><CalendarDays size={16} aria-hidden="true"/>Período</span>
    <div className="cj-segmented cj-segmented--sm" role="radiogroup" aria-labelledby="cj-period-bar-label" aria-description={label}>
      {OPTIONS.map((option,index)=><button key={option.value} ref={element=>{refs.current[index]=element}} type="button" role="radio"
        className="cj-segmented__option" aria-checked={index===active}
        tabIndex={index===active||(active<0&&index===0)?0:-1}
        onClick={()=>onChange(option.value)} onKeyDown={event=>onKeyDown(event,index)}>{option.label}</button>)}
      {value==='CUSTOM'&&<span className="cj-segmented__option cj-period-bar__custom" role="radio" aria-checked="true" aria-disabled="true">Personalizado</span>}
    </div>
    <span className="cj-period-bar__note" role="status">{note}</span>
  </div>;
}
