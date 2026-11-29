# Responsable de Punto como Agente de Seguridad en Asignaciones

El selector de rol devuelve una única opción `AGENTE_SEGURIDAD` / «Agente de Seguridad» cuando la compañía tiene personal activo con cargo «Agente de Seguridad», `AGENTE_SEGURIDAD` o «Responsable de Punto». El filtro incluye los tres valores originales. Los parámetros de filtro antiguos también se aceptan dentro del mismo grupo.

En el perfil del puesto, un cargo RRHH «Responsable de Punto» satisface el requisito «Agente de Seguridad» / `AGENTE_SEGURIDAD`, sin la advertencia de rol distinto por esa causa. Habilidades, ID, IC, compañía, disponibilidad y demás reglas mantienen su comportamiento. No se equipara con Supervisor ni Monitor.

No se actualiza `employee_operational_snapshot.role_code`: tanto el listado de personas como el detalle conservan el cargo de origen. No se modifican los permisos de IDENT/Operador ni la designación temporal de Responsable de Punto por turno.

No requiere migraciones ni cambios de datos. El frontend existente consume las opciones agrupadas del backend. Para aplicarlo en un entorno compilado se necesita actualizar/reiniciar el backend. No se hizo commit ni push.

## Validación

15 pruebas aprobadas, 0 errores, 0 omisiones: 3 de consultas reales de personal/filtro en PostgreSQL, 4 de equivalencia y agrupación de cargos, 6 de disponibilidad tras reasignación y 2 de roles de IDENT/Operador. Verifican una sola opción de Agente de Seguridad, inclusión de ambos cargos, compañía con solo Responsables, exclusión de inactivos/otras compañías, búsqueda y conservación del cargo original. Ejecutadas en una base temporal independiente, sin modificar ni reiniciar la aplicación local.
