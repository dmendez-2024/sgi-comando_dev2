# Contrato de inventario SGI Operador ↔ SGI Comando ↔ SIC:RRMM

Fecha: 2026-10-07  
Versión contractual: `v1`

## Responsabilidades

- `SIC_RRMM` es la fuente maestra de activos, materiales y sus tenencias; la condición observada se registra durante el relevo.
- `SGI_COM` mantiene una instantánea por Puesto, la entrega al Operador y conserva los reportes del relevo.
- `SGI_OPR` presenta los activos al agente, carga evidencias y reporta la condición observada.
- Si RRMM no responde, SGI Comando entrega la última instantánea como `STALE`; sin instantánea responde `PENDING_SOURCE`.
- El relevo se conserva aunque la entrega del reporte a RRMM falle. SGI reintenta la entrega hasta diez veces.

## Cabeceras de integración

Las llamadas entre sistemas usan:

```http
Authorization: Bearer <credencial-resuelta-por-credential_ref>
X-Correlation-Id: <uuid-o-identificador-trazable>
X-Interconnection-Id: <id-canónico-versionado>
X-Contract-Version: v1
Idempotency-Key: <clientRequestId>  # obligatorio en operaciones POST
```

Las URL efectivas y credenciales se resuelven desde CORE. SGI Comando no almacena secretos del otro sistema en el contrato.

## 1. SGI Comando consulta las tenencias del puesto

- Interconexión: `SGI_COM_SIC_RRMM_0001_v001`
- Interfaz: `SGI_COM_SIC_RRMM_0001_IF01`
- Método: `GET`
- Ruta RRMM: `/dev.rrmm/api/v1/operations/movements/holdings?holderType=POSITION&holderReference={idPuesto}`.
- `idPuesto` es el código del puesto en SGI Comando, no su UUID local.

Respuesta:

```json
{
  "items": [
    {
      "recordType": "IDENTIFIED",
      "recordId": "0f339371-d769-4ded-9f11-a4b42e71505c",
      "holderType": "POSITION",
      "holderReference": "GGTT01",
      "productId": "62799de6-9cbd-4ae7-b77a-6a0956c58abc",
      "productCode": "RAD",
      "productName": "Radio portátil",
      "assetCode": "RAD-001",
      "quantity": 1,
      "status": "ASSIGNED"
    },
    {
      "recordType": "LOTTED",
      "recordId": "c9bc8960-81a7-44df-807c-48ffbf67dc73",
      "holderType": "POSITION",
      "holderReference": "GGTT01",
      "productId": "65c07e86-8e0d-4058-8e95-189ea4bb734f",
      "productCode": "BAT",
      "productName": "Batería",
      "quantity": 3.5,
      "lotCode": "LOT-01",
      "status": "ASSIGNED"
    }
  ]
}
```

SGI Comando valida `recordId`, `recordType`, `holderType`, `holderReference`, `productId`, `productName`, `quantity` y `status`. El `sourceVersion` local se calcula desde el contenido recibido. Los activos `IDENTIFIED` se usan en la confirmación del relevo; los saldos `FUNGIBLE` y `LOTTED` se muestran por separado.

## 2. SGI Operador obtiene el inventario

- Interconexión: `SGI_OPR_SGI_COM_0001_v001`
- Método: `GET`
- Ruta SGI Comando: `/api/v1/operator/runtime?assignmentId={assignmentId}`
- Autenticación: identidad del usuario Operador y vínculo activo usuario-empleado.

Fragmento de respuesta:

```json
{
  "inventory": {
    "status": "AVAILABLE",
    "sourceVersion": "RRMM-HOLDINGS-<hash>",
    "fetchedAt": "2026-10-07T18:30:00Z",
    "items": [
      {
        "assetId": "0f339371-d769-4ded-9f11-a4b42e71505c",
        "productId": "62799de6-9cbd-4ae7-b77a-6a0956c58abc",
        "code": "RAD-001",
        "description": "Radio portátil",
        "expectedCondition": "UNKNOWN",
        "assignmentStatus": "ASSIGNED",
        "critical": false,
        "recordType": "IDENTIFIED",
        "quantity": 1,
        "lastCondition": "WITH_ISSUE",
        "lastObservation": "Antena floja",
        "lastReportedAt": "2026-10-06T18:31:00Z"
      }
    ],
    "materials": [
      {
        "recordId": "c9bc8960-81a7-44df-807c-48ffbf67dc73",
        "productId": "65c07e86-8e0d-4058-8e95-189ea4bb734f",
        "code": "BAT",
        "description": "Batería",
        "recordType": "LOTTED",
        "quantity": 3.5,
        "lotCode": "LOT-01"
      }
    ]
  }
}
```

