# Modificación de employee-events — Guía para DHO

Fecha: 2026-11-23  
Origen: SIC:DHO → Destino: SGI:Comando  
Método y ruta: `POST /api/v1/inbound/sic-rrhh/employee-events`  
Interconexión: `SIC_DHO_SGI_COM_0001_v001`  
Versión del contrato: `v1`

## Objetivo y estado

Documentar la ampliación acordada del evento maestro de empleados con `separationId` y `dueToPointClosure`, para informar renuncias o despidos y distinguir los relacionados con cierre de punto.

**Estado de esta entrega:** especificación de la modificación para coordinar con DHO. En la copia del repositorio revisada para preparar este archivo, el request de `employee-events` todavía no declara los dos campos nuevos. Confirmar que la versión receptora incorpore la ampliación antes de enviar estos eventos. Este documento no acredita despliegue, activación en CORE ni pruebas entre ambos sistemas.

Se mantiene la ruta, la interconexión, las cabeceras y la respuesta existentes. La modificación contempla reutilizar la lógica de desvinculación de SGI para resolver la compañía por persona y fecha efectiva, conciliar bajas anteriores y proteger reingresos posteriores.

## cURL completo

Ejemplo para Bash, Git Bash o WSL. Reemplazar los marcadores `{{...}}` y los datos ficticios antes de ejecutarlo. Los marcadores no se sustituyen automáticamente en una terminal. Las fechas del ejemplo son ilustrativas y deben corresponder a la baja real.

```bash
curl --request POST \
  "{{SGI_COMANDO_BASE_URL}}/api/v1/inbound/sic-rrhh/employee-events" \
  --header "Authorization: Bearer {{SERVICE_TOKEN}}" \
  --header "Content-Type: application/json" \
  --header "Accept: application/json" \
  --header "X-Correlation-Id: {{CORRELATION_ID}}" \
  --header "X-Interconnection-Id: SIC_DHO_SGI_COM_0001_v001" \
  --header "X-Contract-Version: v1" \
  --header "Idempotency-Key: {{IDEMPOTENCY_KEY}}" \
  --data-raw '{
    "employeeId": 12345,
    "personaId": 12345,
    "canonicalEmployeeId": null,
    "fullName": "PÉREZ GÓMEZ JUAN CARLOS",
    "roleCode": "AGENTE",
    "employmentStatus": "INACTIVE",
    "updatedFromSourceAt": "2026-11-23T15:05:00Z",
    "companyCoreCatalogId": null,
    "companyCode": null,
    "separationReason": "DISMISSAL",
    "separationEffectiveAt": "2026-11-23T15:00:00Z",
    "identificationNumber": "0912345678",
    "corporateEmail": "juan.perez@empresa.com",
    "mobilePhone": "+593991234567",
    "separationId": "DHO-BAJA-12345-001",
    "dueToPointClosure": false
  }'
```

`SGI_COMANDO_BASE_URL` es la URL del ambiente receptor, sin `/` final. Las credenciales reales se obtienen mediante el canal autorizado del ambiente; no se incluyen en este archivo.

## Cabeceras

| Cabecera | Obligatoria | Valor y uso |
| --- | --- | --- |
| `Authorization` | Sí | `Bearer {{SERVICE_TOKEN}}`. Debe ser la credencial de servicio autorizada y configurada para esta integración en el ambiente. No sirve cualquier token ni se debe asumir que es un token de sesión de usuario. |
| `Content-Type` | Sí, para este envío JSON | `application/json`. Indica el formato del cuerpo. |
| `Accept` | Recomendada | `application/json`. Solicita una respuesta JSON. |
| `X-Correlation-Id` | Sí | Identificador no vacío para rastrear la solicitud. DHO puede usar su identificador de trazabilidad o generar uno; por ejemplo, un UUID. No sustituye la clave de idempotencia. |
| `X-Interconnection-Id` | Sí | `SIC_DHO_SGI_COM_0001_v001`. Se utiliza la interconexión existente del evento maestro. |
| `X-Contract-Version` | Sí | `v1`. |
| `Idempotency-Key` | Sí | Clave no vacía de máximo 160 caracteres. DHO la genera y conserva para reintentos del mismo envío con el mismo contenido. No se exige un formato UUID específico. |

