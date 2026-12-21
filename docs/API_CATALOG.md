# SGI: Comando — API / Interface Catalog v4.1

## Colaboradores de Inasistencia Programada

`GET /api/operation/points/{pointId}/programmed-absence-options`: consulta exclusiva de Inasistencia Programada. Devuelve una fila por empleado efectivo con su turno futuro publicado más próximo en el Punto, dentro de `(ahora, ahora + 14 días]`, respetando instancia-país y alcance del usuario. No modifica `/collaborators` ni `/effective-absence-options`. [Contrato y verificaciones](INASISTENCIA_PROGRAMADA_COLABORADORES.md).

## Sanciones de incidentes hacia DHO — SGI_COM_SIC_DHO_0001

Con `sanction.dho_v2.enabled=true`, se usa el registro único y el envío v2 por sanción/empleado. Incluye `reemplazantePersonaId` opcional y nullable, obtenido de la cobertura confirmada del incidente y conservado durante los reintentos. [Contrato v2](SGI_COM_DHO_SANCTIONS_v2.md). El párrafo siguiente describe el flujo legado cuando la bandera está apagada.

`SGI_COM_SIC_DHO_0001_IF01` envía por `POST` cada sanción generada al finalizar un incidente. CORE resuelve el binding de `/ops.api.dho/ws/sgi/empresa/sancion/registroComando`, el `SERVICE_TOKEN` y los reintentos. DHO debe confirmar la recepción para que SGI Comando finalice el incidente; un rechazo revierte la transacción local y se muestra como error funcional. El lote incluye todos los empleados seleccionados y sus `personaId`, sin cédula, evidencia ni reglamento. [Contrato completo](SGI_COM_DHO_SANCTIONS_v1.md).

## Foto de perfil de empleado desde DHO — SGI_COM_SIC_DHO_0002

`SGI_COM_SIC_DHO_0002_IF01` consulta por `POST` la foto de perfil usando únicamente `personaId`. CORE resuelve el binding de `/ops.api.dho/ws/sgi/empleado/foto`, el `SERVICE_TOKEN` y el timeout. SGI Comando valida el tipo y los bytes de la imagen y la expone a la pantalla de Asignaciones mediante `GET /api/assignments/employees/{employeeId}/photo`; no guarda el Base64 ni la imagen en base de datos o MinIO. El correo utilizado al crear tareas STC se obtiene localmente desde `employee_operational_snapshot.corporate_email`.

## Revisión de consignas propuestas desde SGI Operador — OPR-CNS-REVIEW-001

- `POST /api/consignment-review-requests/{requestId}/approve`: para `COORDINADOR_COMPANIA` y `ASISTENTE_COORDINACION`. Incorpora la propuesta a un protocolo del mismo punto. Si la versión elegida no es `BORRADOR`, crea o reutiliza el borrador de la serie. Conserva el original y registra protocolo, consigna, usuario, fecha y comentario de revisión.
- `POST /api/consignment-review-requests/{requestId}/discard`: para los mismos roles. Exige motivo, conserva la solicitud en histórico y no altera protocolos.
- Ambas operaciones son transaccionales, bloquean la solicitud durante la decisión y solo aceptan solicitudes `PENDING`.

## Foto de un reporte operativo (SGI Operador) — OPR-RPT-PHOTO-001

Cambio aditivo dentro de `SGI_OPR_SGI_COM_0002_IF02` (`POST /api/v1/operator/evidences`): sin interconexión nueva ni cambios de autenticación. Nuevo `targetType` **`OPERATIONAL_REPORT`** para la foto que el agente adjunta a un Incidente, Hallazgo o Vulnerabilidad.

- `eventId` y `targetId` = `reportId` del reporte (`POST /api/v1/operator/reports`); si difieren, 400.
- El reporte debe llegar antes que la foto. Si aún no llegó, **409** (reintentar desde el outbox). 400 si es de otro Puesto o si se envió con `photoCount=0`; 403 si lo creó otro agente.
- Una foto por reporte (`TOO_MANY_PHOTOS` en la segunda); mismas reglas de formato, tamaño, `sha256`, GPS (comparado con la ubicación del Puesto, solo aviso) e idempotencia por `clientEvidenceId`.
- Comando la muestra en Consola → detalle de la novedad (`GET /api/operation/events/{reportId}/evidences`). Mientras no llega y el reporte declara `photoCount`, se informa `source: MISSING`.
- Migración V88 agrega `OPERATIONAL_REPORT` a `ck_evidence_object_target_type`.


## Foto de referencia de una consigna nueva (SGI Operador) — OPR-CNS-PHOTO-001

Cambio aditivo dentro de `SGI_OPR_SGI_COM_0002_IF02` (`POST /api/v1/operator/evidences`): sin interconexión nueva ni cambios de autenticación. Nuevo `targetType` **`CONSIGNMENT_REQUEST`** para la foto que el agente toma en "Nueva consigna".

- `eventId` y `targetId` = `requestId` de la solicitud (`POST /api/v1/operator/consignment-review-requests`); si difieren, 400.
- La solicitud debe llegar antes que la foto. Si aún no llegó, **409** (reintentar desde el outbox). 400 si es de otro Puesto o si se envió con `hasPhoto=false`; 403 si la creó otro agente.
- Una foto por solicitud (`TOO_MANY_PHOTOS` en la segunda); mismas reglas de formato, tamaño, `sha256`, GPS (comparado con la ubicación del Puesto, solo aviso) e idempotencia por `clientEvidenceId`.
- Comando la muestra en Consignas → Ejecución → detalle de la solicitud (`GET /api/operation/events/{requestId}/evidences`). Mientras no llega y la solicitud declara `hasPhoto`, se informa `source: MISSING`.
- Migración V87 agrega `CONSIGNMENT_REQUEST` a `ck_evidence_object_target_type`.


## API interna de imágenes de incidentes — CSL IMG RC1

Contrato interno v1 de la web SGI_COM (sin nueva interconexión del ecosistema): POST/GET `/api/v1/incidents/{incidentId}/evidences` y GET `/api/v1/incidents/{incidentId}/evidences/{photoId}/content`. Multipart `section`, UUID `clientEvidenceId` y `file`; cinco imágenes por sección, JPEG/PNG/WebP, 5 MiB; autenticación y ámbito del incidente, idempotencia por UUID+contenido. Errores 400/401/403/404/409/503. Se conserva la API JSON de incidentes. [Contrato completo y validación](CSL_INCIDENT_IMAGES_2026-10-16.md).

