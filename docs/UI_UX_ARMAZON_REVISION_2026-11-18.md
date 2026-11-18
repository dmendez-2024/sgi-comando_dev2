# Armazón compartido y revisión conjunta visual

Referencia: MANUAL_UI_UX.md y CAJ-STD-UI-001 v1.1 de 06_UI_UX. Se mantiene el alcance de presentación solicitado: sin cambios de reglas operacionales, sesión, consultas o acciones de negocio.

## Cambios

- Menú lateral con ancho de 248 px, fondo marino, activo azul, tipografía Inter, iconos y foco claro según tokens. Franja compacta de 72 px en tablet y panel móvil con el mecanismo de apertura existente. Se mantienen todos los grupos, filtros por perfil y versiones.
- Barra superior con superficie, bordes, tipografía, botones y perfil estandarizados. Notificaciones visibles también en móvil y panel acotado al ancho disponible. Se conserva el selector nativo de perfil UAT, sus opciones y su evento original.
- Nombres accesibles y estado `aria-current` en los botones de navegación. No se sustituyó la navegación existente por rutas ni se añadieron estados de colapso.
- En la revisión conjunta se corrigieron textos inferiores a 12 px en identificación, fechas e indicadores de orden de Asignaciones e iniciales de compañía en Servicios; el ancho mínimo global que producía 15 px de desbordamiento a 320 px; y la altura fija de la cabecera y disposición de fechas de las listas de acceso en móvil.
- Se conserva el desplazamiento de ventana utilizado por Asignaciones. No se migra a un contenedor de desplazamiento interno porque afectaría ese comportamiento.

## Alcance de la revisión realizada

Perfil local: Presidente UAT. Navegador de prueba, tema claro.

| Comprobación | Resultado y límites |
|---|---|
| Recorrido de navegación, títulos y ancho del documento | Dashboard, Territorio, Compañías, Servicios, Coordinación, Asignaciones, Consola, Bitácora, Consignas, Novedades, Supervisiones, Requerimientos, Comunicación, Documentación y Configuración: sin desbordamiento global en mediciones a 1440, 390 y 320 px. A 1440 y 390 también se recorrieron Recurso Humano, Recurso Material y Auditoría. Son comprobaciones de estructura inicial; no cubren todas las respuestas asíncronas ni cada estado de cada pantalla. |
| Escritorio | Inspección visual de Dashboard, Novedades y Configuración del Punto. La barra y el menú comparten tokens con las páginas intervenidas. |
| Tablet, 1024 px | Inspección visual del menú compacto, Novedades y Reportería Ad-Hoc. Se conserva desplazamiento interno de tablas anchas. |
| Móvil, 390 px | Inspección visual del menú abierto, Servicios, Novedades, filtros y dropdown de Ciudad, notificaciones y Lista Blanca. El menú cierra al navegar y con Escape. |
| Ancho mínimo, 320 px | Inspección de Configuración y Documentación, medición de las quince entradas principales indicadas arriba y corrección del ancho mínimo heredado. |
| Foco | Tab desde Novedades a Supervisiones: contorno claro visible en el menú. Buscador de Novedades: input sin borde, outline ni sombra adicionales; contorno en el contenedor. Dropdown Ciudad abierto con teclado; sin doble contorno en su búsqueda. Notificaciones: Escape cierra y devuelve el foco a la campana. |
| Preservación | Comparación sintáctica de los 23 atributos de eventos de App, Header y Sidebar contra copias previas: iguales. Compilación TypeScript/Vite correcta, tokens verificados y sin nuevas reglas `!important`. |

No se guardaron formularios, enviaron mensajes, importaron archivos ni iniciaron ejecuciones. Se publicó la compilación en el contenedor local y se comprobó que localhost:5173 sirviera sus recursos. Vite conserva la advertencia de paquetes de más de 500 kB.

## Pendientes reales del manual

La revisión conjunta de esta entrega no equivale a cumplimiento completo del manual. Queda pendiente:

1. Teclado y gestión de foco completos: trampa de foco e `inert` en menú móvil, retorno de foco al abrir/cerrar o navegar, foco en título de destino, enlace de salto y retorno al disparador en dropdowns. La búsqueda de Ciudad se cierra con Escape, pero no devuelve el foco al disparador. Requieren cambios de comportamiento y una validación dedicada.
2. Armazón funcional del kit: rutas/enlaces, colapso manual y persistencia, expansión temporal en tablet y adaptación al corte de 768 px. Se conserva el corte existente de 700 px porque está ligado a la lógica actual. Tampoco se implementa el scroll interno definido por el kit.
3. Composición completa de la barra: migas semánticas, chips de ambiente/instancia, fecha de operación proveniente del servidor y menú de sesión conforme al kit. No se inventaron datos ni se alteró la sesión existente.
4. Comprobar todos los perfiles y permisos, estados con datos extensos, errores, carga, formularios, diálogos y detalles de cada módulo, además de contraste sistemático, zoom, lectores de pantalla y tema oscuro. La revisión de estructura y las muestras visuales no sustituyen esa cobertura.
5. OBSINT requiere orden de servicio; el simulador está deshabilitado en este entorno. Reportería Ad-Hoc muestra un error de consulta de acceso. No se modificaron esas condiciones para validar la interfaz.

Evidencias locales y mediciones: `tmp/armazon-revision-2026-11-18/`. Los informes de intervenciones anteriores conservan su alcance histórico; este documento actualiza el estado de los elementos compartidos y de la revisión conjunta.
