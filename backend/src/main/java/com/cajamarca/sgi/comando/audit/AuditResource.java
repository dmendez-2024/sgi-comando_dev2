package com.cajamarca.sgi.comando.audit;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Pantalla Auditoría: decisiones registradas sobre sanciones e incidentes (audit_event), dentro de las compañías
 * del alcance del usuario. Solo lectura.
 */
@Path("/api/audit")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
public class AuditResource {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    private static final int MAX_DAYS = 92;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    public record AuditRow(long id, Instant occurredAt, String module, String eventType, String action, String actor,
                           String actorRole, boolean human, String previousStatus, String resultingStatus, String comment,
                           UUID entityId, String reference, String subject, String severity, String companyName,
                           String pointName) {}

    /**
     * module: SANCTION | INCIDENT (vacío: ambos). human=true: solo decisiones humanas. from/to: fechas (yyyy-MM-dd),
     * por defecto los últimos 30 días, máximo 92. q: busca en actor, referencia, agente y comentario.
     */
    @GET @Path("/events")
    public List<AuditRow> events(@QueryParam("module") String module, @QueryParam("human") Boolean human,
                                 @QueryParam("from") String from, @QueryParam("to") String to, @QueryParam("q") String q) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        LocalDate end = date(to, LocalDate.now(ZONE));
        LocalDate start = date(from, end.minusDays(30));
        if (start.isAfter(end)) throw new BadRequestException("La fecha inicial es posterior a la final.");
        if (start.plusDays(MAX_DAYS).isBefore(end)) throw new BadRequestException("El rango máximo es de " + MAX_DAYS + " días.");
        String mod = module == null || module.isBlank() ? null : module.trim().toUpperCase(Locale.ROOT);
        if (mod != null && !Set.of(AuditLog.ENTITY_SANCTION, AuditLog.ENTITY_INCIDENT).contains(mod))
            throw new BadRequestException("Módulo inválido.");
        String text = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase(Locale.ROOT) + "%";

        var query = em.createNativeQuery("""
            select a.id,a.occurred_at,a.entity_type,a.event_type,p->>'action',p->>'actor',p->>'actorRole',
                   coalesce((p->>'human')::boolean,false),p->>'previousStatus',p->>'resultingStatus',p->>'comment',a.entity_id,
                   case when a.entity_type='SANCTION' then 'Sanción ' || case s.origin_type when 'SUPERVISION' then 'de supervisión'
                        when 'INCIDENT' then 'de incidente' else 'del sistema' end else i.code end,
                   case when a.entity_type='SANCTION' then coalesce(ae.full_name,'Agente sin ficha')
                        else coalesce(cast(i.payload_json as jsonb)->>'title','Incidente') end,
                   coalesce(s.severity,p->>'severity'),co.name,coalesce(pt.name,cp.name)
            from audit_event a
            cross join lateral (select cast(a.payload_json as jsonb) p) j
            left join sanction s on a.entity_type='SANCTION' and s.id=a.entity_id and s.instance_country_id=a.instance_country_id
            left join employee_operational_snapshot ae on ae.instance_country_id=s.instance_country_id and ae.employee_id=s.employee_id
            left join incident_notification i on a.entity_type='INCIDENT' and i.id=a.entity_id and i.instance_country_id=a.instance_country_id
            left join point pt on pt.id=coalesce(s.point_id,i.point_id) and pt.instance_country_id=a.instance_country_id
            left join coordination_post cp on cp.instance_country_id=a.instance_country_id
                and cast(cp.id as text)=coalesce(cast(s.coordination_post_id as text),cast(i.payload_json as jsonb)->>'coordinationPostId')
            left join company co on co.id=coalesce(pt.company_id,cp.company_id,i.company_id) and co.instance_country_id=a.instance_country_id
            where a.instance_country_id=:tenant and a.entity_type in ('SANCTION','INCIDENT')
              and coalesce(pt.company_id,cp.company_id,i.company_id) in (:companies)
              and a.occurred_at>=:start and a.occurred_at<:end
              and (cast(:module as varchar) is null or a.entity_type=:module)
              and (not :human or coalesce((p->>'human')::boolean,false))
              and (cast(:q as varchar) is null or lower(concat_ws(' ',p->>'actor',p->>'comment',i.code,ae.full_name,pt.name,cp.name)) like :q)
            order by a.occurred_at desc,a.id desc
            limit 1000
            """)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("start", start.atStartOfDay(ZONE).toInstant()).setParameter("end", end.plusDays(1).atStartOfDay(ZONE).toInstant())
            .setParameter("module", mod).setParameter("human", Boolean.TRUE.equals(human)).setParameter("q", text);
        @SuppressWarnings("unchecked") List<Object[]> rows = query.getResultList();
        return rows.stream().map(r -> new AuditRow(((Number) r[0]).longValue(), instant(r[1]), str(r[2]), str(r[3]), str(r[4]),
            str(r[5]), str(r[6]), Boolean.TRUE.equals(r[7]), str(r[8]), str(r[9]), str(r[10]), uuid(r[11]), str(r[12]),
            str(r[13]), str(r[14]), str(r[15]), str(r[16]))).toList();
    }

    private static LocalDate date(String value, LocalDate fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return LocalDate.parse(value.trim()); }
        catch (DateTimeParseException e) { throw new BadRequestException("Fecha inválida: " + value); }
    }

    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        return Instant.parse(v.toString());
    }
}
