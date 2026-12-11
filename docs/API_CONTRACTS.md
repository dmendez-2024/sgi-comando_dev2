# Contratos API iniciales

Base: `/api`

## Contexto
- `GET /api/context`

## Compañías
- `GET /api/companies?page=0&size=50`
- `POST /api/companies`
- `PUT /api/companies/{id}`
- `GET /api/companies/responsibles?companyId={uuid}` — candidatos activos del país-instancia para Coordinador o Asistente; solo incluye personas con `persona_id` sincronizado. `companyId` valida que la Compañía editada esté dentro del alcance del usuario, pero no filtra por `employee_operational_snapshot.company_id`, pues la autorización efectiva se asigna en `user_operational_scope` al guardar.
- `PUT /api/companies/{id}` admite `coordinatorEmployeeId` y `assistantEmployeeIds` (lista de máximo dos personas). `assistantEmployeeId` se conserva como entrada legada del primer Asistente. El Coordinador es obligatorio cuando el catálogo anterior contiene al menos un Coordinador elegible; los Asistentes son opcionales, deben ser personas diferentes y cada uno recibe una fila propia en `user_operational_scope` con el mismo alias `asistente`, la misma Compañía y distinto `persona_id` para IDENT.
- `responsibleEmployeeId` se conserva como alias legado de `coordinatorEmployeeId` para compatibilidad.

## Operación comercial local/mock
- `GET /api/services`
- `GET /api/services/{serviceId}/points`
- `GET /api/points/{pointId}/posts`

## Operación — Inasistencia efectiva

- `GET /api/operation/points/{pointId}/effective-absence-options?postId={uuid}` — lista exclusivamente las asignaciones publicadas o cerradas cuyo turno está **en curso al momento de la consulta** (`startsAt <= ahora < endsAt`) para el Puesto del Punto. Devuelve `assignmentId`, `shiftId`, `employeeId`, nombre, rol, Puesto y ventana del turno. La persona es siempre el asignado efectivo: `actual_employee_id` cuando exista; de lo contrario, `employee_id`.
- Requiere `postId`; el Punto y el Puesto se validan dentro del alcance de Compañía. Puede usarlo `MONITOR` desde Consola junto con los roles de Operación ya autorizados.
- Si no hay turno o asignación efectiva vigente responde `200 []`; no usa historial, actividad pasada ni turnos futuros como respaldo. `GET /api/operation/points/{pointId}/collaborators` y `coverage-options` se conservan sin cambios.
- Al finalizar una **Inasistencia efectiva**, el backend vuelve a validar que el colaborador seleccionado continúa siendo el efectivo del `shiftId` en curso; de no ser así responde `400` y no aplica la cobertura.

## Consignas

### Listado ligero de relevos para Consignas

- `GET /api/consignments/executions/reliefs?limit=100`: máximo 100 registros, ordenados por recepción descendente, con alcance de compañía aplicado en SQL antes del límite. Devuelve los datos de tabla, contador de fotos y un `event` mínimo (`executedAt`, `unilateral`, `reliefMode`); no devuelve `context`, el payload completo ni `inventoryReport`.
- `GET /api/consignments/executions/reliefs/{id}`: mismo alcance, 404 si no existe o no está autorizado. Devuelve además `context`, `event` completo, `inventoryDeliveryStatus` e `inventoryReport.items`. No descarga fotos; las galerías mantienen sus consultas existentes.
- Lectura para los roles de Comando, incluido Monitor según las compañías de su turno. No cambia la consulta antigua `/api/v1/operator/reliefs` ni los contratos de SGI Operador.
- La pantalla actualiza consignas, patrullas y relevos independientemente al terminar cada petición. Exportar espera a que terminen las tres fuentes para conservar una exportación completa de los resultados cargados.
- `GET /api/consignments?pointId=...`
- `POST /api/consignments`
- `POST /api/consignments/{id}/publish`

## REGESEP
- `GET /api/points/{pointId}/regesep/current`

## Convenciones
- Todos los IDs técnicos son UUID.
- Todos los endpoints operan dentro del `instance_country_id` derivado de identidad/contexto, nunca recibido libremente desde el navegador en producción.
- Listados usan paginación.
- Escrituras que luego disparan otras acciones producen Outbox en la misma transacción.
- Integraciones futuras aceptarán `Idempotency-Key`/`event_id`.

## Asignaciones — UAT v0.2
- `GET /api/assignments/week?companyId=...&weekStart=YYYY-MM-DD&pointId=...` — plan semanal, Turnos Requeridos, Puestos y asignaciones; materializa ocurrencias desde SIC: COM LOCAL.
- `GET /api/assignments/personnel?companyId=...&weekStart=...&q=...&role=...&page=0&size=50` — personal de la Compañía desde SIC: RRHH LOCAL, paginado.
- `GET /api/assignments/employees/{employeeId}?weekStart=...` — detalle operativo, habilidades, indisponibilidades y asignaciones recientes.
- `GET /api/assignments/employees/{employeeId}/photo` — proxy autenticado de la foto de perfil. Valida el alcance territorial, resuelve `personaId`, consulta bajo demanda `SGI_COM_SIC_DHO_0002_v001` mediante CORE y devuelve los bytes de imagen; no persiste la foto en base de datos ni MinIO.
- `POST /api/assignments/assign` — asignar en Borrador; si el Plan está publicado, distingue `Asignación posterior a publicación` cuando el Turno estaba vacío y `Reasignación` cuando reemplaza una asignación existente.
- `DELETE /api/assignments/{assignmentId}` — quitar asignación solo mientras el plan está en Borrador.
- `POST /api/assignments/plans/{planId}/publish` — publicación con snapshot inmutable y Outbox.
- `GET /api/assignments/coverage?weekStart=...` — cobertura actual semanal por Compañía y, cuando existe publicación, métricas de cobertura publicada para comparación histórica.

Regla crítica: IC, compatibilidad de rol y `ID vs TIER` son warnings no bloqueantes. Vacaciones/permisos, estado laboral, Compañía, solapamiento y no auto-relevo son bloqueos de elegibilidad.


