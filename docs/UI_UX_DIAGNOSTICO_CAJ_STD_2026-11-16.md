# Diagnóstico de adopción UI/UX de SGI: Comando

Fecha: 16 de noviembre de 2026. Alcance: revisión de documentos y código del árbol de trabajo actual; no es una certificación de cumplimiento ni una revisión visual de la aplicación en ejecución.

## Referencia vigente y alcance de esta revisión

Por instrucción del usuario, `SGI_COMANDO_REGLAS_UI_UX_v0.1 (1).md` deja de ser la guía para los próximos cambios. Se revisaron `MANUAL_UI_UX.md` (versión 1.0, 15 de noviembre de 2026), el PDF de 45 páginas y el contenido textual del DOCX adjuntos. Se inspeccionaron visualmente las páginas 5 y 16 del PDF, con las referencias de menú y KPI. Coinciden en las reglas principales consultadas; no se hizo una comparación exhaustiva de identidad entre los tres formatos.

El manual remite a `CAJ-STD-UI-001` v1.1 como autoridad superior. El estándar canónico, `tokens.css` original y el `Kit_de_adopcion` no fueron aportados entre estos tres archivos ni se encontraron en las ubicaciones esperadas del proyecto. No reconstruir el archivo de tokens a partir de las tablas: debe copiarse sin cambios y validarse con el hash publicado. El manual menciona que el kit tiene diferencias conocidas y que los tests canónicos están pendientes; revisar sus anexos B y E antes de copiarlo.

Este diagnóstico no adopta formalmente un nivel, no aprueba excepciones, no cambia la identidad asignada ni modifica lógica, permisos o datos. Por usar React y TypeScript, SGI: Comando es candidato a una adopción de nivel B, pendiente de confirmar y registrar.

## Hallazgos medidos

Conteos textuales en `frontend/src`, sobre el árbol de trabajo actual. Incluyen reglas heredadas y duplicadas; no indican cuántos elementos presentan esos estilos en pantalla.

| Indicador | Resultado |
|---|---:|
| Archivos CSS | 41 |
| Bytes de CSS | 858.967 |
| Apariciones de `!important` en CSS | 420 |
| Declaraciones literales `font-size` en px menores de 12 | 1.110 |
| Declaraciones literales `font-weight` mayores de 700 | 300 |
| Inputs nativos `type="date"` | 16 |
| Coincidencias textuales de llamadas `alert/confirm/prompt` | 7 |
| Archivos TS/TSX/CSS con `style={` | 13 |
| Referencias `var(--cj-...)` | 0 |

No existen en sus rutas previstas `src/ui/tokens.css`, `system.css`, `base.css`, `public/theme-init.js`, `tests/ui-tokens.test.mjs` ni `scripts/check-dist.mjs`. `package.json` tiene build, dev y preview; no declara scripts test o lint.

## Matriz de cambios

