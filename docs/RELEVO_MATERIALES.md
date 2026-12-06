# Materiales en el relevo (Operador → SGI Comando → SIC:RRMM)

Qué hace SGI Comando con los materiales (bienes asignados al Puesto) cuando un agente hace un relevo desde la app Operador: de dónde salen los datos, dónde se guarda cada cosa y qué se envía a SIC:RRMM.

> Basado en el código de `backend` (rama `robertoSgiComandoDev`, 2026-12-01). Las interconexiones con RRMM figuran en el catálogo con `targetImplementationStatus: BLOCKED`, y la autenticación vía CORE y la pantalla de RRMM todavía requieren verificación de punta a punta.

---

## 1. Resumen

```
            (1) consulta tenencias              (6) reporta novedades
SIC:RRMM  ───────────────────────►  SGI Comando  ───────────────────────►  SIC:RRMM
  ▲         GET holdings del Puesto     │   ▲      POST handovers (1 por material)
  │                                     │   │
  │  (7) descarga foto del material     │   │ (2) contexto con materiales
  └──────── GET /api/v1/integration/    │   │ (3) fotos de materiales
            rrmm/materials/{id}/photo   ▼   │ (4) relevo con inventario
                                     App Operador
```

| Paso | Qué pasa | Dónde queda |
|---|---|---|
| 1 | Comando consulta a RRMM los materiales asignados al Puesto | `inventory_expected_asset`, `inventory_sync_state` |
| 2 | La app recibe la lista de materiales en el contexto del relevo | — (respuesta HTTP) |
| 3 | El agente toma fotos de los materiales | MinIO `sgi-evidence` + `evidence_object` |
| 4 | El agente confirma el relevo con el estado de cada material | `inventory_report`, `inventory_report_item`, `inventory_report_item_evidence` |
| 5 | Si todo está bien (`GOOD`), no se envía nada | `inventory_report.delivery_status = NOT_REQUIRED` |
| 6 | Si hay novedades, un proceso cada 60 s las envía a RRMM | `inventory_report.delivery_status = DELIVERED / PENDING / FAILED` |
| 7 | RRMM descarga la foto del material desde Comando | lectura de MinIO |

---

## 2. De dónde sale la información de los materiales

**Fuente: SIC:RRMM.** SGI Comando no es el dueño del catálogo de materiales; solo los consulta.

- **Interconexión:** `SGI_COM_SIC_RRMM_0001_v001` (interfaz `SGI_COM_SIC_RRMM_0001_IF01`)
- **Llamada:** `GET /dev.rrmm/api/v1/operations/movements/holdings?holderType=POSITION&holderReference={código del Puesto}`
- **Autenticación:** token de servicio de SGI (cliente M2M `sgi-com-to-sic-rrmm`). El token del operador **nunca** se reenvía a RRMM.
- **Cuándo se consulta:** cada vez que la app pide el contexto del relevo (`GET /api/v1/operator/runtime`), y también en `GET /api/v1/operator/posts/{postReference}/holdings`.
- **Código:** `InventoryService.runtime()` → `SicRrmmAdapter.expectedAssets()`.

### Qué se acepta de la respuesta

Por cada tenencia (`items[]`), `SicRrmmAdapter.parseHoldings()` exige:

| Campo RRMM | Regla |
|---|---|
| `recordType` | `IDENTIFIED`, `FUNGIBLE` o `LOTTED` |
| `holderType` / `holderReference` | `POSITION` y el código del Puesto consultado (si no, se rechaza toda la respuesta) |
| `recordId` | UUID único → se usa como `assetId` |
| `productId` | UUID |
| `assetCode` (IDENTIFIED) / `productCode` (otros) | → `code` |
| `productName` | → `description` |
| `status` | debe ser `ASSIGNED` |
| `quantity` | mayor que 0 |
| `serialNumber`, `lotCode` | opcionales |

- `expectedCondition` siempre se fija en `UNKNOWN` (RRMM no informa un estado esperado), así que `inventory_report_item.compliant` queda en `null`.
- Se calcula una **versión de la fuente** (`sourceVersion`, SHA-256 de las tenencias ordenadas). Si RRMM no devuelve nada, la versión es `RRMM-EMPTY`.

### Copia local

Cada consulta correcta reemplaza la copia local del Puesto:

- **`inventory_expected_asset`**: un registro por material (`asset_id`, `product_id`, `code`, `description`, `record_type`, `quantity`, `serial_number`, `lot_code`, `source_payload` con el JSON original de RRMM, `active`). Los materiales que ya no vienen quedan con `active = false`.
- **`inventory_sync_state`**: por Puesto, `source_version`, `item_count` y `fetched_at` (última consulta válida).