## SER v0.7 — Patrullas / Configuración versionada

Base: `/api/patrols`

- `GET /protocols?pointId={uuid}` — lista la versión de trabajo por serie (BORRADOR si existe; en caso contrario VIGENTE/histórica más reciente) para los Puestos del Punto.
- `POST /protocols` — crea una nueva serie en BORRADOR v1.
- `PUT /protocols/{protocolId}` — modifica únicamente BORRADOR.
- `POST /protocols/{protocolId}/fork` — clona snapshot completo a la siguiente versión BORRADOR.
- `POST /protocols/{protocolId}/publish` — valida y publica el snapshot; la versión VIGENTE previa de la misma serie pasa a NO_VIGENTE.
- `GET /protocols/{protocolId}/history` — historial completo de snapshots de la serie.
- `POST /protocols/{protocolId}/patrols` — crea Patrulla en el borrador.
- `POST /patrols/{patrolId}/duplicate` — duplica una Patrulla Programada dentro del mismo borrador, copiando Hitos, reglas y Fotos estándar; el cuerpo solo define la nueva ventana `windowStart`/`windowEnd`.
- `PUT /patrols/{patrolId}` / `DELETE /patrols/{patrolId}` — modifica/elimina Patrulla solo en borrador.
- `POST /patrols/{patrolId}/checkpoints` — crea Hito Cerrado ATS/FIELD/MIXED.
- `PUT /checkpoints/{checkpointId}` / `DELETE /checkpoints/{checkpointId}` — modifica/elimina Hito solo en borrador.
- `PUT /checkpoints/{checkpointId}/rules` — reemplaza reglas configuradas del Hito.
- `POST /checkpoints/{checkpointId}/standard-images` — agrega una Foto estándar (`multipart/form-data`, parte `file`; JPG/PNG/WebP, máx. 5 MB). Hasta **5** por Hito (la 6.ª → 400).
- `GET /checkpoints/{checkpointId}/standard-images/{imageId}` — recupera una Foto estándar.
- `DELETE /checkpoints/{checkpointId}/standard-images/{imageId}` — la retira del borrador y reordena las demás (1..n). Sin fotos estándar, VISINT se apaga.
- El Hito devuelve `standardImages:[{id,position,originalName,contentType}]` y `hasStandardImage`. Ya no existen `evidenceMinCount`/`evidenceMaxCount`: el agente envía **una** foto por Hito.

### Inmutabilidad
Todos los endpoints mutadores validan que el Protocolo padre esté en `BORRADOR`; intentar escribir sobre una versión publicada responde conflicto (HTTP 409).

## SER v0.8 — Consignas
- `GET /api/consignments/protocols?pointId={uuid}` — Protocolos de Consignas por Punto.
- `GET /api/consignments/protocols/current?pointId={uuid}` — Protocolo VIGENTE del Punto.
- `POST /api/consignments/protocols` — crear nueva serie de Protocolo en BORRADOR.
- `PUT /api/consignments/protocols/{id}` — editar metadata del BORRADOR.
- `POST /api/consignments/protocols/{id}/fork` — crear siguiente versión BORRADOR desde snapshot publicado.
- `POST /api/consignments/protocols/{id}/publish` — publicar snapshot; si es la serie vigente, reemplaza su versión activa; si es otra serie queda PUBLICADO/disponible.
- `POST /api/consignments/protocols/{id}/activate` — activar un Protocolo PUBLICADO; solo uno queda VIGENTE por Punto.
- `GET /api/consignments/protocols/{id}/history` — historial de versiones.
- `POST /api/consignments/protocols/{id}/items` — crear Consigna.
- `PUT /api/consignments/items/{id}` — guardar Definición, Alcance, Vigencia, Aplicación, Reglas y ubicación esperada.
- `DELETE /api/consignments/items/{id}` — eliminar Consigna del BORRADOR.
- `POST /api/consignments/items/{id}/evidences` — agregar Evidencia.
- `PUT /api/consignments/evidences/{id}` — editar Evidencia.
- `POST|GET|DELETE /api/consignments/evidences/{id}/standard-image` — gestionar Foto estándar.
- Compatibilidad: `GET /api/consignments?pointId={uuid}` permanece disponible.


## Consola — cobertura por inasistencia efectiva

- `GET /api/operation/points/{pointId}/coverage-options?postId={postId}`: `DIRECTOR_ZONAL` puede recibir `currentShiftAllowed=true` y candidatos del turno en curso, únicamente para Puntos de compañías dentro de su alcance territorial. No adquiere permiso de cobertura de turnos futuros.
- `POST /api/incidents` y `PUT /api/incidents/{id}`: al finalizar una `Inasistencia efectiva`, Dirección Zonal puede aplicar la cobertura del turno en curso, incluido el adelanto cuando corresponda. Se mantienen las validaciones del Punto, Puesto, compañía, plan publicado y disponibilidad del reemplazante. Un Punto fuera del alcance devuelve `403`.

## SER v0.9 — asignación inicial de Servicios
- `GET /api/services/overview` — incluye Servicios asignados dentro del scope y, para roles de Coordinación autorizados, Servicios `PENDING` recibidos desde SIC: COM.
- `GET /api/services/overview/assignment-destinations?pointId=...` — Compañías destino permitidas según rol/ámbito territorial.
- `POST /api/services/overview/points/{pointId}/assign-company` — asigna la Compañía operativa inicial; body `{ companyId, observations }`. Solo Presidencia, Director Nacional, Director Zonal y Jefe Regional.


## SER v0.9.1 — Movimiento operacional de Servicios
### `POST /api/services/overview/points/{pointId}/return-to-coordination`
Roles: `PRESIDENTE`, `DIRECTOR_NACIONAL`, `DIRECTOR_ZONAL`, `JEFE_REGIONAL` según alcance territorial del Punto.

Body:
```json
{ "observations": "opcional" }
```

Efecto: `company_id → NULL`, estado `PENDING`, preserva configuración del Punto, marca asignaciones futuras como `REMOVED`, conserva turnos activos y registra auditoría `RETURN_TO_COORDINATION`.

