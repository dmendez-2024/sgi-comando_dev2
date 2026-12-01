# Pendientes de adopción de CAJ-STD-UI-001 en SGI: Comando

| Campo | Valor |
|---|---|
| Fecha | 24 de noviembre de 2026 |
| Referencia | `MANUAL_UI_UX.md` 1.0 (15 nov 2026) y `CAJ-STD-UI-001` v1.1, entrega `06_UI_UX` |
| Código revisado | `frontend/` en la rama `ui-ux-estandar` (árbol de trabajo del 23 nov 2026, con cambios sin confirmar). Cifras actualizadas el 26 nov 2026 (§6) |
| Método | Lectura del código y conteos textuales en `frontend/src`. No es una revisión visual ni una certificación de cumplimiento |

Este documento resume lo que ya está aplicado, lo que está a medias y lo que falta, con los archivos afectados. Complementa a `UI_UX_DIAGNOSTICO_CAJ_STD_2026-11-16.md` y a los informes `UI_UX_*` de cada bloque.

## 1. Ya aplicado

| Punto del manual | Evidencia |
|---|---|
| §2.2 paso 3: `tokens.css` canónico sin cambios | `src/ui/tokens.css`, SHA-256 `0d0e6ed5…10b9`, verificado por `scripts/generate-pilot-tokens.mjs` en `prebuild` |
| §2.2 paso 5: fuente y hojas | `@fontsource-variable/inter` 5.3.0; `ui/base.css` importa `tokens.css` |
| §2.2 paso 6: `index.html` | `lang="es"`, `color-scheme`, `theme-init.js` en `<head>`, `#root` y después `#cj-layers`, título «SGI: Comando» |
| §4.10 y §14: tema | Sistema / Claro / Oscuro en el menú de usuario (`ui/ThemeSelect.tsx`), guardado en `cj-theme` |
| §3.1 y §3.6: rutas, título y foco | `app/routes.ts`, `app/useAppNavigation.ts`: URL por módulo, historial, recarga, título «<página> · SGI: Comando», foco al `h1` (`#cj-page-title`) |
| §3.6: enlace de salto | «Saltar al contenido» hacia `#contenido` |
| §3.3: menú lateral | Enlaces con `aria-current`, 248 / 72 px con tokens, colapso guardado, menú móvil con `inert` y trampa de foco, grupos compactos en popover por portal |
| §3.4: menú de usuario e identidad | `components/UserMenu.tsx` (popover con rol, sesión, Tema, Cerrar sesión); inicio con IDENT (PKCE); chip «UAT» |
| §3.4: migas | `components/Breadcrumbs.tsx` |
| §5.10: paginación | `components/TablePagination.tsx` (20 / 50 / 100) en 10 pantallas |
| §5.14: diálogos | `ui/DialogSurface.tsx` (foco inicial, `inert`, Tab circular, Escape, retorno) en 12 pantallas; `ui/ConfirmDialog.tsx` con `useConfirm` |
| §7.5: selección | `components/SearchableSelect.tsx` con teclado completo y `ui/Select.tsx` nativo para listas cortas (25 usos) |
| §7: selección de fechas | `DateInput` en Bitácora, Configuración de Consignas, Supervisiones, Consola, Auditoría, Listas de Acceso, Comunicación, Ejecución de Consignas, Novedades, Reportería Operacional y Reportes OBSINT. El calendario permite elegir el mes y escribir el año. |
| §3.9: cambios sin guardar | `ui/useUnsavedChanges.tsx` en Novedades y Configuración de Consignas |
| §4: CSS de pantallas con tokens | Sin colores literales en `pages/` de Asignaciones, Bitácora, Compañías, Consignas, Consola, Coordinación, Dashboard, Servicios, Territorio, Supervisiones, Requerimientos, Reportería, Secelec y en `ui/*.css` |
| §16: pruebas | 6 suites de navegador (`tests/ui-*.browser.mjs`): foco, selección, paginación, menú, navegación y diálogos |

### R1. Superficies de color de Comando

Las cinco variables de superficie de `ui/base.css` usan ahora el prefijo local `--sgi-`. Se actualizaron sus referencias y se conservaron las mezclas de color y el archivo canónico `tokens.css`.

## 2. Aplicado a medias

| Punto | Estado | Qué falta |
|---|---|---|
| §5 Kit | Hay piezas propias | Faltan `Button`, `IconButton`, `StatusBadge` (hay CSS, no componente), `Card`, `KpiCard`/`KpiGrid`, `Tabs`, `FilterBar`, `Tooltip`, `EmptyState`, `Skeleton`, `Notice`/`ErrorNotice`, `SupportCode`, `MoneyInput`, `QueryState`, `LiveAnnouncer`. Ya hay componentes de tabla, panel lateral y fecha. |
| §4 CSS heredado | `styles.css` (640 KB) se sigue cargando entero | Al 26 nov, fuera de `tokens.css`: 5.103 colores hex (4.294 en `styles.css`), 218 `rgb()`/`hsl()`, 166 `!important`, 1.128 `font-size` < 12 px, 218 pesos 800/900, 193 `@media (max-width)`, 51 `uppercase`. También en `obsint/*.css`, `pages/Communication.css`, `pages/operational-reports.css`, `assignments/modals/AssignmentReasonDialog.css`, `components/Notifications.css`, `components/PatrolPlan.css`, `responsive.css` |
| §4.9 Puntos de quiebre | El armazón usa 768 / 1024 / 1280 | Unas 150 reglas con `max-width` y valores no permitidos (900, 760, 700, 1100, 560, 1500…) |
| §3.4 Barra superior | Migas, notificaciones, menú de usuario, chip UAT | Chip de instancia (`code` de la Instancia PE) y fecha de operación del servidor |
| §3.3 Pie del menú | Muestra el libro de versiones «FROZEN» | «<vertical> · <ambiente>» |
| §3.9 Cambios sin guardar | Novedades y Consignas | Resto de editores (Servicios, Bitácora, Patrullas, Nexus, Documentación, Asignaciones…) |

## 3. Pendiente

### 3.1 Adopción formal (§2.2 pasos 1, 2 y 4)

- Registrar en `docs/DECISIONS.md`: «Adopta CAJ-STD-UI-001 v1.1, nivel B; excepciones: ninguna aprobada a la fecha.» y dejar constancia de que la D-002 (acento rojo) queda reemplazada.
- Pedir al dueño del estándar el color de identidad de SGI: Comando y crear `src/ui/system.css` con solo `--cj-system-accent`, cargado después de `tokens.css`.

### 3.2 Reglas de código (§15.2)

