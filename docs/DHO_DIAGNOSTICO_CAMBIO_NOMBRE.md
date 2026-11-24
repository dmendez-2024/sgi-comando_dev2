# Diagnóstico de cambios de nombre desde DHO

Fecha: 2026-11-23. Receptor: `POST /api/v1/inbound/sic-rrhh/employee-events`. Interconexión: `SIC_DHO_SGI_COM_0001_v001`.

## Alcance de esta modificación

Se añade trazabilidad para diagnosticar el procesamiento. Se conservan las reglas de identidad, fechas, idempotencia y respuesta. La corrección funcional debe decidirse con la evidencia del envío real y del receptor desplegado.

Los logs se emiten a nivel INFO con el prefijo `employee_event`, seguido de JSON. Se permite únicamente una selección explícita de campos; no se registra `Authorization`, el token, el conjunto de cabeceras ni el cuerpo completo.

## Reglas verificadas en código

1. Un evento maestro normal aceptado aplica `fullName.trim()` al snapshot existente.
2. `personaId` es `personas.id`. `employeeId` es su alias anterior: si llegan ambos deben coincidir. SGI normalmente deriva un UUID por tenant y persona; si se habilita identificador canónico, exige `canonicalEmployeeId` y valida su relación con la persona.
3. La clave de idempotencia tiene alcance por tenant. Mismo key y misma huella devuelve reconocimiento sin volver a aplicar el evento. Mismo key y distinta huella devuelve HTTP 409. `fullName` participa en esa huella.
4. Una fecha fuente **anterior** a la del snapshot genera un receipt `STALE_IGNORED`, responde 200/`accepted=true` y conserva el nombre. Una fecha **igual** no se considera antigua y puede actualizar el nombre con una nueva clave. No se debe cambiar el comparador a `<=` para resolver este caso.
5. El flujo maestro no contiene una regla adicional de prioridad de fuentes para `fullName`. Las bajas históricas y las bajas detalladas tienen protección de reingresos: no son el flujo de actualización normal de un empleado activo y pueden conservar su perfil vigente.
6. La lista y el detalle de Asignaciones consultan `employee_operational_snapshot.full_name`. La API de consulta de empleados de IDENT también utiliza ese snapshot. No se encontró una caché de nombre en estos métodos del backend. `usePersonnel` conserva los resultados en estado React y recarga al cambiar sus dependencias o ejecutar `reload`; no tiene suscripción al webhook de DHO. Una pantalla ya abierta puede conservar el nombre hasta volver a consultar. Se debe contrastar la respuesta de una consulta nueva antes de atribuir el problema a caché.

## Etapas y campos de trazabilidad

| Etapa (`stage`) | Qué permite comprobar |
| --- | --- |
| `HTTP_RECEIVED` | Llegada a la ruta, correlación y clave; se registra antes de deserializar JSON. |
| `RECEIVED_PAYLOAD` | `employeeId`, `personaId`, `receivedFullName` y `sourceUpdatedAt` recibidos. |
| `EMPLOYEE_LOOKUP` | `tenantId`, `locatedEmployeeId`, `previousFullName`, `resultingFullName` y fecha fuente almacenada. |
| `PROCESSING_RESULT` | `CREATED`, `UPDATED`, `DUPLICATE` o `IGNORED`, con `reason`. Es un resultado dentro de la transacción, todavía no una confirmación de guardado. |
| `REJECTED` | Rechazo, con el motivo de validación o el tipo de excepción inesperada. No se imprimen mensajes arbitrarios de excepciones internas ni stack traces desde este diagnóstico. |
| `TRANSACTION_COMPLETED` | Confirmación del coordinador transaccional: `COMMITTED`, `ROLLED_BACK` u otro estado identificado como desconocido. En rollback se distingue `attemptedFullName` del nombre previo conservado. |
| `HTTP_RESPONSE` | Estado HTTP real y campos de respuesta permitidos: `accepted`, `message`, `responseCorrelationId`, junto con resultado, motivo y estado transaccional. |

Todas las etapas de una solicitud usan el mismo `correlationId`, pasado explícitamente hasta el callback transaccional; no depende de un MDC que pueda perderse al cambiar de hilo. Si falta la cabecera se genera una correlación solo para diagnosticar ese rechazo (`correlationIdGenerated=true`); no se relaja el requisito de la cabecera ni se cambia la respuesta.

Si una solicitud es rechazada antes de iniciar transacción, se registra `transaction=NOT_STARTED`. Los datos que no pudieron resolverse (por ejemplo, empleado o tenant en un rechazo temprano) no se inventan. Las cadenas de diagnóstico se limitan a 512 caracteres y se codifican como JSON para no introducir líneas falsas en el log.

La respuesta exitosa sigue siendo `{"accepted":true,"correlationId":"..."}`. No tiene `message`: ese campo aparece nulo en la traza cuando no existe en la respuesta. Un 200 no garantiza una mutación: también reconoce duplicados y eventos antiguos ignorados.

## Caso reportado

