import {useEffect,useId,useRef,useState,type ReactNode} from 'react';
import {createPortal} from 'react-dom';
import {ChevronRight,History,Info,Plus,Search,Shuffle} from 'lucide-react';
import {api,ApiError,isReadOnly,type DrawGroup,type DrawGroupHistory,type DrawRun,type DrawShift,type EligibleDrawPoint,type EligibleDrawPost} from '../api';
import {omissionReason,runReason} from '../lib/drawReasons';
import {dateFormatter,formatDateTime} from '../lib/format';
import TablePagination,{pageSlice} from '../components/TablePagination';
import {Button} from '../ui/Button';
import {useConfirm} from '../ui/ConfirmDialog';
import DataTable from '../ui/DataTable';
import FeedbackNotice from '../ui/FeedbackNotice';
import {Checkbox,Textarea,TextInput} from '../ui/Field';
import {StatusBadge} from '../ui/StatusBadge';
import {useModal} from '../ui/useModal';
import '../ui/Dialog.css';
import './PointDrawConfigPanel.css';

type Draft={group:DrawGroup|null;name:string;postIds:string[]};
type View={kind:'edit'|'review';draft:Draft;group?:undefined}|{kind:'detail'|'history'|'toggle';group:DrawGroup;draft?:undefined};

const NAME_MAX=120,REASON_MIN=10,ROWS=5;
const NEXT_DAY='El cambio aplica desde el siguiente día operativo: si el primer turno de hoy del grupo ya empezó, desde mañana. Las asignaciones y los sorteos ya realizados no se modifican.';
const HISTORY_LABEL:Record<DrawGroupHistory['action'],string>={CREATED:'Creación',UPDATED:'Edición',ENABLED:'Activación',DISABLED:'Desactivación',MIGRATED:'Migración'};

const messageOf=(error:unknown)=>{
  const fallback='No se pudo completar la operación. Intenta de nuevo.';
  if(!(error instanceof ApiError))return error instanceof Error?error.message:fallback;
  let message:unknown;
  try{message=JSON.parse(error.body).message}catch{/* la respuesta no es JSON */}
  return typeof message==='string'&&message?message:error.status===403?'Tu usuario no puede ver o modificar los sorteos de esta Compañía.':fallback;
};
const when=(iso:string)=>formatDateTime(iso,{keepTimeTogether:false});
const SHIFT_DAY=dateFormatter('es-EC',{weekday:'short',day:'2-digit',month:'short',hour:'2-digit',minute:'2-digit',hour12:false,timeZone:'America/Guayaquil'});
const shiftDay=(iso:string)=>SHIFT_DAY.format(new Date(iso));
const plural=(n:number,one:string,many:string)=>`${n} ${n===1?one:many}`;
const scopeOf=(points:number,posts:number)=>`${plural(points,'punto','puntos')} · ${plural(posts,'puesto','puestos')}`;
const idsOf=(group:DrawGroup)=>group.points.flatMap(p=>p.posts.map(x=>x.postId));
const shiftsText=(shifts:DrawShift[])=>shifts.length?shifts.map(s=>`${s.name} (${s.code})`).join(', '):'sin turnos';
/** Misma regla que valida el servidor: comparten código de turno en al menos un día de la semana. */
const withoutMatch=<T extends {postId:string;active:boolean;shifts:DrawShift[]}>(posts:T[])=>{
  const usable=posts.filter(p=>p.active);
  return usable.filter(p=>!usable.some(q=>q.postId!==p.postId&&q.shifts.some(a=>p.shifts.some(b=>a.code===b.code&&(a.dayMask&b.dayMask)!==0))));
};
/** Los activos primero; dentro de cada estado, el orden de creación que envía el servidor. */
const activeFirst=(groups:DrawGroup[])=>[...groups.filter(g=>g.enabled),...groups.filter(g=>!g.enabled)];
const draftOf=(group:DrawGroup|null):Draft=>({group,name:group?.name??'',postIds:group?idsOf(group):[]});

function StateBadge({enabled}:{enabled:boolean}){return <StatusBadge label={enabled?'Activo':'Inactivo'} tone={enabled?'success':'neutral'}/>}

