import {useCallback,useEffect,useRef,useState} from 'react';
import {AlertTriangle,Bell,ChevronRight,RefreshCw,Volume2,VolumeX,X} from 'lucide-react';
import {api,getUser,type OperationalNotification} from '../api';
import './Notifications.css';

const statusLabels:Record<string,string>={PENDING:'Pendiente',CRITICAL:'Crítica',IN_PROGRESS:'En gestión',OVERDUE:'Vencida',NEW:'Nueva',ESCALATED:'Escalada',ACKNOWLEDGED:'Reconocida',UNREAD:'Sin leer'};
const typeLabels:Record<string,string>={INCIDENT:'Incidente',FINDING:'Hallazgo',VULNERABILITY:'Vulnerabilidad',PANIC:'Pánico',COMUNICACION_RESPUESTA:'Respuesta de agente'};
export default function Notifications({onOpen,panicSoundActive=false}:{onOpen:(item?:OperationalNotification)=>void,panicSoundActive?:boolean}){
  const user=getUser();
  const [open,setOpen]=useState(false);
  const [feed,setFeed]=useState<{total:number;items:OperationalNotification[]}>({total:0,items:[]});
  const [loading,setLoading]=useState(true);
  const [error,setError]=useState('');
  const [soundEnabled,setSoundEnabled]=useState(()=>window.localStorage.getItem('sgi-panic-sound')==='on');
  const [soundBlocked,setSoundBlocked]=useState(false);
  const container=useRef<HTMLDivElement>(null);
  const trigger=useRef<HTMLButtonElement>(null);
  const generation=useRef(0);
  const heardPanics=useRef(new Set<string>(JSON.parse(window.sessionStorage.getItem('sgi-heard-panics')||'[]') as string[]));
  const alarmAudio=useRef<HTMLAudioElement|null>(null);
  const playAlarm=useCallback(async()=>{
    const audio=alarmAudio.current??new Audio('/panico-alerta.mp3');
    alarmAudio.current=audio;audio.currentTime=0;
    try{await audio.play();setSoundBlocked(false)}catch{setSoundBlocked(true)}
  },[]);
  const toggleSound=()=>{
    if(soundEnabled&&!soundBlocked){setSoundEnabled(false);window.localStorage.removeItem('sgi-panic-sound');alarmAudio.current?.pause();return}
    setSoundEnabled(true);window.localStorage.setItem('sgi-panic-sound','on');void playAlarm();
  };
  const load=useCallback(async()=>{
    const revision=++generation.current;
    setLoading(true);
    try{
      const result=await api.notifications();
      if(revision===generation.current){
        const fresh=result.items.filter(item=>item.type==='PANIC'&&item.status==='NEW'&&!heardPanics.current.has(item.id));
        if(panicSoundActive){
          for(const item of fresh)heardPanics.current.add(item.id);
          if(fresh.length){window.sessionStorage.setItem('sgi-heard-panics',JSON.stringify([...heardPanics.current].slice(-100)));if(soundEnabled)void playAlarm()}
        }
        setFeed(result);setError('');
      }
    }catch{
      if(revision===generation.current){setFeed({total:0,items:[]});setError('No se pudieron cargar las notificaciones.');}
    }finally{if(revision===generation.current)setLoading(false);}
  },[user,soundEnabled,playAlarm,panicSoundActive]);
  useEffect(()=>{
    setOpen(false);setFeed({total:0,items:[]});setError('');
    void load();
    const timer=window.setInterval(()=>{if(document.visibilityState==='visible')void load()},15000);
    return ()=>{++generation.current;window.clearInterval(timer)};
  },[load]);
  useEffect(()=>{
    if(!open)return;
    const outside=(event:PointerEvent)=>{if(!container.current?.contains(event.target as Node))setOpen(false)};
    const escape=(event:KeyboardEvent)=>{if(event.key==='Escape'){setOpen(false);trigger.current?.focus()}};
    document.addEventListener('pointerdown',outside);document.addEventListener('keydown',escape);
    container.current?.querySelector<HTMLButtonElement>('.notification-panel button')?.focus();
    return ()=>{document.removeEventListener('pointerdown',outside);document.removeEventListener('keydown',escape)};
  },[open]);
  const navigate=(item?:OperationalNotification)=>{
    setOpen(false);
    if(item){
      setFeed(current=>({...current,total:Math.max(0,current.total-1),items:current.items.filter(candidate=>candidate.id!==item.id)}));
      void api.markNotificationRead(item.id).then(()=>load()).catch(()=>load());
    }
    onOpen(item);
  };
  return <div className="notifications" ref={container}>
    {panicSoundActive&&<button type="button" className="notification-sound-toggle" onClick={toggleSound} aria-pressed={soundEnabled&&!soundBlocked} title={soundBlocked?'El navegador bloqueó el audio; haz clic para activarlo':soundEnabled?'Desactivar aviso sonoro de Pánico':'Activar aviso sonoro de Pánico'}>{soundEnabled&&!soundBlocked?<Volume2 size={16}/>:<VolumeX size={16}/>}<span>{soundEnabled&&!soundBlocked?'Sonido activo':'Activar sonido'}</span></button>}
    <button ref={trigger} className="notification-button" aria-label={`Notificaciones${error?' no disponibles':`: ${feed.total} sin leer`}`} aria-expanded={open} aria-controls="operational-notifications" onClick={()=>{setOpen(value=>!value);if(!open)void load()}}>
      <Bell size={19}/>{feed.total>0&&<span className="notification-dot">{feed.total>99?'99+':feed.total}</span>}{error&&<span className="notification-unavailable">!</span>}
    </button>
    {open&&<div id="operational-notifications" className="notification-panel" role="region" aria-label="Notificaciones operativas">
      <div className="notification-panel-heading"><div><strong>Notificaciones</strong><small>No leídas de tu alcance autorizado</small></div><button onClick={()=>{setOpen(false);trigger.current?.focus()}} aria-label="Cerrar notificaciones"><X size={17}/></button></div>
      <div className="notification-panel-tools"><span>{feed.total} sin leer</span><button onClick={()=>void load()} disabled={loading} aria-label="Actualizar notificaciones"><RefreshCw size={14}/>{loading?'Actualizando…':'Actualizar'}</button></div>
      <div className="notification-list" aria-busy={loading}>
        {error?<div className="notification-empty" role="alert">{error}<button onClick={()=>void load()}>Reintentar</button></div>:!feed.items.length?<p className="notification-empty">{loading?'Cargando notificaciones…':'No tienes notificaciones sin leer.'}</p>:feed.items.slice(0,10).map(item=><button className="notification-item" key={item.id} onClick={()=>navigate(item)}>
          <span className={`notification-item-icon ${item.priority==='CRITICAL'?'critical':''}`}><AlertTriangle size={17}/></span>
          <span className="notification-item-copy"><span className="notification-item-meta">{typeLabels[item.type]??item.type} · {statusLabels[item.status]??item.status}</span><strong>{item.title}</strong><small>{item.companyName} · {item.clientName} · {item.pointName}</small><time dateTime={item.occurredAt}>{new Intl.DateTimeFormat('es-EC',{dateStyle:'short',timeStyle:'short',timeZone:'America/Guayaquil'}).format(new Date(item.occurredAt))}</time></span><ChevronRight size={15}/>
        </button>)}
      </div>
      <button className="notification-view-all" onClick={()=>navigate()}>Ver casos en Consola <ChevronRight size={15}/></button>
    </div>}
  </div>
}
