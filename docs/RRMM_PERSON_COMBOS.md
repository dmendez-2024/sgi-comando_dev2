# Combos independientes de RRMM por persona

Extensión aditiva del catálogo `SIC_RRMM_SGI_COM_0001_v001`, contrato `v1`. RRMM puede solicitar cada nivel al cambiar la selección anterior. Estas consultas reutilizan la política de alcance de la [estructura anidada IF03](RRMM_PERSON_OPERATIONAL_STRUCTURE.md), sin obtener todos sus descendientes.

Base de desarrollo: `https://apps.cajamarca.ec/dev.comando/api/v1/integration/rrmm`.

## Rutas

Todos son `GET`, sin cuerpo:

| Interfaz | Combo | Ruta relativa a la base |
|---|---|---|
| `SIC_RRMM_SGI_COM_0001_IF04` | Compañías por persona | `/persons/{personaId}/companies` |
| `SIC_RRMM_SGI_COM_0001_IF05` | Clientes por compañía | `/persons/{personaId}/companies/{companyId}/clients` |
| `SIC_RRMM_SGI_COM_0001_IF06` | Puntos por cliente y compañía | `/persons/{personaId}/companies/{companyId}/clients/{clientId}/points` |
| `SIC_RRMM_SGI_COM_0001_IF07` | Puestos por punto, cliente y compañía | `/persons/{personaId}/companies/{companyId}/clients/{clientId}/points/{pointId}/posts` |

`personaId` es el `persona_id` numérico positivo de DHO/RRHH. `companyId`, `clientId` y `pointId` son los UUID de Comando devueltos por el combo anterior, no códigos ni identificadores internos de RRMM.

## Headers obligatorios

```http
Authorization: Bearer <TOKEN_TECNICO_RRMM>
X-Correlation-Id: rrmm-combo-prueba-001
X-Interconnection-Id: SIC_RRMM_SGI_COM_0001_v001
X-Contract-Version: v1
```

Se reutilizan la credencial y la instancia del catálogo actual. No se usa el ID de la interfaz como valor de `X-Interconnection-Id`. Cada respuesta exitosa devuelve el mismo `X-Correlation-Id` y `Cache-Control: no-store`.

## Ejemplos de respuesta

Datos ilustrativos. Cada respuesta incluye únicamente los elementos de ese combo, en `items`, sin arrays de descendientes.

Compañías:

```json
{
  "personaId": 12345,
  "instanceCountryId": "11111111-1111-1111-1111-111111111111",
  "generatedAt": "2026-11-26T20:00:00Z",
  "items": [
    { "companyId": "20000000-0000-0000-0000-000000000001", "code": "COMP-001", "name": "Compañía de ejemplo", "status": "ACTIVE" }
  ]
}
```

Clientes:

```json
{
  "personaId": 12345,
  "instanceCountryId": "11111111-1111-1111-1111-111111111111",
  "generatedAt": "2026-11-26T20:00:00Z",
  "companyId": "20000000-0000-0000-0000-000000000001",
  "items": [
    { "clientId": "30000000-0000-0000-0000-000000000001", "code": "CLI-001", "name": "Cliente de ejemplo" }
  ]
}
```

Puntos:

```json
{
  "personaId": 12345,
  "instanceCountryId": "11111111-1111-1111-1111-111111111111",
  "generatedAt": "2026-11-26T20:00:00Z",
  "companyId": "20000000-0000-0000-0000-000000000001",
  "clientId": "30000000-0000-0000-0000-000000000001",
  "items": [
    { "pointId": "40000000-0000-0000-0000-000000000001", "code": "PUN-001", "name": "Punto de ejemplo", "city": "Guayaquil", "operationalStatus": "ASSIGNED" }
  ]
}
```

Puestos:

```json
{
  "personaId": 12345,
  "instanceCountryId": "11111111-1111-1111-1111-111111111111",
  "generatedAt": "2026-11-26T20:00:00Z",
  "companyId": "20000000-0000-0000-0000-000000000001",
  "clientId": "30000000-0000-0000-0000-000000000001",
  "pointId": "40000000-0000-0000-0000-000000000001",
  "items": [
    { "postId": "50000000-0000-0000-0000-000000000001", "code": "PUE-001", "name": "Acceso principal", "format": "24/7", "tier": "II", "configStatus": "TO_CONFIGURE" }
  ]
}
```

`code2` es opcional en los puestos. El orden es por código e ID. No hay paginación.

## Validación de cada selección

- Cada petición valida la credencial técnica, los headers, la persona activa y la instancia vigente. El alcance se resuelve de nuevo en cada llamada; no se confía en una selección anterior ni se concede acceso por la compañía laboral del empleado.
- Compañías: mismos alcances `COUNTRY`, `ZONE`, `REGION`, `COMPANY` y regla de monitor de turno que IF03. Una persona activa sin alcance obtiene `200` con `items: []`.
- Clientes: se valida primero que la compañía pertenezca al alcance. Solo aparecen clientes canónicos con puntos `ACTIVE` y `ASSIGNED` en esa compañía. Clientes con el mismo nombre no se fusionan.
- Puntos: se comprueba además que el cliente tenga puntos operativos en esa compañía. Un cliente compartido entre compañías solo devuelve los puntos de la compañía seleccionada.
- Puestos: se valida toda la cadena persona → compañía → cliente → punto. No basta con conocer el UUID de un punto. Solo se devuelven los puestos de la misma instancia del punto seleccionado.
- Un cambio de persona o de padre en la pantalla debe limpiar los combos dependientes. Si se revoca el alcance, termina un turno de monitoreo o cambia la asignación del punto entre peticiones, la próxima consulta vuelve a validar los datos vigentes.

| HTTP | Significado |
|---|---|
| 200 | Lista del combo. Puede estar vacía: por ejemplo, persona activa sin compañías, compañía autorizada sin clientes operativos o punto autorizado sin puestos. |
| 400 | Headers ausentes/incorrectos o personaId numérico no positivo. |
| 401 | Credencial técnica ausente/incorrecta. |
| 404 | Persona activa no encontrada; compañía fuera de alcance; cliente sin puntos operativos en esa compañía; punto ajeno al cliente/compañía, inactivo, pendiente o de otra instancia; UUID/parámetro de ruta mal formado. |
| 503 | Credencial técnica no disponible en Comando. |

Un padre no autorizado o una combinación incorrecta devuelven el mismo `404` que un objeto inexistente. No se amplía la consulta a otras compañías ni se omite la validación si falta `personaId`.

IF01 e IF02 conservan su contrato anterior con identidad técnica y sin filtro personal. Los combos por persona deben consumir IF04–IF07; IF03 conserva la respuesta anidada. Es necesario desplegar Comando y registrar las cuatro nuevas interfaces en el binding de CORE del ambiente; no hay migraciones ni credenciales adicionales.
