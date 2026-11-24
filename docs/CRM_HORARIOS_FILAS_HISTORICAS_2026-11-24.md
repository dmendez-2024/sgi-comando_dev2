# Horario anterior y horario nuevo en filas separadas

## Regla confirmada

El usuario confirma que el horario afectado debe permanecer en la cuadrícula, conservar hoy y el pasado y mostrar «—» desde mañana en adelante. El nuevo horario debe aparecer debajo, con sus días/horas y celdas disponibles para asignar. No se reactiva el personal liberado, no se sobrescribe la publicación original y no se agregan refrescos automáticos.

Una modificación de horas, días de operación o jornada crea una nueva versión del turno afectado. Se liberan sus ocurrencias futuras, también en días compartidos entre ambos calendarios; otros turnos del Puesto que no cambiaron conservan su personal. El cambio de formato/rotación afecta los turnos del Puesto correspondientes a esa jornada.

## Causas encontradas en código

1. La grilla agrupaba por banda Diurno/Nocturno o código. Dos versiones con el mismo código podían fusionarse y mostrar un horario representativo nuevo sobre la fila anterior.
2. Las ocurrencias retiradas (`required=false`) se conservaban en PostgreSQL pero la respuesta semanal no las exponía para mantener sus filas.
3. Las plantillas se actualizaban sobre el mismo registro. Aunque las ocurrencias conservaban sus horas propias, la definición original de la plantilla podía cambiar.
4. La consulta semanal podía generar fechas del pasado o completar planes publicados utilizando las plantillas vigentes, lo que fabricaba celdas históricas con el calendario nuevo.

## Corrección

- V183 reemplaza la unicidad permanente del código por unicidad de la plantilla activa. Cambiar un horario/calendario desactiva la plantilla previa y crea otra con ID propio, sin modificar sus horas/días originales. Las versiones siguientes tampoco sobrescriben las anteriores.
- Las ocurrencias anteriores y asignaciones REMOVED permanecen con sus vínculos y auditoría; los reemplazos son registros nuevos sin personal.
- Un upsert aceptado sobre un Puesto existente conserva esas garantías aunque llegue etiquetado CREATED. Solo UPDATED reemplaza el conjunto completo de turnos; no se infiere eliminación de turnos omitidos en otros tipos.
- La consulta semanal incorpora `historicalShifts`, separada de las ocurrencias requeridas. El frontend utiliza esa lista únicamente para las filas anteriores y nunca como destinos editables.
- Las filas operativas usan identidad de plantilla, versión y horas; se ordenan por turno con la versión anterior antes de la nueva. Las ocurrencias antiguas aportan las horas originales, sin leerlas de la plantilla comercial vigente.
- No se materializan turnos al consultar publicaciones o planes cerrados, ni se crean fechas pasadas en borradores.

## Alcance y límites

Se necesita desplegar backend y frontend y aplicar V183. No cambia la autenticación ni los parámetros de la consulta semanal. No requiere cambios de contrato de envío en CRM. Las respuestas del receptor y la idempotencia existentes se conservan.

Esta revisión conserva y muestra los registros que todavía existen. No reconstruye automáticamente datos físicamente eliminados por versiones anteriores ni inventa horas originales ausentes. No se hizo una restauración ni una modificación directa en la base de DEV.

## Verificación

Las pruebas de navegador verifican dos filas independientes, orden anterior/nuevo, asignación de hoy conservada, guiones desde mañana en la fila anterior y celdas vacías editables en la nueva. Incluyen cambios solo de días con las mismas horas y confirman que no hay actualización automática.

Las pruebas PostgreSQL verifican inmutabilidad de horas de plantilla y ocurrencias, versiones sucesivas, tres semanas publicadas, liberación futura, lectura de historicalShifts, snapshot original conservado y ausencia de generación histórica al consultar.

Resultado de validación local: compilación TypeScript/Vite aprobada, cinco pruebas de navegador y veinte pruebas de backend aprobadas, sin omisiones. V183 se aplicó en PostgreSQL aislado. Se verifican cambios sucesivos sin modificar las horas originales, proyección histórica y prevención de generación de pasado/publicaciones durante consultas. No se ejecutaron reparaciones sobre DEV.