/** Un solo diálogo que cambia de contenido: el foco vuelve al botón que lo abrió al cerrar. */
function DrawDialog({title,subtitle,narrow,busy,onClose,footer,children}:{title:string;subtitle:string;narrow?:boolean;busy?:boolean;onClose:()=>void;footer:ReactNode;children:ReactNode}){
  const id=useId();
  const dialog=useRef<HTMLDivElement>(null),heading=useRef<HTMLHeadingElement>(null);
  useModal(dialog,heading,()=>{if(!busy)onClose()});
  useEffect(()=>{heading.current?.focus()},[title]);
  return createPortal(<div className="cj-dialog__layer">
    <div className="cj-dialog__backdrop" data-cj-modal-backdrop="" data-state="open"/>
    <div ref={dialog} className={`cj-dialog cj-draw-dialog${narrow?' cj-draw-dialog--md':''}`} data-state="open" role="dialog" aria-modal="true" aria-labelledby={id} aria-busy={busy||undefined}>
      <div className="cj-dialog__header"><div><h2 id={id} ref={heading} tabIndex={-1} className="cj-dialog__title">{title}</h2><p>{subtitle}</p></div></div>
      <div className="cj-dialog__body">{children}</div>
      <div className="cj-dialog__footer">{footer}</div>
    </div>
  </div>,document.getElementById('cj-layers')??document.body);
}

/**
 * Sorteos de puestos que incluyen al punto. Vive en Servicios → Puestos. Cada sorteo es un grupo con nombre de puestos de uno o
 * varios puntos del mismo cliente, compartido por todos ellos. Aquí solo se configura: el sorteo lo ejecuta el sistema.
 */
