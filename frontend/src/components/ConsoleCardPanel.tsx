import {useEffect, useState} from 'react';
import DataTable from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';
import {Tabs} from '../ui/Tabs';
import TablePagination, {PAGE_SIZE} from './TablePagination';
import {api} from '../api';
import {formatDateTime} from '../lib/format';
import {errorMessage} from '../lib/errors';

/** Detalle de las tarjetas de Consola que se consultan aparte: coberturas, alertas preventivas de relevo y subtotales de VISINT. */
export type ConsoleCardView='COVERAGE'|'REASSIGN'|'PREVENTIVE'|'VIS_HUMAN'|'VIS_AUTOMATIC'|'VIS_ESCALATED';
export type CardRow={id:string;code:string;title:string;place:string;owner:string;at:string|null;detail:string;status?:string};
type Row=CardRow;
const VIS_KIND:Record<string,string>={VIS_HUMAN:'HUMAN',VIS_AUTOMATIC:'AUTOMATIC',VIS_ESCALATED:'ESCALATED'};
const TITLES:Record<ConsoleCardView,string>={COVERAGE:'Coberturas pendientes',REASSIGN:'Reasignaciones activas',PREVENTIVE:'Alertas preventivas de relevo',
  VIS_HUMAN:'Pendientes VISINT · Revisión humana',VIS_AUTOMATIC:'Pendientes VISINT · Procesamiento automático',VIS_ESCALATED:'Pendientes VISINT · Vencidos o escalados'};
const COVERAGE_STATE:Record<string,string>={SIN_AGENTE:'Sin agente',REEMPLAZO:'Reemplazo sin relevo',RELEVO_PENDIENTE:'Relevo sin confirmar'};
/** Estado de la revisión VISINT. El rechazo espera la decisión del Monitor: «Pendiente», como en la tabla y el detalle de la Consola
    («No cumple» es la decisión del Monitor). Sin veredicto todavía, los mismos textos del detalle de la ejecución (Operación). */
const VISINT_STATE:Record<string,string>={FAILED:'Pendiente',QUEUED_FOR_VISINT:'En revisión',ERROR_RETRYABLE:'Reintentando',ERROR_FINAL:'Error VISINT'};

function mapRow(view:ConsoleCardView,x:any):Row{
  if(view==='COVERAGE'||view==='REASSIGN')return {id:x.id,code:x.postCode,title:`${x.post} · ${COVERAGE_STATE[x.state]??x.state}`,place:`${x.point} · ${x.client}`,owner:x.responsible,status:COVERAGE_STATE[x.state]??x.state,at:x.startsAt,detail:x.shiftCode&&x.shiftCode!=='—'?`Turno ${x.shiftCode}: ${x.detail}`:x.detail};
  if(view==='PREVENTIVE')return {id:x.id,code:'REV',title:x.postName||'—',place:`${x.pointName} · ${x.clientName}`,owner:x.employeeName||'Agente sin ficha',status:'Alerta preventiva',at:x.expectedFrom,detail:x.detail};
  return {id:x.id,code:`VIS-${String(x.id).slice(0,8).toUpperCase()}`,title:x.post,place:`${x.point} · ${x.client}`,owner:x.employee,status:VISINT_STATE[x.status]??x.status,at:x.at,detail:x.detail};
}

/** Página de una de las vistas consultadas aparte, ya convertida a filas de la tabla de tarjetas. */
export function cardViewLoader(view:ConsoleCardView,filters:Record<string,string>){
  return async(offset:number,limit:number):Promise<{items:Row[];total:number}>=>{
    const params={...filters,offset,limit};
    const result=await (view==='COVERAGE'?api.coveragesPage(params):view==='REASSIGN'?api.reassignmentsPage(params)
      :view==='PREVENTIVE'?api.preventiveReliefs().then(r=>({items:r.items.slice(offset,offset+limit),total:r.total}))
      :api.visintPendingPage({...params,kind:VIS_KIND[view]}));
    return {items:result.items.map(x=>mapRow(view,x)),total:result.total};
  };
}

