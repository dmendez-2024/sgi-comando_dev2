# Consignas — presentación CAJ-STD-UI-001 v1.1

16 de noviembre de 2026. Rama `ui-ux-estandar`. Adaptación de presentación, sin declaración de adopción completa ni modificación de reglas operativas.

## Implementación

Las hojas del piloto de Novedades se trasladan a `src/ui/OperationalPage.css` y `src/ui/OperationalDetail.css` para reutilizarlas. La primera conserva sus reglas; la segunda amplía únicamente el selector del panel para incluir `cns-inspector`. Novedades actualiza sus importaciones, sin cambiar eventos ni contenido. Consignas importa las mismas hojas, la fuente empaquetada y la base de tokens aislada. `ConsignasExecution.css` contiene las adaptaciones a su estructura y las correcciones frente a reglas heredadas.

- Indicadores con escala 13/18–28 px, ayudas de 13, iconos de 20 en cajas de 36, radio 16 y rejilla adaptable del piloto.
- Filtros con etiquetas de 13, controles de 14, foco continuo y dependencias/deshabilitados conservados. Tipo y Estado reutilizan el menú compartido con `showSearch=false`, siguiendo el criterio visual solicitado para Novedades; sus cuatro/seis opciones, orden, values y setters se comprueban contra HEAD.
- Tabla con escala 12/13/14, estados semánticos mediante tokens, Tipo en una línea y acción Ver conservada. Tras observar compresión excesiva en escritorio estrecho, el mínimo pasa a siete veces `--cj-kpi-min`; el scroll queda dentro de la tabla cuando falta espacio. No se ocultan datos ni columnas.
- Detalle con los estilos compartidos: campos, evidencias, progreso, trazabilidad, inventario y pie; se conservan ancho, apertura, cierre, selección y visor. Los campos de consulta siguen siendo los inputs originales, con sus límites de visualización.
- Diálogos de revisión conservan estructura y condiciones de aprobación/rechazo. Solo se ajustan superficies, controles, mensajes, tipografía y botones. No se activaron acciones de revisión durante las pruebas.

## Verificación

Comparación automática de ConsignasExecution.tsx contra HEAD: después de normalizar importaciones, cinco clases visuales y las representaciones de los dos selectores con valores/setters equivalentes, el resto del archivo es idéntico. Incluye consultas, filtros, permisos, fechas, cálculos, exportación, paginación, detalle y decisiones. No se modifican las APIs, los componentes de galería ni la base local.

Referencias de tokens comprobadas; sin nuevos `!important`. `check:ui-pilot`, TypeScript/Vite y `git diff --check` correctos. Continúa la advertencia de Vite por tamaño de chunks. Compilación copiada al contenedor frontend local; index y CSS comprobados por HTTP, versión final `index-D8uE4jUR.css`.

Inspección inicial en Edge: indicadores, filtros y tabla con las 12 propuestas sintéticas preexistentes; apertura de una propuesta y consulta del resumen, campos, progreso, sección de evidencias vacía y cierre sin cambios. Se detectaron iconos reducidos por estilos heredados y una tabla demasiado comprimida; ambos se corrigieron y se recompiló.

La recarga para inspeccionar esos ajustes finales fue bloqueada por el control del navegador al no poder verificar la URL actual de Windows. No se acredita inspección de la versión final, teclado completo, móvil, zoom, fotografías ni inventarios con imágenes; tampoco una regresión funcional completa. Durante la revisión aparecieron mensajes de error al consultar relevos y consignas cumplidas: se registran como pendientes del entorno/backend, no se modificaron sus consultas ni se intentó resolverlos dentro del ajuste visual.

## Pendientes

Completar la revisión visual final y las variantes no disponibles de relevos, patrullas, cumplimientos, fotografías e inventario. Mantener separados los cambios de armazón, foco modal, temas, calendario y paginación del servidor: siguen fuera del alcance de esta etapa.
