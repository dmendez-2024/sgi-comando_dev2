# SGI: Comando — API para SGI: Client Command Center (v1)

**Norma:** SITC-NOM-001 v4.1 · **Entrega:** `SGI_COM-RC1` (2026-11-28) · **CR:** `CR-SGI_COM-0001` (aprobación formal pendiente, ver `docs/change_requests/CR-SGI_COM-0001.md`)

| Dato | Valor |
|---|---|
| Interconexiones | Una por servicio, como pide CORE (no tiene interfaces): IF01–IF09 de consulta, IF10–IF11 de chat e IF12–IF15 de incidentes. `SGI_CCC` es el programa nuevo del CCC; `SGI_CLT` es otro sistema (legado). |
| Origen / iniciador → destino | `SGI_CCC` (SGI: Client Command Center) → `SGI_COM` |
| System of Record | `SGI_COM` |
| `contractVersion` | `v1` |
| Contrato | `docs/interconnections/SGI_CCC_SGI_COM_0001_v001.openapi.yaml` (OpenAPI 3.1, copia del contrato del CCC). Si este documento y el contrato no coinciden, manda el contrato. |
| Código | `backend/src/main/java/com/cajamarca/sgi/comando/clientapi/` y migraciones V195 (auditoría) y V196 (incidentes) |
| Tipo | REST síncrono. IF13 crea novedades e IF14 guarda su foto. |
| Consumidor implementado | SGI_CCC RC1 (`SGI_CCC-RC1.zip`), adaptador `COMANDO` |

## 1. Servicios (una interconexión cada uno)

Los servicios responden `application/json` y los listados paginan con `page` (desde 0) y `size` (200 por defecto, máximo 500).

| Interconexión (IF del CR) | Ruta | Entrega | Parámetros |
|---|---|---|---|
| `SGI_CCC_SGI_COM_0001_v001` (IF01) | `/api/v1/client/operational-items` | Novedades (incidentes, hallazgos y vulnerabilidades) **solo** `APPROVED` o `FINALIZED`, con derivación a STC, línea de tiempo y evidencias. | `clientId`, `pointId`, `type` (`INCIDENT`, `FINDING`, `VULNERABILITY`), `status` (`APPROVED`, `FINALIZED`), `from`, `to`, `includeOpen` |
| `SGI_CCC_SGI_COM_0002_v001` (IF02) | `/api/v1/client/points` | Puntos del alcance con cliente, servicio, compañía, ubicación, puestos (coordenadas y ubicación ATS), turnos, plano ATS vigente y responsables. Trae además `context` (país y zona horaria) y `scope` (alcance aplicado). | `clientId`, `pointId` |
| `SGI_CCC_SGI_COM_0003_v001` (IF03) | `/api/v1/client/staffing` | Dotación del turno vigente por punto: requeridos, asignados, presentes, asignaciones, vacantes y próximo relevo. | `pointId`, `at` (instante; por defecto ahora) |
| `SGI_CCC_SGI_COM_0004_v001` (IF04) | `/api/v1/client/orders` | Relevos, patrullas y consignas del rango con el cumplimiento calculado por Comando, puntos de control y evidencias. | `pointId`, `type` (`RELIEF`, `PATROL`, `CONSIGNMENT`), `from`, `to` (rango máximo 31 días) |
| `SGI_CCC_SGI_COM_0005_v001` (IF05) | `/api/v1/client/logbook-records` | Ingresos y salidas de Bitácora con campos fijos (nombre, documento, empresa, responsable, motivo, autorizado por) tomados del rol semántico de cada campo del protocolo. Los documentos personales salen enmascarados. | `pointId`, `objectType` (`PAX`, `VHL`, `CONT`), `status` (`INSIDE`, `EXITED`), `from`, `to` (máximo 31 días) |
| `SGI_CCC_SGI_COM_0006_v001` (IF06) | `/api/v1/client/security-components` | Componentes de seguridad electrónica y su estado. **Nunca** salen `ip`, `port`, `username`, `password_cipher`, `stream_url`, `rtsp_path` ni `observations`. | `pointId`, `family` (`PERIMETER`, `ACCESS_CONTROL`, `VIDEO`, `INTRUSION`, `LIGHTING`, `FIRE`) |
| `SGI_CCC_SGI_COM_0007_v001` (IF07) | `/api/v1/client/video/live-urls` | URL firmada de video en vivo de MediaMTX por cámara (protocolo de `SGI_VIDEO_MEDIAMTX_PROTOCOL`), vigente como máximo 10 minutos. | `pointId`, `componentId` |
| `SGI_CCC_SGI_COM_0008_v001` (IF08) | `/api/v1/client/evidence/{evidenceId}/url` | URL firmada de una foto que el usuario puede ver, vigente como máximo 5 minutos, con tipo, tamaño y sha256. | — |
| `SGI_CCC_SGI_COM_0009_v001` (IF09) | `/api/v1/client/points/{pointId}/site-plan` | Plano ATS vigente del punto: medidas, capas normalizadas y URL firmada de la imagen (10 minutos por defecto, máximo 1 hora). | — |
| `SGI_CCC_SGI_COM_0012_v001` (IF12) | `GET /api/v1/client/incidents/catalog` | Consultar la taxonomía activa de incidentes. | — |
| `SGI_CCC_SGI_COM_0013_v001` (IF13) | `POST /api/v1/client/incidents` | Crear una novedad confirmada con coordenadas. | `IncidentCreate`, `Idempotency-Key` |
| `SGI_CCC_SGI_COM_0014_v001` (IF14) | `POST /api/v1/client/incidents/{reportId}/photo` | Guardar la foto declarada por el autor. | Multipart `metadata` y `file` |
| `SGI_CCC_SGI_COM_0015_v001` (IF15) | `GET /api/v1/client/incidents/requests` | Listar las solicitudes propias dentro del alcance vigente. | `page`, `size` |
| `SGI_CCC_SGI_COM_0015_v001` (IF15) | `GET /api/v1/client/incidents/requests/{clientRequestId}` | Consultar la solicitud propia y su foto. | `clientRequestId` |
| `SGI_CCC_SGI_COM_0016_v001` (IF16) | `GET /api/v1/client/monitor` | Monitorista que atiende al usuario en el cliente: reparto equitativo entre los de turno (el menos cargado; empate al azar), vigente hasta el fin de su turno (`client_monitor_assignment`). 0017–0019 quedan para Comunicación. | `clientId` |

