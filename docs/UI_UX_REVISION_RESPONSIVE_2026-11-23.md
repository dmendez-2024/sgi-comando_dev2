# Revisión responsive y de diálogos

Fecha: 23 de noviembre de 2026. Entorno: frontend del contenedor local, perfil UAT Presidente. Se mantuvieron los filtros de la pestaña original; las pruebas se hicieron en pestañas temporales que se cerraron al terminar.

## Alcance y resultados

Se recorrieron las 20 entradas del menú a 1440, 768, 390 y 320 px, con 900 px de alto. Se midió el ancho del documento, se guardaron capturas y se inspeccionaron las vistas principales y muestras de sus paneles. No se detectó desbordamiento horizontal global en esos estados; las tablas extensas conservan desplazamiento dentro de sus contenedores. Esto no certifica todas las combinaciones de datos, perfiles y dispositivos.

| Módulo | Estados comprobados y límites |
|---|---|
| Dashboard | Indicadores, filtros, gráfico y mapa con los datos disponibles; atención requerida vacía. |
| Territorio | Vista inicial sin estructura devuelta por CORE; creación de Zona y Región abiertas y canceladas. No se probaron edición e historial con entidades existentes. |
| Compañías | Vista inicial vacía. Edición y estados con compañías pendientes de disponer del catálogo. |
| Servicios | Tres puntos, filtros, tabla y cantidad de filas. Diálogos de asignación y retiro abiertos y cancelados; configuración de Telco-City, listas blanca/negra y formulario/importación sin enviar. |
| Configuración interna de Servicios | ATS sin archivo, Puestos, Bitácora, Patrullas, Consignas, Componentes de Seguridad y Nexus, inspeccionados a 320 px con datos disponibles. No equivalen a una revisión de todos sus editores. OBSINT estaba deshabilitado por falta de orden de servicio. |
| Asignaciones | Vista semanal y personal disponible. Ficha de colaborador, historial y formulario de transferencia. No se cambiaron celdas, guardaron borradores, publicaron turnos ni enviaron transferencias. |
| Consola | Bandeja vacía; pestañas de categorías y Sanciones; formulario de notificación de incidente sin registrar. Detalles de casos existentes pendientes por falta de registros. |
| Bitácora | Bandeja vacía y pestañas Personas, Vehículos, Contenedores y Todos. Detalles con registros pendientes. |
| Consignas | Bandeja vacía y pestañas Relevos, Patrullas, Consignas ad-hoc y Todos. Revisión de ejecuciones con datos pendiente. |
| Novedades | Bandeja vacía, Hallazgos, Vulnerabilidades, Incidentes, Sanciones y Todos. Revisión/aprobación de registros pendiente. |
| Supervisiones | Filtros y listado vacío. Evaluaciones con datos pendientes. |
| Requerimientos | Pantalla informativa actual; todavía no tiene operaciones. |
| Comunicación | Listado de conversaciones y redacción sin enviar. No se abrieron conversaciones para evitar posibles cambios de lectura; faltan chat activo, adjuntos y respuestas. |
| Recurso Humano, Recurso Material y Estadísticas | Pantallas provisionales actuales. Su contenido futuro no puede darse por validado. |
| Reportería Ad-Hoc | Lista con 24 informes, filtros y apertura/cierre de previsualización. El visor integrado del navegador de revisión no mostró el contenido del PDF; la legibilidad del documento queda pendiente en un navegador con visor PDF. |
| Documentación | Listado vacío y formulario de carga abierto/cancelado. Edición, carga real y descargas pendientes. |
| Auditoría | Indicadores, filtros y tabla vacía. Filas con eventos y paginación real pendientes. |
| Configuración | Parámetro GPS y botón Guardar deshabilitado sin cambios. No se alteró el parámetro. |

Se recorrieron además 19 estados de pestañas de Bitácora, Consignas, Novedades y Consola a 320 px. No se generaron registros para llenar las bandejas.

## Correcciones aplicadas

