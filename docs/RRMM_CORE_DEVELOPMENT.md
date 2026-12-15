# Registro de los combos RRMM como conexiones independientes

CORE dispone de una ruta por interconexión. Cada combo tiene ahora una conexión propia y una única interfaz IF01. Se conservan las URLs y los JSON planos `items[]`; cambia el identificador requerido en `X-Interconnection-Id`.

| Combo | Código/referencia CORE | ID versionado del catálogo | Interfaz única | JSON DEVELOPMENT |
|---|---|---|---|---|
| Compañías por persona | `SIC_RRMM_SGI_COM_0002` | `SIC_RRMM_SGI_COM_0002_v001` | `SIC_RRMM_SGI_COM_0002_IF01` | [0002](interconnections/development/SIC_RRMM_SGI_COM_0002.json) |
| Clientes por compañía | `SIC_RRMM_SGI_COM_0003` | `SIC_RRMM_SGI_COM_0003_v001` | `SIC_RRMM_SGI_COM_0003_IF01` | [0003](interconnections/development/SIC_RRMM_SGI_COM_0003.json) |
| Puntos por cliente | `SIC_RRMM_SGI_COM_0004` | `SIC_RRMM_SGI_COM_0004_v001` | `SIC_RRMM_SGI_COM_0004_IF01` | [0004](interconnections/development/SIC_RRMM_SGI_COM_0004.json) |
| Puestos por punto | `SIC_RRMM_SGI_COM_0005` | `SIC_RRMM_SGI_COM_0005_v001` | `SIC_RRMM_SGI_COM_0005_IF01` | [0005](interconnections/development/SIC_RRMM_SGI_COM_0005.json) |
| Puesto por código (Control de Activos) | `SIC_RRMM_SGI_COM_0006` | `SIC_RRMM_SGI_COM_0006_v001` | `SIC_RRMM_SGI_COM_0006_IF01` | [0006](interconnections/development/SIC_RRMM_SGI_COM_0006.json) |

Los cuatro archivos JSON son fichas de configuración para el equipo de CORE, con campos descriptivos de identificación y binding. No son cuerpos verificados contra un endpoint de alta/importación de CORE: ese contrato administrativo no está disponible en este repositorio. En el campo Código de CORE se utiliza `code`; `interconnectionId` e `interfaceId` documentan los IDs del catálogo.

Antes del registro se reemplazan dos valores en cada archivo:

- `instanceCountryId`: UUID real de la instancia-país de desarrollo. No usar un UUID de las pruebas del proyecto.
- `credentialRef`: referencia que el backend de RRMM pueda resolver para el token técnico compartido con Comando. Los cuatro bindings deben resolver el mismo token esperado por Comando.

Los bindings usan `environment: DEVELOPMENT`, origen `SIC_RRMM`, destino `SGI_COM`, método `GET`, contrato `v1`, `baseUrl: https://apps.cajamarca.ec` y una ruta que incluye `/dev.comando`. La base y la ruta se concatenan sin repetir ese prefijo.

## Headers por consulta

```http
Authorization: Bearer <TOKEN_TECNICO_RRMM>
X-Correlation-Id: rrmm-prueba-001
X-Interconnection-Id: SIC_RRMM_SGI_COM_0002
X-Contract-Version: v1
```

El ejemplo es para compañías. Usar `0003`, `0004` o `0005` para los demás combos. También se acepta el ID versionado correspondiente, por ejemplo `SIC_RRMM_SGI_COM_0002_v001`. El ID de otro combo, el ID de interfaz `..._IF01` y el antiguo identificador global `SIC_RRMM_SGI_COM_0001_v001` devuelven 400 en estas cuatro rutas. La validación se hace después de comprobar la credencial técnica y antes de consultar los datos.

RRMM debe resolver en CORE la conexión correspondiente y sustituir todos los parámetros de su ruta: `personaId`, `companyId`, `clientId`, `pointId`, según el nivel. Los UUID se toman de las respuestas de los combos anteriores. Ver [rutas y ejemplos de respuesta](RRMM_PERSON_COMBOS.md).

## Credencial y despliegue

Comando conserva una sola configuración de autenticación: `SGI_RRMM_INBOUND_CREDENTIAL_REF`. No se necesitan cuatro tokens, nuevas variables, migraciones ni políticas de alcance adicionales. Si ya se usa OpenBao, se reutiliza el secreto y el permiso de lectura existentes; si se usa una variable de entorno, se conserva el token compartido existente. Una referencia registrada en CORE no modifica esta configuración de Comando.

Se requiere desplegar el backend actualizado y cambiar el consumidor RRMM para enviar el ID propio de cada consulta. Los cuatro registros de CORE se configuran y habilitan en DEVELOPMENT con sus referencias de credencial e instancia reales.

`SIC_RRMM_SGI_COM_0001_v001` conserva sus consultas históricas IF01/IF02 y la consulta anidada IF03. Las antiguas etiquetas IF04–IF07 del catálogo compartido quedan reemplazadas por las cuatro conexiones anteriores. Las interconexiones de salida `SGI_COM_SIC_RRMM_0001_v001` (tenencias) y `SGI_COM_SIC_RRMM_0002_v001` (handovers) no cambian.
