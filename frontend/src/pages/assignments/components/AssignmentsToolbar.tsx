import {CalendarDays,ChevronLeft,ChevronRight,RefreshCcw,Save,Send} from 'lucide-react';
import SearchableSelect from '../../../ui/SearchableSelect';
import {addDays,formatDate} from '../lib/dates';
import {pendingPublication,pendingPublicationLabel,pendingWeeksLabel,type PendingWeek} from '../hooks/usePendingPublication';
import type {ClientOption,Company,Plan,Point} from '../types';

type Props={
  companyName:string;plan:Plan|null;canEdit:boolean;
  /** Todas las semanas con cambios sin publicar (el Borrador abarca varias) y si queda alguna publicada sin Borrador. */
  pendingWeeks?:PendingWeek[];closedWeeks?:boolean;
  showCompanyFilter:boolean;companies:Company[];companyId:string;selectedCompany?:Company;onCompany:(id:string)=>void;
  clients:ClientOption[];clientFilter:string;onClient:(value:string)=>void;
  points:Point[];pointFilter:string;selectedPoint?:Point;onPoint:(value:string)=>void;
  weekStart:string;minWeekStart:string;maxWeekStart:string;onWeek:(delta:number)=>void;onToday:()=>void;
  saving:boolean;onSaveDraft:()=>void;publishing:boolean;onPublish:()=>void;onOpenRevision?:()=>void;onDiscardRevision?:()=>void;
  busy:boolean;refreshDisabled:boolean;onRefresh:()=>void;
};

/**
 * Cabecera de página (CAJ-STD-UI-001 §2.5): título y estado del plan a la izquierda, acciones (Guardar borrador,
 * Actualizar, Publicar) a la derecha y, debajo, la barra de filtros (Compañía / Cliente / Punto / semana / Hoy).
 */
export default function AssignmentsToolbar(p:Props){
  const status=p.plan?.status;const draft=status==='DRAFT';
  const pendingWeeks=p.pendingWeeks??(p.plan&&pendingPublication(p.plan)?[{weekStart:p.plan.weekStart,count:pendingPublication(p.plan)}]:[]);
  const pending=pendingWeeks.reduce((sum,w)=>sum+w.count,0);
  // Solo se nombra la semana cuando los cambios están en otra distinta de la elegida.
  const pendingText=pending===0?'sin cambios':`${pendingPublicationLabel(pending)}${pendingWeeks.some(w=>w.weekStart!==p.plan?.weekStart)?` en ${pendingWeeksLabel(pendingWeeks)}`:''}`;
  const publishDisabled=p.publishing||p.saving||p.busy||Boolean(p.plan?.draftStale);
  const clientLabel=p.clients.find(client=>client.id===p.clientFilter)?.name??'Todos los clientes';
  return <div className="assignment-toolbar">
    <div>
      <div className="assignment-title-row"><h1 id="cj-page-title" tabIndex={-1}>Asignaciones: {p.companyName||'—'}</h1><span>Timeline operacional</span>
        {p.plan?.revisionId&&<span className="assignment-revision-status" role="status">Revisión V{(p.plan.publicationVersion??0)+1} · Borrador{p.canEdit&&` · ${pendingText}`}{p.canEdit&&pending>0&&<> · <button type="button" className="assignment-revision-publish" onClick={p.onPublish} disabled={publishDisabled}>{p.publishing?'Publicando…':'Publicar'}</button></>}</span>}</div>
      {p.plan?.revisionId&&p.canEdit&&pending>0&&<p className="assignment-revision-hint">Los cambios de este Borrador, incluidos los turnos vacíos cubiertos, no llegan al teléfono ni a Consola hasta pulsar Publicar. Un turno vacío que ya empezó o empieza dentro del margen se cubre al instante.</p>}
      {p.plan?.draftStale&&<p role="alert">{p.plan.draftStaleMessage??'La operación cambió después de abrir este Borrador. Consulte la vigente y descarte/reabra la revisión.'}</p>}
    </div>
    <div className="assignment-toolbar-actions">
      {p.showCompanyFilter&&<SearchableSelect className="assignment-searchable-select nov-field company" title={p.selectedCompany?.name} value={p.companyId} onChange={p.onCompany} ariaLabel="Compañía" searchPlaceholder="Buscar compañía…" options={p.companies.map(c=>({value:c.id,label:c.name}))}/>}
      <SearchableSelect className="assignment-searchable-select nov-field" title={clientLabel} value={p.clientFilter} onChange={p.onClient} ariaLabel="Cliente" searchPlaceholder="Buscar cliente…" options={[{value:'',label:'Todos los clientes'},...p.clients.map(client=>({value:client.id,label:client.name}))]}/>
      <SearchableSelect className="assignment-searchable-select nov-field" title={p.selectedPoint?.name??'Todos los puntos'} value={p.pointFilter} onChange={p.onPoint} ariaLabel="Punto" searchPlaceholder="Buscar punto…" options={[{value:'',label:'Todos los puntos'},...p.points.map(point=>({value:point.id,label:point.name}))]}/>
      <div className="week-switcher"><button type="button" aria-label="Semana anterior" title="Semana anterior" onClick={()=>p.onWeek(-7)} disabled={p.weekStart<=p.minWeekStart}><ChevronLeft size={16}/></button><span><CalendarDays size={16}/>{formatDate(p.weekStart)} – {formatDate(addDays(p.weekStart,6))}</span><button type="button" aria-label="Semana siguiente" title="Semana siguiente" onClick={()=>p.onWeek(7)} disabled={p.weekStart>=p.maxWeekStart}><ChevronRight size={16}/></button></div>
      <button type="button" className="secondary-button today-button" onClick={p.onToday}>Hoy</button>
    </div>
    <div className="assignment-publish-row">
      {(status==='PUBLISHED'||p.plan?.revisionId&&p.closedWeeks)&&p.canEdit&&p.onOpenRevision&&<button type="button" className="draft-save-button" onClick={p.onOpenRevision} disabled={p.busy||p.saving||p.publishing||Boolean(p.plan?.editableFrom&&p.plan.editableFrom>addDays(p.plan.weekStart,6))}>Preparar Borrador</button>}
      {p.plan?.revisionId&&p.canEdit&&p.onDiscardRevision&&<button type="button" className="secondary-button" onClick={p.onDiscardRevision} disabled={p.busy||p.saving||p.publishing}>Descartar Borrador</button>}
      {draft&&p.canEdit&&<button type="button" className="draft-save-button" onClick={p.onSaveDraft} disabled={p.saving}><Save size={15}/>{p.saving?'Guardando…':'Guardar borrador'}</button>}
      <button type="button" className="ser-refresh assignment-refresh" onClick={p.onRefresh} disabled={p.refreshDisabled} aria-busy={p.busy}><RefreshCcw size={15}/>{p.busy?'Actualizando…':'Actualizar'}</button>
      {draft&&p.canEdit&&<button type="button" className="publish-button" onClick={p.onPublish} disabled={publishDisabled}><Send size={15}/>{p.publishing?'Publicando…':`Publicar V${(p.plan?.publicationVersion??0)+1}`}</button>}
    </div>
  </div>;
}
