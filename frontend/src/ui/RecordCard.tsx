import type {ReactNode} from 'react';
import type {LucideIcon} from 'lucide-react';
import '../pages/PatrolVisintReview.css';
import './RecordCard.css';

/**
 * Tarjeta de una sección del detalle, con la cabecera del «Registro de ejecución» de Consignas: ícono, título y conteo.
 * Sin título solo pone el marco, para secciones que ya traen el suyo.
 */
export function RecordCard({icon:Icon,title,count,busy,children}:{icon?:LucideIcon;title?:string;count?:string;busy?:boolean;children:ReactNode}){
  return <section className="cj-record-card" aria-label={title} aria-busy={busy}>
    {title&&<div className="cj-patrol-log__header">
      {Icon&&<span className="cj-patrol-log__header-icon" aria-hidden="true"><Icon size={18}/></span>}
      <h4>{title}</h4>
      {count&&<span className="cj-patrol-log__count">{count}</span>}
    </div>}
    {children}
  </section>;
}

export type RecordCardEvent={id:string;meta?:ReactNode;title:ReactNode;detail?:ReactNode};

/** Línea de tiempo en tarjeta (fecha, evento y detalle), unida por la línea verde de Consignas. */
export function RecordCardTimeline({icon,title,items}:{icon:LucideIcon;title:string;items:RecordCardEvent[]}){
  return <RecordCard icon={icon} title={title} count={`${items.length} ${items.length===1?'evento':'eventos'}`}>
    <ol className="cj-record-card__events">
      {items.map((item,index)=><li key={item.id} className={`cj-patrol-log__row cj-patrol-log__row--plain${index===0?' cj-patrol-log__row--first':''}${index===items.length-1?' cj-patrol-log__row--last':''}`}>
        <span className="cj-patrol-log__rail" aria-hidden="true"/>
        <div className="cj-patrol-log__event">
          {item.meta&&<span className="cj-patrol-log__time cj-patrol-log__time--wrap">{item.meta}</span>}
          <b className="cj-patrol-log__title">{item.title}</b>
          {item.detail&&<div className="cj-patrol-log__detail">{item.detail}</div>}
        </div>
      </li>)}
    </ol>
  </RecordCard>;
}

/** Datos de una sección, uno por fila: nombre a la izquierda y valor a la derecha. */
export function RecordCardFields({items}:{items:{id?:string;label:string;value:ReactNode}[]}){
  return <dl className="cj-record-card__fields">
    {items.map(item=><div key={item.id??item.label}><dt>{item.label}</dt><dd>{item.value}</dd></div>)}
  </dl>;
}
