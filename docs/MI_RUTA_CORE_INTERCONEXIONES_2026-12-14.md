# SGI Operador - CORE - SGI Comando: Mi Ruta (Escolta Lider)

**Fecha:** 14/12/2026. **Estado:** propuesta para registro e implementacion. **Version de contrato:** v001.

## 1. Alcance y regla de integracion

SGI Operador consulta, guarda y ejecuta rutas del Escolta Lider mediante CORE. SGI Comando es el sistema de registro. CORE resuelve cada interconexion por Instancia PE y ambiente y retransmite el Bearer IDENT y la identidad de la persona autenticada. No se acepta `employeeId`, `instanceCountryId` ni propietario declarados por el cliente como autoridad. El backend los deriva del token y valida el rol `ESCOLTA_LIDER` y la pertenencia de cada ruta. El GPS de seguimiento se transmite cada 20 segundos mientras exista una ejecucion activa; cuando no hay conexion, la app conserva las muestras con su `sampleId` y las envia al reconectar.

**Importante:** estos IDs estan libres en el catalogo local revisado, pero CORE debe confirmar que no estan ocupados en su registro maestro. Los endpoints de Mi Ruta estan implementados en la rama `pdelvalle` de SGI Comando; deben desplegarse y verificarse antes de activar los bindings. Registrar en CORE no vuelve operativo el flujo por si solo.

## 2. Datos comunes para registrar en CORE

| Campo | Valor propuesto |
|---|---|
| Origen / quien inicia | `SGI_OPR` |
| Destino | `SGI_COM` |
| Tipo | `REST_API` |
| Acceso | `READ` para GET; `WRITE` para PUT y POST |
| Contrato | `v1`; version maestra `v001` |
| Protocolo | `HTTPS` |
| Host / IP | `apps.cajamarca.ec` |
| Puerto | `443` |
| Autenticacion | `BEARER_TOKEN` (IDENT del usuario, sin token fijo en CORE) |
| Content-Type | `application/json`, excepto foto binaria |
| Desarrollo | Base path fisico `/dev.comando/api/v1/operator/escort/...` |
| Produccion | Base path fisico `/comando/api/v1/operator/escort/...` |
| Timeout | 15 000 ms para JSON; 30 000 ms para fotos |
| Retries | GET: 2; PUT/POST: hasta 3 solo con IDs idempotentes |

Las rutas logicas de abajo se expresan sin `/dev.comando` ni `/comando`. CORE debe enlazar cada Instancia PE/ambiente con su path fisico correcto. No reutilizar las interconexiones de patrullas ni de supervision.

## 3. Interconexiones a registrar

| ID propuesto | Interfaz | Acceso | Metodo | Base path logico | Nombre |
|---|---|---|---|---|---|
| `SGI_OPR_SGI_COM_0052_v001` | `...0052_IF01` | READ | GET | `/api/v1/operator/escort/routes` | Listar mis rutas |
| `SGI_OPR_SGI_COM_0053_v001` | `...0053_IF01` | READ | GET | `/api/v1/operator/escort/routes/{routeId}` | Consultar detalle de ruta |
| `SGI_OPR_SGI_COM_0054_v001` | `...0054_IF01` | WRITE | PUT | `/api/v1/operator/escort/routes/{routeId}` | Crear o editar ruta |
| `SGI_OPR_SGI_COM_0055_v001` | `...0055_IF01` | WRITE | PUT | `/api/v1/operator/escort/routes/{routeId}/points/{pointId}/photo` | Guardar foto del punto |
| `SGI_OPR_SGI_COM_0056_v001` | `...0056_IF01` | READ | GET | `/api/v1/operator/escort/routes/{routeId}/points/{pointId}/photo` | Descargar foto del punto |
| `SGI_OPR_SGI_COM_0057_v001` | `...0057_IF01` | WRITE | POST | `/api/v1/operator/escort/routes/{routeId}/runs` | Iniciar recorrido |
| `SGI_OPR_SGI_COM_0058_v001` | `...0058_IF01` | WRITE | POST | `/api/v1/operator/escort/runs/{runId}/positions` | Enviar posiciones GPS |
| `SGI_OPR_SGI_COM_0059_v001` | `...0059_IF01` | WRITE | POST | `/api/v1/operator/escort/runs/{runId}/finish` | Finalizar recorrido |
| `SGI_OPR_SGI_COM_0060_v001` | `...0060_IF01` | WRITE | POST | `/api/v1/operator/escort/runs/{runId}/suspend` | Suspender recorrido |
| `SGI_OPR_SGI_COM_0061_v001` | `...0061_IF01` | WRITE | POST | `/api/v1/operator/escort/runs/{runId}/resume` | Reanudar recorrido |
| `SGI_OPR_SGI_COM_0062_v001` | `...0062_IF01` | WRITE | DELETE | `/api/v1/operator/escort/routes/{routeId}` | Eliminar ruta (baja logica) |

