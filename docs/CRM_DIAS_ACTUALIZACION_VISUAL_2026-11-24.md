# Cambios de días desde CRM y actualización manual

## Decisión vigente

El usuario solicitó retirar el refresco automático cada cinco segundos y al volver a la pestaña. Se retiraron el temporizador y los listeners de foco, visibilidad y reconexión. No se consulta periódicamente en segundo plano. La navegación conserva su carga habitual de semanas.

La pantalla conserva la caché hasta una acción de consulta. El botón **Actualizar** fuerza la descarga de las semanas visibles/solicitadas aunque ya estén en caché y vuelve a consultar el personal disponible. También mantiene las protecciones que descartan respuestas anteriores a una asignación local.

## Qué debe mostrar Actualizar

Si SGI recibió y procesó correctamente el evento comercial, el botón muestra el estado vigente del puesto y sus turnos: los días retirados desde mañana dejan de tener turno, los agregados quedan sin agente y los turnos sin cambios conservan su personal. Hoy y el histórico permanecen intactos. No se espera a que llegue mañana para consultar esa planificación.

Actualizar consulta SGI; no solicita a CRM reenviar el evento ni reejecuta un recibo comercial ya procesado. Si el evento no llegó, fue rechazado, se envió a otro ambiente o no se aplicó en el backend, el botón no sustituye esa integración. No se ha verificado directamente el evento de GBAN3 en DEV.

## Alcance

Esta revisión retira únicamente la actualización automática de pantalla. No modifica las reglas de liberación, la publicación original, los permisos, los contratos de CRM ni la base de datos. La migración comercial integrada anteriormente se llama V181 en este checkout. No se desplegó esta revisión al servidor.

## Pruebas

`frontend/tests/assignment-refresh.browser.mjs` usa el hook y las celdas reales con un servidor simulado. Verifica:

- No hay consultas automáticas al avanzar el reloj, recuperar el foco, cambiar la visibilidad ni reconectarse; el botón Actualizar sí vuelve a consultar y muestra los días nuevos en una semana publicada, conservando hoy.
- Una respuesta manual atrasada no sobrescribe una asignación local posterior.
- Un error manual conserva las celdas, se informa y permite reintentar con Actualizar.

La regresión previa del backend conserva la prueba de lectura inmediata de tres semanas publicadas después del cambio de días, sin avanzar el reloj. No se modifica ese comportamiento en esta revisión.

Validación de esta revisión: compilación TypeScript/Vite aprobada y tres pruebas de navegador aprobadas, sin omisiones. Se comprobó que solo la actualización manual consulta el cambio externo y que conserva hoy.
