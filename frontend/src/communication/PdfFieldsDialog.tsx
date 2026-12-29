import {useEffect,useId,useRef,useState,type DragEvent,type KeyboardEvent,type ReactNode} from 'react';
import {createPortal} from 'react-dom';
import {Briefcase,Building2,CalendarDays,CalendarPlus,IdCard,Info,Signature,UserRound,X} from 'lucide-react';
import '../ui/Dialog.css';
import './PdfFieldsDialog.css';
import {useModal} from '../ui/useModal';
import {OBJECT_URL_REVOKE_MS} from '../ui/timing';
import {communicationApi as api,communicationError,type PdfField,type PdfFieldKey} from './communicationApi';

/** Nombres que ve el usuario para cada dato del colaborador. */
export const PDF_FIELD_LABELS:Record<PdfFieldKey,string>={FULL_NAME:'Nombre completo',IDENTIFICATION:'Cédula',ROLE:'Cargo',EMPLOYMENT_START:'Fecha de ingreso',COMPANY:'Compañía',ISSUE_DATE:'Fecha de emisión',SIGNATURE:'Firma'};
const GROUPS:{title:string;keys:PdfFieldKey[]}[]=[
  {title:'Información del colaborador',keys:['FULL_NAME','IDENTIFICATION','ROLE','EMPLOYMENT_START','COMPANY']},
  {title:'Datos de emisión',keys:['ISSUE_DATE']},
  {title:'Firma del colaborador',keys:['SIGNATURE']},
];
const ICONS:Record<PdfFieldKey,typeof UserRound>={FULL_NAME:UserRound,IDENTIFICATION:IdCard,ROLE:Briefcase,EMPLOYMENT_START:CalendarPlus,COMPANY:Building2,ISSUE_DATE:CalendarDays,SIGNATURE:Signature};
const SIZES=[8,9,10,11,12,14,16];
/** Resolución con la que el backend dibuja las páginas (PdfFieldFiller.renderPage): sirve para mostrar la letra a escala. */
const RENDER_DPI=110;
/** Caja de la constancia de firma en milímetros (PdfIdentificationStamp.WIDTH y HEIGHT). */
const SIGNATURE_MM={width:65,height:15};
const DRAG_FIELD='application/x-sgi-pdf-field',DRAG_MOVE='application/x-sgi-pdf-marker';
const clamp=(value:number)=>Math.min(1,Math.max(0,value));

function Frame({title,description,wide,onClose,footer,children}:{title:string;description:string;wide?:boolean;onClose:()=>void;footer:ReactNode;children:ReactNode}){
  const titleId=useId(),dialogRef=useRef<HTMLDivElement>(null),titleRef=useRef<HTMLHeadingElement>(null);
  useModal(dialogRef,titleRef,onClose);
  return createPortal(<div className="cj-dialog__layer">
    <div className="cj-dialog__backdrop" data-state="open" onMouseDown={onClose}/>
    <div ref={dialogRef} className={`cj-dialog comm-pdf-dialog${wide?' comm-pdf-dialog--wide':''}`} data-state="open" role="dialog" aria-modal="true" aria-labelledby={titleId}>
      <header className="comm-pdf-dialog__header">
        <div><h2 id={titleId} ref={titleRef} tabIndex={-1} className="cj-dialog__title">{title}</h2><p>{description}</p></div>
        <button type="button" className="comm-pdf-dialog__close" aria-label="Cerrar" onClick={onClose}><X size={18} aria-hidden="true"/></button>
      </header>
      <div className="comm-pdf-dialog__body">{children}</div>
      <footer className="cj-dialog__footer">{footer}</footer>
    </div>
  </div>,document.getElementById('cj-layers')??document.body);
}

/** Páginas del PDF subido como imágenes (las dibuja el backend). */
function usePages(attachmentId:string){
  const [pages,setPages]=useState<string[]|null>(null),[error,setError]=useState('');
  useEffect(()=>{
    let active=true;const urls:string[]=[];
    (async()=>{
      try{
        const {pages:count}=await api.pdfPages(attachmentId);
        for(let page=0;page<count;page++){const blob=await api.pdfPage(attachmentId,page);if(!active)return;urls.push(URL.createObjectURL(blob));setPages([...urls]);}
        if(!count&&active)setPages([]);
      }catch(reason){if(active)setError(communicationError(reason))}
    })();
    return()=>{active=false;urls.forEach(url=>URL.revokeObjectURL(url))};
  },[attachmentId]);
  return {pages,error};
}

/**
 * «Configurar campos»: el usuario arrastra cada dato del colaborador al lugar del PDF donde debe ir (o lo elige y hace
 * clic en la página). Puede moverlo, cambiar el tamaño de la letra y quitarlo. Las posiciones se guardan como fracción
 * de la página, así sirven igual para la vista y para el PDF que genera el backend.
 */