| # | Pendiente | Archivos |
|---|---|---|
| R3 | Tiempos de JS con número literal (falta `ui/timing.ts`) y `style={{}}` con literales | 6 `setTimeout`/`setInterval`; 4 objetos `style` con `px` o color |
| R7 | Controles nativos fuera de `ui/` y nombres accesibles | 196 `<input>`/`<select>`/`<textarea>` fuera de `ui/`; 1 `<img>` sin `alt`. (`<button>` sin `type`: 0) |
| R8 | Glifos como íconos y `<svg>` fuera de `ui/` | «!» como ícono en `components/Notifications.tsx:107`; 3 archivos con `<svg>` fuera de `ui/`. Las flechas restantes están en frases, tooltips de atajos, comentarios y simuladores |
| R10 | Migración parcial a `lib/format.ts` | Supervisiones, Bitácora global, Consola y Auditoría comparten el formato de fechas y horas. Consola conserva la fecha operativa de Guayaquil para sus filtros. Dashboard y Servicios usan los formateadores compartidos para sus indicadores numéricos, con la precisión de cada indicador. Al 26 nov: 7 pantallas importan `lib/format.ts` y quedan 85 usos de `Intl` / `toFixed` / `toLocale*` fuera de él. `format.ts` fija `es-EC`: debe leer el formato del contexto de la instancia (§8) |
| — | Tests de reglas | Hechos el 26 nov (§10) con línea base de excepciones |

### 3.3 Formularios y datos (§7, §8)

- `DataTable` se usa en los listados y tablas de detalle de consulta, incluidas Consola, Novedades, Consignas, Reportería y las configuraciones. El calendario, el selector de destinatarios de Comunicación y la matriz de Asignaciones conservan sus controles específicos. Queda revisar la paginación de servidor en las listas que todavía cargan todos los resultados.
- Paneles de detalle como modal (`OperationalDrawer`, `nov-modal`) → `SidePanel` de 440 / 560 px bajo la barra, que empuja el contenido desde 1280 px. Al 26 nov, `SidePanel` está en Bitácora global, Consola y Supervisiones; `OperationalDrawer` / `nov-modal` siguen en Auditoría, Novedades, Ejecución de Consignas, `SanctionReviewPanel` y `VisintExceptionReview`.
- Orden de columnas: `aria-sort` en un solo lugar.
- Sin aviso de sesión que vence (`SessionExpiry`, §3.8).

### 3.4 Lenguaje (§9)

- Nombres de sistemas: «SIC: COM» / «SIC:COM» en `Services.tsx` 11, `BitacoraConfig.tsx` 5, `PatrolConfig.tsx` 4, `SecurityComponents.tsx` 4, `ConsignasConfig.tsx` 3, `obsint/obsintApi.ts` 3, `secelec/secelecApi.ts` 2, `ObsintConfig.tsx` 1, `assignments/hooks/useSpreadsheet.ts` 1 → «SIC: Comercial». «SIC: RRHH» en `PersonnelPanel.tsx`, `EmployeeModal.tsx` → «SIC: Recursos Humanos». «SIC DHO» en `AuditPage.tsx`. «SGI Comando» en `IncidentNotificationPanel.tsx`, `Communication.tsx`, `NovedadesExecution.tsx`, `OperationPage.tsx` → «SGI: Comando». Antes de cambiar, confirmar que el texto es visible y no un valor que viaja al backend.
- Tuteo → usted: `Services.tsx` 10, `AgentSimulator.tsx` 5, `Communication.tsx` 4, `AccessControlLists.tsx` 3, `ObsintTaskPanel.tsx` 3, `TransferModal.tsx` 2 y otros 9 archivos con 1.
- `error.message` / `e.body` mostrado en crudo → mensajes con los patrones de §9.2 y código de soporte (`lib/errors.ts`). Al 26 nov quedan: `main.tsx`, `App.tsx` (CORE), `Companies.tsx`, `Territory.tsx`, `Supervisiones.tsx`, `Services.tsx` (GPS), `components/ProtocolLibraryModal.tsx`, `IncidentNotificationPanel.tsx`.
- Pie del menú: sigue la lista de versiones «FROZEN»; debe ser «<vertical> · <ambiente>».

### 3.5 Seguridad y entrega (§13, §15.3, §15.5)

- `nginx.conf` sin CSP ni cabeceras; adaptar `Kit_de_adopcion/frontend/nginx/rrff-site.conf` a las APIs, MinIO, mapas y video reales de Comando.
- `scripts/check-dist.mjs` en el build: hecho el 26 nov (§12).
- `localStorage` / `sessionStorage` guardan, además de preferencias, `sgi-uat-user`, estado OAuth y ruta de retorno: revisar contra §13.5 (el estado OAuth es de un solo uso y puede quedar documentado).
- Dependencias con versión distinta a §15.5: React 19.2.0 (19.2.9), TypeScript 5.9.3 (6.0.3), `lucide-react` 1.47.0 (1.65.0); faltan `react-router` y `@tanstack/react-query` si se copia el armazón del kit.

## 4. Orden de trabajo propuesto

| Fase | Contenido | Depende de |
|---|---|---|
| 1. Correcciones directas | R6 `confirm()`, R7 `type` en botones, R8 glifos, R1 tokens nuevos, nombres de sistemas, tuteo, pie del menú, `<caption>` en tablas | Nada externo |
| 2. Piezas del kit | `lib/format.ts`, `DateInput`, `StatusBadge`, `Notice`/`ErrorNotice`/`SupportCode`, `EmptyState`, tests `ui-tokens` y `ui-structure` | Copiar del `Kit_de_adopcion` |
| 3. Migración de pantallas | `SidePanel`, `KpiGrid`, `FilterBar`; retirar `styles.css` por módulo; puntos de quiebre | Fase 2 |
| 4. Decisiones y plataforma | Color de identidad y `system.css`, registro en DECISIONS, chip de instancia y fecha de operación, `SessionExpiry`, CSP y `check-dist`, versiones de dependencias | Dueño del estándar, CORE, IDENT, infraestructura |

## 5. Avance del 24 de noviembre de 2026 (fase 1, primer lote)

Cambios de presentación y texto. No se modifican consultas, permisos, validaciones, datos enviados ni reglas de negocio.

