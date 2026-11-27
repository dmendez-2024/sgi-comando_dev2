import {NEXT_TASK_MS} from '../../../ui/timing';
import {useCallback,useRef,useState} from 'react';
import {api} from '../../../api';
import {errorMessage} from '../lib/rules';
import {useLatest} from '../lib/useStableHandlers';
import type {Evaluation,WeekData} from '../types';

/**
 * Evaluación de una persona contra los turnos cargados (verde / ámbar / rojo). Cada semana evaluada se pinta en cuanto
 * llega (las que están en caché se pintan al instante), en lugar de esperar a todas.
 */
export function useEvaluation({windowData,onError}:{windowData:WeekData[];onError:(message:string)=>void}){
  const [selectedEmployeeId,setSelectedEmployeeId]=useState('');
  const [evaluations,setEvaluations]=useState<Map<string,Evaluation>>(()=>new Map());
  const [evaluating,setEvaluating]=useState(false);
  const cacheRef=useRef(new Map<string,Evaluation[]>());
  const pendingRef=useRef(new Map<string,Promise<Evaluation[]>>());
  const tokenRef=useRef(0);
  const generationRef=useRef(new Map<string,number>());
  const weeksRef=useLatest(windowData);
  const onErrorRef=useLatest(onError);

  const evaluate=useCallback(async(employeeId:string,force=false)=>{
    const weeks=weeksRef.current;if(!weeks.length)return;
    const token=++tokenRef.current,generation=generationRef.current.get(employeeId)??0;setEvaluating(true);
    const merge=(batch:Evaluation[])=>{if(token!==tokenRef.current||!batch.length)return;setEvaluations(prev=>{const next=new Map(prev);for(const x of batch)next.set(x.shiftOccurrenceId,x);return next})};
    try{
      await Promise.all(weeks.map(async w=>{
        const key=`${employeeId}|${w.plan.id}`;
        const cached=!force?cacheRef.current.get(key):undefined;
        if(cached){merge(cached);return}
        // Si la misma evaluación ya está en curso (llegaron varias semanas seguidas), se reutiliza en lugar de repetirla.
        let request=!force?pendingRef.current.get(key):undefined;
        if(!request){
          request=api.assignmentEvaluate(w.plan.id,employeeId) as Promise<Evaluation[]>;
          pendingRef.current.set(key,request);
          const own=request;void own.finally(()=>{if(pendingRef.current.get(key)===own)pendingRef.current.delete(key)}).catch(()=>{});
        }
        const result=await request;
        if((generationRef.current.get(employeeId)??0)!==generation)return;
        cacheRef.current.set(key,result);merge(result);
      }));
    }catch(e){if(token===tokenRef.current)onErrorRef.current(errorMessage(e))}
    finally{if(token===tokenRef.current)setEvaluating(false)}
  },[weeksRef,onErrorRef]);

  const clear=useCallback(()=>{tokenRef.current++;setSelectedEmployeeId('');setEvaluations(new Map());setEvaluating(false)},[]);
  /** Selecciona a la persona y pinta su evaluación. */
  const select=useCallback((employeeId:string)=>{tokenRef.current++;setSelectedEmployeeId(employeeId);setEvaluations(new Map());window.setTimeout(()=>void evaluate(employeeId),NEXT_TASK_MS)},[evaluate]);
  /** Descarta también respuestas en vuelo anteriores al cambio de asignación. */
  const invalidate=useCallback((employeeId:string)=>{generationRef.current.set(employeeId,(generationRef.current.get(employeeId)??0)+1);for(const key of Array.from(cacheRef.current.keys()))if(key.startsWith(`${employeeId}|`))cacheRef.current.delete(key);for(const key of Array.from(pendingRef.current.keys()))if(key.startsWith(`${employeeId}|`))pendingRef.current.delete(key)},[]);
  /** Tras asignar o quitar: invalida la caché de la persona y la vuelve a evaluar. */
  const refresh=useCallback((employeeId:string)=>{invalidate(employeeId);window.setTimeout(()=>void evaluate(employeeId,true),NEXT_TASK_MS)},[evaluate,invalidate]);

  return{selectedEmployeeId,evaluations,evaluating,evaluate,select,clear,refresh,invalidate};
}
