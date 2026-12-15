import {useEffect,useId,useRef,useState} from 'react';
import {Check,ChevronDown} from 'lucide-react';
import './PhraseSelect.css';

export type PhraseOption={value:string;label:string;/** Etiqueta corta sobre el texto (p. ej. «No cumple»). */tag?:string;/** Opción de acción (escribir uno personalizado): va separada al final. */action?:boolean};

/**
 * Selector de textos largos (mensajes pregrabados, textos prearmados): la lista se abre del ancho del campo y cada opción
 * ajusta su texto en varias líneas, en vez del desplegable nativo, que se desborda del panel con frases largas.
 */
export default function PhraseSelect({value,options,onChange,ariaLabel,placeholder='Seleccione una opción',disabled=false}:{
  value:string;options:PhraseOption[];onChange:(value:string)=>void;ariaLabel:string;placeholder?:string;disabled?:boolean;
}){
  const [open,setOpen]=useState(false);
  const root=useRef<HTMLDivElement>(null);
  const listId=useId();
  const selected=options.find(option=>option.value===value);
  useEffect(()=>{
    if(!open)return;
    const outside=(event:MouseEvent)=>{if(!root.current?.contains(event.target as Node))setOpen(false)};
    const key=(event:KeyboardEvent)=>{if(event.key==='Escape')setOpen(false)};
    document.addEventListener('mousedown',outside);document.addEventListener('keydown',key);
    return()=>{document.removeEventListener('mousedown',outside);document.removeEventListener('keydown',key)};
  },[open]);
  return <div className="phrase-select" ref={root}>
    <button type="button" className="phrase-select__trigger" aria-haspopup="listbox" aria-expanded={open} aria-controls={listId}
      aria-label={ariaLabel} disabled={disabled} onClick={()=>setOpen(current=>!current)}>
      <span className={selected?'phrase-select__value':'phrase-select__value is-placeholder'}>{selected?.label??placeholder}</span>
      <ChevronDown size={16} aria-hidden="true"/>
    </button>
    {open&&<ul className="phrase-select__list" id={listId} role="listbox" aria-label={ariaLabel}>
      {options.map(option=><li key={option.value} role="presentation" className={option.action?'is-action':undefined}>
        <button type="button" role="option" aria-selected={option.value===value} className="phrase-select__option"
          onClick={()=>{onChange(option.value);setOpen(false)}}>
          <span className="phrase-select__text">{option.tag&&<small>{option.tag}</small>}{option.label}</span>
          {option.value===value&&<Check size={15} aria-hidden="true"/>}
        </button>
      </li>)}
    </ul>}
  </div>;
}
