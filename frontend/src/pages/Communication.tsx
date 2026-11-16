import { useState } from 'react';
import { ArrowLeft, CalendarDays, Camera, CheckCheck, ChevronDown, CornerUpLeft, Image, Info, Mail, MessageCircle, MessageSquare, MessagesSquare, Paperclip, RefreshCw, Search, Send, Shield, SquarePen, UserRound, Users, VenetianMask } from 'lucide-react';
import logo from '../assets/sgi-comando-logo-light.png';
import './Communication.css';

// Simulación en memoria: no consulta servicios ni envía mensajes reales.
const agents = [
  { name: 'Bailon Leon Jhonny Ramon', initials: 'BL', point: 'Acceso Principal', post: 'Guardia', text: 'Confirmo, ronda iniciada en Acceso Principal sin novedad.', time: '10:18 a. m.', unread: true, color: 'blue' },
  { name: 'Torres Valencia José', initials: 'TV', point: 'Garita Norte', post: 'Supervisor', text: 'Recibido, en ejecución.', time: '10:12 a. m.', color: 'sand' },
  { name: 'Cuenca Morales Ana', initials: 'CM', point: 'Patio de Maniobras', post: 'Guardia', text: 'Ronda completada en Garita Norte. Sin novedades.', time: 'Ayer, 08:45 p. m.', color: 'lavender' },
  { name: 'Rejas Pérez Carlos', initials: 'RP', point: 'Control Vehicular', post: 'Operador', text: 'Todo conforme.', time: 'Ayer, 06:30 p. m.', color: 'mint' },
  { name: 'Arellano Castro Luis', initials: 'AC', point: 'Garita Norte', post: 'Guardia', text: 'Solicitud de apoyo atendida.', time: 'Ayer, 05:12 p. m.', color: 'sand' },
  { name: 'Vera Sánchez Diego', initials: 'VS', point: 'Acceso Principal', post: 'Guardia', text: 'Recibido, muchas gracias.', time: 'Ayer, 04:20 p. m.', color: 'blue' },
];
const demoAgents = agents.map((agent, index) => ({ ...agent, index, company: index === 5 ? 'Seguridad Integral Demo S.A.' : 'Acero Caribe S.A.', client: index === 2 || index === 3 ? 'Terminal Caribe' : 'Centro Logístico Caribe', date: index < 2 ? '2026-11-12' : '2026-11-11' }));
type DemoAgent = typeof demoAgents[number];
type Filters = { client: string; point: string; post: string };
const emptyFilters: Filters = { client: 'Todos', point: 'Todos', post: 'Todos' };
const matches = (agent: DemoAgent, filters: Filters) => (Object.keys(filters) as (keyof Filters)[]).every(key => filters[key] === 'Todos' || filters[key] === agent[key]);
const searchName = (name: string, query: string) => name.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().includes(query.normalize('NFD').replace(/[\u0300-\u036f]/g, '').trim().toLowerCase());
type SampleMessage = { agentIndex: number; text: string; mode: 'anonymous' | 'bidirectional'; time: string; date: string };
type View = 'welcome' | 'compose' | 'chat';
type Audience = 'all' | 'filter' | 'manual';

function VisualSelect({ label, value, options = [], onChange }: { label: string; value: string; options?: string[]; onChange: (value: string) => void }) {
  return <label className="comm-field"><span>{label}</span><span className="comm-select"><select value={value} onChange={event => onChange(event.target.value)} aria-label={label}>{[...new Set([value, ...options])].map(option => <option key={option}>{option}</option>)}</select><ChevronDown size={13} /></span></label>;
}

function Avatar({ index, small = false }: { index: number; small?: boolean }) {
  const agent = agents[index];
  return <span className={`comm-avatar ${agent.color} ${small ? 'small' : ''}`} aria-hidden="true">{small ? <UserRound size={14} /> : agent.initials}</span>;
}