**RC:** P0/P1 2026-09-27.

## `SGI_COM_CORE_0001_v001` — SGI_COM → CORE
Consume the effective versioned Impulse rules applicable to the SGI: Comando Instancia PE.

- SoR de los datos principales: `CORE`
- contractVersion: `v1`
- estado: `DESIGN` — **no implementada (2026-10-08):** las reglas viven por ahora en la tabla `impulse_rule` de SGI: Comando (ver OPR-IMPULSES-001). En CORE de desarrollo el ID `SGI_COM_CORE_0001_v001` hoy resuelve al catálogo de subdivisiones; CORE debe asignar otro ID antes de implementarla.

- `SGI_COM_CORE_0001_IF01` — `GET` `/v1/impulses/rules/effective` — Return the effective versioned Impulse rules for one Instancia PE/context.

## `SGI_COM_CORE_0002_v001` — SGI_COM → CORE
Resolve transversal Instance/Country context and master catalogs required by SGI: Comando.

- SoR de los datos principales: `CORE`
- contractVersion: `v1`
- estado: `UAT`

- `SGI_COM_CORE_0002_IF01` — `GET` `/api/v1/catalog/instance-countries?countryId={countryId}` — CORE Instance-Country record and country context
- `SGI_COM_CORE_0002_IF02` — `GET` `/api/v1/catalog/subdivisions?countryId={countryId}` and `/api/v1/catalog/subdivisions/geojson?countryId={countryId}` — Official subdivision catalog and GeoJSON geometries
- `SGI_COM_CORE_0002_IF03` — `GET` `/api/v1/catalog/companies` — Canonical Company catalog/identity/logo/status/source version
- `SGI_COM_CORE_0002_IF04` — `GET` `/api/v1/instance-countries/{instanceCountryId}/calendar-regulatory-profile` — Calendar/holidays and regulatory profile/version/effective dates
- aliases históricos: `SGI_COM__CORE__00001__V0001`, `SGI_COM__CORE__00001`

Campos mínimos de respuesta que SGI necesita en las interfaces implementadas:

- IF01 recibe el `countryId` de CORE y devuelve una lista de Instancias-País con `id`, `code`, `name`, `countryId`, `countryCode`, `countryName`, `locale`, `timezone` y `currency`. SGI selecciona el `code` configurado; el ID de instancia de CORE se conserva aparte del tenant local SGI.
- IF02 recibe `countryId` y devuelve `subdivisionType`, `subdivisionSingular`, `subdivisionPlural`, `datasetVersion` y `subdivisions[]` con `id`, `code`, `officialCode`, `name`, `type` y `typeLabel`. SGI consulta además el endpoint `geojson` con `Accept: application/geo+json`, asocia cada geometría por el ID exacto de provincia y verifica versión, cantidad e IDs antes de sincronizar. SGI considera ACTIVE las provincias devueltas y mantiene las asignaciones Zona/Región locales.
- IF03 devuelve el catálogo completo de compañías; SGI lo filtra por el `instanceCountryId` devuelto por IF01. Cada elemento contiene `id`, `code`, `name`, `description`, `logoUrl`, `companyType`, `instanceCountryId`, `sourceVersion` y `status`.

En UAT, el catálogo de CORE está publicado bajo `/api/v1/catalog` y responde a lecturas sin credencial de servicio en el ambiente observado. Las compañías se obtienen de `/companies` y SGI las filtra localmente por Instancia-País. La carga territorial consulta el catálogo de subdivisiones y su GeoJSON complementario; las demás interconexiones siguen el resolver genérico.

IF02 e IF03 deben devolver el catálogo completo de la Instancia–País en una sola respuesta. Los códigos oficiales/canónicos deben ser únicos y estables; si CORE cambia un UUID manteniendo el mismo código, SGI reata la referencia por ese código. En la primera reconciliación de datos UAT antiguos sin ID CORE, SGI también puede usar un nombre normalizado único cuando el código local todavía difiere del oficial. SGI conserva como inactivos los elementos omitidos y mantiene sus asignaciones Zona/Región y configuración operacional locales.

## `SGI_COM_CORE_0003_v001` — SGI_COM → CORE
Resolve the effective binding of any interconnection by interconnectionId + Instancia PE + environment.

- SoR de los datos principales: `CORE`
- contractVersion: `v1`
- estado: `UAT`

- `SGI_COM_CORE_0003_IF01` — `GET` `/api/v1/interconnections/{interconnectionId}/resolve` — Return target binding for one interface and context
- aliases históricos: `SGI_COM__CORE__00002__V0001`, `SGI_COM__CORE__00002`

## `SGI_COM_IDENT_0001_v001` — SGI_COM → IDENT
Validate service/user identity and obtain authorization context for SGI: Comando.

- SoR de los datos principales: `IDENT`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_IDENT_0001_IF01` — `POST` `/api/v1/identity/context` — Token introspection / identity and authorization context
- aliases históricos: `SGI_COM__IDENT__00001__V0001`, `SGI_COM__IDENT__00001`

## `SGI_COM_SIC_COM_0001_v001` — SGI_COM → SIC_COM
Reconcile the commercial master required for physical-security operation.

- SoR de los datos principales: `SIC_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_SIC_COM_0001_IF01` — `GET` `/api/v1/sgi-export/services` — Paged/versioned Client, Service, Point, Post, shifts, FHE and TIER snapshot
- aliases históricos: `SGI_COM__SIC_COM__00001__V0001`, `SGI_COM__SIC_COM__00001`

## `SIC_COM_SGI_COM_0001_v001` — SIC_COM → SGI_COM
Notify SGI: Comando of commercial Service/Point/Post lifecycle changes.

- SoR de los datos principales: `SIC_COM`
- contractVersion: `v1`
- estado: `UAT`

- `SIC_COM_SGI_COM_0001_IF01` — `POST` `/api/v1/inbound/sic-com/commercial-events` — Versioned commercial lifecycle event
  - Cada elemento `points[]` admite opcionalmente `companyCoreCatalogId` (UUID). SGI lo resuelve contra una Compañía local activa por `company.core_catalog_id` y devuelve en ese Punto `company: { coreCatalogId, sgiId }`.
  - Es una correlación de identificadores: no asigna la Compañía operativa al Punto ni modifica `point.company_id`.
- aliases históricos: `SIC_COM__SGI_COM__00001__V0001`, `SIC_COM__SGI_COM__00001`

## `SGI_COM_SIC_RRHH_0001_v001` — SGI_COM → SIC_RRHH
Read employee operational context for territory, assignments and supervision.

- SoR de los datos principales: `SIC_RRHH`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_SIC_RRHH_0001_IF01` — `GET` `/api/v1/employees` — Personnel by company/domain with employment state and pagination
- `SGI_COM_SIC_RRHH_0001_IF02` — `GET` `/api/v1/employees/{employeeId}/work-context` — Skills, certifications and unavailability intervals
- aliases históricos: `SGI_COM__SIC_RRHH__00001__V0001`, `SGI_COM__SIC_RRHH__00001`

