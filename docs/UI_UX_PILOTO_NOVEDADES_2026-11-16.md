# Piloto visual de Novedades — CAJ-STD-UI-001 v1.1

Reutilización en Consignas (16 noviembre): las hojas antes llamadas `pages/NovedadesExecution.css` y `pages/NovedadesDetail.css` pasan a `ui/OperationalPage.css` y `ui/OperationalDetail.css`. Novedades solo actualiza esas dos importaciones. Se amplía el selector de detalle para admitir el panel de Consignas; no se cambian las reglas aplicables al detalle de Novedades. El diagnóstico y sus pendientes anteriores se conservan. Véase `UI_UX_CONSIGNAS_2026-11-16.md`.

## Validación adaptable — resultado parcial

16 noviembre. Edge confirmó mediante su menú Zoom 200 %. En esa escala se observó una columna vacía a la izquierda al ocultarse el menú. En DevTools se configuró ancho 390 px y se reprodujo el mismo defecto. La altura del dispositivo se ajustó automáticamente al área disponible al usar escala 100 % (476 px observados), por lo que no se acredita una prueba 390×844.

Corrección exclusivamente CSS: en el breakpoint móvil de 700 px ya existente en responsive.css se añaden selectores limitados a `.app:has(.cj-pilot)` para que la regla global tardía no restablezca la cuadrícula ni el posicionamiento sticky del menú oculto; se preservan las clases y eventos de apertura/cierre. Se observó después el piloto a 390 px sin la franja vacía y se abrió/cerró el menú existente al entrar en Novedades. Es una compatibilidad temporal con el breakpoint heredado de navegación, no una declaración de armazón migrado a los breakpoints canónicos.

Se detectó también relleno duplicado entre el section de App y el page-pad del piloto. `src/ui/base.css` deja padding 0 únicamente en el section que contiene directamente `.cj-pilot`; el relleno de tokens de la pantalla permanece. Esta última corrección se compiló y publicó, pero no se pudo repetir su inspección: el control nativo devolvió pantalla negra y `failed to activate captured window`; la reconexión y la alternativa de otra ventana tampoco permitieron continuar. No se hicieron pruebas sobre entornos remotos.

Verificaciones completadas: reproducción visual del defecto a 390 px y 200 %, inspección de la primera corrección móvil, TypeScript/Vite, check:ui-pilot, diff --check y publicación local por HTTP 200, CSS final `index-CxqwCpTA.css`. El zoom se restituyó a 100 % y se cerraron las herramientas antes de perder el control de la ventana.

Pendientes: inspección de la versión final en 390 y 320 px, repetición del zoom al 200 %, recorrido de teclado y foco, detalles Confirmada/Aprobada en móvil y variantes con fotografías. No se cambió lógica, TSX ni datos durante esta validación, ni se aprobaron/descartaron registros. El piloto continúa con validación parcial; no debe declararse cerrado ni completamente conforme.

Lectura de la API local como coord: tres registros disponibles, uno PENDING, uno CONFIRMED y uno APPROVED. Uno declara fotografías; esto no acredita disponibilidad del archivo ni revisión del visor. La variante fotográfica sigue pendiente de inspección.

## Segunda etapa: presentación del detalle

16 noviembre. Nueva hoja `NovedadesDetail.css`, importada por la pantalla y limitada a `.cj-pilot .operational-drawer`. Título 18 px, etiquetas 12 px, campos y valores 14 px, secciones 16 px; colores, espaciados, radios y pesos mediante tokens canónicos. Grupos de campos en una columna y dos desde 768 px cuando las reglas heredadas lo permiten; secciones diferenciadas para evidencias e historial, descripción multilínea y pie estable. Acción destructiva a la izquierda, acciones existentes conservadas. No se modifica ancho ni patrón de superposición del panel: su convergencia al armazón 440/560 y comportamiento del manual continúa fuera de esta etapa autorizada solo para presentación.