export default function Communication() {
  const [view, setView] = useState<View>('welcome');
  const [audience, setAudience] = useState<Audience>('all');
  const [mode, setMode] = useState<'anonymous' | 'bidirectional'>('anonymous');
  const [active, setActive] = useState(0);
  const [selected, setSelected] = useState<number[]>(agents.map((_, i) => i));
  const [draft, setDraft] = useState('');
  const [chatDraft, setChatDraft] = useState('');
  const [chatMode, setChatMode] = useState<SampleMessage['mode']>('bidirectional');
  const [company, setCompany] = useState('Acero Caribe S.A.');
  const [filters, setFilters] = useState<Filters>(emptyFilters);
  const [recipientFilters, setRecipientFilters] = useState<Filters>(emptyFilters);
  const [conversationQuery, setConversationQuery] = useState('');
  const [agentQuery, setAgentQuery] = useState('');
  const [dateOpen, setDateOpen] = useState(false);
  const [dateFrom, setDateFrom] = useState('');
  const [dateTo, setDateTo] = useState('');
  const [messages, setMessages] = useState<SampleMessage[]>([]);
  const [notice, setNotice] = useState('');
  const companyAgents = demoAgents.filter(item => item.company === company);
  const inDateRange = (date: string) => (!dateFrom || date >= dateFrom) && (!dateTo || date <= dateTo);
  const dateValid = !dateFrom || !dateTo || dateFrom <= dateTo;
  const scopedAgents = companyAgents.filter(item => matches(item, filters));
  const visibleConversations = scopedAgents.filter(item => searchName(item.name, conversationQuery) && dateValid && (inDateRange(item.date) || messages.some(message => message.agentIndex === item.index && inDateRange(message.date))));
  const recipientAgents = companyAgents.filter(item => audience === 'filter' ? matches(item, recipientFilters) : searchName(item.name, agentQuery));
  const recipients = audience === 'all' ? companyAgents : (audience === 'manual' ? companyAgents : recipientAgents).filter(item => selected.includes(item.index));
  const filteredSentMessages = messages.filter(message => scopedAgents.some(item => item.index === message.agentIndex) && inDateRange(message.date) && dateValid);
  const initialConversationCount = scopedAgents.filter(item => inDateRange(item.date) && dateValid).length;
  const canSend = draft.trim().length > 0 && draft.length <= 500 && recipients.length > 0;
  const canChatSend = chatDraft.trim().length > 0 && chatDraft.length <= 500;
  const agent = agents[active];
  const changeCompany = (value: string) => { setCompany(value); setFilters(emptyFilters); setRecipientFilters(emptyFilters); setSelected(demoAgents.filter(item => item.company === value).map(item => item.index)); setAgentQuery(''); setConversationQuery(''); setView('welcome'); setDraft(''); setChatDraft(''); setNotice(''); };
  const updateFilters = (current: Filters, key: keyof Filters, value: string): Filters => key === 'client' ? { client: value, point: 'Todos', post: 'Todos' } : key === 'point' ? { ...current, point: value, post: 'Todos' } : { ...current, post: value };
  const filterControls = (current: Filters, update: (value: Filters) => void) => (['client', 'point', 'post'] as const).map((key, index) => {
    const available = companyAgents.filter(item => (key === 'client' || current.client === 'Todos' || item.client === current.client) && (key !== 'post' || current.point === 'Todos' || item.point === current.point));
    return <VisualSelect key={key} label={['Cliente', 'Punto', 'Puesto'][index]} value={current[key]} options={['Todos', ...new Set(available.map(item => item[key]))]} onChange={value => update(updateFilters(current, key, value))} />;
  });
  const compose = () => { setDraft(''); setNotice(''); setView('compose'); };
  const sendSample = (text: string, targets: DemoAgent[], selectedMode: SampleMessage['mode']) => {
    if (!text.trim() || text.length > 500 || targets.length === 0) return;
    const now = new Date();
    const time = new Intl.DateTimeFormat('es-CO', { hour: '2-digit', minute: '2-digit', timeZone: 'America/Bogota' }).format(now);
    const date = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Bogota', year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
    setMessages(previous => [...previous, ...targets.map(item => ({ agentIndex: item.index, text: text.trim(), mode: selectedMode, time, date }))]);
    setActive(targets[targets.length - 1].index); setView('chat'); setDraft(''); setChatDraft('');
    setFilters(emptyFilters); setConversationQuery(''); setDateFrom(''); setDateTo('');
    setNotice(`Envío simulado a ${targets.length} ${targets.length === 1 ? 'agente' : 'agentes'}. Solo visible durante esta sesión; no se enviaron mensajes reales.`);
  };

  return <div className="comm-page">
    <div className="comm-intro"><p>Gestión de mensajes con agentes de seguridad de sus compañías.</p><span><span className="comm-demo-dot" />Prueba local · datos de muestra</span></div>
    {notice && <div className="comm-demo-notice" role="status">{notice}<button type="button" aria-label="Cerrar aviso" onClick={() => setNotice('')}>×</button></div>}
    <div className="comm-metrics">
      <div className="comm-metric blue"><span className="comm-metric-icon"><Mail size={26} /></span><div><span>Mensajes totales</span><div className="comm-metric-value"><strong>{initialConversationCount * 3 + filteredSentMessages.length}</strong></div></div></div>
      <div className="comm-metric green"><span className="comm-metric-icon"><Send size={25} /></span><div><span>Enviados</span><div className="comm-metric-value"><strong>{initialConversationCount * 2 + filteredSentMessages.length}</strong></div></div></div>
      <div className="comm-metric blue"><span className="comm-metric-icon"><CheckCheck size={28} /></span><div className="comm-metric-content"><span>Leídos</span><div className="comm-metric-value"><strong>{initialConversationCount * 2}</strong></div></div></div>
      <div className="comm-metric amber"><span className="comm-metric-icon"><CornerUpLeft size={26} /></span><div><span>Respuestas nuevas</span><div className="comm-metric-value"><strong>{scopedAgents.filter(item => item.unread && inDateRange(item.date) && dateValid).length}</strong></div></div></div>
    </div>

    <div className="comm-filters">
      <VisualSelect label="Compañía" value={company} options={[...new Set(demoAgents.map(item => item.company))]} onChange={changeCompany} />
      {filterControls(filters, value => { setFilters(value); if (view === 'chat') setView('welcome'); })}
      <div className="comm-date-control"><button className="comm-date" type="button" aria-expanded={dateOpen} onClick={() => setDateOpen(!dateOpen)}><CalendarDays size={16} /><span>{dateFrom || dateTo ? 'Fechas seleccionadas' : 'Todas las fechas'}</span><ChevronDown size={13} /></button>
        {dateOpen && <div className="comm-date-popover"><label>Desde<input type="date" value={dateFrom} max={dateTo || undefined} onChange={event => { setDateFrom(event.target.value); if (view === 'chat') setView('welcome'); }} /></label><label>Hasta<input type="date" value={dateTo} min={dateFrom || undefined} onChange={event => { setDateTo(event.target.value); if (view === 'chat') setView('welcome'); }} /></label>{!dateValid && <span role="alert">La fecha inicial debe ser anterior a la final.</span>}<button type="button" className="comm-button" onClick={() => { setDateFrom(''); setDateTo(''); }}>Limpiar fechas</button><button type="button" className="comm-button" onClick={() => setDateOpen(false)}>Cerrar</button></div>}
      </div>
      <button className="comm-button comm-refresh" type="button" onClick={() => setNotice('Datos de prueba actualizados. Los filtros se aplican automáticamente; no se consultó el servidor.')}><RefreshCw size={15} />Actualizar</button>
    </div>

    <div className="comm-workspace">
      <aside className="comm-inbox" aria-label="Conversaciones de muestra">
        <div className="comm-inbox-heading"><h2><MessageCircle size={23} />Todos</h2><button className="comm-icon-button primary" type="button" aria-label="Redactar mensaje" onClick={compose}><SquarePen size={19} /></button></div>
        <label className="comm-search"><Search size={16} /><input aria-label="Buscar conversación" placeholder="Buscar conversación…" value={conversationQuery} onChange={event => setConversationQuery(event.target.value)} /></label>
        <div className="comm-conversations">
          {visibleConversations.map(item => { const last = filteredSentMessages.filter(message => message.agentIndex === item.index).at(-1); return <button key={item.index} type="button" className={`comm-conversation ${active === item.index ? 'selected' : ''}`} onClick={() => { setActive(item.index); setChatDraft(''); setView('chat'); }}>
            <Avatar index={item.index} /><span className="comm-conversation-body"><strong>{item.name}</strong><span>{last ? `Tú: ${last.text}` : item.text}</span></span><span className="comm-conversation-meta"><time>{last?.time || item.time}</time>{item.unread ? <b>1</b> : last ? <Send size={14} /> : <CheckCheck size={17} />}</span>
          </button>; })}
          {visibleConversations.length === 0 && <p className="comm-no-results">No hay conversaciones con los filtros seleccionados.</p>}
        </div>
        <div className="comm-inbox-note"><Shield size={13} />Comunicación individual con sus agentes</div>
      </aside>

      <div className={`comm-detail comm-${view}`}>
        {view === 'welcome' && <div className="comm-welcome-content">
          <img className="comm-welcome-logo" src={logo} alt="SGI Comando" />
          <div className="comm-message-illustration" aria-hidden="true"><MessagesSquare size={100} strokeWidth={1.25} /><span>•••</span></div>
          <h2>Sistema de Comunicación con Agentes</h2>
          <p>Envía y recibe mensajes de forma directa y segura con los agentes de seguridad de tus compañías. Mantén la coordinación, seguimiento y reporte de novedades en tiempo real.</p>
          <div className="comm-welcome-features"><div><Send size={25} /><span>Mensajes directos<br />con agentes</span></div><div><CheckCheck size={27} /><span>Confirmación<br />de lectura</span></div><div><CornerUpLeft size={25} /><span>Respuestas<br />en tiempo real</span></div></div>
          <button className="comm-button primary" type="button" onClick={compose}><SquarePen size={17} />Redactar mensaje</button>
        </div>}

        {view === 'compose' && <div className="comm-compose-content">
          <div className="comm-detail-heading"><button className="comm-icon-button" type="button" aria-label="Volver" onClick={() => setView('welcome')}><ArrowLeft size={16} /></button><h2><Send size={20} />Redactar mensaje</h2></div>
          <fieldset className="comm-step"><legend><b>1</b><span>Destinatarios<small>Selecciona a los agentes que recibirán el mensaje.</small></span></legend>
            <div className="comm-options comm-audience-options">
              {([{ id: 'all', title: 'Todos los agentes', text: 'Envía el mensaje a todos los agentes de la compañía.', icon: Users }, { id: 'filter', title: 'Agentes por filtro', text: 'Filtra por cliente, punto y puesto.', icon: Shield }, { id: 'manual', title: 'Seleccionar agentes', text: 'Elige uno o más agentes de la lista.', icon: UserRound }] as const).map(option => <label key={option.id} className={`comm-option ${audience === option.id ? 'chosen' : ''}`}><input type="radio" name="comm-audience" value={option.id} checked={audience === option.id} onChange={() => setAudience(option.id)} /><option.icon size={19} /><span><strong>{option.title}</strong><small>{option.text}</small></span></label>)}
            </div>
            {audience === 'filter' && <div className="comm-recipient-filters">{filterControls(recipientFilters, setRecipientFilters)}</div>}
            {audience === 'manual' && <label className="comm-search comm-agent-search"><Search size={15} /><input aria-label="Buscar agente" placeholder="Buscar agente…" value={agentQuery} onChange={event => setAgentQuery(event.target.value)} /></label>}
            {audience !== 'all' && <><div className="comm-agent-table-wrap"><table className="comm-agent-table"><thead><tr><th><input type="checkbox" aria-label="Seleccionar todos los agentes visibles" disabled={recipientAgents.length === 0} checked={recipientAgents.length > 0 && recipientAgents.every(item => selected.includes(item.index))} onChange={e => setSelected(e.target.checked ? [...new Set([...selected, ...recipientAgents.map(item => item.index)])] : selected.filter(index => !recipientAgents.some(item => item.index === index)))} /></th><th>Agentes ({recipientAgents.length})</th><th>Punto</th><th>Puesto</th><th>Estado</th></tr></thead><tbody>{recipientAgents.map(item => <tr key={item.index}><td><input type="checkbox" aria-label={`Seleccionar a ${item.name}`} checked={selected.includes(item.index)} onChange={e => setSelected(e.target.checked ? [...new Set([...selected, item.index])] : selected.filter(value => value !== item.index))} /></td><td><span className="comm-agent-name"><Avatar index={item.index} small />{item.name}</span></td><td>{item.point}</td><td>{item.post}</td><td><span className="comm-shift"><i />En turno</span></td></tr>)}{recipientAgents.length === 0 && <tr><td colSpan={5}>No hay agentes con los filtros seleccionados.</td></tr>}</tbody></table></div><div className="comm-selection-summary"><span>{recipients.length} agentes seleccionados</span><button type="button" onClick={() => setSelected([])}>Limpiar selección</button></div></>}
            {audience === 'all' && <p className="comm-all-summary"><Users size={15} />{recipients.length} destinatarios de muestra</p>}
          </fieldset>
          <fieldset className="comm-step"><legend><b>2</b><span>Configuración del envío</span></legend><div className="comm-options comm-mode-options"><label className={`comm-option ${mode === 'anonymous' ? 'chosen' : ''}`}><input type="radio" name="comm-mode" checked={mode === 'anonymous'} onChange={() => setMode('anonymous')} /><VenetianMask size={25} /><span><strong>Unidireccional (Anónimo)</strong><small>El mensaje se envía sin identificar al remitente y no permite respuestas.</small></span></label><label className={`comm-option ${mode === 'bidirectional' ? 'chosen' : ''}`}><input type="radio" name="comm-mode" checked={mode === 'bidirectional'} onChange={() => setMode('bidirectional')} /><span className="comm-direction-icon">⇄</span><span><strong>Bidireccional (Respuesta posible)</strong><small>El mensaje se envía identificando al remitente y permite la respuesta del agente.</small></span></label></div></fieldset>
          <fieldset className="comm-step comm-text-step"><legend><b>3</b><span>Mensaje<small>Escribe el mensaje que se enviará a los agentes.</small></span></legend><textarea aria-label="Mensaje de muestra" placeholder="Escribe aquí tu mensaje…" maxLength={500} value={draft} onChange={e => setDraft(e.target.value)} /><span className="comm-character-count">{draft.length}/500</span></fieldset>
          <div className="comm-compose-footer"><div className="comm-attachments"><button className="comm-button" type="button" disabled><Paperclip size={16} />Adjuntar archivo</button><button className="comm-button" type="button" disabled><Image size={16} />Adjuntar imagen</button></div><div className="comm-compose-actions"><button className="comm-button" type="button" onClick={() => { setDraft(''); setView('welcome'); }}>Cancelar</button><button className="comm-button primary" type="button" disabled={!canSend} onClick={() => sendSample(draft, recipients, mode)} title={canSend ? 'Simular envío local' : 'Escribe un mensaje y selecciona al menos un agente'}><Send size={17} />Enviar</button></div></div>
        </div>}

        {view === 'chat' && <div className="comm-chat-content">
          <div className="comm-chat-heading"><button className="comm-icon-button" type="button" aria-label="Volver a bienvenida" onClick={() => setView('welcome')}><ArrowLeft size={17} /></button><Avatar index={active} /><div><h2>{agent.name}</h2><p><span>Punto: <b>{agent.point}</b></span><span>Puesto: <b>{agent.post}</b></span></p></div><span className="comm-chat-info" title="Conversación de muestra"><Info size={19} /></span></div>
          <div className="comm-chat-messages"><span className="comm-chat-day">{demoAgents[active].date === '2026-11-12' ? '12 de noviembre de 2026' : '11 de noviembre de 2026'}</span><div className="comm-bubble outgoing"><span className="comm-anonymous"><VenetianMask size={13} />Anónima</span><p>Recuerde portar su identificación y mantener actualizado el registro de novedades durante su turno.</p><span className="comm-message-time">09:45 a. m.<CheckCheck size={16} /></span></div><div className="comm-bubble outgoing"><p>Buen día. Por favor, confirmar el inicio de la ronda en su punto asignado y reportar cualquier novedad.</p><span className="comm-message-time">10:15 a. m.<CheckCheck size={16} /></span></div><div className="comm-bubble incoming"><strong>{agent.name}</strong><p>{agent.text}</p><span className="comm-message-time">10:18 a. m.</span></div>{messages.filter(message => message.agentIndex === active && inDateRange(message.date)).map((message, index) => <div key={index} className="comm-bubble outgoing">{message.mode === 'anonymous' && <span className="comm-anonymous"><VenetianMask size={13} />Anónima</span>}<p>{message.text}</p><span className="comm-message-time">{message.date} · {message.time} · Simulado<Send size={13} /></span></div>)}<div className="comm-chat-sample"><MessageSquare size={14} />Prueba local · sin entrega ni lectura real</div></div>
          <div className="comm-chat-composer"><button className="comm-icon-button" type="button" disabled aria-label="Adjuntar archivo no disponible"><Paperclip size={20} /></button><button className="comm-icon-button" type="button" disabled aria-label="Adjuntar imagen no disponible"><Image size={20} /></button><button className="comm-icon-button" type="button" disabled aria-label="Cámara no disponible"><Camera size={20} /></button><select className="comm-chat-mode" aria-label="Modalidad del mensaje de chat" value={chatMode} onChange={event => setChatMode(event.target.value as SampleMessage['mode'])}><option value="bidirectional">Bidireccional</option><option value="anonymous">Anónimo</option></select><input aria-label="Redactar en conversación de muestra" placeholder="Escribe un mensaje…" maxLength={500} value={chatDraft} onChange={event => setChatDraft(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && !event.nativeEvent.isComposing && canChatSend) { event.preventDefault(); sendSample(chatDraft, [demoAgents[active]], chatMode); } }} /><button className="comm-icon-button primary" type="button" disabled={!canChatSend} onClick={() => sendSample(chatDraft, [demoAgents[active]], chatMode)} aria-label="Enviar mensaje de prueba"><Send size={19} /></button></div>
        </div>}
      </div>
    </div>
  </div>;
}
