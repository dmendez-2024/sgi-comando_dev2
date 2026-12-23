package com.cajamarca.sgi.comando.smc;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.postconfig.PostOperationalConfig;
import com.fasterxml.jackson.databind.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.math.*;
import java.time.*;
import java.util.*;

/** Read models: never copies PH into the legacy one-decimal snapshot tables. */
@ApplicationScoped
public class SkillProfiles {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    public record Source(String system, UUID eventId, LocalDate cutoffDate, String periodId, Instant calculatedAt) {}
    public static class Values {
        public BigDecimal skillAccess, skillPatrol, skillObservation, skillTactical,
            skillCustomer, skillCommunication, skillDiscipline, skillResponse;
        public BigDecimal[] values() { return new BigDecimal[]{skillAccess,skillPatrol,skillObservation,skillTactical,
            skillCustomer,skillCommunication,skillDiscipline,skillResponse}; }
    }
    public static class EmployeeSkills extends Values {
        public UUID employeeId;
        public Source source;
    }
    public static class Requirements extends Values {
        public UUID postId, configId;
        // Operational post configuration has no preferred-role field.
        public String requiredRoleCode;
        public Instant updatedAt;
    }
    public EmployeeSkills employee(UUID id) { return id==null?null:employees(Set.of(id)).get(id); }
    public Requirements requirement(UUID id) { return id==null?null:requirements(Set.of(id)).get(id); }

    public Map<UUID,EmployeeSkills> employees(Collection<UUID> ids) {
        if(ids.isEmpty()) return Map.of();
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("select c.employee_id,c.event_id,c.cutoff_date,c.period_id,c.calculated_at,cast(c.skills as text) "
            +"from smc_skill_points_current c join employee_operational_snapshot e on e.instance_country_id=c.instance_country_id "
            +"and e.persona_id=c.persona_id and e.employee_id=c.employee_id where c.instance_country_id=:tenant and c.employee_id in (:ids)")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",ids).getResultList();
        Map<UUID,EmployeeSkills> out=new HashMap<>();
        for(Object[] r:rows) {
            EmployeeSkills s=decode(r[5].toString());
            if(s==null) continue;
            s.employeeId=(UUID)r[0];
            LocalDate cutoff=r[2] instanceof LocalDate d?d:((java.sql.Date)r[2]).toLocalDate();
            Instant at=r[4] instanceof Instant i?i:r[4] instanceof OffsetDateTime o?o.toInstant():((java.sql.Timestamp)r[4]).toInstant();
            s.source=new Source("SMC",(UUID)r[1],cutoff,r[3].toString(),at);
            out.put(s.employeeId,s);
        }
        return out;
    }
    static EmployeeSkills decode(String raw) {
        try {
            JsonNode nodes=JSON.readTree(raw); if(!nodes.isArray()||nodes.size()!=8)return null;
            Map<String,BigDecimal> ph=new HashMap<>();
            for(JsonNode n:nodes) {
                String name=n.path("skill").asText(); JsonNode value=n.path("ph");
                if(!SmcSkillPointsService.SKILLS.contains(name)||!value.isNumber())return null;
                BigDecimal v=value.decimalValue();
                if(v.signum()<0||v.compareTo(BigDecimal.valueOf(5))>0||v.stripTrailingZeros().scale()>3||ph.put(name,v)!=null)return null;
            }
            EmployeeSkills s=new EmployeeSkills();
            s.skillAccess=ph.get("Control de Acceso");s.skillPatrol=ph.get("Patrullas Operativas");
            s.skillObservation=ph.get("Criterio Operativo");s.skillTactical=ph.get("Condición Táctica");
            s.skillCustomer=ph.get("Atención al Cliente");s.skillCommunication=ph.get("Porte Cajamarca");
            s.skillDiscipline=ph.get("Asistencia");s.skillResponse=ph.get("Liderazgo");
            return s;
        } catch(java.io.IOException invalid) { return null; }
    }
    public Map<UUID,Requirements> requirements(Collection<UUID> ids) {
        if(ids.isEmpty())return Map.of();
        Map<UUID,Requirements> out=new HashMap<>();
        for(PostOperationalConfig c:PostOperationalConfig.<PostOperationalConfig>list("instanceCountryId=?1 and postId in ?2 and configStatus='CONFIGURED'",tenant.instanceCountryId(),ids)) {
            Requirements r=new Requirements();r.postId=c.postId;r.configId=c.id;r.updatedAt=c.updatedAt;
            r.skillAccess=BigDecimal.valueOf(c.skillAccessControl);r.skillPatrol=BigDecimal.valueOf(c.skillPatrol);
            r.skillObservation=BigDecimal.valueOf(c.skillJudgement);r.skillTactical=BigDecimal.valueOf(c.skillTactical);
            r.skillCustomer=BigDecimal.valueOf(c.skillCustomerService);r.skillCommunication=BigDecimal.valueOf(c.skillBearing);
            r.skillDiscipline=BigDecimal.valueOf(c.skillAttendance);r.skillResponse=BigDecimal.valueOf(c.skillLeadership);
            if(Arrays.stream(r.values()).allMatch(v->v.intValue()>=1&&v.intValue()<=5))out.put(r.postId,r);
        }
        return out;
    }
    public static BigDecimal compatibility(EmployeeSkills actual, Requirements required) {
        if(actual==null||required==null)return null;
        BigDecimal sum=BigDecimal.ZERO,total=BigDecimal.ZERO;
        BigDecimal[] a=actual.values(),r=required.values();
        for(int i=0;i<r.length;i++) { sum=sum.add(a[i].min(r[i]));total=total.add(r[i]); }
        return total.signum()<=0?null:sum.multiply(BigDecimal.valueOf(100)).divide(total,1,RoundingMode.HALF_UP);
    }
}
