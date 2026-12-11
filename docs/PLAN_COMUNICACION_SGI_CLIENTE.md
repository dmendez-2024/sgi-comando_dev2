# Plan de implementación: módulo Comunicación en SGI Cliente (CCC)

> Documento para un agente de IA que va a implementar el trabajo. Léelo completo antes de tocar código.
> Fecha: 2026-12-01 · Autor del plan: análisis sobre `sgi-comando_dev` (rama `robertoSgiComandoDev`) y `SGI-CLIENT-JT/repo` (rama `roberto-dev`).

## 0. Objetivo y reglas de oro

SGI Cliente (SGI: Client Command Center, "CCC") debe tener la **misma funcionalidad de Comunicación** que hoy tiene la web de SGI Comando (pantalla "Comunicación": enviar mensajes a agentes y supervisores, bandeja de conversaciones, chat 1:1, adjuntos, KPIs, cierre de conversación, lectura).

Reglas que no se negocian:

1. **SGI Comando es el System of Record.** Toda la lógica (destinatarios, conversaciones, mensajes, adjuntos, recibos, despacho por socket/push al app Operador) se queda en Comando y se **reutiliza**, no se duplica.
2. **SGI Cliente no guarda nada en su base de datos para este módulo.** Nada de tablas, migraciones Flyway, filas en `audit_event`, `user_preference` ni archivos en disco. Solo puede tener cachés en memoria de vida corta (segundos) y streaming de bytes en tránsito.
3. **Mismo comportamiento que Comando.** Mismas reglas de negocio, límites (500 caracteres, 5 adjuntos, 5 MB imagen / 20 MB archivo, 500 destinatarios), mismos estados y la misma bandeja: un usuario que entra por Comando y por el CCC ve **las mismas conversaciones**.
4. **No romper lo existente.** IF01–IF09 de la Client API y la pantalla Comunicación de Comando deben seguir funcionando igual. Todos los tests actuales deben pasar.

## 1. Contexto que ya está verificado

### 1.1 SGI Comando (`E:\SGI NUEVO\sgi-comando_dev`)

- Módulo: `backend/src/main/java/com/cajamarca/sgi/comando/communication/`. Diseño en `docs/PLAN_COMUNICACION_AGENTES.md` (§4 modelo, §5 auth, §6 endpoints web W01–W16, §7 operador, §8 procesos) y `docs/INTEGRACION_COMUNICACION_WEB.md`.
- API web: `CommunicationResource` en `/api/communication`, `@RolesAllowed` con los 9 roles web (PRESIDENTE, GERENCIA_GENERAL, DIRECTOR_OPERACIONES_LATAM, DIRECTOR_OPERACIONES_NACIONAL, DIRECTOR_NACIONAL, DIRECTOR_ZONAL, JEFE_REGIONAL, COORDINADOR_COMPANIA, ASISTENTE_COORDINACION). Flag `sgi.communication.enabled`.

  | ID | Endpoint | Uso |
  |---|---|---|
  | W01 | `GET /access` | habilitado, canSend, límites, modos permitidos, compañía por defecto |
  | W02 | `GET /filters?companyId` | cascada compañía → cliente → punto → puesto |
  | W03 | `GET /summary` | KPIs (total, enviados, leídos, %, respuestas nuevas, delta) |
  | W04 | `GET /recipients` | agentes/supervisores alcanzables (no paginado) |
  | W05 | `POST /attachments` (multipart, `Idempotency-Key`) | subir adjuntos → `attachmentIds` |
  | W06 | `POST /messages` (`Idempotency-Key`) | envío ALL / FILTER / AGENTS, ONE_WAY / TWO_WAY |
  | W07 | `GET /conversations` | bandeja, cursor keyset |
  | W08 | `GET /conversations/{id}` | cabecera del chat |
  | W09 | `GET /conversations/{id}/messages?before&limit` | timeline |
  | W10 | `POST /conversations/{id}/messages` (`Idempotency-Key`) | responder en el chat |
  | W11 | `POST /conversations/{id}/read` | marcar leídas las respuestas |
  | W12 | `GET /attachments/{id}/content` | binario del adjunto |
  | W13 | `GET /messages/{messageId}` | detalle del envío y estado por destinatario |
  | W14 | `GET /changes?cursor` | "tiempo real" por polling (15 s) |
  | W15 | `POST /conversations/{id}/close` | cerrar conversación |
  | W16 | `GET /employees/{employeeId}/photo` | foto del agente (desde DHO) |

