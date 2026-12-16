import {useEffect,useState} from 'react';
import {Building2,LayoutGrid,Menu,X} from 'lucide-react';
import Notifications from './Notifications';
import UserMenu from './UserMenu';
import Breadcrumbs from './Breadcrumbs';
import {getUser,isReadOnly,setUser,type OperationalNotification,type UatUser,type SelectableUser} from '../api';
import {identEmail,identEnabled,identPlatforms,identPortal,identSignOut} from '../security/identAuth';
import {formatOperationDate} from '../lib/format';
const users:SelectableUser[]=['presidente','ggeneral','don','dnacional','dzonal','jregional','coord','asistente','monitor','consulta'];
const labels:Record<UatUser,string>={presidente:'Presidente',ggeneral:'Gerente General Ecuador',dlatam:'Director Operaciones LATAM',don:'Director Nacional de Operaciones',dnacional:'Director Nacional de Operaciones',dzonal:'Director Zonal de Operaciones',jregional:'Jefe Regional de Operaciones',coord:'Coordinador de Compañía',monitor:'Monitor',asistente:'Asistente de Operaciones',supervisor:'Supervisor',agente:'Agente',cliente:'Cliente'};
const READ_ONLY_LABEL='Vigía';
const uatOptions=users.map(u=>({value:u,label:`${u==='consulta'?READ_ONLY_LABEL:labels[u]}${u==='don'?' (OPERACIONES_NACIONAL)':u==='dnacional'?' (DIRECTOR_NACIONAL)':''}`}));
export default function Header({title,page,home,coreContext,onUserChange,onMenuToggle,navOpen=false,onNotification,panicSoundActive=false,pageTitleInContent=false}:{title:string,page:string,home:string,coreContext?:any,onUserChange:()=>void,onMenuToggle?:()=>void,navOpen?:boolean,onNotification:(item?:OperationalNotification)=>void,panicSoundActive?:boolean,pageTitleInContent?:boolean}){
  // Con IDENT: la persona y su Rol vienen del login de IDENT; "← Plataformas" solo si tiene 2 o mas Sistemas.
  const [plataformas,setPlataformas]=useState(0);
  // Respaldo: si la vista abierta no trae su h1 (sub-vistas sin título, carga inicial), la barra deja uno oculto
  // para que siempre haya un h1 por página (§4.7) y el foco al navegar tenga destino (§3.6).
  const [contentHasTitle,setContentHasTitle]=useState(true);
  useEffect(()=>{
    if(!pageTitleInContent)return;
    const main=document.querySelector('main');
    if(!main)return;
    const check=()=>setContentHasTitle(!!document.querySelector('#contenido h1'));
    check();
    const observer=new MutationObserver(check);
    observer.observe(main,{childList:true,subtree:true});
    return()=>observer.disconnect();
  },[pageTitleInContent,page]);
  useEffect(()=>{if(identEnabled())identPlatforms().then(p=>setPlataformas(p?.count??0))},[]);
  // Fecha de operación: se revisa cada minuto para que cambie sola a las 00:00 de la zona de la instancia.
  const [now,setNow]=useState(()=>new Date());
  useEffect(()=>{const id=window.setInterval(()=>setNow(new Date()),60_000);return()=>window.clearInterval(id)},[]);
  const operationDate=formatOperationDate(now,coreContext?.timezone||undefined);
  // Instancia: código corto en la barra («ECU-CM») y nombre completo en el menú («Ecuador - Cajamarca (ECU-CM)»).
  // Mientras CORE no haya reconciliado la instancia, se muestra el país.
  const instanceCode:string|undefined=coreContext?.instanceCode||undefined;
  const instanceName:string|undefined=coreContext?.instanceName||coreContext?.country||undefined;
  const instance=instanceCode||coreContext?.country||'Cargando instancia desde CORE…';
  const instanceLabel=instanceName?(instanceCode?`${instanceName} (${instanceCode})`:instanceName):undefined;
  // §3.4: la barra superior lleva migas, ambiente, instancia y usuario; el título (h1) va en la cabecera de la página (§3.5).
  // pageTitleInContent: la página trae su h1; si no (Territorio, Comunicación), la barra conserva título e instancia.
  const instanceChip=pageTitleInContent&&<span className="cj-instance-chip" title={instanceLabel}><Building2 size={14} aria-hidden="true"/><span className="sr-only">Instancia: </span>{instance}</span>;
  const dateText=<span className="cj-operation-date"><span className="sr-only">Fecha de operación: </span>{operationDate}</span>;
  // «Plataformas» a la vista en la barra: solo con IDENT y 2 o más Sistemas.
  const platformsButton=identEnabled()&&plataformas>1&&<button type="button" className="cj-platforms-button" onClick={identPortal}><LayoutGrid size={16} aria-hidden="true"/>Plataformas</button>;
  const menuInstance={instanceCode,instanceLabel,operationDate};
  return <header className="app-header">
    <div className="app-header-title">
      <button className="mobile-nav-toggle" type="button" aria-label={navOpen?'Cerrar menú':'Abrir menú'} aria-controls="cj-navigation" aria-expanded={navOpen} onClick={onMenuToggle}>{navOpen?<X size={21}/>:<Menu size={21}/>}</button>
      <div><Breadcrumbs page={page} title={title} home={home}/>{!pageTitleInContent&&<><div className="eyebrow">{instanceLabel||instance}</div><h1 id="cj-page-title" tabIndex={-1}>{title}</h1></>}{pageTitleInContent&&!contentHasTitle&&<h1 id="cj-page-title" className="sr-only" tabIndex={-1}>{title}</h1>}</div>
    </div>
    <div className="header-actions">
      <Notifications key={getUser()} onOpen={onNotification} panicSoundActive={panicSoundActive}/>
      {/* Menú de usuario del estándar (CAJ-STD-UI-001 §2.4): identidad, instancia, fecha de operación, sesión, tema y Cerrar sesión. */}
      {identEnabled()
        ?<>{instanceChip}{dateText}{platformsButton}<UserMenu roleLabel={isReadOnly()?READ_ONLY_LABEL:labels[getUser()]} email={identEmail()} simulated={false} {...menuInstance} onSignOut={identSignOut}/></>
        :<>
          <span className="cj-env-chip"><span className="sr-only">Ambiente: </span>UAT</span>
          {instanceChip}
          {dateText}
          <UserMenu roleLabel={isReadOnly()?READ_ONLY_LABEL:labels[getUser()]} email="" simulated {...menuInstance} uatUser={isReadOnly()?'consulta':getUser()} uatOptions={uatOptions} onUatUserChange={value=>{setUser(value as SelectableUser);onUserChange()}}/>
        </>}
    </div>
  </header>
}
