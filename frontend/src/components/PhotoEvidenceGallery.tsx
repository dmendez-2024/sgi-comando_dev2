import {useEffect, useState} from 'react';
import {AlertTriangle, Camera, CheckCircle2, CircleDashed, MessageSquareWarning, Package, SearchX, XCircle, type LucideIcon} from 'lucide-react';
import {api, ApiError} from '../api';
import {RecordCard} from '../ui/RecordCard';
import {PhotoRows, usePhotos, VisintChips, type PhotoRow, type PhotoRowGroup, type RowPhoto, type WantedPhoto} from './EvidencePhotos';

type Photo={id:string;source:string;stored?:boolean;purpose?:string;label?:string;section?:string;visintStatus?:string;matchScore?:number;matchThreshold?:number;monitorDecision?:string;referenceIds?:string[]};
type Reference={id:string;label:string};
type Listing={event:string;photos:Photo[];references:Reference[];error:string;referenceError:string};

const reliefLabel=(purpose:string|undefined)=>({
  entrant_face:'Rostro del agente entrante',entrant_full:'Cuerpo completo del agente entrante',entrant_side:'Perfil del agente entrante',
  outgoing_face:'Rostro del agente saliente',outgoing_full:'Cuerpo completo del agente saliente',
  station_0:'Vista general del puesto',station_1:'Área de trabajo o garita',station_2:'Acceso principal',
  inventory:'Activo de inventario con novedad'
} as Record<string,string>)[purpose??''];

/** Parte del incidente en la que se adjuntó la foto. */
const incidentLabel=(section:string|undefined)=>({description:'Descripción del incidente',resolution:'Resolución del incidente',
  sanction:'Evidencia de la sanción'} as Record<string,string>)[section??''];

const evidenceKey=(id:string)=>`evidence:${id}`,referenceKey=(id:string)=>`reference:${id}`;
// MISSING: el registro declara la foto pero el archivo no llegó a Comando o, con `stored`, llegó y no quedó unido a su hito;
// NOT_CAPTURED: el formulario la exige y no se tomó. Todas muestran su lugar sin intentar descargarla.
const absent=(photo:Photo)=>photo.source==='MISSING'||photo.source==='NOT_CAPTURED';
const absentText=(photo:Photo)=>photo.source==='NOT_CAPTURED'?'Sin foto':photo.stored?'Recibida, sin unir al hito':'No llegó a Comando';

/**
 * Consulta qué fotos tiene el registro y, si se pide, sus fotos de referencia. null mientras llegan. `revision`: al cambiar se vuelve
 * a consultar (llegó otra foto con el detalle abierto); mientras tanto se siguen viendo las que ya estaban.
 */
function useListing(eventId:string|undefined,incident:boolean,withReferences:boolean,declaredCount:number,revision:string):Listing|null{
  const [listing,setListing]=useState<Listing|null>(null);
  useEffect(()=>{
    if(!eventId)return;
    let active=true;
    const failure=(result:PromiseSettledResult<unknown>,message:string,ignore404:boolean)=>
      result.status==='rejected'&&!(ignore404&&result.reason instanceof ApiError&&result.reason.status===404)?message:'';
    void Promise.allSettled([incident?api.incidentEvidences(eventId):api.operationalEventEvidences(eventId),
      withReferences?api.operationalEventReferences(eventId):Promise.resolve([])]).then(([photos,references])=>{
      if(active)setListing({event:eventId,photos:photos.status==='fulfilled'?photos.value:[],references:references.status==='fulfilled'?references.value:[],
        error:failure(photos,'No se pudieron consultar las fotografías.',!incident),referenceError:failure(references,'No se pudieron consultar las fotos de referencia.',true)});
    });
    return()=>{active=false};
  },[eventId,incident,withReferences,declaredCount,revision]);
  return listing&&listing.event===eventId?listing:null;
}

