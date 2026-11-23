import {useEffect,useState} from 'react';

type Mode='mobile'|'tablet'|'desktop';
const storageKey='cj-sidebar-collapsed';
const getMode=():Mode=>window.matchMedia('(min-width: 1280px)').matches?'desktop':window.matchMedia('(min-width: 768px)').matches?'tablet':'mobile';
function storedCollapsed(){try{return window.localStorage.getItem(storageKey)==='true'}catch{return false}}

export function useSidebarLayout(){
  const [mode,setMode]=useState<Mode>(getMode);
  const [desktopCollapsed,setDesktopCollapsed]=useState(storedCollapsed);
  const [tabletExpanded,setTabletExpanded]=useState(false);
  useEffect(()=>{
    const queries=[window.matchMedia('(min-width: 768px)'),window.matchMedia('(min-width: 1280px)')];
    const resize=()=>{setMode(getMode());setTabletExpanded(false)};
    const sync=(event:StorageEvent)=>{if(event.key===storageKey||event.key===null)setDesktopCollapsed(storedCollapsed())};
    queries.forEach(query=>query.addEventListener('change',resize));
    window.addEventListener('storage',sync);
    return()=>{queries.forEach(query=>query.removeEventListener('change',resize));window.removeEventListener('storage',sync)};
  },[]);
  const toggle=()=>{
    if(mode==='desktop'){
      const next=!desktopCollapsed;
      setDesktopCollapsed(next);
      try{window.localStorage.setItem(storageKey,String(next))}catch{/* La preferencia se conserva durante la visita. */}
    }else if(mode==='tablet')setTabletExpanded(value=>!value);
  };
  return {mode,collapsed:mode==='desktop'?desktopCollapsed:mode==='tablet'?!tabletExpanded:false,toggle};
}