Comparación contra HEAD: bloque JSX del detalle, condiciones, eventos y contenido idénticos; OperationalDrawer y PhotoEvidenceGallery idénticos al normalizar finales de línea. Solo se añade la importación CSS para esta etapa. Todos los tokens usados existen en el archivo canónico; ningún `!important` nuevo. TypeScript/Vite y diff --check correctos. Frontend local actualizado, CSS `index-DdIdncsb.css`, HTTP 200.

Revisión en Edge con el Hallazgo sintético local preexistente: apertura, cabecera y campos en dos columnas, descripción completa, estado de evidencias sin fotos, historial, comentario vacío, pie visible al desplazar el cuerpo y cierre con retorno al listado. No se escribió comentario ni se aprobaron, descartaron o guardaron datos. Evidencias con imagen, otras variantes de estado, zoom y anchos móviles pendientes; no se declara regresión funcional completa ni conformidad total del estándar.

Seguimiento solicitado por capturas (16 noviembre): la corrección previa dejaba borde y outline separados y mantenía listas nativas con aspecto diferente. Se reemplaza ese foco por borde azul y sombra contigua, sin separación, tanto en búsqueda principal como en búsqueda de catálogos y disparadores. Tipo/Estado pasan a SearchableSelect con showSearch=false a petición explícita de uniformar también el menú abierto. Las cuatro/seis opciones, orden, values y setters se verifican contra HEAD. El componente compartido añade únicamente showSearch opcional con valor predeterminado true; sus consumidores existentes conservan búsqueda. Este ajuste se aparta de la recomendación de Select nativo para listas cortas y no se declara excepción formal aprobada. Se retiran los wrappers/flechas decorativos anteriores de esos dos filtros.

Compilación y diff --check correctos, frontend local actualizado con CSS `index-DBA2Oow8.css`, HTTP 200. Inspección visual en Edge: se observó el buscador enfocado con una sola línea azul continua y el menú de Tipo abierto con la lista compartida y sin buscador. El usuario interactuó con la ventana durante la revisión; se detuvo la automatización sin cambiar selecciones ni datos. La apertura de Estado y la búsqueda de Ciudad en esta compilación no se verificaron mediante interacción propia; comparten el mismo componente/estilos, pero no se presentan como pruebas realizadas. No hay regresión completa de teclado ni validación móvil.

Corrección de foco y selectores (16 noviembre): buscador con un único contorno exterior mediante focus-within; se retira el outline interior solo en ese input y se mantiene la señal de foco accesible del contenedor. Tipo/Estado conservan sus selects nativos y ahora llevan la misma flecha Lucide decorativa que los combobox, sin interceptar eventos. Se iguala el tamaño/color de flechas y se retira la sombra heredada del combobox abierto. Búsqueda de catálogos con contorno exterior propio. Comparación contra HEAD confirma lógica, opciones, valores y eventos intactos al excluir wrappers, importaciones y clases visuales. TypeScript/Vite y diff --check correctos. CSS compilado `index-BPNb0RMU.css`. No se afirma igualdad de los menús nativos del sistema operativo con las listas de Combobox; el patrón de selección de listas cortas/largas del manual se conserva. Inspección visual de esta corrección pendiente.

16 de noviembre de 2026. Rama: `ui-ux-estandar`. Primera etapa exclusivamente visual; no declara adopción completa del estándar.

## Base incorporada

- `frontend/src/ui/tokens.css`: copia byte a byte del archivo entregado. SHA-256 `0d0e6ed56abfb792cdf2247cb75bcea23a20e2c4f62c865529b139cb6b8e10b9`.
- Inter Variable 5.3.0 como dependencia exacta, empaquetada con Vite en archivos WOFF2 locales, sin CDN.
- `src/ui/base.css`: estilos comunes limitados a `.cj-pilot`, sin reinicio global de la aplicación.
- `scripts/generate-pilot-tokens.mjs`: verifica el hash canónico y genera `src/ui/pilot-tokens.css` con los valores claros, la adaptación de espaciado a 1024 px y movimiento reducido, bajo `.cj-pilot`.
- `npm run check:ui-pilot` comprueba el hash y que la hoja generada corresponde al original; `prebuild` regenera el adaptador antes de compilar.

