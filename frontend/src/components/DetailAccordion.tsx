import {useId,useState,type ReactNode} from 'react';
import {ChevronDown,type LucideIcon} from 'lucide-react';
import './DetailAccordion.css';

type Props={
  title:string;
  icon:LucideIcon;
  /** Resumen de la cabecera cuando está cerrado: dice si vale la pena abrirlo. */
  summary?:ReactNode;
  /** Controles de la cabecera visibles con el acordeón abierto (no lo abren ni lo cierran). */
  actions?:ReactNode;
  defaultOpen?:boolean;
  /** Modo controlado: el padre decide si está abierto. */
  open?:boolean;
  onToggle?:(open:boolean)=>void;
  className?:string;
  children:ReactNode;
};

/** Tarjeta plegable del detalle de un caso en la Consola. */
export default function DetailAccordion({title,icon:Icon,summary,actions,defaultOpen=false,open:controlled,onToggle,className,children}:Props){
  const [own,setOwn]=useState(defaultOpen);
  const open=controlled??own;
  const panelId=useId();
  const toggle=()=>{const next=!open;if(controlled===undefined)setOwn(next);onToggle?.(next)};

  return <section className={`detail-acc${open?' is-open':''}${className?` ${className}`:''}`} aria-label={title}>
    <div className="detail-acc__head">
      <button type="button" className="detail-acc__toggle" aria-expanded={open} aria-controls={panelId} onClick={toggle}>
        <span className="detail-acc__badge" aria-hidden="true"><Icon size={18}/></span>
        <span className="detail-acc__title">
          <h4>{title}</h4>
          {!open&&summary&&<span className="detail-acc__summary">{summary}</span>}
        </span>
        <ChevronDown size={18} className="detail-acc__chevron" aria-hidden="true"/>
      </button>
      {open&&actions&&<div className="detail-acc__actions">{actions}</div>}
    </div>
    <div id={panelId} className="detail-acc__panel" hidden={!open}>{children}</div>
  </section>;
}
