import ReceivedPointChats from './communication/ReceivedPointChats';
import { identRoles } from './security/identAuth';
import { useEffect, useRef, useState } from 'react';
import Sidebar, { SIMULATOR_MENU } from './components/Sidebar';
import { api, isMonitor, type OperationalNotification } from './api';
import { setCountryTimeZone } from './utils/countryDate';
import { installBackGuard } from './security/identAuth';

import Header from './components/Header';
import Dashboard from './pages/Dashboard';
import Companies from './pages/Companies';
import Services from './pages/Services';
import SettingsPage from './pages/SettingsPage';
import Coordination from './pages/Coordination';
import Assignments from './pages/Assignments';
import Territory from './pages/Territory';
import BitacoraGlobal from './pages/BitacoraGlobal';
import ConsolaMonitor from './pages/ConsolaMonitor';
import ConsignasExecution from './pages/ConsignasExecution';
import NovedadesExecution from './pages/NovedadesExecution';
import Supervisiones from './pages/Supervisiones';
import AuditPage from './pages/AuditPage';
import Requerimientos from './pages/Requerimientos';
import Placeholder from './pages/Placeholder';
import Communication from './pages/Communication';
import AgentSimulator from './pages/AgentSimulator';
import Documentation from './pages/Documentation';
import OperationalReports from './pages/OperationalReports';
import UniformColumnBadges from './components/UniformColumnBadges';
import {useSidebarLayout} from './ui/useSidebarLayout';
import './responsive.css';
import '@fontsource-variable/inter';
import './ui/base.css';
import './ui/Shell.css';

