package com.cajamarca.sgi.comando.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import java.util.*;

/** Each selection revalidates the subject and all parent IDs, without loading descendants for other combos. */
@ApplicationScoped
@Transactional
public class RrmmPersonCombos {
    @Inject RrmmPersonOperationalStructure structure;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;

    public ObjectNode companies(Long persona) {
        var scope=structure.scope(persona);
        ObjectNode root=response(persona,scope);
        for(Object[] c:scope.companies()) root.withArray("items").addObject()
            .put("companyId",c[0].toString()).put("code",c[1].toString()).put("name",c[2].toString()).put("status",c[3].toString());
        return root;
    }

    public ObjectNode clients(Long persona,UUID company) {
        var scope=structure.scope(persona);requireCompany(scope,company);
        ObjectNode root=response(persona,scope).put("companyId",company.toString());
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select distinct cl.id,cl.code,cl.name from point p
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            join client cl on cl.id=sv.client_id and cl.instance_country_id=p.instance_country_id
            where p.instance_country_id=:t and p.company_id=:company
              and p.status='ACTIVE' and p.operational_assignment_status='ASSIGNED'
            order by cl.code,cl.id
            """).setParameter("t",scope.tenantId()).setParameter("company",company).getResultList();
        for(Object[] r:rows) root.withArray("items").addObject().put("clientId",r[0].toString()).put("code",r[1].toString()).put("name",r[2].toString());
        return root;
    }

    public ObjectNode points(Long persona,UUID company,UUID client) {
        var scope=structure.scope(persona);requireCompany(scope,company);requireClient(scope,company,client);
        ObjectNode root=response(persona,scope).put("companyId",company.toString()).put("clientId",client.toString());
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select p.id,p.code,p.name,p.city,p.operational_assignment_status from point p
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where p.instance_country_id=:t and p.company_id=:company and sv.client_id=:client
              and p.status='ACTIVE' and p.operational_assignment_status='ASSIGNED'
            order by p.code,p.id
            """).setParameter("t",scope.tenantId()).setParameter("company",company).setParameter("client",client).getResultList();
        for(Object[] r:rows) root.withArray("items").addObject().put("pointId",r[0].toString()).put("code",r[1].toString())
            .put("name",r[2].toString()).put("city",Objects.toString(r[3],"")).put("operationalStatus",r[4].toString());
        return root;
    }

    public ObjectNode posts(Long persona,UUID company,UUID client,UUID point) {
        var scope=structure.scope(persona);requireCompany(scope,company);requireClient(scope,company,client);
        List<?> selected=em.createNativeQuery("""
            select 1 from point p join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where p.instance_country_id=:t and p.company_id=:company and sv.client_id=:client and p.id=:point
              and p.status='ACTIVE' and p.operational_assignment_status='ASSIGNED'
            """).setParameter("t",scope.tenantId()).setParameter("company",company).setParameter("client",client)
            .setParameter("point",point).setMaxResults(1).getResultList();
        if(selected.isEmpty()) throw new NotFoundException("Punto no disponible en la compañía y cliente seleccionados.");
        ObjectNode root=response(persona,scope).put("companyId",company.toString()).put("clientId",client.toString()).put("pointId",point.toString());
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select id,code,name,code2,format,tier,config_status from post
            where instance_country_id=:t and point_id=:point order by code,id
            """).setParameter("t",scope.tenantId()).setParameter("point",point).getResultList();
        for(Object[] r:rows) {
            ObjectNode item=root.withArray("items").addObject().put("postId",r[0].toString()).put("code",r[1].toString())
                .put("name",r[2].toString()).put("format",Objects.toString(r[4],""))
                .put("tier",Objects.toString(r[5],"")).put("configStatus",Objects.toString(r[6],""));
            if(r[3]!=null) item.put("code2",r[3].toString());
        }
        return root;
    }

    private void requireCompany(RrmmPersonOperationalStructure.Scope scope,UUID company) {
        if(company==null || scope.companies().stream().noneMatch(c -> company.equals(c[0])))
            throw new NotFoundException("Compañía no disponible para esta persona.");
    }

    private void requireClient(RrmmPersonOperationalStructure.Scope scope,UUID company,UUID client) {
        List<?> rows=em.createNativeQuery("""
            select 1 from point p
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            join client cl on cl.id=sv.client_id and cl.instance_country_id=p.instance_country_id
            where p.instance_country_id=:t and p.company_id=:company and cl.id=:client
              and p.status='ACTIVE' and p.operational_assignment_status='ASSIGNED'
            """).setParameter("t",scope.tenantId()).setParameter("company",company).setParameter("client",client)
            .setMaxResults(1).getResultList();
        if(rows.isEmpty()) throw new NotFoundException("Cliente no disponible en esta compañía.");
    }

    private ObjectNode response(Long persona,RrmmPersonOperationalStructure.Scope scope) {
        ObjectNode root=mapper.createObjectNode().put("personaId",persona).put("instanceCountryId",scope.tenantId().toString())
            .put("generatedAt",scope.generatedAt().toString());root.putArray("items");return root;
    }
}
