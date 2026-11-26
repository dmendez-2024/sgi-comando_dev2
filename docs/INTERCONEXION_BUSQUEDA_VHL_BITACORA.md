# Interconexión: búsqueda de vehículo por placa en Bitácora

**Registro solicitado a CORE:** `SGI_OPR_SGI_COM_0050_v001` / `SGI_OPR_SGI_COM_0050_IF01` (identificadores propuestos; confirmar disponibilidad en CORE).

- Origen: SGI Operador.
- Destino: SGI Comando.
- Método y ruta: `POST /api/v1/operator/logbook/vehicles/lookup`.
- Autenticación: token del agente o supervisor; Comando valida la asignación activa y el Punto.
- Uso: campo de Identificación llamado Placa, tipo Texto, método Búsqueda y captura manual, de una acreditación VHL con protocolo activo de Ingreso.

Solicitud:

```json
{
  "assignmentId": "UUID",
  "pointId": "UUID",
  "accreditationId": "UUID",
  "fieldId": "UUID",
  "plate": "GTU-9429"
}
```

Respuesta `FOUND`:

```json
{
  "decision": "FOUND",
  "vehicleId": "UUID",
  "source": "LAST_ENTRY",
  "capturedAt": "2026-11-26T10:00:00Z",
  "suggestion": {
    "plate": "GTU-9429",
    "brand": "Toyota",
    "model": "Hilux",
    "color": "Blanco",
    "driverIdentification": "0912345678",
    "driverLastNames": "Pérez López",
    "driverFirstNames": "Juan"
  }
}
```

También devuelve `NOT_FOUND` para continuar con captura manual y `ALREADY_INSIDE` si el vehículo ya figura dentro del Punto. El servidor solo consulta ingresos anteriores del mismo cliente y compañía. No devuelve evidencias ni datos de otros clientes.

La sugerencia usa el último ingreso vinculado a la ficha única de la placa normalizada. Marca, modelo, color y conductor se muestran para revisión y pueden corregirse en el nuevo formulario. La consulta no registra un ingreso ni modifica movimientos anteriores. Al guardar, Comando vuelve a validar que no exista otra presencia abierta de esa placa en el Punto.