### `POST /api/services/overview/points/{pointId}/assign-company`
Cuando el Punto proviene de un retiro anterior, la misma operación registra `REASSIGNMENT_FROM_COORDINATION`; no requiere aceptación del Coordinador destino.


## SGI_OPR → SGI_COM · Evidencias del agente por multipart (v1, Fase 1)

Habilitado con `SGI_OPERATOR_RELIEF_UAT_ENABLED=true`. Autenticación: usuario con rol `AGENTE_SEGURIDAD` o `SUPERVISOR_SEGURIDAD` vinculado a un empleado (`operator_employee_binding`).
Flujo en dos pasos: (1) subir las fotos, (2) confirmar la ejecución referenciando los `evidenceId` devueltos. Los errores 400/403/409 de `/api/v1/operator` traen el motivo en texto plano.

### `GET /api/v1/operator/runtime?assignmentId={id}`
Además de `relief`, devuelve `patrols[]`: solo protocolos de Patrullas **publicados y activos** en el Puesto de la asignación.
```json
"patrols":[{"protocolId":"…","protocolCode":"PRO-PAT-0004","protocolVersion":1,"patrolId":"…","code":"PAT-001","name":"…",
  "structureType":"CLOSED","scheduleType":"PROGRAMMED","sequenceType":"STRICT","windowStart":"22:00","windowEnd":"22:45",
  "checkpoints":[{"checkpointId":"…","code":"H01","name":"Portón trasero","description":"…","sortOrder":1,"requiresEvidence":true,
    "maxPhotos":1,"visintEnabled":true,"hasStandardImage":true,"standardImages":[{"id":"…","position":1}],"standardImageVersion":1,"standardImageNotes":"…",
    "latitude":-2.17,"longitude":-79.92,"radiusM":50}]}]
```

### `GET /api/v1/operator/checkpoints/{checkpointId}/standard-images/{imageId}?assignmentId={id}`
Una foto estándar del Hito como guía para el agente (binario de la imagen).

### `POST /api/v1/operator/evidences` — `multipart/form-data`
| Parte | Tipo | Contenido |
|---|---|---|
| `metadata` | texto (JSON) | Metadatos. Se envía como **texto**, nunca como `Blob` con nombre de archivo. |
| `files` | archivo, 1..5 | Cada archivo se llama `<clientEvidenceId>.<ext>`; se empareja con su ítem por nombre. |

Cabecera opcional `Idempotency-Key: <uploadBatchId>`. El cliente **no** fija `Content-Type` (lo pone el navegador/HTTP client con el `boundary`).

```json
{"uploadBatchId":"uuid","eventId":"uuid","assignmentId":"uuid","targetType":"PATROL_CHECKPOINT","targetId":"uuid-del-hito",
 "items":[{"clientEvidenceId":"uuid","capturedAt":"2026-09-29T22:14:03Z","latitude":-2.170998,"longitude":-79.922359,
   "accuracyM":8,"source":"CAMERA","sha256":"<64 hex minúsculas>"}]}
```
Respuesta `200` (un resultado por foto; puede haber éxito parcial):
```json
{"results":[{"clientEvidenceId":"…","evidenceId":"…","status":"STORED","reason":null,"flags":[]},
            {"clientEvidenceId":"…","evidenceId":"…","status":"ALREADY_STORED","reason":null,"flags":["GALLERY"]},
            {"clientEvidenceId":"…","evidenceId":null,"status":"REJECTED","reason":"UNSUPPORTED_FORMAT","flags":[]}]}
```
- `reason`: `FILE_TOO_LARGE` (> 5 MB), `UNSUPPORTED_FORMAT` (no es JPEG/PNG/WebP por contenido), `CHECKSUM_MISMATCH`, `TOO_MANY_PHOTOS` (el Hito ya tiene su foto: se admite **una** por `eventId`).
- `flags`: `GALLERY`, `OUT_OF_RANGE` (fuera de `radiusM` del Hito), `SUSPECTED_REUSE` (el mismo archivo ya se usó en otra ejecución).
- Idempotencia: reenviar el mismo `clientEvidenceId` con el mismo archivo → `ALREADY_STORED`; con otro archivo → `409`.
- Errores: `400` forma inválida o Hito no activo en el Puesto; `403` asignación ajena; `413` petición demasiado grande; `503` almacenamiento no disponible.
- Límites: 5 MB por foto, 5 fotos por petición, 30 MB por petición. Las fotos se guardan en MinIO (`sgi-evidence/evidence/{yyyy}/{MM}/{eventId}/{evidenceId}.{ext}`).
- Para `targetType=INVENTORY_ASSET`, cada resultado exitoso devuelve además `photoUrl`, guardado en `evidence_object.photo_url` como base pública del ambiente más `/api/v1/integration/rrmm/materials/{photoId}/photo` (`photoId` = `evidence_object.id`). Se genera al subir la foto, incluso si todavía no existe el relevo o no se enviará a RRMM. `GET /api/v1/integration/rrmm/materials/{photoId}/photo` sirve únicamente fotos de materiales; otros tipos devuelven 404. La base usa el `SGI_FRONTEND_BASE` del despliegue; los reintentos conservan el UUID y actualizan el prefijo si cambió de ambiente.

### `POST /api/v1/operator/executions` — evento `PATROL_CHECKPOINT_COMPLETED`
```json
{"batchId":"uuid","correlationId":"uuid","employeeId":"uuid","instanceCountryId":"uuid","deviceId":"…","capturedAt":"…",
 "events":[{"type":"PATROL_CHECKPOINT_COMPLETED","eventId":"uuid (el mismo de /evidences)","assignmentId":"uuid",
   "patrolRunId":"uuid de la ronda","patrolId":"uuid","checkpointId":"uuid","executedAt":"…",
   "latitude":-2.17,"longitude":-79.92,"accuracyM":8,"observation":"opcional (≤1000)","evidenceIds":["…"]}]}
```
Respuesta: `{"serverVersion":"operator-v1","acknowledgedEventIds":["…"],"rejectedEvents":[],"results":[{"eventId":"…","status":"RECEIVED","evidenceCount":1,"validationStatus":"NOT_REQUESTED"}]}`.
- Valida: fotos del mismo `eventId`, asignación, usuario y Hito; exactamente **1** foto si el Hito requiere evidencia (0 o 1 si no); fecha dentro del turno (±12 h).
- Idempotente por `eventId` (mismo contenido → mismo ack; distinto → `409`). Un Hito se registra una vez por `patrolRunId` (segunda vez → `409`).
- `RELIEF_SUBMITTED` sigue funcionando igual.

