# Bitácora Global — presentación CAJ-STD-UI-001 v1.1

17 de noviembre de 2026. Adaptación visual al manual vigente de Cajamarca y al piloto compartido de Novedades y Consignas. No supone adopción completa del estándar.

## Cambios

- Fuente Inter local, tokens del piloto, jerarquía tipográfica, espacios, tarjetas e indicadores adaptables.
- Filtros con etiquetas y controles uniformes, buscador con un único contorno de foco y pestañas con indicador inferior.
- Nombres, Apellidos e Identificación: foco con borde y sombra contiguos del mismo color, sin outline separado, igual que el buscador. Regla limitada a los inputs de texto directos de los filtros de Bitácora; no modifica eventos ni valores.
- Estado / Resultado reutiliza SearchableSelect con showSearch=false a petición del usuario, igual que los filtros cortos de Novedades y Consignas. Conserva las seis opciones, su orden, el valor seleccionado y el setter de filtrado. El menú abierto usa los estilos compartidos, con opción seleccionada y marca de verificación. Esta adaptación visual sustituye el control nativo y su interacción propia; no cambia las reglas de negocio.
- Tabla con anchos de columna, tipografía y estados semánticos. El desplazamiento horizontal permanece dentro de la tabla cuando el espacio disponible es menor al mínimo establecido; no se ocultan columnas.
- Detalle existente con estilos compartidos para resumen, campos, evidencias, cronología y pie. Se conserva el ancho y el mecanismo de apertura y cierre. OperationalDetail.css amplía sus selectores para incluir record-view-modal.

## Verificación

Comparación automática contra HEAD de BitacoraGlobal.tsx: al revertir las importaciones y clases visuales y normalizar la representación del selector Estado / Resultado, el resto del archivo resulta idéntico. No cambian consultas, reglas de filtrado, cálculos, exportación, paginación ni permisos. No se modifican backend ni datos locales.

Tokens referenciados válidos, sin nuevos !important. check:ui-pilot, TypeScript/Vite y git diff --check correctos. Vite conserva la advertencia por tamaño de chunks.

Compilación publicada en el contenedor frontend local y comprobada por HTTP en localhost:5173. Inspección en Edge de indicadores, filtros, foco único del buscador y estado de tabla sin registros. En una ventana de 1219 px los indicadores y filtros pasan a varias filas según el espacio disponible, siguiendo la rejilla adaptable del piloto. La tabla mantiene desplazamiento horizontal interior en ese ancho.

Después de esa inspección se eliminó la transformación heredada a mayúsculas y el espaciado de los encabezados para reducir su partición; se recompiló. Ese último ajuste no tuvo una segunda inspección visual.

## Pendientes

Revisar filas con datos, detalle y fotografías cuando existan registros disponibles en el alcance local. No se acredita validación de móvil, zoom, navegación completa con teclado ni regresión funcional completa. Armazón, temas, calendario y paginación del servidor siguen fuera de esta etapa.
