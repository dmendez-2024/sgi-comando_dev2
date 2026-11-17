# Servicios → Puestos — presentación gradual

17 de noviembre de 2026. Adaptación al MD vigente CAJ-STD-UI-001 v1.1, sin declaración de adopción completa.

## Cambios

PostsPage incorpora las clases del piloto de Servicios y una hoja exclusiva PostConfiguration.css. Se reutilizan fuente local, tokens y componentes compartidos. Se adaptan contexto, indicadores, listado lateral, cabeceras, datos contractuales, configuración SGI, habilidades, referencias visuales, GPS, avisos y acciones.

Tipo de Puesto y Cantidad reglamentaria de fotos estándar utilizan SearchableSelect con showSearch=false. Se conservan opciones, orden, valores, setters, permisos y estados disabled. El selector de fotos representa sus valores como strings y recupera number/null al cambiar, igual que el select nativo original. La opción automática mantiene el conteo de fotos y las opciones 1–3 continúan filtrándose por fotos disponibles. Cambia la interacción propia del control, sin modificar reglas de negocio.

Formularios con etiquetas 13 px, controles 14, metadatos y ayudas 12; búsqueda lateral y campos con foco continuo. No se aplican estilos de caja de texto a sliders, checkbox ni input de archivo. Se conserva el indicador de foco de esos controles y la geometría interna de los sliders.

La rejilla de configuración elimina posiciones fijas heredadas de los campos/plano para adaptarse al espacio disponible. Se mantienen coordenadas y eventos del mapa sin modificar sus imágenes ni cálculo de posiciones. Habilidades y reglas se distribuyen en bloques legibles; controles y cálculos de habilidades originales. Galería adaptable con tarjetas moderadas y fotografías mediante contain para no recortar contenido de referencia. No se agregan acciones ni se cambia el límite de fotos.

No cambian validaciones, campos obligatorios, plantillas, rangos numéricos, cálculos, permisos, captura GPS, guardado, carga/eliminación de imágenes, estado de configuración ni consultas. No se modifican backend ni datos locales. Fechas, mensajes y valores de procedencia siguen siendo los originales, incluidos textos heredados aún pendientes de revisión funcional.

## Verificación

Comparación automática de la función PostsPage contra HEAD: idéntica al revertir clases visuales y representación de los dos selectores. Se comprueban opciones, bindings, bloqueo por permisos y conversiones numéricas. Tokens válidos, sin nuevos important. check:ui-pilot, TypeScript/Vite y git diff --check correctos; continúa la advertencia de Vite por tamaño de chunks.

Primera compilación publicada localmente. Inspección en Edge de Puestos de Telco-City a 1600 px: cabecera/contexto, indicadores, selección lateral y datos contractuales; configuración SGI, menú Tipo abierto completo y cierre con Escape sin cambiar su valor; habilidades, total, justificación, sección de fotos vacía, notas y regla visual con selector de cantidad deshabilitado por permisos. No había plano ATS disponible ni fotos guardadas en el puesto observado.

Se detectaron reglas de habilidades y explicación del plano con letra pequeña, posiciones heredadas que podían crear columnas implícitas y una tarjeta Agregar foto demasiado ancha. Se ajustaron sus textos y rejillas y se recompiló; esos ajustes finales no tuvieron una segunda inspección visual.

## Pendientes

Revisión de versión final en ancho estrecho/móvil, zoom, fotografías existentes, plano ATS y visor ampliado, mensajes de validación, campos compartidos de radio/umbral y selector de cantidad habilitado. No se guardaron borradores/configuraciones, cambiaron habilidades, seleccionaron posiciones, subieron/eliminaron fotos ni capturó GPS durante la revisión. No se acredita regresión funcional completa.