### Foto estándar (Patrullas, Consignas, Bitácora)
En Consignas y Bitácora, `POST …/standard-image` acepta `multipart/form-data` con la parte `file` (además del binario `application/octet-stream` anterior). La imagen se guarda en MinIO (`sgi-standard/standard/{módulo}/{sha256}.{ext}`); las fotos antiguas en `bytea` se migran solas al arrancar.


## Fase 2 · VISINT para Hitos de patrulla

### Configuración del Hito
`PUT /api/patrols/checkpoints/{id}` acepta `visintEnabled` (booleano; `null` conserva el valor). VISINT viene **activado por defecto** en los Hitos que requieren evidencia. La pantalla ya no muestra la opción: al guardar un Hito envía `visintEnabled = requiresEvidence` (el campo sigue en el API).
- Activarlo exige que el Hito requiera evidencia (400 si no).
- Publicar un protocolo con un Hito con VISINT activo y sin fotos estándar → 400 `"<código>: VISINT activo requiere al menos una foto estándar"`.
- Agregar o quitar fotos estándar no apaga VISINT; quitar la última sí.

### Ejecución del agente
El ack de `POST /api/v1/operator/executions` (`PATROL_CHECKPOINT_COMPLETED`) informa `validationStatus`: `QUEUED_FOR_VISINT` si el Hito tiene VISINT activo, `NOT_REQUESTED` si no. La confirmación del agente **no depende** de VISINT.

### Estados de la revisión visual (`visual_review.status`)
| Estado | Significado |
|---|---|
| `QUEUED_FOR_VISINT` | En cola; se envía a VISINT en segundos. |
| `PASSED` | VISINT respondió `PASS` (cumple). |
| `FAILED` | VISINT respondió `FAIL` (no cumple). |
| `ERROR_RETRYABLE` | VISINT no respondió; se reintenta (30 s, 60 s, 120 s, 240 s; tope 10 min). |
| `ERROR_FINAL` | VISINT respondió `ERROR` (no pudo evaluar) o se agotaron 5 intentos. Se puede reintentar manualmente. |

### Contrato con VISINT
Llamada **síncrona** a la URL que resuelve CORE (Interconexión `SGI_COM_VISINT_0001_v002`, campo `resolvedUrl`; respaldo `SGI_VISINT_URL`): `POST {url}` (hoy `http://181.39.84.138:8010/v1/evidence/validate`), `multipart/form-data` (archivos, no base64). Una llamada por ejecución del Hito: VISINT compara la **foto del agente** con las **fotos estándar** (1 a 5) y basta que coincida con una.

Campos del formulario:
| Campo | Valor que envía Comando |
|---|---|
| `requestId` | `<id de la revisión>-<n.º de intento>` |
| `source` | `SGI_COM` |
| `companyId` / `pointId` / `postId` | Compañía, Punto y Puesto de la ejecución |
| `serviceType` | `PATRULLA` |
| `serviceId` / `activityId` | ronda de patrulla / Hito |
| `evidenceId` | id de la foto del agente |
| `capturedAt`, `latitude`, `longitude` | hora y GPS de la foto del agente |
| `image` (archivo) | **foto del agente** (una) |
| `referenceImages` (archivos, repetido 1..5) | **fotos estándar** del Hito, en orden (las guardadas en la revisión) |
| `referenceIds` (repetido) | id de cada foto estándar, en el mismo orden |
| `matchThreshold` | umbral de coincidencia con dos decimales (`"0.80"`); obligatorio desde 2026-10-05 (ver Fases 5–9) |

Cabeceras: `X-API-Key: <SGI_VISINT_TOKEN>` (sin esquema; configurable con `SGI_VISINT_AUTH_HEADER` / `SGI_VISINT_AUTH_SCHEME`), `X-Correlation-Id`. El token va solo en variables de entorno (`.env`, no versionado).

Response `200`:
```json
{"requestId":"…","status":"PASS","quality":{"valid":true,"score":0.88},"match":{"compatible":true,"score":0.76},
 "matchedReferenceId":"<id de la foto estándar que coincidió>","reasonCode":"OK","processedAt":"…","modelVersion":"visint-faces-1/…"}
```
Cómo lo interpreta Comando (VISINT decide por `status`; los `score` se guardan y se informan al agente, pero no cambian el resultado):
| Respuesta | Resultado |
|---|---|
| `PASS` | `PASS` → **Cumple** (se marca la foto estándar `matchedReferenceId`) |
| `FAIL_QUALITY`, `FAIL_NO_MATCH`, `FAIL_INVALID_IMAGE` (u otro con `match.compatible=false`) | `FAIL` → **No cumple**, con el motivo |
| `TIMEOUT`, `PROCESSING` o `reasonCode` `…TIMEOUT` (p. ej. `QUEUE_TIMEOUT`) | VISINT no alcanzó a evaluar → reintento automático |
| `ERROR_VISINT` (error interno de VISINT, aunque venga con HTTP 500) | VISINT no pudo evaluar → reintento automático; agotados los intentos queda `ERROR_FINAL` |
| otro `ERROR_*` | `ERROR` → **falla técnica**, no es incumplimiento (reintento manual) |
| HTTP 5xx, 429 o 408 **aunque traigan cuerpo con `status`** (p. ej. 503 mientras VISINT carga sus modelos al reconstruir el contenedor) | VISINT no disponible → reintento automático |
| sin `status`, JSON inválido, otro HTTP no 2xx, sin conexión, foto ilegible en MinIO | VISINT no disponible → reintento automático |

