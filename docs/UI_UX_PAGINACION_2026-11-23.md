# Paginación compartida

Referencia: MANUAL_UI_UX.md §5.10 y CAJ-STD-UI-001 v1.1 §5.10.

## Cambios

- Tamaños 20 por defecto, 50 y 100, mediante el Select nativo compartido.
- Rango «1–20 de 137 resultados» en una región viva; mientras se consulta el servidor anuncia «Cargando resultados…» y deshabilita los controles.
- Navegación con nombre accesible, anterior/siguiente y números «Página N»; página actual con `aria-current="page"` y color de acción. Hasta siete páginas muestra todos los números; con más, extremos, actual, vecinas y elipsis.
- Con una página se oculta la navegación. Se conservan el rango y el selector para poder volver a 20 después de elegir 100. Con cero resultados se omite el pie; la tabla conserva su mensaje de vacío.
- Cambiar la cantidad vuelve a la primera página. Buscar, limpiar y las pestañas de filtros mantienen los reinicios de página existentes y conservan la cantidad elegida. Los campos pendientes de aplicar no reemplazan los filtros aplicados al navegar.

## Integración

| Listado | Origen de paginación |
|---|---|
| Bitácora, Consignas, Consola y Novedades | En memoria con `pageSlice`, tamaño controlado y ajuste al reducirse el total |
| Servicios | Sustituye su pie propio por el componente compartido; mantiene filtros y orden |
| Supervisiones | Solicita `page`/`size` y conserva los filtros aplicados y el total del servidor |
| Operación del punto | Solicita `page`/`size` conservando punto y filtro VISINT; respeta el ajuste de página del backend y mantiene el refresco existente |
| Listas blanca/negra | Solicita `page`/`size`, antes 30 fijo; conserva cliente, punto, tipo de lista y filtros aplicados |

Los tres endpoints existentes admiten los tamaños seleccionados. No se modifican APIs, autorización ni esquema de datos. Las consultas compartidas de cada pantalla descartan respuestas obsoletas al cambiar de consulta. Si el total del servidor disminuye y la página solicitada ya no existe, Supervisiones y listas de acceso consultan la última página válida; Operación respeta la página corregida que responde su API. Las exportaciones conservan su alcance y sus lotes independientes de la cantidad visible.

## Verificación

`npm run test:ui-pagination`: pruebas unitarias de rangos, límites, filas completas sin duplicados y números/elipsis; pruebas de navegador a 1440/390/320 px; navegación por teclado, selector, rangos finales, vacío, una sola página y reversión de cantidad. Los escenarios de servidor montan los componentes reales con respuestas simuladas, verificando parámetros, filtros, reinicio y reducción de totales; no escriben datos reales.

Requiere Vite activo, Playwright y Chromium. Por defecto usa `http://localhost:5174`; admite `UI_TEST_URL`, `PLAYWRIGHT_MODULE` y `UI_TEST_BROWSER`, igual que las otras pruebas de UI. Compilación TypeScript/Vite y verificación de tokens canónicos.

## Pendientes fuera de este bloque

Las listas que actualmente cargan todos sus datos no adquieren una API paginada nueva con este cambio: la exigencia de paginación remota para más de 200 filas posibles requiere esa migración. La selección de destinatarios, los historiales/paginaciones propios de OBSINT y la carga progresiva de personal de Asignaciones no utilizan este componente y conservan sus contratos.