Los nombres de cada campo de respuesta están en el contrato y en `backend/src/main/resources/interconnections/sgi-comando-catalog.json`.

### Archivos de las URL firmadas

Las URL de IF08 e IF09 apuntan a Comando, no a MinIO: el bucket y la clave del objeto nunca salen.

| Ruta | Uso | Registro |
|---|---|---|
| `GET /api/v1/client/media/evidence/{id}?exp=&u=&sig=` | Foto de IF08 | `SGI_CCC_SGI_COM_0008_MEDIA` |
| `GET /api/v1/client/media/site-plan/{id}?exp=&u=&sig=` | Imagen del plano de IF09 | `SGI_CCC_SGI_COM_0009_MEDIA` |

- No llevan token Bearer: las abre el navegador del usuario del CCC. Por eso la dirección pública (`SGI_CLIENT_API_MEDIA_BASE_URL` o `SGI_EVIDENCE_PUBLIC_BASE_URL`) debe ser https y alcanzable desde los navegadores.
- La firma es HMAC-SHA256 de `tipo|id|vence|huella del usuario` con la llave `SGI_CLIENT_API_MEDIA_KEY`. Una firma alterada, vencida o de otro archivo responde `404` sin contenido.
- La URL es portadora: sirve a quien la tenga hasta que vence. La huella (`u`) liga cada uso al `X-User-Subject` que la pidió, sin exponerlo.

## 2. Autenticación y contexto del usuario

Comando aplica estos controles en este orden en cada consulta (`ClientApiGuard`):

