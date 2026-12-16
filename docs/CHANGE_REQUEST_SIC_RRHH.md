# CHANGE REQUEST — SIC_DHO

## Fechas para Rango de edad y Rango de servicio — 2026-12-10

El evento maestro v1 acepta dos campos adicionales opcionales: `birthDate` y `employmentStartDate`, fechas civiles `YYYY-MM-DD`.
Se almacenan en V228 sin inferencias ni relleno histórico. Omitir o enviar null conserva la fecha guardada. Las fechas suministradas participan en la huella idempotente; los eventos anteriores conservan su huella. Se rechazan fechas futuras o nacimiento posterior al ingreso, incluyendo conflictos con la otra fecha ya almacenada.
La contraparte debe enviar las fechas reales con una nueva clave idempotente y timestamp vigente. Implementación receptora en SGI; envío desde DHO pendiente de homologación. Los filtros no completan ni alteran estas fechas.

## Código de género y nombres JSON de DHO - 2026-12-15

La recepción admite los nombres exactos enviados por DHO: `genero`, `birth_date` y `employment_start_date`. También conserva compatibilidad con los aliases anteriores `birthDate` y `employmentStartDate`. `genero` se persiste como código fuente sin traducción; los tres campos son opcionales, conservan el valor almacenado cuando se omiten o llegan como `null` y participan en la huella idempotente cuando se proporcionan. `genero` no puede ser vacío, superar 32 caracteres ni contener caracteres de control.

**CR-ID:** CR-SIC_DHO-0001
**Origen:** SGI_COM P0/P1 RC 2026-09-27  
**Interconexión:** `SIC_DHO_SGI_COM_0001_v001` / `SIC_DHO_SGI_COM_0001_IF01`

## Problema / necesidad

SIC:RRHH es System of Record de la relación Persona–Compañía. La implementación recibida de SGI: Comando sincronizaba identidad/rol pero, para un empleado nuevo, asignaba Kaibil localmente por defecto. Esto podía crear una relación laboral que no provenía del SoR. Además, `Idempotency-Key` se validaba en el header pero SGI no persistía un receipt equivalente al de SIC:COM.

## Cambio aplicado del lado SGI_COM

- ID v4.1 canónico `SIC_DHO_SGI_COM_0001_v001`; los IDs SIC_RRHH existentes quedan como aliases de transición.
- Auth por `credential_ref`; ningún token portable.
- Request amplía v1 de manera compatible con `companyCoreCatalogId?` y `companyCode?`.
- Empleado nuevo: mientras DHO incorpora esos identificadores, la omisión de ambos usa temporalmente la Compañía predeterminada configurada (Kaibil). Cuando se envía uno, la Compañía explícita es autoritativa.
- Empleado existente: mientras se despliega la contraparte, puede omitir compañía y conservar la relación ya persistida.
- Si la Compañía fuente cambia, SGI cierra la membresía PRIMARY anterior y crea la nueva con timestamp de fuente.
- Receipt idempotente persistente mediante V34.

## Cambio requerido en SIC_DHO

1. Incorporar `companyCoreCatalogId` (preferido) o `companyCode` para todo empleado activo de Seguridad Física. Hasta ese despliegue, SGI aplica el fallback temporal a Kaibil solo en altas nuevas sin Compañía.
2. Usar `X-Interconnection-Id: SIC_DHO_SGI_COM_0001_v001`.
3. Mantener `X-Contract-Version: v1`, `X-Correlation-Id` e `Idempotency-Key` estable por evento lógico.
4. Resolver la credencial mediante el binding/secret autorizado; no hardcodear token.
5. Probar CREATE, UPDATE, cambio de Compañía, retry idéntico, retry con payload distinto y timestamp stale.

## Compatibilidad / estado

Hasta completar y probar la contraparte: `UAT_PARTIAL`. No declarar `ACTIVE` end-to-end.

## Celular opcional — 2026-11-18

El mismo endpoint y contrato v1 admiten `mobilePhone` sin exigirlo a consumidores existentes:

```json
{
  "mobilePhone": "+593991234567"
}
```

Es un campo adicional al evento maestro, no un request independiente. Se guarda por empleado en `employee_operational_snapshot.mobile_phone` (migración V159).

- `mobilePhone`: formato internacional, `+` seguido de 7 a 15 dígitos; no se admiten separadores.
- Es opcional y se recortan espacios externos. Omitirlo o enviar `null` conserva el valor existente; para altas nuevas queda nulo. Una cadena vacía o formato inválido devuelve 400.
- El celular proporcionado participa en la huella idempotente. Los eventos sin celular conservan la huella anterior, para permitir reintentos de eventos ya recibidos.
- DHO debe enviar una nueva clave de idempotencia y un timestamp de fuente vigente cuando actualice el celular.

Este cambio implementa la recepción en SGI; el envío efectivo desde DHO requiere validación de la contraparte.

## Desvinculación detallada en employee-events — 2026-11-23

La misma interfaz `SIC_DHO_SGI_COM_0001_IF01`, ruta y contrato `v1` agregan `separationId` y `dueToPointClosure` opcionales. Esta ampliación local no registra ni activa cambios en CORE.

Ejemplo de evento completo de baja:

```json
{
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
}
```

- Si ambos campos nuevos se omiten o son `null`, los requests actuales mantienen su procesamiento y huella idempotente, incluso las bajas legacy.
- Si se envía cualquiera, deben enviarse ambos: `separationId` no vacío, máximo 160 caracteres, estable por baja; `dueToPointClosure` booleano explícito (`false` cuenta como proporcionado). Solo se admiten con `INACTIVE`, motivo `RESIGNATION` o `DISMISSAL` y fecha efectiva explícita, no futura ni posterior a `updatedFromSourceAt`.
- La persona debe existir en SGI. La compañía se obtiene de sus membresías a la fecha efectiva; no se usa el fallback de altas nuevas. Si DHO envía compañía, debe coincidir con esa baja.
- La lógica compartida guarda el identificador y el indicador en el registro de baja existente (V161), evita duplicar bajas recibidas por cualquiera de las dos rutas y conserva reingresos posteriores. Las bajas históricas no sobrescriben el perfil vigente del reingresado.
- Las correcciones de motivo o cierre requieren timestamp más reciente y una nueva `Idempotency-Key`; reutilizar una clave con otro payload devuelve 409. Cambiar la fecha de una baja identificada requiere conciliación y devuelve 409. Las versiones antiguas se reconocen sin sobrescribir la clasificación vigente.
- Se conservan las cabeceras actuales (`X-Interconnection-Id: SIC_DHO_SGI_COM_0001_v001`) y la respuesta `{"accepted":true,"correlationId":"..."}`. Los campos nuevos participan en la huella solo cuando tienen valor.
- Un cierre de punto (`dueToPointClosure=true`) se registra para auditoría y se excluye del numerador de rotación.

Implementado en SGI; homologación y envío real desde DHO pendientes. No requiere una nueva migración respecto de V161.
