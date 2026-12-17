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
import java.time.*;
import java.util.*;

@ApplicationScoped
public class SmcSkillPointsService {
    @Inject EntityManager em;
    static final Set<String> SKILLS=Set.of("Asistencia","Control de Acceso","Patrullas Operativas",
        "Criterio Operativo","Condición Táctica","Porte Cajamarca","Liderazgo","Atención al Cliente");
    public record Event(UUID eventId, UUID tenant, long personId, LocalDate cutoff,
                        YearMonth period, Instant calculatedAt) {}
    public record Outcome(UUID eventId, String status, boolean duplicate) {}

    static Event parse(JsonNode body) {
        try {
            if(body==null || !body.isObject()) throw new IllegalArgumentException();
            UUID event=UUID.fromString(text(body,"eventId")), tenant=UUID.fromString(text(body,"instanceCountryId"));
            JsonNode person=body.path("personId");
            if(!person.isIntegralNumber() || !person.canConvertToLong() || person.longValue()<=0) throw new IllegalArgumentException();
            if(body.hasNonNull("employeeId")) text(body,"employeeId");
            text(body,"jobTitle"); LocalDate cutoff=LocalDate.parse(text(body,"cutoffDate"));
            YearMonth period=YearMonth.parse(text(body,"periodId"));
            JsonNode rate=body.path("impulsesPerPh"), max=body.path("maxPh"), skills=body.path("skills");
            if(!rate.isIntegralNumber() || !rate.canConvertToInt() || rate.intValue()<=0
               || !max.isNumber() || max.decimalValue().compareTo(BigDecimal.valueOf(5))!=0
               || !skills.isArray() || skills.size()!=8) throw new IllegalArgumentException();
            Set<String> found=new HashSet<>();
            for(JsonNode skill:skills) {
                String name=text(skill,"skill"); JsonNode impulses=skill.path("impulses"), ph=skill.path("ph");
                if(!SKILLS.contains(name) || !found.add(name) || !impulses.isNumber() || !ph.isNumber()
                   || impulses.decimalValue().signum()<0 || impulses.decimalValue().stripTrailingZeros().scale()>2
                   || ph.decimalValue().signum()<0 || ph.decimalValue().compareTo(BigDecimal.valueOf(5))>0
                   || ph.decimalValue().stripTrailingZeros().scale()>3) throw new IllegalArgumentException();
            }
            return new Event(event,tenant,person.longValue(),cutoff,period,OffsetDateTime.parse(text(body,"calculatedAt")).toInstant());
        } catch(RuntimeException invalid) { throw new BadRequestException("Datos de PH de habilidades inválidos."); }
    }
    private static String text(JsonNode n,String key) {
        JsonNode value=n.get(key); if(value==null || !value.isTextual() || value.textValue().isBlank()) throw new IllegalArgumentException();
        return value.textValue();
    }

    @Transactional
    public Outcome receive(Event event, JsonNode body) {
        List<?> employees=em.createNativeQuery("""
            select employee_id from employee_operational_snapshot
            where instance_country_id=:t and persona_id=:person for update
            """).setParameter("t",event.tenant()).setParameter("person",event.personId()).getResultList();
        if(employees.isEmpty()) throw new NotFoundException("La persona no está vinculada a un empleado en esta instancia.");
        UUID employee=(UUID)employees.getFirst();
        int inserted=em.createNativeQuery("""
            insert into smc_skill_points_event(event_id,instance_country_id,persona_id,employee_id,cutoff_date,period_id,calculated_at,payload)
            values(:id,:t,:person,:employee,:cutoff,:period,:at,cast(:payload as jsonb)) on conflict(event_id) do nothing
            """).setParameter("id",event.eventId()).setParameter("t",event.tenant()).setParameter("person",event.personId())
            .setParameter("employee",employee).setParameter("cutoff",event.cutoff()).setParameter("period",event.period().toString())
            .setParameter("at",event.calculatedAt()).setParameter("payload",body.toString()).executeUpdate();
        if(inserted==0) {
            Object equal=em.createNativeQuery("select payload=cast(:payload as jsonb) from smc_skill_points_event where event_id=:id")
                .setParameter("payload",body.toString()).setParameter("id",event.eventId()).getSingleResult();
            if(!Boolean.TRUE.equals(equal)) throw new ClientErrorException("eventId reutilizado con otros datos.",409);
            return new Outcome(event.eventId(),"DUPLICATE",true);
        }
        List<?> latest=em.createNativeQuery("""
            select e.payload->>'calculatedAt',c.event_id
            from smc_skill_points_current c join smc_skill_points_event e on e.event_id=c.event_id
            where c.instance_country_id=:t and c.persona_id=:person
            """).setParameter("t",event.tenant()).setParameter("person",event.personId()).getResultList();
        if(!latest.isEmpty()) {
            Object[] row=(Object[])latest.getFirst(); Instant previous=OffsetDateTime.parse((String)row[0]).toInstant();
            if(previous.isAfter(event.calculatedAt())) return new Outcome(event.eventId(),"STALE",false);
            if(previous.equals(event.calculatedAt())) {
                boolean equal=Boolean.TRUE.equals(em.createNativeQuery("""
                    select (payload - 'eventId') = (cast(:payload as jsonb) - 'eventId')
                    from smc_skill_points_event where event_id=:id
                    """).setParameter("payload",body.toString()).setParameter("id",row[1]).getSingleResult());
                if(equal) return new Outcome(event.eventId(),"STALE",false);
                throw new ClientErrorException("Dos eventos tienen la misma fecha de cálculo y datos diferentes.",409);
            }
        }
        em.createNativeQuery("""
            insert into smc_skill_points_current(instance_country_id,persona_id,employee_id,event_id,cutoff_date,period_id,calculated_at,skills)
            values(:t,:person,:employee,:id,:cutoff,:period,:at,cast(:skills as jsonb))
            on conflict(instance_country_id,persona_id) do update set employee_id=excluded.employee_id,event_id=excluded.event_id,
              cutoff_date=excluded.cutoff_date,period_id=excluded.period_id,calculated_at=excluded.calculated_at,
              skills=excluded.skills,updated_at=current_timestamp
            """).setParameter("t",event.tenant()).setParameter("person",event.personId()).setParameter("employee",employee)
            .setParameter("id",event.eventId()).setParameter("cutoff",event.cutoff()).setParameter("period",event.period().toString())
            .setParameter("at",event.calculatedAt()).setParameter("skills",body.path("skills").toString()).executeUpdate();
        em.createNativeQuery("update smc_skill_points_event set applied=true where event_id=:id").setParameter("id",event.eventId()).executeUpdate();
        return new Outcome(event.eventId(),"APPLIED",false);
    }
}
