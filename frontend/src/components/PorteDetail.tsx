import {useEffect,useState} from 'react';
import {api} from '../api';
import './PorteDetail.css';

/** Bloque "uniform" de VISINT Porte. summary es texto para mostrar: el estado se lee de status. */
type Point={label:string;status:string;summary?:string|null};
type Porte={indicators?:Point[];violations?:{name:string;status:string;summary?:string|null}[]};

const STATUS:Record<string,{label:string;tone:string}>={
  OK:{label:'Cumple',tone:'good'},FAIL:{label:'No cumple',tone:'bad'},OBSERVATION:{label:'Revisar',tone:'warn'},
  NOT_EVALUABLE:{label:'No se pudo revisar',tone:'none'},NOT_APPLICABLE:{label:'No aplica',tone:'none'},
};

/**
 * Puntos del uniforme y la presentación que no cumplen; es una sugerencia para quien supervisa. Si ninguno falla (porte para
 * revisar), muestra los que VISINT dejó en duda: son el motivo del caso.
 */
export default function PorteDetail({executionId}:{executionId:string}){
  const [porte,setPorte]=useState<Porte|null>(null);
  const [done,setDone]=useState(false);
  useEffect(()=>{
    let live=true;setPorte(null);setDone(false);
    api.operationPorte(executionId).then((p:Porte)=>{if(live)setPorte(p)}).catch(()=>{}).finally(()=>{if(live)setDone(true)});
    return()=>{live=false};
  },[executionId]);
  const all=[...(porte?.indicators??[]),...(porte?.violations??[]).map(v=>({label:v.name,status:v.status,summary:v.summary}))];
  const failed=all.filter(row=>row.status==='FAIL');
  const rows=failed.length?failed:all.filter(row=>row.status==='OBSERVATION'||row.status==='NOT_EVALUABLE');
  return <section className="porte-detail" aria-label="Detalle de porte">
    <h4>Uniforme y presentación</h4>
    {!rows.length&&<p>{done?all.length?'Ningún punto incumplido.':'Sin detalle por punto.':'Cargando…'}</p>}
    {rows.length>0&&<ul>{rows.map((row,i)=>{const s=STATUS[row.status]??{label:row.status,tone:'none'};
      return <li key={`${row.label}-${i}`}><div><strong>{row.label}</strong>{row.summary&&<small>{row.summary}</small>}</div><span className={`porte-badge ${s.tone}`}>{s.label}</span></li>})}</ul>}
  </section>;
}