`lastCondition`, `lastObservation` y `lastReportedAt` vienen del último relevo que reportó el activo, en cualquier Puesto. El Operador precarga con ellos el estado del activo. Si el activo nunca se reportó, no vienen. No forman parte de `configurationVersion`.

Estados de lectura:

| Estado | Acción del Operador |
|---|---|
| `AVAILABLE` | Presenta activos y materiales; exige confirmar los activos identificados. |
| `STALE` | Presenta la última instantánea, muestra advertencia y permite reportar. |
| `PENDING_SOURCE` | No presenta activos y envía el relevo con ese mismo estado. |

## 3. Evidencia por activo

- Interconexión: `SGI_OPR_SGI_COM_0002_v001`
- Método: `POST multipart/form-data`
- Ruta: `/api/v1/operator/evidences`
- `targetType`: `INVENTORY_ASSET`
- `targetId`: `assetId`
- `eventId`: identificador del relevo que se enviará después.

Cada archivo conserva la idempotencia por `clientEvidenceId`. Se admite una foto por activo y relevo. Un activo con condición `DAMAGED` requiere por lo menos una evidencia válida del mismo evento, asignación, activo y usuario.

La foto se sube antes de enviar el relevo. El Operador la descarga después con `GET /api/v1/operator/evidences/{evidenceId}/content?assignmentId={assignmentId}`, solo si la cargó el mismo usuario en esa asignación.

## 4. Operador confirma el inventario y el relevo

- Método: `POST`
- Ruta: `/api/v1/operator/executions`

Fragmento del evento `RELIEF_SUBMITTED`:

```json
{
  "type": "RELIEF_SUBMITTED",
  "eventId": "386e3a76-fad0-4dfd-a135-950531f696b5",
  "assignmentId": "ca2138df-3e12-4777-a275-e264e55dfb2c",
  "inventoryStatus": "REPORTED",
  "inventoryContractVersion": 2,
  "inventoryItems": [
    {
      "assetId": "0f339371-d769-4ded-9f11-a4b42e71505c",
      "condition": "DAMAGED",
      "observation": "Pantalla rota",
      "evidenceIds": ["e1498d8e-b7e9-4475-827d-1227ef4ab44f"]
    }
  ]
}
```

Reglas:

- `inventoryStatus`: `PENDING_SOURCE`, `REPORTED` o `COMPLETE`.
- Condiciones: `GOOD`, `WITH_ISSUE` (con novedad), `DAMAGED`, `MISSING`, `REPLACED`, `NOT_VERIFIED`.
- `inventoryContractVersion`: `1` o `2`. Sin el campo es `1` (apps anteriores). Con `2`, cada activo requiere al menos una foto en `evidenceIds`, y `WITH_ISSUE`, `DAMAGED` y `MISSING` requieren `observation`.
- Comando guarda en `previous_condition` el `lastCondition` que se le mostró al agente.
- Cuando el inventario está disponible, deben reportarse exactamente todos los activos de la versión incluida en `configurationVersion`.
- `observation` admite hasta 2000 caracteres (desde V156).
- No se admiten activos ni evidencias duplicadas.
- La respuesta incluye `inventoryDeliveryStatus`: `NOT_REQUIRED`, `PENDING`, `DELIVERED` o `FAILED`.

Detalle del relevo completado: cada relevo de `GET /api/v1/operator/reliefs` trae `inventoryReport.items[]` con `assetId`, `code`, `description`, `condition`, `previousCondition`, `observation` y `evidenceIds`.

## 5. SGI Comando reporta a SIC:RRMM

Contrato de RRMM actualizado el 2026-11-17:

