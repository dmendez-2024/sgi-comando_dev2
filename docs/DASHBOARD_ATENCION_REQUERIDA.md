# Atención requerida del Dashboard

`GET /api/notifications/pending` devuelve `{total, items}` con el mismo formato de
elementos de `/api/notifications`. Requiere los mismos roles y utiliza el tenant
y las compañías autorizadas del usuario autenticado; no admite ampliar el alcance.

Los casos no dependen de `operational_notification_read`: marcar como leída una
notificación no resuelve ni elimina el caso del Dashboard. Se excluyen DRAFT,
FINALIZED, APPROVED, DISCARDED, COMPLETED, RESOLVED y CLOSED. Se conservan casos
pendientes, críticos y en gestión. Las fuentes operativas y su orden de prioridad
se reutilizan; Comunicación conserva su regla de respuestas sin leer del dueño.

Esta consulta no aplica el límite de 100 del resumen de la campana. El Dashboard
conserva sus filtros de compañía, cliente y fechas. Utiliza TablePagination, igual
que Consola y Bitácora: 20 filas por defecto, selector de 20/50/100, rango de
resultados y botones de navegación cuando hay más de una página. La numeración
continúa entre páginas y vuelve a la primera al cambiar filtros o tamaño de página. La campana sigue usando `/api/notifications`,
ocultando las notificaciones leídas y conservando su límite de vista previa.

No requiere migraciones ni cambia el estado de los casos. Al desplegar, actualizar
backend y frontend. Las pruebas unitarias están en NotificationPendingCasesTest:
lectura independiente de la campana, exclusión de estados, alcance y más de 100 casos.
