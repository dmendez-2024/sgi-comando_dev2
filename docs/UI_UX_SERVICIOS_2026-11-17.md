# Servicios — listado y portada de configuración

17 de noviembre de 2026. Adaptación visual gradual al MD vigente CAJ-STD-UI-001 v1.1; no declara adopción completa.

## Alcance

La raíz del listado y la de ConfigurationLanding incorporan el piloto con Inter local, tokens, hoja compartida y Services.css. Las raíces de ATS, Puestos y los demás módulos internos permanecen fuera de esta adaptación.

- Indicadores adaptables, cabecera, contexto, tarjetas, etiquetas, tabla, botones, checklist y portada de módulos con escala tipográfica y colores del piloto.
- Estado del listado utiliza SearchableSelect con showSearch=false, conservando las cinco opciones, orden, valores y setter. Los menús de Compañía, Cliente y Compañía destino conservan sus componentes, opciones y eventos originales. La interacción propia del antiguo select de Estado cambia a la del componente compartido; sus reglas de filtrado no cambian.
- Buscador con foco continuo; búsqueda interior de los menús sin contorno independiente. Ajuste final: buscador a fila completa y botón Limpiar sin columna fija heredada. Iconos de acciones a 16 px sin compresión.
- Tabla conserva once columnas, datos, paginación, exportación y acciones. Mínimo de ocho veces cj-kpi-min y desplazamiento interior cuando falta espacio, sin ocultar columnas.
- Diálogos existentes de asignación y retiro reciben tipografía, superficies, campos y botones. Se conservan dimensiones, apertura/cierre, condiciones, advertencias, límites de observaciones y operaciones originales.

No se modifican consultas, cálculos, permisos, asignaciones, retiros, configuraciones ni datos locales. Las condiciones de habilitación de módulos y acciones se conservan. Se mantienen los estilos heredados de geometría de cabeceras que contienen important; no se agregan important.

## Verificación

Comparación automática contra HEAD: Services.tsx resulta idéntico al revertir importaciones, clases visuales y representación del filtro Estado. Opciones, orden y setter verificados. Tokens válidos; check:ui-pilot, TypeScript/Vite y git diff --check correctos. Continúa la advertencia de Vite por tamaño de chunks.

Primera compilación publicada y revisada en Edge, localhost:5173, ventana de 1219 px. Observados indicadores con dos puntos locales por configurar, filtros, apertura de Estado con sus cinco opciones y cierre con Escape, tabla y acciones mediante desplazamiento horizontal interior. Consulta de la portada Telco-City: cabecera, contexto, indicadores, checklist y próximas acciones; regreso al listado sin modificar datos.

Tras esa inspección se ajustó la fila del buscador y el tamaño de los iconos de acción; se recompiló y publicó. Esos dos ajustes finales no tuvieron una segunda inspección visual.

## Pendientes

Verificar diálogos de asignación y retiro con un perfil habilitado, módulos de configuración completos, móvil, zoom y navegación completa por teclado. No se ejecutaron exportaciones, asignaciones ni retiros durante la revisión. No se declara regresión funcional completa. Las pantallas internas ATS/Puestos/Bitácora y otras requieren su propia etapa visual.
