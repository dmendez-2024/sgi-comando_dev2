# SGI: Comando — Changelog

## SGI_COM — Relevo: foto de cuerpo completo de lado del saliente — 2026-12-23
- El relevo recibe la foto opcional `outgoing_side` (solo con saliente presente), además de `entrant_side`. `relief.sidePhotos` avisa a la app qué fotos de lado pedir, esté o no encendido VISINT Porte. Contrato en `docs/RELIEF_OPERATOR_API_V1.md`.
- VISINT Porte sigue revisando solo al entrante; la del saliente se guarda y se muestra en la galería del relevo.

## SGI_COM — Sorteo de puestos por grupo entre puntos (CMD-12) — 2026-12-22
- Servicios → Puestos: varios sorteos con nombre por cliente, con puestos de uno o varios puntos de la misma Compañía. Cada uno con su interruptor, detalle e historial; se ve desde todos sus puntos.
- Un puesto está en un solo sorteo, aunque esté inactivo; se libera solo al retirarlo. Un sorteo inactivo puede quedar sin puestos y conserva su registro e historial en «Sorteos sin puestos». Un cambio aplica desde el siguiente día operativo.
- El sorteo corre una vez por grupo y día. Solo cambia el agente efectivo: Asignaciones, publicación y proyección de 56 días no se modifican.
- Compatibilidad por código de turno: sin puestos compatibles el sorteo se guarda pero no se activa; con compatibilidad parcial informa los puestos sin compatible. Cada día registra los puestos sin intercambio y su motivo (`V255`).
- `V254` convierte las configuraciones por punto y conserva historial y resultados. IF03 mantiene su contrato, con una fila por punto de destino visible. Detalle en `docs/SORTEO_PUESTOS_GRUPOS.md`.
- Asignaciones: la proyección de 56 días ya no cambia un turno que el sorteo resolvió, igual que los que tocó Consola. Antes, editar otra fecha de una fila nocturna y publicar el mismo día del sorteo podía dejar vacío el turno de esa noche.

## SGI_COM — Consulta de lecturas LPR — 2026-12-18
- Nuevo `GET /api/v1/lpr/readings` para Presidente, Monitor y Director Nacional: lista paginada de `lpr_reading` con filtros `from`/`to` (últimas 24 h por defecto, máximo 31 días), `plate`, `cameraId`, `page` y `size`.
- Cada lectura trae `imageUrl` y `plateImageUrl`, que entregan el JPEG por `GET /api/v1/lpr/readings/{id}/image` y `/plate-image` con el mismo token y roles. No expone bucket ni claves de MinIO.
- El rol del proveedor (`CLIENTE` en el demo) no puede consultar. Contrato en `docs/INTEGRACION_LPR_ENTRANTE.md` §7.

## SGI_COM — Recepción de lecturas de placas (LPR) de un proveedor externo — 2026-12-17
- Nuevo `POST /api/v1/integrations/lpr/readings` (`LPR_SGI_COM_0001_v001`): recibe una lectura con los 33 campos del diccionario de datos LPR, la valida y la guarda en `lpr_reading` (`V245`). El cuadro completo y el recorte de la placa van a MinIO (bucket `sgi-lpr`) con su sha256.
- Autenticación con el access token de IDENT para SGI_COM (flujo de la web, `sgi-com-web`) y un rol de `sgi.lpr.roles`. Para el demo es `CLIENTE`, de forma temporal (`SGI-LPR-DEC-002`).
- Repeticiones: mismo `id` y mismo contenido → 200 `DUPLICATE`; mismo `id` con otro contenido → 409. `Idempotency-Key` debe ser igual al `id`. Límite de 600 envíos por minuto por remitente (429 con `Retry-After`) e interruptor `SGI_LPR_ENABLED`.
- Contrato `docs/INTEGRACION_LPR_ENTRANTE.md` y entrada en `sgi-comando-catalog.json`.
- Pendiente: rol exclusivo en IDENT, registro en CORE, asociación cámara → punto, presentación en Consola y retención de imágenes.

## SGI_COM — Monitorista asignado del CCC: interconexión 0016 — 2026-12-10
- El monitorista asignado por turno (`GET /api/v1/client/monitor`, tabla `client_monitor_assignment`, `V230`) usa `SGI_CCC_SGI_COM_0016_v001` (IF16), antes `0019`, para que la secuencia `SGI_CCC → SGI_COM` no tenga huecos.
- `docs/PLAN_COMUNICACION_SGI_CLIENTE.md`: Adjuntos, Gestión y Fotos pasan de `0016`–`0018` a `0017`–`0019` (aún sin implementar).
- `InterconnectionIds.CCC_MONITOR_ASSIGNMENT`, `sgi-comando-catalog.json`, `SGI_COM_INTERCONNECTION_CATALOG.json`, contrato `SGI_CCC_SGI_COM_0001_v001.openapi.yaml`, `CLIENT_API_V1.md`, `INTERCONNECTIONS.md` y pruebas. CORE e IDENT deben registrar `SGI_CCC_SGI_COM_0016` (no `0019`).

## SGI_COM — Incidentes: selección única de colaborador para cobertura — 2026-12-03
- «Colaboradores involucrados» usa radios cuando se habilita «Cobertura / Reasignación» (inasistencia programada o efectiva), incluso sin sanción; los demás incidentes conservan las casillas múltiples.
- Cambiar a cobertura con varios colaboradores exige elegir uno, sin conservar automáticamente el primero. El formulario impide guardar esa selección múltiple y exige exactamente uno para finalizar; al volver a un incidente sin cobertura permite añadir más colaboradores.
- Se conserva el formato del request con `collaboratorIds` y `collaboratorNames` como arrays. Cambio de interfaz, sin ampliar las reglas del backend. Pruebas: `npm run test:incident-collaborators` con Vite activo y Playwright/Chromium disponibles.
- Validación: TypeScript, tokens canónicos, compilación Vite y verificación de dist aprobados; 5 pruebas de navegador aprobadas (múltiple sin cobertura, única en ambos modos sin sanción, teclado, cambio de tipo y borradores anteriores con selección múltiple).

## SGI_COM — Sanciones DHO: persona reemplazante del incidente — 2026-12-03
- El request v2 incorpora `reemplazantePersonaId`, resuelto desde la cobertura confirmada del incidente y el `persona_id` del reemplazante en el mismo tenant; se envía `null` cuando no hay reemplazo asociado a ese sancionado.
- Los incidentes nuevos conservan el empleado efectivo antes de aplicar la cobertura. La resolución se fija al preparar el primer envío, incluido `null`, para mantenerla en los reintentos; V206 agrega las columnas de respaldo en `sanction`.
- Sin cambios de cabeceras, interconexión, respuesta, selección de cobertura/ADELANTO ni formato legado. Contrato: `docs/SGI_COM_DHO_SANCTIONS_v2.md`.
- Validación: 49 pruebas aprobadas en copia aislada y PostgreSQL de pruebas, sin llamadas a DHO. V206 pendiente de aplicar en los ambientes.

