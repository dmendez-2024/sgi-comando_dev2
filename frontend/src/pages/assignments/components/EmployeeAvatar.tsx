import {memo,useEffect,useRef,useState} from 'react';
import {DEFAULT_AVATAR} from '../constants';
import {cachedPhoto,loadPhoto} from '../lib/photoCache';

/**
 * Avatar local a partir de photo_key. Solo se toma el nombre del archivo y se sirve desde public/avatars bajo BASE_URL:
 * así vale igual en local («/») que en el servidor («/dev.comando/», «/comando/»), y claves como
 * «/avatars/../dev.comando/avatars/x.png» no arman rutas que no existen.
 */
function avatarUrl(photoKey?:string|null){
  const file=photoKey?.trim().match(/^\/avatars\/(?:.*\/)?([\w-]+\.(?:png|jpe?g|webp))$/i)?.[1];
  return file?`${import.meta.env.BASE_URL}avatars/${file}`:DEFAULT_AVATAR;
}

type Props={employeeId?:string;photoKey?:string|null;alt?:string;
  /** true: la foto solo se pide cuando el avatar entra en pantalla (listas largas). */
  lazy?:boolean};

function EmployeeAvatar({employeeId,photoKey,alt='',lazy=false}:Props){
  const fallback=avatarUrl(photoKey);
  const [src,setSrc]=useState(()=>(employeeId&&cachedPhoto(employeeId))||fallback);
  const imgRef=useRef<HTMLImageElement|null>(null);
  useEffect(()=>{
    if(!employeeId){setSrc(fallback);return}
    const ready=cachedPhoto(employeeId);if(ready){setSrc(ready);return}
    setSrc(fallback);
    let cancelled=false;
    const request=()=>{void loadPhoto(employeeId).then(url=>{if(!cancelled&&url)setSrc(url)})};
    const el=imgRef.current;
    if(!lazy||!el||typeof IntersectionObserver==='undefined'){request();return()=>{cancelled=true}}
    const observer=new IntersectionObserver(entries=>{if(entries.some(e=>e.isIntersecting)){observer.disconnect();request()}},{rootMargin:'200px'});
    observer.observe(el);
    return()=>{cancelled=true;observer.disconnect()};
  },[employeeId,fallback,lazy]);
  // Si la foto no existe o no se puede mostrar (404, blob inválido), se usa la foto por defecto; si esa también falla, no se reintenta.
  const onError=()=>setSrc(current=>current===DEFAULT_AVATAR?current:DEFAULT_AVATAR);
  return <img ref={imgRef} src={src} alt={alt} loading={lazy?'lazy':undefined} decoding="async" onError={onError}/>;
}

export default memo(EmployeeAvatar);
