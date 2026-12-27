package com.cajamarca.sgi.comando.interconnections;

import java.util.Objects;

/**
 * Canonical ECOSYSTEM_INTERCONNECTION identifiers for SGI: Comando.
 *
 * SITC-NOM-001 v4.1:
 *   stable reference: ORIGEN_DESTINO_NNNN
 *   versioned ID:     ORIGEN_DESTINO_NNNN_vNNN
 *   interface ID:     ORIGEN_DESTINO_NNNN_IFNN
 *
 * Historical v3 IDs remain accepted only as transition aliases where an inbound
 * peer may still be sending them. New code and CORE bindings must use v4.1 IDs.
 */
public final class InterconnectionIds {
    private InterconnectionIds() {}

    // CORE. 0001 is frozen ecosystem-wide for Impulse rules (see SGI_OPR 0.14.0).
    public static final String CORE_IMPULSE_RULES = "SGI_COM_CORE_0001_v001";
    public static final String CORE_CONTEXT = "SGI_COM_CORE_0002_v001";
    public static final String CORE_RESOLVER = "SGI_COM_CORE_0003_v001";

    public static final String IDENT_AUTH = "SGI_COM_IDENT_0001_v001";
    public static final String IDENT_EMPLOYEE_QUERY = "IDENT_SGI_COM_0001_v001";
    /** SGI: Comando publica su catálogo de Roles en IDENT (login con IDENT). */
    public static final String IDENT_ROLES = "SGI_COM_IDENT_0002_v001";
    /** IDENT abre SGI: Comando desde su selector de Sistemas (lo usa IDENT, no SGI). */
    public static final String IDENT_PORTAL_ENTRY = "IDENT_SGI_COM_0002_v001";

    public static final String SIC_COM_RECONCILIATION = "SGI_COM_SIC_COM_0001_v001";
    // v003 is the active CORE binding for SIC_COM commercial events.
    public static final String SIC_COM_EVENTS = "SIC_COM_SGI_COM_0001_v003";
    // Keep v001 while upstream clients complete their migration to v003.
    public static final String COMPATIBLE_SIC_COM_EVENTS_V001 = "SIC_COM_SGI_COM_0001_v001";
    // SIC_CRM publica los mismos eventos comerciales con su propio origen (formato v4.1 ORIGEN_DESTINO_NNNN_vNNN).
    public static final String CRM_SIC_COM_EVENTS_V001 = "SIC_CRM_SGI_COM_0001_v001";

    public static final String RRHH_EMPLOYEE_CONTEXT = "SGI_COM_SIC_RRHH_0001_v001";
    public static final String RRHH_OPERATIONAL_LABOR_EVENTS = "SGI_COM_SIC_RRHH_0002_v001";
    public static final String DHO_MASTER_EVENTS = "SIC_DHO_SGI_COM_0001_v001";
    public static final String DHO_UNAVAILABILITY_EVENTS = "SIC_DHO_SGI_COM_0002_v001";
    public static final String DHO_PAYROLL_SHIFT_QUERY = "SIC_DHO_SGI_COM_0003_v001";
    /** Receptor local; el binding SIC:DHO debe registrarse/activarse en CORE. */
    public static final String DHO_EMPLOYEE_SEPARATIONS = "SIC_DHO_SGI_COM_0005_v001";
    /** Consulta puntual SGI:Comando -> SIC:DHO de la foto de perfil por persona_id. */
    public static final String DHO_EMPLOYEE_PHOTO = "SGI_COM_SIC_DHO_0002_v001";
    public static final String DHO_EMPLOYEE_PHOTO_INTERFACE = "SGI_COM_SIC_DHO_0002_IF01";
    /** Registro de sanciones finalizadas desde SGI Comando hacia SIC:DHO. */
    public static final String DHO_SANCTION_REGISTRATION = "SGI_COM_SIC_DHO_0001_v001";
    public static final String DHO_SANCTION_REGISTRATION_INTERFACE = "SGI_COM_SIC_DHO_0001_IF01";
    /** Consulta independiente del catálogo de reglamentos de sanción vigente en DHO. */
    public static final String DHO_SANCTION_CATALOG = "SGI_COM_SIC_DHO_0004_v001";
    public static final String DHO_SANCTION_CATALOG_INTERFACE = "SGI_COM_SIC_DHO_0004_IF01";
    /** Decisiones de sanciones por empleado desde SIC:DHO hacia SGI Comando. */
    public static final String DHO_SANCTION_DECISIONS = "SIC_DHO_SGI_COM_0004_v001";
    public static final String DHO_SANCTION_DECISIONS_INTERFACE = "SIC_DHO_SGI_COM_0004_IF01";
    /**
     * Constancia electrónica de un Comunicado Oficial (PDF firmado) desde SGI Comando hacia SIC:DHO, por persona_id.
     * Código provisional: confirmar con CORE antes de encender SGI_COMMUNICATION_DHO_SIGNED_ENABLED.
     */
    public static final String DHO_SIGNED_NOTICE = "SGI_COM_SIC_DHO_0003_v001";
    public static final String DHO_SIGNED_NOTICE_INTERFACE = "SGI_COM_SIC_DHO_0003_IF01";
    public static final String TRANSITIONAL_RRHH_MASTER_EVENTS = "SIC_RRHH_SGI_COM_0001_v001";
	public static final String RRHH_MASTER_EVENTS = "SIC_RRHH_SGI_COM_0001_v001";