## SGI_COM — Comunicación: Monitores y Coordinadores como destinatarios, y mensajes recibidos en la web — 2026-12-03
- Destinatarios (`CommunicationRecipients`): además de Agente, Supervisor y Escolta, entran los cargos de Monitor ("Monitor", "Agente de Consola de Monitoreo Senior") y de Coordinador (cargo de DHO que contiene "coordinador", mismo criterio que los responsables de Compañía). El Asistente de Coordinación no entra. Supervisor = cargo de Supervisor o turno en un puesto de coordinación; el Monitor y el Coordinador nunca cuentan como supervisores.
- Lista "Todos" de Comunicación (`GET /api/communication/conversations`): además de las conversaciones que inició el usuario (`side=OWNER`), lista las que otro usuario le envió (`RECIPIENT`) y la sala Cajamarca con sus unidireccionales (`BROADCAST`). Al usuario se le reconoce como destinatario por su persona_id y sus fichas activas (`ReceivedConversations`). Lo recibido no depende de su alcance; con compañía, solo esa; con cliente, punto o puesto no se lista.
- El destinatario ve lo mismo que en SGI Operador: solo los mensajes visibles para él, con la dirección invertida, y la sala Cajamarca sin datos del remitente. Puede responder sin turno (`reply` sin exigir turno), marcar leído (recibo READ con `read_via=WEB`) y descargar adjuntos. No puede cerrar la conversación del dueño; la sala es de solo lectura (409 `READ_ONLY`). `ConversationItem` suma `side`; `ConversationDetail` suma `side` y `canReply`.
- Campana: alerta `COMUNICACION_RECIBIDO` («Mensaje de …») por conversación recibida o sala con mensajes sin leer.
- Web: etiqueta «Recibido» en la lista, encabezado del chat según el lado, sin «Cerrar conversación» en lo recibido y aviso de solo lectura en la sala o si el remitente cerró.
- Validación: compilación de `backend/src/main` y `src/test` con JDK 21 y `tsc -b` del frontend. `CommunicationRecipientsTest` (3 pruebas) aprobado. `CommunicationFlowTest.elDestinatarioVeYRespondeEnLaWeb` y el ajuste de `CommunicationShiftsQueryTest` requieren PostgreSQL y quedan por correr con Maven.

## SGI_COM — Client API IF04: agenda pendiente y no realizada en `/orders` — 2026-12-03
- `/api/v1/client/orders` lista también las patrullas y consignas del turno que todavía no tienen registro. Antes solo salían las que tenían `patrol_execution`, omisión o `consignment_compliance`, por eso los cards de Consignas y Patrullas del SGI Cliente quedaban sin las pendientes ni las no realizadas por el agente en el denominador.
- La agenda es la del cierre del turno (`ShiftSyncService`) y de las sanciones del sistema: ventanas de patrulla programada × asignación de plan publicado; consignas vigentes del Punto/Puesto, una por turno («todo el tiempo») o una por rango (calendario). Sale `PENDING` antes del fin de la ventana y `MISSED` después; una ventana con ejecución, omisión, cumplimiento (de cualquier resultado) o foto de evidencia no sale como agenda, así no se cuenta dos veces.
- Archivo: `ClientOrderQueries` (dos fuentes nuevas en la unión de llaves). Contrato sin campos nuevos; sin migración ni cambio de interconexión. SGI Cliente no requiere cambios.
- Validación: compilación (etapa build del Dockerfile) y SQL contra la base local (semana 09–15/11: 321 consignas y 129 patrullas de agenda; las 30 ejecuciones y 4 cumplimientos existentes excluyen sus ventanas). `ClientApiHttpTest`: 14 pruebas, 0 fallos, sobre PostgreSQL limpio migrado por Flyway; la prueba de IF04 siembra una consigna de Punto sin registrar por el Agente del otro Puesto (PENDING), una patrulla programada con la ventana vencida (MISSED) y otra por empezar (PENDING), y valida el total (7) y el orden por hora sin depender de la tolerancia del relevo.

## SGI_COM — Client API: renumeración de las interconexiones de incidentes del CCC — 2026-12-03
- `0015`→`0012` (catálogo), `0016`→`0013` (creación), `0017`→`0014` (foto) y `0018`→`0015` (seguimiento). `InterconnectionIds`, `sgi-comando-catalog.json`, `docs/interconnections/*` y los documentos del CCC usan la numeración nueva. `ClientIncidentResource` no cambia (usa las constantes).
- Cambio de contrato: el CCC, CORE e IDENT deben pasar a la numeración nueva en la misma ventana; con números distintos Comando responde `UNKNOWN_INTERCONNECTION` o `401 INVALID_SERVICE_TOKEN` en los incidentes. IF01–IF11 no cambian.
- `client_api_access.interface_id` conserva los códigos viejos en los registros anteriores (auditoría, se purgan a los 90 días).
- `docs/PLAN_COMUNICACION_SGI_CLIENTE.md`: Adjuntos, Gestión y Fotos pasan de `0012`–`0014` a `0016`–`0018`.

## SGI_COM — Empleados: id_score obligatorio y valor inicial cero — 2026-11-25
- V186 convierte únicamente los `id_score` nulos de `employee_operational_snapshot` a 0 y establece `NOT NULL DEFAULT 0`, conservando los puntajes existentes.
- La entidad inicializa `idScore` en `BigDecimal.ZERO` para las altas de DHO y otros inserts mediante Hibernate. Las actualizaciones del perfil conservan el puntaje ya calculado.
- Validación: SQL en tabla temporal (backfill, valor previo, default y rechazo de nulos en insert/update) y `RrhhEmployeeContactsPersistenceTest` aprobado en una copia aislada de HEAD más este cambio y PostgreSQL de pruebas. La compilación del workspace encontró referencias incompletas a `assistantEmployeeId2` en los cambios de Compañías en curso; esos archivos no se modificaron para esta tarea. La migración queda pendiente de aplicar en los ambientes de ejecución.

## SGI_COM — DHO: diagnóstico de actualización de nombres — 2026-11-23
- `employee-events` incorpora trazas JSON `employee_event` con correlación, clave, identidad de persona/empleado, tenant, nombres recibidos/previos/resultantes, motivo, HTTP y confirmación transaccional. No registra tokens ni `Authorization`; la respuesta del endpoint se conserva.
- Se registra commit/rollback con `TransactionSynchronizationRegistry`; los errores anteriores a la deserialización se observan desde un filtro de recepción/respuesta limitado a la ruta.
- Surefire utiliza el gestor de logs de Quarkus desde el arranque para que las pruebas capturen las trazas reales.
- Diagnóstico y propuesta condicionada a evidencia: `docs/DHO_DIAGNOSTICO_CAMBIO_NOMBRE.md`. Fecha igual permite actualizar; una fecha anterior se ignora; un nombre distinto con la misma clave produce conflicto. Sin cambio funcional de estas reglas ni despliegue al ambiente.
- Validación: 30 pruebas aprobadas (5 de diagnóstico y 25 de regresión), con PostgreSQL aislado; actualización con fecha igual, HTTP, correlación, commit/rollback y ausencia de credenciales en trazas.

## SGI_COM — DHO: desvinculación detallada en employee-events — 2026-11-23
- `employee-events` admite `separationId` y `dueToPointClosure` como campos opcionales; si cualquiera se proporciona, exige ambos, estado INACTIVE, motivo renuncia/despido y fecha efectiva explícita.
- Reutiliza el servicio y ledger de desvinculación: compañía histórica por persona en SGI, correcciones, deduplicación entre ambas rutas y protección de reingresos. No cambia cabeceras, respuesta, interfaz ni ID de interconexión.
- Los requests anteriores conservan comportamiento y hash; cada ruta mantiene su receipt. Sin migración adicional a V161 ni cambios en CORE.
- Validación: 25 casos distintos aprobados en PostgreSQL aislado (24 en la suite seleccionada y 1 caso adicional de rollback por compañía incorrecta). Sin entrega real desde DHO.

