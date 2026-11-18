# Integración de Comunicación (web)

La pantalla utiliza W01–W15 de `/api/communication`, con los contratos del punto 6 de PLAN_COMUNICACION_AGENTES.md y los DTO del backend local. No utiliza datos de muestra ni simula entregas.

Para probar con el backend local, configura `VITE_API_URL=http://localhost:8080` en `frontend/.env.local` (ajusta el puerto si corresponde) e inicia el frontend con `npm run dev`. Se conserva la autenticación compartida de `src/api.ts`. La conexión local requiere la configuración habitual de IDENT/UAT, base de datos y MinIO del backend.

Habilita `SGI_COMMUNICATION_ENABLED=true` al iniciar el backend. La migración local es `V152__communication_chat.sql`. Sin la habilitación, W01 muestra el estado deshabilitado; si DEV aún no tiene las rutas, se muestra un aviso de servicio no disponible con reintento. No se cambia la URL del ambiente DEV ni se despliegan servicios.

La página carga compañías y filtros en cascada, métricas del servidor, destinatarios con turno y vínculo con la app, conversaciones e historial paginados. El panel de conversaciones consulta W07 con limit=10 y permite avanzar y retroceder mediante sus cursores. La búsqueda y los filtros vuelven a la primera página; los refrescos conservan la página actual y cambiar de página no cierra el chat abierto. Permite envío anónimo o bidireccional, adjuntos con SHA-256, descargas autenticadas, lectura de respuestas, cierre y reapertura al escribir. El chat siempre usa TWO_WAY, como W10. El formulario ofrece Todos los agentes y Agentes por filtro. Todos los agentes muestra únicamente un resumen con el conteo y utiliza target=ALL. Agentes por filtro permite buscar por nombre, cargo, punto o puesto, seleccionar todos los resultados o agentes individuales y recorrer páginas de 10. La selección se conserva entre búsquedas y páginas; al cambiar los filtros se selecciona inicialmente el nuevo conjunto completo. El envío utiliza target=AGENTS con los employeeIds seleccionados para respetar las exclusiones, sin cambios en los servicios existentes.

Los reintentos conservan los identificadores de envío y subida mientras no se edite el contenido. La web consulta W14 cada 15 segundos cuando la pestaña está visible. Las notificaciones de la campana y del Dashboard abren la compañía y conversación indicadas. W13 permite consultar el estado por destinatario del último envío.

Validación de contratos del cliente: `node --test tests/communicationApi.test.mjs tests/recipientSelection.test.mjs` desde `frontend`. Compilación: `npm run build`.

Pendiente de validación con servicios en ejecución: envío y recepción de extremo a extremo con IDENT, MinIO, socket y app de Operador. La compilación y las pruebas de cliente no acreditan entrega real a dispositivos.

## Verificación del contenedor local — 2026-11-17

Se reconstruyó el backend y se habilitó `SGI_COMMUNICATION_ENABLED=true` exclusivamente en `docker-compose.dev-local.yml`.

El arranque detectó estructuras de V70–V81 ya existentes, parcialmente aplicadas, sin registros en Flyway (historial hasta V69). Antes de corregirlas se crearon las bases locales `sgi_comando_backup_comunicacion_20261117` (respaldo conservado) y `sgi_comando_check_comunicacion_20261117` (copia de prueba). Se compararon columnas y restricciones, se completaron los cambios faltantes conservando tablas, se evitaron duplicados en las reglas de Impulsos y se regularizó el historial con los checksums originales. No se editaron los scripts históricos del repositorio. Se conservó POST_CONFIG al ampliar la restricción de evidencias.

El backend se probó primero contra la copia, con el scheduler desactivado y sin repair automático: validó el historial y migró hasta V152. Después se aplicó la misma regularización local y el backend completó las migraciones. El contenedor temporal de prueba se retiró. Se conservan 6 compañías, 200 empleados y 2 asignaciones, iguales al respaldo.

