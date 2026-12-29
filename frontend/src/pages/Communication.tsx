import {COMMUNICATION_CHAT_POLL_MS,COMMUNICATION_POLL_MS,OBJECT_URL_REVOKE_MS,REQUEST_DEBOUNCE_MS} from '../ui/timing';
import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react';
import {DateInput} from '../ui/DateInput';
import { ArrowLeft, CheckCheck, CornerUpLeft, Eye, FileUp, Info, Mail, MessagesSquare, RefreshCw, Send, ShieldCheck, SquarePen, Settings, Users } from 'lucide-react';
import { PdfFieldsDialog, PdfPreviewDialog } from '../communication/PdfFieldsDialog';
import RecipientsPicker from '../communication/RecipientsPicker';
import ConversationInbox from '../communication/ConversationInbox';
import SearchableSelect from '../ui/SearchableSelect';
import ChatAttachment from '../communication/ChatAttachment';
import ChatComposer from '../communication/ChatComposer';
import PersonAvatar from '../communication/PersonAvatar';
import { sendGroups } from '../communication/recipientSelection';
import { communicationApi as api, canSendOfficial as officialAllowed, communicationError, sendModes, type Access, type Attachment, type ChatPage, type Detail, type Filters, type Mode, type Option, type PdfField, type Recipient, type Scope, type SendResult, type Summary } from '../communication/communicationApi';
import lightLogo from '../assets/sgi-comando-logo-light.png';
import darkLogo from '../assets/sgi-comando-logo-sidebar.png';
import './Communication.css';
import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import './CommunicationPilot.css';
import PageToasts from '../ui/PageToasts';
import { Checkbox, RadioGroup, Textarea } from '../ui/Field';
import { HiddenFileInput } from '../ui/HiddenFileInput';
import { formatBogotaShortDateTime } from '../lib/format';
import { useViewportTop } from '../ui/useViewportTop';
import {useBreadcrumbTrail} from '../app/breadcrumbs';

type Selection = { clientId: string; pointId: string; postId: string };
const emptySelection: Selection = { clientId: '', pointId: '', postId: '' };
// Cargos del filtro "Operación por filtro". Mismos nombres que Asignaciones: el cargo de consola senior se muestra como
// Monitorista y el Responsable de Punto como Agente de Seguridad.
const CARGOS: Option[] = ['Monitorista', 'Agente de Seguridad', 'Escolta Líder', 'Supervisor de Seguridad', 'Supervisor de Seguridad CL'].map(name => ({ id: name, name, parentId: null }));
const CARGO_ALIAS: Record<string, string> = { 'Agente de Consola de Monitoreo Senior': 'Monitorista', 'Responsable de Punto': 'Agente de Seguridad' };
const cargoOf = (role: string | null | undefined) => { const value = (role ?? '').trim(); return CARGO_ALIAS[value] ?? value; };
const emptyCatalog: Filters = { companies: [], clients: [], points: [], posts: [] };
const statusLabels: Record<string, string> = { PENDING: 'Pendiente', SENT: 'Enviado', DELIVERED: 'Entregado', READ: 'Leído', FAILED: 'Fallido' };
const dateTime = (value: string | null) => value ? formatBogotaShortDateTime(new Date(value)) : '';
function Select({ label, value, options, onChange, allLabel = 'Todos', disabled = false, title }: { label: string; value: string; options: Option[]; onChange: (value: string) => void; allLabel?: string; disabled?: boolean; title?: string }) {
  return <label className="comm-field nov-field" title={title}><span>{label}</span><SearchableSelect ariaLabel={label} title={title} value={value} disabled={disabled} onChange={onChange} placeholder={allLabel} searchPlaceholder={`Buscar ${label.toLocaleLowerCase('es')}…`} options={[{value:'',label:allLabel},...options.map(item=>({value:item.id,label:item.name}))]}/></label>;
}
type GroupAttempt = { key: string; batch: string; clientIds: string[]; attachments?: Attachment[]; result?: SendResult };

/** Tamaño legible en MB para los límites de adjuntos (20971520 → «20 MB»; 1572864 → «1,5 MB»). */
const megabytes = (bytes: number) => `${(bytes / 1048576).toLocaleString('es-EC', { maximumFractionDigits: 1 })} MB`;

