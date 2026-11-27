# Puestos nuevos: turnos desde el día de incorporación

Cuando un puesto activo tiene compañía operativa y horarios, se crean sus celdas desde el mismo día (America/Guayaquil), según los días contratados. Incluye semanas publicadas.

Se ejecuta al recibir los primeros horarios desde SIC:COM, tanto en CREATED como UPDATED, y al asignar compañía al punto desde Servicios. Si llega sin compañía, espera a esa asignación. Las consultas de semanas publicadas siguen siendo de lectura respecto a la generación de turnos.

La incorporación es aditiva: conserva asignaciones, turnos existentes y la publicación original; no crea personal asignado ni fechas anteriores a hoy. Respeta semanas cerradas, estados comerciales, calendario y fecha efectiva. Genera la semana actual y las semanas futuras que ya tienen plan; las demás se materializan normalmente al abrirlas en borrador. Repetir la operación no duplica celdas.

Los cambios de horario de puestos existentes mantienen su regla desde mañana y la liberación/auditoría anterior. No se requiere migración de base de datos. Se necesita desplegar el backend actualizado; no incluye una reparación masiva de puestos incorporados antes de este cambio.

## Validación

CommercialScheduleRevisionTest: 10 pruebas aprobadas, 0 errores, 0 omisiones, en PostgreSQL temporal independiente. Incluyen CREATED/UPDATED, incorporación posterior de compañía, semanas publicadas/cerradas, calendario, turno nocturno, idempotencia y conservación de horarios/asignaciones/publicación anteriores. La primera ejecución no arrancó por un conflicto preexistente V133 en sgi_comando_test; la ejecución válida usó una base nueva. No se desplegó el backend ni se migró la base de la aplicación.

## Puestos de Coordinación

Los puestos se crean en borrador. Al activarse, Monitoreo incorpora sus turnos desde hoy, también en semanas publicadas. Supervisión requiere una ruta publicada con puntos; al activarse o publicar una ruta de un puesto activo se incorporan las celdas faltantes desde hoy. Las celdas nuevas en planes publicados conservan referencia a la ruta vigente y las existentes no se alteran al publicar otra ruta. Se respetan formato (24/7: dos turnos de 12 horas; otros: uno), días seleccionados y semanas cerradas. Los borradores/inactivos no generan celdas. Consultar un borrador tampoco genera días anteriores a hoy.

Validación de Coordinación: 24 pruebas aprobadas, 0 errores, 0 omisiones (5 de incorporación de puestos de Coordinación, 10 de revisiones comerciales, 7 de permisos y 2 de códigos). Ejecutadas en PostgreSQL temporal independiente. No se reinició ni desplegó el backend de la aplicación.
