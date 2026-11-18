import {useEffect,useState} from 'react';
import {getUser} from '../api';
import sidebarLogo from '../assets/sgi-comando-logo-sidebar.png';
import {BarChart3,Bell,Building2,ChevronDown,ClipboardList,FileSearch,FileText,Gauge,MapPinned,MessageSquareText,Radio,Settings,ShieldCheck,Users,UserCheck,Warehouse,Map,Network,Smartphone} from 'lucide-react';

type NavItem={name:string;icon:any};
type NavGroup={name:string;icon:any;children:NavItem[]};

const operations:NavGroup={
  name:'Operaciones',icon:ShieldCheck,children:[
    {name:'Territorio',icon:Map},
    {name:'Compañías',icon:Building2},
    {name:'Servicios',icon:MapPinned},
    {name:'Coordinación',icon:Network},
    {name:'Asignaciones',icon:Users},
    {name:'Consola',icon:Bell},
    {name:'Bitácora',icon:FileText},
    {name:'Consignas',icon:ClipboardList},
    {name:'Simulador Agente (UAT)',icon:Smartphone}, // TEMPORAL (demo UAT)
    {name:'Novedades',icon:ShieldCheck},
    {name:'Supervisiones',icon:UserCheck},
    {name:'Requerimientos',icon:MessageSquareText},
    {name:'Comunicación',icon:Radio},
  ]
};

const reports:NavGroup={
  name:'Reportes',icon:ClipboardList,children:[
    {name:'Estadísticas',icon:BarChart3},
    {name:'Reportería Ad-Hoc',icon:FileSearch},
  ]
};

function Group({group,active,onChange}:{group:NavGroup;active:string;onChange:(v:string)=>void}){
  const contains=group.children.some((x)=>x.name===active);
  const [open,setOpen]=useState(group.name==='Operaciones'||contains);
  useEffect(()=>{if(contains)setOpen(true)},[contains]);
  const G=group.icon;
  return <div className={`navgroup ${open?'open':''}`}>
    <button title={group.name} aria-label={group.name} className={`groupbutton ${contains?'group-active':''}`} onClick={()=>setOpen((v)=>!v)} aria-expanded={open}>
      <G size={18}/><span>{group.name}</span><ChevronDown className="chevron" size={16}/>
    </button>
    {open&&<div className="submenu">
      {group.children.filter(item => item.name !== 'Comunicación' || !['supervisor','agente','cliente','monitor'].includes(getUser())).map(({name,icon:I})=><button title={name} aria-label={name} aria-current={active===name?'page':undefined} key={name} onClick={()=>onChange(name)} className={active===name?'active':''}><I size={16}/><span>{name}</span></button>)}
    </div>}
  </div>
}

export const SIMULATOR_MENU='Simulador Agente (UAT)';

export default function Sidebar({active,onChange,uatTools,monitorOnly=false,open=false}:{active:string;onChange:(v:string)=>void;uatTools:boolean;monitorOnly?:boolean;open?:boolean}){
  // Herramientas UAT (Simulador de Agente) solo visibles con la bandera UAT del backend.
  const ops={...operations,children:operations.children.filter(c=>uatTools||c.name!==SIMULATOR_MENU)};
  // Monitorista (rol MONITOR): su lugar de trabajo es la Consola (incluye el botón OBSINT).
  if(monitorOnly)return <aside className={`sidebar ${open?'mobile-open':''}`} aria-label="Navegación principal">
    <div className="brand"><img className="brand-logo" src={`${import.meta.env.BASE_URL}sgi-comando-logo-sidebar.png`} alt="SGI: Comando"/><span className="shell-system-name">SGI: Comando</span></div>
    <nav aria-label="Navegación principal"><button title="Consola" aria-label="Consola" aria-current={active==='Consola'?'page':undefined} onClick={()=>onChange('Consola')} className={active==='Consola'?'active':''}><Bell size={18}/><span>Consola</span></button></nav>
  </aside>;
  return <aside className={`sidebar ${open?'mobile-open':''}`} aria-label="Navegación principal">
    <div className="brand"><img className="brand-logo" src={sidebarLogo} alt="SGI: Comando"/><span className="shell-system-name">SGI: Comando</span></div>
    <nav aria-label="Navegación principal">
      <button title="Dashboard" aria-label="Dashboard" aria-current={active==='Dashboard'?'page':undefined} onClick={()=>onChange('Dashboard')} className={active==='Dashboard'?'active':''}><Gauge size={18}/><span>Dashboard</span></button>
      <Group group={ops} active={active} onChange={onChange}/>
      <button title="Recurso Humano" aria-label="Recurso Humano" aria-current={active==='Recurso Humano'?'page':undefined} onClick={()=>onChange('Recurso Humano')} className={active==='Recurso Humano'?'active':''}><Users size={18}/><span>Recurso Humano</span></button>
      <button title="Recurso Material" aria-label="Recurso Material" aria-current={active==='Recurso Material'?'page':undefined} onClick={()=>onChange('Recurso Material')} className={active==='Recurso Material'?'active':''}><Warehouse size={18}/><span>Recurso Material</span></button>
      <Group group={reports} active={active} onChange={onChange}/>
      <button title="Documentación" aria-label="Documentación" aria-current={active==='Documentación'?'page':undefined} onClick={()=>onChange('Documentación')} className={active==='Documentación'?'active':''}><FileText size={18}/><span>Documentación</span></button>
      <button title="Auditoría" aria-label="Auditoría" aria-current={active==='Auditoría'?'page':undefined} onClick={()=>onChange('Auditoría')} className={active==='Auditoría'?'active':''}><ShieldCheck size={18}/><span>Auditoría</span></button>
      <button title="Configuración" aria-label="Configuración" aria-current={active==='Configuración'?'page':undefined} onClick={()=>onChange('Configuración')} className={active==='Configuración'?'active':''}><Settings size={18}/><span>Configuración</span></button>
    </nav>
    <div className="version version-ledger" aria-label="Versiones de verticales">
      <div><span>TER v1.0</span><b>FROZEN</b></div>
      <div><span>COM v1.1.3</span><b>FROZEN</b></div>
      <div><span>ASI v0.7.4</span><b>FROZEN</b></div>
      <div><span>SER v0.10.10</span><b>FROZEN</b></div>
      <div><span>COO v0.1</span><b>FROZEN</b></div>
      <div><span>BIT v0.1</span><b>FROZEN</b></div>
      <div><span>CNS v0.1.2</span><b>FROZEN</b></div>
      <div><span>NOV v0.1</span><b>FROZEN</b></div>
      <div><span>CSL v0.1</span><em>UAT</em></div>
    </div>
  </aside>
}
