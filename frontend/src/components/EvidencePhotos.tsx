import {useEffect, useRef, useState, type ReactNode} from 'react';
import {CheckCircle2, CircleDashed, Expand, Image as ImageIcon, ImageOff, XCircle} from 'lucide-react';
import {formatPercent} from '../lib/format';
import {ImageCarousel, type CarouselImage} from './ImageCarousel';
import '../pages/PatrolVisintReview.css';
import './EvidencePhotos.css';

/**
 * Piezas del diseño «Evidencia / Referencia» del registro de una patrulla, para todas las tarjetas con fotos: la descarga,
 * la casilla de la foto, los íconos de VISINT y las filas (qué es · la foto del Agente · la foto de referencia).
 */
export type LoadedPhoto={url:string|null;mime?:string;loading:boolean};
/** Foto por descargar: `source` es el registro que la sirve; la clave la identifica dentro de la tarjeta. */
export type WantedPhoto={key:string;source:string;load:()=>Promise<Blob>};

const PENDING:LoadedPhoto={url:null,loading:true};

/**
 * Descarga cada foto por separado: se pinta al llegar y una lenta no frena a las demás. Si la lista cambia, las que ya
 * estaban se conservan y solo se piden las que faltan.
 */
export function usePhotos(wanted:WantedPhoto[]):Record<string,LoadedPhoto>{
  const signature=wanted.map(w=>`${w.source}|${w.key}`).join(',');
  const [photos,setPhotos]=useState<Record<string,LoadedPhoto>>({});
  const held=useRef(new Map<string,{source:string;url:string;photo:LoadedPhoto}>());
  useEffect(()=>{
    let active=true;
    const kept=held.current;
    const sources=new Map(wanted.map(w=>[w.key,w.source]));
    kept.forEach((entry,key)=>{if(sources.get(key)!==entry.source){URL.revokeObjectURL(entry.url);kept.delete(key)}});
    setPhotos(Object.fromEntries([...sources.keys()].map(key=>[key,kept.get(key)?.photo??PENDING])));
    const asked=new Set<string>();
    wanted.forEach(w=>{
      if(kept.has(w.key)||asked.has(w.key))return;
      asked.add(w.key);
      const settle=(photo:LoadedPhoto)=>{if(active)setPhotos(current=>({...current,[w.key]:photo}))};
      void w.load().then(blob=>{
        if(!active||kept.has(w.key))return;
        const url=URL.createObjectURL(blob),photo={url,mime:blob.type,loading:false};
        kept.set(w.key,{source:w.source,url,photo});settle(photo);
      }).catch(()=>settle({url:null,loading:false}));
    });
    return()=>{active=false};
  // wanted se recalcula en cada render; signature decide cuándo recargar.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  },[signature]);
  useEffect(()=>{const kept=held.current;return()=>{kept.forEach(entry=>URL.revokeObjectURL(entry.url));kept.clear()}},[]);
  // Una foto recién pedida todavía no está en el estado: se ve cargando, no «No disponible».
  return Object.fromEntries(wanted.map(w=>[w.key,photos[w.key]??PENDING]));
}

/**
 * Casilla de foto: la foto con el botón de expandir en la esquina (abre el visor) o, si no hay, el recuadro punteado que lo
 * dice («Sin evidencia», «Referencia no disponible», «No disponible»). `more`: las demás fotos, que están en el visor.
 * `warning`: la foto se esperaba y no está («No llegó a Comando», «Recibida, sin unir al hito»).
 */
export function PhotoCell({photo,label,emptyText,more=0,warning=false,onOpen}:{photo:LoadedPhoto|undefined;label:string;emptyText:string;more?:number;warning?:boolean;onOpen:()=>void}){
  if(photo?.url)return <button type="button" className="cj-patrol-log__photo" aria-label={`Ampliar ${label}${more?` (${more} más en el visor)`:''}`} aria-haspopup="dialog" onClick={onOpen}>
    <img src={photo.url} alt={label}/>{more>0&&<span className="cj-patrol-log__more" aria-hidden="true">+{more}</span>}
    <span className="cj-patrol-log__expand" aria-hidden="true"><Expand size={14}/></span></button>;
  if(photo?.loading)return <span className="cj-patrol-log__photo cj-patrol-log__photo--loading" role="img" aria-label={`Cargando ${label}`}/>;
  const Icon=warning?ImageOff:ImageIcon;
  return <span className={`cj-patrol-log__photo cj-patrol-log__photo--empty${warning?' cj-patrol-log__photo--warning':''}`} role="img" aria-label={`${label}: ${emptyText}`}>
    <Icon size={20} aria-hidden="true"/><small>{emptyText}</small></span>;
}

/** VISINT compara por similitud: puede dar menos de 0, que para el monitorista es «nada parecido». Puntos de 0 a 100. */
export const visintPoints=(value:number)=>Math.max(0,Math.min(100,Math.round(value*100)));

/**
 * Resultado de una foto con las palabras de la Consola: «VISINT: Aprobado · 62%» o «VISINT: Rechazado · 3% de 48%» y, si el
 * monitorista ya decidió, «Comando: Aprobado» o «Comando: Rechazado» al lado (en la Consola son dos columnas).
 */
export function VisintChips({status,score,threshold,decision}:{status?:string|null;score?:number|null;threshold?:number|null;decision?:string|null}){
  const reached=score!=null?formatPercent(visintPoints(score)):'',minimum=threshold!=null?formatPercent(visintPoints(threshold)):'';
  const [tone,Icon,text]=status==='PASSED'?['success',CheckCircle2,`VISINT: Aprobado${reached?` · ${reached}`:''}`] as const
    :status==='FAILED'?['danger',XCircle,`VISINT: Rechazado${reached?` · ${reached}${minimum?` de ${minimum}`:''}`:''}`] as const
    :['neutral',CircleDashed,'VISINT: Sin resultado'] as const;
  return <>
    <span className={`cj-patrol-log__visint cj-patrol-log__visint--${tone}`}><Icon size={14} aria-hidden="true"/>{text}</span>
    {(decision==='DISMISSED'||decision==='CONFIRMED')&&<span className={`cj-patrol-log__visint cj-patrol-log__visint--${decision==='DISMISSED'?'success':'danger'}`}
      title={decision==='DISMISSED'?'El monitorista marcó «sí cumple».':'El monitorista marcó «no cumple».'}>
      {decision==='DISMISSED'?<CheckCircle2 size={14} aria-hidden="true"/>:<XCircle size={14} aria-hidden="true"/>}
      {decision==='DISMISSED'?'Comando: Aprobado':'Comando: Rechazado'}</span>}
  </>;
}

/** Foto de una fila: su clave en `usePhotos` o, si no hay archivo que descargar, el texto que lo dice. */
export type RowPhoto={key:string;label:string}|{missing:string;warning?:boolean;label:string};
export type PhotoRow={key:string;title:string;detail?:ReactNode;evidence?:RowPhoto|null;
  /** Solo en tarjetas con referencia: las fotos con las que se compara la evidencia; vacío = «Referencia no disponible». */
  references?:{key:string;label:string}[]|null};
export type PhotoRowGroup={key:string;title?:string;count?:string;rows:PhotoRow[]};

/**
 * Filas de fotos con el trazado del registro de una patrulla y un solo visor para toda la tarjeta. Con `withReference` lleva la
 * columna «Referencia»; sin ella (novedades, sanciones) no se dibuja, en lugar de repetir «Referencia no disponible» en cada fila.
 */
export function PhotoRows({groups,photos,withReference=false,subject='Foto',evidence='Evidencia',viewer}:{
  groups:PhotoRowGroup[];photos:Record<string,LoadedPhoto>;withReference?:boolean;subject?:string;evidence?:string;viewer:string}){
  // Se guarda la foto y no su posición: mientras llegan las demás, la posición cambia y se vería otra. Va con su fila porque varias
  // filas pueden compartir la misma referencia, y cada una la muestra junto a su propia foto.
  const at=(row:PhotoRow,key:string)=>`${row.key}|${key}`;
  const [viewing,setViewing]=useState<string|null>(null);
  const images:CarouselImage[]=[];
  groups.forEach(group=>group.rows.forEach(row=>[row.evidence&&'key' in row.evidence?row.evidence:null,...(row.references??[])].forEach(item=>{
    const photo=item&&photos[item.key];
    if(item&&photo?.url)images.push({id:at(row,item.key),src:photo.url,mime:photo.mime,label:item.label,fit:'contain'});
  })));
  const viewingAt=viewing===null?-1:images.findIndex(image=>image.id===viewing);
  const trace=withReference?'cj-patrol-log__row--pair':'cj-patrol-log__row--single';
  return <>
    <div className={`cj-patrol-log__columns ${trace}`} aria-hidden="true"><span>{subject}</span><span>{evidence}</span>{withReference&&<span>Referencia</span>}</div>
    {groups.filter(group=>group.rows.length).map(group=><div key={group.key} className="cj-photo-group">
      {group.title&&<h5 className="cj-photo-group__title">{group.title}{group.count&&<span> ({group.count})</span>}</h5>}
      <ul className="cj-photo-group__list" aria-label={group.title}>
        {group.rows.map(row=>{
          const own=row.evidence,references=row.references??[];
          // La casilla muestra la primera referencia que se pudo descargar; las demás van al visor («+N»).
          const reference=references.find(item=>photos[item.key]?.url||photos[item.key]?.loading),more=references.filter(item=>item!==reference&&photos[item.key]?.url).length;
          return <li key={row.key} className={`cj-patrol-log__row ${trace}`}>
            <div className="cj-patrol-log__event"><b className="cj-patrol-log__title">{row.title}</b>{row.detail}</div>
            {!own?<span aria-hidden="true"/>:'key' in own
              ?<PhotoCell photo={photos[own.key]} label={own.label} emptyText="No disponible" onOpen={()=>setViewing(at(row,own.key))}/>
              :<PhotoCell photo={undefined} label={own.label} emptyText={own.missing} warning={own.warning} onOpen={()=>{}}/>}
            {withReference&&<PhotoCell photo={reference?photos[reference.key]:undefined} label={reference?.label??`${row.title} · referencia`}
              emptyText={references.length?'No disponible':'Referencia no disponible'} more={more} onOpen={()=>reference&&setViewing(at(row,reference.key))}/>}
          </li>;
        })}
      </ul>
    </div>)}
    {viewingAt>=0&&<ImageCarousel images={images} index={viewingAt} onIndexChange={index=>setViewing(images[index]?.id??null)} onClose={()=>setViewing(null)} title={viewer}/>}
  </>;
}

/** Fotos sin referencia de una tarjeta (la del agente supervisado, las de una sanción), una por fila. */
export function PhotoList({items,viewer}:{items:(WantedPhoto&{title:string})[];viewer:string}){
  const photos=usePhotos(items);
  return <PhotoRows viewer={viewer} photos={photos} groups={[{key:'photos',rows:items.map(item=>({key:item.key,title:item.title,evidence:{key:item.key,label:item.title}}))}]}/>;
}