## SGI_COM — VISINT: reintento automático de ERROR_VISINT y de 5xx durante el arranque — 2026-11-19
- `ERROR_VISINT` (error interno de VISINT; la guía lo responde como HTTP 500) ya no deja la revisión en `ERROR_FINAL` al primer intento: se trata como VISINT no disponible y el worker lo reintenta en segundo plano con la espera creciente de siempre (30 s, 1, 2, 4 min) hasta `sgi.visint.max-attempts` (5). Agotados los intentos queda `ERROR_FINAL` con el motivo en `last_error`. Otro `ERROR_*` sigue siendo falla técnica final. No bloquea al agente.
- Toda respuesta HTTP 5xx, 429 o 408 se reintenta aunque traiga cuerpo con `status`: VISINT, al reconstruir su contenedor, responde 503 con cuerpo mientras carga los modelos de IA, y antes ese cuerpo podía leerse como veredicto y cerrar la revisión. Ventana de reintentos con 5 intentos: ~7,5 min desde el primero.
- Archivos: `HttpVisintAdapter` (`review`, `parseResult`, `retryable`), `docs/API_CONTRACTS.md`, `docs/VISINT_ESTADO_IMPLEMENTACION.md`. Sin migración ni cambios de interconexiones.
- Pruebas: `HttpVisintAdapterTest` (`visintInternalErrorIsRetried`, `structuredErrorWithHttp500IsRetried`, `warmingUp503WithBodyIsRetried`, `transientHttpCodesAreRetryable`).

## SGI_COM — VISINT: campo domain y validación de rostro del relevo — 2026-11-18
- VISINT recibe el campo obligatorio `domain` (`site`, `face`, `credential`, según la Guía de integración VISINT) en cada revisión; las existentes envían `site` (sin cambio de comportamiento).
- Nuevo: con `operational_setting.visint.relief_face.enabled = 'true'` en la instancia (solo por base; umbral en `visint.relief_face.match_threshold`, 0.60 por defecto), la foto `entrant_face` del relevo queda como ejecución `RELIEF_FACE_CAPTURED` con una revisión `FACE`. El worker consulta la foto del empleado en DHO (mismo adaptador que Asignaciones, sin guardarla) y la envía como referencia. No bloquea el relevo, no cambia la respuesta a SGI: Operador y no se muestra al agente.
- Tolerancia a fallas: la revisión de rostro se registra tras confirmar el relevo (`AFTER_SUCCESS`, transacción propia); si falla, el relevo queda guardado igual. En el worker, un error no previsto en una revisión cuenta como intento con espera y no frena al resto del lote. Cualquier falla al consultar DHO se reintenta.
- Archivos: `ValidationType`, `VisintPort`, `HttpVisintAdapter`, `MockVisintAdapter`, `FaceReferenceSource`, `VisualReview`, `VisualReviewService`, `VisualReviewWorker`, `ReliefFaceReviews`, `OperatorResource`, `OperatorExecutionResource`, `OperationResource`, `application.properties`, `V164__relief_face_visint.sql` (V152–V163 ya están ocupadas en sgiComandoDev), `docs/API_CONTRACTS.md`. Migración aditiva (columnas con valor por defecto, CHECK e índice ampliados).
- Pruebas: `ValidationTypeTest`, `FaceReferenceSourceTest`, `MockVisintFaceTest`, `HttpVisintAdapterTest` (SITE/FACE), `ReliefFaceReviewsTest`, `ReliefFaceVisintFlowTest` (integración). Unitarias correctas; la de integración requiere PostgreSQL + MinIO y no se ejecutó en esta PC.
- Pendiente: acordar el campo con VISINT; mostrar la foto de referencia de DHO en el detalle de Operación.

## SGI_COM — CNS vista unificada de consignas ad-hoc — 2026-11-13
- Los cumplimientos `CUMPLIDA` permanecen en la fuente canónica `consignment_compliance` y se muestran dentro del filtro **Consignas ad-hoc** con Estado **Completada** y Resultado **Cumplida**. Se eliminan el botón, la opción de Tipo y el indicador independientes de “Cumplidas”.
- La consulta de propuestas pendientes y la de cumplimientos siguen siendo fuentes distintas; solo las propuestas conservan las acciones de aprobar y rechazar. Sin cambios de API, base de datos ni interconexiones.
- Archivos: `frontend/src/pages/ConsignasExecution.tsx`, `frontend/src/styles.css`. Validación: compilación del frontend.

## SGI_COM — CNS consulta de consignas cumplidas y progreso de patrullas — 2026-11-12
- RC de consulta operativa: `GET /api/consignments/compliances` lee cumplimientos `CUMPLIDA` del registro canónico, con rango de fechas, tenant y alcance por compañía. Operaciones → Consignas los presenta separados de las propuestas ad-hoc, con agente, punto, puesto, fecha y cantidad de fotos declaradas. Las fotos individuales viajan como ejecuciones de evidencia separadas y todavía no están vinculadas a este detalle. No cambia el flujo de aprobación de propuestas ni el contrato de envío de SGI Operador.
- Corrección: el contador y los eventos de patrullas incluyen los hitos recibidos en `task_execution` además de los registros heredados en `patrol_checkpoint_execution`; se cuentan hitos distintos de la ronda, sin duplicar reintentos.
- Archivos: `ConsignmentComplianceQueryResource`, `OperatorResource`, `V147__consignment_compliance_query_index.sql`, `frontend/src/api.ts`, `frontend/src/pages/ConsignasExecution.tsx`, `frontend/src/styles.css`, `frontend/src/utils/exportCsv.ts`, `docs/API_CATALOG.md`. Migración aditiva de índice, sin transformar datos.
- Validación: frontend `npm run build` y backend `docker build -f backend/Dockerfile` correctos. Prueba integrada con datos de DEV pendiente.

## SGI_COM — Plano ATS del Operador: id del paquete vigente — 2026-11-04
- PERMITIDO (SITC-NOM-001 §6.1). `GET /api/v1/operator/patrol-map` agrega el header `X-ATS-Package-Id` con el id del paquete ATS vigente del Punto.
- Motivo: el runtime ya envía por Hito `atsX`/`atsY` (0–1 relativos a la imagen) y `atsPackageId`, pero el Operador no podía saber si el plano descargado era la misma revisión sobre la que se marcó el Hito. Con este header descarta los pines de otra revisión, igual que la web (`Services.tsx`).
- Archivos: `OperatorResource.patrolMap`. Sin migración. Sin interconexiones nuevas/modificadas/retiradas (0/0/0): header adicional en el mismo endpoint, compatible con la versión actual de SGI Operador. Rollback: versión anterior de `OperatorResource.java`.