| Punto | Resultado | Detalle |
|---|---|---|
| R6 `confirm()` nativo | Hecho: 0 restantes | `ObsintConfig.tsx` (eliminar tarea, volver a versión, inactivar OBSINT) y `SecurityComponents.tsx` (eliminar componente) usan `useConfirm` / `ConfirmDialog`. Eliminar e Inactivar con tono de peligro (foco inicial en «Cancelar») |
| R7 `<button>` sin `type` | Hecho: 325 botones en 41 archivos, 0 restantes | Todos reciben `type="button"`. Ninguno estaba dentro de un `<form>` (verificado también en los componentes hijos de los 4 formularios), por lo que ningún envío cambia |
| Nombres de sistemas (§2.1, §5.5) | Hecho en textos visibles y comentarios | «SIC: COM» / «SIC:COM» → «SIC: Comercial»; «SIC: RRHH LOCAL · read-only» → «SIC: Recursos Humanos (local) · solo lectura»; «SGI Comando» → «SGI: Comando». **Queda** «RRHH (SIC DHO)» en `AuditPage.tsx`: confirmar el nombre que CORE publica para `SIC_DHO` |
| Trato de usted (§9.1) | Hecho: 78 frases en 29 archivos | Mensajes, ayudas, marcadores de posición y errores. **Fuera de alcance**: `AgentSimulator.tsx` y `AgentReliefSim.tsx`, que reproducen la app del agente |
| R8 Glifos como íconos | Hecho en los usos como ícono | `ObsintCommPanel` (● → `Circle`), `ObsintReports` (‹ › → `ChevronLeft`/`ChevronRight`), `MatrixTopBar` (↶ ↷ → `Undo2`/`Redo2`), `PersonnelPanel` (↑ ↓ ↕ → `ArrowUp`/`ArrowDown`/`ArrowUpDown`), `CompatibilityModal` (✓ ! → `Check`/`TriangleAlert`), `Dashboard` («Ver todos →» → `ArrowRight`). **Quedan**: flechas dentro de frases («Servicios → Consignas», «Estado A → Estado B», «Consola › Sanciones»), atajos en tooltips («Anterior (←)»), comentarios y los dos simuladores |
| Tablas sin `<caption>` (§5.9) | Hecho: 32 de 32 | `<caption className="sr-only">` con el nombre de cada tabla |

Verificación (copia del frontend en Linux, con Google Chrome headless):

- `npm run build` completo (tokens canónicos, `tsc -b`, `vite build`): correcto.
- Pruebas unitarias `routes`, `pagination`, `recipientSelection`, `communicationApi`: 21 de 21.
- Pruebas de navegador del equipo con Vite en 5174: `test:ui-navigation` 13/13, `test:ui-dialogs` 4/4, `test:ui-focus` 6/6, `test:ui-sidebar` 11/11, `test:ui-selection` 7/7, `test:ui-pagination` 9/9.
- Recorrido de 17 rutas con API simulada, comparando con el último commit: 0 botones sin `type` (antes 52 en pantalla), 0 tablas sin `<caption>` (antes 9 en pantalla), sin textos con «SIC: COM» ni tuteo; panel de notificaciones vacío: «No tiene notificaciones sin leer.». Territorio, Compañías, Supervisiones, Comunicación y Reportería lanzan el mismo error en ambas versiones por la forma de los datos simulados; no es una regresión.
- No cubierto por pruebas automáticas (requieren datos reales): diálogos de confirmación de OBSINT y Componentes de Seguridad, íconos de Asignaciones (Deshacer/Rehacer, orden, compatibilidad) y «Ver todos» del Dashboard.

## 6. Verificación del 26 de noviembre de 2026

Conteos sobre `frontend/src` con los cambios sin confirmar (48 archivos). Son búsquedas de texto: pueden incluir falsos positivos y no reemplazan la revisión visual.

### 6.1 Confirmado como hecho

| Punto | Resultado |
|---|---|
| `tokens.css` | SHA-256 `0d0e6ed5…10b9` (v1.1) |
| Propiedades `--cj-*` nuevas | 0. Solo `ui/SidebarPopup.css` redefine `--cj-focus` como `--cj-nav-focus`, permitido por §3.3 |
| R6 `confirm()` / `alert()` / `prompt()` nativos | 0 |
| R7 `<button>` sin `type` | 0 |
| Fechas nativas `type="date"` | 0; `DateInput` en 11 pantallas |
| `DataTable` | 22 archivos; 1 `<table>` propia fuera de `ui/` |
| Nombres de sistemas | Solo queda «RRHH (SIC DHO)» en `AuditPage.tsx` (confirmar con CORE) |
| Trato de usted | Sin tuteo en textos visibles (los simuladores del agente quedan fuera de alcance) |

### 6.2 Sigue pendiente

| Punto | Estado |
|---|---|
| §2.2 pasos 1, 2 y 4 | Sin `src/ui/system.css`; `docs/DECISIONS.md` no registra la adopción |
| §3.3 Menú | Pie «FROZEN» en lugar de «<vertical> · <ambiente>» |
| §3.4 Barra superior | Solo chip «UAT»; faltan instancia y fecha de operación |
| §3.8 | Sin `SessionExpiry` |
| §5 Kit | No existen `Button`, `IconButton`, `StatusBadge` (componente), `Card`, `KpiCard`/`KpiGrid`, `Tabs`, `FilterBar`, `Tooltip`, `EmptyState`, `Skeleton`, `Notice`/`ErrorNotice`, `SupportCode`, `ProvenanceChip`, `MoneyInput`, `QueryState`, `LiveAnnouncer` |
| §5.13 | Ver §3.3: `OperationalDrawer` en 5 pantallas |
| §13 | `nginx.conf` sin CSP ni cabeceras; `localStorage`/`sessionStorage` con `sgi-uat-user`, `sgi_oauth_state`, `sgi_pkce_verifier`, `sgi_return_to`, `sgi_return_navigation`, `sgi-heard-panics-v2` |
| §15.3 | Sin `eslint.config.js`, `tests/ui-tokens.test.mjs`, `tests/ui-structure.test.mjs`, `ui-exceptions.json`, script `npm test` ni `scripts/check-dist.mjs` |
| §15.5 | React 19.2.0, TypeScript 5.9.3, `lucide-react` 1.47.0 |

### 6.3 Siguiente paso recomendado

Fase 1, segundo lote (sin dependencias externas):

1. ~~Reemplazar los 3 modales de confirmación propios~~ Hecho el 26 nov (§7).
2. Pie del menú «<vertical> · <ambiente>» (falta el código de vertical de SGI: Comando).
3. «RRHH (SIC DHO)», el «!» de `Notifications.tsx`, la `<img>` sin `alt`.
4. Crear `ui/timing.ts` con los tiempos con nombre (§15.4) y usarlo en los 6 `setTimeout`.
5. Mensajes de error en crudo → patrón §9.2.

Después, fase 2: `eslint.config.js` con `no-alert` y los tests `ui-tokens` / `ui-structure` del kit, para que lo corregido no vuelva.

## 7. Avance del 26 de noviembre de 2026 (fase 1, segundo lote)

### 7.1 Confirmaciones con el diálogo del estándar (§5.14)

