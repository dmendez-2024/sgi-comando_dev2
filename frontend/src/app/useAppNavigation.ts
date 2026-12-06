import {useCallback,useEffect,useRef,useState} from 'react';
import {isMonitor,MONITOR_PAGES} from '../api';
import {navigationMarker,routeContext,routeFromPath,routeHref,type RouteContext} from './routes';
import type {NavigationOptions} from './navigationContext';

const base=import.meta.env.BASE_URL;
type Snapshot={url:string;route:ReturnType<typeof routeFromPath>;context:RouteContext;index:number;revision:number;tagged:boolean};
function read():Snapshot{
  const route=routeFromPath(location.pathname,base);
  const restricted=isMonitor()&&!MONITOR_PAGES.has(route?.name??'');
  const marker=navigationMarker(history.state?.sgiNavigation);
  const tagged=marker!==null;
  const target=restricted?routeFromPath(routeHref('Consola',base),base):route;
  return {url:restricted?routeHref('Consola',base):route?routeHref(route.name,base)+location.search+location.hash:location.pathname+location.search+location.hash,
    route:target,context:restricted?{}:routeContext(marker?.context),index:marker?.index??0,revision:0,tagged};
}
function write(snapshot:Snapshot,replace:boolean){
  const state={...(replace?history.state:{}),sgiNavigation:{version:1,index:snapshot.index,context:snapshot.context}};
  if(replace)history.replaceState(state,'',snapshot.url);else history.pushState(state,'',snapshot.url);
}

export function useAppNavigation(monitor:boolean){
  const [snapshot,setSnapshot]=useState(read);
  const current=useRef(snapshot);
  const revision=useRef(0);
  const blockers=useRef(new Set<()=>Promise<boolean>>());
  const locked=useRef(false);
  const restoring=useRef<{target:Snapshot;delta:number}|null>(null);
  const approved=useRef<number|null>(null);
  const commit=useCallback((next:Snapshot)=>{
    if(next.url!==location.pathname+location.search+location.hash||!next.tagged)write(next,true);
    const value={...next,tagged:true,revision:++revision.current};
    current.current=value;setSnapshot(value);
  },[]);
  const mayLeave=useCallback(async()=>{
    try{for(const blocker of [...blockers.current])if(!await blocker())return false;return true;}catch{return false;}
  },[]);
  const registerBlocker=useCallback((blocker:()=>Promise<boolean>)=>{blockers.current.add(blocker);return()=>{blockers.current.delete(blocker)};},[]);
  const navigate=useCallback(async(name:string,context:RouteContext={},options:NavigationOptions={})=>{
    if(locked.current)return false;
    const effective=isMonitor()&&!MONITOR_PAGES.has(name)?'Consola':name;
    const url=routeHref(effective,base),payload=effective===name?routeContext(context):{};
    if(!options.force&&current.current.url===url&&JSON.stringify(current.current.context)===JSON.stringify(payload))return true;
    locked.current=true;
    try{
      if(!await mayLeave())return false;
      const next:Snapshot={url,route:routeFromPath(url,base),context:payload,index:current.current.index+(options.replace?0:1),revision:0,tagged:true};
      write(next,Boolean(options.replace));commit(next);return true;
    }finally{locked.current=false;}
  },[commit,mayLeave]);

  useEffect(()=>{
    // replace conserva la entrada al recargar; no crea una pantalla duplicada.
    const initial=read();write(initial,true);commit(initial);
    const onPop=()=>{
      const target=read();
      if(restoring.current){
        if(target.index!==current.current.index){history.go(current.current.index-target.index);return;}
        const pending=restoring.current;restoring.current=null;
        void mayLeave().then(allow=>{
          if(!allow){locked.current=false;return;}
          approved.current=pending.target.index;history.go(pending.delta);
        });
        return;
      }
      if(approved.current===target.index){approved.current=null;locked.current=false;commit(target);return;}
      if(locked.current){if(target.tagged&&target.index!==current.current.index)history.go(current.current.index-target.index);return;}
      const delta=target.index-current.current.index;
      if(blockers.current.size&&target.tagged&&delta){
        // Antes de preguntar, devuelve el historial a la pantalla con el borrador.
        locked.current=true;restoring.current={target,delta};history.go(-delta);return;
      }
      if(blockers.current.size){
        // Entradas anteriores a esta versión no tienen índice de navegación.
        locked.current=true;write(current.current,true);
        void mayLeave().then(allow=>{if(allow){write(target,true);commit(target);}locked.current=false;});
        return;
      }
      commit(target);
    };
    window.addEventListener('popstate',onPop);
    return()=>window.removeEventListener('popstate',onPop);
  },[commit,mayLeave,monitor]);
  return {snapshot,navigate,registerBlocker};
}