- **Acoplamiento a resolver:** el módulo obtiene al usuario del `SecurityIdentity` de Quarkus:
  - `CommunicationSender.username()` = `identity.getPrincipal().getName()` (correo con IDENT). Es la **llave dueña** de las conversaciones (`communication_conversation.owner_username`).
  - `OperationalScopeService` (`territory/`) calcula `allowedCompanyIds()` desde `identity.getRoles()` y `UserOperationalScope.of(identity, …)`.
  - `canSendOneWay()` mira `sgi.communication.one-way-roles` contra los roles del identity.
- **Client API existente** (`clientapi/`, `docs/CLIENT_API_V1.md`, migración `V202__client_api_access.sql`): 9 GET de solo lectura en `/api/v1/client/*` para el CCC. `ClientApiGuard.run(interfaceId, headers, …, handler)` valida token M2M de IDENT (`aud=SGI_COM`, `program_code=SGI_CCC`, grupo de la interconexión), encabezados `X-Correlation-Id`, `X-Interconnection-Id`, `X-Contract-Version`, `X-Instance-Country-Id`, `X-User-*`; límite 120 req/min por usuario; alcance con `ClientScopeResolver` (persona → `user_operational_scope`); registra todo en `client_api_access`. URLs firmadas: `ClientMediaSigner` + `ClientMediaResource` (`/api/v1/client/media/...`).
- Roles CCC aceptados por la Client API: `PRESIDENCIA`, `DIRECTOR_NACIONAL`, `DIRECTOR_ZONA`, `COORDINADOR_COMPANIA`, `ASISTENTE_OPERACIONES` (`CLIENTE` → 403 hasta fase 2).

### 1.2 SGI Cliente (`E:\SGI NUEVO\SGI-CLIENT-JT\repo`)

- Backend Quarkus 3.39 / Java 25 (`backend/`, paquete `com.cajamarca.sgi.clt`), frontend React 19 + Vite 8 + TS sin router ni librería de UI (`frontend/`).
- Adaptador a Comando: `source/comando/` → `ComandoApi` (REST client, solo `@GET`), `ComandoHeaders`, `ComandoService` (enum IF01…IF09, una interconexión CORE por servicio), `ComandoGateway` (resuelve URL por CORE, token M2M con `IdentM2MTokenProvider`, reintentos en 5xx/429, `translate()` de errores), `ComandoErrorMapper`, `ComandoConfig` (`ccc.comando.*`).
- Usuario final: `auth/CallerFilter` construye `Caller` (subject, personaId, email, roleCode, scope, instanceCountryId…) desde el JWT de IDENT (`aud=SGI_CLT`). Modo `SIMULATED` para UAT (obligatorio, decisión T4).
- Plantilla de proxy sin persistencia: **Consignas · Ejecuciones** (`views/consignas/Consignas.tsx` → `data/loader.ts` → `data/api.ts` → `OperationsResource.consignmentExecutions` → `ComandoSource.executions` → `ComandoGateway.all` → `ComandoApi`).
- Sin tiempo real (decisión D8: polling). Patrón: `views/comando/live/liveState.ts` (`useLivePoll`).
- Sin multipart en ningún lado; nginx con límite por defecto de 1 MB; CSP `connect-src 'self'` + IDENT, `img-src` incluye `CCC_MEDIA_ORIGIN`.
- Contract-first: `mp.openapi.scan.disable=true`; todo endpoint nuevo va a mano en `backend/src/main/resources/META-INF/openapi.yaml` y `docs/API_CATALOG.md`.
- UI: decisión T1 = port 1:1 del mockup 1.14 (`styles/mockup.css`, `ui/primitives.tsx`). Comunicación es UI nueva → ver §7 (pendiente de aprobación).

## 2. Arquitectura objetivo

```
Navegador CCC ──(JWT usuario aud=SGI_CLT)──▶ Backend CCC  /api/v1/communication/*
                                              │  (sin BD; Caller → X-User-*)
                                              │  token M2M IDENT aud=SGI_COM + Idempotency-Key
                                              ▼
                                  SGI Comando  /api/v1/client/communication/*   (NUEVO)
                                              │  ClientApiGuard (+ modo escritura)
                                              │  → CommunicationActor (NUEVO) construido desde ClientRequest
                                              ▼
                                  CommunicationService / Recipients / Attachments / Dispatcher (EXISTENTES)
                                              │
                                              ▼  socket cm-socket + FCM → App Operador (sin cambios)
```

