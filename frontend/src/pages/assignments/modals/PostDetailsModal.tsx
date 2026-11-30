import {DialogSurface} from '../../../ui/DialogSurface';
import {MapPinned,ShieldCheck,X} from 'lucide-react';
import {toFixedDigits} from '../../../lib/format';

/** Información del Puesto: foto, ubicación, consignas, habilidades requeridas y novedades. */
export default function PostDetailsModal({details,onClose}:{details:any;onClose:()=>void}){
  return <div className="modal-backdrop post-modal-backdrop" onMouseDown={onClose}><DialogSurface label="Información del puesto" onClose={onClose} className="post-modal" onMouseDown={e=>e.stopPropagation()}>
    <button type="button" className="modal-close" aria-label="Cerrar información del puesto" onClick={onClose}><X/></button>
    <h2>Información del Puesto {details.postCode}</h2>
    <div className="post-modal-meta"><div><strong>Cliente</strong><span>{details.clientName}</span></div><div><strong>Punto</strong><span>{details.pointName}</span></div><div><strong>Ciudad</strong><span>{details.city}</span></div><div><strong>TIER</strong><span>{details.tier}</span></div></div>
    <div className="post-modal-grid">
      <section><h3>1. Foto del puesto</h3><div className="post-photo-placeholder"><ShieldCheck size={42}/><span>Imagen operacional del Puesto</span></div><h3>2. Ubicación del puesto en el Punto</h3><div className="post-map-placeholder"><MapPinned size={32}/><strong>{details.postCode}</strong><span>Plano ATS/SGI cuando esté integrado</span></div></section>
      <section><h3>3. Consignas del puesto</h3>{details.consignments.length?<ul>{details.consignments.map((c:any)=><li key={c.code}><b>{c.title}</b> — {c.instruction}</li>)}</ul>:<p>Sin Consignas vigentes.</p>}<h3>4. Habilidades requeridas del agente (mínimo)</h3><div className="post-requirements">{details.requirements.map((r:any)=><div key={r.code}><span>{r.label}</span><b>{toFixedDigits(Number(r.required),1)}</b></div>)}</div><h3>5. Últimas novedades</h3><div className="modal-empty">Sin Novedades recientes vinculadas al Puesto.</div></section>
    </div>
  </DialogSurface></div>;
}