1. **Token M2M de IDENT** (`Authorization: Bearer`). JWT RS256 que se valida con el JWKS de IDENT. La dirección de IDENT se resuelve en CORE con `SGI_COM_IDENT_0001_v001` y solo se aceptan los hosts de `SGI_IDENT_ALLOWED_HOSTS`. El token debe traer:
   - `aud` = `SGI_COM` y `exp` vigente;
   - `client_id` y `program_code` = `SGI_CCC` (`SGI_CLIENT_API_PROGRAM_CODE`);
   - en `groups`, la referencia de la interconexión del servicio llamado (por ejemplo `SGI_CCC_SGI_COM_0002` para `/points`); la credencial del CCC lleva los grupos autorizados;
   - ningún `identity_id`: es un token de servicio, no de una persona.

   Si falla, responde `401 INVALID_SERVICE_TOKEN` con `WWW-Authenticate: Bearer`. Si IDENT no responde, responde `503` con `Retry-After: 30`. **No hay token estático alternativo.**
2. **Encabezados del ecosistema y del usuario.** Si alguno no es válido, responde `400` y el cuerpo trae los encabezados rechazados en `fields`.

   | Encabezado | Regla |
   |---|---|
   | `X-Correlation-Id` | Obligatorio, de 8 a 80 caracteres `[A-Za-z0-9._:-]`. Vuelve en la respuesta. |
   | `X-Interconnection-Id` | La interconexión del servicio llamado (ver sección 1). Otro valor, incluida la de otro servicio: `UNKNOWN_INTERCONNECTION`. |
   | `X-Contract-Version` | `v1`. Otro valor: `UNSUPPORTED_CONTRACT_VERSION`. |
   | `X-Instance-Country-Id` | UUID de la Instancia País. |
   | `X-User-Subject` | `sub` del usuario en IDENT, máximo 120 caracteres. |
   | `X-User-Role` | `PRESIDENCIA`, `DIRECTOR_NACIONAL`, `DIRECTOR_ZONA`, `COORDINADOR_COMPANIA`, `ASISTENTE_OPERACIONES` o `CLIENTE`. |
   | `X-User-Scope-Type` | `PE`, `ZONE`, `REGION`, `COMPANY` o `CLIENT` (en la fase 1 solo se acepta `PE`, ver el paso 4). |
   | `X-User-Scope-Id` | Opcional. UUID; con `PE` debe ser la Instancia País. |
   | `X-User-Persona-Id` | `persona_id` numérico de RRHH. Obligatorio para los roles territoriales. |
   | `X-User-Email` | Obligatorio en IF13 e IF14. Correo de hasta 254 caracteres; queda en el registro de consultas. |

3. **Límite por usuario.** Se admiten 120 consultas por minuto por `X-User-Subject` (`SGI_CLIENT_API_RATE_LIMIT_PER_MINUTE`). Al superarlo responde `429 RATE_LIMITED` con `Retry-After`.
4. **Alcance del usuario.**
   - Si `X-Instance-Country-Id` no es la Instancia País de este despliegue: `403 INSTANCE_COUNTRY_MISMATCH`.
   - Rol `CLIENTE`: `403 ROLE_NOT_ENABLED` (se habilita en la fase 2 del CCC).
   - Un alcance distinto de `PE`: `403 SCOPE_MISMATCH`.
   - `PRESIDENCIA` y `DIRECTOR_NACIONAL` ven todo el país.
   - Los demás roles necesitan `X-User-Persona-Id`. Su alcance es el `user_operational_scope` de esa persona en Comando: `COUNTRY`, `ZONE`, `REGION` (incluidas las regiones secundarias de `company_region`) o `COMPANY`. Son las mismas reglas que Comando ya aplica a SIC:RRMM. Sin persona, o con una persona sin alcance: `403 SCOPE_MISMATCH`.

Un punto o recurso que no existe y uno fuera del alcance reciben la misma respuesta, `404 NOT_FOUND`, para no revelar qué existe. La excepción es IF01, que según el contrato responde una página vacía.

## 3. Respuestas y errores

- Toda respuesta lleva `X-Correlation-Id`, `X-Contract-Version: v1` y `Cache-Control: no-store`.
- Cuerpo de error: `{ "code", "message", "correlationId", "fields"? }`.