Decisiones de diseño (aplicarlas salvo que el usuario diga lo contrario):

| # | Decisión | Motivo |
|---|---|---|
| D1 | Comando expone **una fachada nueva** `/api/v1/client/communication/*` protegida por `ClientApiGuard`, no se abre `/api/communication` al token M2M. | `/api/communication` depende de un usuario humano autenticado y de `@RolesAllowed`; la Client API ya resuelve M2M + usuario por encabezados + alcance + auditoría. |
| D2 | Se introduce `CommunicationActor` (usuario, persona, nombre, rol, compañías permitidas, canSendOneWay) y el servicio se refactoriza para recibirlo explícitamente. La web de Comando lo construye desde `SecurityIdentity`; la Client API desde `ClientRequest`. | Es la única forma de reutilizar la lógica sin duplicarla. |
| D3 | **Llave dueña = la misma que usa Comando web**: `X-User-Email` en minúsculas si viene, si no `X-User-Subject`. Para el CCC `X-User-Email` pasa a ser **obligatorio** en los servicios de comunicación. | Requisito "misma bandeja desde Comando y desde el CCC". Verificar en `IdentIdentityProvider` que el principal web es el correo (si es `sub`, usar `sub`). |
| D4 | Reintentos: el CCC solo reintenta POST si lleva `Idempotency-Key` y reenvía siempre la misma llave. Comando ya deduplica por `clientRequestId` / `uploadBatchId`. | Evitar envíos dobles. |
| D5 | Tiempo real por **polling** a `/changes` cada 15 s con la pestaña visible (igual que Comando, igual que D8 del CCC). Sin WebSocket. | Coherencia con ambos sistemas. |
| D6 | **Subida** de adjuntos: el CCC hace streaming del multipart a Comando sin escribir a disco (límite de cuerpo configurado). **Descarga** de adjuntos y fotos: Comando devuelve **URL firmada** (`ClientMediaSigner`, nuevos tipos `communication-attachment` y `employee-photo`) que el navegador abre directo, como IF08. | Reutiliza el patrón de medios firmados ya aprobado (T2) y la CSP existente; el CCC no toca bytes de descarga. |
| D7 | Interconexiones nuevas (CORE, "una por servicio"): ver §3.1. | Norma SITC / CORE. |
| D8 | Modo `SIMULATED` del CCC: implementación **en memoria** del módulo (se pierde al reiniciar). | T4 exige UAT simulado; no se permite BD. |

## 3. Trabajo en SGI Comando

### 3.1 Contrato e interconexiones

Proponer 5 interconexiones nuevas (si CORE exige una por endpoint, dividir siguiendo la misma numeración):

| Interconexión | IF | Rutas (`/api/v1/client/communication`) | Equivale a |
|---|---|---|---|
| `SGI_CCC_SGI_COM_0010_v001` | IF10 Consultas | `GET /access`, `/filters`, `/summary`, `/recipients`, `/conversations`, `/conversations/{id}`, `/conversations/{id}/messages`, `/messages/{messageId}`, `/changes` | W01–W04, W07–W09, W13, W14 |
| `SGI_CCC_SGI_COM_0011_v001` | IF11 Envío | `POST /messages`, `POST /conversations/{id}/messages` | W06, W10 |
| `SGI_CCC_SGI_COM_0017_v001` | IF17 Adjuntos | `POST /attachments` (multipart), `GET /attachments/{id}/url` | W05, W12 (firmada) |
| `SGI_CCC_SGI_COM_0018_v001` | IF18 Gestión | `POST /conversations/{id}/read`, `POST /conversations/{id}/close` | W11, W15 |
| `SGI_CCC_SGI_COM_0019_v001` | IF19 Fotos | `GET /employees/{employeeId}/photo-url` | W16 (firmada) |

> **Numeración (2026-12-03).** Adjuntos, Gestión y Fotos estaban reservados como `0012`–`0014`. Esos números pasaron a los incidentes (`0012` catálogo, `0013` creación, `0014` foto, `0015` seguimiento), así que Comunicación pasó a `0016`–`0018`. El 2026-12-10 la `0016` se asignó al monitorista asignado por turno (`GET /api/v1/client/monitor`) y Comunicación pasó a `0017`–`0019`.