| Prioridad | Área y evidencia actual | Cambio requerido por el manual | Referencia |
|---|---|---|---|
| P0 | Base visual: `styles.css`, `responsive.css` y CSS por pantalla; variables `--sgi-*` parciales | Incorporar tokens canónicos `--cj-*`, `system.css` y `base.css`; retirar valores repetidos por etapas. Solicitar el acento de SGI al dueño, sin copiar el dorado de RRFF ni asumir que el rojo anterior está aprobado | §2, §4, §15 |
| P0 | `docs/DECISIONS.md`, D-002: sidebar oscuro y acento rojo | Preparar una nueva decisión de adopción, nivel y excepciones; dejar trazabilidad de que D-002 debe revisarse. No borrar decisiones históricas ni declarar cumplimiento ya alcanzado | §2.2–2.3 |
| P1 | `main.tsx` carga styles globales; `index.html` tiene solo root | Empaquetar Inter Variable e importar fuente, tokens, system y base en orden; añadir `color-scheme`, `theme-init.js` antes del primer pintado y `#cj-layers` | §2.2, §4.10, §15 |
| P1 | `Sidebar.tsx`: navegación por botones y estado en App; logo y libro de versiones | Armazón 248/72 px, fondo marino, activo azul con marca interior y aria-current; enlaces reales a rutas. Mantener nombres, jerarquía y visibilidad permitida de Comando. Pie de vertical/ambiente y colapso accesible | §3.1–3.3 |
| P1 | `Header.tsx`: título, contexto, notificaciones y selector UAT separado | Barra de 56 px con migas, ambiente, instancia, fecha operativa y menú de usuario; conservar notificaciones y restringir controles de simulación a UAT. Un solo h1 de página, título de pestaña por ruta y salto al contenido | §3.4–3.6 |
| P1 | No hay arranque ni selector de tema canónicos | Temas Sistema/Claro/Oscuro con tokens, persistencia `cj-theme`, sin parpadeo e impresión clara. Migrar mapas, video y OBSINT con verificación particular, sin invertir sus colores a ciegas | §4.10, §14 |
| P1 | Componentes visuales y variantes locales repetidas | Crear/adoptar el kit en `src/ui`: Button, IconButton, Card, Field, Select, Combobox, StatusBadge, KpiGrid, DataTable, Pagination, SidePanel, Dialog, Tooltip y mensajes | §5, §7, §15 |
| P2 | Tipografía de 14 px aplicada ampliamente, títulos y pesos variables | Escala: cuerpo/campos 14, celdas/etiquetas 13, ayudas/cabeceras/badges 12, secciones 16, paneles 18, página 24, KPI 18–28. Pesos 400/500/600/700. Cifras tabulares; mayúsculas solo donde permite el manual | §4.7 |
| P2 | KPI de Consignas/Novedades/Bitácora forzados a una fila con scroll | Cambiar al KpiGrid auto-fit, mínimo de tarjeta 168 px, radio 16, padding 16 y altura por contenido. Una fila puede conservarse cuando quepa; en móvil deben reacomodarse. No añadir clic de desglose si no existe ese flujo | §5.7, §14 |
| P2 | `SearchableSelect` para listas largas y cortas; teclado parcial y menú dentro del contenedor | Select nativo estilizado para listas cortas (Tipo/Estado); Combobox para catálogos largos, con navegación completa y anuncios. Unificar identidad visual, aunque los controles sean distintos. Fechas con DateInput/Calendar del kit, conservando valor ISO y validaciones | §5.16, §7.4–7.5 |
| P2 | Filtros en acordeón, búsquedas y reglas por pantalla | FilterBar con etiquetas, búsqueda y Limpiar ghost; panel de filtros bajo 1024 px, chips de filtros activos y estado seguro en URL. Preservar dependencias entre campos. No incluir datos personales en URL | §5.11 |
| P2 | Tablas adaptadas con mínimos y columnas propias; apertura con fila y botón Ver | DataTable: cabecera 12 px, celdas 13, doble celda 14/12, cabecera y primera columna fijas, caption y scope, selección/foco accesibles, ancho y scroll interno cuando haga falta. Mantener todos los datos y acciones | §5.9 |
| P2 | `TablePagination.tsx`: PAGE_SIZE=10, anterior/siguiente, visible incluso con una página | Selector 20/50/100, rango anunciado, números y página actual, ocultar control con una página. Revisar paginación de servidor para listas mayores de 200 posibles | §5.10 |
| P2 | `OperationalDrawer.tsx`, paneles por pantalla y CSS de detalle de hasta 800 px; cierre por fondo y Escape local | SidePanel de 440/560, bajo la barra; desde 1280 empuja contenido, por debajo modal. Portales, foco inicial/retorno, trampa e inert cuando corresponda, Escape por capas. Separar confirmaciones de alto impacto en Dialog | §5.13–5.14 |
| P2 | Colores de estados y acciones repartidos en CSS | Catálogo de estados de Comando mapeado a tonos semánticos comunes, con texto e icono donde corresponde. No trasladar estados financieros ni cambiar estados operativos/backend por su parecido visual | §5.4, anexo A |
| P2 | Formateadores Intl/toFixed distribuidos; fuentes externas mostradas de formas distintas | Centralizar formatos en `lib/format.ts` según contexto CORE; distinguir fecha civil de instante. Mostrar procedencia y frescura con metadatos reales entregados por backend, sin inventarlos | §5.5, §8 |
| P3 | `exportCsv.ts`: UTF-16LE, coma y `sep=,` | Planificar migración a UTF-8 BOM, separador punto y coma, CRLF y reglas de formato; revisar auditoría y aviso del archivo generado. Es un cambio de contrato de salida, no solo de CSS | §5.9 |
| P3 | `package.json`, Vite y Nginx no integran comprobaciones de la guía | Añadir pruebas de kit, estructura, tokens, teclado/accesibilidad, ESLint y check-dist; revisar carga por módulo y tamaño del armazón. Alinear dependencias mediante el kit validado, sin actualizar versiones indiscriminadamente | §15 |

