import {useRef} from 'react';
import {NavLink} from '../app/NavLink';
import {SIMULATOR_MENU} from '../app/routes';
import {SidebarGroup,type NavGroup} from './SidebarGroup';
import {useModal} from '../ui/useModal';
import {getUser} from '../api';
import sidebarLogo from '../assets/sgi-comando-logo-sidebar.png';
import {BarChart3,Bell,Building2,ChevronDown,ClipboardList,FileChartColumn,FileSearch,FileText,Gauge,MapPinned,MessageSquareText,Radio,Settings,ShieldCheck,Users,UserCheck,Warehouse,Map,Network,Smartphone,X,PanelLeftClose,PanelLeftOpen,ChartNoAxesCombined} from 'lucide-react';


const operations:NavGroup={
  name:'Operaciones',icon:ShieldCheck,children:[
    {name:'Territorio',icon:Map},
    {name:'Compañías',icon:Building2},
    {name:'Servicios',icon:MapPinned},
    {name:'Coordinación',icon:Network},
    {name:'Asignaciones',icon:Users},
    {name:'Dotación',icon:Users,children:[{name:'Subutilización',icon:ChartNoAxesCombined}]},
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
    {name:'Reportería OBSINT',icon:FileChartColumn},
  ]
};

export {SIMULATOR_MENU} from '../app/routes';

export default function Sidebar({active,onChange,uatTools,monitorOnly=false,open=false,onClose,mobile,compact,onToggle}:{
  active:string;onChange:(value:string)=>void;uatTools:boolean;monitorOnly?:boolean;open?:boolean;onClose:()=>void;mobile:boolean;compact:boolean;onToggle:()=>void;
}){
  const sidebarRef=useRef<HTMLElement>(null);
  const closeRef=useRef<HTMLButtonElement>(null);
  useModal(sidebarRef,closeRef,onClose,mobile&&open);
  const ops={...operations,children:operations.children.filter(item=>(uatTools||item.name!==SIMULATOR_MENU)&&(item.name!=='Comunicación'||!['supervisor','agente','cliente','monitor'].includes(getUser())))};
  const item=(name:string,Icon:typeof Gauge,label:string=name)=><NavLink key={name} page={name} title={label} aria-label={label} aria-current={active===name?'page':undefined} onNavigate={onChange} className={active===name?'active':''}><Icon size={20} aria-hidden="true"/><span>{label}</span></NavLink>;
  return <aside ref={sidebarRef} inert={mobile&&!open} id="cj-navigation" className={`sidebar ${mobile&&open?'mobile-open':''}`} role={mobile&&open?'dialog':undefined} aria-modal={mobile&&open||undefined} aria-label="Navegación principal">
    <button ref={closeRef} type="button" className="cj-mobile-nav-close" onClick={onClose}><X size={20} aria-hidden="true"/><span>Cerrar menú</span></button>
    <div className="cj-sidebar-content">
      <div className="brand"><img className="brand-logo" src={monitorOnly?import.meta.env.BASE_URL+'sgi-comando-logo-sidebar.png':sidebarLogo} alt="SGI: Comando"/><span className="shell-system-name">SGI: Comando</span></div>
      <nav aria-label="Navegación principal">
        {monitorOnly?<>{item('Consola',Bell)}{item('Comunicación',Radio)}</>:<>
          {item('Dashboard',Gauge,'Comando')}
          <SidebarGroup group={ops} active={active} onChange={onChange} compact={compact}/>
          {item('Recurso Humano',Users)}
          {item('Recurso Material',Warehouse)}
          <SidebarGroup group={reports} active={active} onChange={onChange} compact={compact}/>
          {item('Documentación',FileText)}
          {item('Auditoría',ShieldCheck)}
          {item('Configuración',Settings)}
        </>}
      </nav>
      {!monitorOnly&&<>    <div className="version version-ledger" aria-label="Versiones de verticales">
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
</>}
    </div>
    {!mobile&&<button type="button" className="cj-sidebar-toggle" aria-label={compact?'Expandir menú':'Colapsar menú'} title={compact?'Expandir menú':'Colapsar menú'} aria-controls="cj-navigation" aria-expanded={!compact} onClick={onToggle}>
      {compact?<PanelLeftOpen size={20} aria-hidden="true"/>:<PanelLeftClose size={20} aria-hidden="true"/>}<span>{compact?'Expandir menú':'Colapsar menú'}</span>
    </button>}
  </aside>;
}