Rutas de medios firmados (sin Bearer, las abre el navegador): `GET /api/v1/client/media/communication-attachment/{id}?exp&u&sig` y `GET /api/v1/client/media/employee-photo/{employeeId}?exp&u&sig`, con registros `..._0017_MEDIA` y `..._0019_MEDIA`.

Entregables de contrato:
- `docs/interconnections/SGI_CCC_SGI_COM_0010_v001.openapi.yaml`, `0011` y `0017` … `0019` (OpenAPI 3.1; mismos DTO que W01–W16, mismos nombres de campo; errores con el formato de la Client API `{code,message,correlationId,fields?}`).
- Agregar los IDs a `interconnections/InterconnectionIds.java`, a `backend/src/main/resources/interconnections/sgi-comando-catalog.json` y a `docs/interconnections/SGI_COM_INTERCONNECTION_CATALOG.json`.
- Nuevo CR (p. ej. `docs/change_requests/CR-SGI_COM-0002.md`) que extiende CR-SGI_COM-0001 con escritura. Actualizar `docs/CLIENT_API_V1.md` con una sección "Comunicación (IF10, IF11 e IF17–IF19)" o crear `docs/CLIENT_API_COMMUNICATION_V1.md`.
- Paquete SITC del delta en `sitc/` siguiendo el formato de `sitc/CR_SGI_COM_0001_RC1_SRC/`.

### 3.2 Refactor sin cambio de comportamiento (hacer primero, con tests verdes)

1. Crear `communication/CommunicationActor.java` (record): `username`, `personaId`, `displayName`, `roleLabel`, `roles` (Set), `allowedCompanyIds` (Set<UUID>), `countryWide`, `canSendOneWay`, `origin` (`COMANDO_WEB` | `CCC`).
2. Crear `CommunicationActors` (factoría):
   - `fromIdentity()` → reproduce exactamente lo de hoy (`CommunicationSender` + `OperationalScopeService`).
   - `fromClientRequest(ClientRequest r)` → ver §3.3.
3. Cambiar `CommunicationService`, `CommunicationRecipients`, `CommunicationAttachments`, consultas de bandeja/KPI y el foto-proxy para recibir el actor en vez de leer `SecurityIdentity` / `OperationalScopeService` / `CommunicationSender` directamente. `CommunicationResource` construye el actor con `fromIdentity()` y lo pasa.
4. `requireCompany(id)` pasa a ser `actor.requireCompany(id)` con el mismo mensaje y status (403 en web).
5. Ejecutar todos los tests de comunicación existentes (buscar `*Communication*Test*` en `backend/src/test`) y la suite completa: **deben pasar sin modificarlos**.

### 3.3 Actor desde la Client API

`fromClientRequest(r)`:
- `username` = D3.
- `personaId` = `X-User-Persona-Id` (si viene).
- `displayName`: misma búsqueda que `CommunicationSender` (snapshot por persona, luego por correo); si no hay, el correo.
- **Mapeo de rol** CCC → rol Comando (para `roleLabel`, `countryWide` y `one-way-roles`). Propuesta a confirmar con negocio:

  | `X-User-Role` (CCC) | Rol Comando equivalente |
  |---|---|
  | `PRESIDENCIA` | `PRESIDENTE` |
  | `DIRECTOR_NACIONAL` | `DIRECTOR_NACIONAL` |
  | `DIRECTOR_ZONA` | `DIRECTOR_ZONAL` |
  | `COORDINADOR_COMPANIA` | `COORDINADOR_COMPANIA` |
  | `ASISTENTE_OPERACIONES` | `ASISTENTE_COORDINACION` |
  | `CLIENTE` | — (403 `ROLE_NOT_ENABLED`, igual que hoy) |

  Dejarlo configurable: `sgi.client-api.communication.role-map=PRESIDENCIA:PRESIDENTE,...`.
- `allowedCompanyIds`: reutilizar `ClientScopeResolver` (PRESIDENCIA / DIRECTOR_NACIONAL = todo el país; demás = `user_operational_scope` de la persona). Verificar que da el mismo conjunto que `OperationalScopeService.allowedCompanyIds()` para la misma persona; si difieren, extraer la lógica común a un método que reciba (roles, personaId, tenant) y usarlo desde ambos.
- `canSendOneWay` = rol mapeado ∈ `sgi.communication.one-way-roles`.

