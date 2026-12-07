import type {ReactNode} from 'react';
import {AlertTriangle, CalendarDays, CheckCircle2, Clock3, Gauge, Gavel, Hash, ScanFace, Target, XCircle} from 'lucide-react';
import {Textarea} from '../ui/Field';
import {dateFormatter} from '../lib/format';

/** Ejecución que VISINT evaluó como "no cumple" el umbral (GET /api/visint/exceptions). */
export type VisintException={
  reviewId:string;executionId:string;module:string;validationType:'SITE'|'FACE'|'CREDENTIAL';groupName:string|null;taskName:string|null;
  employeeName:string|null;executedAt:string;reviewedAt:string;companyId:string;companyName:string|null;companyCode:string|null;
  clientName:string|null;city:string|null;pointName:string|null;postName:string|null;findings:string|null;reasonCode:string|null;
  matchScore:number|null;matchThreshold:number;simulated:boolean;status:string;
  monitorDecision:'CONFIRMED'|'DISMISSED'|null;monitorComment:string|null;monitorBy:string|null;monitorAt:string|null;
  pointId:string;postId:string;employeeId:string;
  /** Bitácora: documentos rechazados del mismo registro del visitante (una sola excepción por ingreso). */
  documents?:string[];
  documentRefs?:{executionId:string;name:string}[];
};

/** Incidente de Consola que se generó desde la excepción para aplicar la sanción (opción "¿Genera sanción?"). */
export type VisintSanctionIncident={id:string;code:string;status:string;sanction:boolean};

export const moduleLabel=(value:string)=>({PATRULLA:'Patrulla',CONSIGNA:'Consigna',BITACORA:'Bitácora',RELEVO:'Relevo'} as Record<string,string>)[value]??value;
const pct=(value:number|null)=>value==null?'Sin dato':`${Math.round(value*100)} %`;
const fmt=(value:string|null)=>value?dateFormatter('es-EC',{day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit'}).format(new Date(value)):'—';
/** Motivo de VISINT en palabras; el código queda en el resumen operativo. */
const reasonLabel=(code:string|null,type?:VisintException['validationType'])=>code==null?'Sin dato':(type==='FACE'?{NO_REFERENCE_ABOVE_THRESHOLD:'El rostro no alcanza el umbral',FAIL_NO_MATCH:'El rostro no coincide con la foto del agente',NO_FACE:'No se detectó un rostro en la foto'} as Record<string,string>:type==='CREDENTIAL'?{NO_REFERENCE_ABOVE_THRESHOLD:'El documento no alcanza el umbral',FAIL_NO_MATCH:'No coincide con el modelo del documento'} as Record<string,string>:{} as Record<string,string>)[code]??({
  NO_REFERENCE_ABOVE_THRESHOLD:'Ninguna foto estándar alcanza el umbral',FAIL_NO_MATCH:'No coincide con la foto estándar',
  BLURRY:'Foto borrosa',TOO_DARK:'Foto demasiado oscura',LOW_RESOLUTION:'Resolución insuficiente',
} as Record<string,string>)[code]??code.replaceAll('_',' ').toLowerCase().replace(/^./,c=>c.toUpperCase());
const validationLabel=(value:VisintException['validationType'])=>value==='FACE'?'Rostro del agente':value==='CREDENTIAL'?'Credencial':'Foto del lugar vs. foto estándar';

function Detail({icon,label,value}:{icon:ReactNode;label:string;value:string}){return <div><dt>{icon}{label}</dt><dd>{value}</dd></div>}

/** Resultado de VISINT con la misma lista de datos que el resto del detalle de Consola. */
export function VisintResult({item}:{item:VisintException}){
  return <section className="csl-view-note">
    <h4>Resultado de VISINT</h4>
    <dl className="csl-detail-list csl-view-details">
      <Detail icon={<ScanFace size={14}/>} label="Validación" value={validationLabel(item.validationType)}/>
      <Detail icon={<Hash size={14}/>} label="Motivo" value={`${reasonLabel(item.reasonCode,item.validationType)}${item.simulated?' (VISINT simulado)':''}`}/>
      <Detail icon={<Gauge size={14}/>} label="Coincidencia" value={pct(item.matchScore)}/>
      <Detail icon={<Target size={14}/>} label="Umbral exigido" value={pct(item.matchThreshold)}/>
      <Detail icon={<Clock3 size={14}/>} label="Ejecutado" value={fmt(item.executedAt)}/>
      <Detail icon={<CalendarDays size={14}/>} label="Evaluado" value={fmt(item.reviewedAt)}/>
    </dl>
  </section>;
}

/**
 * Revisión del monitorista con el patrón de Novedades: comentario, aviso de estado y error.
 * Las acciones (Confirmar, Descartar, Generar sanción) van en el pie del panel.
 */
export function VisintReview({item,editable,comment,onCommentChange,error,sanctionIncident}:{
  item:VisintException;editable:boolean;comment:string;onCommentChange:(value:string)=>void;error:string;
  sanctionIncident?:VisintSanctionIncident|null;
}){
  const pending=!item.monitorDecision;
  return <>
    {pending&&editable
      ?<Textarea label="Comentario de revisión" value={comment} maxLength={1000} onChange={event=>onCommentChange(event.target.value)} placeholder="Obligatorio: la acción correctiva si confirma que no cumple, o el motivo si la ejecución sí cumple."/>
      :<label className="nov-modal-field"><span>Comentario de revisión</span>
        <div className={`nov-readonly-copy${item.monitorComment?'':' empty'}`}>{item.monitorComment||'Sin revisión registrada.'}</div></label>}
    {pending&&<div className="nov-publication confirmed"><ScanFace size={16}/><span>Pendiente: confirme que no cumple (con la acción correctiva) o descarte la alerta si la ejecución sí cumple.</span></div>}
    {item.monitorDecision==='CONFIRMED'&&<div className="nov-publication approved"><CheckCircle2 size={16}/><span>No cumple (confirmado) · {item.monitorBy} · {fmt(item.monitorAt)}</span></div>}
    {item.monitorDecision==='DISMISSED'&&<div className="nov-publication discarded"><XCircle size={16}/><span>Alerta descartada: la ejecución sí cumple · {item.monitorBy} · {fmt(item.monitorAt)}</span></div>}
    {item.monitorDecision==='CONFIRMED'&&(sanctionIncident
      ?<div className="nov-publication finalized"><Gavel size={16}/><span>Incidente {sanctionIncident.code} ({sanctionIncident.status==='FINALIZED'?'finalizado':'borrador'}){sanctionIncident.sanction?' con sanción':' sin sanción'}.</span></div>
      :editable&&<div className="nov-publication discarded"><Gavel size={16}/><span>Si corresponde sancionar al agente, use «Generar sanción»: se notifica un incidente con «¿Genera sanción?».</span></div>)}
    {error&&<div className="nov-modal-error"><AlertTriangle size={15}/>{error}</div>}
  </>;
}
