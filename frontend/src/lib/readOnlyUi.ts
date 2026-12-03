/**
 * Modo solo lectura (rol de consulta): oculta los botones que crean, cambian o borran algo.
 * Es una ayuda visual: lo que de verdad impide escribir es el bloqueo de api.ts y el 403 del backend.
 */
const ACTION=/^(crear|gestionar|nuevo|nueva|editar|modificar|guardar|eliminar|borrar|publicar|activar|inactivar|desactivar|aprobar|rechazar|asignar|importar|enviar|registrar|agregar|anadir|quitar|reemplazar|duplicar|bifurcar|confirmar|regenerar|revocar|resolver|reconocer|marcar|cargar|subir|adjuntar|reportar|escalar|transferir|liberar|actualizar catalogo|retirar|notificar|redactar|pegar|vaciar|deshacer|rehacer|copiar|mas acciones|nuevo mensaje|responder)\b/;
const KEEP='button[data-readonly-keep],[data-readonly-keep] button';
const norm=(t:string)=>t.normalize('NFD').replace(/[̀-ͯ]/g,'').trim().toLowerCase();

function label(b:HTMLElement){return norm(b.getAttribute('aria-label')||b.getAttribute('title')||b.textContent||'')}

function apply(root:ParentNode){
  root.querySelectorAll<HTMLButtonElement>('button:not([data-ro])').forEach(b=>{
    b.dataset.ro='1';
    if(b.matches(KEEP))return;
    if(!ACTION.test(label(b)))return;
    b.classList.add('readonly-blocked');b.hidden=true;b.setAttribute('aria-hidden','true');
  });
}

export function startReadOnlyUi(){
  document.body.classList.add('sgi-readonly');
  const run=()=>apply(document);
  run();
  const obs=new MutationObserver(run);
  obs.observe(document.body,{childList:true,subtree:true});
  return()=>{obs.disconnect();document.body.classList.remove('sgi-readonly')};
}