### 3.4 Guard en modo escritura

Extender `ClientApiGuard` sin romper IF01–IF09:
- Nuevo método `runWrite(interfaceId, headers, idempotencyKey, …, handler)` o un parámetro: exige `Idempotency-Key` (8–80 `[A-Za-z0-9._:-]`) y que coincida con `clientRequestId` / `uploadBatchId` del cuerpo (misma regla que W05/W06/W10 → 400 si no).
- Para IF10, IF11 e IF17–IF19 exigir `X-User-Email` (D3) → 400 `INVALID_HEADER` si falta.
- Si `sgi.communication.enabled=false` → `503 UNAVAILABLE` (el CCC mostrará "Comunicación no disponible"). W01 equivalente puede responder `enabled:false` como hoy.
- Límite por usuario: el polling (`/changes` cada 15 s) + fotos + bandeja cabe en 120/min, pero añadir `sgi.client-api.communication.rate-limit-per-minute` (por defecto 120, contador separado) para que la comunicación no agote el cupo de IF01–IF09.
- Errores de negocio del módulo con el formato de la Client API: `ONE_WAY_NOT_ALLOWED` (403), `INACTIVE` (409), `READ_ONLY`/`CLOSED` (409), `PAYLOAD_TOO_LARGE` (413), `UNSUPPORTED_MEDIA_TYPE` (415), `CHECKSUM_MISMATCH` (400), `TOO_MANY_RECIPIENTS` (400). Ajeno / fuera de alcance → `404 NOT_FOUND` (como la Client API).
- Cada llamada sigue quedando en `client_api_access` (interfaz, estado, correlación, usuario, recurso). No escribir texto del mensaje en ese registro.

### 3.5 Recurso nuevo

`clientapi/ClientCommunicationResource.java`, `@Path("/api/v1/client/communication")`, `@PermitAll`, cada método: `guard.run(...)` / `guard.runWrite(...)` → `actors.fromClientRequest(r)` → mismo método de `CommunicationService` que usa `CommunicationResource`. Mismos DTO de respuesta (reutilizar los records de `communication/`), mismas validaciones de parámetros (rango de fechas `yyyy-MM-dd` America/Guayaquil o ISO, 7 días por defecto, 366 máx.; `limit` de bandeja 30/100; mensajes 50/100).

Multipart (IF17): aceptar `metadata` + `files` igual que W05; límite de cuerpo `quarkus.http.limits.max-body-size` debe cubrir 5 × 20 MB (+ margen). Las URLs firmadas: `ClientMediaSigner` con tipos nuevos; `ClientMediaResource` valida firma y sirve el binario (adjunto: por `CommunicationAttachments`, verificando que el adjunto pertenece a una conversación del usuario de la huella; foto: proxy a DHO como W16, `private, max-age=300`). TTL: `SGI_CLIENT_API_COMM_MEDIA_URL_TTL` (por defecto `PT5M`).

### 3.6 Origen del envío

Opcional pero recomendado: columna nullable `communication_message.sender_channel` (`COMANDO_WEB` | `CCC`) en una migración `V196__communication_sender_channel.sql` (aditiva) para trazabilidad y KPIs. No cambia el comportamiento. Si se hace, `V196` debe ser el siguiente número libre: confirmar con `ls backend/src/main/resources/db/migration | sort -V | tail`.

### 3.7 Tests en Comando

- `ClientCommunicationHttpTest` (modelo: `clientapi/ClientApiHttpTest`): token sin grupo de IF11 → 401; falta `Idempotency-Key` → 400; `CLIENTE` → 403; enviar ALL/AGENTS; reintento con misma llave no duplica; ONE_WAY con DIRECTOR_ZONA → 403; conversación de otro usuario → 404; **un mensaje enviado por la web aparece en la bandeja de la Client API para el mismo correo y viceversa**; adjunto subido + URL firmada válida / vencida / alterada; `/changes` devuelve la conversación tras una respuesta del agente; flag apagado → 503.
- Tests existentes de comunicación y de la Client API sin cambios y en verde.

## 4. Trabajo en SGI Cliente (backend)

Paquete nuevo `com.cajamarca.sgi.clt.communication` (no meterlo en `OperationalSource`, que está pensado para el snapshot):