**Actualizacion 16/12/2026:** se agregan 0060 y 0061 en secuencia despues de 0059 (ultima registrada para SGI_OPR -> SGI_COM). Scope: `sgi-operador-escort-run-suspend` y `sgi-operador-escort-run-resume`; timeout 15 000 ms; 3 reintentos (idempotentes). Migracion `V242__escort_route_run_suspension.sql`.

**Actualizacion 17/12/2026:** se agrega 0062 (eliminar ruta) en secuencia despues de 0061. Scope: `sgi-operador-escort-route-delete`; timeout 15 000 ms; 3 reintentos (idempotente). Migracion `V246__escort_route_inactive.sql`. El codigo definitivo lo asigna CORE al registrar; si no es 0062, actualizar `SgiOprInterconnectionCatalog.kt`.

`routeId`, `pointId`, `runId` y `sampleId` son UUID. Las plantillas `{...}` son segmentos variables, no texto literal. Para cada ID, codigo de CORE: `SGI_OPR_SGI_COM_####_v001`; contrato: `SGI_OPR_SGI_COM_####_v001` o el codigo de contrato que exija CORE manteniendo el ID logico. Confirmar la nomenclatura exacta con el registro maestro.

## 4. Contratos JSON

### 0052 - Listar mis rutas

`GET /api/v1/operator/escort/routes?cursor={opaque}&limit=20`. Sin cursor obtiene la primera pagina. `limit` entre 1 y 50. Respuesta 200:

```json
{
  "items": [{"routeId":"e2c8b77a-2515-4cc4-a21e-f5bec7c015aa","name":"Ruta de custodia","status":"READY","pointCount":5,"updatedAt":"2026-12-14T16:30:00Z","activeRunId":null}],
  "nextCursor": null,
  "hasMore": false
}
```

Orden: `updatedAt` descendente, desempate por `routeId`. El cursor es opaco y no debe alterarse en CORE.

### 0053 - Detalle

`GET /api/v1/operator/escort/routes/{routeId}`. Respuesta 200: misma estructura de ruta de 0054, mas `revision`, `updatedAt`, `activeRunId` y metadatos de foto (`photoAvailable`, `photoSha256`). La foto no va en Base64. 404 cuando no existe o no pertenece al usuario.

### 0054 - Crear o editar ruta

`PUT /api/v1/operator/escort/routes/{routeId}`. El cliente genera `routeId` UUID una vez y lo conserva en cada reintento. `revision` es `0` para creacion y la revision recibida para editar. Respuesta 200/201 devuelve `routeId`, `revision`, `status`, `updatedAt`.

```json
{
  "revision": 0,
  "name": "Ruta de custodia",
  "points": [
    {"pointId":"f0890fe8-7a96-4a52-b34e-10dc7c719100","kind":"START","order":0,"name":"Base","description":"","latitude":-2.170998,"longitude":-79.922359},
    {"pointId":"bcaa4fc2-933c-4d1c-b3ca-9356226f9c02","kind":"WAYPOINT","order":1,"name":"Control 1","description":"Verificar acceso","latitude":-2.172100,"longitude":-79.920800},
    {"pointId":"19dc8d1c-8338-4774-b86f-8ccefbca88f3","kind":"FINISH","order":2,"name":"Destino","description":"","latitude":-2.175100,"longitude":-79.918500}
  ]
}
```

Un borrador puede tener puntos incompletos; `READY` requiere un START, un FINISH y entre 0 y 15 WAYPOINT, todos con nombre y coordenada. Nombres maximo 120 caracteres; descripcion maximo 200; coordenadas WGS84 validas; `order` unico y contiguo, inicio primero y fin ultimo. `revision` evita sobrescribir cambios: respuesta 409 con `currentRevision` si no coincide. La ruta activa no se edita mientras tenga un recorrido abierto. PUT repetido con el mismo cuerpo y revision aplicada devuelve el mismo resultado sin crear otra version.