Estados según el plan de integración VISINT (lámina 9). Se guardan `reasonCode` (o el `status` si no viene), `matchedReferenceId`, `modelVersion` y los puntajes `quality.valid`, `quality.score`, `match.compatible` y `match.score` (null si VISINT no los envía; el simulado no los envía).

**Modo simulado (solo UAT):** con `SGI_VISINT_MODE=MOCK` **y** `SGI_UAT_FEATURES_ENABLED=true`, Comando no llama a VISINT: un simulador determinista responde `PASS` si la foto del agente es idéntica a alguna foto estándar (y la señala) y, si no, PASS/FAIL/ERROR según la huella de las fotos. Los hallazgos dicen “(VISINT simulado)”. Fuera de UAT el simulado se rechaza. Por defecto `SGI_VISINT_MODE=HTTP`.

### Vista Operación (`/api/operation`)
Roles de lectura: Presidente, Directores, Jefe Regional, Coordinador, Asistente, Supervisor (según alcance de Compañía). Reintento: los mismos sin Supervisor.
| Endpoint | Respuesta |
|---|---|
| `GET /api/operation/executions?pointId=&limit=` | Ejecuciones del Punto (Hito, patrulla, versión, agente, ids de fotos, alertas, `review {id,status,result,simulated}`). |
| `GET /api/operation/executions/{id}` | Detalle: fotos (`capturedAt`, GPS, origen, alertas), notas del estándar y `standards:[{id,position}]` (las enviadas a VISINT) y `review {status,result,findings,matchedStandardImageId,reasonCode,modelVersion,standardImageVersion,simulated,attempts,lastError,createdAt,requestedAt,reviewedAt}`. |
| `GET /api/operation/evidences/{id}/content` | Imagen de la foto del agente. |
| `GET /api/operation/executions/{id}/standards/{standardId}` | Una foto estándar **enviada a VISINT** (snapshot de la revisión; sin revisión, la actual del Hito). |
| `POST /api/operation/visual-reviews/{id}/retry` | Vuelve a la cola una revisión en `ERROR_RETRYABLE`/`ERROR_FINAL` (409 en otro estado). |

### Banderas (`GET /api/features`, autenticado)
`{"uatTools":true|false,"visintMode":"HTTP|MOCK","visintSimulated":true|false}`. El frontend oculta el Simulador de Agente si `uatTools=false`.


## Fase 3 · Resultado de VISINT para el agente

La confirmación del Hito responde al instante (`validationStatus: QUEUED_FOR_VISINT`); la app del agente consulta después el resultado **cada 3 s mientras `outcome = PENDING`** (VISINT suele responder en 2–5 s).

### `GET /api/v1/operator/executions/{eventId}`
Solo el agente que registró la ejecución (otro usuario → 404; sin rol de operador → 403).
```json
{"eventId":"…","patrolRunId":"…","checkpointId":"…","captureNo":1,"executedAt":"…","receivedAt":"…",
 "validation":{"status":"FAILED","result":"FAIL","reasonCode":"NO_REFERENCE_ABOVE_THRESHOLD","reviewedAt":"…",
               "quality":{"valid":true,"score":1.0},"match":{"compatible":false,"score":0.0107}},
 "outcome":"NOT_VALIDATED","message":"Evidencia no validada: no coincide con el lugar esperado. Tome una nueva foto.","canRetake":true}
```
`validation.quality` y `validation.match` son los puntajes de VISINT tal como los devuelve (informativos). Son `null` mientras la revisión no tiene respuesta, si la tarea no tiene VISINT o si VISINT no los envió; `match.score` puede venir `null` (p. ej. `FAIL_QUALITY`).

| `outcome` | Cuándo | Mensaje al agente | `canRetake` |
|---|---|---|---|
| `NOT_REQUIRED` | Hito sin VISINT | Hito registrado. | no |
| `PENDING` | En cola o reintentando | Validando la foto con VISINT… | no |
| `VALIDATED` | VISINT `PASS` | Foto validada. Hito cumplido. | no |
| `NOT_VALIDATED` | VISINT `FAIL_*` | Evidencia no validada: *motivo*. Tome una nueva foto. | sí, si es la última captura |
| `TECHNICAL_ERROR` | VISINT no pudo evaluar | No se pudo validar la foto por un problema técnico. El Hito queda registrado. | no |

Motivos: `FAIL_QUALITY` → "la foto no es clara"; `FAIL_INVALID_IMAGE` → "la imagen no se pudo procesar"; resto → "no coincide con el lugar esperado".

### `GET /api/v1/operator/executions?patrolRunId={id}`
Todas las capturas del agente en la ronda (mismo formato), por hora y número de captura.

### Nueva captura tras "No cumple"
Se envía como un Hito normal (`POST /evidences` + `POST /executions`) con un **`eventId` nuevo** y la **misma `patrolRunId`**; queda como `captureNo` 2, 3…
- Solo si la última captura del Hito en la ronda tiene VISINT `FAILED`.
- Si la anterior aún se valida → `409` "La foto anterior de este Hito aún se está validando".
- Si la anterior cumplió, no tiene VISINT o tuvo error técnico → `409` "Este Hito ya fue registrado en la ronda".
- Sin tope de capturas por ahora (pendiente decisión de Gerencia). Operación muestra "Captura N".

## Fase 4 · Consignas y Bitácora (fotos del agente + VISINT)

### Fotos estándar (1 a 5) — mismo esquema en los tres módulos
| Módulo | Endpoints |
|---|---|
| Patrullas | `POST /api/patrols/checkpoints/{id}/standard-images`, `GET|DELETE …/standard-images/{imageId}` |
| Consignas | `POST /api/consignments/evidences/{id}/standard-images`, `GET|DELETE …/standard-images/{imageId}` |
| Bitácora | `POST /api/bitacora/fields/{id}/standard-images`, `GET|DELETE …/standard-images/{imageId}` |

