package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.assignments.AssignmentRolePolicy;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.MonitorShiftScope;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import java.time.Instant;
import java.util.*;

/** Resolves the subject's materialized grants, never the calling service's scope or employment company. */
@ApplicationScoped
public class RrmmPersonOperationalStructure {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject MonitorShiftScope monitor;
    @Inject AssignmentRolePolicy roles;
    @Inject ObjectMapper mapper;

    @Transactional
    public Scope scope(Long personaId) {
        if (personaId==null || personaId<=0) throw new BadRequestException("personaId debe ser un entero positivo.");
        UUID t=tenant.instanceCountryId();
        List<?> people=em.createNativeQuery("""
            select role_code from employee_operational_snapshot
            where instance_country_id=:t and persona_id=:person and employment_status='ACTIVE'
            """).setParameter("t",t).setParameter("person",personaId).getResultList();
        if (people.size()!=1) throw new NotFoundException("Persona activa no encontrada en esta instancia.");
        Instant now=Instant.now();
        boolean monitorWide=roles.matchesRequiredRole("MONITOR",Objects.toString(people.getFirst(),""))
            && !monitor.companies(t,personaId,now).isEmpty();
        @SuppressWarnings("unchecked") List<Object[]> companies=em.createNativeQuery("""
            select c.id,c.code,c.name,c.status from company c where c.instance_country_id=:t and (
              :monitorWide=true or exists (
                select 1 from user_operational_scope s where s.instance_country_id=c.instance_country_id and s.persona_id=:person
                and (s.scope_type='COUNTRY' or (s.scope_type='COMPANY' and s.scope_id=c.id)
                  or (s.scope_type='ZONE' and s.scope_id=c.zone_id)
                  or exists (
                    select 1 from company_region cr
                    join territory_region r on r.id=cr.region_id and r.instance_country_id=cr.instance_country_id
                    where cr.instance_country_id=c.instance_country_id and cr.company_id=c.id
                      and ((s.scope_type='REGION' and s.scope_id=r.id) or (s.scope_type='ZONE' and s.scope_id=r.zone_id))
                  )
                  or (c.region_id is not null and not exists (
                    select 1 from company_region cr where cr.instance_country_id=c.instance_country_id and cr.company_id=c.id
                  ) and exists (
                    select 1 from territory_region r where r.instance_country_id=c.instance_country_id and r.id=c.region_id
                      and ((s.scope_type='REGION' and s.scope_id=r.id) or (s.scope_type='ZONE' and s.scope_id=r.zone_id))
                  )))
              )) order by c.code,c.id
            """).setParameter("t",t).setParameter("person",personaId).setParameter("monitorWide",monitorWide).getResultList();
        return new Scope(t,now,companies);
    }

    public record Scope(UUID tenantId,Instant generatedAt,List<Object[]> companies) {}

    @Transactional
    public ObjectNode read(Long personaId) {
        Scope scope=scope(personaId);
        UUID t=scope.tenantId();
        Instant now=scope.generatedAt();
        List<Object[]> companies=scope.companies();
        ObjectNode root=mapper.createObjectNode().put("personaId",personaId).put("instanceCountryId",t.toString())
            .put("generatedAt",now.toString());
        var array=root.putArray("companies");
        Map<UUID,ObjectNode> companyNodes=new LinkedHashMap<>();
        for (Object[] c:companies) {
            ObjectNode node=array.addObject().put("companyId",c[0].toString()).put("code",c[1].toString())
                .put("name",c[2].toString()).put("status",c[3].toString());
            node.putArray("clients");companyNodes.put((UUID)c[0],node);
        }
        if (companies.isEmpty()) return root;
        // One bulk query for descendants; group by IDs, since names may repeat across clients or companies.
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select p.company_id,cl.id,cl.code,cl.name,p.id,p.code,p.name,p.city,p.operational_assignment_status,
                   po.id,po.code,po.name,po.code2,po.format,po.tier,po.config_status
            from point p
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            join client cl on cl.id=sv.client_id and cl.instance_country_id=p.instance_country_id
            left join post po on po.point_id=p.id and po.instance_country_id=p.instance_country_id
            where p.instance_country_id=:t and p.company_id in (:companies)
              and p.status='ACTIVE' and p.operational_assignment_status='ASSIGNED'
            order by p.company_id,cl.code,cl.id,p.code,p.id,po.code,po.id
            """).setParameter("t",t).setParameter("companies",companyNodes.keySet()).getResultList();
        Map<List<UUID>,ObjectNode> clients=new HashMap<>();
        Map<UUID,ObjectNode> points=new HashMap<>();
        for (Object[] r:rows) {
            List<UUID> key=List.of((UUID)r[0],(UUID)r[1]);
            ObjectNode client=clients.computeIfAbsent(key,k -> {
                ObjectNode n=companyNodes.get(k.getFirst()).withArray("clients").addObject()
                    .put("clientId",r[1].toString()).put("code",r[2].toString()).put("name",r[3].toString());
                n.putArray("points");return n;
            });
            ObjectNode point=points.computeIfAbsent((UUID)r[4],id -> {
                ObjectNode n=client.withArray("points").addObject().put("pointId",id.toString())
                    .put("code",r[5].toString()).put("name",r[6].toString()).put("city",Objects.toString(r[7],""))
                    .put("operationalStatus",r[8].toString());
                n.putArray("posts");return n;
            });
            if (r[9]!=null) {
                ObjectNode post=point.withArray("posts").addObject().put("postId",r[9].toString()).put("code",r[10].toString())
                    .put("name",r[11].toString()).put("format",Objects.toString(r[13],""))
                    .put("tier",Objects.toString(r[14],"")).put("configStatus",Objects.toString(r[15],""));
                if (r[12]!=null) post.put("code2",r[12].toString());
            }
        }
        return root;
    }
}