export default function Communication({ initialConversationId = '', initialCompanyId = '' }: { initialConversationId?: string; initialCompanyId?: string }) {
  const [access, setAccess] = useState<Access | null>(null);
  const [catalog, setCatalog] = useState<Filters>(emptyCatalog);
  const [companyId, setCompanyId] = useState(initialCompanyId);
  const [filters, setFilters] = useState<Selection>(emptySelection);
  const [recipientFilters, setRecipientFilters] = useState<Selection>(emptySelection);
  // Compañía del filtro de destinatarios en "Agentes por filtro"; vacía = todas las compañías del alcance.
  const [recipientCompanyId, setRecipientCompanyId] = useState(initialCompanyId);
  const [recipientCatalog, setRecipientCatalog] = useState<Filters>(emptyCatalog);
  // Cargo del filtro de destinatarios; vacío = todos los cargos.
  const [recipientCargo, setRecipientCargo] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [fromValid, setFromValid] = useState(true);
  const [toValid, setToValid] = useState(true);
  const [query, setQuery] = useState('');
  const [summary, setSummary] = useState<Summary | null>(null);
  const [recipients, setRecipients] = useState<Recipient[]>([]);
  const [recipientsReady, setRecipientsReady] = useState(false);
  const [selectedRecipients, setSelectedRecipients] = useState<string[]>([]);
  const loadedRecipientScope = useRef('');
  const [activeId, setActiveId] = useState(initialConversationId);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [chat, setChat] = useState<ChatPage>({ items: [], hasMore: false });
  const [view, setView] = useState<'welcome' | 'compose' | 'chat'>(initialConversationId ? 'chat' : 'welcome');
  const chatPanel = useRef<HTMLDivElement>(null);
  // Desde 1280 px el área de trabajo (bandeja + detalle) ocupa el resto del viewport: la página no se desplaza y
  // la bandeja, el chat y la redacción desplazan dentro (CommunicationPilot.css, --comm-workspace-top).
  const workspaceRef = useRef<HTMLDivElement>(null);
  const messageList = useRef<HTMLDivElement>(null);
  const attachmentInput = useRef<HTMLInputElement>(null);
  const scrollToSentMessage = useRef<string | null>(null);
  const [audience, setAudience] = useState<'ALL' | 'FILTER'>('ALL');
  const [mode, setMode] = useState<Mode>('TWO_WAY');
  const [draft, setDraft] = useState('');
  const [files, setFiles] = useState<File[]>([]);
  // Comunicado Oficial (solo access.canSendOfficial): Las opciones de confirmación y constancia viajan a SGI Operador junto con el PDF principal.
  const [official, setOfficial] = useState(false);
  const [blocking, setBlocking] = useState(false);
  const [signatureRequired, setSignatureRequired] = useState(false);
  // Llenado automático del Comunicado Oficial: el PDF subido para el visor y los campos que el usuario colocó.
  const [pdfTemplate, setPdfTemplate] = useState<{ file: File; attachmentId: string } | null>(null);
  const [pdfFields, setPdfFields] = useState<PdfField[]>([]);
  const [pdfDialog, setPdfDialog] = useState<'fields' | 'preview' | null>(null);
  const [pdfLoading, setPdfLoading] = useState(false);
  const [pdfAutofill, setPdfAutofill] = useState(false);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [revision, setRevision] = useState(0);
  const [accessRevision, setAccessRevision] = useState(0);
  // Keep the exact request and upload ids after network failures so a retry cannot duplicate a send.
  // En Redactar hay un intento por compañía (groups): un reintento no repite las compañías ya registradas.
  const pending = useRef<{ fingerprint: string; key: string; batch: string; clientIds: string[]; attachments?: Attachment[]; groups: Record<string, GroupAttempt> } | null>(null);
  const context = useRef('');
  context.current = `${companyId}:${view}:${activeId}`;
  // Con una conversación abierta se consulta más seguido (no hay push a la web): lo lee el sondeo de cambios.
  const chatOpen = useRef(false);
  chatOpen.current = view === 'chat';
  const paging = useRef(false);
  const scope: Scope = { companyId, ...filters, from, to };
  const conversationScopeKey = JSON.stringify(scope);
  const validRange = (!from || !to || from <= to) && (!from || !to || (Date.parse(to) - Date.parse(from)) / 86400000 < 366);
  const validDates = fromValid && toValid && validRange;
  const report = (reason: unknown) => setError(communicationError(reason));
  // "Todos los agentes" usa la compañía de arriba; "Agentes por filtro", la suya propia. Vacía = todas las del alcance.
  const composeCompanyId = audience === 'FILTER' ? recipientCompanyId : companyId;
  const recipientScope = JSON.stringify({ composeCompanyId, audience, ...(audience === 'FILTER' ? recipientFilters : {}) });
  // El Cargo filtra en el navegador la lista ya cargada: solo se muestran y envían los agentes de ese cargo.
  const filterByCargo = (values: Recipient[], cargo: string) => cargo ? values.filter(item => cargoOf(item.role) === cargo) : values;
  const audienceRecipients = audience === 'FILTER' ? filterByCargo(recipients, recipientCargo) : recipients;
  const groups = sendGroups(audience, audienceRecipients, selectedRecipients, composeCompanyId || undefined);
  const count = groups.reduce((total, group) => total + group.count, 0);
  const modes = sendModes(access);
  const workspaceTop = useViewportTop(workspaceRef, !!access?.enabled);

  useLayoutEffect(() => {
    const list = messageList.current;
    const sentId = scrollToSentMessage.current;
    if (view !== 'chat' || !list || !sentId || !chat.items.some(message => message.id === sentId)) return;
    // Wait until the confirmed message is rendered, and scroll only the chat history.
    list.scrollTo({ top: list.scrollHeight, behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' });
    scrollToSentMessage.current = null;
  }, [chat.items, view]);

  useEffect(() => {
    if (view !== 'chat' || !chatPanel.current) return;
    const bounds = chatPanel.current.getBoundingClientRect();
    if (bounds.top < 0 || bounds.bottom > window.innerHeight) {
      chatPanel.current.scrollIntoView({ block: 'start', behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
    }
  }, [view, activeId]);

  useEffect(() => {
    let current = true;
    setLoading(true); setError('');
    void api.access().then(async result => {
      if (!current) return;
      setAccess(result);
      if (!result.enabled) return;
      // Abre con la compañía del usuario (salvo que una notificación indique otra); vacía = todas las de su alcance.
      if (!initialCompanyId && result.defaultCompanyId) {
        const own = result.defaultCompanyId;
        setCompanyId(previous => previous || own); setRecipientCompanyId(previous => previous || own);
      }
      const values = await api.filters();
      if (current) setCatalog(values);
    }).catch(reason => { if (current) report(reason); }).finally(() => { if (current) setLoading(false); });
    return () => { current = false; };
  }, [accessRevision]);

  useEffect(() => {
    if (!access?.enabled) return;
    if (!companyId) { setCatalog(previous => ({ ...emptyCatalog, companies: previous.companies })); return; }
    let current = true;
    void api.filters(companyId).then(values => { if (current) setCatalog(values); }).catch(reason => { if (current) report(reason); });
    return () => { current = false; };
  }, [access?.enabled, companyId]);

  useEffect(() => {
    if (!access?.enabled || !recipientCompanyId) { setRecipientCatalog(emptyCatalog); return; }
    let current = true;
    void api.filters(recipientCompanyId).then(values => { if (current) setRecipientCatalog(values); }).catch(reason => { if (current) report(reason); });
    return () => { current = false; };
  }, [access?.enabled, recipientCompanyId]);

  // Si el perfil no puede enviar unidireccionales, el modo vuelve a bidireccional.
  useEffect(() => { if (access && !modes.includes(mode)) setMode('TWO_WAY'); }, [access, mode, modes.join()]);

  useEffect(() => {
    if (!access?.enabled) return;
    if (!validDates) { setLoading(false); return; }
    let current = true;
    setLoading(true); setError('');
    const timer = window.setTimeout(() => {
      void api.summary(scope).then(metrics => {
        if (current) setSummary(metrics);
      }).catch(reason => { if (current) report(reason); }).finally(() => { if (current) setLoading(false); });
    }, REQUEST_DEBOUNCE_MS);
    return () => { current = false; window.clearTimeout(timer); };
  }, [access?.enabled, companyId, filters, from, to, revision, validDates]);

  useEffect(() => {
    setRecipientsReady(false); setRecipients([]);
    if (!access?.enabled || view !== 'compose') { loadedRecipientScope.current = ''; return; }
    let current = true;
    const timer = window.setTimeout(() => {
      // Load the complete scope once; searching and paging must not change the selected audience.
      void api.recipients({ companyId: composeCompanyId, ...(audience === 'FILTER' ? recipientFilters : {}) })
        .then(values => {
          if (!current) return;
          const sameScope = loadedRecipientScope.current === recipientScope;
          const available = new Set(values.map(item => item.employeeId));
          setSelectedRecipients(previous => sameScope ? previous.filter(id => available.has(id)) : values.map(item => item.employeeId));
          loadedRecipientScope.current = recipientScope;
          setRecipients(values); setRecipientsReady(true);
        }).catch(reason => { if (current) report(reason); });
    }, REQUEST_DEBOUNCE_MS);
    return () => { current = false; window.clearTimeout(timer); };
  }, [access?.enabled, composeCompanyId, view, audience, recipientFilters, revision]);

  useEffect(() => {
    scrollToSentMessage.current = null;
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
    let current = true, running = false, timer = 0;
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
    const schedule = () => {
      timer = window.setTimeout(async () => { await poll(); if (current) schedule(); },
        chatOpen.current ? COMMUNICATION_CHAT_POLL_MS : COMMUNICATION_POLL_MS);
    };
    void poll();
    schedule();
    document.addEventListener('visibilitychange', poll);
    return () => { current = false; window.clearTimeout(timer); document.removeEventListener('visibilitychange', poll); };
  }, [access?.enabled]);

  const resetDraft = () => { setDraft(''); setFiles([]); setOfficial(false); setBlocking(false); setSignatureRequired(false); setPdfAutofill(false); setPdfTemplate(null); setPdfFields([]); setPdfDialog(null); pending.current = null; };
  // Desde una conversación, la flecha «←» y la miga «Comunicación» regresan al formulario Redactar mensaje
  // (sin permiso de envío, a la bienvenida). Desde Redactar mensaje, la miga regresa a la bienvenida.
  const backFromChat = () => { resetDraft(); setView(access?.canSend ? 'compose' : 'welcome'); };
  useBreadcrumbTrail(view==='welcome'?[]:[
    {label:'Comunicación',page:'Comunicación',disabled:busy,onSelect:()=>{if(busy)return;if(view==='chat')backFromChat();else{resetDraft();setView('welcome')}}},
    {label:view==='compose'?'Redactar mensaje':detail?.agentFullName||detail?.agentName||'Conversación'},
  ]);
  const changeCompany = (id: string) => { setCompanyId(id); setRecipientCompanyId(id); setCatalog(previous => ({ ...emptyCatalog, companies: previous.companies })); setFilters(emptySelection); setRecipientFilters(emptySelection); setRecipientCargo(''); setSummary(null); setActiveId(''); setView('welcome'); resetDraft(); };
  const changeRecipientCompany = (id: string) => { setRecipientCompanyId(id); setRecipientFilters(emptySelection); setRecipientCargo(''); };
  // Al cambiar de Cargo se seleccionan todos los agentes de ese cargo, igual que al cambiar los otros filtros.
  const changeRecipientCargo = (cargo: string) => { setRecipientCargo(cargo); setSelectedRecipients(filterByCargo(recipients, cargo).map(item => item.employeeId)); };
  const openChat = (id: string) => { setActiveId(id); setView('chat'); resetDraft(); setError(''); };
  // Cliente, punto y puesto dependen de una compañía: sin compañía elegida quedan deshabilitados.
  const filterControls = (values: Selection, update: (value: Selection) => void, source: Filters = catalog, company = companyId) => {
    const locked = !company, hint = locked ? 'Elija una compañía para filtrar por cliente, punto o puesto' : undefined;
    return <>
      <Select label="Cliente" value={values.clientId} options={source.clients} disabled={locked} title={hint} onChange={clientId => update({ clientId, pointId: '', postId: '' })} />
      <Select label="Punto" value={values.pointId} options={source.points.filter(item => !values.clientId || item.parentId === values.clientId)} disabled={locked} title={hint} onChange={pointId => update({ ...values, pointId, postId: '' })} />
      <Select label="Puesto" value={values.postId} options={source.posts.filter(item => values.pointId ? item.parentId === values.pointId : !values.clientId || source.points.some(point => point.id === item.parentId && point.parentId === values.clientId))} disabled={locked} title={hint} onChange={postId => update({ ...values, postId })} />
    </>;
  };
  const addFiles = (chosen: File[]) => {
    if (!access) return;
    const limits = access.attachments;
    if (files.length + chosen.length > limits.maxFiles) { setError(`Puede adjuntar hasta ${limits.maxFiles} archivos.`); return; }
    for (const file of chosen) {
      const image = limits.imageTypes.includes(file.type);
      if (!image && !limits.fileTypes.includes(file.type)) { setError(`El archivo ${file.name} no tiene un formato permitido.`); return; }
      const max = image ? limits.maxImageBytes : limits.maxFileBytes;
      if (file.size > max) { setError(`El archivo ${file.name} pesa ${megabytes(file.size)} y supera el máximo de ${megabytes(max)} para ${image ? 'imágenes' : 'PDF y documentos'}.`); return; }
    }
    setFiles(previous => [...previous, ...chosen]); setError('');
  };
  const attachmentPicker = <div className="comm-attachments">
    <button type="button" className="comm-button comm-attach-trigger" disabled={busy || !access?.canSend} onClick={() => attachmentInput.current?.click()}><FileUp size={16} aria-hidden="true"/><span>Subir Archivo</span></button>
    <HiddenFileInput ref={attachmentInput} multiple disabled={busy || !access?.canSend} accept={access ? [...access.attachments.imageTypes, ...access.attachments.fileTypes].join(',') : ''} onChange={e => { addFiles(Array.from(e.target.files || [])); e.target.value = ''; }} />
    {files.map((file, index) => <button type="button" key={index} className="comm-button comm-attachment-file" title={file.name} aria-label={`Quitar ${file.name}`} disabled={busy} onClick={() => setFiles(values => values.filter((_, i) => i !== index))}><span className="comm-attachment-name">{file.name}</span><span aria-hidden="true">×</span></button>)}
  </div>;
  const canSendOfficial = officialAllowed(access);
  const sendsOfficial = view === 'compose' && canSendOfficial && official;
  // Límites que define el backend (sgi.communication.attachments.*): van en la descripción del paso «Subir archivos».
  const attachmentLimits = access && <small className="comm-attachment-limits"><Info size={13} aria-hidden="true" /><span>Hasta {access.attachments.maxFiles} archivos. PDF y documentos: hasta {megabytes(access.attachments.maxFileBytes)} cada uno. Imágenes: hasta {megabytes(access.attachments.maxImageBytes)} cada una.{sendsOfficial && pdfAutofill ? ' Con llenado automático, el PDF puede tener hasta 50 páginas.' : ''}</span></small>;
  // Solo viajan al backend si el usuario tiene el permiso y activó el Comunicado Oficial.
  // Los campos valen solo para el PDF con el que se configuraron: si el usuario cambia o quita el PDF, se descartan.
  const officialPdf = sendsOfficial ? files.find(file => file.type === 'application/pdf') : undefined;
  const activePdfTemplate = pdfTemplate && pdfTemplate.file === officialPdf ? pdfTemplate : null;
  const activePdfFields = pdfAutofill && activePdfTemplate ? pdfFields : [];
  const officialFlags = sendsOfficial ? { official: true, blocking, signatureRequired, ...(activePdfFields.length ? { pdfFields: activePdfFields } : {}) } : {};
  // Destinatario con el que se arma la vista previa: el primero seleccionado (o el primero de la operación).
  const previewRecipient = audience === 'FILTER' ? audienceRecipients.find(item => selectedRecipients.includes(item.employeeId)) : recipients[0];
  const configurePdfFields = async () => {
    if (!officialPdf || pdfLoading) return;
    if (activePdfTemplate) { setPdfDialog('fields'); return; }
    setPdfLoading(true); setError('');
    try {
      // Se sube una vez para dibujar sus páginas; al enviar, cada compañía sube su propia copia como hasta ahora.
      const [uploaded] = await api.upload(groups[0]?.companyId || companyId || undefined, [officialPdf], crypto.randomUUID(), [crypto.randomUUID()]);
      setPdfTemplate({ file: officialPdf, attachmentId: uploaded.attachmentId }); setPdfFields([]); setPdfDialog('fields');
    } catch (reason) { report(reason); } finally { setPdfLoading(false); }
  };
  // La posición de la firma solo existe con Firma Digital: guardarla la activa y desactivar Firma Digital la quita.
  const changeSignatureRequired = (value: boolean) => { setSignatureRequired(value); if (!value) setPdfFields(fields => fields.filter(item => item.field !== 'SIGNATURE')); };
  const toggleOfficial = () => { setOfficial(value => !value); setBlocking(false); changeSignatureRequired(false); };
  const send = async () => {
    if (busy || !access?.canSend || (view === 'compose' && (!recipientsReady || count === 0))) return;
    const sendingContext = context.current;
    const fingerprint = JSON.stringify({ companyId, composeCompanyId, view, activeId, groups, mode, draft, officialFlags, files: files.map(file => [file.name, file.size, file.lastModified]) });
    if (pending.current?.fingerprint !== fingerprint) pending.current = { fingerprint, key: crypto.randomUUID(), batch: crypto.randomUUID(), clientIds: files.map(() => crypto.randomUUID()), groups: {} };
    const attempt = pending.current;
    setBusy(true); setError(''); setNotice('');
    try {
      if (view === 'chat') {
        if (!attempt.attachments) attempt.attachments = files.length ? await api.upload(companyId || undefined, files, attempt.batch, attempt.clientIds) : [];
        const attachmentIds = attempt.attachments.map(item => item.attachmentId);
        const message = await api.write(activeId, { clientRequestId: attempt.key, text: draft.trim(), attachmentIds });
        if (context.current !== sendingContext) return;
        scrollToSentMessage.current = message.id;
        setChat(previous => ({ ...previous, items: [...previous.items.filter(item => item.id !== message.id), message] }));
        resetDraft(); setRevision(value => value + 1);
      } else {
        // POST /messages exige una compañía: con "Todas las compañías" se registra un envío por compañía, cada uno con
        // su clave de idempotencia y sus adjuntos (un adjunto pertenece a un solo envío).
        for (const group of groups) {
          let step = attempt.groups[group.companyId];
          if (!step) step = attempt.groups[group.companyId] = { key: crypto.randomUUID(), batch: crypto.randomUUID(), clientIds: files.map(() => crypto.randomUUID()) };
          if (step.result) continue;
          if (!step.attachments) step.attachments = files.length ? await api.upload(group.companyId, files, step.batch, step.clientIds) : [];
          step.result = await api.send({ clientRequestId: step.key, companyId: group.companyId, target: group.target, employeeIds: group.employeeIds, mode, text: draft.trim(), attachmentIds: step.attachments.map(item => item.attachmentId), ...officialFlags });
        }
        if (context.current !== sendingContext) return;
        const results = groups.map(group => attempt.groups[group.companyId]?.result).filter((result): result is SendResult => !!result);
        const total = results.reduce((sum, result) => sum + result.recipientsTotal, 0);
        const unreachable = results.reduce((sum, result) => sum + result.unreachable.length, 0);
        resetDraft(); setRevision(value => value + 1);
        setNotice(`Envío registrado para ${total} destinatarios${results.length > 1 ? ` en ${results.length} compañías` : ''}.${unreachable ? ` ${unreachable} sin vínculo con la app.` : ''}`);
        const first = results.find(result => result.conversations[0])?.conversations[0];
        if (first) openChat(first.conversationId);
      }
    } catch (reason) { if (context.current === sendingContext) report(reason); }
    finally { setBusy(false); }
  };
  const download = async (attachment: Attachment) => {
    try { const blob = await api.content(attachment.attachmentId); const url = URL.createObjectURL(blob); const link = document.createElement('a'); link.href = url; link.download = attachment.originalName; link.click(); window.setTimeout(() => URL.revokeObjectURL(url), OBJECT_URL_REVOKE_MS); } catch (reason) { report(reason); }
  };
  const loadEarlierMessages = async () => {
    if (paging.current) return;
    const currentContext = context.current;
    paging.current = true;
    try {
      { const page = await api.messages(activeId, chat.items[0]?.id); if (context.current === currentContext) setChat(previous => ({ items: [...page.items.filter(item => !previous.items.some(old => old.id === item.id)), ...previous.items], hasMore: page.hasMore })); }
    } catch (reason) { report(reason); } finally { paging.current = false; }
  };
  const officialReady = !sendsOfficial || (draft.trim().length > 0 && files.filter(file => file.type === 'application/pdf').length === 1);
  // Conversación propia (la inició el usuario) o recibida: otro usuario se la envió, o la sala Cajamarca (solo lectura).
  const ownChat = !detail?.side || detail.side === 'OWNER';
  const chatReadOnly = !!detail && !ownChat && detail.canReply === false;
  const chatSubtitle = !detail ? '' : detail.side === 'BROADCAST' ? 'Mensajes unidireccionales recibidos · Solo lectura'
    : detail.side === 'RECIPIENT' ? `Mensaje recibido · ${detail.status === 'CLOSED' ? 'Cerrada por el remitente' : 'Abierta'}`
    : `${detail.pointName || '—'} · ${detail.postName || detail.coordinationPostName || '—'} · ${detail.shiftLabel} · ${detail.status === 'CLOSED' ? 'Cerrada' : 'Abierta'}${detail.online !== null ? ` · ${detail.online ? 'En línea' : 'Sin conexión'}` : ''}`;
  const canSend = access?.canSend && !busy && officialReady && (draft.trim().length > 0 || files.length > 0) && draft.length <= (access?.maxTextLength || 500) && (view === 'chat' ? !!detail && !chatReadOnly : recipientsReady && count > 0);

  if (!access?.enabled) return <div className="comm-page cj-pilot comm-pilot"><div className="comm-demo-notice" role={error ? 'alert' : 'status'}>{error || (loading ? 'Consultando disponibilidad de Comunicación…' : 'Comunicación aún no está habilitada en este ambiente.')}<button type="button" className="comm-button" onClick={() => setAccessRevision(value => value + 1)}>Reintentar</button></div></div>;
  return <div className="comm-page cj-pilot comm-pilot" aria-busy={busy} style={{ '--comm-workspace-top': `${workspaceTop}px` } as CSSProperties}>
    {/* Descripción de la página y alcance de las métricas en una sola línea; el estado de carga solo mientras carga. */}
    <div className="comm-intro"><div><h1 id="cj-page-title" tabIndex={-1}>Comunicación</h1><p>Gestión de mensajes con agentes y supervisores de sus compañías, y de los mensajes que usted recibe.{!from && !to && ' Métricas de los últimos 7 días; conversaciones de todas las fechas.'}</p></div>{loading && <span role="status">Actualizando…</span>}</div>
    {/* Error y avisos de resultado como toasts: no ocupan espacio ni mueven la bandeja ni el chat. */}
    <PageToasts error={error} notice={notice} onCloseError={() => setError('')} onCloseNotice={() => setNotice('')} />
    <div className="comm-metrics">{[{ title: 'Mensajes totales', value: summary?.total, icon: Mail, color: 'blue' }, { title: 'Enviados', value: summary?.sent, icon: Send, color: 'green' }, { title: `Leídos${summary ? ` (${summary.readPct}%)` : ''}`, value: summary?.read, icon: CheckCheck, color: 'blue' }, { title: 'Respuestas nuevas', value: summary?.newReplies, icon: CornerUpLeft, color: 'amber' }].map(metric => <div key={metric.title} className={`comm-metric ${metric.color}`}><span className="comm-metric-icon"><metric.icon size={25} /></span><div><span>{metric.title}</span><div className="comm-metric-value"><strong>{metric.value ?? '—'}</strong></div></div></div>)}</div>
    <div className="comm-filters"><Select label="Compañía" value={companyId} options={catalog.companies} onChange={changeCompany} />{filterControls(filters, setFilters)}
      <DateInput mode="date" label="Desde" value={from || null} onValueChange={value => setFrom(value ?? '')} onDateValidityChange={setFromValid}/>
      <DateInput mode="date" label="Hasta" value={to || null} onValueChange={value => setTo(value ?? '')} onDateValidityChange={setToValid}/>
      <button type="button" className="comm-button comm-refresh" disabled={loading || busy || !validDates} onClick={() => setRevision(value => value + 1)}><RefreshCw size={17} />{loading ? 'Actualizando…' : 'Actualizar'}</button>
    </div>
    {!validRange && <p className="comm-date-error" role="alert">Seleccione un rango válido de hasta un año.</p>}
    <div ref={workspaceRef} className={`comm-workspace ${view === 'chat' ? 'comm-workspace-chat' : ''}`}><ConversationInbox key={conversationScopeKey} scope={scope} query={query} onQueryChange={setQuery} revision={revision} enabled={!!access.enabled} validDates={validDates} activeId={view === 'chat' ? activeId : ''} busy={busy} canSend={access.canSend} onCompose={() => { resetDraft(); setView('compose'); }} onOpen={openChat} />
    <div className={`comm-detail comm-${view}`} ref={chatPanel}>
      {view === 'welcome' && <div className="comm-welcome-content">
        <img className="comm-welcome-logo comm-welcome-logo--light" src={lightLogo} alt="SGI: Comando" />
        <img className="comm-welcome-logo comm-welcome-logo--dark" src={darkLogo} alt="SGI: Comando" />
        <MessagesSquare size={100} /><h2>Sistema de Comunicación con Agentes</h2><p>Envíe mensajes y consulte las respuestas de sus agentes y supervisores.</p><button type="button" className="comm-button primary" disabled={!access.canSend} onClick={() => { resetDraft(); setView('compose'); }}><SquarePen size={17} />Redactar mensaje</button>
      </div>}
      {view === 'compose' && <div className="comm-compose-content"><div className="comm-detail-heading comm-compose-heading"><h2><Send size={20} />Redactar mensaje</h2>{canSendOfficial && <button type="button" className={`comm-button comm-official-toggle${official ? ' primary' : ''}`} aria-pressed={official} disabled={busy} onClick={toggleOfficial}><ShieldCheck size={17} aria-hidden="true" />Comunicado Oficial</button>}</div><fieldset className="comm-step" disabled={busy}><legend><b>1</b><span>Destinatarios</span></legend><RadioGroup className="comm-options comm-audience-options" variant="card" label="Destinatarios" hideLabel name="audience" value={audience} onChange={setAudience} options={[{value:'ALL',label:'Toda la Operación',description:companyId ? 'Envíe a toda la compañía.' : 'Envíe a todas sus compañías.'},{value:'FILTER',label:'Operación por filtro',description:'Filtre por compañía, busque y elija a quién escribir.'}]} />
      {audience === 'FILTER' ? <>
        <div className="comm-recipient-filters"><Select label="Compañía" value={recipientCompanyId} options={catalog.companies} onChange={changeRecipientCompany} />{filterControls(recipientFilters, setRecipientFilters, recipientCatalog, recipientCompanyId)}<Select label="Cargo" value={recipientCargo} options={CARGOS} onChange={changeRecipientCargo} /></div>
        <RecipientsPicker key={`${recipientScope}|${recipientCargo}`} recipients={audienceRecipients} selected={selectedRecipients} onChange={setSelectedRecipients} ready={recipientsReady} showCompany={!recipientCompanyId} />
      </> : <div className="comm-all-recipients" role="status">
        <span className="comm-all-recipients-icon"><Users size={28} /></span>
        <div><strong>{recipientsReady ? (recipients.length ? (companyId ? 'Su mensaje llegará a toda la compañía' : 'Su mensaje llegará a todas sus compañías') : 'No hay agentes disponibles') : 'Consultando destinatarios…'}</strong><p>{recipientsReady ? 'Incluye a los agentes, supervisores, monitores y coordinadores activos, dentro y fuera de turno.' : companyId ? 'Estamos calculando cuántos agentes hay en esta compañía.' : 'Estamos calculando cuántos agentes hay en sus compañías.'}</p></div>
        <span className="comm-all-recipients-total"><b>{recipientsReady ? recipients.length : '—'}</b><small>destinatarios</small></span>
      </div>}{groups.length > 1 && <p className="comm-send-split">Se registrará un envío por compañía ({groups.length} compañías, {count} destinatarios).</p>}</fieldset>
      <fieldset className="comm-step" disabled={busy}><legend><b>2</b><span>Configuración del envío</span></legend><RadioGroup className="comm-options comm-mode-options" variant="card" label="Configuración del envío" hideLabel name="mode" value={mode} onChange={setMode} help={modes.includes('ONE_WAY') ? undefined : 'Solo Presidencia y Gerencia General pueden enviar mensajes unidireccionales.'} options={(['TWO_WAY', 'ONE_WAY'] as const).map(value => ({value,disabled:!modes.includes(value),label:value === 'ONE_WAY' ? `Unidireccional (${access.broadcastRoomName})` : 'Bidireccional (Respuesta posible)',description:value === 'ONE_WAY' ? `El destinatario lo recibe en ${access.broadcastRoomName} sin identificar al remitente.` : 'El destinatario puede responder mientras esté en turno.'}))} /></fieldset>
      <fieldset className="comm-step comm-text-step" disabled={busy}><legend><b>3</b><span>{sendsOfficial ? 'Título del comunicado' : 'Mensaje'}</span></legend><Textarea label={sendsOfficial ? 'Título del comunicado' : 'Mensaje'} hideLabel placeholder={sendsOfficial ? 'Escriba el título que verá el destinatario…' : 'Escriba aquí su mensaje…'} maxLength={access.maxTextLength} value={draft} onChange={e => setDraft(e.target.value)} /></fieldset>
      <fieldset className="comm-step comm-files-step" disabled={busy}><legend><b>4</b><span>Subir archivos{sendsOfficial && <small>Adjunte exactamente un PDF principal para el comunicado.</small>}{attachmentLimits}</span></legend>{attachmentPicker}
      {sendsOfficial && <div className={`comm-pdf-autofill${pdfAutofill && officialPdf ? ' comm-pdf-autofill--on' : ''}`}>
        <Checkbox label="Llenado automático de datos del colaborador" description={!officialPdf ? 'Adjunte el PDF del comunicado para elegir dónde van los datos de cada colaborador.'
          : pdfAutofill && activePdfFields.length ? `${activePdfFields.length} campo(s) configurado(s). Cada destinatario recibirá el PDF con sus datos.`
          : 'Genera un documento personalizado por cada destinatario con la información disponible en SGI: Comando.'}
          checked={pdfAutofill && !!officialPdf} disabled={!officialPdf} onChange={e => setPdfAutofill(e.target.checked)} />
        {pdfAutofill && officialPdf && <div className="comm-pdf-autofill__actions">
          <button type="button" className="comm-button" disabled={pdfLoading} onClick={() => void configurePdfFields()}><Settings size={16} aria-hidden="true" />{pdfLoading ? 'Abriendo…' : 'Configurar campos'}</button>
          <button type="button" className="comm-button" disabled={!activePdfFields.length} onClick={() => setPdfDialog('preview')}><Eye size={16} aria-hidden="true" />Vista previa</button>
        </div>}
      </div>}</fieldset>
      {sendsOfficial && <fieldset className="comm-step comm-official-step" disabled={busy}><legend><b>5</b><span>Comunicado Oficial<small>Elija cómo debe tratar SGI: Operador el comunicado. Puede marcar las dos opciones.</small></span></legend>
        <div className="comm-official-options">
          <Checkbox label="Bloqueante" description="El usuario no puede hacer nada más en SGI: Operador hasta abrir el PDF." checked={blocking} onChange={e => setBlocking(e.target.checked)} />
          <Checkbox label="Firma Digital" description="Al abrir el PDF el usuario puede firmarlo digitalmente." checked={signatureRequired} onChange={e => changeSignatureRequired(e.target.checked)} />
        </div>
      </fieldset>}
      {pdfDialog === 'fields' && activePdfTemplate && <PdfFieldsDialog attachmentId={activePdfTemplate.attachmentId} fileName={activePdfTemplate.file.name} fields={pdfFields} onClose={() => setPdfDialog(null)} onSave={fields => { setPdfFields(fields); if (fields.some(item => item.field === 'SIGNATURE')) setSignatureRequired(true); setPdfDialog(null); }} />}
      {pdfDialog === 'preview' && activePdfTemplate && <PdfPreviewDialog attachmentId={activePdfTemplate.attachmentId} fields={activePdfFields} employeeId={previewRecipient?.employeeId} employeeName={previewRecipient?.fullName} onClose={() => setPdfDialog(null)} />}
      <div className="comm-compose-footer"><div className="comm-compose-actions"><button type="button" className="comm-button" disabled={busy} onClick={() => { resetDraft(); setView('welcome'); }}>Cancelar</button><button type="button" className="comm-button primary" disabled={!canSend} onClick={() => void send()}><Send size={17} />{busy ? 'Enviando…' : 'Enviar'}</button></div></div></div>}
      {view === 'chat' && <div className="comm-chat-content"><div className="comm-chat-heading"><button type="button" className="comm-icon-button" disabled={busy} aria-label="Volver" onClick={backFromChat}><ArrowLeft size={17} /></button>{detail ? <><PersonAvatar employeeId={detail.employeeId} name={detail.agentFullName || detail.agentName} photoUrl={detail.photoUrl} hasPhoto={detail.hasPhoto} /><div><h2 title={detail.agentFullName || undefined}>{detail.agentName}</h2><p>{chatSubtitle}</p></div>{ownChat && detail.status !== 'CLOSED' && <button type="button" className="comm-button" disabled={busy || !access.canSend} onClick={() => { setBusy(true); void api.close(activeId).then(header => { setDetail(header); setRevision(value => value + 1); }).catch(report).finally(() => setBusy(false)); }}>Cerrar conversación</button>}</> : <p>Cargando conversación…</p>}</div><div className="comm-chat-messages" ref={messageList}>{chat.hasMore && <button type="button" className="comm-button" onClick={() => void loadEarlierMessages()}>Mensajes anteriores</button>}{chat.items.map(message => <div key={message.id} className={`comm-bubble ${message.direction === 'OUT' ? 'outgoing' : 'incoming'}`}><div className="comm-bubble-head"><strong>{message.authorName}</strong>{message.kind !== 'REPLY' && <span className="comm-anonymous">{message.kind === 'ONE_WAY' ? access.broadcastRoomName : 'Bidireccional'}</span>}{message.official && <span className="comm-anonymous comm-official-tag"><ShieldCheck size={13} aria-hidden="true" />Comunicado Oficial{message.blocking && ' · Bloqueante'}{message.signatureRequired && ' · Constancia electrónica'}</span>}</div><p>{message.text}</p>{message.attachments.map(attachment => <ChatAttachment key={attachment.attachmentId} attachment={attachment} onDownload={item => void download(item)} />)}<span className="comm-message-time">{dateTime(message.sentAt)} · {statusLabels[message.status]}{message.status === 'READ' && <CheckCheck size={16} />}</span>{message.failureReason && <p role="alert">{message.failureReason}</p>}</div>)}</div>{chatReadOnly ? <p className="comm-chat-readonly" role="status">{detail?.side === 'BROADCAST' ? `En ${access.broadcastRoomName} no se puede responder.` : 'El remitente cerró la conversación. Podrá responder cuando vuelva a escribirle.'}</p> : <ChatComposer text={draft} files={files} maxLength={access.maxTextLength} accept={[...access.attachments.imageTypes, ...access.attachments.fileTypes].join(',')} disabled={busy || !access.canSend} sending={busy} canSend={!!canSend} closed={ownChat && detail?.status === 'CLOSED'} onTextChange={setDraft} onFiles={addFiles} onRemove={index => setFiles(values => values.filter((_, i) => i !== index))} onSend={() => void send()} />}</div>}
    </div></div>
  </div>;
}
