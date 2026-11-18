import {useLayoutEffect,useMemo,useRef} from 'react';

/**
 * Devuelve un objeto de funciones con identidad estable que siempre ejecutan la versión más reciente de cada handler.
 * Permite pasar callbacks a componentes con React.memo sin que se vuelvan a renderizar por cada render del padre
 * (mismo patrón que useEffectEvent, pero apto para props). El conjunto de claves debe ser fijo.
 */
export function useStableHandlers<T extends Record<string,(...args:any[])=>any>>(handlers:T):T{
  const ref=useRef(handlers);
  useLayoutEffect(()=>{ref.current=handlers});
  return useMemo(()=>{
    const out:Record<string,(...args:any[])=>any>={};
    for(const key of Object.keys(handlers))out[key]=(...args:any[])=>ref.current[key](...args);
    return out as T;
  // eslint-disable-next-line react-hooks/exhaustive-deps
  },[]);
}

/** Último valor de un dato, para leerlo desde callbacks asíncronos o listeners registrados una sola vez. */
export function useLatest<T>(value:T){
  const ref=useRef(value);
  useLayoutEffect(()=>{ref.current=value});
  return ref;
}
