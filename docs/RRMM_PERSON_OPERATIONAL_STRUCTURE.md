# Catálogo operacional anidado de RRMM por persona

Extensión aditiva de `SIC_RRMM_SGI_COM_0001_v001`, contrato `v1`, interfaz `SIC_RRMM_SGI_COM_0001_IF03`.
Se mantienen IF01 (puntos por compañía) e IF02 (puestos por punto).

```http
GET /api/v1/integration/rrmm/persons/{personaId}/operational-structure
Authorization: Bearer <CREDENCIAL_TECNICA_RRMM>
X-Correlation-Id: rrmm-estructura-0001
X-Interconnection-Id: SIC_RRMM_SGI_COM_0001_v001
X-Contract-Version: v1
```

En desarrollo, añadir el dominio y prefijo de Comando:

```bash
curl "https://apps.cajamarca.ec/dev.comando/api/v1/integration/rrmm/persons/12345/operational-structure" \
  -H "Authorization: Bearer ${RRMM_SERVICE_TOKEN}" \
  -H "X-Correlation-Id: rrmm-estructura-0001" \
  -H "X-Interconnection-Id: SIC_RRMM_SGI_COM_0001_v001" \
  -H "X-Contract-Version: v1"
```

`personaId` es el identificador numérico positivo de DHO/RRHH (`persona_id`), no el UUID de `employee_id`, el usuario ni un identificador de RRMM. La instancia-país se toma exclusivamente del contexto del servidor, nunca de un parámetro de RRMM. Se requiere un único empleado activo en `employee_operational_snapshot` para esa persona e instancia.

## Alcance

- Se consultan exclusivamente las filas de `user_operational_scope` de ese `persona_id` y de la instancia vigente. No se usa el alcance de la identidad técnica llamante, el alias compartido de usuario ni la compañía laboral del empleado.
- `COMPANY`: compañías explícitamente asignadas. `REGION`: compañías vinculadas por `company_region`, incluidas sus regiones secundarias. `ZONE`: compañías de la zona y de sus regiones. El `region_id` legado solo se usa si la compañía no tiene filas en `company_region`.
- `COUNTRY`: todas las compañías de la instancia. El cargo o rol nacional por sí solo no concede este acceso en la consulta por persona: debe existir el alcance `COUNTRY` ligado a su `persona_id`. Esta ruta no recibe ni inventa roles de IDENT.
- Un cargo de Monitor reconocido por `AssignmentRolePolicy`, con turno vigente según `MonitorShiftScope`, obtiene la visibilidad nacional de la consola. Solo cuentan los planes `PUBLISHED`/`CLOSED` y asignaciones no eliminadas; se respeta el empleado que efectivamente cubre el turno. Sin turno, solo conserva otros alcances explícitos que tenga registrados.
- Si la persona activa no tiene alcance, responde `200` con `companies: []`. Una persona desconocida, inactiva o presente únicamente en otra instancia responde `404`.
- Las compañías autorizadas pueden tener `clients: []`. Solo se incluyen puntos `ACTIVE` y `ASSIGNED`. Se obtienen los clientes canónicos mediante `point.service_id → service.client_id`, con todas las relaciones limitadas a la misma instancia. Nombres iguales no fusionan clientes diferentes.
- Cada punto incluye sus puestos, o `posts: []` si aún no tiene ninguno. Un cliente que opera en varias compañías aparece dentro de cada compañía con los puntos correspondientes. La respuesta completa no tiene paginación; el orden es por código e ID en cada nivel.

## Ejemplo de respuesta

```json
{
  "personaId": 12345,
  "instanceCountryId": "11111111-1111-1111-1111-111111111111",
  "generatedAt": "2026-11-26T15:00:00Z",
  "companies": [
    {
      "companyId": "20000000-0000-0000-0000-000000000001",
      "code": "COMP-001",
      "name": "Compañía de ejemplo",
      "status": "ACTIVE",
      "clients": [
        {
          "clientId": "30000000-0000-0000-0000-000000000001",
          "code": "CLI-001",
          "name": "Cliente de ejemplo",
          "points": [
            {
              "pointId": "40000000-0000-0000-0000-000000000001",
              "code": "PUN-001",
              "name": "Punto de ejemplo",
              "city": "Guayaquil",
              "operationalStatus": "ASSIGNED",
              "posts": [
                {
                  "postId": "50000000-0000-0000-0000-000000000001",
                  "code": "PUE-001",
                  "name": "Acceso principal",
                  "format": "24/7",
                  "tier": "II",
                  "configStatus": "TO_CONFIGURE"
                }
              ]
            }
          ]
        }
      ]
    }
  ]
}
```

`code2` es opcional en los puestos. Los IDs y valores del ejemplo son ilustrativos.

## Autorización y errores

La autenticación reutiliza `RrmmInboundServiceToken`, `SGI_RRMM_INBOUND_CREDENTIAL_REF` y el secreto resuelto en ejecución. No es un endpoint público por conocer el `personaId`. La credencial técnica se valida antes de consultar a la persona.

| HTTP | Significado |
|---|---|
| 200 | Estructura autorizada, posiblemente vacía. Devuelve `X-Correlation-Id` y `Cache-Control: no-store`. |
| 400 | Headers obligatorios ausentes/incorrectos o `personaId` numérico no positivo. |
| 401 | Credencial técnica ausente o incorrecta. |
| 404 | Persona activa no encontrada en la instancia, o parámetro de ruta no convertible a entero de 64 bits. |
| 503 | Referencia de credencial o secreto de RRMM no disponible. |

Es una consulta sin cambios de estado. No crea alcances ni sincroniza con proveedores externos. La configuración de la nueva interfaz/binding en CORE y su despliegue se realizan aparte.