| HTTP | `code` | Cuándo |
|---|---|---|
| 400 | `INVALID_HEADER`, `UNKNOWN_INTERCONNECTION`, `UNSUPPORTED_CONTRACT_VERSION` | Encabezado ausente o no válido |
| 400 | `INVALID_PARAMETER`, `RANGE_TOO_LARGE` | Parámetro no válido; rango de IF04 o IF05 mayor de 31 días |
| 401 | `INVALID_SERVICE_TOKEN` | Token M2M ausente, vencido o no válido para la interconexión |
| 403 | `INSTANCE_COUNTRY_MISMATCH`, `ROLE_NOT_ENABLED`, `SCOPE_MISMATCH` | Contexto del usuario |
| 404 | `NOT_FOUND` | Recurso inexistente o fuera del alcance |
| 400 | `CHECKSUM_MISMATCH` | El contenido recibido difiere del SHA-256 de la foto |
| 409 | `IDEMPOTENCY_CONFLICT`, `PHOTO_LIMIT`, `REPORT_CLOSED` | Identificador reutilizado, foto adicional o novedad procesada |
| 413 / 415 | `PAYLOAD_TOO_LARGE` / `UNSUPPORTED_MEDIA_TYPE` | Foto demasiado grande o tipo no admitido |
| 429 | `RATE_LIMITED` | Límite por usuario (`Retry-After`) |
| 503 | `UNAVAILABLE` | API desactivada (`SGI_CLIENT_API_ENABLED=false`), base, MinIO, IDENT o MediaMTX no disponibles, o falta la dirección pública de las URL firmadas (`Retry-After`) |
| 500 | `INTERNAL_ERROR` | Error inesperado (queda en el log con la correlación) |

## 4. Reglas de datos y valores que todavía no existen en Comando