export default function App() {
  // El monitorista (rol MONITOR) entra directo a la Consola; el resto, al Dashboard.
  const home = () => isMonitor() ? 'Consola' : 'Dashboard';
  const [active, setActive] = useState(home);
  const [attentionCase, setAttentionCase] = useState('');
  const [communicationTarget, setCommunicationTarget] = useState({ id: '', companyId: '' });
  const [communicationOpenRevision, setCommunicationOpenRevision] = useState(0);
  const [notificationTarget,setNotificationTarget]=useState<{id:string}|null>(null);
  // "Atras" del navegador con la sesion abierta: se queda en SGI y vuelve al inicio.
  useEffect(() => { installBackGuard(() => setActive(home())); }, []);
  const [userRevision, setUserRevision] = useState(0);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const sidebar=useSidebarLayout();
  const mobile=sidebar.mode==='mobile';
  const [uatTools, setUatTools] = useState(false);
  useEffect(() => { api.features().then(f => setUatTools(f.uatTools)).catch(() => setUatTools(false)); }, [userRevision]);
  const [contextReload, setContextReload] = useState(0);
  const [coreContext, setCoreContext] = useState<any>(null);
  const [coreError, setCoreError] = useState('');
  const [coreLoaded, setCoreLoaded] = useState(false);
  const previousPage = useRef(active);
  const focusPending = useRef(false);
  useEffect(() => {
    if (previousPage.current !== active) focusPending.current = true;
    previousPage.current = active;
    if (!coreLoaded || !focusPending.current) return;
    const frame = requestAnimationFrame(() => {
      document.getElementById('cj-page-title')?.focus({preventScroll:true});
      focusPending.current = false;
    });
    return () => cancelAnimationFrame(frame);
  }, [active, coreLoaded]);

  useEffect(() => {
    let current = true;
    setCoreLoaded(false);
    setCoreContext(null);
    setCoreError('');
    void api.context().then(context => {
      if (current) { setCountryTimeZone(context?.timezone); setCoreContext(context); setCoreLoaded(true); }
    }).catch(error => {
      if (current) { setCoreError(error instanceof Error ? error.message : 'No se pudo cargar el contexto de CORE.'); setCoreLoaded(true); }
    });
    return () => { current = false; };
  }, [userRevision,contextReload]);

  const monitor = isMonitor();
  const navigate = (next:string) => { setCommunicationTarget({ id: '', companyId: '' }); setNotificationTarget(null); setAttentionCase(''); setActive(next); setMobileNavOpen(false); };
  const openAttention = (target:OperationalNotification['destination'], id:string, companyId = '') => { if (target === 'Comunicación') { setCommunicationTarget({ id: id.replace(/^communication:/, ''), companyId }); setCommunicationOpenRevision(value => value + 1); } setNotificationTarget(null); setAttentionCase(id); setActive(target); setMobileNavOpen(false); };
  const openNotification = (item?:OperationalNotification) => {
    const target=item?.destination??'Consola'; const id=item?.id??'';
    if (target === 'Comunicación' && item) { setCommunicationTarget({ id: id.replace(/^communication:/, ''), companyId: item.companyId }); setCommunicationOpenRevision(value => value + 1); }
    setAttentionCase(id);setNotificationTarget(target==='Consola'&&id&&!id.startsWith('panic:')?{id}:null);setActive(target);setMobileNavOpen(false);
  };

  useEffect(() => {
    document.body.classList.toggle('mobile-nav-open', mobileNavOpen);
    if(!mobile&&mobileNavOpen){
      setMobileNavOpen(false);
      document.querySelector<HTMLButtonElement>('.cj-sidebar-toggle')?.focus({preventScroll:true});
    }
    return () => {
      document.body.classList.remove('mobile-nav-open');
    };
  }, [mobileNavOpen,mobile]);

  const page = monitor
    ? <ConsolaMonitor initialCaseId={attentionCase} notificationTarget={notificationTarget}/>
    : active === 'Dashboard'
    ? <Dashboard onOpenAttention={openAttention} />
    : active === 'Territorio'
      ? <Territory coreContext={coreContext} />
    : active === 'Compañías'
      ? <Companies />
      : active === 'Servicios'
        ? <Services />
      : active === 'Coordinación'
        ? <Coordination />
      : active === 'Asignaciones'
        ? <Assignments />
      : active === 'Consola'
        ? <ConsolaMonitor initialCaseId={attentionCase} notificationTarget={notificationTarget}/>
      : active === 'Bitácora'
        ? <BitacoraGlobal />
      : active === 'Consignas'
        ? <ConsignasExecution initialCaseId={attentionCase} />
      : active === 'Novedades'
        ? <NovedadesExecution />
      : active === 'Supervisiones'
        ? <Supervisiones />
      : active === 'Requerimientos'
        ? <Requerimientos />
      : active === 'Comunicación'
        ? <Communication key={`${userRevision}:${communicationOpenRevision}:${communicationTarget.id}:${communicationTarget.companyId}`} initialConversationId={communicationTarget.id} initialCompanyId={communicationTarget.companyId} />
      : active === 'Documentación'
        ? <Documentation />
      : active === 'Reportería Ad-Hoc'
        ? <OperationalReports />
      : active === 'Auditoría'
        ? <AuditPage />
      : active === 'Configuración'
        ? <SettingsPage />
      : active === SIMULATOR_MENU
        ? (uatTools ? <AgentSimulator /> : <Placeholder name="Herramienta UAT deshabilitada" />)
        : <Placeholder name={active} />;

  const title = monitor ? 'Consola' : active === 'Dashboard' ? 'Comando Operacional' : active;

  return (
    <div className="app cj-pilot sgi-shell" data-sidebar-collapsed={sidebar.collapsed} data-sidebar-mode={sidebar.mode}>
      <a className="cj-skip-link" href="#contenido" onClick={event=>{event.preventDefault();document.getElementById('contenido')?.focus()}}>Saltar al contenido</a>
      <UniformColumnBadges />
      <Sidebar active={monitor ? 'Consola' : active} onChange={navigate} uatTools={uatTools} monitorOnly={monitor} open={mobile&&mobileNavOpen} onClose={()=>setMobileNavOpen(false)} mobile={mobile} compact={sidebar.collapsed} onToggle={sidebar.toggle}/>
      <div className={`mobile-nav-backdrop ${mobile&&mobileNavOpen ? 'open' : ''}`} data-cj-modal-backdrop="" aria-hidden="true" onClick={() => setMobileNavOpen(false)} />
      <main>
        {identRoles().some(r => r === "COORDINADOR_COMPANIA" || r === "MONITOR") && <ReceivedPointChats key={userRevision}/>}
        <Header title={title} coreContext={coreContext} panicSoundActive={monitor||active==='Consola'} navOpen={mobile&&mobileNavOpen} onMenuToggle={() => setMobileNavOpen(value => !value)} onNotification={openNotification} onUserChange={() => {setNotificationTarget(null);setAttentionCase('');setCoreLoaded(false);setActive(home());setUserRevision((x) => x + 1)}} />
        {coreError&&<div className="core-bootstrap-message"><span>{coreError}</span><button onClick={()=>{setCoreLoaded(false);setContextReload(value=>value+1)}}>Reintentar conexión</button></div>}
        {coreContext?.coreSyncStatus==='STALE'&&<div className="core-bootstrap-message stale">Mostrando el último catálogo CORE sincronizado ({coreContext.territorialDatasetVersion}). {coreContext.coreSyncMessage||''}</div>}
        <section id="contenido" tabIndex={-1} aria-label={title} key={`${active}-${userRevision}-${coreContext?.coreCatalogSyncedAt||coreError}`}>{coreLoaded?page:<div className="core-bootstrap-message">Cargando contexto del país y catálogos de CORE…</div>}</section>
      </main>
    </div>
  );
}
