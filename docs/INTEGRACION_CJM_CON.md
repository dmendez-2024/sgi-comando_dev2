# SGI: Comando → Cajamarca PATRIÆ (CJM_CON) · Contrato v1

**Pedido:** CR-CJM_CON-0003 (equipo de Cajamarca PATRIÆ, 2026-12-21) · **Estado:** construido en SGI: Comando; falta crear en CORE las interconexiones y sus bindings, el cliente M2M en IDENT y la clave en OpenBao · **Código:** `backend/src/main/java/com/cajamarca/sgi/comando/cjmcon/`

CJM_CON es la app Cajamarca PATRIÆ. No es la app LEGADO CM_CON (Cajamarca Conmigo), cuya `SGI_COM_CM_CON_0001_v001` sigue sin cambios.

## Servicios

Los cinco son de solo lectura e inicia CJM_CON. Base: `/api/v1/integration/cjm-con`. CORE no maneja interfaces: cada URL tiene su propia interconexión.

| Interconexión | Servicio | Método y ruta |
|---|---|---|
| `CJM_CON_SGI_COM_0001_v001` | Asignación vigente de una persona | `GET /persons/{personaId}/current-assignment` |
| `CJM_CON_SGI_COM_0002_v001` | Historial operativo | `GET /persons/{personaId}/operational-history?page=1&limit=100&since=…` |
| `CJM_CON_SGI_COM_0003_v001` | Turnos y horas | `GET /persons/{personaId}/shifts-summary?from=AAAA-MM-DD&to=AAAA-MM-DD` |
| `CJM_CON_SGI_COM_0004_v001` | Compañías y puntos | `GET /companies?since=…` |
| `CJM_CON_SGI_COM_0005_v001` | Asignación de varias personas | `GET /current-assignments?personaIds=6125,6126` (hasta 100) |

Se usa la numeración del CR §4.1 y de CONTRATO_SGI_COM.md §0 para 0001 a 0004. La 0005 es nueva: en su propuesta, la lista de personas era una segunda interfaz de la 0001. La tabla de §3.0 del documento de CJM_CON numeraba distinto (y usaba 0005 para insignias).

## Acceso (igual para los cinco)

- **Token M2M de IDENT** (`client_credentials`), validado con `IdentTokenVerifier.verifyService`, igual que en la API del CCC:
  - firma de IDENT;
  - `aud` = `SGI_COM`;
  - con `client_id` y `program_code`, sin `identity_id`;
  - en `groups`, la referencia de la interconexión sin la versión (por ejemplo, `CJM_CON_SGI_COM_0003`).
- `program_code` debe ser `CJM_CON` (`sgi.cjm-con.program-code`). No hay token estático.
- **Encabezados obligatorios:**
  - `X-Correlation-Id`: de 8 a 80 caracteres `[A-Za-z0-9._:-]`.
  - `X-Interconnection-Id`: el ID versionado o su referencia estable.
  - `X-Contract-Version: v1`.
- **La persona** es el `persona_id` de RRHH: el que trae el token de IDENT de quien usa la app. Viaja en la ruta.
- **La Instancia País** no se envía: cada despliegue de SGI atiende una sola y la devuelve en `instanceCountryId`. Para juntar varias Instancias, CJM_CON debe consultar cada despliegue, con un binding por Instancia en CORE.
- **Respuestas:** traen `X-Correlation-Id`, `X-Contract-Version: v1` y `Cache-Control: no-store`. Cada llamada deja una línea `[SGI-CJM-CON]` en el log.
- **Interruptor:** `SGI_CJM_CON_API_ENABLED=false` hace que todo responda `503`.

### Errores

Cuerpo: `{code, message, correlationId, fields}`.

| HTTP | code | Cuándo |
|---|---|---|
| 400 | `INVALID_HEADER`, `UNKNOWN_INTERCONNECTION`, `UNSUPPORTED_CONTRACT_VERSION` | Encabezados (en `fields`) |
| 400 | `INVALID_PARAMETER`, `RANGE_TOO_LARGE` | Parámetros (en `fields`) |
| 401 | `INVALID_SERVICE_TOKEN` | Sin token, token inválido o vencido, sin el scope del servicio, de otro programa o de una persona. Lleva `WWW-Authenticate: Bearer` |
| 404 | `PERSON_NOT_FOUND` | El persona_id no existe en esta Instancia |
| 503 | `UNAVAILABLE` | IDENT o la base no responden, o el interruptor está apagado. Lleva `Retry-After` |
| 500 | `INTERNAL_ERROR` | Falla inesperada |

## 0001 y 0005 · Asignación vigente

**Qué cuenta como «hoy»:** el día en la zona de la Instancia (America/Guayaquil). Se elige, en este orden:

1. el turno publicado en curso;
2. si no hay, el próximo que empieza hoy;
3. si no hay, el último que terminó hoy.

```json
{ "personaId": 6125, "instanceCountryId": "398233d2-…", "generatedAt": "2026-12-21T15:04:05Z", "status": "ASSIGNED",
  "company": { "companyId": "…", "code": "CIA-ALFA", "name": "Compañía Alfa" },
  "client":  { "clientId": "…", "code": "CLI-021", "name": "Centro Comercial Norte" },
  "point":   { "pointId": "…", "code": "PTO-118", "name": "Centro Comercial Norte · Puerta 2", "city": "Guayaquil" },
  "post":    { "postId": "…", "code": "PST-118-01", "name": "Control de acceso", "targetType": "OPERATIONAL_POST" },
  "shift":   { "assignmentId": "…", "shiftCode": "D12", "shiftName": "Diurno 12 h", "rotationCode": "4X4",
               "startsAt": "2026-12-21T12:00:00Z", "endsAt": "2026-12-22T00:00:00Z" },
  "updatedAt": "2026-12-20T09:00:00Z" }
```

