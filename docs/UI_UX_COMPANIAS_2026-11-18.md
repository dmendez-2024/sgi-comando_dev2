# Compañías: adaptación visual

Referencia: MANUAL_UI_UX.md y CAJ-STD-UI-001 v1.1 de la entrega 06_UI_UX.

Presentación de cabecera, cuatro indicadores, listado, estados, edición, activación e historial mediante tokens compartidos. CSS limitado a `.cj-pilot.companies-pilot`. Zona de edición, Estado y Zona de activación usan SearchableSelect. Coordinador y asistente conservan su selector y búsqueda por nombre y cargo, con clases visuales propias para evitar reglas heredadas de tamaño y foco.

Se conservan consultas, permisos, validaciones, valores, opciones, condiciones de bloqueo, selección de regiones, activación, guardado y auditoría. La comparación con la copia previa verificó que el TSX solo cambia imports de presentación, clases y adaptación de los tres selectores. Sin nuevos `!important` ni edición de tokens canónicos.

Validación: compilación TypeScript/Vite y comprobación de tokens correctas. Frontend actualizado y recursos comprobados en localhost:5173. Revisión en navegador independiente a 1280 px: listado con seis compañías, edición de Galvarino, zona deshabilitada por servicios activos, opción Inactiva deshabilitada y menú de responsables con foco único. Se corrigió la alineación de los campos y se volvió a comprobar tras recargar. El formulario se cerró con Cancelar; no se guardaron datos.

Pendiente: revisión completa de móvil, teclado, historial y activación. Esta adaptación visual no certifica cumplimiento integral del estándar.
