# Integración de Comunicación (web)

La pantalla utiliza W01–W15 de `/api/communication`, con los contratos del punto 6 de PLAN_COMUNICACION_AGENTES.md y los DTO del backend local. No utiliza datos de muestra ni simula entregas.

Para probar con el backend local, configura `VITE_API_URL=http://localhost:8080` en `frontend/.env.local` (ajusta el puerto si corresponde) e inicia el frontend con `npm run dev`. Se conserva la autenticación compartida de `src/api.ts`. La conexión local requiere la configuración habitual de IDENT/UAT, base de datos y MinIO del backend.

Habilita `SGI_COMMUNICATION_ENABLED=true` al iniciar el backend. La migración local es `V152__communication_chat.sql`. Sin la habilitación, W01 muestra el estado deshabilitado; si DEV aún no tiene las rutas, se muestra un aviso de servicio no disponible con reintento. No se cambia la URL del ambiente DEV ni se despliegan servicios.

La página carga compañías y filtros en cascada, métricas del servidor, destinatarios con turno y vínculo con la app, conversaciones e historial paginados. Permite envío anónimo o bidireccional, adjuntos con SHA-256, descargas autenticadas, lectura de respuestas, cierre y reapertura al escribir. El chat siempre usa TWO_WAY, como W10. El formulario ofrece Todos los agentes (ALL) y Agentes por filtro (FILTER); ambos previsualizan exactamente el conjunto que resolverá el backend.

Los reintentos conservan los identificadores de envío y subida mientras no se edite el contenido. La web consulta W14 cada 15 segundos cuando la pestaña está visible. Las notificaciones de la campana y del Dashboard abren la compañía y conversación indicadas. W13 permite consultar el estado por destinatario del último envío.

Validación de contratos del cliente: `node --test tests/communicationApi.test.mjs` desde `frontend`. Compilación: `npm run build`.

Pendiente de validación con servicios en ejecución: envío y recepción de extremo a extremo con IDENT, MinIO, socket y app de Operador. La compilación y las pruebas de cliente no acreditan entrega real a dispositivos.

## Verificación del contenedor local — 2026-11-17

Se reconstruyó el backend y se habilitó `SGI_COMMUNICATION_ENABLED=true` exclusivamente en `docker-compose.dev-local.yml`.

El arranque detectó estructuras de V70–V81 ya existentes, parcialmente aplicadas, sin registros en Flyway (historial hasta V69). Antes de corregirlas se crearon las bases locales `sgi_comando_backup_comunicacion_20261117` (respaldo conservado) y `sgi_comando_check_comunicacion_20261117` (copia de prueba). Se compararon columnas y restricciones, se completaron los cambios faltantes conservando tablas, se evitaron duplicados en las reglas de Impulsos y se regularizó el historial con los checksums originales. No se editaron los scripts históricos del repositorio. Se conservó POST_CONFIG al ampliar la restricción de evidencias.

El backend se probó primero contra la copia, con el scheduler desactivado y sin repair automático: validó el historial y migró hasta V152. Después se aplicó la misma regularización local y el backend completó las migraciones. El contenedor temporal de prueba se retiró. Se conservan 6 compañías, 200 empleados y 2 asignaciones, iguales al respaldo.

Verificación HTTP con autenticación UAT existente: W01 habilitado; W02, W03, W04, W07 y W14 responden correctamente. Presidente obtiene 6 compañías; la primera consultada devuelve 30 destinatarios. No se enviaron mensajes de prueba. El usuario UAT coord devuelve cero compañías después de la normalización de alcances de las migraciones pendientes; requiere revisar su asignación o usar un perfil con alcance para probar. Socket y push siguen desactivados según la configuración local existente.
