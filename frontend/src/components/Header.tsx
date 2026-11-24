import {useEffect,useState} from 'react';
import {Menu,X} from 'lucide-react';
import Notifications from './Notifications';
import UserMenu from './UserMenu';
import Breadcrumbs from './Breadcrumbs';
import {getUser,setUser,type OperationalNotification,type UatUser} from '../api';
import {identEmail,identEnabled,identPlatforms,identPortal,identSignOut} from '../security/identAuth';
const users:UatUser[]=['presidente','ggeneral','don','dnacional','dzonal','jregional','coord','asistente','monitor'];
const labels:Record<UatUser,string>={presidente:'Presidente',ggeneral:'Gerente General Ecuador',dlatam:'Director Operaciones LATAM',don:'Director Nacional de Operaciones',dnacional:'Director Nacional de Operaciones',dzonal:'Director Zonal de Operaciones',jregional:'Jefe Regional de Operaciones',coord:'Coordinador de Compañía',monitor:'Monitor',asistente:'Asistente de Operaciones',supervisor:'Supervisor',agente:'Agente',cliente:'Cliente'};
const uatOptions=users.map(u=>({value:u,label:`${labels[u]}${u==='don'?' (OPERACIONES_NACIONAL)':u==='dnacional'?' (DIRECTOR_NACIONAL)':''}`}));
export default function Header({title,page,home,coreContext,onUserChange,onMenuToggle,navOpen=false,onNotification,panicSoundActive=false}:{title:string,page:string,home:string,coreContext?:any,onUserChange:()=>void,onMenuToggle?:()=>void,navOpen?:boolean,onNotification:(item?:OperationalNotification)=>void,panicSoundActive?:boolean}){
  // Con IDENT: la persona y su Rol vienen del login de IDENT; "← Plataformas" solo si tiene 2 o mas Sistemas.
  const [plataformas,setPlataformas]=useState(0);
  useEffect(()=>{if(identEnabled())identPlatforms().then(p=>setPlataformas(p?.count??0))},[]);
  return <header className="app-header">
    <div className="app-header-title">
      <button className="mobile-nav-toggle" type="button" aria-label={navOpen?'Cerrar menú':'Abrir menú'} aria-controls="cj-navigation" aria-expanded={navOpen} onClick={onMenuToggle}>{navOpen?<X size={21}/>:<Menu size={21}/>}</button>
      <div><Breadcrumbs page={page} title={title} home={home}/><div className="eyebrow">{coreContext?.country||'Cargando país desde CORE…'} · {coreContext?.territoryCatalogSource||'CORE'}{coreContext?.territorialDatasetVersion?` · ${coreContext.territorialDatasetVersion}`:''}</div><h1 id="cj-page-title" tabIndex={-1}>{title}</h1></div>
    </div>
    <div className="header-actions">
      <Notifications key={getUser()} onOpen={onNotification} panicSoundActive={panicSoundActive}/>
      {/* Menú de usuario del estándar (CAJ-STD-UI-001 §2.4): identidad, Rol, sesión, tema, Plataformas y Cerrar sesión. */}
      {identEnabled()
        ?<UserMenu roleLabel={labels[getUser()]} email={identEmail()} simulated={false} onPlatforms={plataformas>1?identPortal:undefined} onSignOut={identSignOut}/>
        :<>
          <span className="cj-env-chip"><span className="sr-only">Ambiente: </span>UAT</span>
          <UserMenu roleLabel={labels[getUser()]} email="" simulated uatUser={getUser()} uatOptions={uatOptions} onUatUserChange={value=>{setUser(value as UatUser);onUserChange()}}/>
        </>}
    </div>
  </header>
}
