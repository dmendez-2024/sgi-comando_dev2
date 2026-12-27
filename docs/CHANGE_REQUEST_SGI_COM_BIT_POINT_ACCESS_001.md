# CR — SGI_COM BIT-POINT-ACCESS-001

- Fecha: 2026-10-10
- Programa: `SGI_COM`
- Vertical: Bitácora (`SGI-09`)
- Estado: `IMPLEMENTADO / PENDIENTE DE HOMOLOGACIÓN CORE Y UAT`
- Clasificación: `REQUIERE APROBACIÓN`

## Objetivo

Permitir que SGI OPERADOR consulte los ingresos activos del Punto durante una ventana de 48 horas y registre su salida conservando el ingreso, la fecha, el actor y la trazabilidad completa.

## Alcance

1. Los registros nuevos de Bitácora quedan con estado `INSIDE`.
2. Cada Punto mantiene una versión incremental independiente.
3. La carga inicial devuelve únicamente registros `INSIDE` de las últimas 48 horas.
4. Las consultas posteriores pueden solicitar cambios con `afterVersion`.
5. Registrar una salida actualiza el registro a `EXITED`; nunca elimina el ingreso.
6. Se conservan `exitedAt`, empleado y usuario que registraron la salida.
7. `expectedVersion` evita cierres concurrentes incompatibles.
8. `exitOperationId` e `Idempotency-Key` hacen seguro el reintento offline.
9. Operaciones / Bitácora muestra Ingreso, Salida, campos dinámicos y línea de tiempo.

## Contratos

### Consulta activa e incremental

- Interconexión: `SGI_OPR_SGI_COM_0020_v001`.
- Interfaz: `SGI_OPR_SGI_COM_0020_IF01`.
- Método: `GET`.
- Ruta: `/api/v1/operator/logbook-records/active`.
- Query: `assignmentId` obligatorio y `afterVersion` opcional.

### Registro de salida

- Interconexión: `SGI_OPR_SGI_COM_0021_v001`.
- Interfaz: `SGI_OPR_SGI_COM_0021_IF01`.
- Método: `POST`.
- Ruta: `/api/v1/operator/logbook-records/{recordId}/exit`.
- Idempotencia: `Idempotency-Key` debe coincidir con `exitOperationId`.
- Si existe un protocolo activo de aplicación `EGRESO` en el puesto con la misma acreditación del ingreso (se compara el nombre), tiene prioridad sobre `AMBOS` y el envío incluye `exitProtocolId`, `exitProtocolVersion`, `exitAccreditationId` y `exitFieldValues`; se validan los campos configurados.
- Si no existe un protocolo de `EGRESO` para esa acreditación (solo hay `AMBOS`, `INGRESO` o un `EGRESO` de otras acreditaciones), el agente registra la salida desde los registros del punto con una Observación opcional (`exitComments`, máximo 500 caracteres). En este caso se omiten los datos de protocolo y se conserva la auditoría de la salida, el punto y la operación idempotente.
- En un protocolo de Egreso con un campo QR, `exitQrValues` envía temporalmente el QR por `fieldId`; el backend resuelve su identidad y la compara con el ingreso abierto del mismo Punto antes de marcarlo como `EXITED`. El QR crudo no se guarda en `exit_field_values_json`: allí se conserva la identificación verificada.
- `exitEvidenceFieldIds` registra los campos con evidencia de salida y `exitEvidenceOrigins` distingue `CAMARA` de `LISTA_BLANCA`. La fotografía se envía por el flujo de evidencias de Bitácora después de confirmar la salida. La migración V184 conserva los identificadores y orígenes de esas evidencias.

### Salida tardía (aprobada el 2026-12-22)

- Una salida es tardía si la persona o el vehículo regresa y su ingreso anterior sigue abierto, o si el ingreso lleva más de 48 horas abierto. La registra el agente, sin autorización de monitorista ni coordinador.
- El envío incluye `lateExit=true` y `lateExitReason` (la Observación, obligatoria, de 5 a 300 caracteres). SGI_COM guarda la hora real del cierre. Si la acreditación tiene protocolo de `EGRESO`, también se envía su formulario.
- Una salida sin `lateExit` cuya `exitedAt` supera en más de 48 horas al ingreso se rechaza con `409` y el ingreso abierto en `openEntry`. Una salida registrada a tiempo sin conexión se acepta aunque llegue después.
- El nuevo ingreso de quien sigue dentro se rechaza con `409` y `openEntry`. La búsqueda por placa (`ALREADY_INSIDE`) devuelve también `code` y `openEntry`.

### Búsqueda de ingresos abiertos

- Interconexión existente: `SGI_OPR_SGI_COM_0035_v001`, interfaz `SGI_OPR_SGI_COM_0035_IF01`, `POST /api/v1/operator/access-control/qr/resolve`. No agrega rutas ni registros en CORE.
- `purpose=EXIT_SEARCH` busca el texto de `qrValue` (mínimo 3 letras o números) en la identificación, los nombres, los apellidos y la placa de los ingresos `INSIDE` del Punto asignado, sin límite de antigüedad. Devuelve hasta 20 registros.
- Cada registro de la respuesta agrega `objectType`. El texto viaja en el cuerpo, nunca en la URL, porque es un dato personal.

Los identificadores deberán ser confirmados por CORE antes de producción.

## Datos

La migración `V74__operator_logbook_presence_sync.sql` añade datos de salida, actor, operación idempotente, versión del registro y versión del Punto. Los registros históricos `REGISTERED` se homologan a `INSIDE` sin perder contenido.

## Seguridad y aislamiento

- SGI_COM deriva tenant, empleado, usuario y Punto desde la identidad y la asignación autenticadas.
- No se permite cerrar un acceso perteneciente a otro Punto.
- El cliente no declara el actor de salida.
- El usuario demo `agente` no consume estos contratos; su persistencia permanece local en SGI OPERADOR.

## Rollback

Deshabilitar las interfaces `0020/0021` en CORE y retirar su consumo desde SGI OPERADOR. La migración es aditiva y los datos de ingreso/salida deben conservarse para auditoría.