## SGI_COM — Patrullas: hora real del teléfono y FINISH reenviable — 2026-11-04
- PERMITIDO (bug de sincronización sin conexión, SITC-NOM-001 §6.1). `POST /api/v1/operator/patrol-executions` acepta `executedAt` opcional (ISO-8601) en START y FINISH y lo guarda como `started_at` / `finished_at`. Sin `executedAt` se usa la hora de recepción (compatibilidad con la versión actual de SGI Operador). Se rechaza una fecha inválida o más de 5 minutos en el futuro.
- Las validaciones de turno usan la hora real: un FINISH sincronizado después del turno ya no se rechaza si la patrulla terminó dentro del turno.
- Un FINISH repetido de una patrulla ya finalizada devuelve su estado (`COMPLETED`) en vez de 409, para los reintentos de la cola sin conexión. Se verifica que la ejecución pertenezca a la asignación y al empleado.
- Archivos: `OperatorResource.submitPatrol`, `parsePatrolExecutedAt`; test nuevo `PatrolStartFinishTest`. Sin migración; la hora de recepción sigue en `created_at` / `updated_at`.
- Sin interconexiones nuevas/modificadas/retiradas (0/0/0): mismo endpoint, campo opcional. Requiere que SGI Operador envíe `executedAt` para aprovecharlo. Rollback: versión anterior de `OperatorResource.java`.

## SGI_COM — Decisión de consignas propuestas desde SGI Operador — 2026-10-29
- Coordinación de Compañía y Asistencia de Coordinación pueden aprobar o descartar propuestas pendientes desde su detalle.
- La aprobación permite corregir título e instrucción y seleccionar un protocolo del mismo punto; la incorporación siempre ocurre sobre una versión borrador para preservar la inmutabilidad de versiones publicadas.
- Se agregó trazabilidad entre solicitud, protocolo destino y consigna creada, además de usuario, fecha y comentario de revisión.
- El descarte exige motivo y conserva la solicitud en histórico.
- Controles: alcance por compañía, máximo de 20 consignas, decisión concurrente e idempotencia.

## SGI_COM — Sesión IDENT sin perder formularios — 2026-10-23
Responsable: Maria Burgos.
- PERMITIDO (bug UX, SITC-NOM-001 §6.1). La renovación silenciosa ya existía (3e056e1); se completa:
- `frontend/src/api.ts`: si el token venció o está por vencer, se renueva antes de llamar. Con la sesión de IDENT terminada ya no se recarga la página (`startLogin()`): se avisa sin recargar ("Volver a ingresar" / "Seguir en la pantalla").
- `frontend/src/security/identAuth.ts`: `notifySessionEnded()` y renovación al volver a la pestaña o despertar el equipo.
- Sin cambios en IDENT, backend, roles ni duración del token. Sin cambios de interconexiones/SITC. Rollback: versión anterior de ambos archivos.

## SGI_COM — Botón "atrás" sin pantalla en blanco — 2026-10-23
Responsable: Maria Burgos.
- PERMITIDO (bug de navegación, SITC-NOM-001 §6.1): al entrar desde IDENT Plataformas, "atrás" mostraba una pantalla en blanco (quedaba en el historial la página que salía a IDENT y el navegador la restauraba vacía desde su caché).
- `frontend/src/security/identAuth.ts`: `startLogin()` usa `location.replace` (la página de salida no queda en el historial); si el navegador restaura una página sin token (`pageshow` persistido), se recarga.
- Sin cambios de seguridad, roles, backend ni interconexiones/SITC. Rollback: versión anterior de `identAuth.ts`.

## SGI_COM — CSL IMG RC1 — 2026-10-19

Corrección de alcance: retirados los cuatro scripts auxiliares de imágenes/fixtures de scripts/uat. La aceptación se realiza desde Consola con sesión y catálogos existentes, sin insertar usuarios, instancias ni UUID fijos. Los resultados técnicos previos se mantienen como historial, no como validación visual de la pantalla.
Baseline: `79e5e5d67718e898442a57a7cc3445f4bf4df564`. Aceptación UAT de Sistemas pendiente.
- CSL-IMG-001 | APROBADO EN ALCANCE SOLICITADO | Persistir fotos de incidentes en MinIO/evidence_object y consultarlas al reabrir/finalizar. CR-SGI_COM-CSL-0001.
- Archivos: IncidentEvidenceResource, IncidentNotificationResource, EvidenceObject; frontend api, IncidentNotificationPanel, PhotoEvidenceGallery, ConsolaMonitor; migración nueva V85 sin modificar migraciones previas.
- Validación: builds frontend/backend, 33 comprobaciones HTTP, fallo de almacenamiento y restricción de contexto del Operador. JUnit/UAT navegador pendientes. [Detalle y reversión](CSL_INCIDENT_IMAGES_2026-10-16.md).
- Otros programas ninguno; interconexiones nuevas/modificadas/retiradas 0/0/0. Sin cambios de interconexiones/SITC; sin despliegue remoto.

## 2026-09-07 — Modelo Maestro v0.1
- Renombrado SGI: Administrador → SGI: Comando.
- Adoptado branding/logo SGI: Comando.
- Definido CORE → Instancia–País como raíz obligatoria.
- Definido SGI-01 Compañías: identidad, estructura, estados, capacidad, membresía primaria.
- Definido SGI-02 Servicios: fuente SIC: COM, turnos/FHE read-only, versionado y preparación de cambios.
- Definido SGI-03 Puntos: fuente SIC: COM, Compañía obligatoria, ATS/REGESEP preparados, Punto puede cambiar de Servicio conservando identidad.
- Definida Dotación Humana actual/proyectada y flujo `Cambio requerido`.
- Iniciado diseño SGI-04 Puestos.
- Registradas interconexiones CORE, CCS, SIC: COM, SIC: RRHH, SIC: RRMM y ATS para SITC.

- SGI-04 Puestos cerrado v0.1: FHE a dos decimales, nomenclatura Formato/Personalizado, tipos ACC/PAT/VIG/MIX, 8 habilidades 0–5, múltiples fotografías y regla de nueva identidad al cambiar de Punto.
- SGI-05 ATS diferido hasta construir ATS; reservado contrato `.ats` con planos, Puestos, UAP, amenazas, vulnerabilidades, riesgos, componentes de seguridad e Índice de Riesgo.
- SGI-06 Asignaciones iniciado: separación Membership/Asignación temporal, matriz visual por Puesto/turno, pool de Agentes, compatibilidad, drag & drop/copia, Borrador→Publicado→Cerrado y auditoría.

## v0.4 — SGI-06 Asignaciones
- UI mantiene estructura funcional histórica.
- IC redefinido como índice exclusivamente de habilidades.
- Incorporada regla de no auto-relevo.
- Incorporada cobertura parcial de relevo de hasta 3h.
- Nomenclatura `Reasignación`.
- Relevo pasa a ser fuente de verdad de asistencia real.
- Nuevos eventos SGI → SIC: RRHH para faltos, tardanzas, pago de día extra y bonificaciones.

## v0.5 — IC / ID / TIER
- Separados formalmente Índice de Compatibilidad (IC) e Índice de Desempeño (ID).
- Congelada fórmula del IC.
- Incorporados IC Planificado e IC Ejecutado semanales.
- Incorporado TIER contractual desde SIC: COM y tabla de ID mínimo por TIER.

## v0.6 — SMC / ID por Puesto
- TIER redefinido como atributo del Puesto.
- Permitida asignación con ID inferior al mínimo, con advertencia visual.
- SMC definido como System of Record de ID/KPIs.
- Registrado flujo SGI: Operador → SGI: Comando → SMC → SGI: Comando.

## v0.7 — planificación semanal
- Formalizada la unidad de planificación Compañía + semana.
- Introducido concepto de ocurrencia concreta de turno derivada de SIC: COM.
- Definida secuencia de validación: elegibilidad → ID/TIER → IC.
- Añadidos indicadores de planificación y alertas base.
- Conservados IC Planificado e IC Ejecutado.

