# Territorio: adaptación visual

Referencia: MANUAL_UI_UX.md y CAJ-STD-UI-001 v1.1 de la entrega 06_UI_UX.

Se adapta la presentación de tarjetas, cifras, filtros, estructura jerárquica, estados, menús, formularios e historial. CSS limitado a `.cj-pilot.territory-pilot`. Estado y Tipo de filtros, Zona y Estado del formulario usan SearchableSelect. El selector de responsable conserva su búsqueda por nombre y cargo con clases visuales propias. Los campos Código y Nombre mantienen un único contorno de foco.

La estructura jerárquica tiene un contenedor de desplazamiento horizontal independiente para conservar los filtros visibles en ventanas estrechas. Se mantienen columnas, datos y acciones. Los colores, las geometrías y los cálculos del mapa conservan su implementación original; el identificador decorativo del país usa un icono Lucide.

Verificación: compilación TypeScript/Vite, tokens canónicos y diff sin errores. La comparación con la copia previa limitó los cambios de TSX a imports visuales, clases, icono, contenedor y cuatro selectores. No cambian consultas, jerarquías, permisos, validaciones, guardado ni eliminación.

Revisión independiente en localhost:5173 a 1280 y 390 px: selector de estado, formulario de nueva región, provincias disponibles, botón Guardar inicialmente deshabilitado y foco único en Código. Se cerró con Cancelar y se restauró el tamaño del navegador; no se guardaron registros. Durante la revisión CORE no entregó la geografía y se mostró el mensaje de mapa no disponible existente.

Pendiente: revisión completa de teclado, perfiles, edición de entidades activas e historial. Esta adaptación no certifica cumplimiento integral del estándar.
