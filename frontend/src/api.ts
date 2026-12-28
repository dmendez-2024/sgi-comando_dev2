import type {DashboardTimeSelection} from './lib/dashboardSelection';
import type {HrReport,HrDetail} from './lib/humanResources';
import type {FactorTableReport} from './lib/factorPersonnel';
import {identClaims,identEnabled,identRoles,identToken,notifySessionEnded,renewIdentToken} from './security/identAuth';
export type OperationalNotification={id:string;type:string;destination:'Consola'|'Consignas'|'Novedades'|'Comunicación';title:string;priority:string;status:string;companyId:string;companyName:string;clientName:string;pointName:string;postName:string;occurredAt:string};
const API = import.meta.env.VITE_API_URL || '/dev.comando';
// const API=import.meta.env.VITE_API_URL ?? 'http://localhost:8080';
/** Indicadores de Novedades sobre todo el alcance (GET /api/operational-reports/metrics). */
export type OperationalReportMetrics={pending:number;findings:number;vulnerabilities:number;incidents:number;critical:number;confirmed:number;all:number;allFindings:number;allVulnerabilities:number;allIncidents:number};
export type UatUser='presidente'|'ggeneral'|'dlatam'|'don'|'dnacional'|'dzonal'|'jregional'|'coord'|'asistente'|'supervisor'|'agente'|'cliente'|'monitor';
/** Usuarios que se pueden elegir sin IDENT: los perfiles de pantalla y el rol de consulta (que se ve como Presidente). */
export type SelectableUser=UatUser|'consulta';
const UAT_USERS:SelectableUser[]=['presidente','ggeneral','dlatam','don','dnacional','dzonal','jregional','coord','asistente','supervisor','agente','cliente','monitor','consulta'];
/** Un perfil guardado que esta versión no conoce (p. ej. de otra rama) se ignora: sin esto las pantallas fallan al leer su alcance. */
const storedUser=localStorage.getItem('sgi-uat-user') as SelectableUser|null;
let currentUser:SelectableUser=storedUser&&UAT_USERS.includes(storedUser)?storedUser:'coord';
const PASSWORD='CajamarcaUAT!2026';
const contextCache=new Map<UatUser,Promise<any>>();
export const setUser=(u:SelectableUser)=>{currentUser=u;contextCache.clear();localStorage.setItem('sgi-uat-user',u)};
/** Perfil de pantalla segun el Rol que entrega IDENT (Cargo); sin IDENT, el usuario UAT elegido en el selector. */
const PROFILE_BY_ROLE:[string,UatUser][]=[['GERENCIA_GENERAL','ggeneral'],['PRESIDENTE','presidente'],['DIRECTOR_OPERACIONES_LATAM','dlatam'],['DIRECTOR_OPERACIONES_NACIONAL','don'],
 ['DIRECTOR_NACIONAL','dnacional'],['DIRECTOR_ZONAL','dzonal'],['JEFE_REGIONAL','jregional'],['COORDINADOR_COMPANIA','coord'],
 ['ASISTENTE_COORDINACION','asistente'],['SUPERVISOR_SEGURIDAD','supervisor'],['AGENTE_SEGURIDAD','agente'],['MONITOR','monitor'],['CLIENTE','cliente']];
/** Monitorista (rol MONITOR): solo trabaja en la Consola (con OBSINT, sin sus Reportes). */
export const isMonitor=()=>getUser()==='monitor';
/** Pantallas del monitorista: Consola y Comunicación; cualquier otra lo devuelve a la Consola. */
export const MONITOR_PAGES:ReadonlySet<string>=new Set(['Consola','Comunicación']);
/** Rol de consulta: ve lo mismo que el Presidente, sin mostrarse como tal (mismo perfil de pantalla) pero no puede cambiar nada. */
export const READ_ONLY_ROLE='CONSULTA';
export const isReadOnly=()=>identEnabled()?identRoles().includes(READ_ONLY_ROLE):currentUser==='consulta';
export const getUser=():UatUser=>{
 if(!identEnabled())return currentUser==='consulta'?'presidente':currentUser;
 const roles=identRoles(); if(roles.includes(READ_ONLY_ROLE))return 'presidente'; return PROFILE_BY_ROLE.find(([r])=>roles.includes(r))?.[1]??'cliente';
};
export const READ_ONLY_MESSAGE='Solo lectura: este rol puede consultar pero no modificar esto.';
const SAFE_METHODS=new Set(['GET','HEAD','OPTIONS']);
/** Con el rol de consulta ninguna llamada de escritura sale del navegador (el backend tambien las rechaza con 403). */
const blockedByReadOnly=(method:string|undefined,user?:UatUser)=>!user&&isReadOnly()&&!SAFE_METHODS.has((method??'GET').toUpperCase());
export class ApiError extends Error{status:number;body:string;constructor(status:number,body:string){super(`${status} ${body}`);this.status=status;this.body=body}}
/** Página HTML del firewall de apps.cajamarca.ec que llega con estado 200 en vez de la respuesta de la API. */
export const BLOCKED_BY_FIREWALL='BLOCKED_BY_FIREWALL';
export const isBlockedByFirewall=(error:unknown)=>error instanceof ApiError&&error.body===BLOCKED_BY_FIREWALL;
export async function request<T>(path:string,init?:RequestInit,user?:UatUser):Promise<T>{
 const res=await fetchWithRenew(path,init,user,true); if(!res.ok){reloginIfExpired(res.status,user);const body=await res.text();throw new ApiError(res.status,body)}
 if(res.status===204)return undefined as T;
 // El firewall responde 200 con su página HTML («Actividad no autorizada»): se informa así y no como un JSON inválido.
 const text=await res.text();
 if(/^\s*</.test(text))throw new ApiError(res.status,BLOCKED_BY_FIREWALL);
 return JSON.parse(text);
}

export async function binaryRequest(path:string,init?:RequestInit,user?:UatUser):Promise<Blob>{
 const res=await fetchWithRenew(path,init,user,false); if(!res.ok){reloginIfExpired(res.status,user);const body=await res.text();throw new ApiError(res.status,body)} return res.blob();
}
/** fetch con el token actual; ante 401 con IDENT renueva el token sin recargar y reintenta una vez. */
async function fetchWithRenew(path:string,init:RequestInit|undefined,user:UatUser|undefined,json:boolean):Promise<Response>{
 if(blockedByReadOnly(init?.method))throw new ApiError(403,JSON.stringify({message:READ_ONLY_MESSAGE}));
 const send=()=>{const headers=new Headers(init?.headers);if(json)headers.set('Content-Type','application/json');headers.set('Authorization',authHeader(user));return fetch(`${API}${path}`,{...init,headers})};
 if(canRenew(user)&&!identClaims())await renewIdentToken();   // vencido o por vencer: renovar antes de llamar
 const res=await send(); return res.status===401&&canRenew(user)&&await renewIdentToken()?send():res;
}
async function atsCurrentOrNull(pointId:string):Promise<any|null>{
 try{return await request<any>(`/api/points/${encodeURIComponent(pointId)}/ats`)}catch(error){if(error instanceof ApiError&&error.status===404)return null;throw error}
}
/** Con IDENT: token de la persona. Sin IDENT, o para el Simulador de Agente (usuario UAT explicito): usuario y contrasena UAT. */
const authHeader=(user?:UatUser)=>identEnabled()&&!user?`Bearer ${identToken()}`:"Basic "+btoa(`${user??currentUser}:${PASSWORD}`);
const canRenew=(user?:UatUser)=>identEnabled()&&!user;
/** Token de IDENT vencido y sin renovacion posible (sesion de IDENT terminada): avisar SIN recargar, para no perder lo que
 *  esta en pantalla; la persona decide cuando volver a ingresar. */
