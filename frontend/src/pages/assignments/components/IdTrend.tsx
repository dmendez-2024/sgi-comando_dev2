import {idTrend} from '../lib/rules';

export default function IdTrend({score,className=''}:{score:unknown;className?:string}){
  const values=idTrend(score);
  return <div className={`id-trend ${className}`.trim()}><span>{values[0]}</span><i/><span>{values[1]}</span><i/><span>{values[2]}</span></div>;
}