### Qué recibe la app

En el contexto del relevo (`inventory`):

| `status` | Significado |
|---|---|
| `AVAILABLE` | RRMM respondió; datos actuales |
| `STALE` | RRMM falló; se muestran los datos de la última consulta válida (con `warning` y `fetchedAt`) |
| `PENDING_SOURCE` | RRMM falló y nunca hubo una consulta válida para el Puesto |

- `items[]`: materiales **identificados** (`IDENTIFIED`, con código de activo). **Son los únicos que se reportan en el relevo.**
- `materials[]`: materiales **fungibles o por lote** (`FUNGIBLE`, `LOTTED`). Se muestran, pero no se reportan.
- Para cada material identificado se precarga `lastCondition` / `lastObservation` / `lastReportedAt`: el último estado reportado de ese activo en **cualquier** Puesto (el activo pudo moverse). Viene de `inventory_report_item`.
- En Puestos de Coordinación no hay inventario (`PENDING_SOURCE`, sin ítems).

---

## 3. Fotos de los materiales

Se suben **antes** de confirmar el relevo.

- **Endpoint:** `POST /api/v1/operator/evidences` (multipart) con `targetType = INVENTORY_ASSET` y `targetId = assetId`.
- **Archivo:** MinIO, bucket `sgi-evidence` (`SGI_STORAGE_EVIDENCE_BUCKET`), clave `evidence/AAAA/MM/{eventId}/{photoId}.{ext}`.
- **Registro:** tabla **`evidence_object`** (bucket, `object_key`, tipo de contenido, `event_id`, `assignment_id`, `username`, `target_type`, `target_id`).
- **URL pública** guardada en `evidence_object.photo_url`: `{base del ambiente}/api/v1/integration/rrmm/materials/{photoId}/photo`. La base sale de `sgi.evidence.public-base-url` (o su variante por ambiente). Se guarda para todos los materiales, incluso los `GOOD` y aunque el envío a RRMM falle.

---

## 4. Qué envía la app al confirmar el relevo

`POST /api/v1/operator/executions` con el evento de relevo. La parte de materiales:

```json
{
  "inventoryStatus": "REPORTED",
  "inventoryItems": [
    {
      "assetId": "…recordId de RRMM…",
      "condition": "DAMAGED",
      "observation": "Pantalla rota",
      "evidenceIds": ["…id de evidence_object…"]
    }
  ]
}
```

### `inventoryStatus`

| Valor | Comportamiento |
|---|---|
| ausente / `NOT_REPORTED` | Relevo sin inventario. Se acepta; no debe traer `inventoryItems`. |
| `PENDING_SOURCE` | RRMM no entregó materiales. Se acepta; no debe traer `inventoryItems`. |
| `REPORTED` / `COMPLETE` | Se valida y guarda el inventario (abajo). |

### `condition` por material

`GOOD`, `WITH_ISSUE`, `DAMAGED`, `MISSING`, `REPLACED`, `NOT_VERIFIED`.

### Validaciones (`InventoryService.recordReport()`)

- Si el contexto está en `PENDING_SOURCE`, no se puede reportar inventario.
- Deben venir **exactamente todos** los materiales identificados esperados del Puesto (ni más, ni menos, sin repetidos).
- `DAMAGED` exige al menos una foto.
- Cada foto debe existir en `evidence_object` para ese mismo relevo, asignación, material y usuario.
- `observation` hasta 2000 caracteres.

---

## 5. Dónde se guarda el inventario del relevo

Todo en la misma transacción que el relevo (`relief_event`, `operator_relief_submission`).

| Tabla | Contenido |
|---|---|
| **`relief_event.inventory_result`** | El `inventoryStatus` recibido |
| **`operator_relief_submission.payload_json`** | El envío completo de la app, tal cual llegó (incluye `inventoryItems`) |
| **`operator_relief_submission.context_json`** | El contexto con el que se validó (incluye la lista de materiales esperados) |
| **`inventory_report`** | Un registro por relevo: relevo, asignación, Puesto, punto, agente, `source_version`, `inventory_status`, `payload_json` (lo que se enviará a RRMM), `payload_hash`, `delivery_status`, `delivery_attempts`, `next_attempt_at`, `delivered_at`, `last_error` |
| **`inventory_report_item`** | Un registro por material: `asset_id`, `product_id`, `asset_code`, `asset_description`, `expected_condition`, `observed_condition`, `previous_condition` (último estado conocido), `observation`, `compliant` |
| **`inventory_report_item_evidence`** | Relación material ↔ foto (`report_item_id`, `evidence_id`, `sort_order`) |
| **`evidence_object`** + MinIO | Las fotos (paso 3) |

