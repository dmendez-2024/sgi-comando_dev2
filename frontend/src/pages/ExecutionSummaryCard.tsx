import type {ReactNode} from 'react';
import type {LucideIcon} from 'lucide-react';
import './ExecutionSummaryCard.css';

/** Dato de la tarjeta: ícono, etiqueta y valor; con tone el valor va como etiqueta de color (Prioridad, Resultado). */
export type SummaryItem={icon:LucideIcon;label:string;value:ReactNode;tone?:'info'|'success'|'warning'|'danger'|'neutral'};
type Items=(SummaryItem|false|null|undefined)[];

/**
 * Cabecera del detalle de ejecución como en la diapositiva 47: tarjeta con el tipo («Patrulla») y su estado, el nombre, y
 * los datos en dos columnas separadas por una línea (ícono · etiqueta · valor); los textos largos van debajo a ancho completo.
 * Si el panel es angosto, las columnas se apilan.
 */
export function ExecutionSummaryCard({type,typeIcon,title,status,left,right,wide=[]}:{type:string;typeIcon:ReactNode;title:ReactNode;
  status?:ReactNode;left:Items;right:Items;wide?:Items}){
  const column=(items:Items,modifier='')=><dl className={`cj-exec-summary__column${modifier}`}>
    {items.filter((item):item is SummaryItem=>Boolean(item)).map(item=>{const Icon=item.icon;
      return <div key={item.label} className={`cj-exec-summary__row${item.tone?' cj-exec-summary__row--chip':''}`}>
        <dt><Icon size={16} aria-hidden="true"/>{item.label}</dt>
        <dd>{item.tone?<span className={`cj-exec-summary__chip cj-exec-summary__chip--${item.tone}`}>{item.value}</span>:item.value}</dd>
      </div>})}
  </dl>;
  return <section className="cj-exec-summary" aria-label={`Datos de la ejecución · ${type}`}>
    <div className="cj-exec-summary__header">
      <span className="cj-exec-summary__icon" aria-hidden="true">{typeIcon}</span>
      <span className="cj-exec-summary__type">{type}</span>
      {status&&<span className="cj-exec-summary__status">{status}</span>}
    </div>
    <strong className="cj-exec-summary__title">{title}</strong>
    <div className="cj-exec-summary__columns">{column(left)}{column(right)}</div>
    {wide.some(Boolean)&&column(wide,' cj-exec-summary__column--wide')}
  </section>;
}
