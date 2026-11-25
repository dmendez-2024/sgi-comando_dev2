# Pendientes de adopción de CAJ-STD-UI-001 en SGI: Comando

| Campo | Valor |
|---|---|
| Fecha | 24 de noviembre de 2026 |
| Referencia | `MANUAL_UI_UX.md` 1.0 (15 nov 2026) y `CAJ-STD-UI-001` v1.1, entrega `06_UI_UX` |
| Código revisado | `frontend/` en la rama `ui-ux-estandar` (árbol de trabajo del 23 nov 2026, con cambios sin confirmar) |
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
| §3.9: cambios sin guardar | `ui/useUnsavedChanges.tsx` en Novedades |
| §4: CSS de pantallas con tokens | Sin colores literales en `pages/` de Asignaciones, Bitácora, Compañías, Consignas, Consola, Coordinación, Dashboard, Servicios, Territorio, Supervisiones, Requerimientos, Reportería, Secelec y en `ui/*.css` |
| §16: pruebas | 6 suites de navegador (`tests/ui-*.browser.mjs`): foco, selección, paginación, menú, navegación y diálogos |

## 2. Aplicado a medias

| Punto | Estado | Qué falta |
|---|---|---|
| §5 Kit | Hay piezas propias | Faltan `Button`, `IconButton`, `StatusBadge` (hay CSS, no componente), `Card`, `KpiCard`/`KpiGrid`, `Tabs`, `DataTable`, `FilterBar`, `SidePanel`, `Tooltip`, `EmptyState`, `Skeleton`, `Notice`/`ErrorNotice`, `SupportCode`, `DateInput`, `MoneyInput`, `QueryState`, `LiveAnnouncer`. Base: `06_UI_UX/Kit_de_adopcion/frontend/src/ui/` |
| §4 CSS heredado | `styles.css` (640 KB) se sigue cargando entero | 4.278 colores hex, 194 `rgb()`, 320 `!important`, 1.021 `font-size` < 12 px, 263 pesos ≥ 800, 149 `@media (max-width)`. También en `obsint/*.css`, `pages/Communication.css`, `pages/operational-reports.css`, `assignments/modals/AssignmentReasonDialog.css`, `components/Notifications.css`, `components/PatrolPlan.css`, `responsive.css` |
| §4.9 Puntos de quiebre | El armazón usa 768 / 1024 / 1280 | Unas 150 reglas con `max-width` y valores no permitidos (900, 760, 700, 1100, 560, 1500…) |
| §3.4 Barra superior | Migas, notificaciones, menú de usuario, chip UAT | Chip de instancia (`code` de la Instancia PE) y fecha de operación del servidor |
| §3.3 Pie del menú | Muestra el libro de versiones «FROZEN» | «<vertical> · <ambiente>» |
| §3.9 Cambios sin guardar | Solo Novedades | Resto de editores (Servicios, Bitácora, Consignas, Patrullas, Nexus, Documentación, Asignaciones…) |

## 3. Pendiente

### 3.1 Adopción formal (§2.2 pasos 1, 2 y 4)

- Registrar en `docs/DECISIONS.md`: «Adopta CAJ-STD-UI-001 v1.1, nivel B; excepciones: ninguna aprobada a la fecha.» y dejar constancia de que la D-002 (acento rojo) queda reemplazada.
- Pedir al dueño del estándar el color de identidad de SGI: Comando y crear `src/ui/system.css` con solo `--cj-system-accent`, cargado después de `tokens.css`.

### 3.2 Reglas de código (§15.2)

| # | Pendiente | Archivos |
|---|---|---|
| R1 | Propiedades `--cj-*` nuevas fuera de `tokens.css` | `ui/base.css`: `--cj-info-surface`, `--cj-success-surface`, `--cj-warning-surface`, `--cj-danger-surface`, `--cj-accent-surface` (usar `--cj-{tono}-soft` o renombrar sin prefijo `cj`) |
| R6 | `confirm()` / `window.confirm()` nativos | `obsint/config/ObsintConfig.tsx` (3), `pages/assignments/AssignmentsPage.tsx` (2), `pages/AgentSimulator.tsx` (1), `secelec/SecurityComponents.tsx` (1) |
| R7 | `<button>` sin `type` (304 de 600) | Más afectados: `Services.tsx` 35, `BitacoraConfig.tsx` 27, `Coordination.tsx` 25, `ConsignasConfig.tsx` 21, `Territory.tsx` 20, `PatrolConfig.tsx` 18, `SanctionReviewPanel.tsx` 13, `MatrixTopBar.tsx`, `ConsolaMonitor.tsx`, `ConsignasExecution.tsx`, `Companies.tsx` 10 c/u |
| R8 | Glifos como íconos (→, ✓, ←, ›, ↑, ↓, ▼, ↻…) | 25 archivos; más: `AgentSimulator.tsx` 4, `IncidentNotificationPanel.tsx` 3, `ImageCarousel.tsx` 3 |
| R10 | Formateo fuera de `lib/format.ts` (`Intl` 38, `toFixed` 65, `toLocale*` 22) | Más: `Services.tsx` 12, `Dashboard.tsx` 12, `AgentSimulator.tsx` 6, `assignments/lib/dates.ts` 5. No existe `lib/format.ts` |
| — | Sin tests de reglas | Faltan `tests/ui-tokens.test.mjs`, `tests/ui-structure.test.mjs`, `ui-exceptions.json`, ESLint con `no-alert`, `npm test` |