/** Grupos «Ingreso» y «Salida» cuando todas las fotos vienen rotuladas así (Bitácora); si no, un solo grupo sin nombre. */
const LOGBOOK_GROUPS=[{title:'Ingreso',prefix:'Ingreso · '},{title:'Salida',prefix:'Salida · '}];

/**
 * Fotos del registro en una sola tarjeta, con el diseño del «Registro de ejecución» de las patrullas: una fila por foto, con su
 * resultado de VISINT y, si el registro tiene fotos de referencia (`withReferences`), la que le corresponde al lado. Solo hay
 * archivos realmente almacenados; un contador declarado no crea fotos ficticias.
 */
export function PhotoEvidenceGallery({eventId,declaredCount=0,incident=false,withReferences=false,hideInventory=false,patrolLabels=[],excludeIds=[],excludeReferenceIds=[],title='Evidencia fotográfica',embedded=false}:{
  eventId?:string;declaredCount?:number;incident?:boolean;withReferences?:boolean;
  /** Las fotos de los materiales se muestran en su tarjeta (ReliefInventoryCards), no aquí. */
  hideInventory?:boolean;
  patrolLabels?:string[];
  /** Fotos y referencias que el detalle ya muestra en otra sección (las de cada hito en el registro de la patrulla). */
  excludeIds?:string[];excludeReferenceIds?:string[];
  title?:string;
  /** Sin tarjeta propia: va dentro de otra sección que ya tiene su título. */
  embedded?:boolean;
}){
  const listing=useListing(eventId,incident,withReferences,declaredCount,excludeIds.join(','));
  const loading=!!eventId&&!listing,error=listing?.error??'';
  const photos=(listing?.photos??[]).filter(photo=>!excludeIds.includes(photo.id)&&(!hideInventory||(photo.source!=='INVENTORY'&&photo.purpose!=='inventory')));
  const names=new Map((listing?.references??[]).map(reference=>[reference.id,reference.label]));
  const paired=(photo:Photo)=>withReferences?photo.referenceIds??[]:[];
  const used=new Set(photos.flatMap(paired));
  // Referencias sin una foto que les corresponda: se muestran aparte.
  const others=(listing?.references??[]).filter(reference=>!used.has(reference.id)&&!excludeReferenceIds.includes(reference.id));
  const references=[...new Set([...photos.flatMap(paired),...others.map(reference=>reference.id)])];
  const files=usePhotos(!eventId?[]:[
    ...photos.filter(photo=>!absent(photo)).map((photo):WantedPhoto=>({key:evidenceKey(photo.id),source:eventId,
      load:()=>incident?api.incidentEvidenceImage(eventId,photo.id):api.operationalEventEvidenceImage(eventId,photo.id)})),
    ...references.map((id):WantedPhoto=>({key:referenceKey(id),source:eventId,load:()=>api.operationalEventReferenceImage(eventId,id)})),
  ]);
  // Si todas las fotos ya se ven en otra sección, la tarjeta sobra.
  if(excludeIds.length>0&&!loading&&!error&&!listing?.referenceError&&!photos.length&&!others.length)return null;

  const pending=photos.some(photo=>files[evidenceKey(photo.id)]?.loading);
  const stored=(list:Photo[])=>list.filter(photo=>files[evidenceKey(photo.id)]?.url).length;
  const tally=(list:Photo[])=>list.some(photo=>absent(photo)||files[evidenceKey(photo.id)]?.loading)?`${stored(list)}/${list.length}`:String(stored(list));
  const available=stored(photos),missing=photos.filter(absent).length;
  // Las fotos MISSING ya se ven en su fila con su nombre; el aviso solo cuenta las que no se pueden ubicar.
  const unavailable=Math.max(0,declaredCount-available,photos.length-available)-missing;

  const incidentName=(photo:Photo)=>{const label=incidentLabel(photo.section),same=photos.filter(other=>other.section===photo.section);
    return label&&same.length>1?`${label} · ${same.indexOf(photo)+1}`:label};
  const name=(photo:Photo)=>photo.label||(patrolLabels.length
    ?(index=>`Hito ${index+1}${patrolLabels[index]?.trim()?` · ${patrolLabels[index].trim()}`:''}`)(photos.indexOf(photo))
    :incidentName(photo)||reliefLabel(photo.purpose)||(photos.length===1?'Fotografía':`Foto ${photos.indexOf(photo)+1}`));
  const row=(photo:Photo,prefix=''):PhotoRow=>{
    const full=name(photo),rowTitle=full.slice(prefix.length)||full;
    const own=paired(photo),label=(names.get(own[0]??'')??'').replace(/ · \d+$/,'');
    const evidence:RowPhoto=absent(photo)?{missing:absentText(photo),warning:true,label:full}
      :{key:evidenceKey(photo.id),label:`${full}${own.length?' · evidencia':''}`};
    return {key:photo.id,title:rowTitle,evidence,
      references:own.map((id,index)=>({key:referenceKey(id),label:`${full} · referencia${own.length>1?` ${index+1} de ${own.length}`:''}`})),
      detail:<>
        {label&&!rowTitle.startsWith(label)&&<span className="cj-patrol-log__detail">{/^referencia/i.test(label)?label:`Referencia: ${label}`}</span>}
        {photo.visintStatus&&<VisintChips status={photo.visintStatus} score={photo.matchScore} threshold={photo.matchThreshold} decision={photo.monitorDecision}/>}
      </>};
  };
  const byMovement=photos.length>0&&photos.every(photo=>LOGBOOK_GROUPS.some(group=>photo.label?.startsWith(group.prefix)));
  const groups:PhotoRowGroup[]=byMovement
    ?LOGBOOK_GROUPS.map(group=>{const own=photos.filter(photo=>photo.label!.startsWith(group.prefix));
      return {key:group.title,title:group.title,count:tally(own),rows:own.map(photo=>row(photo,group.prefix))}})
    :[{key:'photos',rows:photos.map(photo=>row(photo))}];
  const otherLabel=(reference:Reference,index:number)=>reference.label||`Referencia ${index+1}`;
  if(others.length&&photos.length)groups.push({key:'others',title:used.size?'Otras fotos de referencia':'Fotos de referencia',
    rows:others.map((reference,index)=>({key:reference.id,title:otherLabel(reference,index),references:[{key:referenceKey(reference.id),label:otherLabel(reference,index)}]}))});

  const message=loading?'Cargando fotografías…':error?error
    :pending?'':available>0
      ?unavailable>0?`${unavailable} ${unavailable===1?'fotografía declarada no tiene archivo disponible':'fotografías declaradas no tienen archivos disponibles'}.`:''
      :missing>0?'':photos.length>0?'No se pudieron cargar las fotografías. Cierre y vuelva a abrir el detalle para reintentar.'
      :unavailable>0?`Hay imágenes declaradas sin archivo disponible.${incident?' Vuelva a adjuntarlas desde Editar incidente.':''}`
      // En una patrulla las fotos ya se vieron en su registro: aquí solo quedan referencias.
      :excludeIds.length?'':'No contiene Imagen de Evidencia.';
  const onlyReferences=!loading&&!photos.length&&others.length>0;
  const lost=references.some(id=>files[referenceKey(id)]?.loading)?0:references.filter(id=>!files[referenceKey(id)]?.url).length;
  const content=<>
    {/* Una foto que VISINT revisó sin referencia (el porte, o un puesto sin foto estándar) muestra su cuadro «Referencia no disponible». */}
    {photos.length>0&&<PhotoRows viewer={title} photos={files} groups={groups} withReference={references.length>0||withReferences&&photos.some(photo=>!!photo.visintStatus)}/>}
    {message&&<p className="cj-record-card-note" role={loading?'status':undefined}>{message}</p>}
    {onlyReferences&&<PhotoRows viewer="Fotos de referencia" photos={files} evidence="Referencia" groups={[{key:'others',
      rows:others.map((reference,index)=>({key:reference.id,title:otherLabel(reference,index),evidence:{key:referenceKey(reference.id),label:otherLabel(reference,index)}}))}]}/>}
    {listing?.referenceError&&<p className="cj-record-card-note">{listing.referenceError}</p>}
    {lost>0&&<p className="cj-record-card-note">{lost===1?'Una foto de referencia no se pudo cargar.':`${lost} fotos de referencia no se pudieron cargar.`}</p>}
  </>;
  if(embedded)return <div role="group" aria-label={title} aria-busy={loading||pending}>{content}</div>;
  const total=tally(photos);
  return onlyReferences&&!error&&excludeIds.length
    ?<RecordCard icon={Camera} title="Fotos de referencia" count={`${others.length} ${others.length===1?'foto':'fotos'}`}>{content}</RecordCard>
    :<RecordCard icon={Camera} title={title} count={loading?undefined:`${total} ${total==='1'?'foto':'fotos'}`} busy={loading||pending}>{content}</RecordCard>;
}

