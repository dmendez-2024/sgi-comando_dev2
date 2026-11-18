import {memo,useEffect,useRef,useState} from 'react';
import {DEFAULT_AVATAR} from '../constants';
import {cachedPhoto,loadPhoto} from '../lib/photoCache';

function avatarUrl(photoKey?:string|null){const key=photoKey?.trim();return key?.startsWith('/avatars/')?key:DEFAULT_AVATAR}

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
  return <img ref={imgRef} src={src} alt={alt} loading={lazy?'lazy':undefined} decoding="async"/>;
}

export default memo(EmployeeAvatar);