El archivo canónico no se importa globalmente todavía: sus selectores `:root` y temas afectarían controles de módulos no migrados. El adaptador conserva las declaraciones originales y limita su alcance al piloto; no es una nueva versión del estándar ni reemplaza al archivo canónico. La carga global y los temas quedan para la migración del armazón. No se copió `system.css` de RRFF: su dorado no es el color asignado a Comando. No se modifican logo ni navegación.

## Aplicación en Novedades

Cabecera con escala tipográfica y colores oficiales; tarjetas de KPI de radio 16 con icono de 20 en caja de 36, etiquetas y ayudas de 13, valores adaptables de 18–28 y rejilla que refluye por ancho. Filtros con etiquetas de 13, campos de 14, bordes de control, foco y colores de deshabilitado del estándar. Se mantienen los selectores nativos cortos y SearchableSelect de catálogos existentes. Pestañas con subrayado, acciones primarias/secundarias/limpieza diferenciadas y tabla con cabeceras de 12, celdas de 13 y celda doble 14/12. La tabla conserva desplazamiento interno si el contenido no cabe.

Las clases visuales de las rejillas KPI y filtros se separan de reglas globales heredadas para no requerir nuevos `!important`. Todos los selectores nuevos están limitados al piloto. Las propiedades canónicas no se redefinen manualmente. Los pesos y los colores nuevos de esta etapa salen de tokens.

## Funcionalidad conservada

Comparación automática de `NovedadesExecution.tsx` contra HEAD: después de retirar tres importaciones visuales y revertir tres nombres de clase, el archivo es idéntico. No se modifican hooks, consultas, filtros, opciones, eventos, validaciones, fechas, cálculos de KPI, roles, decisiones, exportación, paginación ni flujos de detalle. No se reemplazaron componentes ni se cambiaron estados del backend. Tampoco se modificaron datos locales.

## Verificación

- Hash canónico y hoja derivada: correctos (`check:ui-pilot`).
- Referencias `var(--cj-*)`: todas existen en el archivo canónico.
- Selectores nuevos acotados y sin `!important` nuevos.
- TypeScript y Vite: correctos; sigue el aviso por tamaño de chunks del proyecto.
- `git diff --check`: sin errores; Git informa normalización LF/CRLF en package.json.
- Salida local en `tmp/uiux-pilot-dist`, copiada únicamente al contenedor frontend `sgi-comando-uat-frontend-1`. Index y CSS comprobados por HTTP; versión final CSS `index-436oH06I.css`.
- Revisión visual parcial mediante Edge en ventana de escritorio: primera compilación con los tres registros sintéticos preexistentes. Se observaron título, KPI reacomodados, pestañas y controles. Se detectó una regla heredada de cinco columnas en filtros y se sustituyó su clase por una rejilla visual aislada; se recompiló y publicó esa corrección.
- La recarga para la inspección final fue bloqueada por el control del navegador al no poder verificar la URL. No se acredita inspección visual de la última corrección ni de la tabla completa, contraste computado, teclado completo, zoom al 200 % ni anchos 1440/390/320. Deben completarse antes de declarar el piloto validado o extenderlo a otros módulos.

## Pendientes de etapas posteriores

No se implementan tema oscuro, menú o cabecera nuevos, rutas, formato centralizado, paneles 440/560, portales, captura/restauración de foco, nueva paginación, calendario ni cambios de sesión. El CSS del piloto no sustituye las pruebas comunes del kit ni acredita nivel B. Las limitaciones heredadas de accesibilidad y responsive que requieren interacción o armazón se revisan por separado.

La compilación local corresponde a la nueva rama base más este piloto; no incorpora los ajustes de la antigua rama `mejoras-ux`. La copia al contenedor se pierde si se recrea desde una imagen anterior: el código de esta rama permite reconstruirla.