El mecanismo interno con el que DHO genera sus claves no se ha verificado en su código fuente. Puede reutilizar el que ya utiliza para `employee-events`, siempre que cumpla las reglas anteriores.

## Campos del request ampliado

Los requisitos de baja detallada de esta tabla corresponden a la modificación acordada.

| Campo | Tipo | Requisito | Descripción |
| --- | --- | --- | --- |
| `personaId` | Entero positivo | Identificador recomendado | `personas.id` de DHO. Para una baja detallada, la persona debe existir previamente en SGI. |
| `employeeId` | Entero positivo | Opcional si se envía `personaId` | Alias anterior del identificador de persona. Si se envían ambos, deben coincidir. No es el UUID interno de SGI. Debe enviarse al menos `personaId` o su alias `employeeId`. |
| `canonicalEmployeeId` | UUID o `null` | Condicional por configuración | Solo es obligatorio si el ambiente exige identificador canónico (`SGI_RRHH_USE_CANONICAL_EMPLOYEE_ID=true`). Confirmar con SGI antes de usarlo. En el flujo habitual puede omitirse o enviarse `null`. |
| `fullName` | Texto | Obligatorio | Nombre completo, máximo 255 caracteres; usar el orden de apellidos y nombres de DHO. |
| `roleCode` | Texto | Obligatorio | Código de rol del empleado, máximo 80 caracteres. El ejemplo usa `AGENTE`. |
| `employmentStatus` | Texto | Obligatorio | Para la baja detallada debe ser `INACTIVE`. Los eventos actuales de empleados activos conservan `ACTIVE`. |
| `updatedFromSourceAt` | Fecha/hora ISO-8601 | Obligatorio | Fecha y hora de la versión del evento en DHO. Debe ser igual o posterior a la fecha efectiva de la baja. |
| `companyCoreCatalogId` | UUID o `null` | Opcional | Identificador de catálogo CORE de la compañía. DHO puede omitirlo o enviarlo `null`; SGI resuelve la compañía de la baja. Si se proporciona, debe coincidir con la resuelta. |
| `companyCode` | Texto o `null` | Opcional | Código de compañía, máximo 80 caracteres. Puede omitirse o ser `null`; si se proporciona, debe coincidir con la compañía de la baja. |
| `separationReason` | Texto | Obligatorio para baja detallada | `RESIGNATION` para renuncia o `DISMISSAL` para despido. El cierre se indica aparte mediante `dueToPointClosure`. |
| `separationEffectiveAt` | Fecha/hora ISO-8601 | Obligatorio para baja detallada | Momento efectivo de la desvinculación. Debe enviarse explícitamente y no puede ser futuro ni posterior a `updatedFromSourceAt`. |
| `identificationNumber` | Texto o `null` | Opcional | Identificación personal, máximo 80 caracteres. Usar texto para conservar ceros iniciales. No enviar una cadena vacía. |
| `corporateEmail` | Texto o `null` | Opcional | Correo empresarial válido, máximo 254 caracteres. No es correo personal. |
| `mobilePhone` | Texto o `null` | Opcional | Celular internacional: `+` seguido de 7 a 15 dígitos, sin separadores. Omitirlo o enviar `null` conserva el valor existente; una cadena vacía se rechaza. |
| **`separationId`** | Texto o `null` | **Nuevo, opcional con condición** | Identificador estable de la baja generado y conservado por DHO. No vacío, máximo 160 caracteres, sin caracteres de control. Identifica la misma baja en reenvíos y correcciones; otra baja debe tener otro identificador. |
| **`dueToPointClosure`** | Booleano o `null` | **Nuevo, opcional con condición** | `true` cuando la baja corresponde a cierre de punto; `false` cuando no. Enviar un booleano JSON, sin comillas. `false` cuenta como valor proporcionado. |

## Compatibilidad y validaciones de la modificación

