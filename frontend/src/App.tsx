import ReceivedPointChats from './communication/ReceivedPointChats';
import { identEnabled, identRoles } from './security/identAuth';
import { useEffect, useMemo, useRef, useState } from 'react';
import Sidebar, { SIMULATOR_MENU } from './components/Sidebar';
import { api, getUser, isMonitor, isReadOnly, type OperationalNotification } from './api';
import { setCountryTimeZone } from './utils/countryDate';
import {useAppNavigation} from './app/useAppNavigation';
import {NavigationContext} from './app/navigationContext';
import {BreadcrumbProvider} from './app/breadcrumbs';
import {NavLink} from './app/NavLink';
import {SYSTEM_NAME} from './app/routes';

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
import EscortTracking from './pages/EscortTracking';
import AuditPage from './pages/AuditPage';
import Requerimientos from './pages/Requerimientos';
import RecursoMaterial from './pages/RecursoMaterial';
import RecursoHumano from './pages/RecursoHumano';
import Placeholder from './pages/Placeholder';
import Communication from './pages/Communication';
import AgentSimulator from './pages/AgentSimulator';
import Documentation from './pages/Documentation';
import OperationalReports from './pages/OperationalReports';
import ObsintManagerialReports from './pages/ObsintManagerialReports';
import UniformColumnBadges from './components/UniformColumnBadges';
import {useSidebarLayout} from './ui/useSidebarLayout';
import './responsive.css';
import '@fontsource-variable/inter';
import './ui/base.css';
import './ui/Shell.css';
import {startReadOnlyUi} from './lib/readOnlyUi';
import {errorMessage as describeError} from './lib/errors';

/** §3.5: el título (h1) va en la cabecera de cada página. Excepción: pantallas que hoy no muestran un título propio; en ellas lo conserva la barra superior. */
const PAGE_TITLE_IN_HEADER=new Set<string>([]);
/** La alarma crítica se escucha en cualquier menú por quienes pueden consultar alarmas en Consola. */
const PANIC_ALARM_ROLES=new Set(['PRESIDENTE','GERENCIA_GENERAL','DIRECTOR_OPERACIONES_LATAM','DIRECTOR_OPERACIONES_NACIONAL','DIRECTOR_NACIONAL','DIRECTOR_ZONAL','JEFE_REGIONAL','COORDINADOR_COMPANIA','ASISTENTE_COORDINACION','SUPERVISOR_SEGURIDAD','MONITOR']);
const PANIC_ALARM_PROFILES=new Set(['presidente','ggeneral','dlatam','don','dnacional','dzonal','jregional','coord','asistente','supervisor','monitor']);