### 0055 y 0056 - Foto opcional por punto

`PUT .../photo`: cuerpo `image/jpeg` o `image/webp`, maximo 5 MiB, cabecera `X-Content-SHA256` (hex) y `Idempotency-Key` igual a `pointId` + hash. Respuesta 200: `{"pointId":"uuid","photoSha256":"hex","photoAvailable":true}`. Se comprueba que el punto pertenece a una ruta propia. `GET .../photo` responde el binario con `Content-Type`, `ETag`/SHA-256 y cache privada. 404 si no existe. CORE debe transportar bytes sin convertirlos a JSON.

### 0057 - Iniciar recorrido

`POST .../runs`:

```json
{"runId":"845fbf77-10cb-49ca-9d17-5ad429f6049c","assignmentId":"a6df66ba-32ed-48ef-af38-033366dfe0c2","startedAt":"2026-12-14T16:45:00Z"}
```

Comando verifica que la ruta esta READY, pertenece al escolta y que la asignacion publicada esta habilitada para la persona autenticada en ese momento. No puede haber dos recorridos activos simultaneos para el mismo empleado. Respuesta 201: `{"runId":"uuid","status":"ACTIVE","startedAt":"...","routeRevision":3}`. Repetir el mismo `runId` devuelve la misma ejecucion.

### 0058 - Posiciones GPS

`POST /api/v1/operator/escort/runs/{runId}/positions`:

```json
{"samples":[{"sampleId":"c4a1d983-8a65-4a17-972a-c7504591ad44","capturedAt":"2026-12-14T16:45:20Z","latitude":-2.171000,"longitude":-79.922300,"accuracyMeters":12.5}]}
```

Hasta 100 muestras por lote, ordenadas por `capturedAt`; envio normal cada 20 segundos. La app conserva muestras sin red y reintenta con los mismos `sampleId`. Respuesta 200: `{"acceptedSampleIds":["uuid"],"duplicateSampleIds":[],"rejected":[]}`. Solo retirar del outbox las muestras reconocidas. Comando rechaza ejecucion ajena, coordenadas invalidas, fechas futuras irrazonables o una antiguedad mayor que la politica aprobada. La ausencia de GPS debe quedar visible como brecha, nunca inventar puntos.

### 0059 - Finalizar recorrido

`POST /api/v1/operator/escort/runs/{runId}/finish`:

```json
{"finishedAt":"2026-12-14T18:10:00Z","lastSampleId":"c4a1d983-8a65-4a17-972a-c7504591ad44"}
```

Campos opcionales desde 16/12/2026 (compatibles con clientes anteriores, contrato v1 sin cambios de path ni metodo): `completed` (booleano; si se omite se asume `true`) y `observation` (texto). Con `"completed": false` la observacion es obligatoria, entre 10 y 500 caracteres. Si el recorrido esta suspendido, el cierre termina la pausa abierta en `finishedAt`.

```json
{"finishedAt":"2026-12-14T18:10:00Z","completed":false,"observation":"Traslado cancelado por el cliente en el hito 2."}
```

Respuesta 200: `{"runId":"uuid","status":"FINISHED","startedAt":"...","finishedAt":"...","routeRevision":3,"suspendedAt":null,"pausedSeconds":420,"completed":false,"observation":"..."}`. Idempotente. La app debe enviar posiciones pendientes antes de finalizar o conservarlas para sincronizacion posterior. El cierre no modifica la ruta definida.

### 0060 - Suspender recorrido

`POST /api/v1/operator/escort/runs/{runId}/suspend`:

```json
{"suspendedAt":"2026-12-14T17:20:00Z","reason":"Parada tecnica"}
```

`reason` es opcional (maximo 200). Pasa el recorrido de `ACTIVE` a `SUSPENDED` y abre una pausa en `escort_route_run_pause`. Idempotente por `runId` + `suspendedAt`; otra hora con el recorrido ya suspendido responde 409; recorrido finalizado responde 409. Mientras esta suspendido, 0058 rechaza muestras capturadas mas de 2 minutos despues de `suspendedAt`. Un recorrido suspendido sigue abierto: bloquea iniciar otro recorrido y editar la ruta. Respuesta 200 con la misma estructura de 0059 y `status":"SUSPENDED"`.

### 0061 - Reanudar recorrido