const reloginIfExpired=(status:number,user?:UatUser)=>{if(status===401&&canRenew(user))notifySessionEnded()};
// TEMPORAL (demo UAT): el Simulador de Agente llama a la API del operador como el usuario UAT "agente",
// sin cambiar el usuario del resto de la app. Quitar junto con el simulador.
const SIMULATOR_USER:UatUser='agente';
/** POST multipart/form-data con progreso de subida. No fija Content-Type: el navegador agrega el boundary. */
export async function multipartRequest<T>(path:string,form:FormData,opts:{onProgress?:(pct:number)=>void;signal?:AbortSignal;idempotencyKey?:string;user?:UatUser}={}):Promise<T>{
 if(blockedByReadOnly('POST',opts.user))throw new ApiError(403,JSON.stringify({message:READ_ONLY_MESSAGE}));
 try{return await sendMultipart<T>(path,form,opts)}
 catch(e){if(e instanceof ApiError&&e.status===401&&canRenew(opts.user)&&await renewIdentToken())return sendMultipart<T>(path,form,opts);if(e instanceof ApiError)reloginIfExpired(e.status,opts.user);throw e}
}
function sendMultipart<T>(path:string,form:FormData,opts:{onProgress?:(pct:number)=>void;signal?:AbortSignal;idempotencyKey?:string;user?:UatUser}):Promise<T>{
 return new Promise((resolve,reject)=>{
  const xhr=new XMLHttpRequest(); xhr.open("POST",`${API}${path}`); xhr.setRequestHeader("Authorization",authHeader(opts.user));
  if(opts.idempotencyKey)xhr.setRequestHeader("Idempotency-Key",opts.idempotencyKey);
  xhr.upload.onprogress=e=>{if(e.lengthComputable)opts.onProgress?.(Math.round(e.loaded*100/e.total))};
  xhr.onload=()=>xhr.status>=200&&xhr.status<300?resolve((xhr.responseText?JSON.parse(xhr.responseText):undefined) as T):reject(new ApiError(xhr.status,xhr.responseText));
  xhr.onerror=()=>reject(new ApiError(0,"Error de red: no se pudo contactar al servidor"));
  xhr.onabort=()=>reject(new ApiError(0,"Carga cancelada"));
  opts.signal?.addEventListener("abort",()=>xhr.abort());
  xhr.send(form);
 });
}
function standardImageUpload(path:string,file:File){const fd=new FormData();fd.append("file",file,file.name);return multipartRequest<any>(path,fd)}
const bitacoraImageUpload=(fieldId:string,file:File)=>standardImageUpload(`/api/bitacora/fields/${encodeURIComponent(fieldId)}/standard-images`,file);
const patrolImageUpload=(checkpointId:string,file:File)=>standardImageUpload(`/api/patrols/checkpoints/${encodeURIComponent(checkpointId)}/standard-images`,file);
const consignmentImageUpload=(evidenceId:string,file:File)=>standardImageUpload(`/api/consignments/evidences/${encodeURIComponent(evidenceId)}/standard-images`,file);
const postImageUpload=(postId:string,file:File)=>standardImageUpload(`/api/post-configurations/${encodeURIComponent(postId)}/standard-images`,file);
async function atsUpload(pointId:string,file:File):Promise<any>{
 const res=await fetchWithRenew(`/api/points/${encodeURIComponent(pointId)}/ats/upload?filename=${encodeURIComponent(file.name)}`,{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:file},undefined,false);
 if(!res.ok){reloginIfExpired(res.status);const body=await res.text();throw new ApiError(res.status,body)} return res.json();
}
/** Un paso de la trazabilidad de un caso de consigna (COM-03). origin: AUTOMATIC (sistema), AGENT (app del Operador) o MANUAL (usuario de Comando). */
export type CaseEvent={/** De quién es la falta del paso, si en el turno faltó más de un agente. */fault?:string|null;at:string|null;state:string;actor:string|null;actorRole:string|null;action:string|null;detail:string|null;origin:'AUTOMATIC'|'AGENT'|'MANUAL';
  /** Resultado de VISINT: código del motivo y tipo de validación, para explicarlo en palabras. */
  reasonCode?:string|null;validationType?:'SITE'|'FACE'|'CREDENTIAL'|'UNIFORM'|null};
/** Turno vigente del puesto según SIC: Comercial. Dos puestos se intercambian solo si comparten el código. */
export type DrawShift={code:string;name:string;dayMask:number};
export type DrawGroupPost={postId:string;code:string;name:string;active:boolean;shifts:DrawShift[];compatible:boolean};
export type DrawGroupPoint={pointId:string;code:string;name:string;city:string;current:boolean;posts:DrawGroupPost[]};
/** Sorteo con nombre: puestos de uno o varios puntos del mismo cliente. nextDrawShiftAt = primer turno del próximo día que se sortea. */
export type DrawGroup={id:string;name:string;enabled:boolean;enabledAt:string|null;clientId:string;clientName:string|null;companyId:string;version:number;createdAt:string;createdBy:string;updatedAt:string;updatedBy:string;pointCount:number;postCount:number;currentPointPostCount:number;nextDrawShiftAt:string|null;compatible:boolean;points:DrawGroupPoint[]};
export type DrawGroupHistory={id:string;action:'CREATED'|'UPDATED'|'ENABLED'|'DISABLED'|'MIGRATED';reason:string|null;versionBefore:number|null;versionAfter:number|null;enabledBefore:boolean|null;enabledAfter:boolean;nameBefore:string|null;nameAfter:string;addedPosts:string[];removedPosts:string[];postCount:number;changedBy:string;changedAt:string};
/** Puesto (y turno) que no se intercambió ese día. */
export type DrawOmission={postId:string;post:string;point:string|null;shift:string|null;reason:string};
export type DrawRun={id:string;day:string|null;status:'APPLIED'|'SKIPPED';reason:string|null;executedAt:string;firstShiftAt:string;slotCount:number;omitted:DrawOmission[]};
export type EligibleDrawPost=Omit<DrawGroupPost,'compatible'>&{groupId:string|null;groupName:string|null;groupEnabled:boolean|null};
export type EligibleDrawPoint={pointId:string;code:string;name:string;city:string;current:boolean;posts:EligibleDrawPost[]};
/** Proyección a 56 días al guardar el Borrador: celdas asignadas o vaciadas, filas sin rotación y celdas que no se pudieron llenar. */
export type AssignmentProjectionResult={from:string;to:string;rows:number;assigned:number;removed:number;failed:number;
  skipped:{row:string;reason:string}[];problems:{date:string;row:string;employeeName:string|null;message:string}[]};
/** «Publicar»: proyecta y publica cada semana desde hoy hasta el día 56; problems incluye las celdas vaciadas al publicar. */
export type AssignmentHorizonPublishResult={from:string;to:string;projection:AssignmentProjectionResult;
  weeks:{weekStart:string;result:'PUBLISHED'|'UNCHANGED'|'ERROR';publicationVersion:number|null;requiredShifts:number;assignedShifts:number;error:string|null}[];
  problems:{date:string;row:string;employeeName:string|null;message:string}[]};
