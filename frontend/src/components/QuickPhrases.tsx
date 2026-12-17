import {useCallback,useEffect,useId,useRef,useState} from 'react';
import {Check,ChevronDown,Minus,Plus,Save,Trash2,X} from 'lucide-react';
import {api} from '../api';
import {errorMessage} from '../lib/errors';
import './QuickPhrases.css';

/** Tipos de gestión de la Consola que usan textos prearmados (máximo 5 por tipo; los mensajes al agente, 4). */
export type AgentMessageKind='AGENT_RELIEF'|'AGENT_PATROL'|'AGENT_ACCESS'|'AGENT_ADHOC';
export type QuickPhraseKind='CONFIRM'|'DISMISS'|'PATROL_CONFIRM'|'PATROL_DISMISS'|'PANIC'|'DURESS'|AgentMessageKind;
export const QUICK_PHRASE_LABEL:Record<QuickPhraseKind,string>={
  CONFIRM:'No cumple',DISMISS:'Sí cumple',PATROL_CONFIRM:'Hitos que no cumplen',PATROL_DISMISS:'La ronda sí cumple',
  PANIC:'Botón de pánico',DURESS:'Código de coacción',
  AGENT_RELIEF:'Mensajes · Relevo operativo',AGENT_PATROL:'Mensajes · Patrulla operativa',
  AGENT_ACCESS:'Mensajes · Control de accesos',AGENT_ADHOC:'Mensajes · Consigna ad hoc'
};
export const QUICK_PHRASE_LIMIT=5;
/** COM-03: el agente recibe «uno de cuatro» mensajes pregrabados por tipo de consigna. */
export const AGENT_MESSAGE_LIMIT=4;
export const quickPhraseLimit=(kind:QuickPhraseKind)=>kind.startsWith('AGENT_')?AGENT_MESSAGE_LIMIT:QUICK_PHRASE_LIMIT;
type Phrase={id:string;kind:string;body:string;position:number};

/**
 * Textos prearmados del comentario de revisión. El catálogo es del país: cualquiera que abre esta sección ve las mismas
 * opciones. Un clic reemplaza el comentario y «+» lo suma al final; «Guardar comentario» agrega el texto al catálogo
 * (máximo 5 por tipo) y «Administrar» permite añadir o quitar.
 */
