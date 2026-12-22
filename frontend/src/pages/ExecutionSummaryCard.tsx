import type {ReactNode} from 'react';
import type {LucideIcon} from 'lucide-react';
import './ExecutionSummaryCard.css';

/** Dato de la tarjeta: ícono, etiqueta y valor; con tone el valor va como etiqueta de color (Prioridad, Resultado). */
export type SummaryItem={icon:LucideIcon;label:string;value:ReactNode;tone?:'info'|'success'|'warning'|'danger'|'neutral'};
type Items=(SummaryItem|false|null|undefined)[];

const present=(items:Items)=>items.filter((item):item is SummaryItem=>Boolean(item));

function Field({item,side}:{item:SummaryItem|undefined;side:'left'|'right'}){
  if(!item)return <div className="cj-exec-summary__field" aria-hidden="true"><span className={`cj-exec-summary__label cj-exec-summary__label--${side}`}/><span className={`cj-exec-summary__value cj-exec-summary__value--${side}`}/></div>;
  const Icon=item.icon;
  return <dl className="cj-exec-summary__field">
    <dt className={`cj-exec-summary__label cj-exec-summary__label--${side}${item.tone?' cj-exec-summary__label--chip':''}`}><Icon size={16} aria-hidden="true"/>{item.label}</dt>
    <dd className={`cj-exec-summary__value cj-exec-summary__value--${side}`}>
      {item.tone?<span className={`cj-exec-summary__chip cj-exec-summary__chip--${item.tone}`}>{item.value}</span>:item.value}</dd>
  </dl>;
}

/**
 * Cabecera del detalle de ejecución como en la diapositiva 47: tarjeta con el tipo («Patrulla») y su estado, el nombre, y
 * los datos en dos columnas separadas por una línea. Las filas de ambas columnas van a la misma altura (Cliente frente a
 * Compañía, Inicio frente a Fin, Prioridad frente a Resultado). Los textos largos van debajo, tras una línea punteada, con
 * la etiqueta encima y el valor alineado al texto de la etiqueta.
 */
export function ExecutionSummaryCard({label='Datos de la ejecución',type,typeIcon,title,status,left,right,wide=[]}:{label?:string;type:string;typeIcon:ReactNode;title:ReactNode;
  status?:ReactNode;left:Items;right:Items;wide?:Items}){
  const l=present(left),r=present(right),w=present(wide);
  const rows=Array.from({length:Math.max(l.length,r.length)},(_,index)=>index);
  return <section className="cj-exec-summary" aria-label={`${label} · ${type}`}>
    <div className="cj-exec-summary__header">
      <span className="cj-exec-summary__icon" aria-hidden="true">{typeIcon}</span>
      <span className="cj-exec-summary__type">{type}</span>
      {status&&<span className="cj-exec-summary__status">{status}</span>}
    </div>
    <strong className="cj-exec-summary__title">{title}</strong>
    <div className="cj-exec-summary__grid">
      {rows.map(index=><div key={index} className="cj-exec-summary__pair">
        <Field item={l[index]} side="left"/><Field item={r[index]} side="right"/>
      </div>)}
    </div>
    {w.length>0&&<dl className="cj-exec-summary__wide">
      {w.map(item=>{const Icon=item.icon;
        return <div key={item.label} className="cj-exec-summary__wide-row">
          <dt><Icon size={16} aria-hidden="true"/>{item.label}</dt>
          <dd>{item.tone?<span className={`cj-exec-summary__chip cj-exec-summary__chip--${item.tone}`}>{item.value}</span>:item.value}</dd>
        </div>})}
    </dl>}
  </section>;
}
