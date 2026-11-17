import { useEffect, useRef, useState } from 'react';
import { ArrowLeft, CheckCheck, CornerUpLeft, Mail, MessageCircle, MessagesSquare, Paperclip, RefreshCw, Search, Send, SquarePen } from 'lucide-react';
import { communicationApi as api, communicationError, type Access, type Attachment, type ChatPage, type ConversationPage, type Detail, type Filters, type MessageDetail, type Option, type Recipient, type Scope, type Summary } from '../communication/communicationApi';
import logo from '../assets/sgi-comando-logo-light.png';
import './Communication.css';

type Selection = { clientId: string; pointId: string; postId: string };
const emptySelection: Selection = { clientId: '', pointId: '', postId: '' };
const emptyCatalog: Filters = { companies: [], clients: [], points: [], posts: [] };
const statusLabels: Record<string, string> = { PENDING: 'Pendiente', SENT: 'Enviado', DELIVERED: 'Entregado', READ: 'Leído', FAILED: 'Fallido' };
const dateTime = (value: string | null) => value ? new Intl.DateTimeFormat('es-CO', { dateStyle: 'short', timeStyle: 'short', timeZone: 'America/Bogota' }).format(new Date(value)) : '';
function Select({ label, value, options, onChange, all = true }: { label: string; value: string; options: Option[]; onChange: (value: string) => void; all?: boolean }) {
  return <label className="comm-field"><span>{label}</span><span className="comm-select"><select aria-label={label} value={value} onChange={e => onChange(e.target.value)}><option value="">{all ? 'Todos' : 'Selecciona una compañía'}</option>{options.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></span></label>;
}
function Avatar({ name }: { name: string }) { return <span className="comm-avatar blue" aria-hidden="true">{name.split(' ').filter(Boolean).slice(0, 2).map(part => part[0]).join('')}</span>; }

export default function Communication({ initialConversationId = '', initialCompanyId = '' }: { initialConversationId?: string; initialCompanyId?: string }) {
  const [access, setAccess] = useState<Access | null>(null);
  const [catalog, setCatalog] = useState<Filters>(emptyCatalog);
  const [companyId, setCompanyId] = useState(initialCompanyId);
  const [filters, setFilters] = useState<Selection>(emptySelection);
  const [recipientFilters, setRecipientFilters] = useState<Selection>(emptySelection);
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [query, setQuery] = useState('');
  const [summary, setSummary] = useState<Summary | null>(null);
  const [list, setList] = useState<ConversationPage>({ items: [], nextCursor: null });
  const [recipients, setRecipients] = useState<Recipient[]>([]);
  const [recipientsReady, setRecipientsReady] = useState(false);
  const [activeId, setActiveId] = useState(initialConversationId);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [chat, setChat] = useState<ChatPage>({ items: [], hasMore: false });
  const [view, setView] = useState<'welcome' | 'compose' | 'chat'>(initialConversationId ? 'chat' : 'welcome');
  const [audience, setAudience] = useState<'ALL' | 'FILTER'>('ALL');
  const [mode, setMode] = useState<'ONE_WAY' | 'TWO_WAY'>('ONE_WAY');
  const [draft, setDraft] = useState('');
  const [files, setFiles] = useState<File[]>([]);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [revision, setRevision] = useState(0);
  const [accessRevision, setAccessRevision] = useState(0);
  const [audit, setAudit] = useState<MessageDetail | null>(null);
  const [sentId, setSentId] = useState('');
  // Keep the exact request and upload ids after network failures so a retry cannot duplicate a send.
  const pending = useRef<{ fingerprint: string; key: string; batch: string; clientIds: string[]; attachments?: Attachment[] } | null>(null);
  const context = useRef('');
  context.current = `${companyId}:${view}:${activeId}`;
  const paging = useRef(false);
  const scope: Scope = { companyId, ...filters, from, to };
  const listContext = useRef('');
  listContext.current = JSON.stringify({ ...scope, query });
  const validDates = (!from || !to || from <= to) && (!from || !to || (Date.parse(to) - Date.parse(from)) / 86400000 < 366);
  const report = (reason: unknown) => setError(communicationError(reason));

  useEffect(() => {
    let current = true;
    setLoading(true); setError('');
    void api.access().then(async result => {
      if (!current) return;
      setAccess(result);
      if (!result.enabled) return;
      const values = await api.filters();
      if (current) { setCatalog(values); setCompanyId(previous => previous || values.companies[0]?.id || ''); }
    }).catch(reason => { if (current) report(reason); }).finally(() => { if (current) setLoading(false); });
    return () => { current = false; };
  }, [accessRevision]);

  useEffect(() => {
    if (!access?.enabled || !companyId) return;
    let current = true;
    void api.filters(companyId).then(values => { if (current) setCatalog(values); }).catch(reason => { if (current) report(reason); });
    return () => { current = false; };
  }, [access?.enabled, companyId]);

  useEffect(() => {
    if (!access?.enabled || !companyId || !validDates) return;
    let current = true;
    setLoading(true); setError('');
    const timer = window.setTimeout(() => {
      void Promise.all([api.summary(scope), api.conversations(scope, query)]).then(([metrics, conversations]) => {
        if (current) { setSummary(metrics); setList(conversations); }
      }).catch(reason => { if (current) report(reason); }).finally(() => { if (current) setLoading(false); });
    }, 200);
    return () => { current = false; window.clearTimeout(timer); };
  }, [access?.enabled, companyId, filters, from, to, query, revision, validDates]);

  useEffect(() => {
    setRecipientsReady(false); setRecipients([]);
    if (!access?.enabled || !companyId || view !== 'compose') return;
    let current = true;
    const timer = window.setTimeout(() => {
      // Preview the same recipient scope that the server resolves for ALL or FILTER.
      void api.recipients({ companyId, ...(audience === 'FILTER' ? recipientFilters : {}) })
        .then(values => { if (current) { setRecipients(values); setRecipientsReady(true); } }).catch(reason => { if (current) report(reason); });
    }, 200);
    return () => { current = false; window.clearTimeout(timer); };
  }, [access?.enabled, companyId, view, audience, recipientFilters, revision]);

  useEffect(() => {
    setDetail(null); setChat({ items: [], hasMore: false });
  }, [activeId]);
  useEffect(() => {
    if (!access?.enabled || !activeId || view !== 'chat') return;
    let current = true;
    void Promise.all([api.conversation(activeId), api.messages(activeId)]).then(async ([header, messages]) => {
      if (!current) return;
      setDetail(header);
      // Polling retains older pages already loaded by the user.
      setChat(previous => {
        const first = messages.items[0];
        const older = first ? previous.items.filter(item => item.sentAt < first.sentAt && !messages.items.some(next => next.id === item.id)) : [];
        return { items: [...older, ...messages.items], hasMore: older.length ? previous.hasMore : messages.hasMore };
      });
      const last = messages.items.at(-1);
      if (header.unreadReplies && last) {
        await api.read(activeId, last.id);
        if (current) { setDetail(previous => previous && { ...previous, unreadReplies: 0 }); setRevision(value => value + 1); }
      }
    }).catch(reason => { if (current) report(reason); });
    return () => { current = false; };
  }, [access?.enabled, activeId, view, revision]);

  useEffect(() => {
    if (!access?.enabled) return;
    let current = true, running = false;
    let cursor: string | undefined;
    const poll = async () => {
      if (document.visibilityState !== 'visible' || running) return;
      running = true;
      try {
        const changes = await api.changes(cursor);
        if (!current) return;
        cursor = changes.cursor;
        if (changes.conversationIds.length) setRevision(value => value + 1);
      } catch (reason) { if (current) report(reason); }
      finally { running = false; }
    };
    void poll();
    const timer = window.setInterval(() => void poll(), 15000);
    document.addEventListener('visibilitychange', poll);
    return () => { current = false; window.clearInterval(timer); document.removeEventListener('visibilitychange', poll); };
  }, [access?.enabled]);

  const resetDraft = () => { setDraft(''); setFiles([]); pending.current = null; };
  const changeCompany = (id: string) => { setCompanyId(id); setCatalog(previous => ({ ...emptyCatalog, companies: previous.companies })); setFilters(emptySelection); setRecipientFilters(emptySelection); setSummary(null); setList({ items: [], nextCursor: null }); setActiveId(''); setView('welcome'); setSentId(''); setAudit(null); resetDraft(); };
  const openChat = (id: string) => { setActiveId(id); setView('chat'); resetDraft(); setError(''); };
  const filterControls = (values: Selection, update: (value: Selection) => void) => <>
    <Select label="Cliente" value={values.clientId} options={catalog.clients} onChange={clientId => update({ clientId, pointId: '', postId: '' })} />
    <Select label="Punto" value={values.pointId} options={catalog.points.filter(item => !values.clientId || item.parentId === values.clientId)} onChange={pointId => update({ ...values, pointId, postId: '' })} />
    <Select label="Puesto" value={values.postId} options={catalog.posts.filter(item => values.pointId ? item.parentId === values.pointId : !values.clientId || catalog.points.some(point => point.id === item.parentId && point.parentId === values.clientId))} onChange={postId => update({ ...values, postId })} />
  </>;
  const addFiles = (chosen: File[]) => {
    if (!access) return;
    const limits = access.attachments;
    if (files.length + chosen.length > limits.maxFiles) { setError(`Puedes adjuntar hasta ${limits.maxFiles} archivos.`); return; }
    for (const file of chosen) {
      const image = limits.imageTypes.includes(file.type);
      if ((!image && !limits.fileTypes.includes(file.type)) || file.size > (image ? limits.maxImageBytes : limits.maxFileBytes)) { setError(`El archivo ${file.name} tiene un tipo o tamaño no permitido.`); return; }
    }
    setFiles(previous => [...previous, ...chosen]); setError('');
  };
  const attachmentPicker = <div className="comm-attachments"><label className="comm-button"><Paperclip size={16} />Adjuntar<input type="file" multiple hidden disabled={busy || !access?.canSend} accept={access ? [...access.attachments.imageTypes, ...access.attachments.fileTypes].join(',') : ''} onChange={e => { addFiles(Array.from(e.target.files || [])); e.target.value = ''; }} /></label>{files.map((file, index) => <button key={index} className="comm-button" disabled={busy} onClick={() => setFiles(values => values.filter((_, i) => i !== index))}>{file.name} ×</button>)}</div>;
  const send = async () => {
    if (busy || !access?.canSend) return;
    const sendingContext = context.current;
    const fingerprint = JSON.stringify({ companyId, view, activeId, audience, recipientFilters, mode, draft, files: files.map(file => [file.name, file.size, file.lastModified]) });
    if (pending.current?.fingerprint !== fingerprint) pending.current = { fingerprint, key: crypto.randomUUID(), batch: crypto.randomUUID(), clientIds: files.map(() => crypto.randomUUID()) };
    const attempt = pending.current;
    setBusy(true); setError(''); setNotice('');
    try {
      if (!attempt.attachments) attempt.attachments = files.length ? await api.upload(companyId, files, attempt.batch, attempt.clientIds) : [];
      const attachmentIds = attempt.attachments.map(item => item.attachmentId);
      if (view === 'chat') {
        await api.write(activeId, { clientRequestId: attempt.key, text: draft.trim(), attachmentIds });
        if (context.current !== sendingContext) return;
        resetDraft(); setRevision(value => value + 1);
      } else {
        const result = await api.send({ clientRequestId: attempt.key, companyId, target: audience, filter: audience === 'FILTER' ? recipientFilters : undefined, mode, text: draft.trim(), attachmentIds });
        if (context.current !== sendingContext) return;
        setSentId(result.messageId); resetDraft(); setRevision(value => value + 1);
        setNotice(`Envío registrado para ${result.recipientsTotal} destinatarios.${result.unreachable.length ? ` ${result.unreachable.length} sin vínculo con la app; revisa el detalle.` : ''}`);
        if (result.conversations[0]) openChat(result.conversations[0].conversationId);
      }
    } catch (reason) { if (context.current === sendingContext) report(reason); }
    finally { setBusy(false); }
  };
  const download = async (attachment: Attachment) => {
    try { const blob = await api.content(attachment.attachmentId); const url = URL.createObjectURL(blob); const link = document.createElement('a'); link.href = url; link.download = attachment.originalName; link.click(); window.setTimeout(() => URL.revokeObjectURL(url), 1000); } catch (reason) { report(reason); }
  };
  const loadMore = async (messages: boolean) => {
    if (paging.current) return;
    const currentContext = context.current;
    const currentListContext = listContext.current;
    paging.current = true;
    try {
      if (messages) { const page = await api.messages(activeId, chat.items[0]?.id); if (context.current === currentContext) setChat(previous => ({ items: [...page.items.filter(item => !previous.items.some(old => old.id === item.id)), ...previous.items], hasMore: page.hasMore })); }
      else { const page = await api.conversations(scope, query, list.nextCursor || undefined); if (context.current === currentContext && listContext.current === currentListContext) setList(previous => ({ items: [...previous.items, ...page.items.filter(item => !previous.items.some(old => old.conversationId === item.conversationId))], nextCursor: page.nextCursor })); }
    } catch (reason) { report(reason); } finally { paging.current = false; }
  };
  const count = recipients.length;
  const canSend = access?.canSend && !busy && (draft.trim().length > 0 || files.length > 0) && draft.length <= (access?.maxTextLength || 500) && (view === 'chat' ? !!detail : recipientsReady && count > 0);

  if (!access?.enabled) return <div className="comm-page"><div className="comm-demo-notice" role={error ? 'alert' : 'status'}>{error || (loading ? 'Consultando disponibilidad de Comunicación…' : 'Comunicación aún no está habilitada en este ambiente.')}<button type="button" className="comm-button" onClick={() => setAccessRevision(value => value + 1)}>Reintentar</button></div></div>;
  return <div className="comm-page" aria-busy={busy}>
    <div className="comm-intro"><p>Gestión de mensajes con agentes y supervisores de sus compañías.</p><span>{loading ? 'Actualizando…' : 'Comunicación'}</span></div>
    {error && <div className="comm-demo-notice comm-error" role="alert">{error}<button onClick={() => setError('')} aria-label="Cerrar error">×</button></div>}
    {notice && <div className="comm-demo-notice" role="status">{notice}<button onClick={() => setNotice('')} aria-label="Cerrar aviso">×</button></div>}
    <div className="comm-metrics">{[{ title: 'Mensajes totales', value: summary?.total, icon: Mail, color: 'blue' }, { title: 'Enviados', value: summary?.sent, icon: Send, color: 'green' }, { title: `Leídos${summary ? ` (${summary.readPct}%)` : ''}`, value: summary?.read, icon: CheckCheck, color: 'blue' }, { title: 'Respuestas nuevas', value: summary?.newReplies, icon: CornerUpLeft, color: 'amber' }].map(metric => <div key={metric.title} className={`comm-metric ${metric.color}`}><span className="comm-metric-icon"><metric.icon size={25} /></span><div><span>{metric.title}</span><div className="comm-metric-value"><strong>{metric.value ?? '—'}</strong></div></div></div>)}</div>
    <div className="comm-filters"><Select label="Compañía" value={companyId} options={catalog.companies} all={false} onChange={changeCompany} />{filterControls(filters, setFilters)}<label className="comm-field"><span>Desde</span><input type="date" value={from} max={to || undefined} onChange={e => setFrom(e.target.value)} /></label><label className="comm-field"><span>Hasta</span><input type="date" value={to} min={from || undefined} onChange={e => setTo(e.target.value)} /></label><button className="comm-button" onClick={() => setRevision(value => value + 1)}><RefreshCw size={15} />Actualizar</button></div>
    {!from && !to && <p className="comm-no-results">Métricas de los últimos 7 días. Conversaciones de todas las fechas.</p>}
    {!validDates && <p role="alert">Selecciona un rango válido de hasta un año.</p>}
    {sentId && <button className="comm-button" onClick={() => { void api.message(sentId).then(setAudit).catch(report); }}>Ver estado del último envío</button>}
    {audit && <div className="comm-audit"><strong>Estado del envío · {statusLabels[audit.deliveryStatus] || audit.deliveryStatus}</strong><p>{audit.counts.total} destinatarios · {audit.counts.read} leídos · {audit.counts.failed} fallidos</p>{audit.recipients.map(item => <p key={item.chatMessageId}>{item.fullName} · {statusLabels[item.status] || item.status}{item.failureReason ? ` · ${item.failureReason}` : ''}</p>)}<button className="comm-button" onClick={() => setAudit(null)}>Cerrar detalle</button></div>}
    <div className="comm-workspace"><aside className="comm-inbox" aria-label="Conversaciones"><div className="comm-inbox-heading"><h2><MessageCircle size={23} />Todos</h2><button className="comm-icon-button primary" disabled={!companyId || busy || !access.canSend} aria-label="Redactar mensaje" onClick={() => { resetDraft(); setView('compose'); }}><SquarePen size={19} /></button></div><label className="comm-search"><Search size={16} /><input aria-label="Buscar conversación" placeholder="Buscar conversación…" value={query} onChange={e => setQuery(e.target.value)} /></label><div className="comm-conversations">{list.items.map(item => <button key={item.conversationId} disabled={busy} className={`comm-conversation ${activeId === item.conversationId && view === 'chat' ? 'selected' : ''}`} onClick={() => openChat(item.conversationId)}><Avatar name={item.agentName} /><span className="comm-conversation-body"><strong>{item.agentName}</strong><span>{item.lastMessagePreview}</span></span><span className="comm-conversation-meta"><time>{dateTime(item.lastMessageAt)}</time>{item.unreadReplies > 0 ? <b>{item.unreadReplies}</b> : <small>{statusLabels[item.lastMessageStatus]}</small>}</span></button>)}{!list.items.length && <p className="comm-no-results">{loading ? 'Cargando conversaciones…' : 'No hay conversaciones con estos filtros.'}</p>}{list.nextCursor && <button className="comm-button" onClick={() => void loadMore(false)}>Cargar más conversaciones</button>}</div></aside>
    <div className={`comm-detail comm-${view}`}>
      {view === 'welcome' && <div className="comm-welcome-content"><img className="comm-welcome-logo" src={logo} alt="SGI Comando" /><MessagesSquare size={100} /><h2>Sistema de Comunicación con Agentes</h2><p>Envía mensajes y consulta las respuestas de tus agentes y supervisores.</p><button className="comm-button primary" disabled={!companyId || !access.canSend} onClick={() => { resetDraft(); setView('compose'); }}><SquarePen size={17} />Redactar mensaje</button></div>}
      {view === 'compose' && <div className="comm-compose-content"><div className="comm-detail-heading"><h2><Send size={20} />Redactar mensaje</h2></div><fieldset className="comm-step" disabled={busy}><legend><b>1</b><span>Destinatarios</span></legend><div className="comm-options comm-audience-options">{(['ALL', 'FILTER'] as const).map((target, index) => <label key={target} className={`comm-option ${audience === target ? 'chosen' : ''}`}><input type="radio" name="audience" checked={audience === target} onChange={() => { setAudience(target); }} /><span><strong>{['Todos los agentes', 'Agentes por filtro'][index]}</strong></span></label>)}</div>
      {audience === 'FILTER' && <div className="comm-recipient-filters">{filterControls(recipientFilters, setRecipientFilters)}</div>}
      <div className="comm-agent-table-wrap"><table className="comm-agent-table"><thead><tr><th>Agente / Supervisor</th><th>Punto</th><th>Puesto</th><th>Turno / App</th></tr></thead><tbody>{recipients.map(item => <tr key={item.employeeId}><td>{item.fullName}<small> · {item.role}</small></td><td>{item.pointName || '—'}</td><td>{item.postName || item.coordinationPostName || '—'}</td><td>{item.shiftLabel}{!item.reachable && ' · Sin vínculo con la app'}</td></tr>)}</tbody></table></div><p className="comm-all-summary">{recipientsReady ? `${count} destinatarios` : 'Cargando destinatarios…'}</p></fieldset>
      <fieldset className="comm-step" disabled={busy}><legend><b>2</b><span>Configuración del envío</span></legend><div className="comm-options comm-mode-options">{(['ONE_WAY', 'TWO_WAY'] as const).map(value => <label key={value} className={`comm-option ${mode === value ? 'chosen' : ''}`}><input type="radio" name="mode" checked={mode === value} onChange={() => setMode(value)} /><span><strong>{value === 'ONE_WAY' ? 'Unidireccional (Anónimo)' : 'Bidireccional (Respuesta posible)'}</strong><small>{value === 'ONE_WAY' ? `El destinatario lo recibe en ${access.broadcastRoomName} sin identificar al remitente.` : 'El destinatario puede responder mientras esté en turno.'}</small></span></label>)}</div></fieldset>
      <fieldset className="comm-step comm-text-step" disabled={busy}><legend><b>3</b><span>Mensaje</span></legend><textarea aria-label="Mensaje" placeholder="Escribe aquí tu mensaje…" maxLength={access.maxTextLength} value={draft} onChange={e => setDraft(e.target.value)} /><span className="comm-character-count">{draft.length}/{access.maxTextLength}</span></fieldset><div className="comm-compose-footer">{attachmentPicker}<div className="comm-compose-actions"><button className="comm-button" disabled={busy} onClick={() => { resetDraft(); setView('welcome'); }}>Cancelar</button><button className="comm-button primary" disabled={!canSend} onClick={() => void send()}><Send size={17} />{busy ? 'Enviando…' : 'Enviar'}</button></div></div></div>}
      {view === 'chat' && <div className="comm-chat-content"><div className="comm-chat-heading"><button className="comm-icon-button" disabled={busy} aria-label="Volver" onClick={() => { resetDraft(); setView('welcome'); }}><ArrowLeft size={17} /></button>{detail ? <><Avatar name={detail.agentName} /><div><h2>{detail.agentName}</h2><p>{detail.pointName || '—'} · {detail.postName || detail.coordinationPostName || '—'} · {detail.shiftLabel} · {detail.status === 'CLOSED' ? 'Cerrada' : 'Abierta'}{detail.online !== null && ` · ${detail.online ? 'En línea' : 'Sin conexión'}`}</p></div>{detail.status !== 'CLOSED' && <button className="comm-button" disabled={busy || !access.canSend} onClick={() => { setBusy(true); void api.close(activeId).then(header => { setDetail(header); setRevision(value => value + 1); }).catch(report).finally(() => setBusy(false)); }}>Cerrar conversación</button>}</> : <p>Cargando conversación…</p>}</div><div className="comm-chat-messages">{chat.hasMore && <button className="comm-button" onClick={() => void loadMore(true)}>Mensajes anteriores</button>}{chat.items.map(message => <div key={message.id} className={`comm-bubble ${message.direction === 'OUT' ? 'outgoing' : 'incoming'}`}><strong>{message.authorName}</strong>{message.kind !== 'REPLY' && <span className="comm-anonymous">{message.kind === 'ONE_WAY' ? 'Anónimo' : 'Bidireccional'}</span>}<p>{message.text}</p>{message.attachments.map(attachment => <button className="comm-button" key={attachment.attachmentId} onClick={() => void download(attachment)}><Paperclip size={14} />{attachment.originalName}</button>)}<span className="comm-message-time">{dateTime(message.sentAt)} · {statusLabels[message.status]}{message.status === 'READ' && <CheckCheck size={16} />}</span>{message.failureReason && <p role="alert">{message.failureReason}</p>}</div>)}</div>{attachmentPicker}<div className="comm-chat-composer"><input aria-label="Mensaje en conversación" placeholder={detail?.status === 'CLOSED' ? 'Escribe para reabrir la conversación…' : 'Escribe un mensaje…'} disabled={busy || !access.canSend} maxLength={access.maxTextLength} value={draft} onChange={e => setDraft(e.target.value)} onKeyDown={e => { if (e.key === 'Enter' && !e.nativeEvent.isComposing && canSend) { e.preventDefault(); void send(); } }} /><small>{draft.length}/{access.maxTextLength}</small><button className="comm-icon-button primary" aria-label="Enviar mensaje" disabled={!canSend} onClick={() => void send()}><Send size={19} /></button></div></div>}
    </div></div>
  </div>;
}