    public static final String RRMM_EXPECTED_ASSETS = "SGI_COM_SIC_RRMM_0001_v001";
    public static final String RRMM_STATE_REPORTS = "SGI_COM_SIC_RRMM_0002_v001";
    /** Control de Activos de SIC:RRMM · listado paginado de activos identificados (solo lectura). */
    public static final String RRMM_ASSET_CONTROL_LIST = "SGI_COM_SIC_RRMM_0004_v001";
    /** Control de Activos de SIC:RRMM · ficha de un activo (control, asset, statusHistory, position). */
    public static final String RRMM_ASSET_CONTROL_DETAIL = "SGI_COM_SIC_RRMM_0005_v001";
    public static final String RRMM_POINT_POST_CATALOG = "SIC_RRMM_SGI_COM_0001_v001";
    public static final String RRMM_PERSON_COMPANIES = "SIC_RRMM_SGI_COM_0002_v001";
    public static final String RRMM_COMPANY_CLIENTS = "SIC_RRMM_SGI_COM_0003_v001";
    public static final String RRMM_CLIENT_POINTS = "SIC_RRMM_SGI_COM_0004_v001";
    public static final String RRMM_POINT_POSTS = "SIC_RRMM_SGI_COM_0005_v001";
    public static final String RRMM_POST_BY_CODE = "SIC_RRMM_SGI_COM_0006_v001";

    public static final String ATS_PUBLISHED_PACKAGE = "ATS_SGI_COM_0001_v001";
    public static final String ATS_OPERATIONAL_RECONCILIATION = "SGI_COM_ATS_0001_v001";

    public static final String SMC_OPERATIONAL_FACTS = "SGI_COM_SMC_0001_v003";
    public static final String SMC_KPI_QUERY = "SGI_COM_SMC_0002_v001";

    public static final String STC_CREATE_CASE = "SGI_COM_STC_0001_v001";
    public static final String STC_CASE_STATUS = "SGI_COM_STC_0002_v001";
    /** Callback STC -> SGI:Comando para finalizar una novedad por taskCode. */
    public static final String STC_NOVELTY_STATUS = "STC_SGI_COM_0001_v001";

    public static final String VISINT_REVIEW_REQUEST = "SGI_COM_VISINT_0001_v002";
    public static final String VISINT_REVIEW_RESULT = "SGI_COM_VISINT_0002_v001";

    public static final String OPR_RUNTIME_SYNC = "SGI_OPR_SGI_COM_0001_v001";
    public static final String OPR_EXECUTION_SUBMISSION = "SGI_OPR_SGI_COM_0002_v001";

