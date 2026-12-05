import {useEffect,useState} from 'react';
import {History,Info,Save,Shuffle,X} from 'lucide-react';
import {api,ApiError,isReadOnly,type PointDrawConfig,type PointDrawHistory} from '../api';

type PostOption={postId:string;postCode:string;postName:string};

function messageOf(error:unknown){
  if(error instanceof ApiError){try{return JSON.parse(error.body).message??error.body}catch{return error.body}}
  return error instanceof Error?error.message:'No se pudo guardar la configuración del sorteo.';
}

/**
 * Sorteo de puestos del punto. Vive en Servicios → Puestos, a nivel de punto (sin días ni turnos).
 * Siempre parte apagado; el sistema no lo activa por sincronización. Guardar aplica desde el próximo día.
 */
export function PointDrawConfigPanel({pointId,posts}:{pointId:string;posts:PostOption[]}){
  const [config,setConfig]=useState<PointDrawConfig|null>(null);
  const [enabled,setEnabled]=useState(false);
  const [selected,setSelected]=useState<string[]>([]);
  const [saving,setSaving]=useState(false);
  const [message,setMessage]=useState('');
  const [error,setError]=useState('');
  const readOnly=isReadOnly();
  const [reasonOpen,setReasonOpen]=useState(false);
  const [reason,setReason]=useState('');
  const [historyOpen,setHistoryOpen]=useState(false);
  const [history,setHistory]=useState<PointDrawHistory[]|null>(null);

  useEffect(()=>{
    let alive=true;
    setMessage('');setError('');
    api.pointDrawConfig(pointId).then(c=>{if(!alive)return;setConfig(c);setEnabled(c.enabled);setSelected(c.postIds.filter(id=>posts.some(p=>p.postId===id)))}).catch(e=>{if(alive)setError(messageOf(e))});
    return()=>{alive=false};
  },[pointId,posts.map(p=>p.postId).join()]);

  const toggle=(postId:string)=>setSelected(current=>current.includes(postId)?current.filter(id=>id!==postId):[...current,postId]);
  const valid=!enabled||selected.length>=2;
  const dirty=!config||config.enabled!==enabled||[...config.postIds].sort().join()!==[...selected].sort().join();

  const flipped=!!config&&config.enabled!==enabled;
  const reasonOk=reason.trim().length>=10;
  function requestSave(){if(flipped){setReason('');setReasonOpen(true)}else void save()}
  async function openHistory(){
    setHistoryOpen(true);setHistory(null);
    try{setHistory(await api.pointDrawHistory(pointId))}catch(e){setHistory([]);setError(messageOf(e))}
  }
  async function save(why?:string){
    setSaving(true);setMessage('');setError('');
    try{
      const saved=await api.savePointDrawConfig(pointId,{enabled,postIds:selected,reason:why});
      setReasonOpen(false);
      setConfig(saved);setSelected(saved.postIds);setEnabled(saved.enabled);
      setMessage(saved.enabled?'Sorteo guardado. Aplica desde el próximo día: cada día se sortean las asignaciones ya hechas una hora antes del primer turno de ese día; el día en curso no se sortea.':'Sorteo desactivado. Los resultados ya aplicados se conservan.');
    }catch(e){setError(messageOf(e))}
    finally{setSaving(false)}
  }

  const count=selected.length;
  return <section className="posts-section posts-draw-config" aria-label="Sorteo de puestos del punto">
    <header>
      <div className="posts-draw-title">
        <span className="posts-list-icon"><Shuffle size={16}/></span>
        <div><strong>Sorteo de puestos del punto</strong>
          <small>Reparto automático de puestos entre los agentes del punto</small></div>
      </div>
      <div className="posts-draw-switch">
        <span className={`posts-config-state ${enabled?'complete':'inactive'}`}>{enabled?'Activo':'Apagado'}</span>
        <label className="posts-draw-toggle">
          <span>Requiere sorteo</span>
          <input type="checkbox" role="switch" checked={enabled} disabled={readOnly||saving} onChange={event=>setEnabled(event.target.checked)}/>
          <i aria-hidden="true"/>
        </label>
      </div>
    </header>
    <div className="posts-draw-body">
      <p className="posts-draw-help"><Info size={14}/>Todos los días, una hora antes del primer turno del día, se sortean los puestos con las asignaciones que el coordinador ya dejó hechas: el horario se queda en el puesto y cambia quién lo cubre; cada agente pasa a otro puesto del punto (nadie queda en el mismo) y se queda en él durante ese día. El día en curso no se sortea.</p>
      {enabled&&<fieldset disabled={readOnly||saving} className="posts-draw-posts">
        <legend>Puestos participantes <em>{count} seleccionado{count===1?'':'s'}</em></legend>
        <div className="posts-draw-chips">
          {posts.map(post=>{const on=selected.includes(post.postId);
            return <label key={post.postId} className={`posts-draw-chip${on?' on':''}`}>
              <input type="checkbox" checked={on} onChange={()=>toggle(post.postId)}/>
              <strong>{post.postCode}</strong><span>{post.postName}</span>
            </label>})}
        </div>
        {!valid&&<small className="posts-draw-warn" role="alert">Selecciona al menos dos puestos.</small>}
      </fieldset>}
      <div className="posts-draw-actions">
        <button type="button" className="ser-action primary" onClick={requestSave} disabled={readOnly||saving||!dirty||!valid}><Save size={14}/>{saving?'Guardando…':'Guardar sorteo'}</button>
        <button type="button" className="ser-action" onClick={()=>void openHistory()}><History size={14}/>Historial</button>
        {config?.enabledAt&&config.enabled&&<small>Activo desde {new Date(config.enabledAt).toLocaleString('es-EC')}</small>}
      </div>
      {message&&<div className="posts-notice" role="status">{message}</div>}
      {error&&<div className="ser-error" role="alert">{error}</div>}
    </div>
    {reasonOpen&&<div className="pdc-backdrop" onMouseDown={e=>{if(e.target===e.currentTarget&&!saving)setReasonOpen(false)}}>
      <section className="pdc-modal" role="dialog" aria-modal="true" aria-labelledby="pdc-reason-title">
        <header><div><h3 id="pdc-reason-title">{enabled?'Activar':'Desactivar'} el sorteo de puestos</h3><span>Queda registrado en el historial con tu usuario y la fecha.</span></div>
          <button type="button" aria-label="Cerrar" disabled={saving} onClick={()=>setReasonOpen(false)}><X size={18}/></button></header>
        <div className="pdc-body">
          <label htmlFor="pdc-reason">¿Por qué {enabled?'activas':'desactivas'} el sorteo en este punto?</label>
          <textarea id="pdc-reason" autoFocus rows={5} maxLength={500} value={reason} onChange={e=>setReason(e.target.value)} placeholder="Escribe la justificación (mínimo 10 caracteres)"/>
          <small>{reason.trim().length}/500</small>
        </div>
        <footer><button type="button" className="ser-action" disabled={saving} onClick={()=>setReasonOpen(false)}>Cancelar</button>
          <button type="button" className="ser-action primary" disabled={saving||!reasonOk} onClick={()=>void save(reason.trim())}>{saving?'Guardando…':enabled?'Activar sorteo':'Desactivar sorteo'}</button></footer>
      </section></div>}
    {historyOpen&&<div className="pdc-backdrop" onMouseDown={e=>{if(e.target===e.currentTarget)setHistoryOpen(false)}}>
      <section className="pdc-modal wide" role="dialog" aria-modal="true" aria-labelledby="pdc-history-title">
        <header><div><h3 id="pdc-history-title">Historial del sorteo</h3><span>Quién lo activó o desactivó en este punto y por qué.</span></div>
          <button type="button" aria-label="Cerrar" onClick={()=>setHistoryOpen(false)}><X size={18}/></button></header>
        <div className="pdc-body">
          {history===null?<p>Cargando historial…</p>:!history.length?<p>Aún no hay cambios registrados.</p>:history.map(h=><article key={h.id} className="pdc-entry">
            <div><span className={`posts-config-state ${h.enabled?'complete':'inactive'}`}>{h.enabled?'Activó':'Desactivó'}</span>
              <strong>{h.changedBy}</strong><small>{new Date(h.changedAt).toLocaleString('es-EC')}{h.enabled?` · ${h.postCount} puestos`:''}</small></div>
            <p>{h.reason}</p></article>)}
        </div>
      </section></div>}
  </section>;
}
