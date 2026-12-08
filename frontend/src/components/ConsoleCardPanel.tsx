import {useEffect, useState} from 'react';
import DataTable from '../ui/DataTable';
import SidePanel from '../ui/SidePanel';
import {Tabs} from '../ui/Tabs';
import TablePagination, {PAGE_SIZE} from './TablePagination';
import {api} from '../api';
import {formatDateTime} from '../lib/format';
import {errorMessage} from '../lib/errors';

/** Detalle de las tarjetas de Consola que se consultan aparte: coberturas, alertas preventivas de relevo y subtotales de VISINT. */
export type ConsoleCardView='COVERAGE'|'PREVENTIVE'|'VIS_HUMAN'|'VIS_AUTOMATIC'|'VIS_ESCALATED';
type Row={id:string;code:string;title:string;place:string;owner:string;at:string|null;detail:string};
const VIS_KIND:Record<string,string>={VIS_HUMAN:'HUMAN',VIS_AUTOMATIC:'AUTOMATIC',VIS_ESCALATED:'ESCALATED'};
const TITLES:Record<ConsoleCardView,string>={COVERAGE:'Coberturas pendientes',PREVENTIVE:'Alertas preventivas de relevo',
  VIS_HUMAN:'Pendientes VISINT · Revisión humana',VIS_AUTOMATIC:'Pendientes VISINT · Procesamiento automático',VIS_ESCALATED:'Pendientes VISINT · Sin resultado tras reintentos'};
const COVERAGE_STATE:Record<string,string>={SIN_AGENTE:'Sin agente',REEMPLAZO:'Reemplazo sin relevo',RELEVO_PENDIENTE:'Relevo sin confirmar'};

function mapRow(view:ConsoleCardView,x:any):Row{
  if(view==='COVERAGE')return {id:x.id,code:x.postCode,title:`${x.post} · ${COVERAGE_STATE[x.state]??x.state}`,place:`${x.point} · ${x.client}`,owner:x.responsible,at:x.startsAt,detail:x.shiftCode&&x.shiftCode!=='—'?`Turno ${x.shiftCode}: ${x.detail}`:x.detail};
  if(view==='PREVENTIVE')return {id:x.id,code:'REV',title:x.postName||'—',place:`${x.pointName} · ${x.clientName}`,owner:x.employeeName||'Agente sin ficha',at:x.expectedFrom,detail:x.detail};
  return {id:x.id,code:`VIS-${String(x.id).slice(0,8).toUpperCase()}`,title:x.post,place:`${x.point} · ${x.client}`,owner:x.employee,at:x.at,detail:x.detail};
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
    const window_={offset:page*pageSize,limit:pageSize};
    const params={...filters,...window_};
    const request=view==='COVERAGE'?api.coveragesPage(params)
      :view==='PREVENTIVE'?api.preventiveReliefs().then(r=>({items:r.items.slice(window_.offset,window_.offset+pageSize),total:r.total}))
      :api.visintPendingPage({...params,kind:VIS_KIND[view]});
    void request.then(result=>{if(current){setRows(result.items.map(x=>mapRow(view,x)));setTotal(result.total)}})
      .catch(e=>{if(current)setError(errorMessage(e,{fallback:'No fue posible cargar el detalle.'}))});
    return()=>{current=false};
  },[view,filterKey,page,pageSize]);
  const isVisint=view in VIS_KIND;
  return <SidePanel id="console-card-panel" mode="modal" size="lg" title={TITLES[view]}
    description={total==null?'Cargando…':`${total} ${total===1?'caso':'casos'} · el mismo conjunto que suma la tarjeta`} onClose={onClose}>
    {isVisint&&<Tabs label="Subtotales de Pendientes VISINT" value={view} onChange={v=>onView(v as ConsoleCardView)}
      items={[{value:'VIS_HUMAN',label:`Revisión humana${counts?` (${counts.human})`:''}`},{value:'VIS_AUTOMATIC',label:`Procesamiento automático${counts?` (${counts.automatic})`:''}`},
        {value:'VIS_ESCALATED',label:`Sin resultado tras reintentos${counts?` (${counts.escalated})`:''}`}]}>{null}</Tabs>}
    {error&&<div role="alert" className="csl-validation-error"><span>{error}</span></div>}
    <DataTable caption={TITLES[view]} className="csl-table nov-table" rows={rows} getRowId={row=>row.id}
      emptyMessage={total==null?'Cargando…':'No hay casos pendientes.'}
      columns={[
        {id:'code',header:'ID',cell:row=><span style={{whiteSpace:'nowrap'}}>{row.code}</span>},
        {id:'post',header:'Puesto / turno',cell:row=><><strong>{row.title}</strong><small>{row.place}</small></>},
        {id:'owner',header:'Responsable',cell:row=>row.owner},
        {id:'at',header:'Hora del evento',cell:row=><span style={{whiteSpace:'nowrap'}}>{row.at?formatDateTime(row.at):'—'}</span>},
        {id:'detail',header:'Acción pendiente',cell:row=>row.detail}]}/>
    <TablePagination total={total??0} page={page} loading={total==null&&!error} onChange={setPage} size={pageSize} onSizeChange={size=>{setPageSize(size);setPage(0)}}/>
  </SidePanel>;
}