export default function ConsoleCardPanel({view,onView,onClose,filters,counts}:{view:ConsoleCardView;onView:(view:ConsoleCardView)=>void;onClose:()=>void;
  filters:Record<string,string>;counts:{automatic:number;human:number;escalated:number}|null}){
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [rows,setRows]=useState<Row[]>([]);
  const [total,setTotal]=useState<number|null>(null);
  const [error,setError]=useState('');
  const filterKey=JSON.stringify(filters);
  useEffect(()=>{setPage(0)},[view,filterKey]);
  useEffect(()=>{
    let current=true;setRows([]);setTotal(null);setError('');
    void cardViewLoader(view,filters)(page*pageSize,pageSize).then(result=>{if(current){setRows(result.items);setTotal(result.total)}})
      .catch(e=>{if(current)setError(errorMessage(e,{fallback:'No fue posible cargar el detalle.'}))});
    return()=>{current=false};
    // eslint-disable-next-line react-hooks/exhaustive-deps
  },[view,filterKey,page,pageSize]);
  const isVisint=view in VIS_KIND;
  return <SidePanel id="console-card-panel" mode="modal" size="lg" title={TITLES[view]}
    description={total==null?'Cargando…':`${total} ${total===1?'caso':'casos'} · el mismo conjunto que suma la tarjeta`} onClose={onClose}>
    {isVisint&&<Tabs label="Subtotales de Pendientes VISINT" value={view} onChange={v=>onView(v as ConsoleCardView)}
      items={[{value:'VIS_HUMAN',label:`Revisión humana${counts?` (${counts.human})`:''}`},{value:'VIS_AUTOMATIC',label:`Procesamiento automático${counts?` (${counts.automatic})`:''}`},
        {value:'VIS_ESCALATED',label:`Vencidos o escalados${counts?` (${counts.escalated})`:''}`}]}>{null}</Tabs>}
    {error&&<div role="alert" className="csl-validation-error"><span>{error}</span></div>}
    <CardTable caption={TITLES[view]} rows={rows} total={total}/>
    <TablePagination total={total??0} page={page} loading={total==null&&!error} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
  </SidePanel>;
}

function CardTable({caption,rows,total}:{caption:string;rows:Row[];total:number|null}){
  return <DataTable caption={caption} className="csl-table nov-table" rows={rows} getRowId={row=>row.id}
    emptyMessage={total==null?'Cargando…':'No hay casos pendientes.'}
    columns={[
      {id:'code',header:'ID',cell:row=><span style={{whiteSpace:'nowrap'}}>{row.code}</span>},
      {id:'post',header:'Puesto / turno',cell:row=><><strong>{row.title}</strong><small>{row.place}</small></>},
      {id:'owner',header:'Responsable',cell:row=>row.owner},
      {id:'status',header:'Estado',cell:row=>row.status||'—'},
      {id:'at',header:'Hora del evento',cell:row=><span style={{whiteSpace:'nowrap'}}>{row.at?formatDateTime(row.at):'—'}</span>},
      {id:'detail',header:'Acción pendiente',cell:row=>row.detail}]}/>;
}

/** Casos de una tarjeta en la tabla de resultados: cada pestaña pide su propio conjunto exacto. */
export type ConsoleListTab={value:string;label:string;load:(offset:number,limit:number)=>Promise<{items:Row[];total:number}>};
export function ConsoleCardResults({caption,tabs,tab,onTab,reloadKey}:{caption:string;tabs:ConsoleListTab[];tab:string;onTab:(value:string)=>void;reloadKey:string}){
  const [page,setPage]=useState(0);
  const [pageSize,setPageSize]=useState(PAGE_SIZE);
  const [rows,setRows]=useState<Row[]>([]);
  const [total,setTotal]=useState<number|null>(null);
  const [error,setError]=useState('');
  const active=tabs.find(x=>x.value===tab)??tabs[0];
  useEffect(()=>{setPage(0)},[tab,reloadKey]);
  useEffect(()=>{
    let current=true;setRows([]);setTotal(null);setError('');
    void active.load(page*pageSize,pageSize).then(r=>{if(current){setRows(r.items);setTotal(r.total)}})
      .catch(e=>{if(current)setError(errorMessage(e,{fallback:'No fue posible cargar el detalle.'}))});
    return()=>{current=false};
    // eslint-disable-next-line react-hooks/exhaustive-deps
  },[active.value,reloadKey,page,pageSize]);
  return <>
    {tabs.length>1&&<Tabs label={caption} value={active.value} onChange={onTab} items={tabs.map(x=>({value:x.value,label:x.label}))}>{null}</Tabs>}
    {error&&<div role="alert" className="csl-validation-error"><span>{error}</span></div>}
    <div className="csl-table-wrap nov-table-wrap"><CardTable caption={caption} rows={rows} total={total}/></div>
    <TablePagination total={total??0} page={page} loading={total==null&&!error} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
  </>;
}