1. **`ComandoCommunicationApi`** (REST client Quarkus, `@Path("/api/v1/client/communication")`): un método por ruta de §3.1, con `@BeanParam ComandoHeaders` + `@HeaderParam("Idempotency-Key")` en POST. Multipart: usar `@RestForm` / `Multi`/`InputStream` sin cargar todo en memoria.
2. **`ComandoService`**: agregar `IF10_COM_CONSULTAS`, `IF11_COM_ENVIO`, `IF17_COM_ADJUNTOS`, `IF18_COM_GESTION`, `IF19_COM_FOTOS` (secuencias 10, 11 y 17–19; 12–15 son de incidentes y 16 es el monitorista asignado).
3. **`ComandoGateway`**: reutilizar resolución CORE, token M2M y `translate()`. Añadir `callWrite(...)` que:
   - Reintenta solo si hay `Idempotency-Key` y siempre con la misma llave.
   - No reintenta en 4xx de negocio.
   - Mapea los códigos nuevos: `ONE_WAY_NOT_ALLOWED` → 403 `COMUNICACION_ANONIMO_NO_PERMITIDO`, `INACTIVE` → 409 `AGENTE_INACTIVO`, `CLOSED`/`READ_ONLY` → 409, `PAYLOAD_TOO_LARGE` → 413, `UNSUPPORTED_MEDIA_TYPE` → 415, `CHECKSUM_MISMATCH`/`TOO_MANY_RECIPIENTS`/`INVALID_PARAMETER` → 400 con `fields`. Hoy "otro 4xx → 502 COMANDO_CONTRATO": no aplicar eso a estos códigos.
   - Envía `X-User-Email` siempre (tomado de `Caller.email`); si el `Caller` no tiene correo → 403 `SIN_CORREO` antes de llamar.
4. **`CommunicationPort`** (interfaz) con dos implementaciones elegidas por `ccc.source.mode` (igual que `SourceProducer`):
   - `ComandoCommunication` → gateway.
   - `SimulatedCommunication` → en memoria (`ConcurrentHashMap`), con datos de demo coherentes con `SimulatedSource` (mismas compañías/puntos/agentes), respuestas automáticas de agente con retardo para probar polling. Nada en BD.
5. **`CommunicationResource`** (CCC) en `/api/v1/communication`, mismas rutas que §3.1 sin el prefijo `client`:
   - Sin `@RolesAllowed`; usar `CallerContext` + la misma validación de roles fase 1 que `ComandoSource.requireIdent` (el simulado se permite en modo SIMULATED).
   - POST exigen `Idempotency-Key` (el frontend ya lo envía en todo no-GET, `api.ts:32`) y lo reenvían.
   - `Cache-Control: no-store` en todas las respuestas.
   - Multipart: streaming directo a Comando; validar en el CCC antes de reenviar (número de archivos, tamaños, tipos) para fallar rápido con los mismos límites que devuelva `/access`.
   - Adjuntos / fotos: devolver `{url, expiresAt, contentType}` de Comando (D6). Caché en memoria de URLs hasta 30 s antes de vencer (como `evidenceUrl`).
   - **Prohibido** inyectar `EntityManager`, Panache o escribir `audit_event` desde este paquete. Añadir un test de arquitectura (ArchUnit o un test simple que recorra las clases del paquete) que lo verifique.
6. Configuración `ccc.communication.*` en `application.properties` y `.env.example`: `enabled` (por defecto `false`), `poll-seconds` (15), `max-upload-mb` (105), `url-cache-margin` (PT30S). `quarkus.http.limits.max-body-size` ≥ 105M.
7. Contrato: rutas nuevas en `META-INF/openapi.yaml` y `docs/API_CATALOG.md`; `sitc/contracts/SGI_CCC_SGI_COM_0010_v001.openapi.yaml`, `0011` y `0017`…`0019` (copias de los de Comando); `sitc/COMPONENT_DELTA/architecture.json` con las 5 interconexiones; `docs/INTERCONNECTIONS.md`, `docs/DECISIONS.md` (nueva decisión: el CCC escribe en Comando solo para Comunicación, sin persistencia propia) y `docs/CHANGELOG.md`.
8. Tests (`@QuarkusTest`, modelo `ComandoGatewayTest` con `FakeEcosystem`):
   - Proxy de cada endpoint (encabezados `X-User-*`, `X-Interconnection-Id` correcto por IF, `Idempotency-Key` reenviado).
   - Reintento POST con 503 usa la misma llave; sin llave no reintenta.
   - Mapeo de errores nuevos.
   - Multipart > límite → 413 sin llamar a Comando.
   - Modo SIMULATED: flujo completo enviar → bandeja → chat → respuesta → `/changes`.
   - Test de "sin persistencia" del punto 5.

