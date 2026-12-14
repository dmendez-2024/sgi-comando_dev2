# Cambios comerciales de turnos con liberación e histórico

Regla confirmada por el usuario el 2026-11-24: una actualización de CRM/SIC:COM que afecta los turnos libera al personal desde el día siguiente, incluso en semanas publicadas. No modifica el día en curso.

## Comportamiento

- El corte es el siguiente día a las 00:00 en `America/Guayaquil`. Un nocturno que empieza hoy y termina mañana conserva íntegros horario y asignación.
- Los cambios de horas o eliminación de un turno afectan sus ocurrencias futuras. Los cambios de días retiran o agregan las fechas correspondientes. Los turnos sin cambios conservan su personal.
- Si solo cambia el código comercial de un turno y sus días, horas y estado se mantienen, se actualiza el código desde el día siguiente sobre las ocurrencias futuras existentes. No se crea ni retira una ocurrencia y se conservan sus asignaciones y reasignaciones.
- Cambiar formato libera las asignaciones futuras del Puesto. Un cambio de rotación/ciclo que conserve los días, horas y estado de todos los turnos actualiza solo la configuración comercial y no libera personal; si también cambia el calendario efectivo, se aplica la liberación correspondiente.
- Se aplica a todas las semanas existentes, en BORRADOR o PUBLICADAS, y a las ocurrencias futuras generadas. Las fechas todavía no planificadas se generan con las plantillas nuevas.
- Las asignaciones anteriores pasan a `REMOVED`, con motivo de cambio comercial. Conservan persona original/efectiva, autores, fechas y métricas. No se eliminan ni trasladan al nuevo horario.
- Las ocurrencias anteriores permanecen con `required=false`, conservando horas, identidad, plantilla y versión originales. Sus reemplazos se crean requeridos y sin personal. No se permite asignar sobre una ocurrencia retirada.
- Los eventos `ASSIGNMENT_RELEASED_FOR_COMMERCIAL_CHANGE`, `SHIFT_SUPERSEDED_BY_COMMERCIAL_CHANGE` y `SHIFT_CREATED_FOR_COMMERCIAL_CHANGE` vinculan la modificación al `eventId` y a los horarios anterior/nuevo. El snapshot, fecha, autor y cobertura original de publicación permanecen intactos.
- La cobertura operacional cuenta las ocurrencias requeridas actuales y las asignaciones no liberadas. Los responsables de Punto se concilian desde el corte, conservando las decisiones del día en curso.
- El coordinador cubre los turnos nuevos mediante la asignación posterior a publicación ya existente, con las validaciones habituales.
- Reenviar el mismo `eventId` es idempotente. Una actualización nueva con el mismo horario tampoco libera las asignaciones nuevas.

## Base de datos y alcance

V179 mantiene la unicidad de plantilla/fecha únicamente para las ocurrencias requeridas; permite conservar las retiradas junto a su reemplazo. Agrega `post_shift_template.effective_from_date` para impedir que abrir una semana genere el nuevo horario hoy o en el pasado. No reescribe migraciones ni publicaciones anteriores.

El histórico se conserva en `operational_assignment`, su `shift_occurrence` original y `assignment_event`, aun con `REMOVED`/`required=false`. No se agrega una pantalla nueva de historial.

Aplica al evento `COMMERCIAL_CATALOG_UPDATED`. No introduce una fecha de vigencia futura enviada por CRM ni cambia el contrato de inactivación comercial. No acredita despliegue ni UAT bilateral con CRM.

## Regresión

`scripts/backend-test.ps1 -Test 'CommercialScheduleRevisionTest,PointResponsibilityServiceTest,AssignmentCoverageCountTest'`

Casos: varias semanas publicadas, hoy y nocturnos, conservación de registros/publicación, cambios de horarios y días, alta/baja de turnos, formato/rotación, reenvíos y generación de la cuadrícula después del cambio. Se usa la base de pruebas.

Validación del 2026-11-24: compilación y 17 pruebas aprobadas (4 de `CommercialScheduleRevisionTest`, 2 de responsables de Punto, 1 de cobertura, 4 de permisos de cobertura y 6 de ventanas de asignación). Las 173 migraciones, hasta V179, se aplicaron en una base PostgreSQL nueva y aislada. La base de pruebas compartida presentaba un historial incompatible con tablas existentes, por lo que no se usa como evidencia de esta validación. El proceso finalizó con `BUILD SUCCESS`; el runtime JDK 25 emitió un error de acceso a módulos al cerrar hilos de fondo, sin fallos ni omisiones en las pruebas. No se desplegó el cambio.