| Interfaz | Regla o valor |
|---|---|
| Todas | Solo cuentan los puntos `ACTIVE` con compañía operativa asignada (`operational_assignment_status = ASSIGNED`) de la Instancia País y, para los roles territoriales, de las compañías del alcance. |
| IF01 | Lo pendiente, confirmado o descartado nunca sale. `includeOpen=true` agrega las `APPROVED` abiertas que ocurrieron antes de `from`. |
| IF02 | `context.countryCode` y `context.timeZone` salen de `instance_country_context` y `core_instance_country_snapshot`, que llena la sincronización con CORE. Sin esa sincronización, salen `null` y `UTC`. |
| IF02 | El punto no tiene coordenadas propias (CR §5.1): `location` es el centro de las coordenadas de sus puestos (`source = POSTS_CENTROID`). Si ningún puesto tiene coordenadas, sale `source = NONE` con latitud y longitud `null`. |
| IF02 | Responsables: el coordinador es `company.responsible_employee_id`; el supervisor es quien está asignado ahora al turno del Puesto de Supervisión (`coordination_post` `SUPERVISION`, p. ej. SUP-001) cuya Ruta de Supervisión incluye el punto (plan `PUBLISHED` o `CLOSED`, asignación no `REMOVED`, el reemplazo si lo hay); sin ese turno asignado, `null`. No sale de `point_responsibility`, que es el Agente responsable del punto; el monitor, de `obsint_point_monitor`. |
| IF02, IF09 | `pointType`, `planPosition` y `metersPerPixel` salen `null`: Comando no guarda esos datos (CR §5). Las capas que Comando no tiene salen vacías. |
| IF03 | El estado `NO_REPORT` está apagado (`SGI_CLIENT_API_NO_REPORT_MINUTES=0`) hasta que Operaciones fije el umbral. El próximo relevo se calcula solo para turnos con agente asignado. |
| IF04 | Las patrullas y consignas de la agenda del turno que aún no tienen registro también salen: `PENDING` mientras su ventana no termina y `MISSED` ("Patrulla no realizada en su ventana." / "Consigna no realizada por el agente.") cuando terminó sin registro. Es la agenda que concilia el cierre del turno: ventanas de patrulla programada del Puesto y consignas vigentes del Punto/Puesto (una por turno si son «todo el tiempo», una por rango si son de calendario), por cada asignación de un plan publicado. Cuando llega el registro, la fila de agenda deja de salir y sale la real (su `id` cambia). Los relevos salen solo para turnos con agente asignado. |
| IF04 | Cada orden trae las columnas de la tabla de Consignas · Ejecuciones: `code`, `title` (Nombre), `clientName`, `companyName`, `city`, `pointName`, `postName`, `responsible`. Las patrullas traen además `startedAt` (Inicio), `executedAt` (Fin), `executionStatus` (`IN_PROGRESS`, `COMPLETED`, `MISSING`, `PENDING`, con el mismo criterio de esa tabla) y `progress` (`6/8 hitos · PROT-01`). Para pedir solo patrullas: `type=PATROL`. |
| IF05 | `subjectName`, `company`, `responsible`, `description`, `reason` y `authorizedBy` salen solo si el campo del protocolo tiene rol semántico (`logbook_protocol_field.semantic_role`, V195). Sin rol salen `null`. `document` sale del campo con rol `IDENTITY_DOCUMENT`; si el protocolo no lo tiene, sigue la regla del identificador de Comando (el primer valor no vacío del registro, con el nombre de su campo como etiqueta). Los protocolos existentes no tienen roles: Comando no tiene pantalla para asignarlos (ver abajo). |
| IF06 | `connectivity` sale `UNKNOWN` y `lastCheckedAt` sale `null`: Comando no tiene telemetría de los equipos. `snapshotUrl` sale `null`. |
| IF07 | Necesita MediaMTX (`SGI_VIDEO_MEDIAMTX_*`). Sin MediaMTX responde `503`. Las cámaras que no alcanzan a registrarse en 4 s (`SGI_CLIENT_API_VIDEO_BUDGET_MS`) no salen en esa consulta. El permiso de MediaMTX queda atado a la ruta de la cámara y al vencimiento, no al usuario. |
| IF03, IF06, IF01 | Otros datos de CR §5 que Comando no registra salen `null`: `replacementEta` (5.4), `equipment` (5.5), `lastEvent` (5.11), `lastTestAt` (5.12), `maintenance` (5.13), `linkedComponentId` y `openVulnerability` (5.14). |
| IF08 | Solo imágenes (`STORED` o `ATTACHED`) de una novedad `APPROVED` o `FINALIZED` del alcance, o de una ejecución de Bitácora, hito de patrulla o consigna (`task_execution`) del alcance. Lo demás responde `404`. |

### Asignar roles semánticos de Bitácora (IF05)

Comando todavía no tiene pantalla para esto. Mientras tanto, un administrador de la base puede asignarlos en el protocolo vigente. Al versionar el protocolo en Comando, los roles se copian a la versión nueva (`BitacoraResource.cloneField`).

| Rol | Campo del contrato |
|---|---|
| `SUBJECT_NAME` | `subjectName` |
| `IDENTITY_DOCUMENT` | `document` (tipo según la opción o el nombre del campo: DNI, CE, pasaporte, credencial, placa, guía, serie, lote) |
| `COMPANY` | `company` |
| `RESPONSIBLE` | `responsible` |
| `DESCRIPTION` | `description` |
| `REASON` | `reason` |
| `AUTHORIZED_BY` | `authorizedBy` |

```sql
-- Un rol por campo y por protocolo. Revisar antes con: select id, name, field_type, semantic_role
--   from logbook_protocol_field where protocol_id = '<protocolo>' and instance_country_id = '<instancia>';
update logbook_protocol_field set semantic_role = 'SUBJECT_NAME'
 where id = '<campo>' and protocol_id = '<protocolo>' and instance_country_id = '<instancia>';
```

## 5. Registro de consultas y logs

- Cada consulta queda en `client_api_access` (V195), también las que terminan en error. Se registra:
  - la interfaz, el estado HTTP y el código;
  - la correlación y el `client_id` del token;
  - `X-User-Subject`, `X-User-Email`, el rol y la persona;
  - el punto o recurso, la cantidad de resultados y la duración.