`multipart/form-data` (parte `file`), hasta 5; quitar una reordena. Las respuestas traen `standardImages:[{id,position,originalName,contentType}]`. Se retiraron los endpoints de foto única (`…/standard-image`) de Consignas y Bitácora.
- **VISINT activo por defecto, sin opción en pantalla:** Consignas → evidencia tipo `PHOTO`; Bitácora → campo con evidencia y tipo `DOCUMENTO` (Cédula, Pasaporte, Credencial). **Rostro** (tipo `IMAGEN`) no va a VISINT: reconocimiento facial fuera de alcance.
- Publicar exige ≥1 foto estándar en cada evidencia/campo con VISINT (400 con el nombre).

### Agente
- `GET /api/v1/operator/runtime?assignmentId=` agrega `consignmentTasks` (consignas **vigentes** del Puesto con sus evidencias tipo Foto) y `logbookTasks` (bitácoras **activas** del Puesto con sus campos con evidencia), cada uno con `visintEnabled` y `standardImages`.
- `GET /api/v1/operator/standard-images/{imageId}?assignmentId=` — foto estándar de cualquier tarea del Puesto (guía).
- `POST /api/v1/operator/evidences` acepta `targetType` `CONSIGNMENT_EVIDENCE` y `LOGBOOK_FIELD`.
- `POST /api/v1/operator/executions` con el evento **`TASK_EVIDENCE_SUBMITTED`**:
```json
{"type":"TASK_EVIDENCE_SUBMITTED","eventId":"uuid","assignmentId":"uuid","targetType":"CONSIGNMENT_EVIDENCE|LOGBOOK_FIELD",
 "targetId":"uuid","groupId":"uuid (solo Bitácora: id del registro del visitante)","executedAt":"…","evidenceIds":["…"]}
```
  - **Consigna:** una foto por evidencia y **turno**; otra → `409` "Esta evidencia ya fue registrada en el turno" (salvo "no cumple": nueva captura).
  - **Bitácora:** `groupId` obligatorio (400 si falta); una foto por campo y **registro de visitante**; otro visitante = otro `groupId`.
- Resultado: `GET /api/v1/operator/executions/{eventId}` (igual que Fase 3) y `GET /api/v1/operator/executions?groupId=` (registro de Bitácora o turno de Consigna).

### VISINT y Operación
- `serviceType`: `CONSIGNA` / `BITACORA`; `serviceId`: consigna / registro del visitante; `activityId`: evidencia / campo.
- `GET /api/operation/executions` lista las tres: `module` (`PATRULLA|CONSIGNA|BITACORA`), `groupCode/groupName` (patrulla, consigna o acreditación), `taskCode/taskName` (Hito, evidencia o campo). Reemplaza `patrolCode/patrolName/checkpointCode/checkpointName`.

## Fases 5–9 · Relevo, umbral, ubicación GPS y radio (2026-10-05/06)

Contrato completo para SGI: Operador: `docs/API_CATALOG.md` → `OPR-EVIDENCE-LOCATION-001`. Regla general: **ni VISINT ni la ubicación bloquean al agente**.

### VISINT: `matchThreshold` (obligatorio desde 2026-10-05)
- Campo adicional del formulario a VISINT: `matchThreshold`, texto con dos decimales entre `0.00` y `1.00` (p. ej. `"0.80"`). Lo envía **Comando**; SGI: Operador no lo envía.
- Se toma del umbral de la tarea (`patrol_checkpoint.match_threshold`, `consignment_evidence.match_threshold`, `logbook_protocol_field.match_threshold`, `post_operational_config.station_match_threshold`) o, si es `NULL`, de `SGI_VISINT_MATCH_THRESHOLD` (0.60). Se guarda en `visual_review.match_threshold`.
- Los endpoints de configuración aceptan `matchThreshold` (Hito, evidencia de Consigna, campo de Bitácora) y `stationMatchThreshold` (Puesto): número 0–1, se redondea a dos decimales; fuera de rango → 400. `null` = predeterminado.
- `serviceType` admite además `RELEVO` (fotos del puesto del relevo).

### VISINT: campo `domain` y validación de rostro del relevo (2026-11-18)
- Campo obligatorio de VISINT `POST /v1/validate` (Guía de integración VISINT): `domain` = `site` | `face` | `credential` (sin él, 422). Lo envía **Comando** en todas las revisiones; en SGI se guarda en `visual_review.validation_type` (`SITE`/`FACE`/`CREDENTIAL`). Las tareas existentes (Hito, Consigna, Bitácora, fotos del puesto) envían `SITE`. `DOCUMENT` queda reservado. **Pendiente de acordar con VISINT** el nombre y los valores.
- `FACE`: `image` = foto `entrant_face` del relevo; `referenceImages` = una sola imagen, la foto del empleado consultada en DHO (`SGI_COM_SIC_DHO_0002_v001`, JPEG/PNG/WEBP); `referenceIds` = `employeeId` del agente entrante. `serviceType` = `RELEVO`. La foto de DHO no se guarda en Comando: se consulta en cada intento y solo queda su huella en `visual_review.reference_sha256`.
- Se maneja solo por base, por instancia, en `operational_setting`: `visint.relief_face.enabled` = `true`/`false` (sin fila: apagado) y `visint.relief_face.match_threshold` = `0.00`–`1.00` (sin fila: 0.60, umbral sugerido por VISINT para `face`). Se lee en cada relevo: no requiere reiniciar. Sin pantalla ni API. Nunca bloquea el relevo ni cambia la respuesta a SGI: Operador; el resultado se ve en Operación como ejecución `RELIEF_FACE_CAPTURED`.
- Sin persona en DHO o DHO sin foto → `ERROR_FINAL` sin reintento. DHO caído → `ERROR_RETRYABLE` con la misma regla de reintentos de VISINT.
- La revisión de rostro se registra después de confirmar el relevo (evento `AFTER_SUCCESS`) y en otra transacción: si falla, el relevo ya quedó guardado y solo se registra `relief_face_review_not_registered` en el log. VISINT y DHO se llaman siempre desde el worker, nunca dentro del relevo.
- Worker: un error no previsto en una revisión cuenta como intento (`ERROR_RETRYABLE` con espera, `ERROR_FINAL` al llegar al máximo) y no frena a las demás revisiones del lote.