El `payload_json` de `inventory_report` incluye además `reporterReference` (cédula) y `reporterName` del agente, tomados de **`employee_operational_snapshot`**.

### Estado de entrega (`inventory_report.delivery_status`)

| Valor | Significado |
|---|---|
| `NOT_REQUIRED` | Todos los materiales están `GOOD`, o el relevo no trae inventario. No se llama a RRMM. |
| `PENDING` | Hay novedades; espera el envío automático. |
| `DELIVERED` | RRMM respondió 2xx para todos los materiales con novedad. |
| `FAILED` | Se agotaron 10 intentos; el error queda en `last_error`. |

La respuesta a la app incluye `inventoryStatus` e `inventoryDeliveryStatus`, y avisos como "Reporte de inventario pendiente de entrega a SIC:RRMM".

---

## 6. Envío a SIC:RRMM

- **Interconexión:** `SGI_COM_SIC_RRMM_0002_v001` (interfaz `SGI_COM_SIC_RRMM_0002_IF01`)
- **Llamada:** `POST /dev.rrmm/api/v1/assets/control/integrations/sgi/handovers`
- **Quién lo hace:** proceso programado `InventoryService.retryPending()`, **cada 60 s**, hasta 20 reportes `PENDING` por vez. No se envía en línea con el relevo.
- **Una llamada por material con novedad.** Los `GOOD` se quedan solo en Comando.

### Cuerpo de cada llamada

| Campo | Origen |
|---|---|
| `eventUid` | UUID determinístico de (id del relevo + código del material). También va como clave de idempotencia: un reintento no duplica el registro en RRMM. |
| `assetCode` | Código del material |
| `positionReference` | Código del Puesto |
| `reportedCondition` | Traducción de `condition` (tabla abajo) |
| `observation` | Observación del agente (máx. 2000) |
| `reportedAt` | Fecha de ejecución del relevo |
| `reporterReference` | Cédula del agente (o su `employeeId` si no hay cédula) |
| `reporterName` | Nombre del agente |
| `photoUrl` | Solo el `object_key` de la primera foto del material (`evidence/AAAA/MM/…`); RRMM le antepone la URL base de Comando |

### Traducción de estados

| SGI (`condition`) | RRMM (`reportedCondition`) | ¿Se envía? |
|---|---|---|
| `GOOD` | — | No |
| `WITH_ISSUE` | `OBSERVATION` | Sí |
| `DAMAGED` | `DAMAGED` | Sí |
| `MISSING` | `NOT_FOUND` | Sí |
| `REPLACED` | `OBSERVATION` (observación con prefijo `Estado SGI: REPLACED.`) | Sí |
| `NOT_VERIFIED` | `OBSERVATION` (observación con prefijo `Estado SGI: NOT_VERIFIED.`) | Sí |

### Reintentos

- Si falla cualquier material, el reporte completo queda `PENDING` y se reintenta (los materiales ya aceptados no se duplican por el `eventUid`).
- Espera creciente: 30 s, 1 min, 2 min, 4 min… hasta 1 h.
- Al décimo intento fallido queda en `FAILED`.
- Antes de enviar, si hay fotos nuevas por enlazar, se actualiza el `payload_json` y el envío se hace en la siguiente pasada (para que RRMM ya pueda descargar la foto).

### Descarga de fotos por RRMM

RRMM obtiene la imagen desde Comando con `GET /api/v1/integration/rrmm/materials/{photoId}/photo`. Este endpoint solo expone fotos de materiales (`target_type = INVENTORY_ASSET`), leídas desde MinIO.

---

## 7. Dónde está en el código

| Tema | Archivo |
|---|---|
| Contexto del relevo y confirmación | `operator/OperatorResource.java` (`/runtime`, `/executions`) |
| Contrato del evento de relevo | `operator/ReliefContract.java` |
| Consulta de materiales, copia local, reporte, reintentos | `inventory/InventoryService.java` |
| Llamadas HTTP a RRMM y traducción de estados | `integration/SicRrmmAdapter.java` |
| Qué cuenta como novedad | `inventory/RrmmHandoverPolicy.java` |
| URLs y lectura de fotos de materiales | `inventory/InventoryEvidenceUrls.java`, `inventory/RrmmHandoverPhotos.java` |
| Subida de fotos | `operator/OperatorEvidenceResource.java` (`/evidences`) |
| Catálogo de interconexiones | `resources/interconnections/sgi-comando-catalog.json` |