## 5. Trabajo en SGI Cliente (frontend)

1. **Estado y vista:** agregar `'comunicacion'` a `type View` (`state/store.ts:239`), entrada en `VERT` (`ui/icons.tsx`), en el menú (`views/shell/Shell.tsx`, `nav`), y en el switch `View()`. No exige elegir punto (bloquearlo como las otras vistas sería incorrecto: el filtro lo hace la propia pantalla). Ocultarlo si `/access` responde `enabled:false` o el perfil es `cli`.
2. **API** (`data/api.ts`): funciones tipadas para todas las rutas. Añadir:
   - `multipartRequest()` con `XMLHttpRequest` para progreso, `Authorization` Bearer y `Idempotency-Key` (hoy `request()` siempre serializa JSON).
   - Cálculo de `sha256` con WebCrypto (igual que `communicationApi.ts` de Comando).
3. **Carpeta `views/comunicacion/`** portando la pantalla de Comando, adaptada al CSS del mockup:
   - Referencia de comportamiento: `sgi-comando_dev/frontend/src/pages/Communication.tsx` y `frontend/src/communication/` (`communicationApi.ts`, `ConversationInbox.tsx`, `RecipientsPicker.tsx`, `recipientSelection.ts`, `ChatComposer.tsx`, `ChatAttachment.tsx`, `PersonAvatar.tsx`, `photoCache.ts`).
   - Vistas: bienvenida / redactar (3 pasos: destinatarios "Todos" o "Por filtro" con selección de agentes, modo ONE_WAY/TWO_WAY según `allowedModes`, texto + adjuntos) / chat (cabecera con avatar, turno, estado OPEN/CLOSED, online, botón cerrar; burbujas con etiqueta ANONIMO/BIDIRECCIONAL y estado; "Mensajes anteriores"; compositor).
   - KPIs (summary) + filtros en cascada (filters) + fechas.
   - Con "todas las compañías", un envío por compañía (igual que `sendGroups` en Comando).
   - Al abrir un chat, marcar leído (read).
   - Reintentos idempotentes: guardar `clientRequestId` / `uploadBatchId` en el estado del formulario y reutilizarlos al reintentar.
   - Polling a `/changes` cada `ccc.communication.poll-seconds` solo con `document.visibilityState === 'visible'`, con guarda de "ocupado" (patrón `useLivePoll`).
   - Fotos y adjuntos: pedir la URL firmada al CCC y usarla en `<img>` / enlace de descarga; caché de URLs hasta que venzan; máximo 4 en paralelo (como `photoCache.ts`).
   - Eventos con `data-act` y un `FeatureEvents` registrado en `App.tsx` (convención del CCC). Textos en español fijo.
4. **Badge de no leídos:** contador de respuestas nuevas (`newReplies` de `/changes` o `summary`) en la campana/topbar (`Shell.tsx:216-220`) con acceso directo a la conversación.
5. **Infra frontend:** `frontend/docker/default.conf.template` → `client_max_body_size 105m;` y `proxy_read_timeout` ≥ 120 s en `/api/`. CSP (`security-headers.inc.template`): `img-src` y la descarga ya incluyen `CCC_MEDIA_ORIGIN` (verificar que apunta a la URL pública de medios de Comando).
6. `npm run typecheck` y `npm run build` sin errores.

## 6. Orden de ejecución

1. Comando §3.2 (refactor con actor) → suite completa en verde. **Commit.**
2. Comando §3.1 contrato OpenAPI IF10, IF11 e IF17–IF19 (sirve de fuente para ambos lados).
3. Comando §3.3–§3.5 (+ §3.6 opcional) y §3.7. **Commit.**
4. CCC backend §4 con `FakeEcosystem` contra el contrato. **Commit.**
5. CCC frontend §5, primero contra modo SIMULATED. **Commit.**
6. Prueba integrada local: `docker-compose.ident-core-local.yml` de Comando + `scripts/local/ident-core-local.mjs` del CCC, con IDENT/CORE falsos que emitan el token M2M con los grupos `SGI_CCC_SGI_COM_0010`, `0011` y `0017`…`0019`. Probar con el app Operador (o un cliente de socket) que el agente recibe el mensaje y que su respuesta aparece en el CCC y en Comando web.
7. Documentación y paquetes SITC de ambos lados.