export type PositionDrawEntry={employeeId:string;employeeName:string;fromPostId:string;fromPostName:string|null;toPostId:string;toPostName:string|null;fromShiftId:string;toShiftId:string;assignmentId:string;fromStartsAt:string|null;startsAt:string|null;endsAt:string|null;shiftName:string|null;fromPointName?:string|null;toPointName?:string|null};
/** pointId es null cuando el sorteo abarca varios puntos; groupName es null en los sorteos anteriores a los grupos. */
export type PositionDraw={id:string;pointId:string|null;groupId?:string|null;groupName?:string|null;pointName?:string|null;relevoKey:string;status:'APPLIED'|'SKIPPED';reason:string|null;executedAt:string;relevoStartsAt:string;entries:PositionDrawEntry[];omitted?:DrawOmission[]};
export const api={
 pointDrawGroups:(pointId:string)=>request<{canEdit:boolean;groups:DrawGroup[];withoutPosts:DrawGroup[]}>(`/api/position-draws/points/${encodeURIComponent(pointId)}/groups`),
 eligibleDrawPosts:(pointId:string)=>request<EligibleDrawPoint[]>(`/api/position-draws/points/${encodeURIComponent(pointId)}/eligible-posts`),
 createDrawGroup:(body:{contextPointId:string;name:string;postIds:string[]})=>request<DrawGroup>('/api/position-draws/groups',{method:'POST',body:JSON.stringify(body)}),
 updateDrawGroup:(groupId:string,body:{contextPointId:string;expectedVersion:number;name:string;postIds:string[]})=>request<DrawGroup>(`/api/position-draws/groups/${encodeURIComponent(groupId)}`,{method:'PUT',body:JSON.stringify(body)}),
 setDrawGroupEnabled:(groupId:string,body:{contextPointId:string;expectedVersion:number;enabled:boolean;reason:string})=>request<DrawGroup>(`/api/position-draws/groups/${encodeURIComponent(groupId)}/enabled`,{method:'PATCH',body:JSON.stringify(body)}),
 drawGroupRuns:(groupId:string)=>request<DrawRun[]>(`/api/position-draws/groups/${encodeURIComponent(groupId)}/draws`),
 drawGroupHistory:(groupId:string)=>request<DrawGroupHistory[]>(`/api/position-draws/groups/${encodeURIComponent(groupId)}/history`),
 positionDrawsByPlan:(planId:string)=>request<PositionDraw[]>(`/api/position-draws/plans/${encodeURIComponent(planId)}`),
 panicAlarms:(since:string)=>request<any[]>(`/api/v1/operator/panics?since=${encodeURIComponent(since)}`),
 monitorAlarmCoverage:()=>request<{onShift:boolean;nationwide:boolean}>('/api/v1/operator/panics/monitor-coverage'),
 monitorPushConfig:()=>request<{enabled:boolean;publicKey:string|null}>('/api/v1/operator/panics/push/config'),
 registerMonitorPush:(endpoint:string)=>request<void>('/api/v1/operator/panics/push/subscriptions',{method:'POST',body:JSON.stringify({endpoint})}),
 acknowledgePanic:(id:string)=>request<any>(`/api/v1/operator/panics/${encodeURIComponent(id)}/acknowledge`,{method:'POST'}),
 resolvePanic:(id:string,note:string)=>request<any>(`/api/v1/operator/panics/${encodeURIComponent(id)}/resolve`,{method:'POST',body:JSON.stringify({note})}),
 notifications:()=>request<{total:number;items:OperationalNotification[]}>('/api/notifications'),
 dashboardPendingCases:()=>request<{total:number;items:OperationalNotification[]}>('/api/notifications/pending'),
 markNotificationRead:(id:string)=>request<void>(`/api/notifications/${encodeURIComponent(id)}/read`,{method:'POST'}),
 operationalReport:(id:string)=>request<any>(`/api/operational-reports/${encodeURIComponent(id)}`),
 operationalEventEvidences:(eventId:string)=>request<{id:string;source:string;/** Con source MISSING: el archivo sí está en Comando, pero sin unir a su hito. */stored?:boolean;purpose?:string;label?:string;visintStatus?:string;matchScore?:number;matchThreshold?:number;monitorDecision?:string;/** Fotos de referencia de esta foto (ids de operationalEventReferences). */referenceIds?:string[]}[]>(`/api/operation/events/${encodeURIComponent(eventId)}/evidences`),
 operationalEventEvidenceImage:(eventId:string,photoId:string)=>binaryRequest(`/api/operation/events/${encodeURIComponent(eventId)}/evidences/${encodeURIComponent(photoId)}/content`),
 /** Fotos guía del registro: estándar del puesto, hitos, campos o consigna, y plano ATS en patrullas. */
 operationalEventReferences:(eventId:string)=>request<{id:string;source:'STANDARD'|'EMPLOYEE_PHOTO';label:string}[]>(`/api/operation/events/${encodeURIComponent(eventId)}/evidences/references`),
 operationalEventReferenceImage:(eventId:string,imageId:string)=>binaryRequest(`/api/operation/events/${encodeURIComponent(eventId)}/evidences/references/${encodeURIComponent(imageId)}/content`),
 /** Página sin indicadores (metrics=false): la pantalla los pide aparte con operationalReportsMetrics. */
 operationalReportsPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/operational-reports/page?${new URLSearchParams([...Object.entries(params).map(([k,v])=>[k,String(v)]),['metrics','false']])}`),
 /** Tarjetas sobre todo el historial; contadores de pestañas del período dado. */
 operationalReportsMetrics:(params:Record<string,string>)=>request<OperationalReportMetrics>(`/api/operational-reports/metrics?${new URLSearchParams(params)}`),
 /** Bloque de exportación: total solo en el primero (-1 después); next es el cursor del siguiente bloque o null al terminar. */
 operationalReportsExport:(params:Record<string,string|number>)=>request<{items:any[];total:number;nextAt:string|null;nextId:string|null}>(`/api/operational-reports/export?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 operationalReportsCatalog:(dateFrom:string,dateTo:string)=>request<{locations:{company:string;client:string;city:string;point:string;post:string}[];reporters:{company:string;reporter:string}[]}>(`/api/operational-reports/catalog?${new URLSearchParams({dateFrom,dateTo})}`),
 operationalReports:(type?:'INCIDENT'|'FINDING'|'VULNERABILITY')=>request<any[]>(`/api/operational-reports${type?`?type=${type}`:''}`),
 operationalReportHistory:(reportId:string)=>request<any[]>(`/api/operational-reports/${encodeURIComponent(reportId)}/history`),
 approveOperationalReport:(reportId:string,comment:string)=>request<any>(`/api/operational-reports/${encodeURIComponent(reportId)}/approve`,{method:'POST',body:JSON.stringify({comment})}),
 discardOperationalReport:(reportId:string,comment:string)=>request<any>(`/api/operational-reports/${encodeURIComponent(reportId)}/discard`,{method:'POST',body:JSON.stringify({comment})}),
 /** Evaluaciones de supervisión registradas desde SGI Operador (solo lectura). Filtros vacíos se omiten. */
 escortTrackingConfig:()=>request<import('./lib/escortTracking').EscortMapConfig>('/api/escort-tracking/config'),
 escortTrackingCompanies:()=>request<{id:string;name:string}[]>('/api/escort-tracking/companies'),
 escortTrackingEscorts:(companyId:string)=>request<import('./lib/escortTracking').EscortList>(`/api/escort-tracking/escorts?companyId=${encodeURIComponent(companyId)}`),
 escortTrackingRoutes:(employeeId:string)=>request<import('./lib/escortTracking').EscortRoute[]>(`/api/escort-tracking/escorts/${encodeURIComponent(employeeId)}/routes`),
 escortTrackingRuns:(employeeId:string)=>request<import('./lib/escortTracking').EscortRun[]>(`/api/escort-tracking/escorts/${encodeURIComponent(employeeId)}/runs?limit=30`),
 escortTrackingSearchRuns:(filters:{companyId:string;dateFrom:string;dateTo:string;employeeId?:string;role?:string;status?:string;page:number;size:number},signal?:AbortSignal)=>request<import('./lib/escortTracking').EscortRunPage>(`/api/escort-tracking/runs?${new URLSearchParams(Object.entries(filters).filter(([,v])=>v!==''&&v!==undefined).map(([k,v])=>[k,String(v)])).toString()}`,{signal}),
 escortTrackingRun:(runId:string,after?:string)=>request<import('./lib/escortTracking').EscortRunTrack>(`/api/escort-tracking/runs/${encodeURIComponent(runId)}${after?`?after=${encodeURIComponent(after)}`:''}`),
 escortTrackingPhoto:(routeId:string,pointId:string)=>binaryRequest(`/api/escort-tracking/routes/${encodeURIComponent(routeId)}/points/${encodeURIComponent(pointId)}/photo`),
 supervisionEvaluations:(filters:Record<string,string|number>)=>request<any>(`/api/supervision/evaluations?${new URLSearchParams(Object.entries(filters).filter(([,v])=>v!==''&&v!=null).map(([k,v])=>[k,String(v)]))}`),
 supervisionFilters:()=>request<any>('/api/supervision/evaluations/filters'),
 supervisionEvaluation:(id:string)=>request<any>(`/api/supervision/evaluations/${encodeURIComponent(id)}`),
 supervisionPhoto:(id:string)=>binaryRequest(`/api/supervision/evaluations/${encodeURIComponent(id)}/photo`),
 supervisionSanctionImage:(id:string,position:number)=>binaryRequest(`/api/supervision/evaluations/${encodeURIComponent(id)}/sanction-images/${position}`),
 /** Sanciones (registro único). Sin estado devuelve todas las del alcance del usuario. */
 sanctions:(status?:string)=>request<any[]>(`/api/sanctions${status?`?status=${encodeURIComponent(status)}`:''}`),
 /** Página de sanciones de la Consola con el total real y sus filtros (offset/limit). */
 sanctionsPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/sanctions/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 /** Combinaciones de Compañía, Cliente, Punto, Puesto, Agente y estado para las listas de filtros. */
 sanctionsCatalog:()=>request<any[]>('/api/sanctions/catalog'),
 sanction:(id:string)=>request<any>(`/api/sanctions/${encodeURIComponent(id)}`),
 /** Catálogo de reglamentos de sanción vigentes en RRHH (DHO), para elegir el infringido al aprobar una Grave. */
 sanctionDhoCatalog:()=>request<any[]>('/api/sanctions/dho-catalog'),
 /** Pantalla Auditoría: decisiones sobre Sanciones e Incidentes (AuditResource). */
 auditEvents:(f:{module?:string;human?:boolean;from:string;to:string;q?:string})=>request<any[]>(`/api/audit/events?${new URLSearchParams(Object.entries({module:f.module??'',human:f.human?'true':'',from:f.from,to:f.to,q:f.q??''}).filter(([,v])=>v!==''))}`),
 sanctionImage:(id:string,position:number)=>binaryRequest(`/api/sanctions/${encodeURIComponent(id)}/images/${position}`),
 approveSanction:(id:string,comment:string,reglamentoId:number|null)=>request<any>(`/api/sanctions/${encodeURIComponent(id)}/approve`,{method:'POST',body:JSON.stringify({comment,reglamentoId})}),
 rejectSanction:(id:string,comment:string)=>request<any>(`/api/sanctions/${encodeURIComponent(id)}/reject`,{method:'POST',body:JSON.stringify({comment})}),
 operationExecutions:(pointId:string,page:number,size:number,filter:string)=>request<any>(`/api/operation/executions/paged?${new URLSearchParams({pointId,page:String(page),size:String(size),filter})}`),
 operationCollaborators:(pointId:string)=>request<any[]>(`/api/operation/points/${encodeURIComponent(pointId)}/collaborators`),
 operationProgrammedAbsenceOptions:(pointId:string)=>request<any[]>(`/api/operation/points/${encodeURIComponent(pointId)}/programmed-absence-options`),
  /** Asignaciones publicadas que están vigentes ahora; exclusivo de Inasistencia efectiva. */
  operationEffectiveAbsenceOptions:(pointId:string,postId:string)=>request<any[]>(`/api/operation/points/${encodeURIComponent(pointId)}/effective-absence-options?postId=${encodeURIComponent(postId)}`),
 incidentCatalog:()=>request<any>('/api/incidents/catalog'),
 incidentDhoCatalog:()=>request<any[]>('/api/incidents/dho-catalog'),
 incidents:()=>request<any[]>('/api/incidents'),
 incident:(id:string)=>request<any>(`/api/incidents/${encodeURIComponent(id)}`),
 /** Incidente más reciente de cada excepción de VISINT pedida (solo las visibles, no todo el historial). */
 createIncident:(record:any)=>request<any>('/api/incidents',{method:'POST',body:JSON.stringify(record)}),
 updateIncident:(id:string,record:any)=>request<any>(`/api/incidents/${encodeURIComponent(id)}`,{method:'PUT',body:JSON.stringify(record)}),
 incidentEvidences:(id:string)=>request<{id:string;source:string;section?:string}[]>(`/api/v1/incidents/${encodeURIComponent(id)}/evidences`),
 incidentEvidenceImage:(id:string,photoId:string)=>binaryRequest(`/api/v1/incidents/${encodeURIComponent(id)}/evidences/${encodeURIComponent(photoId)}/content`),
 uploadIncidentImage:(id:string,section:'description'|'resolution'|'sanction',clientEvidenceId:string,file:File)=>{const data=new FormData();data.append('section',section);data.append('clientEvidenceId',clientEvidenceId);data.append('file',file);return multipartRequest<any>(`/api/v1/incidents/${encodeURIComponent(id)}/evidences`,data)},
 operationCoverageOptions:(pointId:string,postId:string,shiftId?:string,employeeId?:string)=>request<any>(`/api/operation/points/${encodeURIComponent(pointId)}/coverage-options?postId=${encodeURIComponent(postId)}${shiftId?`&shiftId=${encodeURIComponent(shiftId)}`:''}${employeeId?`&employeeId=${encodeURIComponent(employeeId)}`:''}`),
 /** Puestos de Coordinación (Supervisión y Monitoreo) para reasignar desde Consola: no tienen Cliente ni Punto. */
 operationCoordinationPosts:()=>request<any[]>('/api/operation/coordination-posts'),
 operationCoordinationAbsenceOptions:(id:string,mode:'programmed'|'effective')=>request<any[]>(`/api/operation/coordination-posts/${encodeURIComponent(id)}/${mode}-absence-options`),
 operationCoordinationCoverageOptions:(id:string,shiftId?:string,employeeId?:string)=>request<any>(`/api/operation/coordination-posts/${encodeURIComponent(id)}/coverage-options?${new URLSearchParams({...(shiftId?{shiftId}:{}),...(employeeId?{employeeId}:{})})}`),
 operationExecution:(id:string)=>request<any>(`/api/operation/executions/${encodeURIComponent(id)}`),
 operationEvidenceImage:(id:string)=>binaryRequest(`/api/operation/evidences/${encodeURIComponent(id)}/content`),
 operationStandardImage:(executionId:string,standardId:string)=>binaryRequest(`/api/operation/executions/${encodeURIComponent(executionId)}/standards/${encodeURIComponent(standardId)}`),
 /** VISINT Porte: puntos revisados e incumplimientos (bloque "uniform" de VISINT). */
 operationPorte:(executionId:string)=>request<any>(`/api/operation/executions/${encodeURIComponent(executionId)}/porte`),
 /** Rostro (VISINT FACE): foto del agente en DHO, consultada en vivo (no se guarda en Comando). */
 operationFaceReference:(executionId:string)=>binaryRequest(`/api/operation/executions/${encodeURIComponent(executionId)}/face-reference`),
 retryVisualReview:(id:string)=>request<any>(`/api/operation/visual-reviews/${encodeURIComponent(id)}/retry`,{method:'POST'}),
 visintExceptions:(from?:string,to?:string)=>request<any[]>(`/api/visint/exceptions?${new URLSearchParams({...(from?{from}:{}),...(to?{to}:{})})}`),
 nonCompliance:(from?:string,to?:string)=>request<any[]>(`/api/console/non-compliance?${new URLSearchParams({...(from?{from}:{}),...(to?{to}:{})})}`),
 /** Página de Incumplimientos con el total real y los filtros de la Consola (offset/limit). */
 nonCompliancePage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/console/non-compliance/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 /** Consignas sin incumplimiento ni excepción: relevos pendientes (T−59/T−10), rondas y bitácoras en curso, evidencia en espera o aprobada por VISINT. */
 consoleExecutionsPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/console/executions/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 /** Página de Excepciones VISINT con el total real y los filtros de la Consola (offset/limit). */
 /** Página de Novedades (incidentes y reportes de SGI Operador) con el total real y los filtros de la Consola. */
 noveltiesPage:(params:Record<string,string|number>)=>request<{items:{source:'INCIDENT'|'REPORT';data:any}[];total:number}>(`/api/console/novelties/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 /** Página de alarmas de Pánico con el total real y los filtros de la Consola. */
 /** Compañía, Cliente, Ciudad, Punto y Puesto de todos los Puntos del alcance, para las listas de filtros de la Consola. */
 consoleCatalog:()=>request<{company:string|null;client:string|null;city:string|null;point:string|null;post:string|null}[]>('/api/console/novelties/catalog'),
 panicPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/v1/operator/panics/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 reassignmentsPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/console/reassignments/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 operativeWindow:()=>request<{zone:string;today:string;shiftStart:string;start:string;end:string}>('/api/console/operative-window'),
 coveragesPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/console/coverages/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 preventiveReliefs:()=>request<{items:any[];total:number}>('/api/console/non-compliance/preventive'),
 /** Reincidencias del caso abierto: eventos previos de su misma categoría y tipo en Cliente, Punto y Puesto, y agentes del Punto. */
 caseRecurrence:(p:{category:string;type:string;client:string;pointId:string;postId:string;at:string;exclude:string;employee:string;days:string;view?:string})=>request<{category:string;type:string;days:number;from:string;to:string;client:number|null;point:number|null;post:number|null;agent:number|null;employeeId:string|null;employeeName:string|null;cases:{code:string;at:string|null;client:boolean;point:boolean;post:boolean;agent:boolean;employeeName:string|null}[]}>(`/api/console/recurrence?${new URLSearchParams(Object.entries(p).filter(([,v])=>v!=='').map(([k,v])=>[k,String(v)]))}`),
 /** Solo el total de alertas preventivas (la tarjeta no necesita las filas). */
 preventiveReliefsTotal:()=>request<{total:number}>('/api/console/non-compliance/preventive/count'),
 /** Textos prearmados del comentario de revisión del usuario, por tipo (guardados en la base). */
 quickPhrases:()=>request<Record<string,{id:string;kind:string;body:string;position:number}[]>>('/api/console/quick-phrases'),
 addQuickPhrase:(kind:string,body:string)=>request<{id:string;kind:string;body:string;position:number}>('/api/console/quick-phrases',{method:'POST',body:JSON.stringify({kind,body})}),
 removeQuickPhrase:(id:string)=>request<void>(`/api/console/quick-phrases/${encodeURIComponent(id)}`,{method:'DELETE'}),
 /** COM-03: trazabilidad cronológica del caso (estado, usuario, acción, fecha y hora; automático, del agente o manual). */
 caseTimeline:(caseId:string)=>request<CaseEvent[]>(`/api/console/cases/${encodeURIComponent(caseId)}/timeline`),
 /** COM-03: envía al agente del caso uno de los mensajes pregrabados, por Comunicación (bidireccional). */
 sendCaseMessage:(caseId:string,body:{clientRequestId:string;employeeId:string;companyId:string;phraseKind:string;text:string})=>
  request<{messageId:string;sentAt:string;deliveryStatus:string|null}>(`/api/console/cases/${encodeURIComponent(caseId)}/messages`,{method:'POST',body:JSON.stringify(body)}),
 /** Subtotales de Pendientes VISINT con los filtros de la Consola (los mismos que su detalle); sin parámetros, todo el alcance. */
 visintPendingSummary:(params:Record<string,string|number>={})=>request<{automatic:number;human:number;escalated:number}>(`/api/visint/exceptions/pending/summary?${new URLSearchParams(Object.entries(params).filter(([,v])=>v!==''&&v!=='ALL').map(([k,v])=>[k,String(v)]))}`),
 visintPendingPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/visint/exceptions/pending/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 visintPage:(params:Record<string,string|number>)=>request<{items:any[];total:number}>(`/api/visint/exceptions/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 /** checkpoints: ronda de patrulla, la decisión de cada hito pendiente; decision queda como resumen (no cumple si alguno no cumple). */
 decideVisintException:(reviewId:string,decision:'CONFIRMED'|'DISMISSED',comment:string,checkpoints?:{reviewId:string;decision:'CONFIRMED'|'DISMISSED'}[],seen?:string[])=>request<any>(`/api/visint/exceptions/${encodeURIComponent(reviewId)}/decision`,{method:'POST',body:JSON.stringify({decision,comment,checkpoints,seen})}),
 features:()=>request<{uatTools:boolean;visintMode:string;visintSimulated:boolean}>('/api/features'),
 /** URL de otros sistemas que se abren en otra pestaña (ExternalLinksResource). cccUrl null = no configurada. */
 externalLinks:()=>request<{cccUrl:string|null}>('/api/v1/config/external-links'),
 operatorRuntime:(assignmentId?:string)=>request<any>(`/api/v1/operator/runtime${assignmentId?`?assignmentId=${encodeURIComponent(assignmentId)}`:""}`,undefined,SIMULATOR_USER),
 uploadEvidences:(form:FormData,opts:{onProgress?:(pct:number)=>void;signal?:AbortSignal;idempotencyKey?:string})=>multipartRequest<any>("/api/v1/operator/evidences",form,{...opts,user:SIMULATOR_USER}),
 submitExecution:(batch:any)=>request<any>("/api/v1/operator/executions",{method:"POST",body:JSON.stringify(batch)},SIMULATOR_USER),
 operatorStandardImage:(imageId:string,assignmentId:string)=>binaryRequest(`/api/v1/operator/standard-images/${encodeURIComponent(imageId)}?assignmentId=${encodeURIComponent(assignmentId)}`,undefined,SIMULATOR_USER),
 operatorExecution:(eventId:string)=>request<any>(`/api/v1/operator/executions/${encodeURIComponent(eventId)}`,undefined,SIMULATOR_USER),
 operatorExecutionsByGroup:(groupId:string)=>request<any[]>(`/api/v1/operator/executions?groupId=${encodeURIComponent(groupId)}`,undefined,SIMULATOR_USER),
 /** Foto del relevo (rostro, cuerpo o puesto): JPEG en crudo, una por propósito. */
 uploadReliefEvidence:async(eventId:string,purpose:string,assignmentId:string,photo:Blob)=>{
  const res=await fetch(`${API}/api/v1/operator/relief-evidence/${encodeURIComponent(eventId)}/${encodeURIComponent(purpose)}?assignmentId=${encodeURIComponent(assignmentId)}`,
   {method:'PUT',headers:{Authorization:authHeader(SIMULATOR_USER),'Content-Type':'image/jpeg'},body:photo});
  if(!res.ok)throw new ApiError(res.status,await res.text()); return res.json() as Promise<{evidenceId:string;sha256:string}>;
 },
 operatorCheckpointImage:(checkpointId:string,imageId:string,assignmentId:string)=>binaryRequest(`/api/v1/operator/checkpoints/${encodeURIComponent(checkpointId)}/standard-images/${encodeURIComponent(imageId)}?assignmentId=${encodeURIComponent(assignmentId)}`,undefined,SIMULATOR_USER),
 context:()=>request<any>('/api/context'),
 companies:(page=0,size=50)=>request<any>(`/api/companies?page=${page}&size=${size}`),
 documents:()=>request<any[]>('/api/documents'),
 uploadDocument:(form:FormData)=>multipartRequest<any>('/api/documents',form),
 updateDocumentStatus:(id:string,status:'VIGENTE'|'NO_VIGENTE')=>request<any>(`/api/documents/${encodeURIComponent(id)}/status`,{method:'PATCH',body:JSON.stringify({status})}),
 documentContent:(id:string)=>binaryRequest(`/api/documents/${encodeURIComponent(id)}/content`),
 companyCoreCatalog:()=>request<any[]>('/api/companies/core-catalog'),
 companyResponsibles:(companyId?:string)=>request<any[]>(`/api/companies/responsibles${companyId?`?companyId=${encodeURIComponent(companyId)}`:''}`),
 activateCompany:(body:any)=>request<any>('/api/companies/activate',{method:'POST',body:JSON.stringify(body)}),
 company:(id:string)=>request<any>(`/api/companies/${encodeURIComponent(id)}`),
 updateCompany:(id:string,body:any)=>request<any>(`/api/companies/${encodeURIComponent(id)}`,{method:'PUT',body:JSON.stringify(body)}),
 companyHistory:(id:string)=>request<any[]>(`/api/companies/${encodeURIComponent(id)}/history`),
 clients:()=>request<any[]>('/api/clients'),
 services:()=>request<any[]>('/api/services'),
 serviceOverview:()=>request<any>('/api/services/overview'),
 serviceAssignmentDestinations:(pointId:string)=>request<any[]>(`/api/services/overview/assignment-destinations?pointId=${encodeURIComponent(pointId)}`),
 assignServiceCompany:(pointId:string,body:any)=>request<any>(`/api/services/overview/points/${encodeURIComponent(pointId)}/assign-company`,{method:'POST',body:JSON.stringify(body)}),
 returnServiceToCoordination:(pointId:string,body:any)=>request<any>(`/api/services/overview/points/${encodeURIComponent(pointId)}/return-to-coordination`,{method:'POST',body:JSON.stringify(body)}),
 atsCurrent:(pointId:string)=>atsCurrentOrNull(pointId),
 atsHistory:(pointId:string)=>request<any[]>(`/api/points/${encodeURIComponent(pointId)}/ats/history`),
 atsUpload:(pointId:string,file:File)=>atsUpload(pointId,file),
 atsPlan:(pointId:string)=>binaryRequest(`/api/points/${encodeURIComponent(pointId)}/ats/plan`),
 atsDownload:(pointId:string)=>binaryRequest(`/api/points/${encodeURIComponent(pointId)}/ats/download`),

 bitacoraProtocols:(pointId:string)=>request<any[]>(`/api/bitacora/protocols?pointId=${encodeURIComponent(pointId)}`),
  accessControlEntries:(clientId:string,listType:'WHITE'|'BLACK',filters:Record<string,string>={})=>request<{items:any[];total:number;page:number;size:number}>(`/api/access-control-lists?${new URLSearchParams({clientId,listType,...Object.fromEntries(Object.entries(filters).filter(([,v])=>v))})}`),
  accessControlSharedPoints:(clientId:string,listType:'WHITE'|'BLACK',pointId:string)=>request<{id:string;code:string;name:string}[]>(`/api/access-control-lists/shared-points?${new URLSearchParams({clientId,listType,pointId})}`),
  accessControlAccreditations:(clientId:string,listType:'WHITE'|'BLACK',pointId:string)=>request<string[]>(`/api/access-control-lists/accreditations?${new URLSearchParams({clientId,listType,pointId})}`),
  accessControlTemplate:(clientId:string,listType:'WHITE'|'BLACK',pointId:string)=>binaryRequest(`/api/access-control-lists/template?${new URLSearchParams({clientId,listType,pointId})}`),
  accessControlImport:(clientId:string,listType:'WHITE'|'BLACK',pointId:string,file:File,photos:File[])=>{
    const form=new FormData();form.append('clientId',clientId);form.append('listType',listType);form.append('pointId',pointId);form.append('file',file,file.name);
    photos.forEach(photo=>form.append('photos',photo,photo.name));
    return multipartRequest<{imported:number}>('/api/access-control-lists/import',form);
  },
  accessControlQrPdf:(clientId:string,pointId:string,filters:Record<string,string>={})=>binaryRequest(`/api/access-control-lists/qr/pdf?${new URLSearchParams({clientId,pointId,...Object.fromEntries(Object.entries(filters).filter(([,v])=>v))})}`),
  accessControlPoints:(clientId:string)=>request<any[]>(`/api/access-control-lists/points?clientId=${encodeURIComponent(clientId)}`),
  createAccessControlEntry:(body:any)=>request<any>('/api/access-control-lists',{method:'POST',body:JSON.stringify(body)}),
  updateAccessControlEntry:(id:string,body:any)=>request<any>(`/api/access-control-lists/${encodeURIComponent(id)}`,{method:'PUT',body:JSON.stringify(body)}),
  revokeAccessControlPoint:(id:string,pointId:string,reason:string)=>request<any>(`/api/access-control-lists/${encodeURIComponent(id)}/points/${encodeURIComponent(pointId)}/revoke`,{method:'POST',body:JSON.stringify({reason})}),
  regenerateAccessControlQr:(id:string)=>request<any>(`/api/access-control-lists/${encodeURIComponent(id)}/qr/regenerate`,{method:'POST'}),
  revokeAccessControlQr:(id:string)=>request<any>(`/api/access-control-lists/${encodeURIComponent(id)}/qr`,{method:'DELETE'}),
  accessControlQr:(id:string)=>binaryRequest(`/api/access-control-lists/${encodeURIComponent(id)}/qr`),
  accessControlPhoto:(id:string)=>binaryRequest(`/api/access-control-lists/${encodeURIComponent(id)}/photo`),
 createBitacoraProtocol:(body:any)=>request<any>('/api/bitacora/protocols',{method:'POST',body:JSON.stringify(body)}),
 saveBitacoraProtocol:(protocolId:string,body:any)=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}`,{method:'PUT',body:JSON.stringify(body)}),
 bitacoraProtocolScope:(protocolId:string,applicablePostIds:string[])=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/scope`,{method:'PUT',body:JSON.stringify({applicablePostIds})}),
 publishBitacoraProtocol:(protocolId:string)=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/publish`,{method:'POST'}),
 activateBitacoraProtocol:(protocolId:string)=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/activate`,{method:'POST'}),
 deactivateBitacoraProtocol:(protocolId:string)=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/deactivate`,{method:'POST'}),
 createBitacoraAccreditation:(protocolId:string,body:any)=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/accreditations`,{method:'POST',body:JSON.stringify(body)}),
 saveBitacoraAccreditation:(accreditationId:string,body:any)=>request<any>(`/api/bitacora/accreditations/${encodeURIComponent(accreditationId)}`,{method:'PUT',body:JSON.stringify(body)}),
 deleteBitacoraAccreditation:(accreditationId:string)=>request<void>(`/api/bitacora/accreditations/${encodeURIComponent(accreditationId)}`,{method:'DELETE'}),
 createBitacoraField:(accreditationId:string,body:any)=>request<any>(`/api/bitacora/accreditations/${encodeURIComponent(accreditationId)}/fields`,{method:'POST',body:JSON.stringify(body)}),
 saveBitacoraField:(fieldId:string,body:any)=>request<any>(`/api/bitacora/fields/${encodeURIComponent(fieldId)}`,{method:'PUT',body:JSON.stringify(body)}),
 deleteBitacoraField:(fieldId:string)=>request<void>(`/api/bitacora/fields/${encodeURIComponent(fieldId)}`,{method:'DELETE'}),
 bitacoraStandardImage:(fieldId:string,imageId:string)=>binaryRequest(`/api/bitacora/fields/${encodeURIComponent(fieldId)}/standard-images/${encodeURIComponent(imageId)}`),
 uploadBitacoraStandardImage:(fieldId:string,file:File)=>bitacoraImageUpload(fieldId,file),
 deleteBitacoraStandardImage:(fieldId:string,imageId:string)=>request<any>(`/api/bitacora/fields/${encodeURIComponent(fieldId)}/standard-images/${encodeURIComponent(imageId)}`,{method:'DELETE'}),
 bitacoraProtocolHistory:(protocolId:string)=>request<any[]>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/history`),
 bitacoraProtocolExports:(protocolId:string)=>request<any[]>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/exports`),
 bitacoraProtocolLibrary:(postId:string)=>request<any[]>(`/api/bitacora/protocol-library?postId=${encodeURIComponent(postId)}`),
 importBitacoraProtocol:(exportId:string,postId:string)=>request<any>(`/api/bitacora/protocol-library/${encodeURIComponent(exportId)}/import`,{method:'POST',body:JSON.stringify({postId})}),
 exportBitacoraProtocol:(protocolId:string,scope:'COMPANY'|'COUNTRY')=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/exports`,{method:'POST',body:JSON.stringify({scope})}),
 forkBitacoraProtocol:(protocolId:string)=>request<any>(`/api/bitacora/protocols/${encodeURIComponent(protocolId)}/fork`,{method:'POST'}),
 protocolLibrary:(module:'patrols'|'consignments',postId:string)=>request<any[]>(`/api/${module}/protocol-library?postId=${encodeURIComponent(postId)}`),
 protocolLibraryExports:(module:'patrols'|'consignments',protocolId:string)=>request<any[]>(`/api/${module}/protocols/${encodeURIComponent(protocolId)}/exports`),
 exportLibraryProtocol:(module:'patrols'|'consignments',protocolId:string,scope:'COMPANY'|'COUNTRY')=>request<any>(`/api/${module}/protocols/${encodeURIComponent(protocolId)}/exports`,{method:'POST',body:JSON.stringify({scope})}),
 importLibraryProtocol:(module:'patrols'|'consignments',exportId:string,postId:string)=>request<any>(`/api/${module}/protocol-library/${encodeURIComponent(exportId)}/import`,{method:'POST',body:JSON.stringify({postId})}),

 patrolProtocols:(pointId:string)=>request<any[]>(`/api/patrols/protocols?pointId=${encodeURIComponent(pointId)}`),
 createPatrolProtocol:(body:any)=>request<any>('/api/patrols/protocols',{method:'POST',body:JSON.stringify(body)}),
 savePatrolProtocol:(protocolId:string,body:any)=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}`,{method:'PUT',body:JSON.stringify(body)}),
 patrolProtocolScope:(protocolId:string,applicablePostIds:string[])=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/scope`,{method:'PUT',body:JSON.stringify({applicablePostIds})}),
 forkPatrolProtocol:(protocolId:string)=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/fork`,{method:'POST'}),
 publishPatrolProtocol:(protocolId:string)=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/publish`,{method:'POST'}),
 activatePatrolProtocol:(protocolId:string)=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/activate`,{method:'POST'}),
 deactivatePatrolProtocol:(protocolId:string)=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/deactivate`,{method:'POST'}),
 patrolProtocolHistory:(protocolId:string)=>request<any[]>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/history`),
 createPatrol:(protocolId:string,body:any)=>request<any>(`/api/patrols/protocols/${encodeURIComponent(protocolId)}/patrols`,{method:'POST',body:JSON.stringify(body)}),
 duplicatePatrol:(patrolId:string,body:{windowStart:string;windowEnd:string})=>request<any>(`/api/patrols/patrols/${encodeURIComponent(patrolId)}/duplicate`,{method:'POST',body:JSON.stringify(body)}),
 savePatrol:(patrolId:string,body:any)=>request<any>(`/api/patrols/patrols/${encodeURIComponent(patrolId)}`,{method:'PUT',body:JSON.stringify(body)}),
 deletePatrol:(patrolId:string)=>request<void>(`/api/patrols/patrols/${encodeURIComponent(patrolId)}`,{method:'DELETE'}),
 createPatrolCheckpoint:(patrolId:string,body:any)=>request<any>(`/api/patrols/patrols/${encodeURIComponent(patrolId)}/checkpoints`,{method:'POST',body:JSON.stringify(body)}),
 savePatrolCheckpoint:(checkpointId:string,body:any)=>request<any>(`/api/patrols/checkpoints/${encodeURIComponent(checkpointId)}`,{method:'PUT',body:JSON.stringify(body)}),
 savePatrolCheckpointRules:(checkpointId:string,body:any)=>request<any>(`/api/patrols/checkpoints/${encodeURIComponent(checkpointId)}/rules`,{method:'PUT',body:JSON.stringify(body)}),
 deletePatrolCheckpoint:(checkpointId:string)=>request<void>(`/api/patrols/checkpoints/${encodeURIComponent(checkpointId)}`,{method:'DELETE'}),
 patrolStandardImage:(checkpointId:string,imageId:string)=>binaryRequest(`/api/patrols/checkpoints/${encodeURIComponent(checkpointId)}/standard-images/${encodeURIComponent(imageId)}`),
 uploadPatrolStandardImage:(checkpointId:string,file:File)=>patrolImageUpload(checkpointId,file),
 deletePatrolStandardImage:(checkpointId:string,imageId:string)=>request<any>(`/api/patrols/checkpoints/${encodeURIComponent(checkpointId)}/standard-images/${encodeURIComponent(imageId)}`,{method:'DELETE'}),

 postConfigurations:(pointId:string)=>request<any[]>(`/api/post-configurations?pointId=${encodeURIComponent(pointId)}`),
 /** Configuración → radio GPS predeterminado de la instancia (m). */
 evidenceLocationSettings:()=>request<{defaultRadiusM:number;systemRadiusM:number;configured:boolean;updatedBy:string|null;updatedAt:string|null;canEdit:boolean;minRadiusM:number;maxRadiusM:number}>('/api/settings/evidence-location'),
 saveEvidenceLocationSettings:(defaultRadiusM:number)=>request<any>('/api/settings/evidence-location',{method:'PUT',body:JSON.stringify({defaultRadiusM})}),
 savePostConfiguration:(postId:string,body:any)=>request<any>(`/api/post-configurations/${encodeURIComponent(postId)}`,{method:'PUT',body:JSON.stringify(body)}),
 postStandardImage:(postId:string,imageId:string)=>binaryRequest(`/api/post-configurations/${encodeURIComponent(postId)}/standard-image/${encodeURIComponent(imageId)}`),
 postStandardImages:(postId:string)=>request<{id:string;position:number;originalName:string;contentType:string;title:string|null;detail:string|null}[]>(`/api/post-configurations/${encodeURIComponent(postId)}/standard-images`),
 updatePostStandardImageMetadata:(postId:string,imageId:string,body:{title:string;detail:string})=>request<{id:string;position:number;originalName:string;contentType:string;title:string;detail:string}>(`/api/post-configurations/${encodeURIComponent(postId)}/standard-image/${encodeURIComponent(imageId)}/metadata`,{method:'PUT',body:JSON.stringify(body)}),
 postVisualRule:(postId:string)=>request<{thresholdValue:number|null;referenceImageCount:number|null;effectiveReferenceImageCount:number;savedImageCount:number;historicalPresentationMonths:number|null;updatedBy:string|null;updatedAt:string|null}>(`/api/post-configurations/${encodeURIComponent(postId)}/visual-rule`),
 savePostVisualRule:(postId:string,body:{thresholdValue:number|null;referenceImageCount:number|null;historicalPresentationMonths:number|null})=>request<any>(`/api/post-configurations/${encodeURIComponent(postId)}/visual-rule`,{method:'PUT',body:JSON.stringify(body)}),
 postVisualRuleHistory:(postId:string)=>request<{thresholdValue:number|null;referenceImageCount:number|null;historicalPresentationMonths:number|null;legacyHistoricalPresentation:string|null;changedBy:string;changedAt:string}[]>(`/api/post-configurations/${encodeURIComponent(postId)}/visual-rule/history`),
 uploadPostStandardImage:postImageUpload,
 deletePostStandardImage:(postId:string,imageId:string)=>request<void>(`/api/post-configurations/${encodeURIComponent(postId)}/standard-image/${encodeURIComponent(imageId)}`,{method:'DELETE'}),
 points:(serviceId:string)=>request<any[]>(`/api/services/${serviceId}/points`),
 posts:(pointId:string)=>request<any[]>(`/api/posts?pointId=${encodeURIComponent(pointId)}`),
 consignmentProtocols:(pointId:string)=>request<any[]>(`/api/consignments/protocols?pointId=${encodeURIComponent(pointId)}`),
 currentConsignmentProtocol:(pointId:string)=>request<any|null>(`/api/consignments/protocols/current?pointId=${encodeURIComponent(pointId)}`),
 createConsignmentProtocol:(body:any)=>request<any>('/api/consignments/protocols',{method:'POST',body:JSON.stringify(body)}),
 saveConsignmentProtocol:(protocolId:string,body:any)=>request<any>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}`,{method:'PUT',body:JSON.stringify(body)}),
 forkConsignmentProtocol:(protocolId:string)=>request<any>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}/fork`,{method:'POST'}),
 publishConsignmentProtocol:(protocolId:string)=>request<any>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}/publish`,{method:'POST'}),
 activateConsignmentProtocol:(protocolId:string)=>request<any>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}/activate`,{method:'POST'}),
 deactivateConsignmentProtocol:(protocolId:string)=>request<any>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}/deactivate`,{method:'POST'}),
 consignmentProtocolHistory:(protocolId:string)=>request<any[]>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}/history`),
 createConsignment:(protocolId:string,body:any)=>request<any>(`/api/consignments/protocols/${encodeURIComponent(protocolId)}/items`,{method:'POST',body:JSON.stringify(body)}),
 saveConsignment:(itemId:string,body:any)=>request<any>(`/api/consignments/items/${encodeURIComponent(itemId)}`,{method:'PUT',body:JSON.stringify(body)}),
 deleteConsignment:(itemId:string)=>request<void>(`/api/consignments/items/${encodeURIComponent(itemId)}`,{method:'DELETE'}),
 createConsignmentEvidence:(itemId:string,body:any)=>request<any>(`/api/consignments/items/${encodeURIComponent(itemId)}/evidences`,{method:'POST',body:JSON.stringify(body)}),
 saveConsignmentEvidence:(evidenceId:string,body:any)=>request<any>(`/api/consignments/evidences/${encodeURIComponent(evidenceId)}`,{method:'PUT',body:JSON.stringify(body)}),
 deleteConsignmentEvidence:(evidenceId:string)=>request<void>(`/api/consignments/evidences/${encodeURIComponent(evidenceId)}`,{method:'DELETE'}),
 consignmentStandardImage:(evidenceId:string,imageId:string)=>binaryRequest(`/api/consignments/evidences/${encodeURIComponent(evidenceId)}/standard-images/${encodeURIComponent(imageId)}`),
 uploadConsignmentStandardImage:(evidenceId:string,file:File)=>consignmentImageUpload(evidenceId,file),
 deleteConsignmentStandardImage:(evidenceId:string,imageId:string)=>request<any>(`/api/consignments/evidences/${encodeURIComponent(evidenceId)}/standard-images/${encodeURIComponent(imageId)}`,{method:'DELETE'}),
 consignments:(pointId:string)=>request<any[]>(`/api/consignments?pointId=${encodeURIComponent(pointId)}`),
  consignmentReviewRequests:(status='PENDING')=>request<any[]>(`/api/v1/operator/consignment-review-requests?status=${encodeURIComponent(status)}`),
  completedConsignments:(dateFrom:string,dateTo:string)=>request<any[]>(`/api/consignments/compliances?${new URLSearchParams({dateFrom,dateTo})}`),
  consignmentExecutions:(filters:Record<string,string>,page:number,size:number)=>request<{items:any[];total:number;page:number;size:number}>(`/api/consignments/executions?${new URLSearchParams({...filters,page:String(page),size:String(size)})}`),
  consignmentExecutionsExport:(filters:Record<string,string>,offset:number,limit:number)=>request<any[]>(`/api/consignments/executions/export?${new URLSearchParams({...filters,offset:String(offset),limit:String(limit)})}`),
  consignmentExecutionsCard:(card:string,filters:Record<string,string>,page:number,size:number)=>request<{items:any[];total:number;page:number;size:number}>(`/api/consignments/executions/card/${encodeURIComponent(card)}?${new URLSearchParams({...filters,page:String(page),size:String(size)})}`),
  consignmentExecutionsSummary:(filters:Record<string,string>)=>request<any>(`/api/consignments/executions/summary?${new URLSearchParams(filters)}`),
  consignmentExecution:(id:string)=>request<any>(`/api/consignments/executions/item/${encodeURIComponent(id)}`),
  approveConsignmentReview:(requestId:string,body:any)=>request<any>(`/api/consignment-review-requests/${encodeURIComponent(requestId)}/approve`,{method:'POST',body:JSON.stringify(body)}),
  discardConsignmentReview:(requestId:string,reason:string)=>request<any>(`/api/consignment-review-requests/${encodeURIComponent(requestId)}/discard`,{method:'POST',body:JSON.stringify({reason})}),
  patrolExecutions:()=>request<any[]>('/api/v1/operator/patrol-executions'),
 logbookPage:(params:Record<string,string|number>)=>request<{items:any[];total:number;people:number;vehicles:number;containers:number;lastAt:string|null}>(`/api/logbook/records/page?${new URLSearchParams(Object.entries(params).map(([k,v])=>[k,String(v)]))}`),
 logbookCatalog:()=>request<{company:string;client:string;city:string;point:string}[]>('/api/logbook/records/catalog'),
 logbookRecords:(dateFrom?:string,dateTo?:string)=>request<any[]>(`/api/v1/operator/logbook-records${dateFrom||dateTo?`?${new URLSearchParams({...(dateFrom?{dateFrom}:{}),...(dateTo?{dateTo}:{})})}`:''}`),
 reliefs:(limit=100)=>request<any[]>(`/api/v1/operator/reliefs?limit=${limit}`),
 postClosures:(limit=100,dateFrom?:string,dateTo?:string)=>request<any[]>(`/api/v1/operator/post-closures?${new URLSearchParams({limit:String(limit),...(dateFrom?{dateFrom}:{}),...(dateTo?{dateTo}:{})})}`),
 consignmentReliefs:(limit=100,dateFrom?:string,dateTo?:string)=>request<any[]>(`/api/consignments/executions/reliefs?${new URLSearchParams({limit:String(limit),...(dateFrom?{dateFrom}:{}),...(dateTo?{dateTo}:{})})}`),
 consignmentRelief:(id:string)=>request<any>(`/api/consignments/executions/reliefs/${encodeURIComponent(id)}`),
 currentRegesep:(pointId:string)=>request<any>(`/api/points/${pointId}/regesep/current`),
 humanResources:(params:URLSearchParams)=>request<HrReport>(`/api/human-resources?${params}`),
 humanResourceDetail:(id:string,weekStart:string)=>request<HrDetail>(`/api/human-resources/${encodeURIComponent(id)}?${new URLSearchParams({weekStart})}`),
 assignmentCompanies:()=>request<any[]>('/api/assignments/companies'),
 utilization:(params:URLSearchParams)=>request<any>(`/api/operations/utilization?${params}`),
 assignmentReliefDone:(companyId:string,weekStart:string)=>request<string[]>(`/api/assignments/relief-done?companyId=${encodeURIComponent(companyId)}&weekStart=${weekStart}`),
 assignmentWeek:(companyId:string,weekStart:string,pointId?:string)=>request<any>(`/api/assignments/week?companyId=${encodeURIComponent(companyId)}&weekStart=${weekStart}${pointId?`&pointId=${encodeURIComponent(pointId)}`:''}`),
 assignmentPersonnel:(companyId:string,weekStart:string,q='',role='',availability='',page=0,size=50,sort='PERSON',direction='ASC')=>request<any>(`/api/assignments/personnel?companyId=${encodeURIComponent(companyId)}&weekStart=${weekStart}&q=${encodeURIComponent(q)}&role=${encodeURIComponent(role)}&availability=${encodeURIComponent(availability)}&page=${page}&size=${size}&sort=${encodeURIComponent(sort)}&direction=${encodeURIComponent(direction)}`),
 assignmentPersonnelRoles:(companyId:string)=>request<any[]>(`/api/assignments/personnel-roles?companyId=${encodeURIComponent(companyId)}`),
 assignmentEmployee:(employeeId:string,weekStart:string,companyId:string)=>request<any>(`/api/assignments/employees/${encodeURIComponent(employeeId)}?weekStart=${weekStart}&companyId=${encodeURIComponent(companyId)}`),
 assignmentEmployeePhoto:(employeeId:string)=>binaryRequest(`/api/assignments/employees/${encodeURIComponent(employeeId)}/photo`),
 transferReasons:()=>request<any[]>('/api/assignments/transfer-reasons'),
 transferDestinations:(originCompanyId:string)=>request<any[]>(`/api/assignments/transfer-destinations?originCompanyId=${encodeURIComponent(originCompanyId)}`),
 createCompanyTransfer:(body:any)=>request<any>('/api/assignments/transfers',{method:'POST',body:JSON.stringify(body)}),
 acceptCompanyTransfer:(transferId:string,note='')=>request<any>(`/api/assignments/transfers/${encodeURIComponent(transferId)}/accept`,{method:'POST',body:JSON.stringify({note})}),
 rejectCompanyTransfer:(transferId:string,note='')=>request<any>(`/api/assignments/transfers/${encodeURIComponent(transferId)}/reject`,{method:'POST',body:JSON.stringify({note})}),
 cancelCompanyTransfer:(transferId:string,note='')=>request<any>(`/api/assignments/transfers/${encodeURIComponent(transferId)}/cancel`,{method:'POST',body:JSON.stringify({note})}),
 companyTransferHistory:(employeeId:string)=>request<any[]>(`/api/assignments/transfers/employee/${encodeURIComponent(employeeId)}`),
 assignmentEvaluate:(planId:string,employeeId:string)=>request<any[]>(`/api/assignments/evaluate?planId=${encodeURIComponent(planId)}&employeeId=${encodeURIComponent(employeeId)}`),
 assignmentAssign:(body:any)=>request<any>('/api/assignments/assign',{method:'POST',body:JSON.stringify(body)}),
 assignmentRemove:(assignmentId:string)=>request<void>(`/api/assignments/${encodeURIComponent(assignmentId)}`,{method:'DELETE'}),
 assignmentBatch:(operations:any[])=>request<{results:{ok:boolean;status:number;assignment?:any;error?:any}[]}>('/api/assignments/batch',{method:'POST',body:JSON.stringify({operations})}),
 assignmentSaveDraft:(planId:string)=>request<any>(`/api/assignments/plans/${encodeURIComponent(planId)}/save-draft`,{method:'POST'}),
 assignmentProject:(planId:string)=>request<AssignmentProjectionResult>(`/api/assignments/plans/${encodeURIComponent(planId)}/project`,{method:'POST'}),
 assignmentPublishHorizon:(planId:string)=>request<AssignmentHorizonPublishResult>(`/api/assignments/plans/${encodeURIComponent(planId)}/publish-horizon`,{method:'POST'}),
 assignmentPublish:(planId:string)=>request<any>(`/api/assignments/plans/${encodeURIComponent(planId)}/publish`,{method:'POST'}),
 assignmentOpenRevision:(planId:string)=>request<any>(`/api/assignments/plans/${encodeURIComponent(planId)}/revision`,{method:'POST'}),
 assignmentDiscardRevision:(planId:string)=>request<any>(`/api/assignments/plans/${encodeURIComponent(planId)}/revision`,{method:'DELETE'}),
 assignmentPublications:(planId:string)=>request<any[]>(`/api/assignments/plans/${encodeURIComponent(planId)}/publications`),
 assignmentPublication:(planId:string,version:number)=>request<any>(`/api/assignments/plans/${encodeURIComponent(planId)}/publications/${version}`),
 assignmentCompatibility:(assignmentId:string)=>request<any>(`/api/assignments/compatibility/${encodeURIComponent(assignmentId)}`),
 assignmentPostDetails:(postId:string)=>request<any>(`/api/assignments/posts/${encodeURIComponent(postId)}/details`),
 assignmentCoverage:(weekStart:string,companyId='',clientId='')=>request<any>(`/api/assignments/coverage?${new URLSearchParams({weekStart,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardPointLocations:()=>request<any[]>('/api/dashboard/point-locations'),
 dashboardOperationalCoverage:(weekStart:string,companyId='',clientId='',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/operational-coverage?${new URLSearchParams({weekStart,...selection,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardMetrics:(weekStart:string,companyId='',clientId='',period?:'7d'|'30d'|'6m',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/metrics?${new URLSearchParams({weekStart,...selection,...(period?{period}:{}),...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardLateReliefHistogram:(weekStart:string,companyId='',clientId='',period?:'7d'|'30d'|'6m',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/late-relief-histogram?${new URLSearchParams({weekStart,...selection,...(period?{period}:{}),...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
  dashboardHumanFactor:(weekStart:string,companyId='',clientId='',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/human-factor?${new URLSearchParams({weekStart,...selection,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
  dashboardHumanFactorTable:(companyId='')=>request<FactorTableReport>(`/api/dashboard/human-factor/table?${new URLSearchParams(companyId?{companyId}:{})}`),
  dashboardPersonnelRotation:(weekStart:string,companyId='',clientId='',period?:'7d'|'30d'|'6m',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/personnel-rotation?${new URLSearchParams({weekStart,...selection,...(period?{period}:{}),...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardSuitability:(weekStart:string,companyId='',clientId='',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/suitability?${new URLSearchParams({weekStart,...selection,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardConsignmentCompliance:(weekStart:string,companyId='',clientId='',period?:'7d'|'30d'|'6m',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/consignment-compliance?${new URLSearchParams({weekStart,...selection,...(period?{period}:{}),...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardSupervisionRouteCompliance:(weekStart:string,companyId='',clientId='',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/supervision-route-compliance?${new URLSearchParams({weekStart,...selection,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardConfirmedAbsences:(weekStart:string,companyId='',clientId='',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/confirmed-absences?${new URLSearchParams({weekStart,...selection,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardMissedReliefs:(weekStart:string,companyId='',clientId='')=>request<any>(`/api/dashboard/missed-reliefs?${new URLSearchParams({weekStart,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardCriticalIncidents:(weekStart:string,companyId='',clientId='',selection?:DashboardTimeSelection)=>request<any>(`/api/dashboard/critical-incidents?${new URLSearchParams({weekStart,...selection,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),
 dashboardRiskTrend:(weekStart:string,companyId='',clientId='',period:'7d'|'30d'|'6m'='30d')=>request<any>(`/api/dashboard/operational-risk-trend?${new URLSearchParams({weekStart,period,...(companyId?{companyId}:{}),...(clientId?{clientId}:{})})}`),

 coordinationCompanies:()=>request<any[]>('/api/coordination/companies'),
 coordinationPosts:(companyId:string)=>request<any[]>(`/api/coordination/posts?companyId=${encodeURIComponent(companyId)}`),
 createCoordinationPost:(body:any)=>request<any>('/api/coordination/posts',{method:'POST',body:JSON.stringify(body)}),
 saveCoordinationPost:(postId:string,body:any)=>request<any>(`/api/coordination/posts/${encodeURIComponent(postId)}`,{method:'PUT',body:JSON.stringify(body)}),
 coordinationPoints:(companyId:string)=>request<any[]>(`/api/coordination/points?companyId=${encodeURIComponent(companyId)}`),
 coordinationCoverage:(companyId:string)=>request<any>(`/api/coordination/coverage?companyId=${encodeURIComponent(companyId)}`),
 coordinationRouteForPost:(postId:string)=>request<any|null>(`/api/coordination/posts/${encodeURIComponent(postId)}/route`),
 createCoordinationRoute:(postId:string,body:any)=>request<any>(`/api/coordination/posts/${encodeURIComponent(postId)}/route`,{method:'POST',body:JSON.stringify(body)}),
 saveCoordinationRoute:(routeId:string,body:any)=>request<any>(`/api/coordination/routes/${encodeURIComponent(routeId)}`,{method:'PUT',body:JSON.stringify(body)}),
 forkCoordinationRoute:(routeId:string)=>request<any>(`/api/coordination/routes/${encodeURIComponent(routeId)}/fork`,{method:'POST'}),
 publishCoordinationRoute:(routeId:string)=>request<any>(`/api/coordination/routes/${encodeURIComponent(routeId)}/publish`,{method:'POST'}),
 coordinationRouteHistory:(routeId:string)=>request<any[]>(`/api/coordination/routes/${encodeURIComponent(routeId)}/history`),
 coordinationRoutePreview:(routeId:string)=>request<any>(`/api/coordination/routes/${encodeURIComponent(routeId)}/preview`),
 territory:()=>request<any>('/api/territory'),
 territoryAdmin:()=>request<any>('/api/territory/admin'),
 territoryMap:()=>request<any>('/api/territory/map'),
 territoryResponsibles:()=>request<any[]>('/api/territory/responsibles'),
 territoryAudit:(entityType:string,entityId:string)=>request<any[]>(`/api/territory/audit?entityType=${encodeURIComponent(entityType)}&entityId=${encodeURIComponent(entityId)}`),
 createZone:(body:any)=>request<any>('/api/territory/zones',{method:'POST',body:JSON.stringify(body)}),
 updateZone:(id:string,body:any)=>request<any>(`/api/territory/zones/${encodeURIComponent(id)}`,{method:'PUT',body:JSON.stringify(body)}),
 deleteZone:(id:string)=>request<void>(`/api/territory/zones/${encodeURIComponent(id)}`,{method:'DELETE'}),
 createRegion:(body:any)=>request<any>('/api/territory/regions',{method:'POST',body:JSON.stringify(body)}),
 updateRegion:(id:string,body:any)=>request<any>(`/api/territory/regions/${encodeURIComponent(id)}`,{method:'PUT',body:JSON.stringify(body)}),
 deleteRegion:(id:string)=>request<void>(`/api/territory/regions/${encodeURIComponent(id)}`,{method:'DELETE'}),
 assignCompanyRegion:(companyId:string,regionId:string)=>request<any>(`/api/territory/companies/${encodeURIComponent(companyId)}/region/${encodeURIComponent(regionId)}`,{method:'PUT'}),
};