## Correcciones respecto a los últimos ajustes

1. Conservar la mejora de legibilidad, las dependencias de filtros y las comprobaciones de valores/setters; migrar su presentación al kit en lugar de descartarlas globalmente.
2. Los 14 px no se aplican a todo: celdas normales y etiquetas pasan a la escala específica de 13 px; ayudas y badges siguen en 12 px.
3. La fila única de KPI fue una preferencia anterior; el nuevo manual propone reflujo automático. Si se quiere conservarla incluso en móvil, tratar esa discrepancia de forma explícita, sin marcarla como conforme.
4. Tipo/Estado de listas cortas deben volver a Select nativo con estilo común; el aspecto consistente no obliga a usar Combobox para todas las listas.
5. Los radios de 8 px siguen siendo válidos en campos y botones. Tarjetas y tablas usan 16; menús 12. El nuevo azul de acción es #1a62cf, siempre mediante tokens.
6. El ajuste de Tipo en una línea y de columnas al ancho puede conservarse donde resulte compatible con el kit. El manual permite scroll interno de tablas en ventanas estrechas; no obliga a comprimir todo a cualquier ancho.
7. El detalle común reciente tiene título de 20 px y ancho de hasta 800: debe converger a título de 18 y tamaños 440/560 del nuevo patrón, con su comportamiento correspondiente.

## Cambios que requieren implementación funcional separada

Mantener la restricción previa de no cambiar reglas de negocio. Varias exigencias del manual sí cambian interacción y no deben presentarse como CSS:

- Navegación por URL, historial, foco al navegar y persistencia de filtros segura.
- Teclado completo de selects/combobox, pestañas y menús; cambio de disabled a aria-disabled con bloqueo real del evento.
- Tamaño de página 20/50/100 y consulta paginada al servidor cuando corresponda.
- Panel que empuja contenido, orden de Escape, trampa de foco y protección de cambios sin guardar.
- Calendario del kit y sus interacciones, conservando fechas y validaciones actuales.
- Sesión, advertencia de vencimiento e integración IDENT; revisar sin debilitar autenticación ni alterar permisos.
- CSV y auditoría de exportaciones; procedencia y frescura solo si hay metadatos suficientes.
- CSP y cabeceras de seguridad: adaptar a APIs, MinIO, mapas, blobs y video reales. No copiar una CSP connect-src self que corte servicios legítimos.

Estos puntos necesitan una fase propia, pruebas de regresión y definición explícita del alcance. Este diagnóstico no los implementa ni autoriza cambios externos.

## Orden de ejecución recomendado

1. Obtener estándar v1.1, tokens canónicos, kit y asignación de identidad. Comparar sus anexos y registrar adopción candidata sin declarar cumplimiento completo.
2. Crear la base compartida y el armazón, tema y capas. Conservar la navegación operacional y sus permisos mientras se migra.
3. Migrar una pantalla piloto: Novedades, porque ya tiene listado, filtros y detalle y permite validar el conjunto de componentes. Mantener la semántica de sus estados y acciones.
4. Comprobar en claro/oscuro a 1440, 390 y 320 px, zoom 200 %, teclado, foco, contraste, carga/vacío/error, filtros, detalle y exportación. Añadir pruebas automatizadas junto al componente, no solo compilar.
5. Extender a Consignas, Bitácora y Supervisiones usando el mismo kit; después a Dashboard, Compañías, Servicios, Territorio y Coordinación.
6. Revisar Asignaciones, Consola/OBSINT y planos como etapas específicas por su densidad, virtualización, drag-and-drop, evidencias, mapas y video. No forzar reglas de una lista simple sobre una matriz operacional sin validación.

## Entregable y límites

Se entrega este diagnóstico. No se modificó ni desplegó la aplicación en esta revisión, no se alteraron datos de prueba y no se ejecutó una nueva regresión funcional. Los conteos son de código; las observaciones sobre interfaz se basan en documentos, capturas recibidas y estructuras leídas. Quedan pendientes la inspección visual de la aplicación contra la nueva guía y el paquete canónico para verificar conformidad completa.