## `SGI_COM_SIC_RRHH_0002_v001` — SGI_COM → SIC_RRHH
Submit auditable operational labor events produced by SGI.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_SIC_RRHH_0002_IF01` — `POST` `/api/v1/sgi-operational-events` — Idempotent labor consequence/request event
- aliases históricos: `SGI_COM__SIC_RRHH__00002__V0001`, `SGI_COM__SIC_RRHH__00002`

## `SIC_DHO_SGI_COM_0001_v001` — SIC_DHO → SGI_COM
Synchronize the ACTIVE/INACTIVE lifecycle of Seguridad Física personnel and their authoritative Persona–Compañía relationship into SGI: Comando.

- SoR de identidad laboral y Persona–Compañía: `SIC_DHO`
- contractVersion: `v1`
- estado SGI_COM: `UAT`
- estado end-to-end: `UAT_PARTIAL` hasta homologar/probar contraparte

- `SIC_DHO_SGI_COM_0001_IF01` — `POST` `/api/v1/inbound/sic-rrhh/employee-events` — evento maestro versionado de empleado.
  - Celular opcional: `mobilePhone` (formato internacional, `+` y 7–15 dígitos, sin separadores).
  - Se guarda en `employee_operational_snapshot.mobile_phone` mediante V159. Se recortan espacios externos; omitir el campo o enviar `null` conserva el valor anterior, y una cadena vacía se rechaza con 400.
  - Headers: `Authorization`, `X-Correlation-Id`, `X-Interconnection-Id`, `X-Contract-Version`, `Idempotency-Key`.
  - Campos: `employeeId?`, `personaId?`, `canonicalEmployeeId?`, `fullName`, `roleCode`, `employmentStatus`, `updatedFromSourceAt`, `companyCoreCatalogId?`, `companyCode?`, `separationReason?`, `separationEffectiveAt?`, `identificationNumber?`, `corporateEmail?`, `mobilePhone?`, `separationId?`, `dueToPointClosure?`, `genero?`, `birth_date?`, `employment_start_date?`.
  - Datos adicionales DHO: `genero` conserva el código fuente sin traducción; `birth_date` y `employment_start_date` se reciben en formato `YYYY-MM-DD`, se persisten en el snapshot y participan en la huella idempotente cuando están presentes. También se aceptan los aliases existentes `birthDate` y `employmentStartDate`.
  - En requests sin los nuevos datos de desvinculación, si `employmentStatus=INACTIVE`, RRHH puede enviar `separationReason`: `RESIGNATION`, `DISMISSAL`, `POINT_CLOSURE` u `OTHER`. `separationEffectiveAt` es ISO-8601 y, si se omite, se usa `updatedFromSourceAt`. Solo renuncia y despido alimentan el indicador de Rotación; un cierre de punto se conserva para auditoría pero se excluye del numerador.
  - Desvinculación detallada: si se proporciona `separationId` o `dueToPointClosure`, ambos son obligatorios, junto con `employmentStatus=INACTIVE`, `separationReason=RESIGNATION|DISMISSAL` y `separationEffectiveAt` explícita. `false` es un valor válido del indicador. Se reutilizan las reglas de `EmployeeSeparationService`: compañía por persona y membresía a la fecha efectiva, correcciones versionadas, deduplicación con bajas previas de ambos endpoints y protección de reingresos. No se crea un empleado desconocido ni se aplica compañía predeterminada. Una compañía explícita debe coincidir con la baja resuelta en SGI.
  - Omitir ambos campos nuevos o enviarlos como `null` conserva el flujo anterior y la huella idempotente anterior. La respuesta sigue siendo `accepted` y `correlationId`; permanecen la interfaz, cabeceras e interconexión `SIC_DHO_SGI_COM_0001_v001`.
  - Para un empleado **nuevo**, `companyCoreCatalogId` o `companyCode` identifica la Compañía fuente. Mientras DHO incorpora esos campos, si ambos se omiten SGI asigna temporalmente la Compañía predeterminada configurada (Kaibil).
  - Para un empleado ya existente, la omisión temporal de compañía conserva la compañía actual para compatibilidad de transición.
  - Una transición de `ACTIVE` a `INACTIVE` cierra la membresía activa y libera las asignaciones cuyo turno todavía no ha iniciado (`status=REMOVED`), conservando el turno en curso, los turnos pasados y su auditoría.
  - `Idempotency-Key` se persiste por Instancia PE: mismo key + mismo payload es retry seguro; mismo key + payload distinto responde conflicto.
- aliases de transición: `SIC_RRHH_SGI_COM_0001_v001`, `SIC_RRHH__SGI_COM__00001__V0001`, `SIC_RRHH__SGI_COM__00001`

## `SIC_DHO_SGI_COM_0005_v001` — SIC:DHO → SGI_COM

- `SIC_DHO_SGI_COM_0005_IF01` — `POST` `/api/v1/inbound/sic-dho/employee-separations` — baja confirmada por `personaId`, compañía resuelta en SGI, `separationId` estable y exclusión de rotación por `dueToPointClosure`.
- [Contrato y compatibilidad](DHO_EMPLOYEE_SEPARATIONS_v1.md).
- Receptor local implementado; registro/activación CORE y UAT con DHO pendientes.

## `IDENT_SGI_COM_0001_v001` — IDENT → SGI_COM
Consulta de empleados operacionales activos de SGI: Comando para IDENT.

- SoR de la respuesta operacional: `SGI_COM`
- contractVersion: `v1`
- estado SGI_COM: `UAT`

- `IDENT_SGI_COM_0001_IF01` — `GET` `/api/v1/employees?instanceCountryId={instanceCountryId}`.
  - Headers: `Authorization`, `X-Correlation-Id`, `X-Interconnection-Id`, `X-Contract-Version`.
  - `X-Interconnection-Id` debe ser `IDENT_SGI_COM_0001_v001`; no se aceptan aliases de RRHH/DHO.
  - Filtro obligatorio: `instanceCountryId`; debe coincidir con el contexto vigente de SGI: Comando.
  - Solo devuelve `employee_operational_snapshot.employment_status = 'ACTIVE'`; sin coincidencias responde `200` con `[]`.

## `SGI_COM_SIC_RRMM_0001_v001` — SGI_COM → SIC_RRMM
Read expected material resources/inventory for Point/Post operational configuration and Relevo.

- SoR de los datos principales: `SIC_RRMM`
- contractVersion: `v1`
- estado: `UAT_PARTIAL` (binding y autorización en RRMM pendientes de verificar en `DEVELOPMENT`)

- `SGI_COM_SIC_RRMM_0001_IF01` — `GET` `/dev.rrmm/api/v1/operations/movements/holdings?holderType=POSITION&holderReference={idPuesto}` — tenencias vigentes del puesto (activos identificados y materiales).
- `SGI_COM_SIC_RRMM_0001_IF02` — `GET` `/api/v1/operational-assets/points/{pointId}` — interfaz reservada para configuración del Punto; proveedor aún no verificado.
- aliases históricos: `SGI_COM__SIC_RRMM__00001__V0001`, `SGI_COM__SIC_RRMM__00001`

## `SGI_COM_SIC_RRMM_0002_v001` — SGI_COM → SIC_RRMM

- `SGI_COM_SIC_RRMM_0002_IF01` — `POST` `/dev.rrmm/api/v1/assets/control/integrations/sgi/handovers` — un reporte de relevo por activo con novedad; `GOOD` no se envía.
- Campos: `eventUid`, `assetCode`, `positionReference`, `reportedCondition`, `observation` opcional (máx. 2000), `reportedAt` opcional, `reporterReference` opcional (máx. 120), `reporterName` opcional (máx. 180) y `photoUrl` opcional.
- `eventUid` e `Idempotency-Key` son estables por relevo y código de activo. Mapeo: `WITH_ISSUE → OBSERVATION`, `MISSING → NOT_FOUND`; `DAMAGED` se conserva; `GOOD` se guarda solo en Comando. Sin novedades, entrega `NOT_REQUIRED`, sin llamadas a RRMM; las fotos siguen teniendo una URL guardada. `REPLACED` y `NOT_VERIFIED` se envían como `OBSERVATION`, explicando el estado original en el texto; Comando conserva el original.
- HTTP 2xx confirma cada activo; los errores usan los reintentos persistidos del reporte. Fotos conservadas en Comando, con `evidence_object.photo_url` generado al subir la foto (base del ambiente + `/api/v1/integration/rrmm/materials/{photoId}/photo`), independiente del envío.
- Foto de material: `GET /api/v1/integration/rrmm/materials/{photoId}/photo`, usando el UUID de `evidence_object.id`; responde con la imagen. El `photoUrl` saliente contiene solo el `object_key` (`evidence/yyyy/MM/eventId/photoId.ext`); RRMM añade su base de Comando del ambiente y `/` para obtener la imagen mediante la ruta `/evidence/...`.
- Estado: `UAT_PARTIAL`; contrato actualizado el 2026-11-17, pendientes binding/autenticación de CORE y verificación de recepción, deduplicación y pantalla RRMM. Detalle: `cambios/CONTRATO_INVENTARIO_OPERADOR_RRMM_v1.md`, sección 5.

## `SIC_RRMM_SGI_COM_0001_v001` — SIC_RRMM → SGI_COM
Provide SIC_RRMM with operational Company Point/Post catalog for MARE requirements.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `UAT`

- `SIC_RRMM_SGI_COM_0001_IF01` — `GET` `/api/v1/integration/rrmm/companies/{companyId}/points` — Points currently operated by Company
- `SIC_RRMM_SGI_COM_0001_IF02` — `GET` `/api/v1/integration/rrmm/points/{pointId}/posts` — Posts under selected Point

- `SIC_RRMM_SGI_COM_0001_IF03` — `GET /api/v1/integration/rrmm/persons/{personaId}/operational-structure` — compañías → clientes → puntos → puestos según alcances de persona_id e instancia. Requiere identidad técnica RRMM y headers v1. Contrato: `docs/RRMM_PERSON_OPERATIONAL_STRUCTURE.md`.
- aliases históricos: `SIC_RRMM__SGI_COM__00001__V0001`, `SIC_RRMM__SGI_COM__00001`


Combos por persona: interconexiones independientes `SIC_RRMM_SGI_COM_0002` a `0005`. Contrato: `docs/RRMM_PERSON_COMBOS.md`.

## `CJM_CON_SGI_COM_0001_v001` a `0004_v001` — CJM_CON → SGI_COM
Cajamarca PATRIÆ lee datos operativos de una persona y el catálogo de compañías y puntos (CR-CJM_CON-0003).

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN` (construido en SGI; falta CORE e IDENT)
- Acceso: token M2M de IDENT (`program_code CJM_CON`, scope = referencia de la interconexión). Encabezados `X-Correlation-Id`, `X-Interconnection-Id` y `X-Contract-Version: v1`. Errores `{code, message, correlationId, fields}`.