- **`company`:** es la compañía de la persona en SGI. Va aunque la persona no tenga turno hoy (`status: UNASSIGNED`); en ese caso `client`, `point`, `post`, `shift` y `updatedAt` van en `null`. Es un cambio respecto de la propuesta de CJM_CON, para que la credencial tenga la compañía siempre.
- **Puestos de coordinación** (monitoreo o supervisión): `post.targetType` es `COORDINATION_POST`, `point` y `client` van en `null`, y `rotationCode` es la rotación del puesto (`6-2` o `5-2`).
- **`shiftCode` y `shiftName`** pueden ser `null`. Los turnos antiguos no los tienen.
- **0005** (varias personas) devuelve `{instanceCountryId, generatedAt, items:[{personaId, status, company, point, updatedAt}]}`, con las mismas reglas de «hoy» y de compañía. Las personas que no existen no van en la lista.

## 0002 · Historial operativo

Respuesta: `{personaId, items:[{type, effectiveAt, from:{code,name}, to:{code,name}, detail}], total, page, limit}`.

- **Orden:** del más reciente al más antiguo.
- **Paginación:** `page` empieza en 1; `limit` va de 1 a 100 (100 por defecto).
- **`since`:** fecha y hora ISO 8601 con zona. Deja solo los eventos con `effectiveAt` desde ese momento.

| type | De dónde sale |
|---|---|
| `COMPANY_CHANGE` | Transferencias de compañía ya efectivas (`employee_company_transfer.status = EFFECTIVE`). `detail` es el motivo |
| `POINT_CHANGE` | Se deriva de las asignaciones publicadas (ver abajo). `detail` va en `null` |
| `SHIFT_CHANGE` | Cambio de **rotación** (por ejemplo, de `4X4` a `6X2`). Se deriva igual que el punto, con la rotación del puesto. `from` y `to` traen el código en `code` y en `name` |

**Cómo se derivan `POINT_CHANGE` y `SHIFT_CHANGE`:** SGI no guarda un evento de «cambio de punto», así que se calcula desde las asignaciones.

- El punto principal de cada semana de planificación es el punto donde la persona tiene más turnos publicados. Si hay empate, gana el que empezó primero.
- Hay cambio cuando el punto principal difiere del de la semana anterior con turnos. Así, una cobertura suelta en otro punto no aparece como cambio.
- El evento vale desde el primer turno de la semana en el punto nuevo.
- Solo cuentan los puestos operativos.

## 0003 · Turnos y horas

Respuesta: `{personaId, from, to, shiftsPlanned, shiftsWorked, hoursWorked, generatedAt}`.

- **Periodo:** `from` y `to` son obligatorios y son días de la Instancia. El periodo tiene hasta 92 días, contando ambos extremos.
- **`shiftsPlanned`:** turnos publicados de la persona que empiezan en el periodo.
- **`shiftsWorked`:** de esos turnos, los que **ya terminaron** y cuyo relevo la persona **inició o envió en SGI: Operador** (`operator_relief_start` u `operator_relief_submission`). Es una diferencia con la propuesta de CJM_CON: lo que SGI calcula para la nómina de SIC_DHO son turnos publicados, no trabajados.
- **`hoursWorked`:** duración planificada de los turnos trabajados, con un decimal.
- **Asistencia y puntualidad en porcentaje:** no van aquí. SGI no las calcula; envía los hechos a SMC.

## 0004 · Compañías y puntos

Respuesta: `{instanceCountryId, generatedAt, items:[{companyId, code, name, status, companyType, alwaysActive, updatedAt, points:[{pointId, code, name, city, clientName, operationalStatus, updatedAt}]}]}`.

- **Sin `since`:** las compañías `ACTIVE`.
- **Con `since`:** las compañías que cambiaron desde entonces (ellas o alguno de sus puntos), con cualquier `status`, para que CJM_CON vea también las que se desactivaron.
- **Puntos:** solo los `ACTIVE` y asignados operativamente.
- **`companyType: COORDINATION` y `alwaysActive: true`:** marcan las compañías que no son de seguridad regular (Kaibil, Comando). CJM_CON puede usarlos en lugar de excluirlas por nombre.
- **Paginación:** no tiene, porque es un catálogo chico.
- **Nombre oficial y logo:** siguen siendo de CORE.

## Fuera de este contrato

- **Insignias, INVICTUS y hallazgos aprobados (servicio 5):** no existen en SGI. Se esperan la decisión de Cajamarca (preguntas 7, 33 y 34 de CJM_CON).
- **Confirmación de asistencia (servicio 6):** se espera la decisión de Cajamarca (pregunta 27).
- **Otros sistemas responden:**
  - índice de desempeño: SMC;
  - sanciones, catálogo de faltas y pruebas: SIC_RRHH;
  - permisos y vacaciones: SIC_RRHH → SGI, que ya existe.

## Para ponerlo en marcha (fuera de SGI: Comando)

1. **CORE:** crear `CJM_CON_SGI_COM_0001_v001` a `0005_v001` (origen CJM_CON, destino SGI_COM, REST_API, READ, v1) y un binding por ambiente e Instancia, con la ruta de cada una.
2. **IDENT:** crear el cliente M2M `cjm-con-to-sgi-com`, con `program_code` `CJM_CON`, audiencia `SGI_COM` y scopes `CJM_CON_SGI_COM_0001` a `0005`.
3. **OpenBao:** guardar la clave en `kv/ident/<amb>/m2m/CJM_CON_SGI_COM`.