- Interconexión: `SGI_COM_SIC_RRMM_0002_v001`
- Interfaz: `SGI_COM_SIC_RRMM_0002_IF01`
- Método: `POST`
- URL DEVELOPMENT: `https://apps.cajamarca.ec/dev.rrmm/api/v1/assets/control/integrations/sgi/handovers`
- Binding CORE: base `https://apps.cajamarca.ec` + ruta `/dev.rrmm/api/v1/assets/control/integrations/sgi/handovers` (no duplicar el prefijo `/dev.rrmm`). Autenticación resuelta en CORE; pendiente de verificación real.
- Solo se envían activos con novedad: `WITH_ISSUE`, `DAMAGED`, `MISSING`, `REPLACED` y `NOT_VERIFIED`. Los `GOOD` permanecen guardados en Comando y no se envían, aunque tengan observación. Si no hay novedades, se guarda todo el inventario y la entrega queda `NOT_REQUIRED`, sin invocar RRMM ni crear enlaces de fotos. Esta regla también aplica a reportes pendientes.
- Una solicitud por activo identificado con novedad. `eventUid` es un UUID determinista de `reliefEventId` y código del activo; `Idempotency-Key` usa el mismo valor. Ambos se conservan en los reintentos.

Solicitud:

```json
{
  "eventUid": "8ea47e73-765d-3864-9635-d8a60b9079e0",
  "assetCode": "ACT-00000001",
  "positionReference": "PUE-001",
  "reportedCondition": "DAMAGED",
  "observation": "Pantalla rota",
  "reportedAt": "2026-11-12T10:30:00-05:00",
  "reporterReference": "0912345678",
  "reporterName": "Nombre del agente",
  "photoUrl": "https://apps.cajamarca.ec/dev.comando/api/v1/integration/rrmm/handovers/photos/00000000-0000-0000-0000-000000000001?token=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
}
```

`positionReference` usa el mismo código de Puesto que la consulta de tenencias (`holderReference`), nunca el UUID interno del puesto. SGI identifica el activo por `assetCode`; el proveedor también admite `assetId`, pero no debe confundirse con el `recordId` de tenencias. `reportedAt` es opcional en RRMM; Comando lo envía desde `executedAt` del relevo. `reporterReference` (máx. 120) usa el documento de identificación del snapshot del empleado; si no existe, usa el UUID del empleado. `reporterName` (opcional, máx. 180) viene del nombre del mismo snapshot, limitado a 180 caracteres; se omite si no hay nombre disponible. Ambos se fijan al registrar el reporte, no en cada reintento.

| Condición conservada en Comando | `reportedCondition` enviado a RRMM |
| --- | --- |
| `GOOD` | No se envía |
| `WITH_ISSUE` | `OBSERVATION` |
| `DAMAGED` | `DAMAGED` |
| `MISSING` | `NOT_FOUND` |
| `REPLACED` | `OBSERVATION` |
| `NOT_VERIFIED` | `OBSERVATION` |

Para `REPLACED` y `NOT_VERIFIED`, la observación enviada comienza con `Estado SGI: <estado original>` y conserva después el texto del agente. El estado y texto originales permanecen intactos en Comando. RRMM admite 2000 caracteres. En estos dos estados, si el prefijo más el texto exceden 2000, se limita solo la copia enviada a RRMM; el original de hasta 2000 caracteres se conserva en Comando.

Las evidencias fotográficas permanecen asociadas al relevo en Comando; este endpoint no recibe `evidenceIds` ni archivos. `photoUrl` comparte la primera foto elegible del activo, por el orden de evidencia, y se omite si no hay foto o base pública configurada. `observation` se omite si está vacía, salvo en los dos estados que requieren explicar la conversión.

### Acceso a la foto desde RRMM

- `GET /api/v1/integration/rrmm/handovers/photos/{reportItemId}?token={token}` devuelve únicamente la imagen vinculada al activo reportado, sin la sesión del agente. Un token aleatorio de 256 bits concede esa lectura; sin token válido, con token revocado o para otro ítem/tenant responde 404. Se comprueban además evento, asignación, autor y activo de la evidencia.
- El vínculo conserva la misma URL en reintentos, sin caducidad automática para que la pantalla RRMM pueda consultar fotos históricas. Para revocar una URL, borrar `inventory_report_item.rrmm_photo_token_hash` del ítem correspondiente. La respuesta usa `Cache-Control: no-store`. Tratar el enlace completo como una credencial; no publicarlo ni registrar su query en logs del proxy.
- La base conocida de DEVELOPMENT es `https://apps.cajamarca.ec/dev.comando`, seleccionada por `SGI_INTERCONNECTIONS_ENVIRONMENT=DEVELOPMENT`. `SGI_RRMM_HANDOVER_PHOTO_BASE_URL` permite configurar explícitamente otra base HTTPS con su prefijo. Otros ambientes sin base omiten `photoUrl`. El proxy debe dirigir la nueva ruta al backend.
- La ruta existente `/api/operation/events/{eventId}/evidences/{evidenceId}/content` exige roles de Comando y se conserva. No se reutiliza como enlace de acceso anónimo.
- Los permisos y la URL se guardan antes de enviar el POST. Un reporte con enlaces recién creados permanece `PENDING` hasta el siguiente ciclo de la cola (cada 60 s), cuando la foto ya es consultable. La preparación del enlace no consume un intento de envío. Se envían solo las fotos de activos; no fotos faciales ni otras evidencias del relevo.
- `V158__rrmm_only_inventory_novelties.sql` permite el estado de entrega `NOT_REQUIRED` para inventarios conservados localmente sin novedades.
- `V156__rrmm_handover_photo_and_observation.sql` amplía la columna de observación y agrega hash del token e identificador de la foto compartida. El enlace de ejemplo anterior es ilustrativo y no da acceso a una imagen real.