```yaml
personaId: 8951
Idempotency-Key: 8851d2ba-aa45-317a-9576-afd6377cc82d
correlaciones:
  - 1644ff7e-0d78-4206-8195-c0c01f4738e0
  - d1351a1f-2697-4a52-b5ca-fa63827628f3
```

Consulta de solo lectura en la base local durante el diagnóstico:

```yaml
tenantId: 398233d2-293a-4709-ac30-b74c4269e22d
employeeIdInterno: 01ceb8a1-b260-3f6f-b5d6-497a023936b2
fullName: Abad Suarez Segundo Remigio
employmentStatus: ACTIVE
updatedFromSourceAt: 2026-08-05T21:14:41Z
receiptParaLaClaveIndicada: no encontrado
```

No se localizaron las correlaciones indicadas en el tramo de logs locales consultado. Esto no demuestra que el envío no haya ocurrido en otro ambiente o fuera de ese tramo. El usuario indicó que todavía no lo ha cargado al ambiente de desarrollo. No se ha confirmado la causa del envío real ni se han modificado datos de esa persona.

## Rastreo después del despliegue en desarrollo

1. Confirmar la URL efectiva de DHO y que el receptor desplegado incluya esta instrumentación.
2. Enviar un evento controlado y conservar sus datos de nombre, fecha fuente, key, correlación, estado y cuerpo HTTP. No incluir credenciales al compartir evidencia.
3. Buscar `employee_event` y la correlación en los logs de SGI; seguir las etapas hasta `TRANSACTION_COMPLETED` y `HTTP_RESPONSE`.
4. Comprobar el snapshot y el receipt en el mismo tenant. Consultas de solo lectura:

```sql
SELECT instance_country_id, employee_id, persona_id, full_name,
       employment_status, updated_from_source_at
FROM employee_operational_snapshot
WHERE persona_id = 8951;

SELECT instance_country_id, idempotency_key, source_updated_at,
       processing_status, processed_at
FROM sic_rrhh_employee_event_receipt
WHERE idempotency_key = '8851d2ba-aa45-317a-9576-afd6377cc82d';
```

5. Si hay commit con el nombre nuevo, consultar nuevamente la API de personal/detalle de Asignaciones y comparar con el navegador. Si la API tiene el nombre nuevo y la pantalla no, recargar los datos de la pantalla para distinguir un estado React anterior de un fallo del receptor.

## Corrección mínima propuesta según la evidencia

| Evidencia | Corrección propuesta |
| --- | --- |
| HTTP 409 y motivo de clave con contenido distinto | DHO debe generar una clave nueva por nueva versión del evento y conservarla únicamente para sus reintentos idénticos. No eliminar el control de idempotencia en SGI. |
| `STALE_IGNORED` por fecha estrictamente anterior | DHO debe versionar el evento con una fecha que también cambie cuando se modifique la persona (por ejemplo, la última modificación relevante de persona o relación laboral, si ambas fechas existen y representan versiones de fuente). No usar solo la relación laboral para cambios de nombre. |
| Fecha igual, key nueva, nombre recibido correcto y empleado activo | El código actual debe aplicar el nombre. La prueba local reproduce este caso; si el ambiente no lo hace, verificar primero versión desplegada, tenant, URL y rollback. |
| Commit y API con nombre actualizado, pantalla antigua | Evaluar refresco/invalidez del estado de personal al volver a consultar; no modificar la regla de fechas del receptor por un problema de refresco de pantalla. |

No se aplica una corrección funcional hasta confirmar qué rama explica el caso real. Una actualización independiente del perfil con un evento laboral antiguo requeriría un contrato de versiones de perfil separado y no es una corrección segura basada solo en el nombre distinto.

## Pruebas de diagnóstico

`EmployeeEventDiagnosticsTest` ejercita HTTP local y PostgreSQL con una credencial sintética: actualización del nombre existente con fecha igual y ambos IDs de persona; duplicado y conflicto por contenido distinto; fecha antigua reconocida sin aplicar; rollback de una actualización intentada; rechazo por credencial inválida y JSON mal formado. Las aserciones comprueban correlación, nombres, resultado, commit/rollback, respuesta y ausencia de credenciales en los logs capturados.

Validación local completada: **30 pruebas, 0 fallos, 0 errores y 0 omitidas; Maven exit code 0 / BUILD SUCCESS**. Selección: `-Dtest=EmployeeEventDiagnosticsTest,DhoEmployeeSeparationTest,RrhhEmployeeSyncServiceContractTest,RrhhEmployeeContactsPersistenceTest` (5 + 17 + 7 + 1 casos). Java 25, PostgreSQL 17 y base aislada `sgi_comando_dho_diagnostics_test_20261123`, con las migraciones existentes hasta V176. La prueba HTTP confirmó las etapas de recepción y respuesta también para JSON mal formado y la ausencia de credenciales en las trazas capturadas.

La prueba de actualización existente confirmó que `Nombre Anterior` cambia a `Nombre Actualizado` con la misma fecha fuente y una clave nueva, preservando la identificación mediante ambos campos de persona. No se cambió la regla de fechas para obtener ese resultado. Esta validación no sustituye la prueba entre DHO y el ambiente desplegado.
