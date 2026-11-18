package com.cajamarca.sgi.comando.coordination;

import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.territory.UserOperationalScope;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CoordinationNationalReadTest {
    private final Company kaibil=company("Kaibil",true),galvarino=company("Galvarino",false),other=company("Otra",false);
    private static final List<String> NATIONAL_ROLES=List.of("DIRECTOR_NACIONAL","DIRECTOR_OPERACIONES_NACIONAL");

    @Test void bothNationalRolesCanReadOtherCompaniesButCannotManageThem(){
        for(String role:NATIONAL_ROLES){
            CoordinationResource resource=resource(Set.of(role),Set.of());
            assertSame(galvarino,resource.readableCompany(galvarino.id));
            assertSame(other,resource.readableCompany(other.id));
            assertFalse(resource.companyDto(galvarino).canManage());
            assertThrows(ForbiddenException.class,()->resource.manageableCompany(galvarino.id));
            assertThrows(ForbiddenException.class,()->resource.createPost(request(galvarino.id)));
        }
    }

    @Test void bothNationalRolesRetainKaibilManagement(){
        for(String role:NATIONAL_ROLES){
            CoordinationResource resource=resource(Set.of(role),Set.of());
            assertSame(kaibil,resource.readableCompany(kaibil.id));
            assertSame(kaibil,resource.manageableCompany(kaibil.id));
            assertTrue(resource.companyDto(kaibil).canManage());
        }
    }

    @Test void nationalRoleDoesNotGainCompanyWriteAccessFromAnAdditionalCoordinatorRole(){
        CoordinationResource resource=resource(Set.of("DIRECTOR_NACIONAL","COORDINADOR_COMPANIA"),Set.of(galvarino.id));
        assertSame(galvarino,resource.readableCompany(galvarino.id));
        assertThrows(ForbiddenException.class,()->resource.manageableCompany(galvarino.id));
        assertSame(kaibil,resource.manageableCompany(kaibil.id));
    }

    @Test void coordinatorAndAssistantKeepOnlyTheirExplicitCompanyScope(){
        for(String role:List.of("COORDINADOR_COMPANIA","ASISTENTE_COORDINACION")){
            CoordinationResource resource=resource(Set.of(role),Set.of(galvarino.id));
            assertSame(galvarino,resource.readableCompany(galvarino.id));
            assertSame(galvarino,resource.manageableCompany(galvarino.id));
            assertTrue(resource.companyDto(galvarino).canManage());
            assertThrows(ForbiddenException.class,()->resource.readableCompany(other.id));
            assertThrows(ForbiddenException.class,()->resource.manageableCompany(other.id));
            assertThrows(ForbiddenException.class,()->resource.manageableCompany(kaibil.id));
        }
    }

    @Test void companyRolesWithoutScopeDoNotReceiveNationalReadAccess(){
        for(String role:List.of("COORDINADOR_COMPANIA","ASISTENTE_COORDINACION")){
            CoordinationResource resource=resource(Set.of(role),Set.of());
            assertThrows(ForbiddenException.class,()->resource.readableCompany(galvarino.id));
        }
    }

    @Test void otherExecutiveRolesAreNotBroadenedByThisChange(){
        for(String role:List.of("PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_ZONAL","JEFE_REGIONAL")){
            CoordinationResource resource=resource(Set.of(role),Set.of());
            assertSame(kaibil,resource.manageableCompany(kaibil.id));
            assertThrows(ForbiddenException.class,()->resource.readableCompany(other.id));
        }
    }

    @Test void unknownCompanyCannotBeReadOrManaged(){
        CoordinationResource resource=resource(Set.of("DIRECTOR_NACIONAL"),Set.of());
        UUID missing=UUID.randomUUID();
        assertThrows(NotFoundException.class,()->resource.readableCompany(missing));
        assertThrows(NotFoundException.class,()->resource.manageableCompany(missing));
    }

    private CoordinationResource resource(Set<String> roles,Set<UUID> companies){
        CoordinationResource result=new CoordinationResource(){
            @Override Company company(UUID id){
                return List.of(kaibil,galvarino,other).stream().filter(c->c.id.equals(id)).findFirst().orElseThrow(NotFoundException::new);
            }
        };
        result.identity=(SecurityIdentity)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{SecurityIdentity.class},(proxy,method,args)->{
            if(method.getName().equals("getRoles"))return roles;
            if(method.getName().equals("hasRole"))return roles.contains(args[0]);
            throw new UnsupportedOperationException(method.getName());
        });
        result.scope=new OperationalScopeService(){
            @Override public List<UserOperationalScope> scopes(){
                return companies.stream().map(id->{UserOperationalScope scope=new UserOperationalScope();scope.scopeType="COMPANY";scope.scopeId=id;return scope;}).toList();
            }
        };
        return result;
    }
    private Company company(String name,boolean isKaibil){
        Company company=new Company();company.id=UUID.randomUUID();company.name=name;company.code=name;company.status="ACTIVE";
        company.alwaysActive=isKaibil;company.companyType=isKaibil?"COORDINATION":"OPERATIONAL";
        return company;
    }
    private CoordinationResource.CreatePostRequest request(UUID company){
        return new CoordinationResource.CreatePostRequest(company,"MONITORING","No permitido","24/7","06:00",127);
    }
}
