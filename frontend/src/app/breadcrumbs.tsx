import {createContext,useCallback,useContext,useEffect,useMemo,useRef,useState,type ReactNode} from 'react';

export type BreadcrumbItem={label:string;page?:string;onSelect?:()=>void;disabled?:boolean};
type Trail={scope:string;owner:symbol;items:readonly BreadcrumbItem[]};
type BreadcrumbState={scope:string;items:readonly BreadcrumbItem[];publish:(trail:Trail|null,owner:symbol)=>void};
const Context=createContext<BreadcrumbState|null>(null);

export function BreadcrumbProvider({scope,children}:{scope:string;children:ReactNode}){
  const [trail,setTrail]=useState<Trail|null>(null);
  const publish=useCallback((next:Trail|null,owner:symbol)=>{
    setTrail(previous=>next??(previous?.owner===owner?null:previous));
  },[]);
  const value=useMemo(()=>({scope,publish,items:trail?.scope===scope?trail.items:[]}),[scope,publish,trail]);
  return <Context.Provider value={value}>{children}</Context.Provider>;
}

export function useBreadcrumbTrail(items:readonly BreadcrumbItem[]){
  const context=useContext(Context);
  const scope=context?.scope,publish=context?.publish;
  const owner=useRef(Symbol('breadcrumb'));
  const latest=useRef(items);latest.current=items;
  // Publicar solo cambios de niveles/etiquetas; las acciones leen su versión actual.
  const signature=JSON.stringify(items.map(item=>[item.label,item.page,item.disabled,Boolean(item.onSelect)]));
  useEffect(()=>{
    if(!publish||scope===undefined)return;
    const stable=latest.current.map((item,index)=>({...item,onSelect:item.onSelect?()=>latest.current[index]?.onSelect?.():undefined}));
    publish({scope,owner:owner.current,items:stable},owner.current);
    return()=>publish(null,owner.current);
  },[scope,publish,signature]);
}

export function useBreadcrumbItems(){return useContext(Context)?.items??[];}
