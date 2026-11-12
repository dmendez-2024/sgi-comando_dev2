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
- `observation` admite hasta 1000 caracteres.
- No se admiten activos ni evidencias duplicadas.
- La respuesta incluye `inventoryDeliveryStatus`: `NOT_REQUIRED`, `PENDING`, `DELIVERED` o `FAILED`.

Detalle del relevo completado: cada relevo de `GET /api/v1/operator/reliefs` trae `inventoryReport.items[]` con `assetId`, `code`, `description`, `condition`, `previousCondition`, `observation` y `evidenceIds`.

## 5. SGI Comando reporta a SIC:RRMM

Contrato de RRMM recibido el 2026-11-12:

- Interconexión: `SGI_COM_SIC_RRMM_0002_v001`
- Interfaz: `SGI_COM_SIC_RRMM_0002_IF01`
- Método: `POST`
- URL DEVELOPMENT: `https://apps.cajamarca.ec/dev.rrmm/api/v1/assets/control/integrations/sgi/handovers`
- Binding CORE: base `https://apps.cajamarca.ec` + ruta `/dev.rrmm/api/v1/assets/control/integrations/sgi/handovers` (no duplicar el prefijo `/dev.rrmm`). Autenticación resuelta en CORE; pendiente de verificación real.
- Una solicitud por activo identificado. `eventUid` es un UUID determinista de `reliefEventId` y código del activo; `Idempotency-Key` usa el mismo valor. Ambos se conservan en los reintentos.

Solicitud:

```json
{
  "eventUid": "8ea47e73-765d-3864-9635-d8a60b9079e0",
  "assetCode": "ACT-00000001",
  "positionReference": "PUE-001",
  "reportedCondition": "DAMAGED",
  "observation": "Pantalla rota",
  "reportedAt": "2026-11-12T10:30:00-05:00",
  "reporterReference": "id-del-agente"
}
```

`positionReference` usa el mismo código de Puesto que la consulta de tenencias (`holderReference`), nunca el UUID interno del puesto. `reportedAt` usa `executedAt` del relevo. `reporterReference` usa el ID del empleado; `reporterName` es opcional y se omite porque este flujo no dispone de un nombre verificado.

| Condición conservada en Comando | `reportedCondition` enviado a RRMM |
| --- | --- |
| `GOOD` | `GOOD` |
| `WITH_ISSUE` | `OBSERVATION` |
| `DAMAGED` | `DAMAGED` |
| `MISSING` | `NOT_FOUND` |
| `REPLACED` | `OBSERVATION` |
| `NOT_VERIFIED` | `OBSERVATION` |

Para `REPLACED` y `NOT_VERIFIED`, la observación enviada comienza con `Estado SGI: <estado original>` y conserva después el texto del agente. El estado y texto originales permanecen intactos en Comando. El contrato RRMM no especifica un límite de longitud para la observación; hay que verificar que acepte el prefijo más los 1000 caracteres admitidos en SGI.

Las evidencias fotográficas permanecen asociadas al relevo en Comando; este endpoint no recibe `evidenceIds` ni archivos. `observation` se omite si está vacía, salvo en los dos estados que requieren explicar la conversión.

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