## v0.8 — cierre SGI-06 / inicio SGI-07
- Permitida publicación con turnos vacantes y alerta crítica.
- IC exacto + bandas visuales configurables.
- IC Ejecutado ponderado por minutos cuando hay cobertura compartida.
- Filtro semanal por Punto.
- Iniciado diseño SGI-07 Relevos.

## v0.9 — confirmación y relevo integral
- Añadida confirmación previa T-90 por IVR/Cajamarca Conmigo.
- Separados estados de confirmación y ejecución.
- `Ejecutado` sustituye conceptualmente a `Confirmado` como evidencia de Relevo realizado.
- Default de tolerancia de tardanza: 0 min, configurable por Instancia–País.
- Relevo bilateral valida saliente y entrante.
- Añadido Relevo unilateral auditable.
- Relevo estructurado en Agentes + Puesto/Inventario + Consignas.
- Registrada integración de inventario con SIC: RRMM.
- Registrada evolución futura hacia SGI: Operador móvil.

## v1.0 — cierre SGI-07 Relevos
- Añadido `validation_method = MANUAL | AI` para uniforme.
- Inventario crítico faltante: continuidad con excepción autorizada y alerta crítica.
- Confirmación obligatoria de todas las Consignas vigentes en cada Relevo.
- Priorización visual de Consignas nuevas/modificadas.
- SGI-07 queda funcionalmente cerrado en v0.1.

## v1.1 — inicio SGI-08 Consignas
- Iniciado módulo SGI-08.
- Consignas versionadas y programables por vigencia/frecuencia tipo calendario.
- Integración formal con Relevos y confirmación de todas las Consignas vigentes.
- Registradas interconexiones de distribución/acuse para SITC.

## v1.2 — Consignas + Taxonomía Tareas/Novedades
- Eliminado `Recurrente` como tipo separado de Consigna.
- Separadas Vigencia y Aplicación por calendario.
- REGESEP pasa a ser reglamento vivo/versionado ante cambios de Consignas.
- Definidos autores/canales múltiples para creación de Consignas y Novedades.
- Incorporada taxonomía maestra TAREA: Consignas, Hallazgos, Vulnerabilidades, Incidentes, Requerimientos, Actividades.
- Hallazgos suma `Componentes de Seguridad`.
- Definido routing: Consignas/Hallazgos/Vulnerabilidades permanecen en SGI; Incidentes/Requerimientos/Actividades → STC.
- Registrada futura conciliación de Componentes de Seguridad/Vulnerabilidades con ATS.

## v1.3 — Novedades y aprobación de Consignas
- `Novedades` redefinido como Hallazgos + Vulnerabilidades + Incidentes para SGI: Cliente.
- Formalizado flujo Consigna Propuesta → aprobación/publicación.
- Confirmado modelo SGI origen + STC workflow para Incidentes/Requerimientos/Actividades.
- Hallazgos de Componentes de Seguridad pueden sugerir resolución de Vulnerabilidades sin cierre automático.

## v1.4 — Hallazgos y Vulnerabilidades
- Iniciado SGI-NOV-01.
- Formalizada vista Novedades = Hallazgos + Vulnerabilidades + Incidentes.
- Diseñados subtipos y relaciones Hallazgo↔Vulnerabilidad.
- Incorporado Hallazgo `Componentes de Seguridad`.
- Preparada conciliación futura con ATS.

## v1.5 — lifecycle Hallazgos/Vulnerabilidades
- Hallazgos simples reducidos a estado `Reportado` + ventana configurable de visibilidad.
- Eliminado routing STC para Hallazgos.
- Componentes de Seguridad incorporan confirmación por segundo Agente o por el mismo en turno posterior si es único.
- Vulnerabilidades incorporan confirmaciones acumulativas `xN`.
- Mitigada/Resuelta/Descartada quedan restringidas a Coordinador/Asistente.

## v1.6 — aprobación de estado Vulnerabilidades
- Corregido modelo de permisos: Agente/Supervisor/Cliente pueden proponer Mitigada/Resuelta/Descartada.
- Coordinador/Asistente deben aprobar para que el cambio surta efecto.
- Añadido límite de una confirmación por Agente por turno.
- Confirmada ventana global de Hallazgos simples con default 48h.

## v1.7 — Incidentes/Requerimientos/Actividades + STC
- Iniciado SGI-TASK-01.
- Formalizada separación SGI origen operacional vs STC workflow.
- Definido contrato de correlación, feedback y resiliencia.
- Incidentes permanecen en Novedades; Requerimientos/Actividades quedan fuera.

## v1.8 — cierre SGI-TASK-01 + taxonomía de Incidentes
- Cerradas reglas de visibilidad de Requerimientos/Actividades.
- Prioridad de Incidentes congelada en Normal / Alta / Crítica.
- Incidentes cerrados permanecen visibles en SGI: Cliente.
- Incorporada la taxonomía de `Incidentes.xlsx` como referencia: 3 categorías, 20 subcategorías y 90 tipos.

## v1.9 — inicio SGI-09 Bitácora
- Iniciado diseño de Bitácora por Puesto.
- Formalizados Protocolos de Acceso/Acreditaciones para PAX, VHL y CONT.
- Añadido alcance Ingreso/Egreso/Ambos.
- Definida Biblioteca de Protocolos e importación por snapshot versionado.
- Definido esquema generalizable de Identificación, Verificación y Autorización.

## v2.0 — Bitácora: estándares, Y/O y captura automática
- Definido alcance de Protocolos exportables por Compañía.
- Definido gobierno de Protocolos Estándar Cajamarca.
- Añadido privilegio exclusivo de rollout forzado para Director de Operaciones Nacional.
- Añadido motor lógico Y/O mediante grupos ALL/ANY.
- Añadida captura manual obligatoriamente disponible + autofill QR/Barcode.
- Confirmado versionado REGESEP por cambios efectivos de Protocolo.

## v2.1 — Bitácora multiobjeto
- Congelado `AMBOS` como mismas reglas en ambas direcciones.
- Congelados resultados Autorizado/Rechazado/Excepción Autorizada.
- Añadidos Protocolos multiobjeto con cardinalidad por PAX/VHL/CONT.
- Añadido `AccessMovement` como transacción contenedora de múltiples objetos relacionados.

## v2.2 — permanencia y listas
- Cerrado soporte multiobjeto generalizado.
- Añadido diseño de sesión de permanencia Ingreso→Egreso.
- Añadida vista derivada de objetos actualmente dentro.
- Añadidos Observaciones obligatorias y atribución operacional del Agente.
- Añadido diseño base de Listas Blancas/Negras.

## v2.3 — regularización de presencia duplicada
- Cerradas reglas de sesiones abiertas y White/Black Lists.
- Añadido flujo para detectar nuevo Ingreso de objeto ya presente.
- Añadido `Egreso Regularizado` con doble timestamp: salida declarada vs momento de corrección.
- Regularización aplica a PAX/VHL/CONT y conserva historial completo.

## v2.4 — UX de ejecución Bitácora
- Diseñado flujo operativo SGI: Agente / futuro SGI: Operador.
- Añadido scan-first, selección automática de Protocolo y ejecución visual ALL/ANY.
- Añadidos flujos de Ingreso, Egreso, Actualmente Dentro e Historial.
- Preparadas decisiones futuras de offline y generación contextual de Incidente/Hallazgo.

