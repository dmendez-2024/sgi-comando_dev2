/**
 * Qué significa cada reasonCode de VISINT, en palabras para el monitorista.
 * Fuente: guía de códigos de VISINT (Rostros, Evidencias y Credenciales). El código tal como llegó se muestra siempre al final.
 */
export type VisintValidation='SITE'|'FACE'|'CREDENTIAL'|'UNIFORM';

const COMMON:Record<string,string>={
  OK:'VISINT confirmó la validación.',
  NO_REFERENCE_ABOVE_THRESHOLD:'Las fotos están bien, pero ninguna referencia se parece lo suficiente.',
  IMAGE_UNREADABLE:'La foto enviada no se puede abrir: está dañada, vacía o no es una imagen.',
  IN_PROGRESS:'VISINT todavía está procesando esa petición.',
  QUEUE_TIMEOUT:'El servidor de VISINT estaba saturado y no respondió a tiempo.',
  INTERNAL_ERROR:'Falla interna de VISINT, no de las fotos.',
};

const FACE:Record<string,string>={
  NO_REFERENCE_ABOVE_THRESHOLD:'No es la misma persona: las fotos están bien, pero ninguna referencia se parece lo suficiente.',
  NO_FACE:'No hay ningún rostro en la foto tomada (cara fuera del cuadro, muy oscura, de espaldas o tapada).',
  MULTIPLE_FACES:'Hay más de un rostro en la foto tomada (por ejemplo, otra persona en el fondo).',
  REFERENCE_NO_FACE:'La foto de referencia no tiene ningún rostro.',
  REFERENCE_MULTIPLE_FACES:'La foto de referencia tiene más de un rostro.',
  IMAGE_UNREADABLE:'La foto tomada no se puede abrir: está dañada, vacía o no es una imagen.',
  REFERENCE_UNREADABLE:'La foto de referencia no se puede abrir: está dañada, vacía o no es una imagen.',
};

const SITE:Record<string,string>={
  NO_REFERENCE_ABOVE_THRESHOLD:'La evidencia no parece del mismo sitio: tiene buena calidad, pero ninguna foto estándar se parece lo suficiente.',
  LOW_RESOLUTION:'La foto de evidencia tiene muy poca resolución.',
  BLURRY:'La foto de evidencia está borrosa (movida o desenfocada).',
  TOO_DARK:'La foto de evidencia está muy oscura.',
  TOO_BRIGHT:'La foto de evidencia está muy clara o quemada.',
  IMAGE_UNREADABLE:'La foto de evidencia no se puede abrir: está dañada, vacía o no es una imagen.',
  REFERENCE_UNREADABLE:'Una foto estándar no se puede abrir: está dañada, vacía o no es una imagen.',
};

const CREDENTIAL:Record<string,string>={
  NO_REFERENCE_ABOVE_THRESHOLD:'El diseño de la credencial no coincide lo suficiente con ninguna referencia (otra credencial, o la foto no deja ver el diseño).',
  IMAGE_UNREADABLE:'La foto de la credencial no se puede abrir: está dañada, vacía o no es una imagen.',
  REFERENCE_UNREADABLE:'Una referencia de credencial no se puede abrir: está dañada, vacía o no es una imagen.',
};

/** Porte (uniforme y presentación): las fotos de frente y de perfil. */
const UNIFORM:Record<string,string>={
  UNIFORM_NON_COMPLIANT:'Algún punto del uniforme o de la presentación no cumple.',
  HUMAN_REVIEW_REQUIRED:'Nada salió en rojo, pero hay algo dudoso que debe revisar una persona.',
  BLURRY:'La foto de frente está borrosa.',SIDE_BLURRY:'La foto de perfil está borrosa.',
  TOO_DARK:'La foto de frente está muy oscura.',SIDE_TOO_DARK:'La foto de perfil está muy oscura.',
  TOO_BRIGHT:'La foto de frente está muy clara o quemada.',SIDE_TOO_BRIGHT:'La foto de perfil está muy clara o quemada.',
  LOW_RESOLUTION:'La foto de frente tiene muy poca resolución.',SIDE_LOW_RESOLUTION:'La foto de perfil tiene muy poca resolución.',
  NOT_FRONT_VIEW:'La foto de frente está de perfil.',NOT_SIDE_VIEW:'La foto de perfil no está de costado.',
  SIDE_NO_FACE:'En la foto de perfil no se ve la cabeza del agente.',
  IMAGE_UNREADABLE:'No se pudo leer la foto de frente.',SIDE_IMAGE_UNREADABLE:'No se pudo leer la foto de perfil.',
};

/** Códigos con el identificador de la foto de referencia al final: REFERENCE_NO_FACE:<id>, REFERENCE_UNREADABLE:<id>... */
const withReference=(code:string)=>code.includes(':')?code.slice(0,code.indexOf(':')).trim().toUpperCase():code.trim().toUpperCase();

/** Explicación del código; si VISINT devuelve uno desconocido, se explica el código tal cual. */
export function visintReasonExplanation(code:string|null|undefined,validation:VisintValidation|undefined):string{
  if(!code||!code.trim())return 'VISINT no informó el motivo del rechazo.';
  const key=withReference(code);
  const table=validation==='UNIFORM'?UNIFORM:validation==='FACE'?FACE:validation==='CREDENTIAL'?CREDENTIAL:SITE;
  return table[key]??COMMON[key]??'VISINT rechazó la validación por un motivo que la Consola no reconoce.';
}
