package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class PersonnelRoleFilterTest {
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @Inject TenantContext tenant;
    @Inject EntityManager em;

    @Test @TestTransaction
    void selectorHasOneSecurityOptionAndFilterReturnsBothOriginalRoles() {
        Company company=company();
        var agent=employee(company,"Agente de Seguridad","ACTIVE");
        var canonical=employee(company,"AGENTE_SEGURIDAD","ACTIVE");
        var responsible=employee(company,"Responsable de Punto","ACTIVE");
        employee(company,"Supervisor de Seguridad","ACTIVE");
        employee(company,"Responsable de Punto","INACTIVE");
        employee(company(),"Responsable de Punto","ACTIVE"); em.flush();
        AssignmentResource resource=resource(company);
        var roles=resource.personnelRoles(company.id);
        assertEquals(1,roles.stream().filter(r->r.code().equals("AGENTE_SEGURIDAD")).count());
        assertEquals(2,roles.size());
        assertTrue(roles.stream().anyMatch(r->r.code().equals("AGENTE_SEGURIDAD")&&r.label().equals("Agente de Seguridad")));
        Set<UUID> expected=Set.of(agent.employeeId,canonical.employeeId,responsible.employeeId);
        for(String filter:List.of("AGENTE_SEGURIDAD","Agente de Seguridad","Responsable de Punto")) {
            var page=resource.personnel(company.id,today(),"",filter,"",0,50);
            assertEquals(3,page.total());
            assertEquals(expected,page.items().stream().map(AssignmentResource.PersonnelDto::employeeId).collect(java.util.stream.Collectors.toSet()));
            assertTrue(page.items().stream().anyMatch(p->p.employeeId().equals(responsible.employeeId)&&p.roleCode().equals("Responsable de Punto")));
        }
        assertEquals("Responsable de Punto",responsible.roleCode);
        assertEquals("Agente de Seguridad",agent.roleCode);
    }

    @Test @TestTransaction
    void companyWithOnlyResponsiblePersonnelStillShowsSecurityOption() {
        Company company=company(); var responsible=employee(company,"Responsable de Punto","ACTIVE");em.flush();
        AssignmentResource resource=resource(company);
        var roles=resource.personnelRoles(company.id);
        assertEquals(1,roles.size()); assertEquals("AGENTE_SEGURIDAD",roles.getFirst().code());
        assertEquals("Agente de Seguridad",roles.getFirst().label());
        var page=resource.personnel(company.id,today(),"","AGENTE_SEGURIDAD","",0,50);
        assertEquals(1,page.total());assertEquals(responsible.employeeId,page.items().getFirst().employeeId());
        assertEquals("Responsable de Punto",page.items().getFirst().roleCode());
    }

    @Test @TestTransaction
    void otherRoleAndSearchFiltersContinueToRestrictPersonnel() {
        Company company=company(); employee(company,"Responsable de Punto","ACTIVE");
        var supervisor=employee(company,"Supervisor de Seguridad","ACTIVE");em.flush();
        AssignmentResource resource=resource(company);
        var page=resource.personnel(company.id,today(),"","Supervisor de Seguridad","",0,50);
        assertEquals(1,page.total());assertEquals(supervisor.employeeId,page.items().getFirst().employeeId());
        assertEquals(0,resource.personnel(company.id,today(),"nonexistent-person","AGENTE_SEGURIDAD","",0,50).total());
    }

    private AssignmentResource resource(Company company) {
        AssignmentResource resource=new AssignmentResource();resource.skillProfiles=skillProfiles;resource.tenant=tenant;resource.em=em;
        resource.rolePolicy=new AssignmentRolePolicy();
        resource.scope=new AssignmentScopeService(){@Override public Set<UUID> allowedCompanyIds(){return Set.of(company.id);}};
        return resource;
    }
    private Company company() {
        Company c=new Company();c.instanceCountryId=tenant.instanceCountryId();c.code="RF-"+UUID.randomUUID().toString().substring(0,8);
        c.name=c.code;c.status="ACTIVE";c.companyType="SECURITY";c.sourceSystem="TEST";c.versionNumber=1;c.persist();return c;
    }
    private EmployeeOperationalSnapshot employee(Company company,String role,String status) {
        EmployeeOperationalSnapshot e=new EmployeeOperationalSnapshot();e.instanceCountryId=tenant.instanceCountryId();
        e.employeeId=UUID.randomUUID();e.companyId=company.id;e.fullName="Personal "+e.employeeId;e.roleCode=role;
        e.employmentStatus=status;e.updatedFromSourceAt=Instant.now();e.persist();return e;
    }
    private String today(){return LocalDate.now(ZoneId.of("America/Guayaquil")).toString();}
}