export function QuickPhrases({kind,value,onChange,disabled=false,label=QUICK_PHRASE_LABEL[kind],accordion=false,pick=false,manage=false,onCatalogChange}:{
  kind:QuickPhraseKind;value:string;onChange:(value:string)=>void;disabled?:boolean;label?:string;
  /** Elegir uno solo (mensajes pregrabados): un clic lo marca y otro lo desmarca; sin «+» ni «Guardar comentario». */
  pick?:boolean;
  /** Solo administrar el catálogo (añadir o quitar): los textos no se eligen desde aquí. */
  manage?:boolean;
  /** El catálogo cambió (se añadió o quitó un texto): quien lo muestra en un selector lo vuelve a pedir. */
  onCatalogChange?:()=>void;
  /** Acordeón independiente: el título («… · Ayuda rápida (N)») despliega o pliega la lista; nace plegado y plegar no toca el comentario. */
  accordion?:boolean;
}){
  const [open,setOpen]=useState(false);
  const hidden=accordion&&!open;
  const [phrases,setPhrases]=useState<Phrase[]>([]);
  const [loading,setLoading]=useState(true);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [notice,setNotice]=useState('');
  const [editing,setEditing]=useState(manage);
  const [draft,setDraft]=useState('');
  const listId=useId();
  const alive=useRef(true);
  const current=value.trim();
  const limit=quickPhraseLimit(kind);
  const full=phrases.length>=limit;

  const load=useCallback(async()=>{
    setLoading(true);setError('');
    try{
      const all=await api.quickPhrases();
      if(alive.current)setPhrases(all?.[kind]??[]);
    }catch(e){if(alive.current)setError(errorMessage(e,{fallback:'No se pudieron cargar los textos prearmados.'}))}
    finally{if(alive.current)setLoading(false)}
  },[kind]);

  useEffect(()=>{alive.current=true;void load();return()=>{alive.current=false}},[load]);
  useEffect(()=>{setEditing(manage);setNotice('');setDraft('')},[kind,manage]);

  async function save(text:string){
    if(!text||busy)return;
    if(phrases.some(p=>p.body.toLowerCase()===text.toLowerCase())){setNotice('Ese texto ya está guardado.');return}
    if(full){setNotice(`Máximo ${limit} textos por tipo: quite uno para guardar otro.`);return}
    setBusy(true);setError('');
    try{
      const saved=await api.addQuickPhrase(kind,text);
      setPhrases(prev=>[...prev,saved]);setNotice('Texto guardado.');setDraft('');onCatalogChange?.();
    }catch(e){setError(errorMessage(e,{fallback:'No se pudo guardar el texto prearmado.'}))}
    finally{setBusy(false)}
  }
  async function remove(phrase:Phrase){
    if(busy)return;
    setBusy(true);setError('');
    try{
      await api.removeQuickPhrase(phrase.id);
      setPhrases(prev=>prev.filter(p=>p.id!==phrase.id));setNotice('');onCatalogChange?.();
    }catch(e){setError(errorMessage(e,{fallback:'No se pudo quitar el texto prearmado.'}))}
    finally{setBusy(false)}
  }

  return <div className="quick-phrases">
    <div className="quick-phrases__head">
      {accordion
        ?<button type="button" id={listId} className="quick-phrases__toggle" aria-expanded={open} aria-controls={`${listId}-panel`} onClick={()=>setOpen(!open)}>
          <ChevronDown size={14} className={`quick-phrases__chevron${hidden?' is-closed':''}`} aria-hidden="true"/>{label} · Ayuda rápida <small>{loading?'(…)':`(${phrases.length})`}</small>
        </button>
        :<span id={listId}>{label} <small>{loading?'…':`${phrases.length}/${limit}`}</small></span>}
      {!hidden&&!manage&&<div className="quick-phrases__tools">
        {!disabled&&!pick&&<button type="button" onClick={()=>void save(current)} disabled={!current||busy||full} title="Guardar el comentario escrito como texto prearmado"><Save size={13} aria-hidden="true"/>Guardar comentario</button>}
        <button type="button" aria-expanded={editing} aria-controls={`${listId}-edit`} onClick={()=>{setEditing(!editing);setNotice('')}}>{editing?'Listo':'Administrar'}</button>
      </div>}
    </div>
    {hidden?null:loading
      ?<p className="quick-phrases__empty" role="status">Cargando textos prearmados…</p>
      :phrases.length>0
      ?<ul className="quick-phrases__list" id={`${listId}-panel`} aria-labelledby={listId}>
        {phrases.map(phrase=>{
          /* Resaltado: el texto ya está dentro del comentario (se eligió con un clic o con «+»). */
          const selected=pick?current===phrase.body.trim():current.includes(phrase.body.trim());
          return <li key={phrase.id}>
          <div className={`quick-phrases__item${selected?' is-selected':''}`}>
            <button type="button" className="quick-phrases__use" disabled={disabled||manage} aria-pressed={selected} onClick={()=>{onChange(pick&&selected?'':phrase.body);setNotice('')}} title={phrase.body}>
              {selected&&<Check size={13} className="quick-phrases__check" aria-hidden="true"/>}<span>{phrase.body}</span>
            </button>
            {!disabled&&!pick&&!manage&&(selected
              ?<button type="button" className="quick-phrases__add is-on" aria-label={`Quitar del comentario: ${phrase.body}`} title="Quitar del comentario" onClick={()=>{onChange(current.split(phrase.body.trim()).join(' ').replace(/\s{2,}/g,' ').trim());setNotice('')}}><Minus size={13} aria-hidden="true"/></button>
              :<button type="button" className="quick-phrases__add" aria-label={`Añadir al comentario: ${phrase.body}`} title="Añadir al final del comentario" onClick={()=>{onChange(current?`${current} ${phrase.body}`:phrase.body);setNotice('')}}><Plus size={13} aria-hidden="true"/></button>)}
            {editing&&<button type="button" className="quick-phrases__remove" disabled={busy} aria-label={`Quitar texto prearmado: ${phrase.body}`} onClick={()=>void remove(phrase)}><Trash2 size={13} aria-hidden="true"/></button>}
          </div>
        </li>})}
      </ul>
      :<p className="quick-phrases__empty">Sin textos guardados. Escriba el comentario y use «Guardar comentario» para reutilizarlo.</p>}
    {editing&&!hidden&&<div className="quick-phrases__edit" id={`${listId}-edit`}>
      <input type="text" value={draft} maxLength={300} placeholder="Nuevo texto prearmado" aria-label="Nuevo texto prearmado"
        onChange={event=>{setDraft(event.target.value);setNotice('')}} onKeyDown={event=>{if(event.key==='Enter'){event.preventDefault();void save(draft.trim())}}}/>
      <button type="button" onClick={()=>void save(draft.trim())} disabled={!draft.trim()||busy||full}><Plus size={13} aria-hidden="true"/>Añadir</button>
    </div>}
    {error&&<p className="quick-phrases__notice is-error" role="alert"><X size={12} aria-hidden="true"/>{error}</p>}
    {notice&&<p className="quick-phrases__notice" role="status">{notice==='Texto guardado.'?<Check size={12} aria-hidden="true"/>:<X size={12} aria-hidden="true"/>}{notice}</p>}
  </div>;
}
