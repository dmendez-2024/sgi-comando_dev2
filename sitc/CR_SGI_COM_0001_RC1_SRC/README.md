# SGI_COM RC1 — CR-SGI_COM-0001 — COMPONENT_DELTA

**Paquete:** `SGI_COM-RC1-CR-SGI_COM-0001-20261128-COMPONENT-DELTA` · **Norma:** SITC-NOM-001 v4.1 · **Baseline de código:** `PROD_COMANDO_2_27-11-2026.zip` (sha256:4c97009633454c54947fd84418b051700945c50ad8ca07620cebb78ed7282957)

## Propósito

SGI_COM implementa la API de solo lectura que consume SGI: Client Command Center (SGI_CLT RC1). Es la interconexión `SGI_CLT_SGI_COM_0001_v001`, que ya estaba declarada en DESIGN con una sola interfaz.

## Alcance

- `SGI_CLT_SGI_COM_0001_v001`: estado `DESIGN` → `UAT`; 1 → 9 interfaces (IF01 conserva su ruta; IF02–IF09 son nuevas).
- `initialConfiguration.AUTH_TYPE`: `OAUTH2_CLIENT_CREDENTIALS` (token M2M de IDENT). `HOST` y `CREDENTIAL_REF` siguen pendientes por Instancia PE: no se inventan valores.
- Programas incluidos solo como referencia: `SGI_CLT` (sin cambios; su cambio de nombre y origen viene en el delta del CCC, CR-CORE-0005) y `SGI_COM` (versión 1.2.0-RC1).
- Interconexiones nuevas: 0. Modificadas: 1. Retiradas: 0.

## Contenido

- `manifest.json`
- `architecture.json`
- `core-normalized.json`
- `README.md`

## Importación en CORE

1. Cargar como **ESCENARIO** con PREVIEW/MERGE.
2. Preview esperado: `SGI_CLT_SGI_COM_0001` → UPDATE; `SGI_CLT_SGI_COM_0001_IF01` → UPDATE; `IF02`–`IF09` → CREATE; `SGI_COM` → UPDATE (versión); `SGI_CLT` → NO_CHANGE.
3. No activa ni modifica bindings productivos. No contiene secretos.
4. Requiere la aprobación formal de CR-SGI_COM-0001 antes de promover a VIGENTE.

Contrato: `docs/interconnections/SGI_CLT_SGI_COM_0001_v001.openapi.yaml`. Detalle: `docs/CLIENT_API_V1.md`.
