import {useCallback,useEffect,useMemo,useRef,useState} from 'react';
import {api} from '../../../api';
import {WEEK_CACHE_LIMIT} from '../constants';
import {errorMessage} from '../lib/rules';
import type {Assignment,Plan,WeekData} from '../types';
import {pendingPublication,type PendingWeek} from './usePendingPublication';

const keyOf=(companyId:string,weekStart:string)=>`${companyId}|${weekStart}`;
const weekDistance=(a:string,b:string)=>Math.abs(new Date(`${a}T12:00:00`).getTime()-new Date(`${b}T12:00:00`).getTime());

/**
 * Semanas de Asignaciones con pintado progresivo: cada semana entra al estado en cuanto responde (la semana actual
 * se pide primero), en lugar de esperar a que lleguen todas. Las semanas ya cargadas quedan en una caché por Compañía,
 * así que al volver a una zona del timeline se pinta al instante sin volver a pedirla.
 *
 * - visibleStarts: semanas que se muestran (se derivan de la caché sin esperar red).
 * - fetchStarts: semanas que se deben pedir (normalmente las visibles con un pequeño debounce de scroll).
 */
export function useAssignmentWeeks({companyId,user,currentWeek,visibleStarts,fetchStarts,onError}:{
  companyId:string;user:string;currentWeek:string;visibleStarts:string[];fetchStarts:string[];onError:(message:string)=>void;
}){
  const [cache,setCache]=useState<Map<string,WeekData>>(()=>new Map());
  const [inFlight,setInFlight]=useState(0);
  // La generación cambia con la Compañía, el usuario o una recarga forzada: las respuestas de generaciones viejas se descartan.
  const generationRef=useRef(0);
  const requestedRef=useRef(new Map<string,number>());
  const contextRef=useRef({companyId,currentWeek,visibleStarts,onError});
  contextRef.current={companyId,currentWeek,visibleStarts,onError};

  const cacheRef=useRef(cache);cacheRef.current=cache;

  useEffect(()=>{generationRef.current++;requestedRef.current.clear();setCache(new Map())},[companyId,user]);

  const store=useCallback((data:WeekData)=>{
    setCache(prev=>{
      if(JSON.stringify(prev.get(keyOf(data.plan.companyId,data.plan.weekStart)))===JSON.stringify(data))return prev;
      const next=new Map(prev);next.set(keyOf(data.plan.companyId,data.plan.weekStart),data);
      if(next.size>WEEK_CACHE_LIMIT){
        const {currentWeek:anchor,visibleStarts:keep}=contextRef.current;const keepSet=new Set(keep);
        const evictable=Array.from(next.entries()).filter(([,w])=>!keepSet.has(w.plan.weekStart)).sort((a,b)=>weekDistance(b[1].plan.weekStart,anchor)-weekDistance(a[1].plan.weekStart,anchor));
        for(const [key] of evictable){if(next.size<=WEEK_CACHE_LIMIT)break;next.delete(key)}
      }
      return next;
    });
  },[]);

  /**
   * Pide las semanas indicadas; con force=true las vuelve a pedir aunque estén en caché (sin borrar lo pintado).
   * Preparar, descartar y publicar cambian varias semanas a la vez: al forzar también se piden la elegida y las que
   * tienen cambios sin publicar, y las demás salen de la caché para no mostrar un Borrador que ya se cerró.
   */
  const load=useCallback(async(starts:string[],force=false)=>{
    const {companyId:cid,currentWeek:anchor}=contextRef.current;if(!cid)return;
    if(force){
      generationRef.current++;requestedRef.current.clear();
      starts=[...starts,anchor,...Array.from(cacheRef.current.values()).filter(w=>w.plan.companyId===cid&&pendingPublication(w.plan)>0).map(w=>w.plan.weekStart)];
      const keep=new Set(starts.map(ws=>keyOf(cid,ws)));
      setCache(prev=>Array.from(prev.keys()).every(key=>keep.has(key))?prev:new Map(Array.from(prev).filter(([key])=>keep.has(key))));
    }
    const generation=generationRef.current;
    const unique=Array.from(new Set(starts)).filter(Boolean).sort((a,b)=>weekDistance(a,anchor)-weekDistance(b,anchor));
    const pendingStarts=unique.filter(ws=>{const key=keyOf(cid,ws);return requestedRef.current.get(key)!==generation});
    if(!pendingStarts.length)return;
    for(const ws of pendingStarts)requestedRef.current.set(keyOf(cid,ws),generation);
    setInFlight(n=>n+pendingStarts.length);
    const outdated:string[]=[];
    await Promise.all(pendingStarts.map(async ws=>{
      try{
        const data:WeekData=await api.assignmentWeek(cid,ws);
        if(generation!==generationRef.current)outdated.push(ws);else if(cid===contextRef.current.companyId)store(data);
      }catch(e){
        if(generation!==generationRef.current)outdated.push(ws);else{requestedRef.current.delete(keyOf(cid,ws));contextRef.current.onError(errorMessage(e))}
      }finally{setInFlight(n=>n-1)}
    }));
    // Si algo se guardó mientras llegaba la respuesta, se vuelve a pedir: descartarla sin más dejaría en pantalla un Borrador ya cerrado.
    if(outdated.length&&cid===contextRef.current.companyId)await load(outdated);
  },[store]);

  const fetchKey=fetchStarts.join('|');
  useEffect(()=>{if(companyId)void load(fetchKey.split('|').filter(Boolean))},[companyId,user,fetchKey,load]);

  const windowData=useMemo(()=>visibleStarts.map(ws=>cache.get(keyOf(companyId,ws))).filter((w):w is WeekData=>Boolean(w)),[cache,companyId,visibleStarts]);
  const week=useMemo(()=>cache.get(keyOf(companyId,currentWeek))??null,[cache,companyId,currentWeek]);
  /** Semanas cargadas con cambios en Borrador sin publicar, en orden de fecha. */
  const pendingWeeks=useMemo<PendingWeek[]>(()=>Array.from(cache.values()).filter(w=>w.plan.companyId===companyId)
    .map(w=>({weekStart:w.plan.weekStart,count:pendingPublication(w.plan)})).filter(w=>w.count>0).sort((a,b)=>a.weekStart.localeCompare(b.weekStart)),[cache,companyId]);

  /** Aplica en memoria el resultado de asignar o quitar, sin volver a pedir la semana. */
  const patchAssignments=useCallback((upserts:Assignment[]=[],removedShiftIds:string[]=[])=>{
    if(!upserts.length&&!removedShiftIds.length)return;
    // A response started before this write must not restore an older assignment.
    generationRef.current++;requestedRef.current.clear();
    const removed=new Set(removedShiftIds),byShift=new Map(upserts.map(a=>[a.shiftOccurrenceId,a]));
    setCache(prev=>{
      let changed=false;const next=new Map(prev);
      for(const [key,w] of prev){
        const shiftIds=new Set(w.shifts.map(s=>s.id));
        if(!removedShiftIds.some(id=>shiftIds.has(id))&&!upserts.some(a=>shiftIds.has(a.shiftOccurrenceId)))continue;
        const assignments=w.assignments.filter(a=>!removed.has(a.shiftOccurrenceId)&&!byShift.has(a.shiftOccurrenceId));
        for(const a of upserts)if(shiftIds.has(a.shiftOccurrenceId))assignments.push(a);
        next.set(key,{...w,assignments,plan:revisionPlan(w,shiftIds,upserts,removedShiftIds)});changed=true;
      }
      return changed?next:prev;
    });
  },[]);

  /** Marca qué asignaciones de la semana ya tienen el relevo hecho. Solo reemplaza las que cambian (el resto conserva su identidad para el memo de la celda). */
  const patchReliefDone=useCallback((weekStart:string,doneIds:string[])=>{
    const done=new Set(doneIds),key=keyOf(companyId,weekStart);
    setCache(prev=>{const w=prev.get(key);if(!w)return prev;let changed=false;
      const assignments=w.assignments.map(a=>{const v=done.has(a.id);if(Boolean(a.reliefDone)===v)return a;changed=true;return{...a,reliefDone:v}});
      if(!changed)return prev;const next=new Map(prev);next.set(key,{...w,assignments});return next});
  },[companyId]);

  const patchPlan=useCallback((planId:string,patch:Partial<Plan>)=>{
    generationRef.current++;requestedRef.current.clear();
    setCache(prev=>{let changed=false;const next=new Map(prev);for(const [key,w] of prev)if(w.plan.id===planId){next.set(key,{...w,plan:{...w.plan,...patch}});changed=true}return changed?next:prev});
  },[]);

  return{windowData,week,pendingWeeks,load,patchAssignments,patchPlan,patchReliefDone,loading:Boolean(companyId)&&!week,fetching:inFlight>0};
}

/**
 * Con un Borrador de revisión abierto, lleva la cuenta de los turnos con un cambio sin publicar tras asignar o quitar
 * (el servidor la recalcula al recargar la semana). Una propuesta del Borrador vuelve con estado DRAFT; quitar la
 * propuesta de un turno que estaba vacío en lo publicado deja el turno como estaba, así que sale de la cuenta.
 */
function revisionPlan(w:WeekData,shiftIds:Set<string>,upserts:Assignment[],removedShiftIds:string[]):Plan{
  if(!w.plan.revisionId)return w.plan;
  const pending=new Set(w.plan.revisionShiftIds??[]);
  for(const a of upserts)if(shiftIds.has(a.shiftOccurrenceId)&&a.status==='DRAFT')pending.add(a.shiftOccurrenceId);
  for(const id of removedShiftIds){if(!shiftIds.has(id))continue;
    const before=w.assignments.find(a=>a.shiftOccurrenceId===id);
    if(before?.status==='DRAFT'&&!before.originalEmployeeId)pending.delete(id);else pending.add(id)}
  return{...w.plan,revisionShiftIds:[...pending]};
}
