# Atención requerida del Dashboard

`GET /api/notifications/pending` devuelve `{total, items}` con el mismo formato de
elementos de `/api/notifications`. Requiere los mismos roles y limita
los casos operativos al tenant y a las compañías autorizadas del usuario. La excepción
son los mensajes recibidos de Comunicación: se limitan a su destinatario y pueden ser de
una compañía fuera de su alcance.

Los casos no dependen de `operational_notification_read`: marcar como leída una
notificación no resuelve ni elimina el caso del Dashboard. Se excluyen DRAFT,
FINALIZED, APPROVED, DISCARDED, COMPLETED, RESOLVED y CLOSED. Se conservan casos
pendientes, críticos y en gestión. La API ordena por
prioridad y luego por fecha. Comunicación conserva sus reglas: respuestas sin leer del
dueño, y conversaciones recibidas o salas con mensajes sin leer del destinatario.

Esta consulta no aplica el límite de 100 del resumen de la campana. El Dashboard
conserva sus filtros de compañía, cliente y fechas. Utiliza TablePagination, igual
que Consola y Bitácora: 20 filas por defecto, selector de 20/50/100, rango de
resultados y botones de navegación cuando hay más de una página. La numeración
continúa entre páginas y vuelve a la primera al cambiar filtros o tamaño de página. La campana sigue usando `/api/notifications`,
ocultando las notificaciones leídas y conservando su límite de vista previa.

## Qué casos aparecen

- **Consola:** alarmas de pánico sin resolver.
- **Novedades:** reportes por revisar o confirmados que esperan aprobación, incluidos
  los que nacen de un incidente finalizado en Consola.
- **Consignas:** solicitudes de consigna por revisar, patrullas sin finalizar y
  registros de relevo sin hora de ejecución. Un turno sin relevo no genera un caso aquí:
  el relevo se registra ya ejecutado.

Los borradores de Consola y los mensajes de Comunicación no se muestran en esta tabla.
Cada caso se ubica en el período por su fecha: activación, ocurrencia, envío, inicio o
relevo previsto. La tabla ordena del más reciente al más antiguo. «Ver» abre el módulo de origen.

Los casos se consultan al abrir el Dashboard. Cambiar los filtros no vuelve a consultarlos;
para ver casos nuevos hay que recargar.

Al seleccionar la tarjeta Factor hombre, esta tabla se reemplaza por la de personal
bajo 80 % de utilización.

No requiere migraciones ni cambia el estado de los casos. Al desplegar, actualizar
backend y frontend. Las pruebas unitarias están en NotificationPendingCasesTest:
lectura independiente de la campana, exclusión de estados, alcance y más de 100 casos.