Verificación HTTP con autenticación UAT existente: W01 habilitado; W02, W03, W04, W07 y W14 responden correctamente. Presidente obtiene 6 compañías; la primera consultada devuelve 30 destinatarios. No se enviaron mensajes de prueba. El usuario UAT coord devuelve cero compañías después de la normalización de alcances de las migraciones pendientes; requiere revisar su asignación o usar un perfil con alcance para probar. Socket y push siguen desactivados según la configuración local existente.

## Corrección de paginación de conversaciones

W07 ahora codifica el instante del cursor en ISO-8601 con su precisión original, junto con el UUID. Antes se truncaba a milisegundos y un envío masivo con fecha compartida podía devolver una segunda página vacía. Se mantienen aceptados los cursores antiguos en milisegundos; al actualizar el despliegue conviene recargar la pantalla para iniciar con un cursor nuevo. No requiere migración de base de datos.

El frontend conserva la página solicitada si el servidor devuelve una página vacía y permite retroceder, sin regresar silenciosamente a la primera. Verificación local: tres páginas de 10 conversaciones, 30 IDs únicos, y navegación visual a «Página 2 / 11–20 conversaciones». Prueba de regresión: `mvn -Dtest=ConversationCursorTest test` (3 pruebas aprobadas). Para DEV deben desplegarse tanto el backend con ConversationCursor como el frontend actualizado.

## Compañía opcional, envío por compañía y campos nuevos — 2026-11-18

- **Compañía opcional.** El filtro superior ofrece «Todas las compañías», que es lo inicial salvo que una notificación indique una compañía. Sin compañía, W03 (KPIs), W04 (destinatarios) y W07 (conversaciones) devuelven datos de todas las compañías del alcance del usuario; W03 sin compañía es un cambio de backend de esta misma fecha. Cliente, Punto y Puesto se deshabilitan hasta elegir una compañía, porque W02 solo devuelve ese catálogo con compañía.
- **Agentes por filtro.** Tiene su propio filtro de Compañía (vacío = todas), que se inicializa con la compañía superior y carga su propio catálogo de Cliente/Punto/Puesto. Con varias compañías, la tabla muestra la compañía de cada agente y la búsqueda la incluye.
- **Un envío por compañía.** POST /messages exige `companyId`. Si los destinatarios son de varias compañías, la web registra un envío por compañía (`sendGroups` en `recipientSelection.ts`), cada uno con su propia `Idempotency-Key` y sus adjuntos: un adjunto solo puede pertenecer a un envío. Un reintento no repite las compañías ya registradas. El aviso final suma los destinatarios de todos los envíos.
- **Modos.** El modo por defecto es Bidireccional. Solo se muestran los modos de `access.allowedModes`; Unidireccional queda para Presidencia y Gerencia General. Sin la bandera (backend anterior) se muestran los dos. Un 403 `ONE_WAY_NOT_ALLOWED` muestra el mensaje del backend.
- **Nombre de la sala.** La opción y la etiqueta de las burbujas unidireccionales usan `access.broadcastRoomName` («Cajamarca P.S.»); ya no está escrito en el código.
- **Nombres.** `agentName` y `authorName` llegan formateados («Apellido. I • Cargo») y se muestran tal cual. Las iniciales del avatar salen de `agentFullName` o `fullName`.
- **Fotos.** `PersonAvatar` y `communication/photoCache.ts` piden `photoUrl` con `binaryRequest` (token y base de la API), siguiendo el mismo patrón que Asignaciones: una petición por persona, 4 en paralelo y sin reintentar un fallo antes de 2 minutos. Si `hasPhoto` es `false` no se pide la foto y se muestran las iniciales.
- **Verificación.** `node --test tests/communicationApi.test.mjs tests/recipientSelection.test.mjs` da 15 pruebas aprobadas, y `npm run build` compila. Falta la revisión visual con el backend nuevo y datos locales.