- Si `separationId` y `dueToPointClosure` se omiten o ambos son `null`, se conserva el procesamiento de los requests actuales y su huella idempotente.
- Si se proporciona cualquiera de los dos, deben proporcionarse ambos, además de `employmentStatus=INACTIVE`, motivo `RESIGNATION` o `DISMISSAL` y fecha efectiva explícita.
- `fullName`, `roleCode`, identificador de persona y `updatedFromSourceAt` siguen siendo necesarios; agregar los nuevos campos no convierte el evento maestro en un request reducido de baja.
- La compañía se obtiene en SGI de las membresías de la persona a la fecha efectiva. Para esta baja detallada no se crea un empleado desconocido ni se asigna una compañía predeterminada si falta una relación válida.
- Las bajas recibidas previamente se concilian mediante la lógica compartida para evitar duplicar el registro, incluso cuando proceden de la ruta dedicada de desvinculaciones.
- Una baja histórica no debe inactivar ni sobrescribir el perfil de un reingreso posterior.
- `dueToPointClosure=true` conserva la baja para auditoría y la excluye del numerador de rotación. Con `false`, una renuncia o despido puede formar parte del numerador según el período y los filtros del indicador.

Ejemplos de clasificación:

| Caso | `separationReason` | `dueToPointClosure` |
| --- | --- | --- |
| Renuncia sin cierre de punto | `RESIGNATION` | `false` |
| Despido por otro motivo | `DISMISSAL` | `false` |
| Despido por cierre de punto | `DISMISSAL` | `true` |

Las fechas deben incluir zona horaria. El ejemplo usa UTC (`Z`); `2026-11-23T15:00:00Z` equivale a `2026-11-23T10:00:00-05:00`.

## Reintentos y correcciones

`separationId` identifica la baja de negocio. `Idempotency-Key` identifica un envío concreto de esa baja.

| Situación | Qué debe enviar DHO |
| --- | --- |
| Reintento por timeout o falta de confirmación | El mismo cuerpo y la misma `Idempotency-Key`. Conservar también las fechas originales del evento. |
| Corrección de motivo o indicador de cierre | El mismo `separationId`, una nueva `Idempotency-Key` y un `updatedFromSourceAt` más reciente. |
| Otra baja de la misma persona, después de un reingreso | Otro `separationId` y otra `Idempotency-Key`, con las fechas de la nueva baja. |

Una misma clave de idempotencia con contenido distinto produce conflicto HTTP 409. Las versiones anteriores de una baja se reconocen sin reemplazar la clasificación vigente. Cambiar la fecha efectiva de una baja ya identificada requiere conciliación y produce conflicto; no debe resolverse inventando otro identificador para la misma baja.

Ejemplos ilustrativos de claves, sin imponer este formato a DHO:

```text
separationId:          DHO-BAJA-12345-001
Idempotency-Key envío: DHO-BAJA-12345-001-ENVIO-1
Idempotency-Key corrección: DHO-BAJA-12345-001-ENVIO-2
```

## Respuesta y manejo de errores

La respuesta de `employee-events` se mantiene:

```http
HTTP/1.1 200 OK
Content-Type: application/json
```

```json
{
  "accepted": true,
  "correlationId": "valor-enviado-en-X-Correlation-Id"
}
```

Este endpoint no agrega `processingStatus` ni `separationId` a la respuesta. Un reconocimiento también puede corresponder a un reintento o una versión antigua ignorada.

| HTTP | Significado relevante |
| --- | --- |
| `400` | Cabeceras o datos inválidos; con la ampliación, también campos de baja incompletos, estado incorrecto o fechas inválidas. Corregir antes de reenviar. |
| `401` | Credencial de servicio ausente o inválida. Revisar la credencial autorizada del ambiente. |
| `404` | Con la ampliación, persona no encontrada en SGI para registrar la baja detallada. |
| `409` | Conflicto: clave reutilizada con otro contenido, identificador de baja incompatible, cambio de fecha o compañía histórica no resoluble/ambigua. Requiere revisar los datos o conciliar. |
| `503` | Credencial de integración no configurada o no disponible en SGI. Coordinar la configuración del ambiente. |

## Validación coordinada con SGI

Antes de la entrega real, confirmar la versión receptora, URL y credencial del ambiente. Luego probar una baja normal, una por cierre, un reintento idéntico, una corrección y una baja histórica de una persona reingresada. Comprobar en SGI que exista un solo registro de baja, con compañía y clasificación correctas.