export function PointDrawConfigPanel({pointId,pointName,clientName,refreshing}:{pointId:string;pointName:string;clientName:string;refreshing:boolean}){
  const [groups,setGroups]=useState<DrawGroup[]|null>(null);
  const [withoutPosts,setWithoutPosts]=useState<DrawGroup[]>([]);
  const [listQuery,setListQuery]=useState('');
  const [listPage,setListPage]=useState(0);
  const [emptyPage,setEmptyPage]=useState(0);
  const [canEdit,setCanEdit]=useState(false);
  const [loadError,setLoadError]=useState('');
  const [view,setView]=useState<View|null>(null);
  const [eligible,setEligible]=useState<EligibleDrawPoint[]|null>(null);
  const [activePoint,setActivePoint]=useState('');
  const [query,setQuery]=useState('');
  const [reason,setReason]=useState('');
  const [history,setHistory]=useState<DrawGroupHistory[]|null>(null);
  const [runs,setRuns]=useState<DrawRun[]>([]);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [notice,setNotice]=useState('');
  const {confirm,confirmDialog}=useConfirm();
  const pointRef=useRef(pointId);
  pointRef.current=pointId;
  const editable=canEdit&&!isReadOnly();

  async function load(){
    try{
      const result=await api.pointDrawGroups(pointId);
      if(pointRef.current!==pointId)return null;
      setGroups(result.groups);setWithoutPosts(result.withoutPosts);setCanEdit(result.canEdit);setLoadError('');
      return [...result.groups,...result.withoutPosts];
    }catch(e){if(pointRef.current===pointId)setLoadError(messageOf(e));return null}
  }
  useEffect(()=>{setGroups(null);setWithoutPosts([]);setListQuery('');setListPage(0);setEmptyPage(0);setNotice('');setView(null)},[pointId]);
  useEffect(()=>{if(!refreshing)void load()},[pointId,refreshing]);// eslint-disable-line react-hooks/exhaustive-deps

  /** Recarga y muestra la página donde quedó el sorteo recién guardado. */
  async function reloadAt(groupId:string){
    const fresh=await load();
    const index=activeFirst((fresh??[]).filter(g=>g.postCount>0)).findIndex(g=>g.id===groupId);
    if(index>=0){setListQuery('');setListPage(Math.floor(index/ROWS))}
  }
  async function loadEligible(){
    const points=await api.eligibleDrawPosts(pointId);
    setEligible(points);
    return points;
  }
  function openEditor(group:DrawGroup|null){
    setError('');setQuery('');setEligible(null);setActivePoint(pointId);setView({kind:'edit',draft:draftOf(group)});
    loadEligible().catch(e=>setError(messageOf(e)));
  }
  function openHistory(group:DrawGroup){
    setError('');setHistory(null);setRuns([]);setView({kind:'history',group});
    Promise.all([api.drawGroupHistory(group.id),api.drawGroupRuns(group.id)]).then(([changes,days])=>{setRuns(days);setHistory(changes)}).catch(e=>{setHistory([]);setError(messageOf(e))});
  }
  function openToggle(group:DrawGroup){setError('');setReason('');setView({kind:'toggle',group})}
  const setDraft=(draft:Draft)=>{setError('');setView({kind:'edit',draft})};

  const isDirty=({group,name,postIds}:Draft)=>name.trim()!==(group?.name??'')||[...postIds].sort().join()!==(group?idsOf(group):[]).sort().join();
  async function close(){
    if(view&&(view.kind==='edit'||view.kind==='review')&&isDirty(view.draft)
      &&!(await confirm({title:'¿Descartar los cambios del sorteo?',body:'Lo que seleccionaste no se ha guardado.',confirmLabel:'Descartar cambios',cancelLabel:'Seguir editando'})))return;
    setView(null);setError('');
  }

  /** Puntos elegibles más los puestos del sorteo que ya no lo son: se ven para poder retirarlos. */
  const pickerPoints=(draft:Draft):EligibleDrawPoint[]=>{
    const base=eligible??[],known=new Set(base.flatMap(p=>p.posts.map(x=>x.postId)));
    const lost=(draft.group?.points??[]).map(p=>({...p,posts:p.posts.filter(x=>!known.has(x.postId)).map((x):EligibleDrawPost=>({...x,active:false,groupId:draft.group!.id,groupName:draft.group!.name,groupEnabled:draft.group!.enabled}))})).filter(p=>p.posts.length);
    return [...base,...lost];
  };
  function review(draft:Draft){
    if(!draft.name.trim())return setError('Ingresa un nombre para el sorteo.');
    if(draft.postIds.length<2&&!(draft.group&&!draft.group.enabled))return setError(draft.group?'Un sorteo activo necesita al menos dos puestos. Desactívalo antes de retirar los demás.':'Selecciona al menos dos puestos.');
    if(draft.group&&!isDirty(draft))return setError('No hay cambios por guardar.');
    if(draft.group?.enabled&&[...draft.postIds].sort().join()!==idsOf(draft.group).sort().join()){
      const chosen=new Set(draft.postIds),posts=pickerPoints(draft).flatMap(p=>p.posts).filter(p=>chosen.has(p.postId));
      if(withoutMatch(posts).length===posts.filter(p=>p.active).length)return setError('Con estos puestos nadie podría intercambiarse: ninguno comparte turno con otro. Elige puestos con el mismo turno o desactiva primero el sorteo.');
    }
    setError('');setView({kind:'review',draft});
  }
  const effective=(g:DrawGroup)=>!g.enabled?'':g.nextDrawShiftAt?` Aplica desde el turno del ${shiftDay(g.nextDrawShiftAt)}.`:' Aplica desde el siguiente día con turnos.';

  async function save(draft:Draft){
    setBusy(true);setError('');
    const body={contextPointId:pointId,name:draft.name.trim(),postIds:draft.postIds};
    try{
      const saved=draft.group?await api.updateDrawGroup(draft.group.id,{...body,expectedVersion:draft.group.version}):await api.createDrawGroup(body);
      setView(null);setNotice(draft.group?`Se guardó «${saved.name}».${effective(saved)}`:`Se creó «${saved.name}». Está inactivo: actívalo cuando deba empezar a sortearse.`);
      await reloadAt(saved.id);
    }catch(e){
      let next=draft;
      if(e instanceof ApiError&&e.status===409){
        // Otra persona guardó antes: se trae lo vigente y se conserva la selección que sigue libre.
        const [fresh,points]=await Promise.all([load(),loadEligible().catch(()=>null)]);
        const current=draft.group&&fresh?.find(g=>g.id===draft.group!.id);
        if(current&&current.version!==draft.group!.version)next=draftOf(current);
        else if(points){
          const taken=new Set(points.flatMap(p=>p.posts.filter(x=>x.groupId&&x.groupId!==draft.group?.id).map(x=>x.postId)));
          next={...draft,postIds:draft.postIds.filter(id=>!taken.has(id))};
        }
      }
      setView({kind:'edit',draft:next});setError(messageOf(e));
    }finally{setBusy(false)}
  }
  async function toggle(group:DrawGroup){
    if(reason.trim().length<REASON_MIN)return setError('Escribe el motivo (mínimo 10 caracteres).');
    setBusy(true);setError('');
    try{
      const saved=await api.setDrawGroupEnabled(group.id,{contextPointId:pointId,expectedVersion:group.version,enabled:!group.enabled,reason:reason.trim()});
      setView(null);setNotice(saved.enabled?`Se activó «${saved.name}».${effective(saved)}`:`Se desactivó «${saved.name}». Sus puestos siguen reservados y los resultados ya aplicados se conservan.`);
      await reloadAt(saved.id);
    }catch(e){
      setError(messageOf(e));
      if(e instanceof ApiError&&e.status===409){const current=(await load())?.find(g=>g.id===group.id);if(current)setView({kind:'toggle',group:current})}
    }finally{setBusy(false)}
  }

  function editBody(draft:Draft){
    const points=pickerPoints(draft),chosen=new Set(draft.postIds);
    const point=points.find(p=>p.pointId===activePoint)??points[0];
    const text=query.trim().toLowerCase();
    const posts=(point?.posts??[]).filter(p=>`${p.code} ${p.name}`.toLowerCase().includes(text));
    const reservedBy=(p:EligibleDrawPost)=>p.groupId&&p.groupId!==draft.group?.id?p.groupName:null;
    const free=posts.filter(p=>p.active&&!reservedBy(p)&&!chosen.has(p.postId));
    const flip=(id:string,on:boolean)=>setDraft({...draft,postIds:on?[...draft.postIds,id]:draft.postIds.filter(x=>x!==id)});
    const summary=points.map(p=>({name:p.name,id:p.pointId,n:p.posts.filter(x=>chosen.has(x.postId)).length})).filter(x=>x.n);
    return <>
      <div className="cj-draw-dialog__fields">
        <TextInput label="Nombre del sorteo" required maxLength={NAME_MAX} value={draft.name} placeholder="Ej. Sorteo puestos de acceso" onChange={e=>setDraft({...draft,name:e.target.value})}/>
        <div className="cj-draw-fact"><span>Cliente</span><strong>{draft.group?.clientName??clientName}</strong></div>
      </div>
      {!eligible?!error&&<p role="status">Cargando puestos del cliente…</p>:<div className="cj-draw-picker">
        <div className="cj-draw-picker__points" role="group" aria-label="Puntos del cliente">
          {points.map((p,i)=><div key={p.pointId}>
            {p.city!==points[i-1]?.city&&<div className="cj-draw-picker__city">{p.city}</div>}
            <button type="button" className="cj-draw-picker__point" aria-pressed={p.pointId===point?.pointId} onClick={()=>{setActivePoint(p.pointId);setQuery('')}}>
              <span>{p.name}</span><small>{p.posts.filter(x=>chosen.has(x.postId)).length} / {p.posts.length}</small>
            </button></div>)}
        </div>
        <div className="cj-draw-picker__posts">
          <div className="cj-draw-picker__head"><h3>Puestos de {point?.name??'—'}</h3>
            <Button size="sm" variant="ghost" disabled={!free.length} onClick={()=>setDraft({...draft,postIds:[...draft.postIds,...free.map(p=>p.postId)]})}>{`Seleccionar disponibles (${free.length})`}</Button></div>
          <TextInput label="Buscar puesto" hideLabel startIcon={Search} value={query} placeholder="Buscar por código o nombre" onChange={e=>setQuery(e.target.value)}/>
          {posts.length?<div className="cj-draw-picker__grid">{posts.map(p=>{
            const owner=reservedBy(p),on=chosen.has(p.postId);
            const turns=p.shifts.length?`Turnos: ${shiftsText(p.shifts)}`:'Sin turnos vigentes';
            const note=owner?`Reservado por «${owner}»${p.groupEnabled?'':' (inactivo)'}`:p.active?turns:'Inactivo: no se sortea';
            return <Checkbox key={p.postId} label={`${p.code} · ${p.name}`} description={note} checked={on} disabled={!!owner||(!p.active&&!on)} onChange={e=>flip(p.postId,e.target.checked)}/>;
          })}</div>:<p>No se encontraron puestos.</p>}
        </div>
      </div>}
      <div className="cj-draw-summary" role="status"><strong>{scopeOf(summary.length,draft.postIds.length)}</strong>{summary.map(x=><StatusBadge key={x.id} label={`${x.name}: ${x.n}`} tone="info"/>)}</div>
    </>;
  }
  function reviewBody(draft:Draft){
    const chosen=new Set(draft.postIds),before=new Set(draft.group?idsOf(draft.group):[]);
    const points=pickerPoints(draft).map(p=>({...p,posts:p.posts.filter(x=>chosen.has(x.postId))})).filter(p=>p.posts.length);
    const removed=[...before].filter(id=>!chosen.has(id)).length,added=draft.postIds.filter(id=>!before.has(id)).length;
    const enabled=!!draft.group?.enabled;
    const all=points.flatMap(p=>p.posts),usable=all.filter(p=>p.active).length,alone=withoutMatch(all);
    return <>
      <div className="cj-draw-facts"><div className="cj-draw-fact"><span>Alcance</span><strong>{scopeOf(points.length,chosen.size)}</strong></div>
        <div className="cj-draw-fact"><span>Estado</span><StateBadge enabled={enabled}/></div>
        {draft.group&&<div className="cj-draw-fact"><span>Cambios</span><strong>{added||removed?`${added} por agregar · ${removed} por retirar`:'Solo el nombre'}</strong></div>}</div>
      {points.map(p=><PointPosts key={p.pointId} name={p.name} current={p.pointId===pointId} posts={p.posts}/>)}
      {chosen.size>0&&<FeedbackNotice tone="info" message={`Estos puestos quedan reservados para este sorteo, aunque esté inactivo.${removed?' Los que retiras quedan libres para otros sorteos.':''}${enabled&&(added||removed)?` ${NEXT_DAY}`:draft.group?'':' El sorteo empieza inactivo.'}`}/>}
      {chosen.size<2&&<FeedbackNotice tone="info" message={chosen.size?'Con un solo puesto el sorteo no se podrá activar.':'Se liberan todos los puestos. El sorteo y su historial se conservan en «Sorteos sin puestos», desde cualquier punto del cliente.'}/>}
      {usable>1&&<Compatibility total={usable} alone={alone} enabled={enabled}/>}
      {chosen.size>0&&!points.some(p=>p.pointId===pointId)&&<FeedbackNotice tone="info" message={`El sorteo no incluye puestos de ${pointName}: no aparecerá en la lista de este punto.`}/>}
    </>;
  }

  function dialog(v:View){
    const problem=error&&<FeedbackNotice tone="error" message={error}/>;
    if(v.kind==='edit')return <DrawDialog title={v.draft.group?'Editar sorteo':'Crear sorteo'} subtitle={`${clientName} · Configuración de puestos`} onClose={()=>void close()}
      footer={<><span className="cj-draw-dialog__left">Un puesto solo puede estar en un sorteo.</span><Button onClick={()=>void close()}>Cancelar</Button><Button variant="primary" disabled={!eligible} onClick={()=>review(v.draft)}>Continuar</Button></>}>{problem}{editBody(v.draft)}</DrawDialog>;
    if(v.kind==='review')return <DrawDialog narrow busy={busy} title={v.draft.group?'Confirmar cambios':'Confirmar creación'} subtitle={v.draft.name.trim()} onClose={()=>void close()}
      footer={<><Button disabled={busy} onClick={()=>setView({kind:'edit',draft:v.draft})}>Volver</Button><Button variant="primary" disabled={busy} onClick={()=>void save(v.draft)}>{busy?'Guardando…':v.draft.group?'Guardar cambios':'Crear sorteo'}</Button></>}>{reviewBody(v.draft)}</DrawDialog>;
    const g=v.group!;
    const members=g.points.flatMap(p=>p.posts),usable=members.filter(p=>p.active).length;
    const compatibility=usable>1&&<Compatibility total={usable} alone={members.filter(p=>p.active&&!p.compatible)} enabled={g.enabled}/>;
    if(v.kind==='toggle'&&!g.enabled&&!g.compatible)return <DrawDialog narrow title="No se puede activar el sorteo" subtitle={g.name} onClose={()=>void close()}
      footer={<><Button onClick={()=>void close()}>Cerrar</Button><Button variant="primary" onClick={()=>openEditor(g)}>Editar sorteo</Button></>}>
      {compatibility||<FeedbackNotice tone="error" message="Se necesitan al menos dos puestos activos."/>}
    </DrawDialog>;
    if(v.kind==='toggle')return <DrawDialog narrow busy={busy} title={`${g.enabled?'Desactivar':'Activar'} sorteo`} subtitle={g.name} onClose={()=>void close()}
      footer={<><Button disabled={busy} onClick={()=>void close()}>Cancelar</Button><Button variant="primary" disabled={busy} onClick={()=>void toggle(g)}>{busy?'Guardando…':g.enabled?'Desactivar sorteo':'Activar sorteo'}</Button></>}>
      {problem}
      <p>{g.enabled?`Se detienen los próximos sorteos en todos sus puntos. Sus ${plural(g.postCount,'puesto sigue reservado','puestos siguen reservados')} y los resultados ya aplicados se conservan.`:`Vale para todos sus puntos. ${NEXT_DAY}`}</p>
      {!g.enabled&&compatibility}
      <Textarea label="Motivo" required rows={4} maxLength={500} value={reason} placeholder="Escribe la justificación (mínimo 10 caracteres)" onChange={e=>{setReason(e.target.value);setError('')}}/>
    </DrawDialog>;
    if(v.kind==='history')return <DrawDialog narrow title="Historial del sorteo" subtitle={g.name} onClose={()=>void close()}
      footer={<><Button onClick={()=>{setError('');setView({kind:'detail',group:g})}}>Volver al detalle</Button><Button variant="primary" onClick={()=>void close()}>Cerrar</Button></>}>
      {problem}{history===null?<p role="status">Cargando historial…</p>:<>
      <h3 className="cj-draw-dialog__section">Sorteos realizados</h3>
      {!runs.length&&!error&&<p>Aún no se ha ejecutado.</p>}
      {runs.map(r=><article key={r.id} className="cj-draw-history">
        <div><StatusBadge label={r.status==='APPLIED'?'Sorteado':'Sin sortear'} tone={r.status==='APPLIED'?'success':'neutral'}/><strong>Turno del {shiftDay(r.firstShiftAt)}</strong>
          <small>{r.status==='APPLIED'?`${plural(r.slotCount,'turno intercambiado','turnos intercambiados')} · `:''}{when(r.executedAt)}</small></div>
        {r.status!=='APPLIED'&&<p>No se movió a nadie: {runReason(r.reason??'')}.</p>}
        {r.omitted.length>0&&<><p>Puestos sin intercambio:</p><ul>{r.omitted.map(o=><li key={`${o.postId}-${o.shift}`}><strong>{[o.point,o.post,o.shift].filter(Boolean).join(' · ')}</strong>: {omissionReason(o.reason)}.</li>)}</ul></>}
      </article>)}
      <h3 className="cj-draw-dialog__section">Cambios de configuración</h3>
      {!history.length&&!error&&<p>Aún no hay cambios registrados.</p>}
      {history.map(h=><article key={h.id} className="cj-draw-history">
        <div><StatusBadge label={HISTORY_LABEL[h.action]} tone={h.action==='ENABLED'?'success':h.action==='DISABLED'?'neutral':'info'}/><strong>{h.changedBy}</strong>
          <small>{when(h.changedAt)} · {plural(h.postCount,'puesto','puestos')}{h.versionAfter!=null?` · versión ${h.versionAfter}`:''}</small></div>
        {h.nameBefore&&h.nameBefore!==h.nameAfter&&<p>Nombre: de «{h.nameBefore}» a «{h.nameAfter}»</p>}
        {h.reason&&<p>{h.reason}</p>}
        {h.addedPosts.length>0&&<p>Agregados: {h.addedPosts.join('; ')}</p>}
        {h.removedPosts.length>0&&<p>Retirados: {h.removedPosts.join('; ')}</p>}
      </article>)}</>}
    </DrawDialog>;
    return <DrawDialog title={g.name} subtitle={`Detalle del sorteo · ${g.clientName??clientName}`} onClose={()=>void close()}
      footer={<><span className="cj-draw-dialog__left"><Button variant="ghost" icon={History} onClick={()=>openHistory(g)}>Historial</Button></span><Button onClick={()=>void close()}>Cerrar</Button>{editable&&<Button variant="primary" onClick={()=>openEditor(g)}>Editar sorteo</Button>}</>}>
      <div className="cj-draw-facts"><div className="cj-draw-fact"><span>Estado</span><StateBadge enabled={g.enabled}/>{!g.enabled&&<span>{g.postCount?'Puestos reservados':'Para activarlo necesita al menos dos puestos'}</span>}</div>
        <div className="cj-draw-fact"><span>Creado por</span><strong>{g.createdBy}</strong><span>{when(g.createdAt)}</span></div>
        <div className="cj-draw-fact"><span>Última modificación</span><strong>{g.updatedBy}</strong><span>{when(g.updatedAt)}</span></div></div>
      <p>{scopeOf(g.pointCount,g.postCount)}</p>
      {compatibility}
      {g.points.map(p=><PointPosts key={p.pointId} name={p.name} current={p.pointId===pointId} posts={p.posts}/>)}
    </DrawDialog>;
  }

  const searchable=(groups?.length??0)>ROWS;
  const text=searchable?listQuery.trim().toLowerCase():'';
  const listed=activeFirst(groups??[]).filter(g=>g.name.toLowerCase().includes(text));
  const list=pageSlice(listed,listPage,ROWS),empties=pageSlice(withoutPosts,emptyPage,ROWS);

  return <section className="posts-section cj-draw-groups" aria-label="Sorteos de puestos">
    <div className="cj-draw-groups__head">
      <div className="cj-draw-groups__title"><span className="posts-list-icon"><Shuffle size={16}/></span>
        <div><strong>Sorteos de puestos</strong><small>Reparto automático de agentes entre puestos del mismo cliente</small></div></div>
      {editable&&<Button variant="primary" size="sm" icon={Plus} onClick={()=>openEditor(null)}>Crear sorteo</Button>}
    </div>
    <div className="cj-draw-groups__body">
      <p className="cj-draw-groups__help"><Info size={14}/>Cada día, 75 minutos antes del primer turno del grupo, el horario se queda en el puesto y cambia quién lo cubre. Un cambio en el sorteo aplica desde el siguiente día operativo. Al desactivarlo, sus puestos siguen reservados.</p>
      {notice&&<div className="posts-notice" role="status">{notice}</div>}
      {searchable&&<TextInput className="cj-draw-groups__search" label="Buscar sorteo" hideLabel startIcon={Search} value={listQuery} placeholder="Buscar sorteo por nombre" onChange={e=>{setListQuery(e.target.value);setListPage(0)}}/>}
      <DataTable caption="Sorteos de puestos del punto" rows={list.items} getRowId={g=>g.id} emptyMessage={text?'Ningún sorteo coincide con la búsqueda.':'No hay sorteos configurados para este punto.'}
        loadingMessage={groups===null&&!loadError?'Cargando sorteos…':undefined} error={loadError||undefined} onRetry={()=>void load()}
        columns={[
          {id:'name',header:'Nombre del sorteo',rowHeader:true,cell:g=><strong className="cj-draw-groups__name">{g.name}</strong>},
          {id:'scope',header:'Alcance',mobileLabel:'Alcance',cell:g=><>{scopeOf(g.pointCount,g.postCount)}<small className="cj-draw-groups__sub">{g.currentPointPostCount} de este punto</small></>},
          {id:'created',header:'Creado por',mobileLabel:'Creado por',cell:g=><>{g.createdBy}<small className="cj-draw-groups__sub">{when(g.createdAt)}</small></>},
          {id:'updated',header:'Última modificación',mobileLabel:'Última modificación',cell:g=><>{g.updatedBy}<small className="cj-draw-groups__sub">{when(g.updatedAt)}</small></>},
          {id:'enabled',header:'Requiere sorteo',mobileLabel:'Requiere sorteo',cell:g=><><div className="cj-draw-groups__state"><StateBadge enabled={g.enabled}/>
            {editable&&<button type="button" className="cj-switch" role="switch" aria-checked={g.enabled} aria-label={`Requiere sorteo: ${g.name}`} onClick={()=>openToggle(g)}><span className="cj-switch__track" aria-hidden="true"><span className="cj-switch__thumb"/></span></button>}</div>
            <small className="cj-draw-groups__sub">{!g.enabled?'Puestos reservados':g.nextDrawShiftAt?`Próximo: turno del ${shiftDay(g.nextDrawShiftAt)}`:'Sin turnos próximos'}</small>
            {matchNote(g)&&<small className="cj-draw-groups__sub">{matchNote(g)}</small>}</>},
          {id:'more',header:<span className="sr-only">Detalle</span>,align:'end',cell:g=><Button size="sm" iconEnd={ChevronRight} aria-label={`Ver más de ${g.name}`} onClick={()=>{setError('');setView({kind:'detail',group:g})}}>Ver más</Button>},
        ]}/>
      {listed.length>ROWS&&<TablePagination total={listed.length} page={list.current} size={ROWS} onChange={setListPage}/>}
      {withoutPosts.length>0&&<details className="cj-draw-empty">
        <summary>Sorteos sin puestos ({withoutPosts.length})</summary>
        <p>Sorteos de {clientName} que ya no tienen puestos. Conservan su historial; edítalos para volver a usarlos.</p>
        <ul>{empties.items.map(g=><li key={g.id}><span><strong>{g.name}</strong><small className="cj-draw-groups__sub">Modificado por {g.updatedBy} · {when(g.updatedAt)}</small></span>
          <Button size="sm" iconEnd={ChevronRight} aria-label={`Ver más de ${g.name}`} onClick={()=>{setError('');setView({kind:'detail',group:g})}}>Ver más</Button></li>)}</ul>
        {withoutPosts.length>ROWS&&<TablePagination total={withoutPosts.length} page={empties.current} size={ROWS} onChange={setEmptyPage}/>}
      </details>}
    </div>
    {view&&dialog(view)}
    {confirmDialog}
  </section>;
}

