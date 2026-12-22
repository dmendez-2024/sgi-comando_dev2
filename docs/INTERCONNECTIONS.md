# SGI: Comando — ECOSYSTEM_INTERCONNECTIONS canónicas

**Norma:** SITC-NOM-001 v4.1  
**RC:** P0/P1 2026-09-27  
**Baseline de código:** SISTEMAS commit `8c528e8` (2026-09-25).

## Nomenclatura

- Referencia estable: `ORIGEN_DESTINO_NNNN`
- ID versionado: `ORIGEN_DESTINO_NNNN_vNNN`
- Interface: `ORIGEN_DESTINO_NNNN_IFNN`
- Los IDs v3 con doble guion bajo/cinco dígitos/`V0001` se conservan únicamente en `legacyConnectionIds` para transición.
- El código nuevo, headers nuevos y bindings CORE deben utilizar IDs v4.1.

## Catálogo vigente

| # | ID versionado | Origen técnico | Destino | Propósito | Estado | Lado destino |
|---:|---|---|---|---|---|---|
| 1 | `SGI_COM_CORE_0001_v001` | SGI_COM | CORE | Consume the effective versioned Impulse rules applicable to the SGI: Comando Instancia PE. | DESIGN | DESIGN |
| 2 | `SGI_COM_CORE_0002_v001` | SGI_COM | CORE | Resolve transversal Instance/Country context and master catalogs required by SGI: Comando. | UAT | BLOCKED |
| 3 | `SGI_COM_CORE_0003_v001` | SGI_COM | CORE | Resolve the effective binding of any interconnection by interconnectionId + Instancia PE + environment. | UAT | BLOCKED |
| 4 | `SGI_COM_IDENT_0001_v001` | SGI_COM | IDENT | Validate service/user identity and obtain authorization context for SGI: Comando. | DESIGN | BLOCKED |
| 5 | `SGI_COM_SIC_COM_0001_v001` | SGI_COM | SIC_COM | Reconcile the commercial master required for physical-security operation. | DESIGN | MANUAL_PENDING |
| 6 | `SIC_COM_SGI_COM_0001_v001` | SIC_COM | SGI_COM | Notify SGI: Comando of commercial Service/Point/Post lifecycle changes. | UAT | READY |
| 7 | `SGI_COM_SIC_RRHH_0001_v001` | SGI_COM | SIC_RRHH | Read employee operational context for territory, assignments and supervision. | DESIGN | MANUAL_PENDING |
| 8 | `SGI_COM_SIC_RRHH_0002_v001` | SGI_COM | SIC_RRHH | Submit auditable operational labor events produced by SGI. | DESIGN | MANUAL_PENDING |
| 9 | `SIC_DHO_SGI_COM_0001_v001` | SIC_DHO | SGI_COM | Synchronize active Seguridad Física personnel and their authoritative Persona–Compañía relationship into SGI: Comando. | UAT | UAT_PARTIAL |
| 10 | `SGI_COM_SIC_RRMM_0001_v001` | SGI_COM | SIC_RRMM | Read holdings for an operational Position; identified assets feed Relevo and other balances remain visible separately. | UAT_PARTIAL | BLOCKED |
| 11 | `SIC_RRMM_SGI_COM_0001_v001` | SIC_RRMM | SGI_COM | Provide SIC_RRMM with operational Company Point/Post catalog for MARE requirements. | UAT | BLOCKED |
| 12 | `ATS_SGI_COM_0001_v001` | ATS | SGI_COM | Deliver a published .ats security architecture package to SGI: Comando/REGESEP. | UAT | READY |
| 13 | `SGI_COM_ATS_0001_v001` | SGI_COM | ATS | Reconcile operational observations about security components/vulnerabilities with ATS design. | DESIGN | BLOCKED |
| 14 | `SGI_COM_SMC_0001_v003` | SGI_COM | SMC | Publish normalized operational facts used by SMC to calculate ID/KPIs. | DESIGN | MANUAL_PENDING |
| 15 | `SGI_COM_SMC_0002_v001` | SGI_COM | SMC | Read current employee ID/KPIs used by Assignments and operational views. | DESIGN | MANUAL_PENDING |
| 16 | `SGI_COM_STC_0001_v001` | SGI_COM | STC | Create a work/case in STC for Incidents, Requirements and Activities while preserving SGI origin. | DESIGN | MANUAL_PENDING |
| 17 | `SGI_COM_STC_0002_v001` | SGI_COM | STC | Read workflow status/progress/closure for an SGI-originated STC case. | DESIGN | MANUAL_PENDING |
| 18 | `SGI_COM_VISINT_0001_v001` | SGI_COM | VISINT | Submit task evidence/photos for visual validation by VISINT. | DESIGN | MANUAL_PENDING |
| 19 | `SGI_COM_VISINT_0002_v001` | SGI_COM | VISINT | Read VISINT review result for Impulse eligibility and audit. | DESIGN | MANUAL_PENDING |
| 20 | `SGI_OPR_SGI_COM_0001_v001` | SGI_OPR | SGI_COM | Synchronize the mobile operator runtime context/configuration required for the active assignment. BIT-INT-001 RC1 exposes only active Bitácora configuration for the assigned post. | UAT_PARTIAL | READY |
| 21 | `SGI_OPR_SGI_COM_0002_v001` | SGI_OPR | SGI_COM | Submit idempotent operational executions, novelties and evidence captured by SGI: Operador. | UAT_PARTIAL | READY |
| 22 | `SGI_CLT_SGI_COM_0001_v001` | SGI_CLT | SGI_COM | Read client-visible operational information after SGI moderation/authorization. | DESIGN | BLOCKED |
| 23 | `SGI_CLT_SGI_COM_0002_v001` | SGI_CLT | SGI_COM | Submit client-originated Consigna proposals, incidents or requirements for SGI moderation/routing. | DESIGN | BLOCKED |
| 24 | `SGI_COM_CM_CON_0001_v001` | SGI_COM | CM_CON | Request pre-shift attendance confirmation through Cajamarca Conmigo/IVR capability. | DESIGN | MANUAL_PENDING |
| 25 | `SGI_COM_CM_CON_0002_v001` | SGI_COM | CM_CON | Read the result of a pre-shift attendance confirmation. | DESIGN | MANUAL_PENDING |
| 26 | `SGI_COM_SIC_DHO_0001_v001` | SGI_COM | SIC_DHO | Submit finalized incident sanctions for the DHO approval or rejection workflow. | DEVELOPMENT | MANUAL_PENDING |

