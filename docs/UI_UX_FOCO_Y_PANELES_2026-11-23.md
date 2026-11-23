# Menú móvil, foco y paneles compartidos

Referencia: CAJ-STD-UI-001 v1.1, secciones 2.3, 5.14 y 10; manual UI/UX de la entrega 06_UI_UX.

## Cambios

- Menú móvil con nombre de diálogo, botón interno «Cerrar menú», foco inicial, recorrido circular con Tab/Shift+Tab, fondo inerte y retorno al disparador. Cierra también al navegar, pulsar el fondo o ampliar la ventana a escritorio.
- Enlace «Saltar al contenido» visible al recibir foco. Al cambiar de módulo, el foco pasa al título cuando termina la carga del contexto.
- `OperationalDrawer` utiliza la misma gestión modal que las confirmaciones: foco inicial en el título, teclado contenido, aislamiento del fondo, bloqueo de scroll y restauración al cerrar.
- Gestión compartida por capas: cerrar una confirmación conserva el panel inferior. Se restauran los valores anteriores de `inert` y de scroll al desmontar la última capa, incluido StrictMode.
- El visor de fotos participa en esa gestión para que su portal pueda recibir foco sobre un panel. Mantiene los controles existentes de zoom, descarga y navegación.
- Escape en `SearchableSelect` cierra su desplegable y devuelve el foco al disparador antes de cerrar el panel. La selección también devuelve el foco.
- Novedades protege el cierre por botón, fondo y Escape cuando hay cambios en el borrador editable o en el comentario de revisión. «Cancelar» conserva los valores; «Descartar cambios» permite cerrar. La recarga o salida del navegador tiene el aviso nativo `beforeunload`. Los cierres después de una acción exitosa conservan su flujo original; no se cambian endpoints, permisos ni persistencia.

## Verificación

Pruebas de navegador con componentes reales en `frontend/tests/fixtures/focus.html` y con el armazón de la aplicación. Las API del caso del armazón se sustituyen por respuestas de prueba; no se escriben datos reales.

Ejecutar Vite en el puerto 5174 y, desde `frontend`, `npm run test:ui-focus`. Requiere Playwright y Chromium disponibles. Se puede indicar `UI_TEST_URL`, `PLAYWRIGHT_MODULE` (ruta de módulo en formato URL) y `UI_TEST_BROWSER` (ejecutable). El fixture solo lo sirve Vite para las pruebas; no forma parte de la entrada de producción.

Cobertura: foco inicial, Tab circular, fondo inerte, retorno al disparador, selector dentro del panel, cancelación y confirmación de descarte, visor sobre panel, salto al contenido, navegación y cambio a escritorio. Menú a 390 px en claro y 320 px en oscuro. Compilación TypeScript/Vite y hash canónico de tokens.

## Alcance pendiente

La protección de borradores se integra en Novedades; otros editores y la navegación por historial requieren su propia integración. No se declara completada la navegación por rutas, el kit completo de paneles, el cambio del corte móvil de 700 a 768 px ni la certificación de accesibilidad de todas las pantallas y perfiles.