- La tabla va aparte de `audit_event` para no llenar la pantalla Auditoría, porque el CCC consulta cada 15 a 60 s por usuario. Se purga cada 6 h lo que supera `SGI_CLIENT_API_ACCESS_RETENTION_DAYS` (90 días).
- Log de aplicación: `[SGI-CLT-API] <interfaz> status=<http> code=<código> corr=<correlación> client=<client_id> subject=<sub> role=<rol> items=<n> ms=<duración>`. Nunca se escribe el token.

## 6. Configuración

Todas las variables tienen valor por defecto. Con `docker-compose.produccion.yml` pasan al contenedor `SGI_CLIENT_API_ENABLED`, `SGI_CLIENT_API_MEDIA_KEY` y `SGI_CLIENT_API_MEDIA_BASE_URL`. Las demás toman su valor por defecto salvo que se agreguen al compose.

| Variable | Por defecto | Uso |
|---|---|---|
| `SGI_CLIENT_API_ENABLED` | `true` | Interruptor de emergencia: `false` responde `503` a todas las consultas. |
| `SGI_CLIENT_API_PROGRAM_CODE` | `SGI_CCC` | `program_code` que debe traer el token M2M. |
| `SGI_CLIENT_API_RATE_LIMIT_PER_MINUTE` | `120` | Consultas por minuto por usuario. |
| `SGI_CLIENT_API_STATEMENT_TIMEOUT_MS` | `15000` | `statement_timeout` de cada consulta a la base. |
| `SGI_CLIENT_API_NO_REPORT_MINUTES` | `0` | IF03: minutos sin reporte para `NO_REPORT` (0 = apagado). |
| `SGI_CLIENT_API_VIDEO_URL_TTL` | `PT10M` | Vigencia de IF07 (máximo 10 min). |
| `SGI_CLIENT_API_MEDIA_URL_TTL` | `PT5M` | Vigencia de IF08 (máximo 5 min). |
| `SGI_CLIENT_API_PLAN_URL_TTL` | `PT10M` | Vigencia de la imagen de IF09 (máximo 1 h). |
| `SGI_CLIENT_API_VIDEO_BUDGET_MS` | `4000` | IF07: tiempo máximo para registrar cámaras en MediaMTX. |
| `SGI_CLIENT_API_ACCESS_RETENTION_DAYS` | `90` | Retención de `client_api_access` (0 = no purgar). |
| `SGI_CLIENT_API_MEDIA_KEY` | vacía | **Secreto (OpenBao).** Llave HMAC de las URL firmadas de fotos y planos, de al menos 32 caracteres aleatorios. Vacía, Comando genera una al arrancar: sirve con un solo backend y, al reiniciar, vencen las URL emitidas. Con más de un backend es obligatoria y debe ser la misma en todos. |
| `SGI_CLIENT_API_MEDIA_BASE_URL` | vacía | Dirección pública https de Comando para esas URL. Vacía, se usa `SGI_EVIDENCE_PUBLIC_BASE_URL`. Si las dos faltan, IF08 e IF09 responden `503`. |

La API además usa la configuración que Comando ya tenía:

- `SGI_IDENT_ENABLED`, `SGI_IDENT_ALLOWED_HOSTS`, `SGI_INTERCONNECTIONS_CORE_RESOLVER_URL` y `SGI_INTERCONNECTIONS_ENVIRONMENT`, para validar el token;
- `SGI_VIDEO_MEDIAMTX_*` y `SGI_VIDEO_TOKEN_KEY` (secreto), para IF07;
- `SGI_SECELEC_SECRET_KEY` (secreto), para descifrar la credencial de la cámara al registrarla en MediaMTX;
- `SGI_EVIDENCE_PUBLIC_BASE_URL`.

### Incidentes

`SGI_CLIENT_API_INCIDENTS_ENABLED` habilita IF12–IF15 (por defecto `true`). `SGI_CLIENT_API_INCIDENTS_ROLES` admite los cinco roles internos de la sección 2. `SGI_CLIENT_API_INCIDENTS_MAX_AGE_DAYS` vale 7 y `SGI_CLIENT_API_INCIDENTS_PHOTO_MAX_BYTES` vale 5242880. Se admite una foto por novedad.

