import {NOTIFICATIONS_POLL_MS} from '../ui/timing';
import {useCallback,useEffect,useRef,useState} from 'react';
import {AlertTriangle,Bell,ChevronRight,RefreshCw,X} from 'lucide-react';
import {api,getUser,type OperationalNotification} from '../api';
import panicSoundUrl from '../assets/panico-alerta.mp3';
import {identClaims,identEnabled} from '../security/identAuth';
import {heardAlarmStorageKey,shouldSoundAlarm} from './alarmSoundPolicy';
import {monitorPushAvailable,prepareMonitorPush,registerMonitorPush} from './monitorPush';
import './Notifications.css';
import {dateFormatter} from '../lib/format';

const statusLabels:Record<string,string>={PENDING:'Pendiente',CRITICAL:'Crítica',IN_PROGRESS:'En gestión',OVERDUE:'Vencida',NEW:'Nueva',ESCALATED:'Escalada',ACKNOWLEDGED:'Reconocida',UNREAD:'Sin leer'};
const typeLabels:Record<string,string>={INCIDENT:'Incidente',FINDING:'Hallazgo',VULNERABILITY:'Vulnerabilidad',PANIC:'Botón de Pánico',COMUNICACION_RESPUESTA:'Respuesta de agente',COMUNICACION_RECIBIDO:'Mensaje recibido'};
export default function Notifications({onOpen,panicSoundActive=false}:{onOpen:(item?:OperationalNotification)=>void,panicSoundActive?:boolean}){
  const user=getUser();
  const [open,setOpen]=useState(false);
  const [feed,setFeed]=useState<{total:number;items:OperationalNotification[]}>({total:0,items:[]});
  const [loading,setLoading]=useState(true);
  const [error,setError]=useState('');
  const container=useRef<HTMLDivElement>(null);
  const trigger=useRef<HTMLButtonElement>(null);
  const generation=useRef(0);
  const heardKey=heardAlarmStorageKey(identEnabled()?identClaims()?.sub??'unknown':user);
  const heardPanics=useRef(new Set<string>(JSON.parse(window.localStorage.getItem(heardKey)||'[]') as string[]));
  const pendingPanics=useRef(new Set<string>());
  const [soundState,setSoundState]=useState<'inactive'|'ready'|'blocked'>('inactive');
  const [monitorCoverage,setMonitorCoverage]=useState<'unknown'|'active'|'inactive'>('unknown');
  const [alarmError,setAlarmError]=useState(false);
  const alarmAudio=useRef<HTMLAudioElement|null>(null);
  const playing=useRef(false);
  const priming=useRef(false);
  const primed=useRef(false);
  const getAudio=useCallback(()=>{
    if(!alarmAudio.current){alarmAudio.current=new Audio(panicSoundUrl);alarmAudio.current.preload='auto'}
    return alarmAudio.current;
  },[]);
  const playPending=useCallback(async()=>{
    if(!pendingPanics.current.size||playing.current||priming.current)return;
    playing.current=true;
    const audio=getAudio();
    try{
      audio.currentTime=0;
      await audio.play();
      for(const id of pendingPanics.current)heardPanics.current.add(id);
      pendingPanics.current.clear();
      window.localStorage.setItem(heardKey,JSON.stringify([...heardPanics.current].slice(-500)));
      setSoundState('ready');
    }catch{primed.current=false;setSoundState('blocked')}
    finally{playing.current=false}
  },[getAudio,heardKey]);
  const primeAudio=useCallback(async()=>{
    if(primed.current||priming.current||pendingPanics.current.size)return;
    priming.current=true;
    const audio=getAudio();
    audio.volume=0.05;
    try{await audio.play();audio.pause();audio.currentTime=0;primed.current=true;setSoundState('ready')}
    catch{setSoundState('blocked')}
    finally{audio.volume=1;priming.current=false;if(pendingPanics.current.size)void playPending()}
  },[getAudio,playPending]);
  const load=useCallback(async()=>{
    const revision=++generation.current;
    setLoading(true);
    try{
      const result=await api.notifications();
      if(revision===generation.current){
        setFeed(result);setError('');
      }
    }catch{
      if(revision===generation.current){setFeed({total:0,items:[]});setError('No se pudieron cargar las notificaciones.');}
    }finally{if(revision===generation.current)setLoading(false);}
  },[user]);
  useEffect(()=>{
    if(!panicSoundActive){pendingPanics.current.clear();alarmAudio.current?.pause();return}
    getAudio().load();
    let current=true;
    const check=()=>{
      void api.panicAlarms(new Date(Date.now()-30*86400000).toISOString()).then((alarms:any[])=>{
        if(!current)return;
        setAlarmError(false);
        const present=new Set(alarms.filter(alarm=>alarm.status==='NEW').map(alarm=>`panic:${alarm.id}`));
        for(const id of pendingPanics.current)if(!present.has(id))pendingPanics.current.delete(id);
        if(!present.size&&alarmAudio.current&&!alarmAudio.current.paused){alarmAudio.current.pause();alarmAudio.current.currentTime=0}
        // El reconocimiento es global: una alarma gestionada deja de sonar en todas las estaciones.
        for(const alarm of alarms)if(shouldSoundAlarm(alarm,heardPanics.current))pendingPanics.current.add(`panic:${alarm.id}`);
        void playPending();
      }).catch(()=>{if(current)setAlarmError(true)});
    };
    const retry=()=>{if(pendingPanics.current.size)void playPending();else void primeAudio()};
    check();
    const timer=window.setInterval(check,NOTIFICATIONS_POLL_MS);
    document.addEventListener('pointerdown',retry);
    document.addEventListener('keydown',retry);
    document.addEventListener('visibilitychange',check);
    window.addEventListener('focus',check);window.addEventListener('pageshow',check);window.addEventListener('online',check);
    document.addEventListener('resume',check);
    const pushed=(event:MessageEvent)=>{if(event.data?.type==='SGI_ALARM_PUSH')check()};
    navigator.serviceWorker?.addEventListener('message',pushed);
    return()=>{current=false;window.clearInterval(timer);document.removeEventListener('pointerdown',retry);document.removeEventListener('keydown',retry);document.removeEventListener('visibilitychange',check);window.removeEventListener('focus',check);window.removeEventListener('pageshow',check);window.removeEventListener('online',check);document.removeEventListener('resume',check);navigator.serviceWorker?.removeEventListener('message',pushed)};
  },[panicSoundActive,playPending,primeAudio,getAudio]);
  useEffect(()=>{
    if(user!=='monitor')return;
    let active=true;
    function stop(){document.removeEventListener('pointerdown',activate);document.removeEventListener('keydown',activate)}
    function activate(){stop();void registerMonitorPush(true)}
    void prepareMonitorPush().then(()=>{
      if(!active||!monitorPushAvailable()||!('Notification' in window))return;
      if(Notification.permission==='granted')void registerMonitorPush(false);
      else if(Notification.permission==='default'){
        document.addEventListener('pointerdown',activate,{once:true});
        document.addEventListener('keydown',activate,{once:true});
      }
    });
    return()=>{active=false;stop()};
  },[user]);
  useEffect(()=>{
    if(user!=='monitor')return;
    let current=true;
    const check=()=>void api.monitorAlarmCoverage().then(value=>{if(current)setMonitorCoverage(value.onShift?'active':'inactive')}).catch(()=>{if(current)setMonitorCoverage('unknown')});
    check();const timer=window.setInterval(check,60_000);
    window.addEventListener('focus',check);
    return()=>{current=false;window.clearInterval(timer);window.removeEventListener('focus',check)};
  },[user]);
  useEffect(()=>{
    setOpen(false);setFeed({total:0,items:[]});setError('');
    void load();
    const timer=window.setInterval(()=>{if(document.visibilityState==='visible')void load()},NOTIFICATIONS_POLL_MS);
    const refresh=()=>{if(document.visibilityState==='visible')void load()};
    window.addEventListener('focus',refresh);
    document.addEventListener('visibilitychange',refresh);
    const pushed=(event:MessageEvent)=>{if(event.data?.type==='SGI_ALARM_PUSH')void load()};
    navigator.serviceWorker?.addEventListener('message',pushed);
    return ()=>{++generation.current;window.clearInterval(timer);window.removeEventListener('focus',refresh);document.removeEventListener('visibilitychange',refresh);navigator.serviceWorker?.removeEventListener('message',pushed)};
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
    <button type="button" ref={trigger} className="notification-button" aria-label={`Notificaciones${error?' no disponibles':`: ${feed.total} sin leer`}`} aria-expanded={open} aria-controls="operational-notifications" onClick={()=>{setOpen(value=>!value);if(!open)void load()}}>
      <Bell size={19}/>{feed.total>0&&<span className="notification-dot">{feed.total>99?'99+':feed.total}</span>}{error&&<span className="notification-unavailable"><AlertTriangle size={14} aria-hidden="true"/></span>}
    </button>
    {open&&<div id="operational-notifications" className="notification-panel" role="region" aria-label="Notificaciones operativas">
      <div className="notification-panel-heading"><div><strong>Notificaciones</strong><small>No leídas de su alcance autorizado</small></div><button type="button" onClick={()=>{setOpen(false);trigger.current?.focus()}} aria-label="Cerrar notificaciones"><X size={17}/></button></div>
      {user==='monitor'&&monitorCoverage==='inactive'&&<p className="alarm-status" role="status">Sin asignación de Monitoreo vigente. No recibirá alarmas hasta que inicie una asignación publicada.</p>}
      {user==='monitor'&&monitorCoverage==='active'&&<p className="alarm-status" role="status">Cobertura nacional de alarmas activa.</p>}
      {alarmError&&<p className="alarm-status alarm-status-error" role="alert">No se pudieron consultar las alarmas. Se reintentará automáticamente.</p>}
      {soundState==='blocked'&&<p className="alarm-status alarm-status-error" role="alert">El navegador bloqueó el sonido de alarmas. Se reintentará al interactuar con la página.</p>}
      <div className="notification-panel-tools"><span>{feed.total} sin leer</span><button type="button" onClick={()=>void load()} disabled={loading} aria-label="Actualizar notificaciones"><RefreshCw size={14}/>{loading?'Actualizando…':'Actualizar'}</button></div>
      <div className="notification-list" aria-busy={loading}>
        {error?<div className="notification-empty" role="alert">{error}<button type="button" onClick={()=>void load()}>Reintentar</button></div>:!feed.items.length?<p className="notification-empty">{loading?'Cargando notificaciones…':'No tiene notificaciones sin leer.'}</p>:feed.items.slice(0,10).map(item=><button type="button" className="notification-item" key={item.id} onClick={()=>navigate(item)}>
          <span className={`notification-item-icon ${item.priority==='CRITICAL'?'critical':''}`}><AlertTriangle size={17}/></span>
          <span className="notification-item-copy"><span className="notification-item-meta">{typeLabels[item.type]??item.type} · {statusLabels[item.status]??item.status}</span><strong>{item.title}</strong><small>{item.companyName} · {item.clientName} · {item.pointName}</small><time dateTime={item.occurredAt}>{dateFormatter('es-EC',{dateStyle:'short',timeStyle:'short',timeZone:'America/Guayaquil'}).format(new Date(item.occurredAt))}</time></span><ChevronRight size={15}/>
        </button>)}
      </div>
      <button type="button" className="notification-view-all" onClick={()=>navigate()}>Ver casos en Consola <ChevronRight size={15}/></button>
    </div>}
  </div>
}
