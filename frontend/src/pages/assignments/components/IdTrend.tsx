import {formatPeriod} from '../lib/dates';

type Point={periodId:string;score:number};

/** Evolución real del ID: el último valor de cada período SMC (hasta 3), con su etiqueta de período. */
export default function IdTrend({points,className='',emptyClassName=''}:{points?:Point[]|null;className?:string;emptyClassName?:string}){
  if(!points?.length)return <p className={emptyClassName||undefined}>Sin historial de ID registrado.</p>;
  return <div>
    <div className={`id-trend ${className}`.trim()}>{points.map((p,i)=>[i>0?<i key={`linea-${p.periodId}`}/>:null,<span key={p.periodId}>{p.score}</span>])}</div>
    <div className="id-trend-labels">{points.map(p=><span key={p.periodId}>{formatPeriod(p.periodId)}</span>)}</div>
  </div>;
}
