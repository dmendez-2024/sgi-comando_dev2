# Reasignaciones: disponibilidad del agente vigente

La ocupación operativa se consulta con `coalesce(actualEmployeeId, employeeId)`: si existe un reemplazo, el turno pertenece a ese agente. El agente original se conserva en `employeeId`, el snapshot publicado y los eventos `REASSIGNMENT_CREATED` conservan la publicación y la secuencia de cambios.

Se corrigen la evaluación previa, los bloqueos por solapamiento/auto-relevo al guardar, las horas asignadas, la detección del turno actual para transferencias y la liberación por transferencia o inactivación. Transferir o inactivar al agente original no libera el turno de su reemplazo.

El agente anterior queda libre de ese turno; sus otras asignaciones, vacaciones, permisos, estado laboral y restricciones siguen aplicando. El historial de asignaciones recientes mantiene su consulta al agente original o vigente. No se cambian los gestos de copiar/arrastrar entre celdas ni se eliminan asignaciones de origen automáticamente.

No requiere migración ni reparación masiva: las lecturas corregidas aplican también a reasignaciones existentes. Se necesita desplegar/reiniciar el backend con esta compilación. No se modifica la base de la aplicación para validar este cambio.

La pantalla invalida la evaluación almacenada del agente reemplazado. Las respuestas anteriores todavía en vuelo no pueden restaurar esa evaluación obsoleta; al seleccionarlo otra vez se consulta su disponibilidad actualizada.

## Validación

23 pruebas de backend aprobadas, 0 errores, 0 omisiones: 6 de disponibilidad tras reasignación, 2 de responsables de punto, 5 de incorporación de Coordinación y 10 de revisiones comerciales. Se ejecutaron en PostgreSQL temporal separado de la base de la aplicación.

TypeScript aprobado (`npx tsc --noEmit --incremental false`). Dos pruebas de navegador aprobadas: consulta actualizada del agente anterior tras reemplazo y descarte de respuestas obsoletas en vuelo. Ejecutables con Vite y `node --test tests/reassignment-availability.browser.mjs` desde frontend; admite `UI_TEST_URL`, `PLAYWRIGHT_MODULE` y `UI_TEST_BROWSER` como el resto de pruebas UI del proyecto.

No se hizo commit, push, despliegue ni reinicio de los servicios de la aplicación. Se necesita actualizar backend y frontend para aplicar la corrección en un entorno compilado.