1. **Servicios: diálogo de asignación/retiro.** La regla heredada `header { height:92px }` superponía la descripción al resumen en móvil. Además, el ancho de `96vw` excedía el espacio útil del fondo con márgenes. La cabecera ahora crece con su contenido y la superficie ocupa como máximo el ancho disponible, sin el padding genérico de los `section`. Se conserva scroll interno, margen exterior y acceso al pie mediante teclado. Se comprobó que la descripción termina dentro de la cabecera y que el resumen comienza después en los cuatro anchos.
2. **Diálogos con foco en el fondo.** `DialogSurface` reutiliza el gestor existente de capas para foco inicial, aislamiento con `inert`, Tab circular, Escape y retorno al disparador. Se integra en Territorio, Documentación, listas de acceso, previsualización de reportes y diálogos de Servicios y Asignaciones. Las confirmaciones e historiales de transferencia también usan el gestor para que una capa superior no quede inerte bajo la ficha del colaborador. Los callbacks de Escape respetan el estado ocupado cuando el formulario ya dispone de él.
3. **Botones sin nombre.** Se identifican los cierres de los paneles migrados y los controles Semana anterior/siguiente de Asignaciones.
4. **Servicios: cambio de vista interna.** Al abrir configuración o un módulo interno se conservaba el desplazamiento del listado. Ahora el título de la nueva vista recibe foco y se hace visible; también se comprobó la vuelta a la lista. Cambiar filtros no dispara este comportamiento.

No se cambiaron reglas operativas, autorización, endpoints ni estructura de datos. Los demás editores que aún no usan este gestor conservan su comportamiento y requieren revisión propia.

## Validación y reproducción

- Compilación TypeScript/Vite y verificación de tokens correctas dentro del build del contenedor; frontend local reconstruido.
- Seis pruebas unitarias de rutas y paginación aprobadas.
- Pruebas mediante navegador controlado: foco, aislamiento, Tab/Shift+Tab circular, Escape de la capa superior, retorno al disparador, conservación del borrador y bloqueo de Escape durante envío **simulado**. La secuencia anidada se repitió a 320, 390 y 768 px usando la confirmación real de transferencias con datos ficticios y sin API.
- En el contenedor se comprobaron apertura y cierre de Zona/Región, Documentación, reportes, asignación/retiro de servicio, listas blanca/negra, ficha del colaborador, historial y formulario de transferencia. No hubo errores de consola en la comprobación final de Servicios.
- `tests/fixtures/dialog-surfaces.html` y `npm run test:ui-dialogs` dejan los casos de regresión disponibles. El script admite `UI_TEST_URL`, `PLAYWRIGHT_MODULE` y `UI_TEST_BROWSER` como los tests existentes; requiere Vite activo y Playwright/Chromium disponibles. En esta revisión los escenarios se ejecutaron a través del navegador controlado.

Para repetir manualmente: recargar el frontend, abrir Servicios y el diálogo Asignación a 320 px; comprobar que el texto no se superpone, alcanzar Cancelar con teclado y cerrar con Escape. Abrir Documentación → Cargar documento y Territorio → Zona/Región; comprobar que Tab permanece dentro y Escape devuelve el foco a la apertura. En Asignaciones, abrir una ficha y su historial: cerrar únicamente la capa superior debe mantener la ficha activa.

## Pendientes de cobertura

Faltan los estados que necesitan datos inexistentes, los módulos no implementados o deshabilitados y los resultados de guardar, aprobar, publicar, importar o enviar. Tampoco se simularon todos los fallos de red, permisos y sesión, ni se probó teclado virtual o Safari/iOS en un dispositivo real. El aviso de catálogo CORE desactualizado continúa siendo una condición del entorno. Estas limitaciones impiden declarar comprobados **todos** los estados del proyecto.

## Corrección posterior: Adjuntar en Redactar mensaje

Se reprodujo el defecto señalado después de la revisión: una regla heredada bajo 1200 px mantenía los adjuntos a 32 px de ancho mientras el piloto mostraba el texto a 14 px. Se corrige el ancho del control, se separan los adjuntos de las acciones en móvil y se ajustan los nombres largos con elipsis. Adjuntar ahora es un botón nativo que abre el selector también con teclado; los archivos seleccionados tienen una acción identificada para quitarlos. Se mantienen los tipos, tamaños, cantidad máxima y proceso de envío existentes.

Comprobado en el frontend reconstruido a 320, 390, 768, 1024 y 1440 px: texto contenido dentro del botón, acciones dentro del ancho disponible y ausencia de desbordamiento global. Se abrió el selector con Enter, se seleccionó una copia local del logo con nombre largo, se verificó su ajuste a 320/390/768/1440 px y se quitó el archivo. Se canceló la redacción sin enviar mensajes ni subir el adjunto al servidor. Compilación TypeScript/Vite y tokens correctos.
