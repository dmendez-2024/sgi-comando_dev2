# Menú lateral adaptable

Referencia: MANUAL_UI_UX.md §3.3 y CAJ-STD-UI-001 v1.1 §2.3.

## Comportamiento

| Ancho | Estado y preferencia |
|---|---|
| Desde 1280 px | Expandido, 248 px, salvo preferencia guardada de 72 px. Botón «Colapsar menú» / «Expandir menú» en el pie. Guarda `cj-sidebar-collapsed` como `true`/`false`. |
| 768–1279 px | Compacto de 72 px por defecto. Se puede expandir a 248 px durante la visita; no escribe la preferencia de escritorio. Al recargar o salir de este rango vuelve a su estado inicial. |
| Menos de 768 px | Fuera de pantalla hasta «Abrir menú». Conserva el diálogo móvil, fondo inerte, cierre por Escape/fondo/navegación y retorno de foco. Al salir de móvil se limpia la capa modal y el foco pasa al control lateral visible. |

El armazón y los botones comparten el estado de `useSidebarLayout`; no dependen del antiguo corte de 700 px. Los estilos antiguos de pantallas que usan 700 px no se cambian globalmente: las reglas del armazón cubren explícitamente hasta 767 px, incluido el fondo móvil.

## Grupos compactos

- Operaciones y Reportes abren un menú a la derecha, por portal en `#cj-layers`, limitado al alto de la ventana. Se reposiciona con scroll y resize, sin quedar recortado por la navegación.
- Al abrir, el foco pasa a la página activa del grupo o a la primera opción. Flechas recorren los elementos; Home/End van a los extremos; Enter/Espacio usan el botón nativo; Escape cierra y devuelve foco. Tab/Shift+Tab continúan por el menú lateral sin atrapar al usuario en el portal.
- Cierra al navegar, pulsar fuera, cambiar de grupo o pasar a un modo expandido/móvil. La selección activa también se indica en el botón del grupo compacto.
- Los textos del menú compacto permanecen en el DOM y los botones conservan nombre accesible y título nativo. No se incorpora en este bloque un componente de tooltip propio.

## Preservación

Mantiene nombres, orden, visibilidad de Comunicación por perfil, bandera UAT del simulador y el menú exclusivo de Consola para Monitor. Conserva el libro de versiones dentro de una zona desplazable; el botón de expansión permanece visible fuera de esa zona. No modifica sesión, autorización de backend, rutas ni acciones operativas.

## Validación

`npm run test:ui-sidebar` con Vite activo y Playwright/Chromium disponibles. Admite `UI_TEST_URL`, `PLAYWRIGHT_MODULE` y `UI_TEST_BROWSER`, como los demás tests de navegador.

Cobertura: persistencia al recargar, separación entre escritorio y tableta, anchos 767/768/1279/1280, ausencia de desbordamiento global en esos cortes, portales y posición, teclado/foco, cierre exterior, navegación, cambio de modo con capas abiertas y perfiles restringidos/Monitor. Incluye tema oscuro. Los datos de API son simulados y no se ejecutan operaciones reales. Se ejecuta también la regresión de foco, selección y paginación.

Este bloque no migra la navegación a rutas/enlaces ni declara adopción completa del estándar.
