import {useCallback, useEffect, useState} from 'react';
import {api} from '../api';

type PostRow={postId:string;postCode:string;postName:string;pointName:string;clientName:string};
/** Datos mínimos de un caso para identificar su Puesto: por id si se tiene; si no, por Cliente, Punto y nombre del Puesto. */
export type PostRef={postId?:string|null;/** Código que ya trae el caso; tiene prioridad sobre la búsqueda en Servicios. */postCode?:string|null;post:string;point?:string;client?:string};

let cache:Promise<PostRow[]>|null=null;
/** Puestos del alcance del usuario (los mismos del resumen de Servicios), pedidos una sola vez y compartidos entre pantallas. */
const loadPosts=()=>cache??=api.serviceOverview()
  .then((overview:any)=>(overview?.rows??[]) as PostRow[])
  .catch(()=>{cache=null;return [] as PostRow[]});

const key=(client?:string,point?:string,post?:string)=>[client,point,post].map(value=>(value??'').trim().toLocaleLowerCase('es')).join('|');
const EMPTY_POST=new Set(['','—','Sin dato']);

/**
 * Devuelve una función que muestra el Puesto como «código - nombre» (p. ej. «MMTS1 - Guardianía»), igual que el formulario de
 * incidentes. Si el caso no tiene Puesto o no se encuentra su código, devuelve el nombre tal cual.
 */
export function usePostLabel(){
  const [rows,setRows]=useState<PostRow[]>([]);
  useEffect(()=>{let current=true;void loadPosts().then(list=>{if(current)setRows(list)});return()=>{current=false}},[]);
  return useCallback((ref:PostRef)=>{
    const name=ref.post??'';
    if(EMPTY_POST.has(name.trim()))return name;
    const own=ref.postCode?.trim();
    if(own)return `${own} - ${name}`;
    const byId=ref.postId?rows.find(row=>row.postId===ref.postId):undefined;
    const found=byId??rows.find(row=>key(row.clientName,row.pointName,row.postName)===key(ref.client,ref.point,name));
    return found?.postCode?`${found.postCode} - ${name}`:name;
  },[rows]);
}