| Archivo | Cambio |
|---|---|
| `ui/ConfirmDialog.tsx` | Nuevas props opcionales `busy`, `busyLabel` («Procesando…» por defecto) y `error`. Mientras `busy`, los dos botones quedan `aria-disabled` (siguen enfocables), el de confirmar muestra el gerundio y Escape, «Cancelar» y el clic fuera no cierran. Si la acción falla, el error se ve dentro del diálogo con `FeedbackNotice` (`role="alert"`) y se puede reintentar. `useConfirm` no cambia |
| `pages/BitacoraConfig.tsx` | Sin modal propio. Usa `ConfirmDialog` del kit para eliminar acreditación, eliminar campo y activar / inactivar el Protocolo en un Puesto |
| `pages/ConsignasConfig.tsx` | Igual, para eliminar consigna y eliminar evidencia |
| `pages/PatrolConfig.tsx` | Igual, para activar / inactivar el Protocolo, eliminar patrulla, cambiar a Patrulla Abierta y eliminar Hito |
| `styles.css`, `responsive.css` | Se retiraron las 11 reglas `.sgi-confirm-*` y sus 4 selectores en `responsive.css`, que quedaron sin uso |

- Títulos como pregunta (§5.14): «¿Eliminar la acreditación?», «¿Activar el Protocolo en este Puesto?», «¿Eliminar la patrulla PAT-…?», etc. En activar, el cuerpo ya no repite «¿Desea guardar este cambio?».
- Tono: «danger» sigue en peligro (foco inicial en «Cancelar»); el antiguo «warning» pasa a primario, porque el kit solo tiene primario y peligro.
- Antes, si la acción fallaba, el error se escribía en la página, detrás del modal. Ahora aparece en el diálogo.
- No cambian las llamadas a la API ni las reglas de cada acción: cada confirmación sigue ejecutando su misma función `run`.

Verificación: `tsc --noEmit` sin errores y `npm run build` completo (copia del frontend en Linux). No se ejecutaron las pruebas de navegador (`test:ui-dialogs`) porque el entorno no tiene Chrome.

### 7.2 Tarjetas de Bitácora y Patrullas iguales a las de Consignas

Las tres pantallas de configuración del Punto comparten las tarjetas «Unidades del Punto», «Protocolos del Punto» y el detalle del Protocolo. Consignas tenía reglas y marcado propios que las otras dos no tenían.

| Dónde | Cambio |
|---|---|
| `BitacoraConfig.tsx`, `PatrolConfig.tsx` | «Puestos del Punto» → «Unidades del Punto» (título, subtítulo, buscador y nombre accesible del botón de contraer). Buscador «Buscar protocolo por código o nombre…» en «Protocolos del Punto» (filtra la lista que ya se mostraba, sin cambiar el orden ni la regla de aplicación); vacío «No hay Protocolos para este criterio.». Íconos de acciones de 14 px. Subtítulo del detalle como nota secundaria. Franja de versión también en borrador: «Borrador editable. Al publicar, la versión queda inmutable.». Íconos del estado vacío de 30 px |
| `BitacoraConfig.tsx` | Tabla de Protocolos con 4 columnas como Consignas: «Objeto» pasa a la línea secundaria de «Protocolo» y la columna «Acredit.» se lee «Acreditaciones» en el lector de pantalla (el texto completo no cabe en el ancho de la columna) |
| `ui/ConfigurationPages.css` | Las 12 reglas de tarjetas y tabla que solo valían para `.consignas-config-page` (alto de cabeceras, separación del detalle, anchos de columna, tabla fija, encabezados en una línea) pasan a `.bitacora-config-page`, que llevan las tres pantallas |
| `styles.css` | Se retiraron las reglas propias de Patrullas que la hacían distinta (texto de 9–11 px en la lista de unidades y el buscador, columnas de 74 / 96 px, estado y notas centrados). Las reglas de Consignas para la nota del detalle, el ajuste de botones y el panel contraído pasan a las tres |

Verificación: `npm run build` completo y revisión visual en Chrome (Punto QA 1, Docker reconstruido) de Bitácora y Patrullas frente a Consignas.

### 7.3 Consola: detalle de Incumplimientos con fondo, como Novedades

| Archivo | Cambio |
|---|---|
| `pages/ConsolaMonitor.tsx` | El `SidePanel` del detalle («Ver» en Incumplimientos y los demás casos que usan el panel compartido) se abre con `mode="modal"`: fondo `--cj-overlay` sobre toda la ventana, trampa de foco y página `inert`, igual que el detalle de Novedades. Antes, desde 1280 px, empujaba el contenido sin fondo |
| `pages/ConsolaMonitor.css` | Dentro del panel (440 px), la lista de datos va en una columna (etiqueta / valor). Las dos columnas del modal de 720 px partían los valores letra por letra |

Decisión de producto: §5.13 del manual pide que, desde 1280 px, el panel empuje el contenido y no sea modal. Se eligió el modo modal para que Consola se comporte como Novedades. Bitácora global y Supervisiones siguen con el panel no modal.

Verificación: `npm run build` completo y vista previa en Chrome (Consola, Incumplimientos, «Ver»).

### 7.4 Consola: un solo panel lateral para todos los casos (§5.13)

| Archivo | Cambio |
|---|---|
| `ui/SidePanel.tsx`, `ui/SidePanel.css` | Nueva prop `size`: `md` 440 px (por defecto) y `lg` 560 px (`--cj-drawer-lg`). En modo no modal, `data-drawer` toma el tamaño. Botones del pie con ícono y texto en una fila |
| `pages/ConsolaMonitor.tsx` | Incidentes, pánicos y excepciones VISINT dejan `OperationalDrawer` (760 px) y usan el mismo `SidePanel` modal que Incumplimientos: 440 px, y 560 px para VISINT (dos galerías y comentario de revisión). Se conservan sus acciones en el pie: «Editar incidente», «Descartar» / «Confirmar no cumple», «Abrir incidente» / «Generar sanción», «Notificar incidente». El foco vuelve a la fila al cerrar en todos los casos |

Queda `OperationalDrawer` en Auditoría, Novedades, Ejecución de Consignas, `SanctionReviewPanel` y `VisintExceptionReview`.

## 8. Criterio de alcance (26 nov 2026)

Solo se aplica lo que `MANUAL_UI_UX.md` y `CAJ-STD-UI-001` v1.1 piden de forma explícita. Los textos que ya define el proyecto (nombres de menú, títulos, etiquetas) no se cambian por preferencia de redacción. Por eso el ítem «Dashboard» se mantiene: el estándar deja los nombres a cada sistema (STD §2.3) y no lo exige.

## 9. Avance del 26 de noviembre de 2026 (fase 1, tercer lote)

| Punto | Resultado |
|---|---|
| §15.2 regla 3 y §15.4: tiempos con nombre | Nuevo `ui/timing.ts`: los 12 tiempos del kit y 24 propios de SGI: Comando, con los **mismos valores** que tenía cada pantalla. 37 `setTimeout` / `setInterval` en 23 archivos usan ahora una constante; no queda ninguno con número literal (salvo `0`, que el estándar admite). Siguen como constantes locales `RETRY_MS` (`liveStream.ts`), `SETTLE_TIMEOUT_MS` (`ObsintCameraGrid.tsx`) y `RENEW_BEFORE_MS` / `RENEW_TIMEOUT_MS` (`identAuth.ts`) |
| §5.21: glifos como íconos | El «!» de «Notificaciones no disponibles» (`components/Notifications.tsx`) es ahora el ícono `AlertTriangle` de 14 px; su fondo usa `--cj-warning-solid` y `--cj-text-on-primary` en lugar de `#bd7410` / `white` |
| §15.2 regla 7: `<img>` sin `alt` | Sin pendientes: la búsqueda anterior contaba un comentario (`ObsintTaskPanel.tsx`) |