IF13 e IF14 requieren correo. El CCC debe enviar el campo `reportSeverity` de IF12 al crear la novedad. IF13 devuelve el comprobante original al reintentar. IF15 devuelve el estado actual, incluido `MISSING` si falta la foto declarada.

## 7. Lo que necesitan los otros programas

| Programa | Qué hace falta |
|---|---|
| IDENT | Credencial de integración del CCC (`client_credentials`) que emita tokens con `aud` `SGI_COM`, `program_code` `SGI_CCC` y los grupos `SGI_CCC_SGI_COM_0001` a `SGI_CCC_SGI_COM_0009`. La pidió el CCC en su CR a IDENT. |
| CORE | Importar el delta como ESCENARIO y registrar las nueve interconexiones `SGI_CCC_SGI_COM_0001_v001` a `0009_v001` y definir el binding de cada una por Instancia PE y ambiente: `HOST`, `PORT` y `BASE_PATH` de Comando; `AUTH_TYPE` `OAUTH2_CLIENT_CREDENTIALS`; `CREDENTIAL_REF` del CCC. |
| SGI_CCC | Ninguno: el CCC RC1 ya consume IF01–IF09 por CORE con el token M2M de IDENT. |
| Proxy / red | `/api/v1/client/` de Comando alcanzable desde el backend del CCC. `/api/v1/client/media/` y la URL pública de MediaMTX alcanzables desde los navegadores de los usuarios. |

Para IF12–IF15, IDENT agrega los grupos `SGI_CCC_SGI_COM_0012` a `SGI_CCC_SGI_COM_0015` a la credencial del CCC. CORE valida la numeración e importa el delta de incidentes como escenario antes de configurar los bindings por ambiente. SGI_CCC implementa el formulario, la captura de coordenadas, la subida opcional y el seguimiento. OpenBao solo requiere un alta si se usa una credencial nueva.

## 8. Vuelta atrás

1. **Inmediata, sin desplegar:** `SGI_CLIENT_API_ENABLED=false` y reiniciar el backend, o desactivar los bindings de las interconexiones en CORE (CR §11). El CCC muestra "SGI: Comando no disponible".
2. **Código:** volver a la imagen de la baseline. V195 solo agrega una tabla y una columna nullable, y puede quedarse. Si hubiera que quitarla, hay que hacerlo con una migración nueva, nunca editando `flyway_schema_history` a mano.

## 9. Pruebas

- `ClientApiHttpTest` (14 pruebas: token, encabezados, alcance por rol, cada interfaz, URL firmadas y límite por usuario):

```powershell
cd "<carpeta del repo>\backend"
$env:QUARKUS_DATASOURCE_JDBC_URL = "jdbc:postgresql://127.0.0.1:<puerto>/sgi_comando_test"
$env:QUARKUS_DATASOURCE_USERNAME = "<usuario>"
$env:QUARKUS_DATASOURCE_PASSWORD = "<clave de la base de prueba>"
$env:SGI_MINIO_ENDPOINT = "http://127.0.0.1:<puerto>"
$env:SGI_MINIO_ACCESS_KEY = "<usuario de MinIO de prueba>"
$env:SGI_MINIO_SECRET_KEY = "<clave de MinIO de prueba>"
$env:SGI_SOCKET_SOURCE = "sgi-comando"
$env:SGI_SOCKET_EVENT = "obsint.mensaje"
mvn -o test "-Dtest=ClientApiHttpTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-DargLine=--add-opens=java.base/java.lang=ALL-UNNAMED"
```

- Para incidentes y regresión, usa `-Dtest=ClientIncidentHttpTest,ClientIncidentDisabledHttpTest,ClientApiHttpTest,OperatorEvidenceResourceTest,OperationalReportPhotoTest`. Las suites de Operador necesitan el puesto y usuarios de prueba de `OperatorFixtures` y `sgi.operator.relief-uat-enabled=true` en el entorno de prueba.

- Prueba de extremo a extremo con el CCC real: `scripts/e2e/` (ver `docs/UAT.md`, sección CR-SGI_COM-0001).