No hacer push ni abrir PR sin que el usuario lo pida. Commits en las ramas actuales (`robertoSgiComandoDev` en Comando, `roberto-dev` en el CCC). Ojo: ambos repos tienen cambios sin commitear del usuario; no los incluyas en tus commits ni los reviertas.

## 7. Dependencias externas y puntos a confirmar con el usuario

Bloqueantes para producción (no para desarrollo local):
- **IDENT:** agregar a la credencial `sgi-ccc-to-sgi-com` los grupos `SGI_CCC_SGI_COM_0010`, `0011` y `0017` a `0019` (del `0012` al `0015` son de incidentes).
- **CORE:** registrar las 5 interconexiones y sus bindings por Instancia País y ambiente (`HOST`, `PORT`, `BASE_PATH`, `AUTH_TYPE=OAUTH2_CLIENT_CREDENTIALS`, `CREDENTIAL_REF` del CCC).
- **CR formal:** CR-SGI_COM-0001 sigue "aprobación pendiente"; esta ampliación (primera escritura del CCC en Comando) necesita su propio CR.

A confirmar antes o durante la implementación:
1. **UI (decisión T1 del CCC):** la pantalla Comunicación no existe en el mockup 1.14. ¿Se aprueba portar el diseño de Comando con el CSS del mockup, o hay que esperar un mockup? Mientras tanto, implementar con primitivas existentes (`ui/primitives.tsx`) y dejarlo detrás de `ccc.communication.enabled=false`.
2. **Mapeo de roles** CCC → Comando de §3.3 (en especial `ASISTENTE_OPERACIONES` → `ASISTENTE_COORDINACION` y quién puede enviar ONE_WAY: hoy solo PRESIDENTE y GERENCIA_GENERAL).
3. **Llave dueña** (D3): confirmar que el principal de la web de Comando es el correo de IDENT para que la bandeja sea compartida.
4. **Número de interconexiones:** 5 agrupadas (propuesta) o una por endpoint (15).
5. **Nombre del programa:** el código usa `SGI_CCC_SGI_COM_*`, pero `sitc/COMPONENT_DELTA/architecture.json` del CCC y su decisión T11 dicen `SGI_CLT_SGI_COM_0001`. Seguir `SGI_CCC` (lo que usa el código y la Client API) y anotar la inconsistencia.
6. **Rol `CLIENTE`** (fase 2, después de diciembre 2026): fuera de alcance. Si se habilita, los clientes **no** deberían mensajear a agentes sin una regla de negocio nueva.

## 8. Criterios de aceptación

- Un usuario PRESIDENCIA / DIRECTOR_ZONA / COORDINADOR_COMPANIA en el CCC puede: ver KPIs, filtrar, elegir destinatarios, enviar TWO_WAY (y ONE_WAY si su rol lo permite) con hasta 5 adjuntos, ver la bandeja, abrir un chat, ver estados SENT/DELIVERED/READ, recibir la respuesta del agente en ≤ 15 s + latencia, responder, marcar leído, cerrar la conversación, ver el detalle de un envío y la foto del agente.
- El mismo usuario ve exactamente las mismas conversaciones en Comando web y en el CCC.
- El agente en el app Operador recibe los mensajes del CCC igual que los de Comando (sin cambios en el app).
- La base del CCC no tiene tablas ni filas nuevas por este módulo (verificable: ninguna migración nueva en el CCC; test de arquitectura en verde).
- Un doble clic / reintento de red no crea envíos ni adjuntos duplicados.
- Toda llamada del CCC queda en `client_api_access` de Comando con la interfaz IF10, IF11 o IF17–IF19.
- Con `sgi.communication.enabled=false` en Comando o `ccc.communication.enabled=false` en el CCC, el menú desaparece / se muestra "Comunicación no disponible" y nada más se rompe.
- Suites de tests de ambos repos en verde; `npm run typecheck` y `npm run build` del CCC sin errores.