Verificación: `npm run build` completo. Sin cambios de comportamiento: solo nombres para los tiempos y el ícono.

### 9.1 Corrección: el detalle de Consola se volvía a abrir solo

Al llegar a Consola desde Dashboard («Atención requerida») o desde una notificación, el caso queda en el contexto de la ruta (`attentionCase`). El efecto que lo abría dependía de la lista `scoped`, que se recalcula en cada actualización (alarmas de Pánico cada 15 s). Por eso el detalle se volvía a abrir después de cerrarlo. Ahora se abre una sola vez por caso (`ConsolaMonitor.tsx`). `ConsignasExecution.tsx` tenía el mismo patrón y se corrigió igual. Error previo a esta adopción; se notaba más con el panel modal.

### 9.2 Sanciones (Consola y Novedades) en `SidePanel` (§5.13, §6.7)

| Archivo | Cambio |
|---|---|
| `components/SanctionReviewPanel.tsx` | El detalle «Ver» deja `OperationalDrawer` (720 px) y usa `SidePanel` modal `lg` (560 px), porque incluye el formulario «Comentario de revisión». Pie: «Rechazar» (peligro, a la izquierda), «Cerrar» y «Aprobar» (primario). No se cierra mientras se procesa la decisión. Contenido en `.nov-detail-stack` para conservar la separación entre bloques |
| `ui/SidePanel.css` | Estilo `cj-side-panel__danger` (a la izquierda, `--cj-danger-fill`) y botones deshabilitados del pie |
| `ui/OperationalDetail.css` | 18 reglas de contenido (texto de solo lectura, historial, avisos de estado, coordenadas, contador) también dentro de `.cj-side-panel`; regla `.nov-detail-stack` |

Verificación: `npm run build` y revisión en Chrome con `npm run dev` (5174). No había sanciones en la base local: se simuló una respuesta de la API solo en la pestaña (sin escribir en el backend) para ver el panel con perfil Presidente (solo «Cerrar») y Asistente de Operaciones («Rechazar» / «Cerrar» / «Aprobar», y el error al aprobar dentro del panel).

### 9.3 Novedades: detalle en `SidePanel` (§5.13, §6.7)

| Archivo | Cambio |
|---|---|
| `pages/NovedadesExecution.tsx` | El detalle de una novedad deja `OperationalDrawer` (720 px) y usa `SidePanel` modal `lg` (560 px): tiene campos editables y «Comentario de revisión». Pie: «Descartar» (peligro, a la izquierda), «Cerrar» y «Aprobar» (primario). «Cerrar», Escape y el clic fuera siguen pasando por `requestClose`, que pregunta «¿Descartar los cambios?» si hay cambios. No se cierra mientras se procesa la decisión |

Verificación: `npm run build` y revisión en Chrome con `npm run dev` (5174), simulando una novedad pendiente solo en la pestaña (sin escribir en el backend), perfil Asistente de Operaciones: 560 px, fondo, pie con las tres acciones, contenido sin desbordes y diálogo de descarte encima del panel. (El foco vuelve al botón «Ver» al cerrar; en esta prueba no se vio porque el panel se abrió con un clic simulado por script, que no enfoca el botón.)

Ejecución de Consignas usa su propio inspector (`cns-inspector`), que también conviene revisar contra §5.13.

### 9.4 Auditoría: detalle en `SidePanel` (§5.13)

| Archivo | Cambio |
|---|---|
| `pages/AuditPage.tsx` | El detalle de un evento deja `OperationalDrawer` y usa `SidePanel` modal `md` (440 px): es de solo consulta. Pie: «Cerrar» |
| `ui/OperationalDetail.css` | En el panel `md`, los pares etiqueta / valor (`.nov-edit-grid.two` / `.three`) van en una columna: en dos columnas los valores largos se cortaban |

Verificación: `npm run build` y revisión en Chrome (5174) con datos reales (26 eventos): 440 px, fondo, valores completos, Escape cierra y el foco vuelve al botón «Ver evento …» de la fila.

Con esto `components/OperationalDrawer.tsx` ya no se usa en ninguna pantalla.

### 9.5 Ejecución de Consignas: detalle en `SidePanel` y diálogo de decisión con foco (§5.13, §5.14)

| Archivo | Cambio |
|---|---|
| `pages/ConsignasExecution.tsx` | El inspector propio (`nov-modal cns-inspector`, 760 px, sin trampa de foco ni Escape) pasa a `SidePanel` modal: `md` (440 px) para relevos, patrullas y cumplimientos (solo consulta) y `lg` (560 px) para las solicitudes de consigna en revisión, cuyo pie lleva «Rechazar consigna» (peligro, a la izquierda), «Cerrar» y «Aprobar e incorporar». El diálogo «Aprobar e incorporar» / «Rechazar consigna» usa `DialogSurface`: foco inicial, Tab circular, Escape cierra solo el diálogo y el foco vuelve al botón que lo abrió; el panel queda inerte detrás |
| `pages/ConsignasExecution.css` | Las 101 reglas `.cj-pilot.cns-page.nov-page …` pasan a `.cj-pilot:is(.cns-page.nov-page, .cns-detail-layer) …` (misma especificidad), para que el contenido del panel, que se monta en `#cj-layers`, conserve sus estilos |

Verificación: `npm run build` y revisión en Chrome (5174), simulando una solicitud de revisión solo en la pestaña (sin escribir en el backend), perfil Asistente de Operaciones: 560 px con los tres botones en una fila, diálogo de aprobación encima del panel, Escape por capas y retorno del foco al botón «Ver».

Con esto, todas las pantallas con detalle lateral usan `SidePanel`. `components/OperationalDrawer.tsx` queda sin uso.

## 10. Pruebas de reglas del estándar (§15.2, §15.3) · 26 nov 2026

### 10.1 Qué se agregó

