# Primera adaptación visual de pantallas pendientes

Referencia vigente: MANUAL_UI_UX.md y CAJ-STD-UI-001 v1.1 de la entrega 06_UI_UX. Alcance: presentación, sin cambios de reglas operacionales.

| Pantalla | Adaptación | Comprobación en navegador local |
|---|---|---|
| Documentación | Tipografía, indicadores, filtros, selectores, listado y panel de carga/edición | Listado vacío, panel nuevo, foco único comprobado con estilos calculados; panel a 390 px sin superposición del menú |
| Configuración general | Parámetro GPS, ayudas, definición de usos, mensajes y botones | Valor existente de 50 m y botón Guardar deshabilitado sin cambios |
| Listas blanca y negra | Cabecera, filtros, estados, tabla, importación y formulario | Ambos listados vacíos; formulario de autorización abierto y cerrado sin guardar |
| Nexus | Cabecera, indicadores, filtros, tabla, historial y editor | Cuatro reglas existentes, campos del editor y estado inicial bloqueado; botón Guardar en azul; buscador sin icono superpuesto |
| Operación del punto | Indicadores, resultados, tabla, estados y detalle VISINT | Estado vacío de Telco-City; no había ejecuciones con las que revisar el detalle |
| OBSINT | Consola, reportes y configuración, incluidos monitoreo y horarios | Limitado por orden de servicio y habilitación del entorno; no se iniciaron casos |
| Simulador Agente UAT | Base, controles, selectores, banco de pruebas y pantalla simulada | No habilitado en el entorno local; no se alteró la bandera para probarlo |

## Cambios y preservación de comportamiento

- Base Inter y tokens compartidos, con estilos limitados a `.cj-pilot.ux-remaining-pilot`. La capa del menú se ajusta únicamente cuando aparece uno de los paneles de estos módulos para que quede debajo del diálogo.
- Veinticinco selectores usan SearchableSelect con sus valores, opciones y callbacks originales. Se conserva como nativo el selector obligatorio de vinculación OBSINT para mantener la validación del formulario. El destino de mensajes OBSINT conserva su selector y eventos de carga existentes; solo cambia su presentación.
- Se mantienen las consultas, permisos, filtros dependientes, cálculos, validaciones, carga de archivos, descargas, importación, mensajes, captura y reproducción de video, persistencia y banderas de habilitación.
- Se retira del simulador la importación de fuente desde Google Fonts; usa la fuente local del proyecto. Se ocultan los trazos decorativos de los indicadores de Documentación.
- Las tres declaraciones heredadas modificadas conservan su valor previo como fallback fuera del piloto. No se agregan `!important`, tokens nuevos ni cambios al archivo canónico.

## Verificación

Compilación TypeScript/Vite y comprobación de tokens correctas. Auditoría contra copias previas de diez archivos TSX: únicamente imports de presentación, clases y adaptación de selectores. La auditoría de CSS heredado confirmó solo los tres fallbacks registrados. El frontend del contenedor local se actualizó y se comprobó que localhost:5173 entregara los recursos de la compilación.

Se revisó el foco del formulario de Documentación: borde de acción azul, outline desactivado y sombra continua de 1 px; texto de 14 px. Se corrigieron la superposición y el ancho del panel móvil, y se volvió a comprobar tras recargar. Se cerraron los formularios con Cancelar y se restauró el tamaño del navegador. No se guardaron registros, importaron archivos, enviaron mensajes ni generaron ejecuciones de prueba.

## Estado de adopción

Actualización posterior: el menú y la barra recibieron su adaptación visual y se realizó una revisión conjunta de estructura, móvil y muestras de foco. Véase [armazón y revisión conjunta](UI_UX_ARMAZON_REVISION_2026-11-18.md) para resultados y pendientes. El texto siguiente registra el estado al cerrar la primera adaptación.

Las pantallas ya intervenidas necesitan una revisión final conjunta de consistencia, móvil y foco; aún no equivalen a cumplimiento completo del manual.

La revisión conjunta debe cubrir todos los perfiles, estados con datos, teclado, anchos de 1440/390/320 px y contraste. También quedan pendientes los elementos compartidos del armazón: menú lateral y barra superior. No se declara cumplimiento integral, tema oscuro ni adopción completa del kit.
