# Asignaciones — primera etapa visual

17 de noviembre de 2026. Presentación gradual con el MD vigente CAJ-STD-UI-001 v1.1. No declara adopción completa.

## Alcance

Se incorpora cj-pilot y una hoja exclusiva Assignments.css. Se reutilizan Inter local, tokens y estilos de desplegables del piloto. La cabecera, estado del plan, navegación semanal, acciones, avisos, resumen, panel de personal y determinados elementos de los diálogos reciben tipografía, radios y colores compartidos.

Rol y disponibilidad del personal utilizan SearchableSelect con showSearch=false. Conservan opciones, orden, origen dinámico de roles, valores y setters. Es un cambio de representación e interacción del control, sin modificar sus reglas de filtrado. Los desplegables de Compañía, Cliente y Punto mantienen sus componentes y bindings originales. La búsqueda del personal y la búsqueda dentro del menú muestran un contorno continuo de foco.

La matriz virtualizada conserva constantes geométricas, clases, eventos, selección, arrastre, copia, pegado, relleno, historial y cálculos. No se modifican anchos de días, alturas de filas ni reglas visuales que representan los estados de sus celdas. Los diálogos conservan tamaño, contenido, apertura, cierre, permisos y confirmaciones. La adaptación de sus estilos es parcial; quedan elementos heredados por migrar.

## Verificación

Comparación automática contra HEAD: al retirar importaciones/clases visuales y normalizar la representación de los dos selectores del panel, Assignments.tsx es idéntico. Se verifican opciones, orden y setters; también la expresión que genera los roles. Sin cambios de consultas, guardado, publicación, transferencias, reglas de compatibilidad ni datos locales. Tokens válidos, sin nuevos !important. check:ui-pilot, TypeScript/Vite y git diff --check correctos. Vite conserva la advertencia por tamaño de chunks.

Primera compilación publicada y revisada en Edge, localhost:5173. Observados cabecera de Galvarino, plan en borrador, filtros, resumen semanal con 77 turnos sin asignar, panel de personal y cabecera de matriz. Apertura y cierre con Escape del menú de roles sin cambiar su valor. Se observó que la cabecera fija cubría parte del menú abierto hacia arriba; se añadió una elevación de la capa del panel únicamente mientras un desplegable está abierto, usando cj-z-dropdown, y se recompiló. También se ajustan las esquinas superiores de la cabecera del panel.

## Límites

La compilación final, CSS index-BPLDTbyC.css, se publicó y verificó por HTTP. Segunda revisión en Edge tras recarga: el menú de roles ya se muestra sobre la cabecera fija, con la opción seleccionada y opciones largas legibles. Se cierra con Escape sin cambiar el filtro. Las esquinas superiores del panel también se observaron corregidas.

No se activaron guardar, publicar, transferir, arrastrar, copiar ni modificar asignaciones durante la revisión. Pendientes disponibilidad, personal con datos, diálogos, móvil, zoom y navegación completa con teclado. No se declara regresión funcional completa ni migración completa de la matriz al estándar.
