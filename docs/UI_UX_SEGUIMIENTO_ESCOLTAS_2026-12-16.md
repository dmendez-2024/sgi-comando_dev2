# Seguimiento de escoltas

16 de diciembre de 2026. Pantalla nueva del menú Operaciones (`/escoltas`), de solo lectura, para ver en el mapa los recorridos de Mi Ruta que los Escoltas Líder registran desde SGI: Operador.

## Uso

- Selectores en cascada **Compañía → Rol → Escolta**.
  - Compañía muestra solo las del alcance territorial del usuario; si tiene una sola, queda elegida.
  - Rol lista Escolta Líder, Escolta Líder JT y Todos los escoltas, con el conteo de cada uno.
  - Escolta permite buscar por nombre y trae primero a los que están en ruta.
  - La última compañía se recuerda en la pestaña (`sessionStorage`, nunca en la URL).
- La cabecera muestra un resumen compacto de la compañía: cuántos están en ruta y cuántos suspendidos.
- La tarjeta tiene tres pestañas, con la lista a la izquierda y el mapa a la derecha. En pantallas menores de 1024 px el mapa va arriba.
  - **En vivo:**
    - Muestra el avance de hitos, el tiempo en ruta sin pausas, los km recorridos y la línea de paradas con la siguiente resaltada.
    - El vehículo se desliza entre posiciones. Se ve gris si no hay señal GPS por más de 60 s y ámbar si la ruta está suspendida.
  - **Rutas creadas:** las rutas del escolta con sus puntos y descripciones. Las fotos de los puntos se abren en un panel.
  - **Historial:** los últimos 30 recorridos con su estado y duración. En los finalizados sin completar se ve la observación, y cada uno se dibuja en el mapa.
- Hitos: un punto cuenta como alcanzado con el mismo radio de 40 m que usa SGI Operador.

## Tiempo real

- El celular envía la ubicación cada 20 s. La web consulta solo las posiciones nuevas (`after`) cada 10 s (`SGI_ESCORT_TRACKING_POLL_SECONDS`), y solo con la pestaña visible.
- Es el mismo patrón que Consola y Notificaciones. No usa WebSocket: con envíos cada 20 s no ganaría frescura.
- El gateway de socket corporativo queda como mejora posterior.

## Mapa base

- `ui/EscortMap.tsx` no agrega dependencias.
- Sin llave web usa teselas OpenStreetMap: `SGI_MAPS_TILE_URL`, que admite un servidor de teselas propio o contratado para producción.
- Con `SGI_MAPS_BROWSER_KEY` usa Google Maps JavaScript API. La llave debe estar restringida por sitio web a `apps.cajamarca.ec` y solo a esa API. Nunca debe usarse la llave Android de SGI Operador.
- Si Google no carga, vuelve a OpenStreetMap.

## Backend

`EscortTrackingResource` (`/api/escort-tracking`), con los mismos roles que Supervisiones y `OperationalScopeService.allowedCompanyIds()`. Un escolta fuera del alcance responde 404.

| Método | Ruta | Uso |
|---|---|---|
| GET | `/config` | Proveedor de mapa, frecuencia de consulta y umbral sin señal |
| GET | `/companies` | Compañías del alcance |
| GET | `/escorts?companyId=` | Escoltas con estado, conteo por rol y última posición |
| GET | `/escorts/{employeeId}/routes` | Rutas con puntos |
| GET | `/escorts/{employeeId}/runs?limit=` | Historial (1 a 50) |
| GET | `/runs/{runId}?after=` | Recorrido, ruta y posiciones (máximo 5000; consulta incremental) |
| GET | `/routes/{routeId}/points/{pointId}/photo` | Foto del punto |

- Los usa la web de SGI: Comando, así que no son interconexiones de CORE.
- No requiere migración: lee las tablas V236 y V242.

## Verificación

- Pruebas unitarias del backend: `EscortTrackingResourceTest`.
- `tsc` sin errores nuevos. La prueba estructural CAJ-STD-UI-001 no reporta infracciones en los archivos nuevos.
- Revisión visual con datos simulados a 800 px y 375 px.
- Pendiente:
  - Prueba con PostgreSQL y datos reales en desarrollo.
  - Proveedor Google con una llave web.
