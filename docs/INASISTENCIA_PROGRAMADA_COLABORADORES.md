# Colaboradores de Inasistencia Programada

Contrato del 11/12/2026. Consulta exclusiva de Consola > Notificar Incidente >
Servicio > Asistencia y Puntualidad > Inasistencia programada.

## Consulta

`GET /api/operation/points/{pointId}/programmed-absence-options`

Usa la autenticación, roles de consulta y validación de alcance del Punto de
`/api/operation/points/{pointId}/collaborators`. La instancia-país procede del
contexto del servidor. Responde 404 si el Punto no existe en esa instancia y 403
si el usuario no tiene acceso a su Compañía.

Devuelve un arreglo con el mismo formato `CollaboratorRow`:

```json
[
  {
    "employeeId": "82000000-0000-0000-0000-000000000001",
    "fullName": "Persona de ejemplo",
    "roleCode": "AGENTE_SEGURIDAD",
    "postName": "Garita principal",
    "lastAt": "2026-12-12T12:00:00Z",
    "source": "UPCOMING_SHIFT"
  }
]
```

`lastAt` es el inicio del turno futuro publicado más próximo de ese empleado
en el Punto, no una fecha de actividad pasada. La pantalla muestra fecha, hora
y Puesto junto con la etiqueta «Turno próximo (futuro)».

## Reglas

- Un único instante `now` para toda la consulta. Ventana `(now, now + 14 días]`.
- Solo turnos de Puestos del Punto y de la instancia-país autorizados.
- Solo asignaciones no `REMOVED` de planes `PUBLISHED` de esa instancia.
- Empleado efectivo: `coalesce(actual_employee_id, employee_id)` no nulo.
- Una fila por empleado; se elige menor inicio de turno y, en empate, id del
  turno e id de asignación, para obtener un resultado determinista.
- Orden de salida: inicio ascendente, nombre y empleado.
- No se consulta actividad histórica ni se agregan restricciones de estado
  laboral/cargo distintas de la existencia de una asignación publicada.
- Sin resultados: `200` con `[]`.

## Aislamiento

El endpoint compartido `/collaborators` conserva consulta y respuesta. Los
incidentes generales lo siguen utilizando. Inasistencia Efectiva conserva
`/effective-absence-options`. No se cambian Cobertura/Reasignación, sanciones
ni los turnos admitidos para cobertura.

La lista abarca todos los Puestos del Punto: no certifica que la persona
seleccionada sea ocupante del turno específico que después se elija cubrir.

## Verificación reproducible

- Backend: `ProgrammedAbsenceCollaboratorsTest` (consulta real PostgreSQL,
  límites temporales, deduplicación, empleado efectivo, plan publicado,
  aislamiento por Punto e instancia).
- Frontend: `npm run test:incident-collaborators` (selección de la consulta
  exclusiva, información visible y regresión de incidentes generales/efectivos).
- Compilación frontend: `node node_modules/typescript/bin/tsc --noEmit -p tsconfig.json`.

Postman CLI no pudo iniciarse en este equipo: error al leer el manifiesto
administrado de Postman Private Cloud. No se consultó Context Graph ni se
registraron ejecuciones en un workspace Postman.

Resultado local del 11/12/2026: 10 pruebas backend aprobadas (4 de consulta y
alcance, 6 de permisos de cobertura), 8 pruebas de navegador aprobadas y
TypeScript sin errores. Backend ejecutado con Java 25 y PostgreSQL en la base
aislada `sgi_programmed_absence_test_20261211`; frontend con respuestas de prueba
en el fixture. No se reconstruyeron ni desplegaron los servicios de desarrollo.