export type ReliefInventoryItem={assetId:string;code?:string;description?:string;condition?:string;previousCondition?:string;observation?:string;evidenceIds?:string[]};

// Mismos estados y textos que la tarjeta de Relevo completado en SGI Operador.
const CONDITIONS:Record<string,{label:string;tone:string;icon:LucideIcon}>={
  GOOD:{label:'Bueno',tone:'success',icon:CheckCircle2},
  WITH_ISSUE:{label:'Con novedad',tone:'warning',icon:AlertTriangle},
  DAMAGED:{label:'Dañado',tone:'danger',icon:XCircle},
  MISSING:{label:'No encontrado',tone:'danger',icon:SearchX}
};
const NO_CONDITION={label:'Sin estado',tone:'neutral',icon:CircleDashed};

/** Materiales informados en el relevo: foto, descripción, código, estado y observación de cada uno. */
export function ReliefInventoryCards({eventId,items}:{eventId?:string;items?:ReliefInventoryItem[]}){
  const assets=(items??[]).filter(item=>item.assetId);
  // Como en Operador, cada material muestra su primera foto.
  const files=usePhotos(!eventId?[]:assets.flatMap((item):WantedPhoto[]=>{const id=item.evidenceIds?.[0];
    return id?[{key:evidenceKey(id),source:eventId,load:()=>api.operationalEventEvidenceImage(eventId,id)}]:[]}));
  if(!assets.length)return null;
  return <RecordCard icon={Package} title="Materiales" count={`${assets.length} ${assets.length===1?'material':'materiales'}`}>
    <PhotoRows subject="Material" viewer="Materiales del relevo" photos={files} groups={[{key:'assets',rows:assets.map(item=>{
      const code=item.code?.trim()??'',name=item.description?.trim()||code||'Activo',observation=item.observation?.trim(),photo=item.evidenceIds?.[0];
      const {label,tone,icon:Icon}=CONDITIONS[item.condition??'']??NO_CONDITION;
      return {key:item.assetId,title:name,evidence:eventId&&photo?{key:evidenceKey(photo),label:name}:{missing:'Sin imagen',label:name},detail:<>
        {code&&code!==name&&<span className="cj-patrol-log__detail">{code}</span>}
        <span className={`cj-patrol-log__visint cj-patrol-log__visint--${tone}`}><Icon size={14} aria-hidden="true"/>{label}</span>
        {observation?<p className="cj-patrol-log__observation"><MessageSquareWarning size={15} aria-hidden="true"/><span>“{observation}”</span></p>
          :<span className="cj-patrol-log__muted">Sin observación</span>}
      </>};
    })}]}/>
  </RecordCard>;
}