## v2.5 — offline, multi-Puesto y permanencia prolongada
- Eliminado acceso general al historial completo desde app móvil.
- Definida caché móvil 7 días y política de evidencias hasta sincronización.
- Diseñada presencia a nivel Punto con pasos internos entre Puestos.
- Añadido `CheckpointPassage` para controles interiores sin duplicar acreditación.
- Añadida salida superficial a las 24h como estado `Por regularizar`, sin inventar Egreso.
- Añadida creación contextual de Incidente/Hallazgo desde Bitácora.

## v2.6 — cierre SGI-09 Bitácora v0.1
- Congelada restricción de caché móvil al Punto actualmente atendido.
- Congelada inmutabilidad de datos reutilizados entre Puestos del mismo Punto.
- SGI-09 Bitácora v0.1 marcado como funcionalmente cerrado.

## v2.7 — inicio SGI-10 Patrullas
- Iniciado diseño funcional de Patrullas.
- Separados Ruta, Plan, Ocurrencia y Ejecución.
- Añadidos Hitos con validación GPS/QR/NFC/foto/manual.
- Añadidos offline, Novedades contextuales, métricas y relación con SMC/REGESEP.

## v2.8 — clasificación maestra de Patrullas
- Incorporados dos ejes independientes: Programada/No Programada y Cerrada/Abierta.
- Añadidas las cuatro combinaciones válidas.
- Patrulla Abierta crea/cierra Hitos dinámicos durante la ejecución.
- Secuencia Estricta/Flexible queda exclusiva de Patrulla Cerrada.
- Ajustado modelo con `PatrolDefinition` y `schedule_type`.

## v2.9 — código de Puestos y Novedades entre Hitos
- Incorporada nomenclatura oficial de códigos de Puesto.
- Añadido manejo de colisiones de base por discriminador de Punto.
- Confirmado que Patrullas Cerradas pueden generar Novedades durante todo el recorrido, incluso entre Hitos.
- Cerradas reglas de Patrulla Abierta mínima, ventana Programada e inicio libre No Programada.

## v3.0 — responsabilidad y trazado de Patrullas
- Congelada responsabilidad de Patrulla a nivel Puesto.
- Añadido breadcrumb GPS cada 2 minutos durante ejecución.
- Congelada regla de tardanza por finalización fuera de ventana.

## v3.1 — relevo y excepciones de Patrulla
- Eliminado traspaso de una misma Patrulla entre Agentes.
- Añadido cierre `Incompleta` previo al Relevo.
- Añadido estado de Hito `Exceptuado` y resultado `Ejecutada con Excepción`.
- Congelada regla de apertura de ventana para Patrullas Programadas.

## v3.2 — cierre automático y métricas de Patrullas
- Añadido cierre automático `No ejecutada` al terminar ventana sin inicio.
- Separadas métricas Programadas vs No Programadas.
- Eliminado resultado global `Interrumpida por Excepción`; interrupciones quedan `Incompletas`.

## v3.3 — simplificación de Hitos de Patrulla
- Eliminado `Hito Exceptuado`.
- Eliminado resultado `Ejecutada con Excepción`.
- Todos los Hitos de Patrulla Cerrada quedan obligatorios.
- Resultado por Hito simplificado a Cumplido/No cumplido.
- Patrulla con cualquier Hito no cumplido → Incompleta.
- Eliminados Hitos opcionales y duración objetivo de v0.1.

## v3.4 — cierre SGI-10 Patrullas v0.1
- Congelado bloqueo de secuencia estricta.
- Añadidos reintentos auditables por Hito.
- Marcado SGI-10 Patrullas v0.1 como funcionalmente cerrado.

## v3.5 — inicio SGI-11 REGESEP
- Iniciado diseño de REGESEP como reglamento estructurado y versionado por Punto.
- Formalizado ATS como fuente principal del diseño técnico de seguridad.
- Definida composición desde ATS/SIC/SGI en vez de edición manual.
- Definidos manifest de fuentes, disparadores de versionado y representación PDF.

## v3.6 — decisiones base REGESEP
- Congelado un REGESEP por Punto.
- Congelado versionado automático por nueva versión ATS efectiva.
- Definida separación Vulnerabilidad operacional SGI vs incorporación técnica ATS.
- Definido acceso Cliente y distribución por deltas para Agente/Operador.

## Implementación UAT v0.2 — SGI-06 Asignaciones
- Implementado adapter `SIC: RRHH LOCAL` con personal por Compañía, habilidades, vacaciones y permisos médicos.
- Implementado adapter `SIC: COM LOCAL` para templates de Turno y materialización semanal de `ShiftOccurrence`.
- Implementada matriz semanal, Drag & Drop, Drag & Copy, IC, warnings ID/TIER/rol/Cambio Requerido y bloqueos de elegibilidad.
- Publicación crea snapshot inmutable; cambios posteriores son Reasignaciones auditables.
- Dashboard consume cobertura semanal real de Asignaciones.
## UAT v0.2.2 — SGI-06 Asignaciones v0.2
- Normalizada documentación al estándar RRMM: MASTER/ARCHITECTURE/DECISIONS/CHANGELOG/INTEGRATIONS + modules + SITC packs.
- Diferenciada `Asignación posterior a publicación` de `Reasignación`.
- Añadidas Cobertura Publicada y Cobertura Actual.
- Snapshot de publicación enriquecido con contexto operacional RRHH/SMC.
- Añadido cierre automático semanal de Planes publicados.
- Añadidos scripts PowerShell estables `uat-start.ps1`, `uat-stop.ps1`, `uat-open.ps1`.


## UAT v0.2.2.1 — Hotfix de scripts PowerShell
- Corregidos `uat-start.ps1`, `uat-stop.ps1`, `uat-reset.ps1` y aliases para compatibilidad con Windows PowerShell 5.1.
- Los scripts ejecutables quedan ASCII-safe para evitar errores de parseo por codificación UTF-8 sin BOM en Windows PowerShell heredado.
- Añadidas validaciones explícitas de `$LASTEXITCODE` para `docker compose`.
- Sin cambios funcionales en SGI-06 Asignaciones; la vertical permanece en v0.2.

## UAT v0.2.2.2 — Hotfix compilación backend SGI-06

- Corrige 6 errores `javac` concentrados en 3 expresiones de `AssignmentResource.java`.
- Causa: inferencia genérica de los métodos estáticos Panache `list(...)` al encadenarlos directamente con `stream().collect(...)`; el compilador infería `PanacheEntityBase` en lugar de la entidad concreta.
- Corrección: materializar primero `List<PostEntity>`, `List<EmployeeOperationalSnapshot>` y `List<ShiftOccurrenceEntity>` tipadas, y luego construir los mapas.
- Sin cambios funcionales ni de Decision Log. SGI-06 Asignaciones permanece en v0.2.
- Scripts UAT permanecen ASCII-safe para Windows PowerShell 5.1.

## UAT v0.3
- Nueva vertical SGI-00T Territorio v0.1.
- Asignaciones sube a v0.3: selección de persona + semáforo de elegibilidad, retratos ficticios, tarjetas legibles, soporte UAT de 3 Turnos de 8 h.
- Alcance territorial server-side aplicado a Compañías, Operaciones y Asignaciones.
- Copia de ciclos futuros registrada como backlog inmediato, no incluida en esta entrega.

