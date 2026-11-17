# Coordinación: lectura nacional y administración de Kaibil

Los roles DIRECTOR_NACIONAL y DIRECTOR_OPERACIONES_NACIONAL pueden consultar los puestos, puntos, cobertura, rutas, historial y vista previa de todas las compañías activas de la Instancia-País vigente. El selector conserva Kaibil como selección inicial.

GET /api/coordination/companies agrega canManage a cada compañía. Para ambos directores nacionales es verdadero únicamente para Kaibil. La interfaz utiliza ese permiso para mostrar las acciones de administración; las demás compañías se muestran en modo de solo lectura.

Las consultas de lectura usan readableCompany; las operaciones POST/PUT siguen usando manageableCompany. El servidor rechaza la creación/modificación de puestos, cambios de estado y creación, edición, bifurcación o publicación de rutas fuera de Kaibil, incluso si se invoca directamente la API. La validación nacional tiene prioridad si el usuario también recibe un rol de Coordinador.

Para consultar una ruta de un puesto, ambos roles nacionales reciben la versión actual (borrador cuando existe; de lo contrario la activa o la última disponible). El historial conserva el acceso a todas sus versiones.

Coordinador y Asistente conservan el acceso solo a sus compañías explícitamente asociadas y no administran Kaibil. No se amplían los permisos de los demás roles ejecutivos ni se modifica la consulta de la ruta asignada a un Supervisor.

No hay cambios de códigos de rol, migraciones ni escrituras en base de datos por este ajuste.
