import type {ReactNode} from 'react';
import type {LucideIcon} from 'lucide-react';
import './RecordView.css';

/**
 * Contenido estándar del panel «Ver» (referencia: detalle de Bitácora): resumen con tipo,
 * nombre y estado; datos en dos columnas con ícono; secciones con título y línea de tiempo.
 */
export function RecordView({className = '', children}: {className?: string; children: ReactNode}) {
  return <div className={`bit-global-record${className ? ` ${className}` : ''}`}>{children}</div>;
}

export function RecordSummary({type, typeIcon, typeClassName, title, note, status}: {type?: ReactNode; typeIcon?: ReactNode; typeClassName?: string; title: ReactNode; note?: ReactNode; status?: ReactNode}) {
  return <div className="record-view-summary">
    {type && <span className={typeClassName ? `bit-global-type ${typeClassName}` : 'bit-global-type'}>{typeIcon}{type}</span>}
    <strong>{title}</strong>
    {note && <small className="record-view-title-note">{note}</small>}
    {status}
  </div>;
}

export type RecordFieldItem = {icon: LucideIcon; label: ReactNode; value: ReactNode};

export function RecordFields({items}: {items: (RecordFieldItem | false | null | undefined)[]}) {
  return <dl className="bit-global-detail-list record-view-details">
    {items.filter((item): item is RecordFieldItem => Boolean(item)).map((item, index) => {
      const Icon = item.icon;
      return <div key={index}><dt><Icon size={15} aria-hidden="true"/>{item.label}</dt><dd>{item.value}</dd></div>;
    })}
  </dl>;
}

export function RecordSection({title, children}: {title: ReactNode; children: ReactNode}) {
  return <div className="bit-global-timeline record-view-timeline"><h4>{title}</h4>{children}</div>;
}

/** Texto largo de solo lectura dentro de una sección (descripción, comentario). */
export function RecordText({children, empty = false}: {children: ReactNode; empty?: boolean}) {
  return <p className={`record-view-text${empty ? ' empty' : ''}`}>{children}</p>;
}

export type RecordTimelineItem = {id: string; title: ReactNode; meta?: ReactNode; detail?: ReactNode; tone?: string};

export function RecordTimeline({title, items}: {title: ReactNode; items: RecordTimelineItem[]}) {
  return <RecordSection title={title}>
    {items.map(item => <article key={item.id}>
      <i className={item.tone || undefined}/>
      <div>{item.meta && <span>{item.meta}</span>}<strong>{item.title}</strong>{item.detail && <small>{item.detail}</small>}</div>
    </article>)}
  </RecordSection>;
}
