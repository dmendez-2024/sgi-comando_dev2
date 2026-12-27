import './FactorPersonnelTable.css';
import {StatusBadge} from '../ui/StatusBadge';
import type {Tone} from '../ui/statusCatalog';
import {formatGuayaquilDateTime,formatOneDecimal,formatPercent,formatShortDate} from '../lib/format';
import {hrCivilDate} from '../lib/humanResources';
import {FACTOR_STATUS_LABEL,FACTOR_UNAVAILABILITY_LABEL,FACTOR_UTILIZATION_LIMIT,type FactorRows,type FactorTableReport} from '../lib/factorPersonnel';
import {utilLevel} from '../lib/utilization';
import TablePagination,{PAGE_SIZE,pageSlice} from './TablePagination';
import {useEffect,useMemo,useState} from 'react';

export type FactorTableState={status:'idle'|'loading'|'ready'|'error';report:FactorTableReport|null;error:string};

/** Tabla del clic en Factor hombre: personas con utilización de 56 días menor a 80 %, de menor a mayor. */
export function FactorPersonnelTable({state,rows,clientId,companyName,onOpenEmployee}:{state:FactorTableState;rows:FactorRows|null;clientId:string;companyName:string;onOpenEmployee?:(employeeId:string)=>void}){
  const [page,setPage]=useState(0);
  const [size,setSize]=useState(PAGE_SIZE);
  useEffect(()=>setPage(0),[rows]);
  const paged=useMemo(()=>pageSlice(rows?.rows??[],page,size),[rows,page,size]);
  if(clientId)return <div className="dash-v6-no-history"><strong>N/A — Indicador no aplicable</strong><span>El factor hombre se compara a nivel de compañía; con filtro de cliente no aplica.</span></div>;
  if(state.status==='error')return <div className="dash-v6-no-history"><strong>{state.error}</strong></div>;
  if(state.status!=='ready'||!rows||!state.report)return <div className="dash-v6-no-history">Cargando personal…</div>;
  const report=state.report;
  const from=hrCivilDate(report.utilizationStart),to=hrCivilDate(report.end56);
  const cutDate=report.cut?.calculatedAt;
  return <div className="dash-v6-factor-personnel">
    <div className="dash-v6-factor-chips">
      <span>Ventana: {from} al {to} (56 días)</span>
      <span>Corte: {cutDate?formatGuayaquilDateTime(new Date(cutDate)):'Sin corte'}</span>
      <span>Compañía: {companyName||'Todas las compañías'}</span>
      <span>No depende de la semana seleccionada</span>
    </div>
    {rows.rows.length===0
      ?<div className="dash-v6-no-history"><strong>Ninguna persona del factor hombre tiene utilización menor a {FACTOR_UTILIZATION_LIMIT} % en la ventana.</strong></div>
      :<><div className="dash-v6-table-wrap"><table aria-label={`Personal del factor hombre con utilización menor a ${FACTOR_UTILIZATION_LIMIT} % en 56 días`}>
        <thead><tr><th scope="col" style={{width:'34%'}}>Persona y rol</th><th scope="col" style={{width:'17%'}}>Utilización 56 días</th><th scope="col" style={{width:'17%'}}>Horas asignadas / capacidad</th><th scope="col" style={{width:'14%'}}>Estado</th><th scope="col" style={{width:'18%'}}>Indisponibilidad</th></tr></thead>
        <tbody>{paged.items.map(row=>{
          const person=row.person,u=person.utilization,level=utilLevel(u.level);
          const unavailable=person.unavailability;
          return <tr key={person.employeeId}>
            <td>
              <button type="button" className="dash-v6-factor-person" onClick={()=>onOpenEmployee?.(person.employeeId)} disabled={!onOpenEmployee} title="Abrir la ficha en Recurso Humano">{person.name}</button>
              <div className="dash-v6-factor-sub">{person.role} · {person.company}</div>
            </td>
            <td>
              <div>{formatPercent(row.pct)}</div>
              {level&&<StatusBadge label={level.label} tone={level.tone as Tone}/>}
            </td>
            <td>{formatOneDecimal(u.scheduled??0)} h / {formatOneDecimal(u.capacity??0)} h</td>
            <td>
              {FACTOR_STATUS_LABEL[person.status]}
              {person.status==='WORKING'&&person.post&&<div className="dash-v6-factor-sub">{person.post}</div>}
            </td>
            <td>
              {unavailable
                ?<>{FACTOR_UNAVAILABILITY_LABEL[unavailable.type]??unavailable.type}<div className="dash-v6-factor-sub">{formatShortDate(new Date(unavailable.startsAt))} al {formatShortDate(new Date(unavailable.endsAt))}</div></>
                :<span className="dash-v6-factor-sub">—</span>}
            </td>
          </tr>;
        })}</tbody>
      </table></div>
      <TablePagination total={rows.rows.length} page={paged.current} size={size} onChange={setPage} onSizeChange={value=>{setSize(value);setPage(0)}}/></>}
    {rows.withoutPct>0&&<p className="dash-v6-factor-sub">
      {rows.withoutPct} persona{rows.withoutPct===1?'':'s'} sin % oficial de 56 días no se muestra{rows.withoutPct===1?'':'n'}.
    </p>}
  </div>;
}
