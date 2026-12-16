# Rutas, historial y títulos de pestaña

Referencia: MANUAL_UI_UX.md §§3.3, 3.6 y 3.9. Este bloque adapta la navegación de SGI: Comando a URLs por módulo y al título «Página · SGI: Comando».

## Comportamiento

- Cada entrada del menú usa un enlace real. Permite copiar la dirección, abrir otra pestaña y navegar con teclado. Los controles de expansión de grupos siguen siendo botones.
- La navegación interna actualiza la URL sin recargar la aplicación. Atrás y Adelante recorren las pantallas visitadas; pulsar de nuevo la pantalla activa no duplica la entrada.
- Abrir una dirección directamente y recargar conservan la pantalla. Se respetan los prefijos configurados en `VITE_BASE_PATH`, incluidos `/dev.comando/` y `/comando/`.
- IDENT devuelve a la ruta solicitada, incluida consulta y fragmento. Conserva el índice y los identificadores del contexto de navegación durante la autenticación. El token continúa únicamente en memoria; el retorno temporal validado se elimina al completar el ingreso.
- Se retira el antiguo bloqueo que forzaba Atrás al Dashboard con IDENT. Al llegar al comienzo del historial de SGI, el navegador puede volver a la página anterior. Se mantiene la protección posterior al cierre de sesión.
- Monitor normaliza cualquier URL a Consola. Comunicación muestra «Sin acceso» para los mismos perfiles que no tienen esa opción en el menú. La autorización del backend sigue siendo la autoridad para datos y operaciones.
- El simulador requiere la bandera UAT incluso mediante URL directa. Una ruta desconocida muestra «Página no encontrada» y un enlace al inicio.
- La protección existente de Novedades pregunta antes de abandonar un borrador con Atrás o Adelante. Cancelar conserva texto y pantalla; confirmar permite la navegación. Las demás pantallas deberán incorporar su propia protección de formularios cuando corresponda.

## Direcciones

Las rutas son relativas a la raíz configurada de la aplicación.

| Pantalla | Ruta |
|---|---|
| Comando Operacional | `/` |
| Territorio | `/territorio` |
| Compañías | `/companias` |
| Servicios | `/servicios` |
| Coordinación | `/coordinacion` |
| Asignaciones | `/asignaciones` |
| Consola | `/consola` |
| Bitácora | `/bitacora` |
| Consignas | `/consignas` |
| Novedades | `/novedades` |
| Supervisiones | `/supervisiones` |
| Seguimiento de escoltas | `/escoltas` |
| Requerimientos | `/requerimientos` |
| Comunicación | `/comunicacion` |
| Recurso Humano | `/recurso-humano` |
| Recurso Material | `/recurso-material` |
| Estadísticas | `/estadisticas` |
| Reportería Ad-Hoc | `/reportes/ad-hoc` |
| Documentación | `/documentacion` |
| Auditoría | `/auditoria` |
| Configuración | `/configuracion` |
| Simulador Agente (UAT) | `/simulador-agente` |

El alcance es la navegación entre módulos del menú. Los módulos pendientes conservan su contenido actual. Las vistas internas de Servicios, pestañas de Configuración, filtros, selección de registros y migas de pan quedan para bloques posteriores. Los identificadores abiertos desde notificaciones viven en el estado del historial, no en la URL compartida.

## Validación

`npm run build` y `npm run test:ui-navigation`. Para los tests de navegador debe estar activo Vite; se admiten `UI_TEST_URL`, `PLAYWRIGHT_MODULE` y `UI_TEST_BROWSER`, como en las demás pruebas UI.

Las pruebas cubren registro de rutas y prefijos, retorno local validado de IDENT, URLs directas, recarga, títulos, enlaces en otra pestaña, historial sin duplicados, Monitor, Comunicación, simulador deshabilitado, borradores de Novedades en ambas direcciones y cierre de sesión. IDENT y las APIs se simulan sin credenciales ni operaciones sobre datos reales. También se verificaron las pruebas existentes de foco, menú adaptable, selección y paginación.

Prueba manual local: abrir `/servicios`, ir a Auditoría, recargar, usar Atrás y Adelante y comprobar URL, pantalla y título. En móvil, abrir el menú y navegar: debe cerrarse y enfocar el título. El servidor Nginx ya tiene `try_files` hacia `index.html` para las direcciones directas.