/** Aviso corto de la lista cuando hay puestos que no podrían intercambiarse. */
function matchNote(g:DrawGroup){
  const active=g.points.flatMap(p=>p.posts).filter(p=>p.active),alone=active.filter(p=>!p.compatible).length;
  return active.length<2||!alone?'':!g.compatible?'Ningún puesto comparte turno':`${plural(alone,'puesto','puestos')} sin turno compatible`;
}

/** Qué puestos no tienen con quién intercambiar. Solo informa; el servidor valida al activar. */
function Compatibility({total,alone,enabled}:{total:number;alone:{postId:string;code:string;name:string;shifts:DrawShift[]}[];enabled:boolean}){
  if(!alone.length)return null;
  const none=alone.length===total;
  return <div className="cj-draw-match">
    <FeedbackNotice tone={none?'error':'info'} message={none
      ?enabled?'Ningún puesto comparte turno con otro: el sorteo está activo, pero no puede intercambiar a nadie.':'Ningún puesto comparte turno con otro: puedes guardar el sorteo, pero no activarlo.'
      :`${plural(alone.length,'puesto no tiene','puestos no tienen')} otro con el mismo turno. El sorteo funciona con los demás; ${alone.length===1?'este conserva su agente':'estos conservan sus agentes'}.`}/>
    <ul>{alone.map(p=><li key={p.postId}><strong>{p.code}</strong> · {p.name}: {shiftsText(p.shifts)}</li>)}</ul>
  </div>;
}

function PointPosts({name,current,posts}:{name:string;current:boolean;posts:{postId:string;code:string;name:string;active:boolean}[]}){
  return <div className="cj-draw-point">
    <div className="cj-draw-point__head"><h3>{name}</h3>{current&&<StatusBadge label="Punto actual" tone="info"/>}<small>{plural(posts.length,'puesto','puestos')}</small></div>
    <ul>{posts.map(p=><li key={p.postId}><strong>{p.code}</strong> · {p.name}{!p.active&&' (inactivo)'}</li>)}</ul>
  </div>;
}