    // SGI: Client Command Center (SGI_CCC): una interconexión por servicio de lectura (CR-SGI_COM-0001).
    public static final String CCC_OPERATIONAL_ITEMS = "SGI_CCC_SGI_COM_0001_v001";
    public static final String CCC_POINTS = "SGI_CCC_SGI_COM_0002_v001";
    public static final String CCC_STAFFING = "SGI_CCC_SGI_COM_0003_v001";
    public static final String CCC_ORDERS = "SGI_CCC_SGI_COM_0004_v001";
    public static final String CCC_LOGBOOK_RECORDS = "SGI_CCC_SGI_COM_0005_v001";
    public static final String CCC_SECURITY_COMPONENTS = "SGI_CCC_SGI_COM_0006_v001";
    public static final String CCC_LIVE_VIDEO = "SGI_CCC_SGI_COM_0007_v001";
    public static final String CCC_EVIDENCE_URL = "SGI_CCC_SGI_COM_0008_v001";
    public static final String CCC_SITE_PLAN = "SGI_CCC_SGI_COM_0009_v001";
    public static final String CCC_POINT_CHAT_HISTORY = "SGI_CCC_SGI_COM_0010_v001";
    public static final String CCC_POINT_CHAT_SEND = "SGI_CCC_SGI_COM_0011_v001";
    public static final String CCC_INCIDENT_CATALOG = "SGI_CCC_SGI_COM_0012_v001";
    public static final String CCC_INCIDENT_CREATE = "SGI_CCC_SGI_COM_0013_v001";
    public static final String CCC_INCIDENT_PHOTO = "SGI_CCC_SGI_COM_0014_v001";
    public static final String CCC_INCIDENT_REQUESTS = "SGI_CCC_SGI_COM_0015_v001";
    /** IF17 Adjuntos del chat del Punto: subir (multipart) y URL firmada de descarga (docs/PLAN_COMUNICACION_SGI_CLIENTE.md). */
    public static final String CCC_COMMUNICATION_ATTACHMENTS = "SGI_CCC_SGI_COM_0017_v001";
    // 0018 (Gestión) y 0019 (Fotos) siguen reservadas para Comunicación.
    public static final String CCC_MONITOR_ASSIGNMENT = "SGI_CCC_SGI_COM_0016_v001";
    public static final String CLIENT_PROPOSAL_SUBMISSION = "SGI_CLT_SGI_COM_0002_v001";

    // Cajamarca PATRIÆ (CJM_CON) lee datos operativos de SGI Comando (CR-CJM_CON-0003): token M2M de IDENT, program_code CJM_CON.
    // No confundir con CM_CON (app LEGADO «Cajamarca Conmigo»), de más abajo.
    public static final String CJM_CON_CURRENT_ASSIGNMENT = "CJM_CON_SGI_COM_0001_v001";
    public static final String CJM_CON_OPERATIONAL_HISTORY = "CJM_CON_SGI_COM_0002_v001";
    public static final String CJM_CON_SHIFTS_SUMMARY = "CJM_CON_SGI_COM_0003_v001";
    public static final String CJM_CON_COMPANIES = "CJM_CON_SGI_COM_0004_v001";
    public static final String CJM_CON_CURRENT_ASSIGNMENTS = "CJM_CON_SGI_COM_0005_v001";

    public static final String CM_CON_SHIFT_CONFIRMATION_REQUEST = "SGI_COM_CM_CON_0001_v001";
    public static final String CM_CON_SHIFT_CONFIRMATION_STATUS = "SGI_COM_CM_CON_0002_v001";

    // v3 aliases: compatibility only; never use for new CORE definitions/bindings.
    public static final String LEGACY_SIC_COM_EVENTS = "SIC_COM__SGI_COM__00001__V0001";
    public static final String LEGACY_RRHH_MASTER_EVENTS = "SIC_RRHH__SGI_COM__00001__V0001";

    public static boolean matches(String supplied, String canonical, String... legacyAliases) {
        if (Objects.equals(supplied, canonical)) return true;
        if (legacyAliases == null) return false;
        for (String alias : legacyAliases) {
            if (Objects.equals(supplied, alias)) return true;
        }
        return false;
    }
}
