# SIC:DHO → SGI:Comando — desvinculaciones v1

`POST /api/v1/inbound/sic-dho/employee-separations` recibe una desvinculación confirmada cuya fecha efectiva ya llegó. No requiere nombre, cargo, compañía ni datos de contacto desde DHO.

## Request

```http
Authorization: Bearer <SERVICE_TOKEN>
Content-Type: application/json
X-Correlation-Id: <identificador-de-correlacion>
X-Interconnection-Id: SIC_DHO_SGI_COM_0005_v001
X-Contract-Version: v1
Idempotency-Key: <clave-estable-del-envio>
```

```json
{
  "personaId": 12345,
  "separationId": "10345",
  "separationReason": "DISMISSAL",
  "dueToPointClosure": true,
  "separationEffectiveAt": "2026-11-18T18:00:00-05:00",
  "updatedFromSourceAt": "2026-11-18T18:05:00-05:00"
}
```

Los seis campos son obligatorios. `separationId` es texto de hasta 160 caracteres, generado por DHO para la baja, independiente del empleado y de la clave de envío. `separationReason` admite `RESIGNATION` o `DISMISSAL`. `dueToPointClosure` es booleano explícito, incluido cuando es `false`. Las fechas son ISO-8601 con zona/offset; se normalizan a precisión de microsegundos para PostgreSQL. `updatedFromSourceAt` no puede ser anterior a la fecha efectiva. Las fechas efectivas futuras se rechazan con 400; DHO debe notificar cuando la baja sea efectiva.

La autenticación reutiliza `sgi.rrhh.inbound.credential-ref`; el token se resuelve en runtime, nunca se incluye en este documento. El identificador 0005 se define en el catálogo local; su registro y binding en CORE y la prueba desde DHO están pendientes. No se ha promovido una interconexión externa a ACTIVE.

## Compañía y efectos

SGI busca `personaId` en la Instancia-País vigente. Resuelve la compañía con la membresía PRIMARY que cubra la fecha efectiva; si ya existe una baja equivalente puede conservar la compañía registrada en ella. Sin historial PRIMARY solo se usa la compañía actual si la fecha efectiva no es anterior al último estado conocido. No se asigna una compañía predeterminada. Historia ambigua o insuficiente devuelve 409 sin aplicar la baja; persona desconocida devuelve 404.

La baja, sus comprobantes y los cambios operacionales se confirman en una sola transacción. Se inactiva al empleado y se cierra la membresía a la fecha efectiva. La liberación reutiliza el servicio de inactivación para asignaciones que todavía comienzan después del procesamiento; no elimina ejecuciones históricas. Si hay una membresía posterior a la salida o un estado ACTIVE de fuente más reciente, solo se registra la baja histórica y se preserva el empleo posterior.

La tarjeta Rotación de personal del Dashboard suma todas las bajas registradas. Las clasifica en renuncias y despidos (con `dueToPointClosure=false`), cierres (`dueToPointClosure=true` o las antiguas de tipo `POINT_CLOSURE`) y otras. Las bajas por cierre sí cuentan en el total. La fórmula completa está en `docs/DASHBOARD_INDICADORES.md`.

## Reenvíos, employee-events y correcciones

Se mantiene el mismo contrato de `Idempotency-Key` que en `employee-events`: DHO proporciona una clave de texto no vacía de hasta 160 caracteres. SGI no exige UUID, prefijo, contador de revisión (`REV1`, `REV2`) ni que la clave sea igual a `separationId`. El mecanismo emisor de DHO puede reutilizarse para este servicio conservando la clave y el cuerpo en cada reintento y generando otra clave para un evento corregido. No se ha inspeccionado el código actual del emisor de DHO.

Los comprobantes de cada endpoint se guardan por separado: enviar por ambos contratos no produce un conflicto de clave entre servicios. La conciliación de la baja se realiza sobre el registro laboral compartido, no comparando las claves de envío entre endpoints.