## UAT v0.4 — 2026-09-08
- SGI-00T Territorio v0.2: Zonas/Regiones configurables, responsables RRHH, Provincias/Estados, auditoría y mapa operacional UAT.
- SGI-01 Compañías v0.3: Región obligatoria visible en UI y creación con Región.
- SGI-06 Asignaciones v0.4: Guardar Borrador + autosave 15m, RBAC de edición Coordinador/Asistente, interacción multi-celda tipo Excel, detalle IC, fichas Agente/Puesto, TIER/horas/IC/ID y nomenclatura automática de turnos.
## UAT v0.4.0.1 — Hotfix compilación Territorio
- Corrige 4 errores `javac` en `TerritoryResource.java`.
- Causa: uso de `ConflictException`, clase que no existe en Jakarta REST.
- Corrección: respuestas HTTP 409 mediante `WebApplicationException(..., Response.Status.CONFLICT)`.
- Sin cambios funcionales: SGI-00T permanece v0.2 y SGI-06 permanece v0.4.



## INT v0.1 — 2026-09-21
- Módulo genérico de interconexiones conforme SITC-NOM-001 v3.0.
- 24 interconexiones canónicas y 30 interfaces registradas.
- `SGI_Comando_CURRENT.sitcpack` migra a snapshot v3 importable en CORE; el JSON histórico queda preservado como `SGI_Comando_CURRENT_LEGACY_v0.2.json`.
- Se agrega COMPONENT_DELTA versionado y SCENARIO_SNAPSHOT acumulativo para CORE.
- No se modifica UI ni lógica funcional de verticales congeladas.
- Sin migración de base de datos.

## SGI_COM — Documentación de cambios y tablas — revisión v4.1 — 2026-09-25

Baseline: código y migraciones presentes en el workspace; snapshot CORE v4.1 no disponible para comparación.
Responsable/aprobación: pendiente de confirmar.

### Cambios documentales

- `DOC-001 | PERMITIDO |` Se incorporó el handoff general, resumen UAT, limitaciones, impacto al ecosistema, siguientes acciones e impacto de base de datos, marcando los estados no confirmados como pendientes.
- `DOC-002 | PERMITIDO |` Se alinearon notas de las verticales COM, TER, ASI y SER con las migraciones/cambios observados; no se alteraron decisiones congeladas ni se declaró aprobación de RC.
- `DOC-003 | PERMITIDO |` Se documentaron las brechas de SITC v3.0→v4.1 y los CR/aprobaciones faltantes.

### Archivos / migraciones

- Nuevos docs: `docs/00_HANDOFF.md`, `docs/UAT.md`, `docs/KNOWN_LIMITATIONS.md`, `docs/ECOSYSTEM_IMPACT.md`, `docs/NEXT_ACTIONS.md`, `docs/DATABASE_IMPACT.md`.
- Vertical docs actualizados: COM, TER, ASI y SER bajo `docs/verticals/`.
- No se modificó ni ejecutó migración SQL; el inventario de V27–V33 se basa en lectura de archivos.
- Se observó que V30/V31 cargan/eliminan datos de empleados y `quarkus.flyway.migrate-at-start=true`; queda como gate de entorno.

### Integraciones / SITC

- Sin nuevo delta SITC generado. El snapshot vigente v4.1 de CORE no estuvo disponible para comparar; los IDs locales siguen pendientes de reconciliación.

### Validación

- Documentación contrastada contra el inventario de los 40 Markdown de `cambios/`, migraciones V27–V33 y rutas API citadas.
- No se ejecutaron build, tests, UAT, migraciones ni restauraciones de base de datos.
- Estado del resultado: revisión documental con acciones/CRs pendientes; no es cierre de RC ni gate de producción.


## 2026-09-27 — P0/P1 RC
Ver `docs/CHANGELOG_P0P1_2026-09-27.md`. Sin cambios de UI y sin EVC.


## 2026-09-27 — CSL v0.1.1 UAT — Filtros colapsables
- `Operaciones > Consola`: búsqueda y filtros pasan a accordion/collapsible.
- Cerrado por defecto; al expandir conserva todos los controles y reglas existentes.
- Sin cambios de backend, BD, interconexiones/SITC ni EVC.
- Ver `docs/CHANGELOG_CSL_v0.1.1_2026-09-27.md`.

## CSL v0.2 — Notificación de Incidentes — 2026-09-27
- Nuevo flujo `Notificar Incidente` en Consola con panel lateral.
- Categoría/subcategoría, criticidad, Cliente/Punto/Puesto, colaboradores, Descripción, Resolución, imágenes y Sanción.
- Borrador/Finalizado reeditables.
- Inasistencia Programada/Efectiva incorpora ranking UAT de Agentes para reasignación.
- Sin cambios backend/BD/SITC; EVC fuera de alcance.


## CSL v0.2.1 — 2026-09-27
- Taxonomía de Incidentes sincronizada con `Incidentes(1).xlsx`: 3 categorías, 20 subcategorías, 90 incidentes.
- Jerarquía corregida a Categoría → Subcategoría → Incidente.
- Inasistencia programada/efectiva quedan como incidentes de Asistencia y Puntualidad.
# 2026-09-29 — BIT-INT-001 RC1

- Extiende el runtime de operador con protocolos de Bitácora `ACTIVO` del puesto asignado.
- Añade acreditaciones y campos configurados sin migración de base de datos.
- Mantiene la persistencia operacional fuera de alcance hasta aprobar el contrato de escritura.
- Añade fixture UAT explícito e idempotente para `alex.chiriboga`, separado de Flyway y bloqueado si la identidad de empleado no es única.

# SGI_COM - OPR-ASSIGNMENT-001 - RC2 - 2026-09-30

Baseline: `SGI_COM_BIT_INT_001_RC1_2026-09-29`  
Responsable: Sistemas / solicitud funcional UAT

### Cambios realizados
- `OPR-ASSIGNMENT-001` | APROBADO | Selección temporal del turno vigente o del próximo turno desde 59 minutos antes.
- El turno vigente prevalece sobre el próximo; ambigüedades reales continúan bloqueadas.
- La fecha/hora se evalúa en SGI_COM, no en el dispositivo móvil.

### Archivos / migraciones
- `backend/.../operator/OperatorAssignmentWindow.java`
- `backend/.../operator/OperatorResource.java`
- `backend/.../operator/OperatorAssignmentWindowTest.java`
- Sin migración de base de datos.

### Integraciones / SITC
- Sin cambio topológico ni nueva interconexión; se mantiene `SGI_OPR -> SGI_COM`.
- No requiere nuevo `*.sitcpack` porque no cambia arquitectura ni identidad del contrato; se agrega respuesta compatible.

### Validación
- Pruebas focalizadas y de contrato: 12/12 aprobadas (`OperatorAssignmentWindowTest` y `ReliefContractTest`).
- Build del backend en contenedor: aprobado.
- Arranque UAT integrado: backend y conexión PostgreSQL en estado `UP`.
- Caso `alex.chiriboga`: la asignación vencida del 2026-09-29 queda excluida y la asignación vigente del 2026-09-30 queda seleccionada.
- Pendiente: confirmación funcional del inicio de sesión desde el dispositivo móvil.
- Observación de entorno: `HealthTest` aislado no inicia sin la credencial PostgreSQL ni los parámetros de apertura requeridos por el JDK local; la salud integrada en contenedor sí fue verificada.