export function PdfFieldsDialog({attachmentId,fileName,fields:initial,onSave,onClose}:{attachmentId:string;fileName:string;fields:PdfField[];onSave:(fields:PdfField[])=>void;onClose:()=>void}){
  const {pages,error}=usePages(attachmentId);
  const [fields,setFields]=useState<PdfField[]>(initial);
  const [armed,setArmed]=useState<PdfFieldKey|null>(null);
  const [selected,setSelected]=useState<number|null>(null);
  const [widths,setWidths]=useState<Record<number,{shown:number;natural:number;naturalHeight:number}>>({});
  const imageRefs=useRef<(HTMLImageElement|null)[]>([]);
  useEffect(()=>{
    const measure=()=>setWidths(Object.fromEntries(imageRefs.current.map((img,page)=>[page,{shown:img?.clientWidth??0,natural:img?.naturalWidth??0,naturalHeight:img?.naturalHeight??0}])));
    window.addEventListener('resize',measure);return()=>window.removeEventListener('resize',measure);
  },[]);
  const measure=(page:number)=>{const img=imageRefs.current[page];if(img)setWidths(previous=>({...previous,[page]:{shown:img.clientWidth,natural:img.naturalWidth,naturalHeight:img.naturalHeight}}))};
  /** Tamaño de la letra en pantalla: puntos del PDF a la escala con que se ve la página. */
  const fontPx=(field:PdfField)=>{const w=widths[field.page];return w&&w.natural?field.size*RENDER_DPI/72*w.shown/w.natural:field.size};
  /** Caja de la firma como fracción de la página. */
  const signatureBox=(page:number)=>{const w=widths[page];return w&&w.natural&&w.naturalHeight?{width:SIGNATURE_MM.width/25.4*RENDER_DPI/w.natural,height:SIGNATURE_MM.height/25.4*RENDER_DPI/w.naturalHeight}:{width:0,height:0}};
  /** La firma se guarda por su centro y su caja no se sale de la hoja, igual que al estamparla. */
  const inside=(item:PdfField):PdfField=>{
    if(item.field!=='SIGNATURE')return item;
    const box=signatureBox(item.page),fit=(value:number,size:number)=>size>=1?0.5:Math.min(1-size/2,Math.max(size/2,value));
    return {...item,x:fit(item.x,box.width),y:fit(item.y,box.height)};
  };
  const pointAt=(event:{clientX:number;clientY:number},element:HTMLElement)=>{const r=element.getBoundingClientRect();return {x:clamp((event.clientX-r.left)/r.width),y:clamp((event.clientY-r.top)/r.height)}};
  const place=(field:PdfFieldKey,page:number,x:number,y:number)=>{
    // La firma es una sola: colocarla otra vez la cambia de lugar.
    const next=[...(field==='SIGNATURE'?fields.filter(item=>item.field!=='SIGNATURE'):fields),inside({field,page,x,y,size:10})];
    setFields(next);setSelected(next.length-1);setArmed(null);
  };
  const move=(index:number,patch:Partial<PdfField>)=>setFields(previous=>previous.map((item,i)=>i===index?inside({...item,...patch}):item));
  const remove=(index:number)=>{setFields(previous=>previous.filter((_,i)=>i!==index));setSelected(null)};
  const onDrop=(page:number,event:DragEvent<HTMLDivElement>)=>{
    event.preventDefault();
    const {x,y}=pointAt(event,event.currentTarget);
    const moving=event.dataTransfer.getData(DRAG_MOVE),field=event.dataTransfer.getData(DRAG_FIELD) as PdfFieldKey;
    if(moving!=='')move(Number(moving),{page,x,y});else if(field in PDF_FIELD_LABELS)place(field,page,x,y);
  };
  const onMarkerKey=(index:number,event:KeyboardEvent<HTMLButtonElement>)=>{
    const step=event.shiftKey?0.02:0.005,item=fields[index];
    const delta:Record<string,[number,number]>={ArrowLeft:[-step,0],ArrowRight:[step,0],ArrowUp:[0,-step],ArrowDown:[0,step]};
    if(delta[event.key]){event.preventDefault();move(index,{x:clamp(item.x+delta[event.key][0]),y:clamp(item.y+delta[event.key][1])})}
    else if(event.key==='Delete'||event.key==='Backspace'){event.preventDefault();remove(index)}
  };
  const current=selected==null?null:fields[selected];
  return <Frame title="Configurar campos del documento" description={`${fileName} · Arrastre cada dato al lugar del documento donde debe ir, o elíjalo y haga clic en la página.`} wide onClose={onClose}
    footer={<><button type="button" className="comm-button" onClick={onClose}>Cancelar</button><button type="button" className="comm-button primary" disabled={!pages} onClick={()=>onSave(fields)}>Guardar configuración</button></>}>
    <div className="comm-pdf-editor">
      <div className={`comm-pdf-pages${armed?' comm-pdf-pages--armed':''}`} aria-label="Páginas del documento">
        {error&&<p role="alert" className="comm-pdf-error">{error}</p>}
        {!pages&&!error&&<p role="status">Cargando el documento…</p>}
        {pages?.map((url,page)=><div key={url} className="comm-pdf-page" onDragOver={event=>event.preventDefault()} onDrop={event=>onDrop(page,event)}
          onClick={event=>{if(armed&&event.target===event.currentTarget.querySelector('img')){const {x,y}=pointAt(event,event.currentTarget);place(armed,page,x,y)}}}>
          <img ref={element=>{imageRefs.current[page]=element}} src={url} alt={`Página ${page+1}`} draggable={false} onLoad={()=>measure(page)}/>
          <span className="comm-pdf-page__number" aria-hidden="true">{page+1}</span>
          {fields.map((item,index)=>item.page===page&&<button type="button" key={index} className={`comm-pdf-marker${item.field==='SIGNATURE'?' comm-pdf-marker--signature':''}`} aria-pressed={selected===index} draggable
            aria-label={`${PDF_FIELD_LABELS[item.field]} en la página ${page+1}. Flechas para mover, Suprimir para quitar.`}
            style={{left:`${item.x*100}%`,top:`${item.y*100}%`,fontSize:`${fontPx(item)}px`,...(item.field==='SIGNATURE'?{width:`${signatureBox(page).width*100}%`,height:`${signatureBox(page).height*100}%`}:{})}}
            onDragStart={event=>{event.dataTransfer.setData(DRAG_MOVE,String(index));event.dataTransfer.effectAllowed='move'}}
            onClick={event=>{event.stopPropagation();setSelected(index)}} onKeyDown={event=>onMarkerKey(index,event)}>{PDF_FIELD_LABELS[item.field]}</button>)}
        </div>)}
      </div>
      <aside className="comm-pdf-side">
        <h3>Campos disponibles (desde Comando)</h3>
        {GROUPS.map(group=><section key={group.title} className="comm-pdf-group"><h4>{group.title}</h4>
          {group.keys.map(key=>{const Icon=ICONS[key];return <button type="button" key={key} className="comm-pdf-chip" aria-pressed={armed===key} draggable
            onDragStart={event=>{event.dataTransfer.setData(DRAG_FIELD,key);event.dataTransfer.effectAllowed='copy'}}
            onClick={()=>setArmed(value=>value===key?null:key)}><Icon size={16} aria-hidden="true"/><span>{PDF_FIELD_LABELS[key]}</span></button>})}
        </section>)}
        <p className="comm-pdf-pending"><Info size={15} aria-hidden="true"/>Nombres y apellidos por separado: por confirmar disponibilidad con SIC: DHO (RRHH).</p>
        {armed&&<p className="comm-pdf-hint" role="status">Haga clic en la página donde debe ir «{PDF_FIELD_LABELS[armed]}».</p>}
        {current&&selected!=null&&<section className="comm-pdf-selected" aria-label="Campo seleccionado">
          <h4>{PDF_FIELD_LABELS[current.field]} · página {current.page+1}</h4>
          {current.field==='SIGNATURE'?<p className="comm-pdf-count">Aquí firmará el colaborador en SGI: Operador. Al guardar se activa «Firma Digital».</p>
          :<label className="comm-pdf-size"><span>Tamaño de letra</span><select value={current.size} onChange={event=>move(selected,{size:Number(event.target.value)})}>{SIZES.map(size=><option key={size} value={size}>{size} pt</option>)}</select></label>}
          <button type="button" className="comm-button" onClick={()=>remove(selected)}>Quitar campo</button>
        </section>}
        <p className="comm-pdf-count">Cada destinatario (Toda la Operación u Operación por filtro) recibe el PDF con sus propios datos en estos campos.</p>
        <p className="comm-pdf-count">{fields.length?`${fields.length} campo(s) en el documento.`:'Aún no hay campos en el documento.'}</p>
      </aside>
    </div>
  </Frame>;
}