- La misma `Idempotency-Key` y contenido normalizado reproduce la respuesta guardada. Una clave con otro contenido devuelve 409.
- `separationId` es único por Instancia-País para el origen DHO. No puede reutilizarse para otra persona ni crearse otra baja con otro ID en el mismo período de membresía.
- Ambos endpoints bloquean la fila del empleado antes de registrar la baja. Primero se concilia por empleado y fecha efectiva. Si el receptor antiguo omitió la fecha efectiva, solo se concilia cuando existe una única baja candidata en el mismo período PRIMARY; nunca se une por nombre. Fechas compartidas por varias bajas o una historia insuficiente devuelven 409 para conciliación, en vez de duplicar.
- Si llegó primero `employee-events`, el nuevo receptor completa la fila existente con el ID y clasificación de DHO. Si llegó primero el nuevo receptor, `employee-events` conserva esa clasificación y no agrega otra fila para la misma baja.
- Para que el enlace sea determinista, DHO debe enviar la misma `separationEffectiveAt` por ambos contratos cuando esté disponible. SGI no puede deducir con certeza dos hechos distintos a partir de un evento legado sin identidad ni historial suficiente.
- Una corrección usa el mismo `separationId`, nueva clave y `updatedFromSourceAt` posterior. Puede corregir motivo y cierre; una fecha efectiva distinta devuelve `SEPARATION_DATE_CONFLICT` y requiere conciliación. Una versión anterior devuelve `STALE_IGNORED`. Un mismo timestamp con otro contenido devuelve conflicto. No hay anulación/reactivación implícita.

## Respuesta

```json
{
  "accepted": true,
  "separationId": "10345",
  "processingStatus": "APPLIED",
  "correlationId": "<identificador-de-correlacion>"
}
```

Estados: `APPLIED`, `DUPLICATE`, `STALE_IGNORED` y `HISTORICAL_RECORDED`. Todos devuelven 200. Un reenvío con la misma clave conserva el estado original. Errores: 400 datos/cabeceras/fechas inválidos, 401 credencial inválida, 404 persona desconocida, 409 ambigüedad o conflicto, 503 credencial no disponible. Los errores tienen `code` y `message`.

La migración V161 añade los datos de DHO a `employee_separation_event`, preserva filas anteriores y crea comprobantes en `dho_employee_separation_receipt`. Las filas existentes `POINT_CLOSURE` se marcan como cierre de punto.

## Validación local — 2026-11-18

17 pruebas, sin fallos, errores ni omisiones, con Java 25 y PostgreSQL 17 en una base aislada:

- `DhoEmployeeSeparationTest`: 11 casos de HTTP/persistencia, autenticación, validación, aislamiento por tenant, conciliación en ambos órdenes y concurrente, correcciones, compañía histórica/reingreso, dashboard y liberación de planificación futura.
- `RrhhEmployeeSyncServiceContractTest`: 5 casos del contrato existente, celular opcional y compatibilidad de la huella idempotente.
- `RrhhEmployeeContactsPersistenceTest`: 1 caso de persistencia/actualización del celular a través del servicio existente.

Selección Maven: `-Dtest=DhoEmployeeSeparationTest,RrhhEmployeeSyncServiceContractTest,RrhhEmployeeContactsPersistenceTest`. El receptor HTTP se ejercita localmente con una credencial sintética de pruebas; no se validó una entrega real desde DHO ni se modificaron bindings de CORE. La migración se aplicó y validó hasta V161 en la base de pruebas.

## Ampliación de employee-events — 2026-11-23

`POST /api/v1/inbound/sic-rrhh/employee-events` también admite `separationId` y `dueToPointClosure` mediante la interconexión existente `SIC_DHO_SGI_COM_0001_v001`. Véase el [request completo y reglas condicionales](CHANGE_REQUEST_SIC_RRHH.md#desvinculación-detallada-en-employee-events--2026-11-23).

Ambas rutas reutilizan el mismo servicio y registro de bajas: compañía histórica en SGI por persona, correcciones, deduplicación y protección de reingresos. Cada ruta conserva su receipt de transporte y su respuesta. Los requests maestro anteriores sin ambos campos siguen usando su flujo y huella originales. Esta ampliación no elimina la ruta dedicada descrita en este documento ni registra o activa su interconexión en CORE.

Validación local del 2026-11-23: 25 casos distintos aprobados con Java 25 y PostgreSQL 17, sin fallos, errores ni omisiones (24 en la selección Maven anterior y 1 ejecución adicional de `DhoEmployeeSeparationTest#employeeEventsCompanyMismatchRollsBackDepartureAndMembershipChanges`). Se verificaron los campos opcionales y la huella anterior, HTTP de employee-events, deduplicación entre rutas, correcciones y versiones antiguas, reingresos, concurrencia y rollback por compañía incorrecta. Base aislada: `sgi_comando_employee_events_test_20261123`; migraciones existentes aplicadas hasta V170. Credencial sintética local; entrega real desde DHO pendiente.
