package com.cajamarca.sgi.comando.smc;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.NotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@ApplicationScoped
public class SmcPerformanceIndexService {
    @Inject EntityManager em;
    public record Event(UUID eventId, UUID instanceCountryId, long personId, String employeeId,
                        String periodId, String periodStatus, BigDecimal idScore, String reason, Instant calculatedAt) {}
    public record Outcome(UUID eventId, String status, boolean duplicate) {}

    static Event parse(JsonNode n) {
        try {
            if (n==null || !n.isObject()) throw new IllegalArgumentException();
            UUID id=UUID.fromString(requiredText(n,"eventId")), tenant=UUID.fromString(requiredText(n,"instanceCountryId"));
            JsonNode person=n.path("personId"), score=n.path("idScore"), scale=n.path("scale");
            if (!person.isIntegralNumber() || !person.canConvertToLong() || person.longValue()<=0
                || !score.isNumber() || score.decimalValue().compareTo(BigDecimal.ZERO)<0
                || score.decimalValue().compareTo(BigDecimal.valueOf(100))>0
                || score.decimalValue().stripTrailingZeros().scale()>1
                || !scale.isIntegralNumber() || !scale.canConvertToInt() || scale.intValue()!=100) throw new IllegalArgumentException();
            String employee=null;
            if (n.hasNonNull("employeeId")) employee=requiredText(n,"employeeId");
            String period=requiredText(n,"periodId"); YearMonth.parse(period);
            String status=requiredText(n,"periodStatus"), reason=requiredText(n,"reason");
            if (!Set.of("ABIERTO","CONGELADO").contains(status) || !Set.of("CARGA_INICIAL","HECHO","CAMBIO_PERIODO","REENVIO").contains(reason)) throw new IllegalArgumentException();
            Instant at=OffsetDateTime.parse(requiredText(n,"calculatedAt")).toInstant();
            return new Event(id,tenant,person.longValue(),employee,period,status,score.decimalValue(),reason,at);
        } catch (RuntimeException e) { throw new BadRequestException("Datos del índice SMC inválidos."); }
    }
    private static String requiredText(JsonNode n,String field) {
        JsonNode v=n.get(field); if(v==null || !v.isTextual() || v.textValue().isBlank()) throw new IllegalArgumentException(); return v.textValue();
    }

    @Transactional
    public Outcome receive(Event event, JsonNode body) {
        List<?> employees=em.createNativeQuery("""
            select employee_id from employee_operational_snapshot
            where instance_country_id=:tenant and persona_id=:person for update
            """).setParameter("tenant",event.instanceCountryId()).setParameter("person",event.personId()).getResultList();
        if(employees.isEmpty()) throw new NotFoundException("La persona no está vinculada a un empleado en esta instancia.");
        UUID employee=UUID.fromString(employees.getFirst().toString());
        if(event.employeeId()!=null && !employee.toString().equalsIgnoreCase(event.employeeId()))
            throw new ClientErrorException("personId y employeeId corresponden a empleados distintos.",409);
        int inserted=em.createNativeQuery("""
            insert into smc_performance_index_event(event_id,instance_country_id,persona_id,employee_id,period_id,period_status,score,calculated_at,reason,payload,applied)
            values(:id,:tenant,:person,:employee,:period,:status,:score,:at,:reason,cast(:payload as jsonb),false)
            on conflict (event_id) do nothing
            """).setParameter("id",event.eventId()).setParameter("tenant",event.instanceCountryId())
            .setParameter("person",event.personId()).setParameter("employee",employee).setParameter("period",event.periodId())
            .setParameter("status",event.periodStatus()).setParameter("score",event.idScore()).setParameter("at",event.calculatedAt())
            .setParameter("reason",event.reason()).setParameter("payload",body.toString()).executeUpdate();
        if(inserted==0) {
            Object equal=em.createNativeQuery("select payload=cast(:payload as jsonb) from smc_performance_index_event where event_id=:id")
                .setParameter("payload",body.toString()).setParameter("id",event.eventId()).getSingleResult();
            if(!Boolean.TRUE.equals(equal)) throw new ClientErrorException("eventId reutilizado con otros datos.",409);
            return new Outcome(event.eventId(),"DUPLICATE",true);
        }
        List<?> latest=em.createNativeQuery("""
            select calculated_at,score,period_id,period_status from smc_performance_index_event
            where instance_country_id=:tenant and persona_id=:person and applied=true
            order by calculated_at desc limit 1
            """).setParameter("tenant",event.instanceCountryId()).setParameter("person",event.personId()).getResultList();
        if(!latest.isEmpty()) {
            Object[] row=(Object[])latest.getFirst(); Object value=row[0];
            Instant at=value instanceof Instant t?t:value instanceof java.time.OffsetDateTime t?t.toInstant():((java.sql.Timestamp)value).toInstant();
            if(at.equals(event.calculatedAt())) {
                if (((BigDecimal)row[1]).compareTo(event.idScore())==0 && row[2].equals(event.periodId()) && row[3].equals(event.periodStatus()))
                    return new Outcome(event.eventId(),"STALE",false);
                throw new ClientErrorException("Dos eventos tienen la misma fecha de cálculo y resultados diferentes.",409);
            }
            if(at.isAfter(event.calculatedAt())) return new Outcome(event.eventId(),"STALE",false);
        }
        em.createNativeQuery("update employee_operational_snapshot set id_score=:score,updated_at=current_timestamp where instance_country_id=:tenant and employee_id=:employee")
            .setParameter("score",event.idScore().movePointLeft(1)).setParameter("tenant",event.instanceCountryId()).setParameter("employee",employee).executeUpdate();
        em.createNativeQuery("update smc_performance_index_event set applied=true where event_id=:id")
            .setParameter("id",event.eventId()).executeUpdate();
        return new Outcome(event.eventId(),"APPLIED",false);
    }
}