#### Foto estándar del rostro para SGI: Operador (2026-11-25)
- `GET /api/v1/operator/face-reference?assignmentId={id}&agent=ENTRANT|OUTGOING` (`Accept: image/*`): la foto del agente en DHO, la misma referencia de VISINT FACE (`GET /api/operation/executions/{id}/face-reference`, que es solo para la web). La app la muestra como foto estándar de "Selfie · rostro" antes de tomar la selfie.
- Autenticación de la API del operador: token de IDENT de SGI Operador o `X-Persona-Id`. La asignación debe ser del agente que consulta (si no, 403).
- `agent=ENTRANT` (por defecto): el agente de la asignación. `agent=OUTGOING`: el saliente esperado del relevo (`expectedOutgoingEmployeeId` del contexto: turno anterior inmediato del mismo Puesto, de otro agente).
- Respuestas: 200 con la imagen (`Cache-Control: private, no-store`; no se guarda en SGI Comando); 400 sin `assignmentId` o con otro `agent`; 404 sin saliente, sin persona en DHO o sin foto en DHO; 503 si DHO no responde.
- Pendiente: registrar en CORE la interconexión de SGI Operador para esta ruta.

### Fotos del puesto del relevo (2026-11-06)
- El contexto del relevo (`relief` de `/api/v1/operator/runtime`) trae una foto por cada foto estándar del Puesto (`standard_reference_image`, `POST_CONFIG`, máximo 3, por `position`):
  - `stationPhotos`: títulos, en orden (`["Entrada Principal","Bodega","Terraza"]`). Título vacío → `"Foto N del puesto"`.
  - `stationPhotoDetails`: `[{purpose:"station_0", title, detail|null, standardImageId|null}]`.
  - Sin fotos estándar (o Puesto de coordinación): las 3 de siempre (`Vista general del puesto`, `Área de trabajo o garita`, `Acceso principal`) con `detail` y `standardImageId` en `null`.
- Ambos campos entran en `configurationVersion`: cambiar las fotos estándar del Puesto durante un relevo devuelve 409 y el agente actualiza el contexto.
- `RELIEF_SUBMITTED` envía `station_0..N-1` sin huecos (N = tamaño de `stationPhotos`); se aceptan más hasta `station_2` (apps anteriores envían siempre 3). Menos fotos que `stationPhotos` → 400.
- Operación muestra el nombre de cada foto del puesto con el `stationPhotos` guardado con el relevo (`label` en `/api/operation/events/{eventId}/evidences`).
- Foto estándar del Puesto en SGI: Operador (2026-11-25), al hacer el relevo y en su detalle: `GET /api/v1/operator/standard-images/{standardImageId}?assignmentId=` con el `standardImageId` de `stationPhotoDetails` (en el detalle, el del `context` que devuelve `GET /api/v1/operator/reliefs`). Si la foto se cambió o se quitó del Puesto después del relevo, se entrega la que se envió a VISINT en una ejecución de esa asignación (`visual_review_standard`); sin VISINT ya no está disponible (404).

### Relevo con VISINT opcional
- `PUT /api/post-configurations/{postId}` acepta `stationVisintEnabled` (por defecto `false`) y `stationMatchThreshold`.
- Si está activo, cada foto `station_0..N-1` del `RELIEF_SUBMITTED` se registra como ejecución `RELIEF_STATION_CAPTURED` con revisión visual contra las fotos estándar del Puesto. El acuse añade `stationVisintStatus` (`QUEUED_FOR_VISINT` | `NOT_REQUESTED`).
- Resultado: `GET /api/v1/operator/executions?groupId={eventId del relevo}`; cada captura trae `station` y `canRetake=false`.

### Ubicación GPS de referencia
| Referencia | Configuración (Comando) | Runtime del agente |
|---|---|---|
| Hito | `PUT /api/patrols/checkpoints/{id}`: `latitude`, `longitude`, `radiusM` | `patrols[].checkpoints[].latitude/longitude/radiusM` |
| Consigna (`expectedLocationMode = GPS`) | `expectedLatitude`, `expectedLongitude`, `expectedRadiusM` | `consignmentTasks[].latitude/longitude/radiusM` |
| Puesto (Bitácora y Relevo) | `PUT /api/post-configurations/{postId}`: `latitude`, `longitude`, `radiusM` | `logbookTasks[].latitude/longitude/radiusM`, `relief.postLocation` |

- Radios: enteros entre 5 y 5000 m. `null` = usa el predeterminado (en Patrullas `null` = no cambia y `0` = usa el predeterminado).
- Si la foto queda fuera del radio, la subida responde `STORED` con `OUT_OF_RANGE` en `flags`. Operación lista la alerta y el detalle incluye `distanceM` y `radiusM` (snapshot de la foto).

### Radio predeterminado por país (`/api/settings/evidence-location`)
| Método | Roles | Cuerpo / respuesta |
|---|---|---|
| `GET` | Presidente, Directores, Director Zonal, Jefe Regional, Coordinador, Asistente, Supervisor | `{defaultRadiusM, systemRadiusM, configured, updatedBy, updatedAt, canEdit, minRadiusM, maxRadiusM}` |
| `PUT` | Presidente, Director de Operaciones LATAM, Director de Operaciones Nacional, Director Nacional | `{"defaultRadiusM": 120}` → mismo DTO. Fuera de 5–5000 → `400 {"message": "…"}`; otro rol → 403 |

Se guarda en `operational_setting` (`setting_key = 'evidence.default_radius_m'`). Sin fila rige 50 m (V168 crea la fila con 50; ya no hay variable de entorno).

### Nueva captura (reemplaza la regla de la Fase 3)
- Se acepta una nueva captura (`captureNo` + 1) mientras la anterior esté en cola de VISINT, con error técnico o "no cumple".
- `409` solo si la anterior está `PASSED` o no usa VISINT. El relevo sigue siendo uno por asignación.

## SIC:DHO → SGI:Comando · Permisos y vacaciones (2026-10-06)

`POST /api/v1/inbound/sic-rrhh/unavailability-events` recibe indisponibilidades operacionales de RR. HH. Su identificador canónico es `SIC_DHO_SGI_COM_0002_v001`; no se reutiliza el contrato de eventos maestros de empleados.

