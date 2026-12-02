import {SEARCH_DEBOUNCE_MS} from '../../../ui/timing';
import {useCallback,useEffect,useRef,useState} from 'react';
import {api} from '../../../api';
import {PERSONNEL_PAGE_SIZE,PERSONNEL_PREFETCH_PX} from '../constants';
import {errorMessage} from '../lib/rules';
import type {Personnel,PersonnelRole,PersonnelSort,SortDirection} from '../types';
import {useLatest} from '../lib/useStableHandlers';

/** Personal disponible: paginación infinita, filtros y orden. Cada página se pinta en cuanto llega. */
export function usePersonnel({companyId,weekStart,user,onError}:{companyId:string;weekStart:string;user:string;onError:(message:string)=>void}){
  const [personnel,setPersonnel]=useState<Personnel[]>([]);
  const [roles,setRoles]=useState<PersonnelRole[]>([]);
  const [total,setTotal]=useState(0);
  const [page,setPage]=useState(0);
  const [loadingMore,setLoadingMore]=useState(false);
  const [loadingFirst,setLoadingFirst]=useState(false);
  const [query,setQuery]=useState('');
  const [role,setRole]=useState('');
  const [availability,setAvailability]=useState('');
  const [sort,setSort]=useState<{key:PersonnelSort;direction:SortDirection}>({key:'PERSON',direction:'ASC'});
  const listRef=useRef<HTMLDivElement|null>(null);
  const tokenRef=useRef(0);const busyRef=useRef(false);
  const onErrorRef=useLatest(onError);
  const params=useLatest({companyId,weekStart,query,role,availability,sort,page,total,count:personnel.length});

  const loadPage=useCallback(async(targetPage:number,reset:boolean)=>{
    const p=params.current;if(!p.companyId)return;if(!reset&&busyRef.current)return;
    const token=++tokenRef.current;busyRef.current=true;if(targetPage>0)setLoadingMore(true);else setLoadingFirst(true);
    try{
      const result=await api.assignmentPersonnel(p.companyId,p.weekStart,p.query,p.role,p.availability,targetPage,PERSONNEL_PAGE_SIZE,p.sort.key,p.sort.direction);
      if(token!==tokenRef.current)return;
      const incoming:Personnel[]=result.items??[];
      setTotal(Number(result.total??incoming.length));
      setPage(prev=>reset?targetPage:Math.max(prev,targetPage));
      setPersonnel(prev=>{if(reset)return incoming;const byId=new Map(prev.map(item=>[item.employeeId,item]));for(const item of incoming)byId.set(item.employeeId,item);return Array.from(byId.values())});
    }catch(e){if(token===tokenRef.current)onErrorRef.current(errorMessage(e))}
    finally{if(token===tokenRef.current){busyRef.current=false;setLoadingMore(false);setLoadingFirst(false)}}
  },[params,onErrorRef]);

  const reload=useCallback(()=>loadPage(0,true),[loadPage]);
  const loadMore=useCallback(async()=>{const p=params.current;if(busyRef.current||p.count>=p.total)return;await loadPage(p.page+1,false)},[loadPage,params]);
  const handleScroll=useCallback((e:React.UIEvent<HTMLDivElement>)=>{const el=e.currentTarget;if(el.scrollHeight-el.scrollTop-el.clientHeight<=PERSONNEL_PREFETCH_PX)void loadMore()},[loadMore]);
  const changeSort=useCallback((key:PersonnelSort)=>{tokenRef.current++;setPersonnel([]);setTotal(0);setPage(0);setSort(current=>({key,direction:current.key===key&&current.direction==='ASC'?'DESC':'ASC'}));if(listRef.current)listRef.current.scrollTop=0},[]);

  // Al cambiar de Compañía o usuario se descarta lo anterior de inmediato (no se mezcla personal de otra Compañía).
  useEffect(()=>{tokenRef.current++;busyRef.current=false;setPersonnel([]);setTotal(0);setPage(0)},[companyId,user]);
  useEffect(()=>{
    const delay=query.trim()?SEARCH_DEBOUNCE_MS:0;
    const t=window.setTimeout(()=>{setPersonnel([]);setTotal(0);setPage(0);void loadPage(0,true)},delay);
    return()=>window.clearTimeout(t);
  },[companyId,weekStart,role,availability,user,query,sort,loadPage]);
  useEffect(()=>{
    let cancelled=false;
    if(!companyId){setRoles([]);setRole('');return()=>{cancelled=true}}
    api.assignmentPersonnelRoles(companyId).then((list:PersonnelRole[])=>{if(cancelled)return;setRoles(list);setRole(current=>current&&list.some(item=>item.code===current)?current:'')}).catch(e=>{if(!cancelled)onErrorRef.current(errorMessage(e))});
    return()=>{cancelled=true};
  },[companyId,user,onErrorRef]);

  return{personnel,setPersonnel,roles,total,loadingMore,loadingFirst,query,setQuery,role,setRole,availability,setAvailability,sort,changeSort,handleScroll,listRef,reload};
}
