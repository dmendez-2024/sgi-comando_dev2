# Supervisiones — presentación CAJ-STD-UI-001 v1.1

17 de noviembre de 2026. Adaptación visual gradual al MD vigente. No declara adopción completa del estándar.

## Alcance

Supervisiones importa la fuente Inter local y las hojas compartidas del piloto, con una hoja propia limitada a cj-pilot.sup-page. Se actualizan únicamente tres clases del JSX: raíz, indicadores y rejilla de filtros.

- Indicadores con tarjetas, escala tipográfica y rejilla adaptable compartidas.
- Filtros originales SearchableSelect con estilo común de control, menú, opción seleccionada y foco. Fechas con foco continuo; búsqueda interior del desplegable sin borde ni outline independientes.
- Tabla con once columnas conservadas, anchos proporcionales y mínimo de siete veces cj-kpi-min. En espacios estrechos el desplazamiento queda dentro de la tarjeta. Encabezados sin transformación a mayúsculas, estados con tokens semánticos y textos largos adaptables.
- Ajuste posterior por captura del usuario: Situacional pasa del 6 % al 8 % y su encabezado no permite salto de línea; Fecha / Hora y la acción ceden un punto porcentual cada una. Sin cambios en contenido ni eventos. Compilación y publicación local repetidas; pendiente segunda inspección visual de este ajuste.
- Detalle original con cabecera, campos de consulta, secciones y pie compartidos. Niveles, inventario, novedades y sanciones conservan contenidos y condiciones. Fotos con object-fit: contain para no recortar contenido. Se conservan ancho del panel, apertura, cierre y carga de imágenes.

No se modifican APIs, filtros ni dependencias, validación de fechas, cálculos de indicadores, permisos, exportación, paginación ni eventos. Tampoco backend ni datos locales. La fuente que alimenta cada indicador sigue siendo la original y conserva la aclaración de página/resultados.

## Verificación

Comparación automática de Supervisiones.tsx con HEAD: tras retirar las cinco importaciones y revertir las tres clases, el archivo es idéntico. Tokens referenciados válidos; sin nuevos !important. check:ui-pilot, TypeScript/Vite y git diff --check correctos. Vite mantiene la advertencia por tamaño de chunks.

Compilación publicada en el contenedor frontend local y comprobada por HTTP en localhost:5173, CSS index-8OeU-y1P.css. Inspección en Edge tras recarga: cabecera e indicadores, filtros y fechas, Puesto deshabilitado sin Punto, apertura del menú Compañía con foco único en su búsqueda y cierre con Escape. Tabla vacía y paginación deshabilitada observadas. A 1219 px los indicadores pasan a varias filas y la tabla muestra desplazamiento horizontal interior, según el espacio disponible.

## Pendientes

El alcance local mostró cero evaluaciones: no se acredita inspección visual de filas, niveles, detalle, inventario, decisiones ni fotografías. No se generaron datos para esa revisión. Pendientes móvil, zoom y teclado completo; no se declara regresión funcional completa. Armazón, temas, calendario y mecánica del panel quedan fuera de esta etapa.