| Archivo | Contenido |
|---|---|
| `frontend/eslint.config.js` | Del kit: `no-alert` como error en todo `src`, `jsx-a11y` (etiquetas) en `src/ui`. Se registra `eslint-plugin-react-hooks` con `exhaustive-deps` como advertencia porque el código ya tenía directivas de esa regla |
| `frontend/tests/ui-tokens.test.mjs` | Del kit, sin cambios: SHA-256 de `tokens.css`, bloques oscuros iguales, `system.css`, toda `var(--cj-*)` definida, ninguna `--cj-*` inventada |
| `frontend/tests/ui-structure.test.mjs`, `ui-structure-lib.mjs` | Del kit. Solo cambian, en la prueba de `index.html`, el título esperado («SGI: Comando») y la ruta de `theme-init.js` (`%BASE_URL%`, porque la app se publica en `/dev.comando/`) |
| `frontend/tests/ui-lint.test.mjs` | Del kit, sin cambios: ESLint dentro de `npm test` |
| `frontend/tests/ui-exceptions.json` | Línea base: 193 excepciones (una por regla y archivo, 98 archivos) que cubren las 33.413 infracciones heredadas al 26 nov. Cada motivo dice cuántas hay. `reviewBy` 2027-05-31; `decision` pendiente de aprobación del dueño del estándar |
| `frontend/package.json` | `npm test` (los tres tests con Vitest) y `npm run lint`. Dependencias de desarrollo con versión exacta: `eslint` 10.14.0, `eslint-plugin-jsx-a11y` 6.10.2, `@typescript-eslint/parser` 8.72.1, `vitest` 5.0.5 (§15.5) y `eslint-plugin-react-hooks` 7.1.1 |
| `frontend/.npmrc` | `legacy-peer-deps=true`: `eslint-plugin-jsx-a11y` 6.10.2 declara `eslint` ≤ 9 como peer y el kit usa 10.14.0. `overrides` de npm falla con dependencias peer |
| `frontend/Dockerfile`, `Dockerfile.dev-local`, `Dockerfile_bypass` | Copian `.npmrc` junto con `package*.json` antes de `npm install`; sin él, la imagen falla con `ERESOLVE` |

### 10.2 Correcciones para que pasen las pruebas que no admiten excepción

| Punto | Cambio |
|---|---|
| Manual §2.2 paso 5 | `src/main.tsx` importa `@fontsource-variable/inter` |
| Manual §2.2 paso 4 | Nuevo `src/ui/system.css`, cargado desde `base.css` después de `tokens.css`. Declara `--cj-system-accent: var(--cj-nav-text)`, el valor por defecto de `tokens.css`: **el color de identidad sigue pendiente** del dueño del estándar |
| §15.2 regla 7 (`jsx-a11y`) | `ui/DateInput.tsx`: las celdas vacías del calendario llevan `aria-hidden` |

### 10.3 Resultado

- `npm test`: 22 de 22 pruebas. `npm run lint`: 0 errores, 53 advertencias de `react-hooks/exhaustive-deps` (ya existían).
- Comprobado que el control frena lo nuevo: un color literal en un archivo nuevo de `src/ui` hace fallar la regla 1; un `alert()` hace fallar `no-alert`.
- Límite de la línea base: es por archivo. Una infracción nueva dentro de un archivo que ya tiene excepción para esa regla (por ejemplo, otro color en `styles.css`) no se detecta. Al migrar un archivo, borre sus entradas para que quede protegido.
- `npm run build` no ejecuta las pruebas (igual que en el kit, anexo B-38): la integración continua debe correr `npm test` y `npm run build`.

## 11. Tiempos con nombre: constantes locales a `ui/timing.ts` (§15.4) · 26 nov 2026

Las últimas constantes de tiempo definidas dentro de cada archivo pasan a `ui/timing.ts`, con los mismos valores:

| Antes (archivo) | Ahora |
|---|---|
| `RETRY_MS`, `RETRY_MAX_MS`, `START_TIMEOUT_MS`, `STALL_TIMEOUT_MS`, `LIVE_BEHIND_S` (`obsint/liveStream.ts`) | `LIVE_STREAM_RETRY_MS`, `LIVE_STREAM_RETRY_MAX_MS`, `LIVE_STREAM_START_TIMEOUT_MS`, `LIVE_STREAM_STALL_TIMEOUT_MS`, `LIVE_BEHIND_S` (`liveStream.ts` lo sigue exportando para sus importadores) |
| `SETTLE_TIMEOUT_MS` (`obsint/ObsintCameraGrid.tsx`) | `CAMERA_SETTLE_TIMEOUT_MS` |
| `RENEW_BEFORE_MS`, `RENEW_TIMEOUT_MS` (`security/identAuth.ts`) | `IDENT_RENEW_BEFORE_MS`, `IDENT_RENEW_TIMEOUT_MS` |
| `FAILURE_RETRY_MS` (`communication/photoCache.ts`, `pages/assignments/lib/photoCache.ts`) | `PHOTO_FAILURE_RETRY_MS` |
| `NOTICE_TIMEOUT_MS` (`ui/PageToasts.tsx`, 5 s) | `TOAST_AUTO_CLOSE_MS` del kit (5 s) |

Verificación: `npm run build` y `npm test` (22/22). Sin cambios de comportamiento.

## 12. Revisión de la compilación (§15.3, §15.5) · 26 nov 2026

| Archivo | Cambio |
|---|---|
| `frontend/scripts/check-dist.mjs` | Copia del kit, sin cambios. Después de `vite build` revisa `dist/`: sin `<script>` ni `<style>` en línea, sin atributos `style=` ni `on*=`, sin URL absolutas en `<link>`/`<script>`, con `#cj-layers` y sin recursos `data:` en el CSS. Si encuentra algo, la compilación falla |
| `frontend/package.json` | `build`: `tsc -b && vite build && node scripts/check-dist.mjs` (también lo ejecuta la imagen de Docker) |
| `frontend/vite.config.ts` | `build.target: 'es2023'`, `sourcemap: false` y `assetsInlineLimit: 0`, como pide §15.5: fuentes e imágenes como archivos, compatibles con la CSP |

Resultado: `npm run build` pasa con la comprobación («dist/: sin scripts ni estilos en línea.»). Para la CSP (§13): el sonido de la alarma de Pánico se importa con `?inline` (`components/Notifications.tsx`) y queda como `data:audio/…` dentro del JavaScript; la CSP tendrá que admitir `media-src 'self' data:` o el sonido deberá pasar a ser un archivo.

## 13. Tipografía global (§4.7) · 26 nov 2026

Solo CSS; sin cambios en `.tsx` ni en la lógica.

| Cambio | Cantidad |
|---|---|
| `font-size` menor de 12 px (6 a 11,5 px, en `px` o `rem`) → `var(--cj-fs-xs)` (12 px, el mínimo de todo texto) | 1.122 declaraciones en 13 archivos (1.019 en `styles.css`) |
| `font-weight` 800 / 900 → `var(--cj-fw-bold)` (700; 800 y 900 están prohibidos) | 282 declaraciones |
| `ui/base.css`: `:where(small) { font-size: var(--cj-fs-xs) }` | `<small>` sin tamaño propio heredaba «smaller» del navegador (~10,8 px); especificidad cero, no pisa tamaños definidos |

Verificación en Chrome, perfil Presidente, 13 pantallas, 5173 (antes) frente a 5174 (después):

