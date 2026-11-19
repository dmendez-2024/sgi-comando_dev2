import { useState } from 'react';
import { ChevronLeft, ChevronRight, Search, Users, X } from 'lucide-react';
import type { Recipient } from './communicationApi';
import { recipientPage, searchRecipients, toggleRecipients } from './recipientSelection';
import PersonAvatar from './PersonAvatar';

export default function RecipientsPicker({ recipients, selected, onChange, ready, showCompany = false }: {
  recipients: Recipient[]; selected: string[]; onChange: (ids: string[]) => void; ready: boolean;
  /** Con "Todas las compañías" cada fila muestra su compañía. */
  showCompany?: boolean;
}) {
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(1);
  const matches = searchRecipients(recipients, query);
  const result = recipientPage(matches, page);
  const selectedIds = new Set(selected);
  const matchedSelected = matches.filter(item => selectedIds.has(item.employeeId)).length;
  const allChecked = matches.length > 0 && matchedSelected === matches.length;
  const selectedCount = recipients.filter(item => selectedIds.has(item.employeeId)).length;
  const selectAll = (checked: boolean) => onChange(toggleRecipients(selected, matches.map(item => item.employeeId), checked));

  return <div className="comm-recipient-picker" aria-busy={!ready}>
    <div className="comm-recipient-toolbar">
      <label className="comm-search comm-recipient-search"><Search size={17} /><input aria-label="Buscar agentes" placeholder={showCompany ? 'Buscar por nombre, cargo, compañía, punto o puesto…' : 'Buscar por nombre, cargo, punto o puesto…'} value={query} onChange={event => { setQuery(event.target.value); setPage(1); }} />{query && <button type="button" className="comm-clear-search" aria-label="Limpiar búsqueda de agentes" onClick={() => { setQuery(''); setPage(1); }}><X size={15} /></button>}</label>
      <span className="comm-recipient-count"><Users size={15} />{ready ? `${matches.length} resultados` : 'Cargando…'}</span>
    </div>
    <div className="comm-recipient-selection">
      <label><input type="checkbox" checked={allChecked} ref={node => { if (node) node.indeterminate = matchedSelected > 0 && !allChecked; }} disabled={!ready || !matches.length} onChange={event => selectAll(event.target.checked)} /><span>{query.trim() ? 'Todos los resultados de la búsqueda' : 'Todos los agentes filtrados'}</span></label>
      <span className="comm-selected-count" role="status">{selectedCount} seleccionados</span>
    </div>
    <div className="comm-agent-table-wrap"><table className="comm-agent-table comm-recipient-table">
      <caption className="comm-sr-only">Agentes disponibles. Se muestran 10 por página.</caption>
      <thead><tr><th scope="col"><span className="comm-sr-only">Seleccionar</span></th><th scope="col">Agente / Supervisor</th><th scope="col">Punto / Puesto</th><th scope="col">Disponibilidad</th></tr></thead>
      <tbody>{ready && result.items.map(item => <tr key={item.employeeId} className={selectedIds.has(item.employeeId) ? 'is-selected' : ''}>
        <td><input id={`comm-recipient-${item.employeeId}`} type="checkbox" aria-label={`Seleccionar a ${item.fullName}`} checked={selectedIds.has(item.employeeId)} onChange={event => onChange(toggleRecipients(selected, [item.employeeId], event.target.checked))} /></td>
        <td><label className="comm-recipient-person" htmlFor={`comm-recipient-${item.employeeId}`}><PersonAvatar className="comm-avatar small" employeeId={item.employeeId} name={item.fullName} photoUrl={item.photoUrl} hasPhoto={item.hasPhoto} /><span><strong>{item.fullName}</strong><small>{item.role}</small>{showCompany && item.companyName && <small className="comm-company-tag">{item.companyName}</small>}</span></label></td>
        <td><span className="comm-recipient-location">{item.pointName || 'Sin punto asignado'}<small>{item.postName || item.coordinationPostName || 'Sin puesto asignado'}</small></span></td>
        <td><span className={`comm-shift-badge ${item.shiftStatus === 'EN_TURNO' ? 'on' : 'off'}`}>{item.shiftLabel}</span>{!item.reachable && <small className="comm-unreachable">Sin vínculo con la app</small>}</td>
      </tr>)}{(!ready || !matches.length) && <tr><td colSpan={4}><div className="comm-recipient-empty">{!ready ? 'Cargando agentes…' : query.trim() ? 'No hay agentes que coincidan con tu búsqueda.' : 'No hay agentes con los filtros seleccionados.'}</div></td></tr>}</tbody>
    </table></div>
    <div className="comm-recipient-footer">
      <div><span>{ready ? `${result.start}–${result.end} de ${matches.length} agentes` : 'Cargando agentes…'}</span><small>10 por página · La selección se conserva entre páginas.</small></div>
      <nav className="comm-recipient-pagination" aria-label="Paginación de agentes"><button type="button" className="comm-icon-button" aria-label="Página anterior de agentes" disabled={!ready || result.page === 1} onClick={() => setPage(result.page - 1)}><ChevronLeft size={16} /></button><span aria-live="polite">Página <b>{result.page}</b> de {result.pages}</span><button type="button" className="comm-icon-button" aria-label="Página siguiente de agentes" disabled={!ready || result.page === result.pages} onClick={() => setPage(result.page + 1)}><ChevronRight size={16} /></button></nav>
    </div>
    <div className="comm-recipient-hint"><span>El mensaje se enviará a los agentes seleccionados, aunque no estén visibles en esta página.</span><button type="button" disabled={!selectedCount || !ready} onClick={() => onChange([])}>Limpiar selección</button></div>
  </div>;
}
