import {REQUEST_DEBOUNCE_MS} from '../ui/timing';
import { useEffect, useState } from 'react';
import { ChevronLeft, ChevronRight, MessageCircle, Search, SquarePen } from 'lucide-react';
import { formatBogotaShortDateTime } from '../lib/format';
import { TextInput } from '../ui/Field';
import { communicationApi as api, communicationError, type ConversationPage, type Scope } from './communicationApi';
import PersonAvatar from './PersonAvatar';

const dateTime = (value: string | null) => value ? formatBogotaShortDateTime(new Date(value)) : '';
const statusLabels: Record<string, string> = { PENDING: 'Pendiente', SENT: 'Enviado', DELIVERED: 'Entregado', READ: 'Leído', FAILED: 'Fallido' };

export default function ConversationInbox({ scope, query, onQueryChange, revision, enabled, validDates, activeId, busy, canSend, onCompose, onOpen }: {
  scope: Scope; query: string; onQueryChange: (query: string) => void; revision: number; enabled: boolean; validDates: boolean;
  activeId: string; busy: boolean; canSend: boolean; onCompose: () => void; onOpen: (id: string) => void;
}) {
  const [data, setData] = useState<ConversationPage>({ items: [], nextCursor: null });
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [retry, setRetry] = useState(0);
  const cursor = cursors[page];
  const scopeKey = JSON.stringify(scope);

  useEffect(() => {
    // Sin compañía elegida se listan las conversaciones de todas las compañías del alcance.
    if (!enabled || !validDates) { setLoading(false); return; }
    let current = true;
    setLoading(true); setError('');
    const timer = window.setTimeout(() => {
      void api.conversations(scope, query, cursor).then(result => {
        if (!current) return;
        setData(result);
      }).catch(reason => { if (current) setError(communicationError(reason)); }).finally(() => { if (current) setLoading(false); });
    }, REQUEST_DEBOUNCE_MS);
    return () => { current = false; window.clearTimeout(timer); };
  }, [enabled, scopeKey, query, cursor, page, revision, retry, validDates]);

  const previous = () => { setLoading(true); setData({ items: [], nextCursor: null }); setPage(value => value - 1); };
  const next = () => {
    if (!data.nextCursor) return;
    setCursors(previousCursors => [...previousCursors.slice(0, page + 1), data.nextCursor!]);
    setLoading(true); setData({ items: [], nextCursor: null }); setPage(value => value + 1);
  };
  return <aside className="comm-inbox" aria-label="Conversaciones" aria-busy={loading}>
    <div className="comm-inbox-heading"><h2><MessageCircle size={23} />Todos</h2><button className="comm-icon-button primary" type="button" disabled={busy || !canSend} aria-label="Redactar mensaje" onClick={onCompose}><SquarePen size={19} /></button></div>
    <TextInput label="Buscar conversación" hideLabel startIcon={Search} placeholder="Buscar conversación…" value={query} onChange={event => { setPage(0); setCursors([undefined]); setData({ items: [], nextCursor: null }); setLoading(true); onQueryChange(event.target.value); }} />
    <div className="comm-conversations">
      {data.items.map(item => <button key={item.conversationId} type="button" disabled={busy || loading || !validDates} className={`comm-conversation ${activeId === item.conversationId ? 'selected' : ''}`} onClick={() => onOpen(item.conversationId)}>
        <PersonAvatar employeeId={item.employeeId} name={item.agentFullName || item.agentName} photoUrl={item.photoUrl} hasPhoto={item.hasPhoto} />
        <span className="comm-conversation-body"><strong title={item.agentFullName || undefined}>{item.agentName}</strong>{item.side === 'RECIPIENT' ? <small className="comm-company-tag comm-received-tag">Recibido{!scope.companyId && item.companyName ? ` · ${item.companyName}` : ''}</small> : item.side === 'BROADCAST' ? <small className="comm-company-tag comm-received-tag">Recibido · Solo lectura</small> : !scope.companyId && item.companyName && <small className="comm-company-tag">{item.companyName}</small>}<span>{item.lastMessagePreview}</span></span>
        <span className="comm-conversation-meta"><time>{dateTime(item.lastMessageAt)}</time>{item.unreadReplies > 0 ? <b>{item.unreadReplies}</b> : <small>{statusLabels[item.lastMessageStatus]}</small>}</span>
      </button>)}
      {error ? <div className="comm-no-results" role="alert">{error}<button type="button" className="comm-button" onClick={() => setRetry(value => value + 1)}>Reintentar</button></div> : !data.items.length && <p className="comm-no-results">{!validDates ? 'Seleccione un rango de fechas válido.' : loading ? 'Cargando conversaciones…' : page > 0 ? 'No hay más conversaciones en esta página. Puede volver a la anterior.' : 'No hay conversaciones con estos filtros.'}</p>}
    </div>
    <div className="comm-inbox-pagination">
      <div className="comm-inbox-page-info"><span>{loading ? 'Actualizando…' : error ? 'No se pudo cargar la página' : data.items.length ? `${page * 10 + 1}–${page * 10 + data.items.length} conversaciones` : '0 conversaciones'}</span><small>10 por página</small></div>
      <nav aria-label="Paginación de conversaciones"><button type="button" className="comm-icon-button" aria-label="Página anterior de conversaciones" disabled={busy || loading || !validDates || page === 0} onClick={previous}><ChevronLeft size={16} /></button><span aria-live="polite">Página <b>{page + 1}</b></span><button type="button" className="comm-icon-button" aria-label="Página siguiente de conversaciones" disabled={busy || loading || !validDates || !!error || !data.nextCursor} onClick={next}><ChevronRight size={16} /></button></nav>
    </div>
  </aside>;
}