- `CJM_CON_SGI_COM_0001_IF01` — `GET /api/v1/integration/cjm-con/persons/{personaId}/current-assignment` — asignación de hoy (ASSIGNED o UNASSIGNED)
- `CJM_CON_SGI_COM_0001_IF02` — `GET /api/v1/integration/cjm-con/current-assignments?personaIds=` — compañía, punto y estado de hasta 100 personas
- `CJM_CON_SGI_COM_0002_IF01` — `GET /api/v1/integration/cjm-con/persons/{personaId}/operational-history` — COMPANY_CHANGE, POINT_CHANGE y SHIFT_CHANGE
- `CJM_CON_SGI_COM_0003_IF01` — `GET /api/v1/integration/cjm-con/persons/{personaId}/shifts-summary?from=&to=` — turnos planificados y trabajados, y horas trabajadas
- `CJM_CON_SGI_COM_0004_IF01` — `GET /api/v1/integration/cjm-con/companies?since=` — compañías con sus puntos activos

Contrato: `docs/INTEGRACION_CJM_CON.md`.

## `ATS_SGI_COM_0001_v001` — ATS → SGI_COM
Deliver a published .ats security architecture package to SGI: Comando/REGESEP.

- SoR de los datos principales: `ATS`
- contractVersion: `v1`
- estado: `UAT`

- `ATS_SGI_COM_0001_IF01` — `POST` `/api/v1/inbound/ats/packages` — Upload versioned .ats package and manifest
- aliases históricos: `ATS__SGI_COM__00001__V0001`, `ATS__SGI_COM__00001`