- Textos visibles menores de 12 px: Asignaciones 81 → 0, Bitácora 22 → 0, Servicios 1 → 0, Consola, Consignas, Novedades y Supervisiones 2 → 0.
- Textos con peso ≥ 800: 0 en Dashboard, Servicios, Asignaciones, Consola, Bitácora y Comunicación.
- Textos recortados horizontalmente: mismos recuentos antes y después en las 13 pantallas (ningún desborde nuevo); filas de Personal disponible sin recorte vertical.
- `npm run build` y `npm test` (22/22).

~~Queda de §4.7: mayúsculas por CSS fuera del menú, las cabeceras de tabla y los sobretítulos (~50).~~ Hecho el 26 nov (§14).

## 14. Mayúsculas por CSS (§4.7) · 26 nov 2026

Solo CSS; sin cambios en `.tsx`, textos ni lógica. Regla: «Mayúsculas solo por CSS y solo en tres lugares: ítems de primer nivel del menú, cabeceras de tabla y sobretítulos de 12 px».

| Cambio | Reglas |
|---|---|
| Se quita `text-transform: uppercase` (y su `letter-spacing`) de etiquetas de dato, badges, etiquetas de KPI, etiquetas de campo y texto de contenido | 23 reglas: `.plan-pill`, `.ser-status-tag`, `.post-tier-inline span` (badges); `.ser-config-context`, `.ats-context-bar`, `.ats-file-meta`, `.posts-context`, `.bit-context`, `.coord-context`, `.sec-point-bar`, `.obs-cfg-point` (etiquetas «Compañía», «Servicio»… sobre su valor); `.bit-logic>span`, `.transfer-confirm-route small`, `.ser-assignment-summary small`, `.opr-verdict-main small`, `.opr-note small`, `.asg-reason-context em` (etiquetas de dato); `.dash-v6-kpi-heading>strong`, `.documentation-kpis small` (etiquetas de KPI, §5.7 tipo oración); `.obs-mon-fields label>span`, `.asg-reason-field>span`, `.obs-sch-common>span` (etiquetas de campo); `.com-history-snapshot b`, `.rel-material-observation b` (contenido) |
| Se conservan | 31 reglas: cabeceras de tabla (`th`, `.personnel-table-head`, `.matrix-corner`, `.posts-skill-head`, etiqueta de columna en `.opr-table-wrap td::before`), menú lateral (`Shell.css`) y sobretítulos de 12 px (`.eyebrow`, `.pat-patrol-eyebrow`, `.ser-assignment-eyebrow`, `.csl-incident-brand span`, `.opr-steps>small`, `.asg-reason-head small`, `.obs-cfg-camera-group`, sobretítulos de barras de herramientas) |
| Pesos 800 / 850 / 950 que quedaban → `var(--cj-fw-bold)` | 19 (`styles.css`, `AssignmentReasonDialog.css`, `operational-reports.css`) |
| `font-size` de 10–11 px llegados con el merge de sgiComandoDev → `var(--cj-fs-xs)` | 2 (`operational-reports.css`) |

Fuera de alcance: `pages/AgentSimulator.tsx` (simulador de pruebas, estilos en línea con 11 px y mayúsculas).

Verificación: `vite build` y `npm test` (22/22).

## 15. Barra superior, título de página y migas (§3.4, §3.5, §3.6, §4.7) · 27 nov 2026

Sin cambios de texto ni de lógica de negocio.

| Cambio | Detalle |
|---|---|
| Barra superior sin título | Antes: migas + sobretítulo «Ecuador · CORE · …» + `h1` con el nombre de la ruta. Ahora: migas, chip «UAT», **chip de instancia** (ícono `Building2`, mismo texto del sobretítulo) y menú de usuario. Excepción: Territorio y Comunicación no tienen título propio en la página y conservan el de la barra |
| Un solo `h1` por página, en la cabecera de la página | 33 títulos que eran `h2` pasan a `h1 id="cj-page-title"` (Dashboard, Compañías, Servicios y sus sub-vistas, Coordinación, Asignaciones, Consola, Bitácora, Consignas, Novedades, Supervisiones, Auditoría, Reportería, Configuración, Documentación, Requerimientos y verticales pendientes, simulador, configuración de Bitácora/Consignas/Patrullas/Listas/Componentes/OBSINT, consola y reportes OBSINT, «Sin acceso»). El foco al navegar va a ese `h1`. CSS: los selectores `h2` pasan a `:is(h1,h2)` (88 en 18 archivos) para que el aspecto no cambie |
| Respaldo | Si una vista no trae `h1` (Nexus, carga inicial), la barra pone uno oculto (`sr-only`) con el nombre de la ruta: nunca queda una página sin `h1` ni sin destino de foco |
| Migas en las sub-vistas | Las sub-vistas publican su ruta en las migas: «Consola › Notificación de Incidente», «Consola › OBSINT › Reportes», «Coordinación › Puesto de Coordinación» (Servicios ya lo hacía). Se quitan las filas «← Volver a …» que repetían ese camino dentro de la página (13 filas en Servicios, configuración del Punto, OBSINT, Componentes, Listas, Consola y Coordinación) |
| Migas | 12 → 13 px (`--cj-fs-sm`, STD §2.2.1) y peso 500 (§4.7) |

Pendiente (consultar): primer segmento «Inicio» → «SGI: Comando» (§3.4, cambio de texto); título visible en Territorio y Comunicación.

## 16. Migración al kit: KPI, Bitácora, Consignas, Consola, Supervisiones, gráficos y mapas (2026-11-27)

| Pantalla / pieza | Cambio |
|---|---|
| Novedades, Bitácora, Consignas, Consola, Supervisiones | Indicadores con `KpiGrid`/`KpiCard` del kit (con `Tooltip`); valores con `formatNumber` |
| Bitácora, Consignas | Pestañas con `Tabs`; búsqueda y campos con `TextInput`/`Textarea`; estado con `StatusBadge` |
| Consola | Búsqueda con `TextInput`; nota de atención del Pánico con `Textarea` (contador del kit); estado con `StatusBadge`. Las pestañas siguen propias porque mezclan la acción «Notificar Incidente» |
| Consignas | Fechas y horas en zona operativa con `formatGuayaquilDayMonthTime`/`formatGuayaquilTime` de `lib/format.ts` |
| Dashboard | Tendencia con `LineChart` del kit (figura, conclusión, tabla gemela «Ver como tabla»); minigráfico de tarjetas en `ui/Sparkline.tsx` |
| Territorio y Dashboard | Mapas movidos a `ui/TerritoryMaps.tsx`; colores de Zonas con la paleta categórica `--cj-viz-*` (antes hexadecimales sueltos) |
| `ui/Button.tsx` | Versión reducida del `Button` del kit (mismas clases). Sin `ButtonLink`/`TextLink` (requieren react-router) ni `loading` con anuncio (requiere `LiveAnnouncer`): **consultar** si se adoptan esas dependencias |