# SGI_COM - OPR-CONSIGNMENT-VISIBILITY-001 - RC1 - 2026-10-01

Baseline: `SGI_COM_OPR_ASSIGNMENT_RC2_2026-09-30`  
Versión frontend: `0.11.1`

### Corrección
- Las solicitudes reales de Consignas recibidas desde SGI Operador ya no se vuelven a filtrar en el frontend mediante los códigos de compañía del dataset DEMO.
- El backend permanece como autoridad de alcance RBAC para `GET /api/v1/operator/consignment-review-requests`.
- El filtro local por `scopeByUser` se conserva exclusivamente para las filas estáticas de demostración.

### Impacto
- Frontend: `frontend/src/pages/ConsignasExecution.tsx`.
- Backend, base de datos y Flyway: sin cambios.
- SITC: sin cambio de contrato, topología, identidad, payload ni System of Record; no requiere nuevo `*.sitcpack`.

### Validación
- Evidencia y casos UAT: `docs/VALIDATION_OPR_CONSIGNMENT_VISIBILITY_2026-10-01.md`.

# SGI_COM - OPR-PATROL-HISTORY-001 - RC1 - 2026-10-01

Baseline: `OPR-CONSIGNMENT-VISIBILITY-001 RC1`  
Versión frontend: `0.11.2`

### Cambios
- Nuevo `GET /api/v1/operator/patrol-executions` de solo lectura para ejecuciones reales, hitos, contexto operacional y responsable.
- La consulta limita resultados por tenant, identidad del Agente y alcance RBAC de Compañía para perfiles de Comando.
- `Operaciones > Consignas > Patrullas` combina el historial real con las referencias DEMO existentes y permite inspeccionar su línea de tiempo.

### Impacto
- Backend y frontend modificados; sin migración de base de datos.
- Contrato interno UI/backend ampliado de forma aditiva.
- Sin nueva interconexión, cambio de topología, payload móvil, SoR o `*.sitcpack`.

### Validación
- `docs/VALIDATION_OPR_PATROL_HISTORY_2026-10-01.md`.

# SGI_COM - OPR-PATROL-LIFECYCLE-001 - RC1 - 2026-10-01

Baseline: `OPR-PATROL-HISTORY-001 RC1`

### Cambios
- El contrato de ejecución de Patrullas incorpora inicio explícito e idempotente (`START`) y cierre de la ejecución confirmada (`FINISH`).
- Nuevo `GET /api/v1/operator/patrol-executions/current` para recuperar el estado y la hora oficial al reabrir la app.
- Abrir o consultar una Patrulla ya no crea una ejecución ni inicia el cronómetro.

### Impacto SITC
- Cambio aditivo de interfaz en `SGI_OPR_SGI_COM_0001_v001`: IF10 ampliada e IF13 nueva.
- Sin nueva interconexión, credencial, topología ni tabla paralela; `V37` agrega la referencia de asignación y unicidad de ejecución activa al `patrol_execution` canónico.
- Evidencia: `docs/VALIDATION_OPR_PATROL_LIFECYCLE_2026-10-01.md`.

# SGI_COM - UAT-PATROL-PRESENTATION-001 - 2026-10-01

### Datos UAT versionados
- Fixture `database/uat-fixtures/PAT_02_protocolo_unico_tres_patrullas_presentacion.sql`.
- Puesto `PTO-001 / GGTT01`: un único protocolo activo, `PRO-PAT-0004 · Protocolo Integral de Prevención y Control`.
- Tres patrullas activas y programadas: Apertura Segura, Protección de Activos Críticos y Cierre Perimetral Preventivo.
- Cada patrulla contiene tres Hitos y cada Hito exige inspección visual, fotografía y confirmación.
- La carga es transaccional, idempotente y acotada al tenant/puesto UAT.

# SGI_COM - OPR-EVIDENCE-LOCATION-001 / VISINT fases 5–9 - 2026-10-06

Rama `acordova` · commits `5ac2f76`, `28b566c`, `bc0fafd`. Estado detallado: `docs/VISINT_ESTADO_IMPLEMENTACION.md`.

### Cambios
- **Relevo con VISINT opcional:** casilla por Puesto; las 3 fotos del puesto se validan contra sus fotos estándar y se ven en Operación (módulo Relevo). Nunca bloquea el relevo (`V55`).
- **Umbral de coincidencia `matchThreshold`:** VISINT lo exige; Comando lo configura por tarea junto a las fotos estándar (Hito, Consigna, Bitácora, Puesto) con un control 0–1 que marca como bajo hasta 0.40. Se guarda en cada revisión (`V56`).
- **Ubicación GPS de referencia:** latitud/longitud editables en Hito, Consigna (modo GPS) y Puesto (referencia de Bitácora y Relevo, `V57`). Operación muestra "Fuera del radio GPS" y la distancia.
- **No bloqueante:** se acepta una nueva captura mientras la anterior está pendiente, con error o "no cumple"; mensajes al agente actualizados.
- **Radio GPS configurable desde la base:** nuevo menú Configuración (`/api/settings/evidence-location`, tabla `operational_setting`) y radio propio por Hito, Consigna y Puesto; cada foto guarda su distancia y radio (`V58`).
- Correcciones: estilos del control de umbral en Puestos y Consignas; regresiones restauradas (`/executions`, tareas del runtime, galería de Consignas); el Simulador usa el `instanceCountryId` del runtime.
- Contrato para SGI: Operador documentado en `docs/API_CATALOG.md` → `OPR-EVIDENCE-LOCATION-001`.

### Impacto SITC
- Cambio aditivo en `SGI_OPR_SGI_COM_0001_v001` / `0002_v001` (campos opcionales `latitude`, `longitude`, `accuracyM`, `radiusM`, `postLocation`, `stationVisintStatus`, `station`). Sin interconexión, credencial ni topología nuevas.
- `SGI_COM_VISINT_0001_v002`: campo nuevo `matchThreshold` en el formulario (requerido por VISINT).
- Migraciones `V55`–`V58`. Variable nueva `SGI_VISINT_MATCH_THRESHOLD` (0.8).

### Validación
- Builds de backend y frontend en Docker; pruebas E2E por API y Playwright contra el VISINT real.
- Videos en `C:/Proyectos/sgi_comando/evidencias_playwright/`: `v6` (relevo), `v7` (GPS Hito, parcial), `v8` (umbral), `v9` (GPS consigna), `v10` (GPS Bitácora y Relevo), `v11` (radio configurable).
# 2026-10-11 — Consignas Operador: alcance IDENT y consulta resiliente

- La consulta de propuestas pendientes informa cuando el usuario IDENT no tiene alcance operativo parametrizado por `persona_id`.
- Operaciones > Consignas separa los errores de propuestas y patrullas; una falla ya no borra silenciosamente ambas fuentes.
- Se retiró el dataset DEMO del conjunto de resultados operativos reales.
- El runtime publica la zona horaria sincronizada desde CORE para evaluar el calendario en SGI Operador.
- El backend rechaza cumplimientos fuera del calendario configurado y, cuando corresponde, exige coordenadas GPS válidas.
- La aprobación o descarte permanece fuera de alcance hasta segunda orden documentada.
- Validación: `docs/VALIDATION_CONSIGNMENTS_2026-10-11.md`.