No se ha suministrado un esquema de respuesta: el adaptador considera HTTP 2xx como acuse. Un error conserva el reporte para reintento; si un activo falla después de otros aceptados, se reenvía el lote con los mismos `eventUid`, por lo que RRMM debe deduplicarlos. El reporte completo solo queda `DELIVERED` cuando todas las solicitudes responden 2xx. Después de diez intentos fallidos queda `FAILED`; el relevo se conserva.

Reportes pendientes del contrato anterior: al primer reintento se resuelve el código de Puesto desde el UUID guardado y se persiste en el payload para los siguientes intentos. Reportes ya `DELIVERED` o `FAILED` no se reenvían automáticamente.

Pendiente de UAT: binding y autenticación en CORE, recepción y deduplicación reales, y visualización de daño/observaciones en la pantalla RRMM. La adaptación del envío no incorpora a la consulta de tenencias el estado ni las observaciones del maestro RRMM.

## 6. SIC:RRMM consulta el catálogo operativo de SGI Comando

- Interconexión: `SIC_RRMM_SGI_COM_0001_v001`
- Autenticación: `sgi.rrmm.inbound.credential-ref`.
- `GET /api/v1/integration/rrmm/companies/{companyId}/points`
- `GET /api/v1/integration/rrmm/points/{pointId}/posts`

Solo se exponen Puntos `ACTIVE`, asignados operativamente a la Compañía, y sus Puestos. Ambas respuestas incluyen `generatedAt`, `items[]` y una versión por registro basada en `updatedAt`.

## Persistencia y auditoría

La migración `V72__rrmm_inventory_integration.sql` crea las tablas y `V84__rrmm_holdings_snapshot.sql` agrega tipo de tenencia, cantidad, serie y lote:

- `inventory_expected_asset`: instantánea vigente de activos identificados y materiales.
- `inventory_sync_state`: versión y fecha de la última consulta válida.
- `inventory_report`: cabecera, JSON original, hash, correlación y estado de entrega.
- `inventory_report_item`: condición esperada, observada y precargada (`previous_condition`, desde `V94`) por activo.
- `inventory_report_item_evidence`: vínculo entre activo reportado y evidencia.

Los reportes pendientes se reintentan cada 60 segundos. Después de diez intentos quedan en `FAILED` para intervención operativa.

## Configuración necesaria para UAT

1. Verificar en CORE que el binding de `SGI_COM_SIC_RRMM_0001_v001` y su interfaz `SGI_COM_SIC_RRMM_0001_IF01` resuelva la ruta de tenencias indicada arriba.
2. Registrar en CORE el binding de `SGI_COM_SIC_RRMM_0002_v001` y su interfaz `SGI_COM_SIC_RRMM_0002_IF01`.
3. Configurar en el proveedor de credenciales la referencia `SIC_RRMM_SGI_COM_0001_v001`, o cambiar `SGI_RRMM_INBOUND_CREDENTIAL_REF`. En Docker local, el secreto se inyecta con `SGI_CREDENTIAL_SIC_RRMM_SGI_COM_0001_V001`.
4. SIC:RRMM debe exponer la consulta de tenencias y recibir el reporte de estado con las cabeceras canónicas.
5. SGI Operador debe consumir `inventory`, cargar evidencia con `INVENTORY_ASSET` y enviar `inventoryItems[]`.