Pendiente: retirar el CSS compartido `nov-*` de `styles.css` requiere migrar antes las pantallas que aún usan esas clases (Servicios, Coordinación, Empresas, Asignaciones, Auditoría, Puestos, Territorio…). `IncidentNotificationPanel` (formulario de incidente: radios, casillas, adjuntos) sigue con controles nativos.

## 17. Punto 5, lote A: controles del kit en el resto de pantallas (2026-11-30)

| Pieza | Cambio |
|---|---|
| CSS heredado | Las reglas que apuntaban a `input`/`select`/`textarea` por descendencia (p. ej. `.pat-section input`) excluyen ahora los controles del kit (`:not(.cj-field__control):not(.cj-check__input):not(.cj-radio__input)`), para que no les pongan un segundo borde o alto (321 selectores en 29 hojas) |
| Documentación, Auditoría | Búsqueda y campos con `TextInput`/`Textarea`; indicadores con `KpiCard`; archivo PDF con `ui/HiddenFileInput.tsx` |
| Compañías, Territorio | Búsquedas de responsable y de estructura con `TextInput`; Regiones y provincias con `Checkbox` (tarjeta marcada con `:has(:checked)`); fechas del historial con `formatDateTime` |
| Coordinación | Búsquedas, Código, Nombre, Compañía, Rotación, hora de inicio y nombre de la Ruta con `TextInput` |
| Comunicación | Destinatarios y tipo de envío con `RadioGroup` en tarjetas; mensaje con `Textarea` (contador del kit); búsquedas con `TextInput`; selección de agentes con `Checkbox`; barra del chat con `ui/AutoGrowTextarea.tsx`; adjuntos con `ui/HiddenFileInput.tsx` |
| Reportes operacionales, Configuración, Operación | `NumberInput`, `Checkbox` y formatos de `lib/format.ts` (`formatGuayaquilMediumDateTime`, `formatShortDate`, `formatOneDecimal`, `formatBogotaShortDateTime`) |

Excepciones retiradas: 20 (quedan 156).

### 17.1 Lotes B y C (2026-11-30)

| Pantalla | Cambio |
|---|---|
| Servicios | Indicadores (4 grupos) con `KpiCard`; campos de Puestos, regla visual, GPS, asignación y retiro con `TextInput`/`Textarea`/`Checkbox`; niveles 1–5 con `ui/RangeInput.tsx`; .ats y fotos con `ui/HiddenFileInput.tsx`; hora de Ecuador y redondeos con `lib/format.ts` (`guayaquilWallClock`, `guayaquilMinutesOfDay`, `roundTo`) |
| Configuración de Bitácora, Consignas y Patrullas | Campos con `TextInput`/`Textarea`/`Select`; interruptores en fila, listas y alcance por Puesto con `Checkbox` (tarjeta marcada con `:has(:checked)`); alcance y biblioteca de exportación con `RadioGroup` en tarjetas («Ya exportada» como etiqueta); fechas y coordenadas con `formatDateTime`/`formatDecimal` |
| Nexus, OBSINT (tareas, horario, monitoristas), Seguridad Electrónica, Lista Blanca | Campos con el kit; contraseña con el botón mostrar/ocultar en `end`; horario por día con `TextInput type="time"` y error visible si el fin no es posterior al inicio; archivos con `ui/HiddenFileInput.tsx` |
| CSS heredado | Las reglas por descendencia a `label` también excluyen los rótulos del kit (`:not(.cj-field__label):not(.cj-check):not(.cj-radio)`) |

Excepciones: 139.

### 17.2 Lote D (2026-11-30)

| Pieza | Cambio |
|---|---|
| Notificación de incidente | Título, descripción y resolución con el kit; colaboradores con `Checkbox`; «¿Aplica una sanción?» con `RadioGroup`; evidencias con `ui/HiddenFileInput.tsx`; fechas con `lib/format.ts` |
| Sanciones, VISINT, biblioteca de protocolos, OBSINT (mensajes, justificación) | Búsquedas, comentarios, destino y mensaje con el kit; agentes con `Checkbox`; biblioteca y exportación con `Select`/`RadioGroup` |
| Radio GPS, umbral de coincidencia, zoom del plano | `TextInput` del kit (con ayuda y sufijo); deslizador con `ui/RangeInput.tsx` |
| `SearchableSelect` | Movido de `components/` a `ui/` (es un control) |
| Dashboard | Buscador de cliente con `TextInput` (limpiar con ícono `X`) |
| Asignaciones | Búsqueda de personal, motivo, transferencia con el kit |
| Formatos | `lib/format.ts` expone `dateFormatter`, `numberFormatter`, `localeString` y `toFixedDigits` (mismo resultado que el código anterior, con caché); ya no quedan `Intl`/`toLocale*`/`toFixed` fuera de `lib/format.ts` salvo en los simuladores del agente |

Resultado: sin excepciones de las reglas 7 y 10 fuera de los simuladores (`AgentSimulator`, `AgentReliefSim`). Excepciones: 99, de reglas de CSS heredado (1, 3, 4) y de los simuladores. Retirar `styles.css` requiere renombrar sus clases a BEM `cj-` (regla 4) pantalla por pantalla: queda como siguiente etapa.

## 18. B3 — Mensajes de error (§8.3, §5.15, §9)

Aplicado solo en frontend:

- `src/lib/errors.ts` traduce cualquier error (HTTP, red, error propio) al patrón «No se pudo <acción>. <Qué hacer>.». Nunca muestra el cuerpo crudo, JSON, HTML, trazas ni «HTTP nnn».
- Usa el mensaje de negocio del backend (`message`, `detail`, `error`, `problems[]`) solo si es legible; los textos propios de cada pantalla (sin permiso, no encontrado, versión publicada) se conservan.
- Si el cuerpo trae un identificador (`correlationId`, `traceId`, `errorId`, `id`, «Error id»), se muestra «Código de soporte: XXXXXXXX».
- Pantallas: Compañías, Territorio, Operación, Ajustes, Coordinación, Documentación, Consignas (config. y ejecución), Patrullas, Bitácora (config. y global), Servicios, Asignaciones, Supervisiones, Novedades, Sanciones, Consola, Listas de acceso, Auditoría, OBSINT, SECELEC, Comunicación, carga de CORE e inicio de sesión. Simuladores de agente fuera de alcance.

Pendiente de consulta (backend):

- Responder Problem Details (RFC 9457) con `code` estable para traducir por código.
- Generar `X-Correlation-Id` por petición y devolverlo en el cuerpo/cabecera para el «Código de soporte».
- Ubicación según §5.15 (Toast para resultado de acción, Notice con «Reintentar» para error de página): hoy cada pantalla conserva su contenedor actual.