### 3.3 Formularios y datos (§7, §8)

- 24 fechas nativas (`type="date"` / `datetime-local`) → `DateInput`: `AccessControlLists.tsx` 4; `AuditPage`, `BitacoraGlobal`, `ConsignasExecution`, `ConsolaMonitor`, `NovedadesExecution`, `Supervisiones`, `ObsintReports` 2 c/u; `Communication`, `ConsignasConfig`, `OperationalReports` 1 c/u.
- 32 tablas: solo 1 con `<caption>`, ninguna con `aria-sort`; sin `DataTable` (cabecera fija, primera columna fija, fila con botón).
- Paneles de detalle como modal (`OperationalDrawer`, `nov-modal`) → `SidePanel` de 440 / 560 px bajo la barra, que empuja el contenido desde 1280 px.
- Sin aviso de sesión que vence (`SessionExpiry`, §3.8).

### 3.4 Lenguaje (§9)

- Nombres de sistemas: «SIC: COM» / «SIC:COM» en `Services.tsx` 11, `BitacoraConfig.tsx` 5, `PatrolConfig.tsx` 4, `SecurityComponents.tsx` 4, `ConsignasConfig.tsx` 3, `obsint/obsintApi.ts` 3, `secelec/secelecApi.ts` 2, `ObsintConfig.tsx` 1, `assignments/hooks/useSpreadsheet.ts` 1 → «SIC: Comercial». «SIC: RRHH» en `PersonnelPanel.tsx`, `EmployeeModal.tsx` → «SIC: Recursos Humanos». «SIC DHO» en `AuditPage.tsx`. «SGI Comando» en `IncidentNotificationPanel.tsx`, `Communication.tsx`, `NovedadesExecution.tsx`, `OperationPage.tsx` → «SGI: Comando». Antes de cambiar, confirmar que el texto es visible y no un valor que viaja al backend.
- Tuteo → usted: `Services.tsx` 10, `AgentSimulator.tsx` 5, `Communication.tsx` 4, `AccessControlLists.tsx` 3, `ObsintTaskPanel.tsx` 3, `TransferModal.tsx` 2 y otros 9 archivos con 1.
- Menú «Dashboard» → nombre en español (decisión de producto; la ruta `/` puede quedar igual).
- `error.message` mostrado en crudo en 42 lugares → mensajes con los patrones de §9.2 y código de soporte (`lib/errors.ts`).

### 3.5 Seguridad y entrega (§13, §15.3, §15.5)

- `nginx.conf` sin CSP ni cabeceras; adaptar `Kit_de_adopcion/frontend/nginx/rrff-site.conf` a las APIs, MinIO, mapas y video reales de Comando.
- Falta `scripts/check-dist.mjs` en el build.
- `localStorage` / `sessionStorage` guardan, además de preferencias, `sgi-uat-user`, estado OAuth y ruta de retorno: revisar contra §13.5 (el estado OAuth es de un solo uso y puede quedar documentado).
- Dependencias con versión distinta a §15.5: React 19.2.0 (19.2.9), TypeScript 5.9.3 (6.0.3), `lucide-react` 1.47.0 (1.65.0); faltan `react-router` y `@tanstack/react-query` si se copia el armazón del kit.

## 4. Orden de trabajo propuesto

| Fase | Contenido | Depende de |
|---|---|---|
| 1. Correcciones directas | R6 `confirm()`, R7 `type` en botones, R8 glifos, R1 tokens nuevos, nombres de sistemas, tuteo, pie del menú, `<caption>` en tablas | Nada externo |
| 2. Piezas del kit | `lib/format.ts`, `DateInput`, `StatusBadge`, `Notice`/`ErrorNotice`/`SupportCode`, `EmptyState`, tests `ui-tokens` y `ui-structure` | Copiar del `Kit_de_adopcion` |
| 3. Migración de pantallas | `DataTable`, `SidePanel`, `KpiGrid`, `FilterBar`; retirar `styles.css` por módulo; puntos de quiebre | Fase 2 |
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
