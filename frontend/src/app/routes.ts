export const SYSTEM_NAME='SGI: Comando';
export const SIMULATOR_MENU='Simulador Agente (UAT)';

export const ROUTES=[
  {name:'Dashboard',path:'/',title:'Comando Operacional'},
  {name:'Territorio',path:'/territorio',title:'Territorio'},
  {name:'Compañías',path:'/companias',title:'Compañías'},
  {name:'Servicios',path:'/servicios',title:'Servicios'},
  {name:'Coordinación',path:'/coordinacion',title:'Coordinación'},
  {name:'Asignaciones',path:'/asignaciones',title:'Asignaciones'},
  {name:'Consola',path:'/consola',title:'Consola'},
  {name:'Bitácora',path:'/bitacora',title:'Bitácora'},
  {name:'Consignas',path:'/consignas',title:'Consignas'},
  {name:'Novedades',path:'/novedades',title:'Novedades'},
  {name:'Supervisiones',path:'/supervisiones',title:'Supervisiones'},
  {name:'Custodias',path:'/custodias-traslados',title:'Custodias'},
  {name:'Requerimientos',path:'/requerimientos',title:'Requerimientos'},
  {name:'Comunicación',path:'/comunicacion',title:'Comunicación'},
  {name:'Recurso Humano',path:'/recurso-humano',title:'Recurso Humano'},
  {name:'Recurso Material',path:'/recurso-material',title:'Recurso Material'},
  {name:'Estadísticas',path:'/estadisticas',title:'Estadísticas'},
  {name:'Reportería Ad-Hoc',path:'/reportes/ad-hoc',title:'Reportería Ad-Hoc'},
  {name:'Reportería OBSINT',path:'/reportes/obsint',title:'Reportería OBSINT'},
  {name:'Documentación',path:'/documentacion',title:'Documentación'},
  {name:'Auditoría',path:'/auditoria',title:'Auditoría'},
  {name:'Configuración',path:'/configuracion',title:'Configuración'},
  {name:SIMULATOR_MENU,path:'/simulador-agente',title:SIMULATOR_MENU},
] as const;
export type PageName=typeof ROUTES[number]['name'];

/** Pantallas ocultas: no salen en el menú y su URL responde «Página no encontrada». El código se conserva; para volver a mostrarlas, quitarlas de aquí. */
export const HIDDEN_PAGES:ReadonlySet<string>=new Set<PageName>([]);

/** Pantallas deshabilitadas: salen en el menú pero en gris y sin acción, y su URL responde «Página no encontrada». El código se conserva; para reactivarlas, quitarlas de aquí. */
export const DISABLED_PAGES:ReadonlySet<string>=new Set<PageName>(['Custodias']);

export function normalizedBase(base:string){const path=base.split('/').filter(Boolean).join('/');return path?`/${path}`:'';}
export function routeHref(name:string,base:string){
  const route=ROUTES.find(item=>item.name===name);
  if(!route)throw new Error(`Ruta no registrada: ${name}`);
  return normalizedBase(base)+route.path;
}
export function routeFromPath(pathname:string,base:string){
  const prefix=normalizedBase(base);
  if(prefix&&pathname!==prefix&&!pathname.startsWith(prefix+'/'))return null;
  const local=pathname.slice(prefix.length).replace(/\/+$/,'')||'/';
  return ROUTES.find(route=>route.path===local&&!HIDDEN_PAGES.has(route.name)&&!DISABLED_PAGES.has(route.name))??null;
}

/** Retorno local dentro de la aplicación; nunca vuelve al callback ni a otro sitio. */
export function safeReturnTo(candidate:string|null,base:string){
  const fallback=routeHref('Dashboard',base);
  if(!candidate||!candidate.startsWith('/')||candidate.startsWith('//')||candidate.includes('\\'))return fallback;
  try{
    const url=new URL(candidate,'https://sgi.invalid');
    const prefix=normalizedBase(base);
    if(url.origin!=='https://sgi.invalid'||(prefix&&url.pathname!==prefix&&!url.pathname.startsWith(prefix+'/'))||url.pathname.replace(/\/+$/,'')===`${prefix}/oauth/callback`)return fallback;
    return url.pathname+url.search+url.hash;
  }catch{return fallback;}
}

export type RouteContext={attentionCase?:string;conversationId?:string;companyId?:string;notificationId?:string;employeeId?:string};
export function routeContext(value:unknown):RouteContext{
  const context:RouteContext={};
  if(!value||typeof value!=='object')return context;
  for(const key of ['attentionCase','conversationId','companyId','notificationId','employeeId'] as const){
    const field=(value as Record<string,unknown>)[key];
    if(typeof field==='string'&&field)context[key]=field;
  }
  return context;
}

export function navigationMarker(value:unknown){
  if(!value||typeof value!=='object')return null;
  const marker=value as Record<string,unknown>;
  if(marker.version!==1||!Number.isSafeInteger(marker.index)||(marker.index as number)<0)return null;
  return {version:1,index:marker.index as number,context:routeContext(marker.context)};
}