Encabezados obligatorios: `Authorization: Bearer`, `X-Correlation-Id`, `X-Interconnection-Id`, `X-Contract-Version: v1` e `Idempotency-Key`.

Payload:

```json
{
  "sourceRecordId": 8452,
  "personaId": 12345,
  "type": "VACATION",
  "startsAt": "2026-10-10T05:00:00Z",
  "endsAt": "2026-10-16T05:00:00Z",
  "sourceStatus": "ACTIVE",
  "sourceReasonId": 7,
  "sourceReasonLabel": "VACACIONES",
  "sourceState": "APROBADO",
  "updatedFromSourceAt": "2026-10-06T20:30:00Z"
}
```

- `type`: `VACATION`, `MEDICAL_LEAVE` o `PERMISSION`.
- DHO clasifica únicamente los motivos médicos como `MEDICAL_LEAVE`; maternidad, paternidad, licencia sin sueldo, notificaciones judiciales, calamidad doméstica y demás ausencias formales usan `PERMISSION`. Asignaciones los presenta bajo el filtro **Permisos generales** y conserva `sourceReasonLabel` para mostrar el motivo concreto.
- `sourceStatus`: `ACTIVE` o `INACTIVE`; `sourceState` conserva el estado original de DHO.
- `endsAt` es exclusivo; una ausencia DHO del 10 al 15 termina el 16 a las 00:00 de Ecuador.
- `source_ref` se genera como `SIC_DHO:PERMISO:{sourceRecordId}` y es único por `instance_country_id`.
- `instance_country_id` se obtiene exclusivamente desde `TenantContext`; el endpoint no acepta compañía ni instancia enviadas por DHO.
- `personaId` debe resolver un `employee_operational_snapshot` de la instancia vigente.
- Eventos repetidos son idempotentes; eventos con `updatedFromSourceAt` anterior se registran como `STALE_IGNORED`.

## SIC:DHO → SGI:Comando · Consulta de turnos para nómina (2026-10-07)

`POST /api/v1/inbound/sic-rrhh/payroll-shifts/query` devuelve hechos operacionales publicados para que DHO calcule y consolide la nómina. El endpoint es de solo lectura y no crea registros.

Encabezados obligatorios: `Authorization: Bearer`, `X-Correlation-Id`, `X-Interconnection-Id` y `X-Contract-Version: v1`.

Solicitud:

```json
{
  "personaId": 12345,
  "startsAt": "2026-09-25T05:00:00Z",
  "endsAt": "2026-10-25T05:00:00Z"
}
```

Respuesta exitosa con datos:

```json
{
  "successful": true,
  "correlationId": "0bd321a7-695c-493a-9207-938e1f88e05c",
  "items": [{
    "assignmentId": "6b30fbfb-aa22-4e0f-a69c-c901a521d75d",
    "shiftOccurrenceId": "17de05b5-ab44-48fa-9f30-86746e704054",
    "personaId": 12345,
    "clientTaxIdentifier": "1790012345001",
    "clientName": "Cliente de prueba",
    "tier": "TIER_1",
    "rotationCode": "5X2",
    "startsAt": "2026-10-14T01:00:00Z",
    "endsAt": "2026-10-14T13:00:00Z"
  }]
}
```

- Una consulta válida sin asignaciones responde `200` con `items: []`.
- Solamente devuelve planes `PUBLISHED` o `CLOSED`, asignaciones distintas de `REMOVED` y el empleado efectivo (`actual_employee_id` cuando existe; en otro caso `employee_id`). Los planes cerrados se incluyen porque representan semanas históricas ya ejecutadas.
- El filtro temporal utiliza `shift_occurrence.ends_at >= startsAt` y `< endsAt`, igualando la atribución diaria utilizada por el SGI antiguo.
- `clientTaxIdentifier` proviene de `client.tax_identifier`. El catálogo comercial acepta `client.taxIdentifier` de forma retrocompatible; los clientes utilizados en nómina deben tenerlo informado.
- El identificador canónico CORE es `SIC_DHO_SGI_COM_0003_v001`; la credencial compartida se resuelve desde `sgi.rrhh.inbound.credential-ref`.

### Identificación del puesto: alias y nombre

PUT /api/post-configurations/{postId} guarda el alias (máximo 120 caracteres, sin espacios en los extremos) en post_operational_config.alias. Si el alias no está vacío, actualiza también post.name en la misma transacción, tanto con configStatus=DRAFT como con CONFIGURED. La respuesta postName devuelve el nombre actualizado. Un alias nulo, vacío o compuesto solo por espacios se guarda como NULL y conserva el nombre actual del puesto. El código del puesto no cambia. Si falla una validación, no se persiste ninguna de las dos modificaciones.

RRMM handovers: el campo saliente `photoUrl` contiene solo `evidence_object.object_key` (`evidence/2026/11/{eventId}/{photoId}.jpg`). RRMM añade su base de Comando del ambiente y `/` para consultar la imagen. Las respuestas locales de carga y detalle mantienen la URL completa; el reporte local incorpora `items[].photoObjectKey` al preparar el envío.


## RRMM — estructura operacional por persona

`SIC_RRMM_SGI_COM_0001_IF03`: `GET /api/v1/integration/rrmm/persons/{personaId}/operational-structure`. Extiende el contrato v1 del catálogo existente y conserva su autenticación técnica. Devuelve `companies[].clients[].points[].posts[]` dentro de los alcances materializados de la persona y la instancia vigente; sin alcance devuelve un array vacío. Ver [contrato completo](RRMM_PERSON_OPERATIONAL_STRUCTURE.md).


## RRMM — combos independientes por persona

Las consultas planas por persona usan cuatro interconexiones independientes: `SIC_RRMM_SGI_COM_0002` (compañías), `0003` (clientes), `0004` (puntos) y `0005` (puestos), cada una con interfaz `IF01`, contrato `v1` y su propio `X-Interconnection-Id`. Ver [contrato y registro CORE](RRMM_PERSON_COMBOS.md).