## `SGI_COM_ATS_0001_v001` — SGI_COM → ATS
Reconcile operational observations about security components/vulnerabilities with ATS design.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_ATS_0001_IF01` — `POST` `/api/v1/sgi-operational-observations` — Operational observation linked to ATS component/location
- aliases históricos: `SGI_COM__ATS__00001__V0001`, `SGI_COM__ATS__00001`

## `SGI_COM_SMC_0001_v003` — SGI_COM → SMC
Publish normalized operational facts used by SMC to calculate ID/KPIs.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_SMC_0001_IF01` — `POST` `/api/v1/operational-facts` — Idempotent normalized KPI fact
- aliases históricos: `SGI_COM__SMC__00001__V0001`, `SGI_COM__SMC__00001`

## `SGI_COM_SMC_0002_v001` — SGI_COM → SMC
Read current employee ID/KPIs used by Assignments and operational views.

- SoR de los datos principales: `SMC`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_SMC_0002_IF01` — `GET` `/api/v1/employees/{employeeId}/kpis/current` — Current ID and consumable KPI snapshot
- aliases históricos: `SGI_COM__SMC__00002__V0001`, `SGI_COM__SMC__00002`

## `SGI_COM_STC_0001_v001` — SGI_COM → STC
Create a work/case in STC for Incidents, Requirements and Activities while preserving SGI origin.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_STC_0001_IF01` — `POST` `/api/v1/tasks` — Create idempotent STC work case from SGI origin
- aliases históricos: `SGI_COM__STC__00001__V0001`, `SGI_COM__STC__00001`

## `SGI_COM_STC_0002_v001` — SGI_COM → STC
Read workflow status/progress/closure for an SGI-originated STC case.

- SoR de los datos principales: `STC`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_STC_0002_IF01` — `GET` `/api/v1/tasks/{taskId}` — Current STC task status/result
- aliases históricos: `SGI_COM__STC__00002__V0001`, `SGI_COM__STC__00002`

## `SGI_COM_VISINT_0001_v001` — SGI_COM → VISINT
Submit task evidence/photos for visual validation by VISINT.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_VISINT_0001_IF01` — `POST` `/api/v1/visual-reviews` — Create VISINT review
- aliases históricos: `SGI_COM__VISINT__00001__V0001`, `SGI_COM__VISINT__00001`

## `SGI_COM_VISINT_0002_v001` — SGI_COM → VISINT
Read VISINT review result for Impulse eligibility and audit.

- SoR de los datos principales: `VISINT`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_VISINT_0002_IF01` — `GET` `/api/v1/visual-reviews/{reviewId}` — PASS/FAIL/ERROR result and technical metadata
- aliases históricos: `SGI_COM__VISINT__00002__V0001`, `SGI_COM__VISINT__00002`

## `SGI_OPR_SGI_COM_0001_v001` — SGI_OPR → SGI_COM
Synchronize the mobile operator runtime context/configuration required for the active assignment.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_OPR_SGI_COM_0001_IF01` — `GET` `/api/v1/operator/runtime` — Assignment, Point/Post, protocols, consignments, patrols, bitacora, próximas acciones y mensajes pendientes
- `SGI_OPR_SGI_COM_0001_IF15` — `GET` `/api/v1/operator/incident-taxonomy?category={category}` — taxonomía canónica de subcategorías de incidentes administrada por SGI Comando
- `POST /api/v1/operator/patrol-executions` — inicio/finalización de Patrullas; las no programadas de secuencia flexible admiten hitos creados en campo con fotografía y GPS opcional. START y FINISH aceptan `executedAt` opcional (hora real en el teléfono; sin él se usa la hora de recepción). Un FINISH repetido de una patrulla ya finalizada devuelve su estado en vez de 409.
- `GET /api/v1/operator/patrol-executions` — consulta interna SGI Comando UI/backend del historial real de ejecuciones de Patrulla; aplica tenant, identidad del Operador y alcance RBAC por Compañía. No crea una nueva interconexión externa.
- `GET /api/v1/operator/patrol-map?assignmentId={assignmentId}` — entrega autenticada del plano ATS vigente del Punto asignado, sin caché, manteniendo el aislamiento por instancia-país. Headers: `X-ATS-Package-Id` (id del paquete ATS vigente), `X-ATS-Revision`, `X-ATS-Level`. Para dibujar los Hitos sobre el plano, el Operador usa `atsX`/`atsY` de cada hito del runtime (valores 0–1 relativos al ancho/alto de la imagen) solo si su `atsPackageId` es igual a `X-ATS-Package-Id`.
- `POST /api/v1/operator/logbook-records` — recepción idempotente de registros de Bitácora desde SGI Operador.
- `GET /api/v1/operator/logbook-records` — consulta interna para visualizar en SGI Comando los registros reales, filtrados por tenant, identidad y alcance RBAC.
- `GET /api/v1/operator/relief-evidence/{eventId}/{purpose}?assignmentId={assignmentId}` — lectura autenticada de evidencia de relevo previamente recibida.
- aliases históricos: `SGI_OPR__SGI_COM__00001__V0001`, `SGI_OPR__SGI_COM__00001`

## `SGI_OPR_SGI_COM_0002_v001` — SGI_OPR → SGI_COM
Submit idempotent operational executions, novelties and evidence captured by SGI: Operador.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `UAT_PARTIAL`

- `SGI_OPR_SGI_COM_0002_IF01` — `POST` `/api/v1/operator/executions` — Batch/idempotent operational events and evidence references
- aliases históricos: `SGI_OPR__SGI_COM__00002__V0001`, `SGI_OPR__SGI_COM__00002`

## `SGI_CLT_SGI_COM_0001_v001` — SGI_CLT → SGI_COM
Read client-visible operational information after SGI moderation/authorization.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_CLT_SGI_COM_0001_IF01` — `GET` `/api/v1/client/operational-items` — Approved/publishable novelties and client-authorized operational read model
- aliases históricos: `SGI_CLT__SGI_COM__00001__V0001`, `SGI_CLT__SGI_COM__00001`

## `SGI_CLT_SGI_COM_0002_v001` — SGI_CLT → SGI_COM
Submit client-originated Consigna proposals, incidents or requirements for SGI moderation/routing.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_CLT_SGI_COM_0002_IF01` — `POST` `/api/v1/client/proposals` — Client-originated proposal/request
- aliases históricos: `SGI_CLT__SGI_COM__00002__V0001`, `SGI_CLT__SGI_COM__00002`

