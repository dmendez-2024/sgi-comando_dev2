import {ChevronDown} from 'lucide-react';
import './Selection.css';

export type SelectOption={value:string;label:string;disabled?:boolean;
  /** Texto adicional (no visible) que el buscador de SearchableSelect también considera. */
  searchText?:string};
type Props={
  value:string;
  options:SelectOption[];
  onChange:(value:string)=>void;
  ariaLabel:string;
  placeholder?:string;
  disabled?:boolean;
  className?:string;
  title?:string;
};

/** Lista corta: control nativo con valores y validación del consumidor intactos. */
export function Select({value,options,onChange,ariaLabel,placeholder='Seleccione una opción',disabled=false,className='',title}:Props){
  const selected=options.find(option=>option.value===value);
  return <div className={`searchable-select cj-select ${disabled?'disabled':''} ${className}`.trim()}>
    <select className="searchable-select-trigger cj-select__control" aria-label={ariaLabel} title={title??selected?.label??placeholder}
      value={value} disabled={disabled} onChange={event=>onChange(event.currentTarget.value)}>
      {!selected&&<option value={value} disabled hidden>{placeholder}</option>}
      {options.map(option=><option key={option.value} value={option.value} disabled={option.disabled}>{option.label}</option>)}
    </select>
    <ChevronDown className="cj-select__chevron" size={15} aria-hidden="true"/>
  </div>;
}
