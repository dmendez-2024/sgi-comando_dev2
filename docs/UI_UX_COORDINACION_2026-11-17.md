# Coordinación — adaptación visual gradual

17 de noviembre de 2026. MD vigente CAJ-STD-UI-001 v1.1; no declara adopción completa.

## Cambios

- Fuente Inter local y tokens aislados del piloto. Cabecera, contexto de compañía, indicadores adaptables, tarjetas, avisos, tabla, formularios, resumen, historial y confirmación con jerarquía tipográfica y colores compartidos.
- Tipo, Estado y Formato del listado, además de Estado del puesto, reutilizan SearchableSelect con showSearch=false. Se conservan opciones, orden, valores, setters y condiciones disabled. Cambia la presentación e interacción propia del control; las reglas de filtrado y modificación permanecen iguales.
- Buscadores con contorno continuo de foco. El menú de filtros y el de Estado pueden sobresalir de la tarjeta al abrirse, evitando recortes. El menú contextual que ya usa portal recibe tokens mediante clases propias en su contenedor; conserva anclaje, posición y eventos.
- Tabla conserva nueve columnas y datos, con mínimo de siete veces cj-kpi-min y desplazamiento interno cuando no caben. Horarios y estados legibles, acciones originales conservadas.
- Formulario con rejilla adaptable sin columnas implícitas por el campo Nombre; los formatos y la rotación se distribuyen para evitar compresión. Encabezados de sección sin doble relleno. La regla heredada de coord-section > header, que usa important, queda limitada a coord-page sin cj-pilot en styles.css; fuera del piloto conserva sus valores y prioridad originales. No se agregan important.
- Ajuste posterior por capturas del usuario: botones de Turno en vista previa a 14 px/peso 600 y altura mínima 36 px; ayuda de Rotación y duración de turnos a 12 px, etiquetas Día/Noche a 13 px. Texto secundario mediante cj-text-secondary, con más separación en las tarjetas de horario. Solo CSS, sin cambios en JSX ni eventos; recompilación y actualización local. No se acredita una nueva inspección visual de este ajuste tipográfico.

No se modifican consultas, cálculos, permisos, bloqueo de puestos activos, jornadas, guardado, publicación, versiones de rutas, duplicación, cambio de estado ni ordenamiento por arrastre. Sin cambios de backend ni datos locales.

## Verificación

Comparación automática contra HEAD: tras normalizar importaciones, clases visuales y la representación de los cuatro selectores, Coordination.tsx es idéntico. Se verifican las opciones y sus valores implícitos/explícitos, setters y bloqueo del estado del formulario. styles.css resulta idéntico al revertir el único cambio de selector. Tokens válidos; check:ui-pilot, TypeScript/Vite y git diff --check correctos. Vite conserva la advertencia por tamaño de chunks.

Inspección inicial de Edge en 1219 px: indicadores, filtros, tres puestos de Galvarino y consulta de Supervisión Norte. Se detectaron recorte del menú, botón principal heredado, horarios pequeños y compresión de campos; se corrigieron y recompilaron.

Versión final publicada en el contenedor frontend local y comprobada por HTTP en localhost:5173, CSS index-CusfmLVy.css. Segunda revisión, con ventana de 1600 px: acción principal azul, indicadores 3 puestos / 1 Monitoreo / 2 Supervisión / 1 Ruta / 1 alerta, menú Tipo completo con selección y cierre por Escape, tabla con horarios y acciones legibles. Consulta de Ruta Norte v1: encabezados, campos Código/Nombre/Compañía/Estado visibles, estado deshabilitado, selección de tipo bloqueada y resumen. Regreso al listado sin modificar datos.

## Límites

No se activaron guardar, publicar, duplicar, cambiar estado ni reordenar puntos. Pendientes formulario editable, opciones de Estado del puesto habilitado, menú contextual y confirmaciones, historial, edición completa de ruta, móvil, zoom y teclado completo. La rejilla final del formulario no se volvió a inspeccionar en 1219 px. No se declara regresión funcional completa; quedan detalles heredados de la jornada y del editor de ruta por migrar.
