import {ApiError} from '../api';

/**
 * Mensajes de error según CAJ-STD-UI-001 §8.3: «No se pudo <acción>. <Qué hacer>.»
 * Nunca se muestra el cuerpo crudo, el JSON, la traza ni solo el código HTTP.
 * Cuando el backend envíe Problem Details con `code` y un identificador de correlación,
 * se traducirá aquí; hoy se usa el mensaje de negocio del backend si es legible.
 */
export type ErrorTexts={
  /** Verbo + objeto en infinitivo, p. ej. «guardar la Consigna». */
  action?:string;
  /** Textos propios de la pantalla por caso; reemplazan al genérico. */
  forbidden?:string;
  notFound?:string;
  conflict?:string;
  unavailable?:string;
  network?:string;
  /** Mensaje cuando no hay nada más específico. */
  fallback?:string;
};

const DEFAULT_ACTION='completar la operación';
const TECHNICAL=/exception|stack ?trace|\bat [\w.$]+\(|\b(java|javax|jakarta|org|io\.quarkus|com\.cajamarca)\.[a-z]|\bsql|constraint|<\/?[a-z!][^>]*>|internal server error|unexpected error|error id|failed to fetch|networkerror|load failed|\bundefined\b|\bnull\b|\bNaN\b|^\s*\d{3}\b|[{}[\]]|https?:\/\//i;

const sentence=(text:string)=>{const t=text.trim().replace(/\s+/g,' ');return /[.!?…]$/.test(t)?t:`${t}.`};
const readable=(text:unknown):text is string=>typeof text==='string'&&text.trim().length>0&&text.trim().length<=300&&!TECHNICAL.test(text);

function parseBody(body:string):Record<string,unknown>|null{
  try{const data=JSON.parse(body);return data&&typeof data==='object'&&!Array.isArray(data)?data as Record<string,unknown>:null}catch{return null}
}

/** Mensaje de negocio legible que haya enviado el backend (message, detail, error, problems[]), o ''. */
export function serverMessage(error:unknown):string{
  if(!(error instanceof ApiError))return '';
  const data=parseBody(error.body);
  if(!data)return readable(error.body)?sentence(error.body):'';
  const problems=Array.isArray(data.problems)?data.problems.map(p=>(p as {message?:unknown})?.message).filter(readable):[];
  if(problems.length)return problems.map(sentence).join(' ');
  for(const key of ['detail','message','error','details'])if(readable(data[key]))return sentence(data[key] as string);
  return '';
}

/** «Código de soporte»: primeros 8 caracteres del identificador de correlación que envíe el backend. */
export function supportCode(error:unknown):string{
  if(!(error instanceof ApiError))return '';
  const data=parseBody(error.body);
  const id=data?(data.correlationId??data.traceId??data.errorId??data.id):undefined;
  const fromText=/error id\s*[: ]\s*([\w-]+)/i.exec(typeof data?.details==='string'?data.details:error.body)?.[1];
  const value=typeof id==='string'&&id.trim()?id:fromText;
  return value?value.replace(/[^A-Za-z0-9]/g,'').slice(0,8).toUpperCase():'';
}

export function isNetworkError(error:unknown){
  return (error instanceof ApiError&&error.status===0)||(error instanceof TypeError&&/fetch|network|load failed/i.test(error.message));
}

/** Texto para mostrar al usuario a partir de cualquier error. */
export function errorMessage(error:unknown,texts:ErrorTexts|string={}):string{
  const t:ErrorTexts=typeof texts==='string'?{action:texts}:texts;
  const fromFallback=t.fallback?/^no (?:se pudo|fue posible) (.+?)\.?$/i.exec(t.fallback.trim())?.[1]:undefined;
  const action=t.action??fromFallback??DEFAULT_ACTION;
  const failed=`No se pudo ${action}.`;
  const withCause=(cause:string)=>/^(no se pudo|no fue posible|no tiene|su rol|su perfil|otra persona)/i.test(cause)?cause:`${failed} ${cause}`;

  if(isNetworkError(error))return t.network??`${failed} El servidor no respondió; revise su conexión e inténtelo de nuevo.`;

  if(error instanceof ApiError){
    const server=serverMessage(error);
    const code=supportCode(error);
    const support=code?` Código de soporte: ${code}.`:'';
    switch(true){
      case error.status===401:return `${failed} Su sesión expiró; vuelva a iniciar sesión.`;
      case error.status===403:return server||(t.forbidden??`Su rol no permite ${action}. Solicite el acceso a un administrador.`);
      case error.status===404:return t.notFound??(server?withCause(server):`${failed} El registro ya no existe; actualice la pantalla.`);
      case error.status===409:return server?withCause(server):t.conflict??'Otra persona modificó el registro. Recargue la pantalla e inténtelo de nuevo.';
      case error.status===502||error.status===503||error.status===504:return (server?withCause(server):t.unavailable??`${failed} El servicio no está disponible en este momento; inténtelo de nuevo en unos minutos.`)+support;
      case error.status>=500:return `${failed} Ocurrió un problema en el servidor; inténtelo de nuevo.${support}`;
      default:return server?withCause(server):t.fallback?sentence(t.fallback):`${failed} Revise los datos ingresados e inténtelo de nuevo.`;
    }
  }

  if(error instanceof Error&&readable(error.message))return sentence(error.message);
  return t.fallback?sentence(t.fallback):`${failed} Inténtelo de nuevo.`;
}