`POST /api/v1/operator/escort/runs/{runId}/resume`:

```json
{"resumedAt":"2026-12-14T17:27:00Z"}
```

Cierra la pausa abierta, suma su duracion a `pausedSeconds` y vuelve a `ACTIVE`. Idempotente por `runId` + `resumedAt` (repetir tras reanudar devuelve el mismo estado); si el recorrido no esta suspendido con otra hora responde 409. Respuesta 200 con `status":"ACTIVE"`.

### 0062 - Eliminar ruta

`DELETE /api/v1/operator/escort/routes/{routeId}` sin body. Baja logica: la ruta pasa a `status = INACTIVE` con `inactivated_at`; no se borran puntos, fotos ni recorridos. Desde ese momento 0052 no la lista y 0053, 0054, 0055 y 0057 responden 404 como si no existiera. Seguimiento de escoltas (web) tampoco la muestra en la lista de rutas del escolta; su historial de recorridos se conserva. Respuesta 204. Idempotente: repetir sobre una ruta ya eliminada, o inexistente para el escolta, responde 204. Con un recorrido abierto (ACTIVE o SUSPENDED) responde 409 "Finaliza el recorrido antes de eliminar la ruta".

## 5. Seguridad, errores y operacion

- CORE retransmite `Authorization: Bearer ...` sin sustituir el usuario; Comando deriva instancia, persona y empleado desde IDENT. No incluir la API key de Google en CORE ni en estos contratos.
- Todas las operaciones tienen aislamiento por Instancia PE y propietario. 403 para rol o asignacion no autorizados; 404 para ruta/ejecucion ajena; 409 para revision o ejecucion incompatible; 422 para datos invalidos. No revelar que existe una ruta de otro usuario.
- Los IDs idempotentes se generan una vez en el movil y se conservan en reintentos. CORE no debe reescribir body, `Idempotency-Key`, `Authorization`, `Content-Type` ni los segmentos de path.
- HTTPS obligatorio. No registrar token, coordenadas exactas ni fotos en logs de CORE. Registrar `correlationId`, interconexion, estado HTTP y latencia.
- Configurar los once bindings (0052-0062) por separado en DEVELOPMENT y PRODUCTION. Primero desplegar Comando, luego configurar CORE, despues habilitar la sincronizacion en Operador. No marcar ACTIVA una interconexion que apunta a un endpoint inexistente.

## 6. Pruebas de aceptacion para CORE

1. Resolver cada ID en DEVELOPMENT y PRODUCTION y comprobar host, path y metodo; DEV apunta a `/dev.comando`, PROD a `/comando`.
2. Crear ruta con inicio, tres hitos y fin; listar y leer detalle, incluyendo orden y fotos.
3. Editar con revision vigente; provocar 409 con una revision anterior.
4. Intentar leer o modificar ruta de otro empleado o Instancia PE; Comando rechaza sin filtrar informacion.
5. Iniciar ruta con asignacion publicada, enviar dos lotes GPS, repetirlos y comprobar que no hay duplicados.
6. Desconectar 2 minutos, generar muestras offline, reconectar y verificar reconocimiento de cada `sampleId`.
7. Finalizar, reintentar el mismo cierre y comprobar una sola ejecucion finalizada.
8. Probar un punto 16, una foto >5 MiB, latitud invalida y un token sin `ESCOLTA_LIDER`.
9. Suspender, reintentar la misma suspension, reanudar y comprobar `pausedSeconds`; intentar iniciar otra ruta mientras esta suspendida (409).
10. Finalizar desde la pausa con `completed:false` sin observacion (400) y con observacion valida (200).
11. Eliminar una ruta (204), repetir (204), comprobar que 0052 no la lista y 0053 responde 404; intentar eliminar una ruta en curso (409).

## 7. Trabajo pendiente por equipo

**SGI Comando:** desplegar la migracion V236 y los ocho endpoints, y ejecutar pruebas de integracion con PostgreSQL y almacenamiento de fotos. **CORE:** reservar IDs, contratos y bindings por ambiente, preservando identidad y bytes de foto. **SGI Operador:** sustituir el guardado local provisional por sincronizacion con 0052-0059 y agregar el seguimiento GPS de 20 segundos con outbox, notificacion de servicio y restauracion tras reinicio. Hasta completar los tres componentes, Mi Ruta es un borrador local y no se debe presentar como seguimiento operativo.