export default function App() {
  // El monitorista (rol MONITOR) entra directo a la Consola; el resto, al Dashboard.
  const home = () => isMonitor() ? 'Consola' : 'Dashboard';
  const monitor=isMonitor();
  const panicSoundActive=identEnabled()?identRoles().some(role=>PANIC_ALARM_ROLES.has(role)):PANIC_ALARM_PROFILES.has(getUser());
  const router=useAppNavigation(monitor);
  const active=router.snapshot.route?.name??'';
  // El monitorista ve la Consola y Comunicación; `monitorConsole` es verdadero cuando está en la Consola.
  const monitorConsole=monitor&&active!=='Comunicación';
  const {attentionCase='',conversationId='',companyId='',notificationId='',employeeId=''}=router.snapshot.context;
  const notificationTarget=useMemo(()=>notificationId?{id:notificationId}:null,[notificationId,router.snapshot.revision]);
  const [userRevision, setUserRevision] = useState(0);
  const readOnly=isReadOnly();
  useEffect(()=>readOnly?startReadOnlyUi():undefined,[readOnly,userRevision]);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const sidebar=useSidebarLayout();
  const mobile=sidebar.mode==='mobile';
  const [uatTools, setUatTools] = useState(false);
  const [featuresReady,setFeaturesReady]=useState(false);
  useEffect(() => {
    let current=true;setFeaturesReady(false);
    api.features().then(f=>{if(current)setUatTools(f.uatTools)}).catch(()=>{if(current)setUatTools(false)}).finally(()=>{if(current)setFeaturesReady(true)});
    return()=>{current=false};
  }, [userRevision]);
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
      if (current) { setCoreError(describeError(error, { fallback: 'No se pudo cargar el contexto de CORE.' })); setCoreLoaded(true); }
    });
    return () => { current = false; };
  }, [userRevision,contextReload]);

  const navigate = async(next:string) => {if(await router.navigate(next))setMobileNavOpen(false)};
  const openAttention = async(target:OperationalNotification['destination'], id:string, companyId = '') => {
    if(await router.navigate(target,{attentionCase:id,conversationId:target==='Comunicación'?id.replace(/^communication:/,''):'',companyId,
      notificationId:target==='Consola'&&id&&!id.startsWith('panic:')?id:''},{force:true}))setMobileNavOpen(false);
  };
  const openEmployee = async(employeeId:string) => {
    if(await router.navigate('Recurso Humano',{employeeId},{force:true}))setMobileNavOpen(false);
  };
  const openNotification = async(item?:OperationalNotification) => {
    const target=item?.destination??'Consola'; const id=item?.id??'';
    if(await router.navigate(target,{attentionCase:id,conversationId:target==='Comunicación'?id.replace(/^communication:/,''):'',companyId:item?.companyId,
      notificationId:target==='Consola'&&id&&!id.startsWith('panic:')?id:''},{force:true}))setMobileNavOpen(false);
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

  const blocked=active==='Comunicación'&&['supervisor','agente','cliente'].includes(getUser());
  const page = blocked
    ? <RouteStatus title="Sin acceso" message="Su rol no tiene acceso a esta pantalla."/>
    : monitorConsole
    ? <ConsolaMonitor initialCaseId={attentionCase} notificationTarget={notificationTarget}/>
    : active === 'Dashboard'
    ? <Dashboard onOpenAttention={openAttention} onOpenEmployee={openEmployee} />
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
        ? <NovedadesExecution initialCaseId={attentionCase} />
      : active === 'Supervisiones'
        ? <Supervisiones />
      : active === 'Custodias'
        ? <EscortTracking />
      : active === 'Requerimientos'
        ? <Requerimientos />
      : active === 'Recurso Humano'
        ? <RecursoHumano key={userRevision} initialEmployeeId={employeeId} />
      : active === 'Recurso Material'
        ? <RecursoMaterial />
      : active === 'Comunicación'
        ? <Communication key={`${userRevision}:${router.snapshot.revision}`} initialConversationId={conversationId} initialCompanyId={companyId} />
      : active === 'Documentación'
        ? <Documentation />
      : active === 'Reportería Ad-Hoc'
        ? <OperationalReports />
      : active === 'Reportería OBSINT'
        ? <ObsintManagerialReports />
      : active === 'Auditoría'
        ? <AuditPage />
      : active === 'Configuración'
        ? <SettingsPage />
      : active === SIMULATOR_MENU
        ? (!featuresReady?<RouteStatus title="Cargando" message="Consultando disponibilidad de herramientas UAT…"/>:uatTools ? <AgentSimulator /> : <RouteStatus title="Herramienta UAT deshabilitada" message="Esta herramienta no está habilitada en el entorno actual."/>)
        : active?<Placeholder name={active} />:<RouteStatus title="Página no encontrada" message="La dirección no corresponde a una pantalla de SGI: Comando."/>;

  const title = blocked?'Sin acceso':monitorConsole?'Consola':router.snapshot.route?.title??'Página no encontrada';
  useEffect(()=>{document.title=`${title} · ${SYSTEM_NAME}`},[title]);

  return (
    <NavigationContext.Provider value={router}><div className="app cj-pilot sgi-shell" data-sidebar-collapsed={sidebar.collapsed} data-sidebar-mode={sidebar.mode}>
      <a className="cj-skip-link" href="#contenido" onClick={event=>{event.preventDefault();document.getElementById('contenido')?.focus()}}>Saltar al contenido</a>
      <UniformColumnBadges />
      <Sidebar active={monitorConsole ? 'Consola' : active} onChange={navigate} uatTools={uatTools} monitorOnly={monitor} open={mobile&&mobileNavOpen} onClose={()=>setMobileNavOpen(false)} mobile={mobile} compact={sidebar.collapsed} onToggle={sidebar.toggle}/>
      <div className={`mobile-nav-backdrop ${mobile&&mobileNavOpen ? 'open' : ''}`} data-cj-modal-backdrop="" aria-hidden="true" onClick={() => setMobileNavOpen(false)} />
      <BreadcrumbProvider scope={`${active}-${userRevision}-${router.snapshot.revision}`}><main>
        <Header title={title} pageTitleInContent={blocked||!PAGE_TITLE_IN_HEADER.has(monitorConsole?'Consola':active)} page={monitorConsole?'Consola':active} home={home()} coreContext={coreContext} panicSoundActive={panicSoundActive} navOpen={mobile&&mobileNavOpen} onMenuToggle={() => setMobileNavOpen(value => !value)} onNotification={openNotification} onUserChange={() => {setCoreLoaded(false);void router.navigate(home(),{},{replace:true});setUserRevision((x) => x + 1)}} />
        {coreError&&<div className="core-bootstrap-message"><span>{coreError}</span><button type="button" onClick={()=>{setCoreLoaded(false);setContextReload(value=>value+1)}}>Reintentar conexión</button></div>}
        {coreContext?.coreSyncStatus==='STALE'&&<div className="core-bootstrap-message stale">Mostrando el último catálogo CORE sincronizado ({coreContext.territorialDatasetVersion}). {coreContext.coreSyncMessage||''}</div>}
        <section id="contenido" tabIndex={-1} aria-label={title} key={`${active}-${userRevision}-${coreContext?.coreCatalogSyncedAt||coreError}`}>{coreLoaded?page:<div className="sr-only" role="status">Cargando…</div>}</section>
      </main></BreadcrumbProvider>
    </div></NavigationContext.Provider>
  );
}

function RouteStatus({title,message}:{title:string;message:string}){
  return <div className="panel"><h1 id="cj-page-title" tabIndex={-1}>{title}</h1><p>{message}</p><NavLink page={isMonitor()?'Consola':'Dashboard'}>Volver al inicio</NavLink></div>;
}