La tabla anterior corresponde a la baseline P0/P1.

### Cajamarca PATRIÆ (CJM_CON)

Pedido CR-CJM_CON-0003 (2026-12-21). Son cinco servicios de solo lectura en `/api/v1/integration/cjm-con`, una interconexión por URL (CORE no maneja interfaces). CJM_CON entra con un token M2M de IDENT: `program_code CJM_CON` y el scope de la interconexión en `groups`. No hay token estático. Contrato: [INTEGRACION_CJM_CON.md](INTEGRACION_CJM_CON.md). No es la app LEGADO CM_CON (filas 24 y 25).

| ID versionado | Origen | Destino | Propósito | Estado | Lado destino |
|---|---|---|---|---|---|
| `CJM_CON_SGI_COM_0001_v001` | CJM_CON | SGI_COM | Read the current assignment of a person (company, client, point, post, shift of today). | DESIGN | READY |
| `CJM_CON_SGI_COM_0002_v001` | CJM_CON | SGI_COM | Read the operational history of a person (company, point and rotation changes). | DESIGN | READY |
| `CJM_CON_SGI_COM_0003_v001` | CJM_CON | SGI_COM | Read shifts planned, shifts worked and hours worked in a period. | DESIGN | READY |
| `CJM_CON_SGI_COM_0004_v001` | CJM_CON | SGI_COM | Read the operational companies of the Instance and their active points. | DESIGN | READY |
| `CJM_CON_SGI_COM_0005_v001` | CJM_CON | SGI_COM | Read the current company, point and status of up to 100 persons. | DESIGN | READY |

Para que pasen a UAT falta crearlas en CORE, con sus bindings, y crear en IDENT el cliente `cjm-con-to-sgi-com`.

### Incidentes del CCC

| ID versionado | Método | Ruta relativa a `/api/v1/client/incidents` |
|---|---|---|
| `SGI_CCC_SGI_COM_0012_v001` | GET | `/catalog` |
| `SGI_CCC_SGI_COM_0013_v001` | POST | Ruta base |
| `SGI_CCC_SGI_COM_0014_v001` | POST | `/{reportId}/photo` |
| `SGI_CCC_SGI_COM_0015_v001` | GET | `/requests` |
| `SGI_CCC_SGI_COM_0015_v001` | GET | `/requests/{clientRequestId}` |

### Monitorista del CCC

| ID versionado | Método | Ruta |
|---|---|---|
| `SGI_CCC_SGI_COM_0016_v001` | GET | `/api/v1/client/monitor` |

Reparto equitativo de monitoristas de turno a los usuarios del CCC (`client_monitor_assignment`). 0017–0019 quedan reservadas para Comunicación.

El catálogo del backend contiene **57 interconexiones y 67 interfaces**. El delta de incidentes aporta 4 interconexiones y 5 operaciones HTTP. Se distribuye en `sitc/SGI_COM-CCC-INCIDENTES-COMPONENT_DELTA.sitcpack` para revisión en CORE.

## Reglas de Impulsos

`SGI_COM_CORE_0001_v001` es la interconexión canónica para reglas de Impulsos.

- **CORE:** System of Record de reglas versionadas: elegibilidad, habilidad, condiciones, probabilidad, cantidad y vigencia.
- **SGI_COM PE:** aplica las reglas a los hechos recibidos desde SGI_OPR y es SoR del ledger/saldo de Impulsos por Operador.
- **SGI_OPR:** produce hechos operativos; no mantiene el saldo autoritativo.
- Otros sistemas consultan el saldo/ledger a SGI_COM PE.

## Inbound ya presentes en la baseline de SISTEMAS

- `SIC_COM_SGI_COM_0001_v001`: catálogo comercial, con recibo idempotente.
- `SIC_DHO_SGI_COM_0001_v001`: sincronización de empleado con auth por `credential_ref`, idempotencia persistente y resolución de Compañía fuente. Hasta que SIC:DHO homologue `companyCoreCatalogId` o `companyCode`, las altas nuevas que omiten ambos usan temporalmente Kaibil; una Compañía explícita tiene prioridad.
- `SGI_OPR_SGI_COM_0002_v001`: relevo/evidencia UAT parcialmente implementado.

## Seguridad

- Ningún secreto efectivo se guarda en SITC, código portable o MD.
- `credential_ref` se resuelve en runtime.
- CORE gobierna/resuelve ECOSYSTEM_INTERCONNECTION por Instancia PE + ambiente, pero no es proxy obligatorio de tráfico.
- `X-Correlation-Id`, `X-Interconnection-Id` y `X-Contract-Version` deben acompañar contratos que los definan.
- Aliases v3 se aceptan solo durante transición; deben retirarse cuando ambos extremos estén homologados a v4.1.

## Sin EVC

Esta RC no crea ni modifica EVC/Eventos de Cumplimiento.
