# Consola: adaptación visual

Referencia: MANUAL_UI_UX.md y CAJ-STD-UI-001 v1.1 de la entrega 06_UI_UX.

Se aplica la base visual compartida a la bandeja, sus seis indicadores, filtros, tabla, etiquetas de estado y detalle. El formulario de incidentes adopta la misma tipografía, campos, tarjetas, mensajes y botones. El CSS nuevo está limitado a `.cj-pilot.csl-pilot`.

Estado, Subcategoría, Incidente y Turno a cubrir usan SearchableSelect, igual que los catálogos existentes. Se mantienen valores, etiquetas, condiciones de disponibilidad y callbacks. No se modifican consultas, cálculos, alcance, permisos, validaciones, reasignaciones, adjuntos, exportación ni persistencia. OBSINT conserva su implementación y presentación independientes.

Verificación: compilación TypeScript/Vite correcta, tokens comprobados y comparación con copias previas para limitar los cambios de TSX a imports visuales, clases y adaptación de los cuatro selectores. Sin nuevos `!important` ni cambios en tokens canónicos. La revisión visual y de teclado de todos los estados, tamaños y perfiles queda pendiente; esta adaptación no certifica el cumplimiento completo del estándar.