## `SGI_COM_CM_CON_0001_v001` — SGI_COM → CM_CON
Request pre-shift attendance confirmation through Cajamarca Conmigo/IVR capability.

- SoR de los datos principales: `SGI_COM`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_CM_CON_0001_IF01` — `POST` `/api/v1/shift-confirmations` — Create attendance confirmation request
- aliases históricos: `SGI_COM__CM_CON__00001__V0001`, `SGI_COM__CM_CON__00001`

## `SGI_COM_CM_CON_0002_v001` — SGI_COM → CM_CON
Read the result of a pre-shift attendance confirmation.

- SoR de los datos principales: `CM_CON`
- contractVersion: `v1`
- estado: `DESIGN`

- `SGI_COM_CM_CON_0002_IF01` — `GET` `/api/v1/shift-confirmations/{requestId}` — Confirmation result
- aliases históricos: `SGI_COM__CM_CON__00002__V0001`, `SGI_COM__CM_CON__00002`

# OPR-ASSIGNMENT-001 - Selección temporal de asignación

`GET /api/v1/operator/runtime`

- Sin `assignmentId`: devuelve en `assignments` únicamente el turno en curso o, si no existe, el próximo turno cuyo inicio esté a un máximo de 59 minutos.
- Con `assignmentId`: valida nuevamente la misma ventana antes de entregar `relief`.
- Cada opción añade `endsAt` y `accessMode` (`CURRENT_SHIFT` o `EARLY_ENTRY`) de forma compatible.
- Más de una opción significa una ambigüedad real de planificación; el consumidor debe bloquear y solicitar corrección.

# OPR-CONSIGNMENT-CONTEXT-001 - Contexto parametrizado de Consignas

Consulta operativa CNS (solo lectura): `GET /api/consignments/compliances?dateFrom=AAAA-MM-DD&dateTo=AAAA-MM-DD` devuelve los cumplimientos `CUMPLIDA` de consignas pertenecientes a protocolos, con punto, puesto, agente, fecha, comentario y número de fotos. Aplica `instance_country_id` y alcance de compañías del usuario. El rango máximo es un año; no incluye propuestas ad-hoc, que conservan su flujo de revisión independiente.

`GET /api/v1/operator/runtime`

- `consignments[]` conserva el contrato existente y añade `code`, `protocolCode`, `protocolName`, `priority`, `applicationType`, `applicationDaysJson`, `applicationTimeFrom`, `applicationTimeTo`, `scopeType`, `acknowledgmentRequired`, `confirmationRequired`, `evidenceRequired`, `gpsRequired`, `observationRequired` y `expectedLocationMode`.
- La fuente oficial es el único Protocolo de Consignas `ACTIVO` de SGI Comando aplicable al Punto/Puesto de la asignación autorizada.
- La ampliación es aditiva y no introduce una nueva interconexión SITC ni cambia autenticación, topología o credenciales.

## Confirmación de cumplimiento

`POST /api/v1/operator/consignment-compliances`

- Registra el cumplimiento contra tenant, asignación autorizada, empleado autenticado, Protocolo y Consigna vigente.
- `executionId` es la clave idempotente: una repetición idéntica devuelve el acuse existente y una reutilización con contenido distinto responde `409`.
- Valida evidencia y observación cuando la parametrización las declara obligatorias.
- El resultado persistido se devuelve posteriormente en `lastComplianceResult`, `lastComplianceAt` y `lastComplianceUsername` dentro del runtime.


# OPR-EVIDENCE-LOCATION-001 - Ubicación GPS de las fotos y validación VISINT (no bloqueantes)

Cambio aditivo dentro de `SGI_OPR_SGI_COM_0001_v001` y `SGI_OPR_SGI_COM_0002_v001`: no hay interconexión nueva ni cambian autenticación, topología o credenciales.

**Regla general:** ni la ubicación ni VISINT bloquean al agente. Una foto fuera del radio o que VISINT marca "no cumple" se acepta igual. SGI Comando la registra y el supervisor la ve en Servicios → Punto → Operación.

## Qué envía SGI: Operador

Patrulla, Consigna y Bitácora: GPS en cada foto. `POST /api/v1/operator/evidences` (multipart), dentro de `metadata.items[]`:

| Campo | Tipo | Obligatorio | Uso |
|---|---|---|---|
| `latitude` | número (grados WGS84) | no | Se compara con la referencia de la tarea |
| `longitude` | número (grados WGS84) | no | Se compara con la referencia de la tarea |
| `accuracyM` | número (metros) | no | Precisión reportada por el teléfono; hoy solo se guarda |
| `capturedAt` | ISO-8601 | sí | Momento de la captura |
| `source` | `CAMERA` \| `GALLERY` | sí | `GALLERY` queda como marca informativa |

```json
{ "uploadBatchId": "…", "eventId": "…", "assignmentId": "…",
  "targetType": "PATROL_CHECKPOINT | CONSIGNMENT_EVIDENCE | LOGBOOK_FIELD | CONSIGNMENT_REQUEST | OPERATIONAL_REPORT", "targetId": "…",
  "items": [{ "clientEvidenceId": "…", "capturedAt": "2026-10-05T22:15:45Z",
              "latitude": -2.154490, "longitude": -79.952253, "accuracyM": 8, "source": "CAMERA", "sha256": "…" }] }
```

- La distancia se calcula con el GPS **de la foto**. `PATROL_CHECKPOINT_COMPLETED` también acepta `latitude`, `longitude` y `accuracyM`, pero solo como dato.
- Si la foto queda fuera del radio, la respuesta de la subida la acepta (`status: STORED`) e incluye `OUT_OF_RANGE` en `flags`.

Relevo: GPS en el evento. Las fotos del relevo (`PUT /api/v1/operator/relief-evidence/{eventId}/{purpose}`) son JPEG en crudo sin metadatos, así que el GPS va en `events[0]` del `RELIEF_SUBMITTED`:

```json
{ "type": "RELIEF_SUBMITTED", "eventId": "…", "assignmentId": "…", "…": "…",
  "latitude": -2.154490, "longitude": -79.952253, "accuracyM": 8 }
