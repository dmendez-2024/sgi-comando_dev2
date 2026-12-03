import {useEffect,useState} from 'react';
import {api,ApiError,isReadOnly,type PointDrawConfig} from '../api';

type PostOption={postId:string;postCode:string;postName:string};

function messageOf(error:unknown){
  if(error instanceof ApiError){try{return JSON.parse(error.body).message??error.body}catch{return error.body}}
  return error instanceof Error?error.message:'No se pudo guardar la configuración del sorteo.';
}

/**
 * Sorteo de puestos del punto. Vive en Servicios → Puestos, a nivel de punto (sin días ni turnos).
 * Siempre parte apagado; el sistema no lo activa por sincronización. Guardar aplica desde los siguientes relevos.
 */
export function PointDrawConfigPanel({pointId,posts}:{pointId:string;posts:PostOption[]}){
  const [config,setConfig]=useState<PointDrawConfig|null>(null);
  const [enabled,setEnabled]=useState(false);
  const [selected,setSelected]=useState<string[]>([]);
  const [saving,setSaving]=useState(false);
  const [message,setMessage]=useState('');
  const [error,setError]=useState('');
  const readOnly=isReadOnly();

  useEffect(()=>{
    let alive=true;
    setMessage('');setError('');
    api.pointDrawConfig(pointId).then(c=>{if(!alive)return;setConfig(c);setEnabled(c.enabled);setSelected(c.postIds)}).catch(e=>{if(alive)setError(messageOf(e))});
    return()=>{alive=false};
  },[pointId]);

  const toggle=(postId:string)=>setSelected(current=>current.includes(postId)?current.filter(id=>id!==postId):[...current,postId]);
  const valid=!enabled||selected.length>=2;
  const dirty=!config||config.enabled!==enabled||[...config.postIds].sort().join()!==[...selected].sort().join();

  async function save(){
    setSaving(true);setMessage('');setError('');
    try{
      const saved=await api.savePointDrawConfig(pointId,{enabled,postIds:selected});
      setConfig(saved);setSelected(saved.postIds);setEnabled(saved.enabled);
      setMessage(saved.enabled?'Sorteo guardado. Aplica desde los siguientes relevos; el turno en curso no se sortea.':'Sorteo desactivado. Los resultados ya aplicados se conservan.');
    }catch(e){setError(messageOf(e))}
    finally{setSaving(false)}
  }

  return <section className="panel posts-draw-config" aria-label="Sorteo de puestos del punto">
    <header style={{display:'flex',justifyContent:'space-between',alignItems:'center',gap:12}}>
      <div><h3 style={{margin:0}}>Sorteo de puestos del punto</h3>
        <small>Define si la asignación de agentes a los puestos de este punto se realiza mediante sorteo automático antes de cada relevo.</small></div>
      <label style={{display:'flex',alignItems:'center',gap:8}}>
        <span>Requiere sorteo</span>
        <input type="checkbox" role="switch" checked={enabled} disabled={readOnly||saving} onChange={event=>setEnabled(event.target.checked)}/>
      </label>
    </header>
    {enabled&&<fieldset disabled={readOnly||saving} style={{border:0,padding:0,marginTop:12}}>
      <legend>Puestos participantes</legend>
      <div style={{display:'flex',flexWrap:'wrap',gap:8}}>
        {posts.map(post=><label key={post.postId} style={{display:'flex',alignItems:'center',gap:6}}>
          <input type="checkbox" checked={selected.includes(post.postId)} onChange={()=>toggle(post.postId)}/>
          <span>{post.postCode} · {post.postName}</span>
        </label>)}
      </div>
      {!valid&&<small role="alert">Selecciona al menos dos puestos.</small>}
    </fieldset>}
    <div style={{display:'flex',alignItems:'center',gap:12,marginTop:12}}>
      <button type="button" onClick={()=>void save()} disabled={readOnly||saving||!dirty||!valid}>{saving?'Guardando…':'Guardar sorteo'}</button>
      {config?.enabledAt&&config.enabled&&<small>Activo desde {new Date(config.enabledAt).toLocaleString('es-EC')}</small>}
    </div>
    {message&&<div className="posts-notice" role="status">{message}</div>}
    {error&&<div className="ser-error" role="alert">{error}</div>}
  </section>;
}
