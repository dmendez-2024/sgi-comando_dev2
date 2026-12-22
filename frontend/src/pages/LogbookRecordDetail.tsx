import type {ReactNode} from 'react';
import {ClipboardList, DoorOpen, type LucideIcon} from 'lucide-react';
import {formatDateTime} from '../lib/format';
import './PatrolVisintReview.css';
import './LogbookRecordDetail.css';

/** Tarjeta del detalle con la misma cabecera que «Registro de ejecución» de Consignas: ícono, título y conteo. */
function DetailCard({icon:Icon,title,count,children}:{icon:LucideIcon;title:string;count:string;children:ReactNode}){
  return <section className="cj-patrol-log cj-logbook-card" aria-label={title}>
    <div className="cj-patrol-log__header">
      <span className="cj-patrol-log__header-icon" aria-hidden="true"><Icon size={18}/></span>
      <h4>{title}</h4>
      <span className="cj-patrol-log__count">{count}</span>
    </div>
    {children}
  </section>;
}

/** Campos que el Agente llenó en el ingreso o en la salida: nombre a la izquierda y valor a la derecha. */
export function LogbookFields({title,fields}:{title:string;fields:{fieldId:string;name:string;value:string}[]}){
  return <DetailCard icon={ClipboardList} title={title} count={`${fields.length} ${fields.length===1?'campo':'campos'}`}>
    <dl className="cj-logbook-fields">
      {fields.map(field=><div key={field.fieldId}><dt>{field.name}</dt><dd>{field.value||'—'}</dd></div>)}
    </dl>
  </DetailCard>;
}

/** Ingreso y salida del registro en la línea de tiempo de Consignas (fecha, evento y lugar), del más reciente al más antiguo. */
export function LogbookMovements({events}:{events:{id:string;at:string;title:string;place:string}[]}){
  return <DetailCard icon={DoorOpen} title="Ingreso y salida" count={`${events.length} ${events.length===1?'evento':'eventos'}`}>
    <ol className="cj-patrol-log__list">
      {events.map((event,index)=><li key={event.id} className={`cj-patrol-log__row cj-patrol-log__row--plain${index===0?' cj-patrol-log__row--first':''}${index===events.length-1?' cj-patrol-log__row--last':''}`}>
        <span className="cj-patrol-log__rail" aria-hidden="true"/>
        <div className="cj-patrol-log__event">
          <span className="cj-patrol-log__time">{formatDateTime(event.at)}</span>
          <b className="cj-patrol-log__title">{event.title}</b>
          <span className="cj-patrol-log__detail">{event.place}</span>
        </div>
      </li>)}
    </ol>
  </DetailCard>;
}