```

- Los tres campos son opcionales y se aplican a las 3 fotos del puesto (`station_0..2`).
- El acuse añade `stationVisintStatus`: `QUEUED_FOR_VISINT` si el Puesto valida con VISINT, `NOT_REQUESTED` si no. El campo `validationStatus` existente no cambia.

Sin GPS: si no se envían coordenadas, la tarea se registra igual y no se compara la ubicación.

## Referencia que entrega SGI Comando

En `GET /api/v1/operator/runtime?assignmentId=…`, para que la app pueda orientar al agente. `radiusM` ya viene resuelto:
1. el radio propio de la referencia (Hito, Consigna o Puesto), si lo tiene;
2. si no, el predeterminado de la instancia (Configuración → Radio GPS, `GET/PUT /api/settings/evidence-location`, entre 5 y 5000 m);
3. si nunca se configuró, 50 m (V168 crea la fila con 50; ya no hay variable de entorno).

Cada foto guarda la distancia y el radio con que se evaluó (`evidence_object.reference_distance_m` y `reference_radius_m`): cambiar el radio no altera los avisos pasados.

| Tarea | Dónde viene | Origen en Comando |
|---|---|---|
| Hito de patrulla | `patrols[].checkpoints[].latitude`, `longitude`, `radiusM` | Patrullas → Hito → Latitud/Longitud o "Capturar GPS en campo" |
| Consigna | `consignmentTasks[].latitude`, `longitude`, `radiusM`, solo si `expectedLocationMode = GPS` | Consignas → Aplicación → Ubicación esperada "Coordenadas GPS" |
| Bitácora | `logbookTasks[].latitude`, `longitude`, `radiusM` | Puestos → "Ubicación GPS del puesto" |
| Relevo | `relief.postLocation.latitude`, `longitude`, `radiusM` | Puestos → "Ubicación GPS del puesto" |

- Si una tarea no trae coordenadas, no tiene referencia y no se compara.
- `relief.postLocation` y `relief.stationVisint` van fuera de `configurationVersion`: cambiarlos en Comando no invalida un relevo en curso.

## Resultado para el agente

`GET /api/v1/operator/executions/{eventId}` y `GET /api/v1/operator/executions?patrolRunId=…` o `?groupId=…` (en el relevo, `groupId` = `eventId` del relevo):

| Campo | Valores |
|---|---|
| `outcome` | `NOT_REQUIRED`, `PENDING`, `VALIDATED`, `NOT_VALIDATED`, `TECHNICAL_ERROR` |
| `message` | Texto listo para mostrar. Siempre indica que el registro quedó guardado, por ejemplo "Hito registrado. VISINT la está validando; puede continuar." |
| `canRetake` | `true` cuando VISINT dijo "no cumple" en la última captura. Es una sugerencia, no una obligación (en el relevo siempre `false`) |
| `validation` | `status`, `result`, `reasonCode` y puntajes `quality` y `match`, informativos |
| `station` | Solo en el relevo: `station_0`, `station_1` o `station_2` |

- La app no debe esperar a VISINT para seguir: puede pasar a la siguiente tarea con `outcome = PENDING`.
- `matchThreshold` (umbral de coincidencia de VISINT) lo configura SGI Comando junto a las fotos estándar de cada tarea, y lo envía Comando. **SGI: Operador no lo envía.**

## Nueva captura y duplicados

- Mientras la última captura de la tarea está en cola de VISINT, con error técnico o "no cumple", **se acepta una nueva captura** (`captureNo` + 1). VISINT nunca bloquea.
- Solo una tarea ya validada por VISINT, o que no usa VISINT, se considera registrada. Volver a enviarla responde `409`:
  - "Este Hito ya fue registrado en la ronda";
  - "Esta evidencia ya fue registrada en el turno";
  - "Este campo ya fue registrado para este visitante".
- El relevo se recibe una sola vez por asignación ("La asignación ya tiene un relevo recibido", `409`).
- Reintentar el mismo `eventId` con el mismo contenido devuelve el acuse existente (idempotencia).

## Lo que ve SGI Comando

Servicios → Punto → Operación:
- **Lista:** columna VISINT (Cumple, No cumple, En revisión, Error) y columna Alertas ("Fuera del radio GPS").
- **Detalle:** "Coincidencia 0.96 de umbral 0.80" y "A 1.0 km del punto · radio 50 m".

# OPR-IMPULSES-001 - Impulsos adjudicados por SGI Comando (2026-10-08)

Cambio aditivo: **no hay interconexión nueva en CORE**. La app recibe el saldo dentro de `GET /api/v1/operator/runtime` (`SGI_OPR_SGI_COM_0003_v002`, ya registrada); los demás endpoints son internos de SGI Comando.

## Para SGI: Operador

`GET /api/v1/operator/runtime?assignmentId={assignmentId}`

- Añade el bloque `impulses` con el saldo del empleado autenticado: `employeeId`, `totalImpulses`, `index` (0–10), `performanceIndex` (índice de desempeño 0–100, entero: el ID de SMC que se ve en Asignaciones, `id_score` × 10; `null` si el agente aún no tiene ID), `impulsesPerTenth` (100), `maxLevel` (5.0), `skills[]` y `recent[]` (últimas 20 evaluaciones).
- `skills[]`: `code` (`ASISTENCIA`, `CONTROL_ACCESO`, `PATRULLAS`, `CRITERIO`, `TACTICA`, `PORTE`, `LIDERAZGO`, `ATENCION_CLIENTE`), `name`, `impulses`, `levelTenth`, `level`, `progressToNext` (con un decimal), `awards`, `lastAwardAt`, `ruleActive`.
- `recent[]`: `evaluationId`, `skillCode`, `skillName`, `ruleCode`, `description`, `sourceType`, `sourceId`, `decision` (`AWARDED`, `NO_AWARD`, `NOT_ELIGIBLE`), `reason`, `amount`, `visintStatus`, `occurredAt`, `evaluatedAt`.
- La app no calcula ni suma: muestra este bloque.

`GET /api/v1/operator/impulses` — el mismo bloque por separado. **No lo usa la app**; si en el futuro la llamara directamente, habría que registrarlo en CORE.

## Internos de SGI Comando (no van en CORE)

Roles de Comando (Presidencia, Direcciones, Jefatura Regional, Coordinación, Asistente, Supervisor); un Agente recibe `403`.

- `GET /api/impulses/rules` — reglas por versión: código, habilidad, acción, origen, si requiere VISINT, probabilidad, rango (mínimo–máximo), promedio de referencia, estado.
- `GET /api/impulses/evaluations?employeeId={id}&limit={n}` — evaluaciones del motor (máx. 500).
- `GET /api/impulses/employees/{employeeId}` — saldo de un Operador (mismo formato que el bloque `impulses`).

## Asignaciones — versiones de horario e histórico visual (2026-11-24)

`GET /api/assignments/week` conserva parámetros, autenticación y alcance territorial/Compañía. Agrega el campo aditivo `historicalShifts: ShiftDto[]` (mismo formato que `shifts`). Contiene las ocurrencias retiradas del rango solicitado con sus IDs, plantilla, horas y versión comercial originales. No contiene asignaciones activas ni se incluye en cobertura, horas de personal o validación de destinos. Los clientes anteriores pueden ignorarlo; el frontend nuevo tolera su ausencia con `[]`.

`shifts` y `assignments` siguen representando la operación vigente. Las filas visuales se forman con `historicalShifts` y `shifts`, pero las celdas asignables proceden exclusivamente de `shifts`. El horario anterior muestra «—» donde fue sustituido; la versión nueva aparece debajo y sin personal. El histórico anterior al corte sigue mostrando sus asignaciones conservadas.

Consultar semanas publicadas/cerradas no genera turnos nuevos. Consultar borradores no genera fechas anteriores a hoy con la plantilla actual. Los cambios de CRM se aplican en la escritura comercial, desde mañana, conservando el snapshot publicado. Si CRM cambia solo el código de un turno, o su rotación/ciclo, y conserva los días, horas y estado de los turnos, Comando conserva las ocurrencias futuras y no libera asignaciones o reasignaciones. V183 permite varias plantillas del mismo código, con unicidad solo para la activa.

## `SIC_RRMM_SGI_COM_0002_v001` — Compañías por persona

- Código/referencia CORE: `SIC_RRMM_SGI_COM_0002`; origen `SIC_RRMM`, destino `SGI_COM`, contrato `v1`.
- Interfaz única: `SIC_RRMM_SGI_COM_0002_IF01`.
- `GET /api/v1/integration/rrmm/persons/{personaId}/companies`
- Identidad técnica RRMM compartida; header de esta conexión obligatorio, con o sin `_v001`. Validación completa de persona y padres.
- Registro DEVELOPMENT: `docs/interconnections/development/SIC_RRMM_SGI_COM_0002.json`.

## `SIC_RRMM_SGI_COM_0003_v001` — Clientes por compañía

- Código/referencia CORE: `SIC_RRMM_SGI_COM_0003`; origen `SIC_RRMM`, destino `SGI_COM`, contrato `v1`.
- Interfaz única: `SIC_RRMM_SGI_COM_0003_IF01`.
- `GET /api/v1/integration/rrmm/persons/{personaId}/companies/{companyId}/clients`
- Identidad técnica RRMM compartida; header de esta conexión obligatorio, con o sin `_v001`. Validación completa de persona y padres.
- Registro DEVELOPMENT: `docs/interconnections/development/SIC_RRMM_SGI_COM_0003.json`.

## `SIC_RRMM_SGI_COM_0004_v001` — Puntos por cliente y compañía

- Código/referencia CORE: `SIC_RRMM_SGI_COM_0004`; origen `SIC_RRMM`, destino `SGI_COM`, contrato `v1`.
- Interfaz única: `SIC_RRMM_SGI_COM_0004_IF01`.
- `GET /api/v1/integration/rrmm/persons/{personaId}/companies/{companyId}/clients/{clientId}/points`
- Identidad técnica RRMM compartida; header de esta conexión obligatorio, con o sin `_v001`. Validación completa de persona y padres.
- Registro DEVELOPMENT: `docs/interconnections/development/SIC_RRMM_SGI_COM_0004.json`.

## `SIC_RRMM_SGI_COM_0005_v001` — Puestos por punto

- Código/referencia CORE: `SIC_RRMM_SGI_COM_0005`; origen `SIC_RRMM`, destino `SGI_COM`, contrato `v1`.
- Interfaz única: `SIC_RRMM_SGI_COM_0005_IF01`.
- `GET /api/v1/integration/rrmm/persons/{personaId}/companies/{companyId}/clients/{clientId}/points/{pointId}/posts`
- Identidad técnica RRMM compartida; header de esta conexión obligatorio, con o sin `_v001`. Validación completa de persona y padres.
- Registro DEVELOPMENT: `docs/interconnections/development/SIC_RRMM_SGI_COM_0005.json`.
## `SGI_OPR_SGI_COM_0051_v001` — alerta de coacción

`SGI_OPR_SGI_COM_0051_IF01`: `POST /api/v1/operator/duress/alerts`, resuelto por CORE. Recibe una alerta `DURESS_ALERT` con `eventId`, `assignmentId`, `postId`, `challengeId`, `outcome` (`INCORRECT` o `TIMEOUT`) y `triggeredAt`; responde con `acknowledgedEventIds`. No se envía el código ni la respuesta. SGI Comando conserva el evento de forma idempotente y lo presenta en Consola como alarma crítica de posible coacción. ID propuesto; requiere registro del binding en CORE antes de desplegar. Contrato detallado: SGI Operador `docs/DURESS_CORE_INTERCONNECTION_2026-12-02.md`.
## Asignaciones — publicaciones versionadas

`POST /api/assignments/plans/{planId}/revision` abre el Borrador separado de la publicación vigente; `DELETE` sobre la misma ruta lo descarta. Las escrituras de planificación sobre un plan publicado requieren esa revisión y solo admiten turnos cuyo inicio sea desde mañana en `America/Guayaquil`. La edición y el borrado no afectan las asignaciones que consume Operador. Lectores y rol CONSULTA reciben lo vigente, no las propuestas.

`POST /api/assignments/plans/{planId}/publish` valida y activa atómicamente una nueva versión. Devuelve `publicationVersion` y `expiredChanges`: las propuestas cuyo turno ya empieza hoy/pasado no se aplican. Un Borrador basado en operación obsoleta responde 409; una nueva indisponibilidad/solapamiento también impide publicar todo el conjunto. `plan.status` puede ser `DRAFT` para el editor de una revisión mientras el estado operativo persiste `PUBLISHED`. El plan agrega `publicationVersion`, `revisionId`, `editableFrom`, `modifiedBy`, `modifiedAt` y `draftStale`.

`GET /api/assignments/plans/{planId}/publications` devuelve versiones, estado activo, fecha/autor de publicación, último modificador y fecha de aplicación. `GET /api/assignments/plans/{planId}/publications/{version}` devuelve su snapshot inmutable. Ambas consultas exigen el alcance de Compañía. Los eventos de revisión conservan cada autor, fecha y valores anterior/nuevo; la publicación identifica al publicador por separado. Contrato y casos: [Publicaciones versionadas](ASIGNACIONES_PUBLICACIONES_VERSIONADAS.md).