/** «Vista previa»: el PDF con los datos de un destinatario (o con textos de ejemplo), generado por el backend. */
export function PdfPreviewDialog({attachmentId,fields,employeeId,employeeName,onClose}:{attachmentId:string;fields:PdfField[];employeeId?:string;employeeName?:string;onClose:()=>void}){
  const [url,setUrl]=useState(''),[error,setError]=useState('');
  useEffect(()=>{
    let active=true,created='';
    api.pdfPreview(attachmentId,{fields,employeeId}).then(blob=>{if(!active)return;created=URL.createObjectURL(blob);setUrl(created)}).catch(reason=>{if(active)setError(communicationError(reason))});
    return()=>{active=false;if(created)window.setTimeout(()=>URL.revokeObjectURL(created),OBJECT_URL_REVOKE_MS)};
  },[attachmentId,fields,employeeId]);
  return <Frame title="Vista previa del documento" description={employeeName?`Así lo recibirá ${employeeName}. Cada destinatario recibe el suyo con sus datos.`:'Con datos de ejemplo. Cada destinatario recibe el suyo con sus datos.'} wide onClose={onClose}
    footer={<button type="button" className="comm-button primary" onClick={onClose}>Cerrar</button>}>
    {error?<p role="alert" className="comm-pdf-error">{error}</p>:url?<iframe className="comm-pdf-preview" title="Vista previa del documento" src={url}/>:<p role="status">Generando la vista previa…</p>}
  </Frame>;
}
