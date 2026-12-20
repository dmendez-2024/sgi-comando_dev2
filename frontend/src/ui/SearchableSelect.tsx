import {useEffect,useId,useMemo,useRef,useState,type KeyboardEvent} from 'react';
import {Check,ChevronDown,Search} from 'lucide-react';
import {Select,type SelectOption} from './Select';

export type SearchableSelectOption=SelectOption;
type Props={
  value:string;
  options:SearchableSelectOption[];
  onChange:(value:string)=>void;
  placeholder?:string;
  searchPlaceholder?:string;
  emptyMessage?:string;
  disabled?:boolean;
  className?:string;
  ariaLabel:string;
  title?:string;
  showSearch?:boolean;
};
const normalize=(value:string)=>value.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLocaleLowerCase('es');

/** Conserva la API existente; las listas sin búsqueda se resuelven con el Select del kit. */
export default function SearchableSelect(props:Props){
  return props.showSearch===false?<Select {...props}/>:<SearchableCombobox {...props}/>;
}

function SearchableCombobox({value,options,onChange,placeholder='Seleccione una opción',searchPlaceholder='Buscar…',
  emptyMessage='Sin coincidencias.',disabled=false,className='',ariaLabel,title}:Props){
  const [open,setOpen]=useState(false);
  const [query,setQuery]=useState('');
  const [activeValue,setActiveValue]=useState<string|null>(null);
  const [alignRight,setAlignRight]=useState(false);
  const [openUp,setOpenUp]=useState(false);
  const rootRef=useRef<HTMLDivElement>(null);
  const searchRef=useRef<HTMLInputElement>(null);
  const triggerRef=useRef<HTMLButtonElement>(null);
  const listId=useId();
  const countId=useId();
  const selected=options.find(option=>option.value===value);
  const filtered=useMemo(()=>{
    const term=normalize(query.trim());
    return term?options.filter(option=>normalize(option.searchText?`${option.label} ${option.searchText}`:option.label).includes(term)):options;
  },[options,query]);
  const enabled=filtered.filter(option=>!option.disabled);
  const active=enabled.find(option=>option.value===activeValue)??enabled[0];
  const optionId=(index:number)=>`${listId}-option-${index}`;
  const activeId=active?optionId(filtered.indexOf(active)):undefined;

  useEffect(()=>{
    if(!open)return;
    const rect=rootRef.current?.getBoundingClientRect();
    if(rect){
      setAlignRight(rect.left+Math.max(rect.width,260)>window.innerWidth-16);
      setOpenUp(rect.bottom+300>window.innerHeight&&rect.top>300);
    }
    searchRef.current?.focus();
    const outside=(event:PointerEvent)=>{
      if(!rootRef.current?.contains(event.target as Node)){setOpen(false);setQuery('')}
    };
    window.addEventListener('pointerdown',outside);
    return()=>window.removeEventListener('pointerdown',outside);
  },[open]);
  useEffect(()=>{if(open&&activeId)document.getElementById(activeId)?.scrollIntoView({block:'nearest'})},[open,activeId]);
  useEffect(()=>{if(disabled){setOpen(false);setQuery('')}},[disabled]);

  const close=(returnFocus=true)=>{setOpen(false);setQuery('');if(returnFocus)triggerRef.current?.focus()};
  const choose=(option:SelectOption)=>{if(disabled||option.disabled)return;onChange(option.value);close()};
  const show=(last=false)=>{
    if(disabled)return;
    const available=options.filter(option=>!option.disabled);
    setActiveValue(available.find(option=>option.value===value)?.value??available[last?available.length-1:0]?.value??null);
    setQuery('');setOpen(true);
  };
  const onKeyDown=(event:KeyboardEvent)=>{
    if(!open||event.nativeEvent.isComposing)return;
    if(event.key==='Escape'){event.preventDefault();event.stopPropagation();close();return}
    if(event.key==='Enter'){event.preventDefault();if(active)choose(active);return}
    if(['ArrowDown','ArrowUp','Home','End'].includes(event.key)){
      event.preventDefault();
      const index=enabled.findIndex(option=>option===active);
      const next=event.key==='Home'?0:event.key==='End'?enabled.length-1:
        Math.max(0,Math.min(enabled.length-1,index+(event.key==='ArrowDown'?1:-1)));
      setActiveValue(enabled[next]?.value??null);
    }
  };

  return <div className={`searchable-select ${open?'open':''} ${disabled?'disabled':''} ${className}`.trim()} ref={rootRef}
    onKeyDown={onKeyDown} onBlur={event=>{if(!event.currentTarget.contains(event.relatedTarget)||event.relatedTarget===triggerRef.current)close(false)}}>
    <button ref={triggerRef} type="button" className="searchable-select-trigger" disabled={disabled} title={title??selected?.label??placeholder}
      role={open?'button':'combobox'} aria-label={ariaLabel} aria-haspopup="listbox" aria-expanded={open} aria-controls={open?listId:undefined}
      onMouseDown={event=>{if(open)event.preventDefault()}}
      onClick={()=>open?close():show()} onKeyDown={event=>{
        if(!open&&['ArrowDown','ArrowUp','Enter',' '].includes(event.key)&&!event.nativeEvent.isComposing){event.preventDefault();show(event.key==='ArrowUp')}
      }}>
      <span className={!selected?'placeholder':''}>{selected?.label??placeholder}</span><ChevronDown size={15} aria-hidden="true"/>
    </button>
    <span id={countId} className="cj-combobox__status" role="status" aria-live="polite" aria-atomic="true">{open?`${filtered.length} ${filtered.length===1?'resultado':'resultados'}.`:''}</span>
    {open&&<div className={`searchable-select-menu ${alignRight?'align-right':''} ${openUp?'open-up':''}`}>
      <div className="searchable-select-search"><Search size={14} aria-hidden="true"/><input ref={searchRef} value={query}
        role="combobox" aria-expanded="true" aria-autocomplete="list" aria-controls={listId} aria-activedescendant={activeId} aria-describedby={countId}
        aria-label={`Buscar en ${ariaLabel.toLocaleLowerCase('es')}`} placeholder={searchPlaceholder}
        onChange={event=>{setQuery(event.target.value);setActiveValue(null)}}/></div>
      <div className="searchable-select-options" id={listId} role="listbox" aria-label={ariaLabel}>
        {filtered.map((option,index)=><button type="button" role="option" id={optionId(index)} tabIndex={-1}
          aria-selected={option.value===value} aria-disabled={option.disabled||undefined} data-active={option===active}
          className={option.value===value?'selected':''} disabled={option.disabled} key={option.value}
          onMouseDown={event=>event.preventDefault()} onClick={()=>choose(option)}>
          <span>{option.label}</span>{option.value===value&&<Check size={14} aria-hidden="true"/>}
        </button>)}
        {!filtered.length&&<div className="searchable-select-empty">{emptyMessage}</div>}
      </div>
    </div>}
  </div>;
}
