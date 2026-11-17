package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.UserOperationalScope;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;
import java.util.*;

@RequestScoped
public class ReportingAccess {
    private static final Set<String> NATIONAL=Set.of("PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_NACIONAL","DIRECTOR_OPERACIONES_NACIONAL");
    @Inject SecurityIdentity identity;
    @Inject TenantContext tenant;
    public static boolean national(Set<String> roles){return roles.stream().anyMatch(NATIONAL::contains);}
    public boolean national(){return national(identity.getRoles());}
    public Set<UUID> companies(){
        if(!identity.hasRole("COORDINADOR_COMPANIA"))return Set.of();
        Set<UUID> ids=new HashSet<>();
        // Direct organizational membership only; a region must not widen a coordinator's access.
        for(UserOperationalScope s:UserOperationalScope.of(identity,tenant.instanceCountryId()))
            if("COMPANY".equals(s.scopeType)&&s.scopeId!=null)ids.add(s.scopeId);
        return ids;
    }
    public void requireRole(){if(!national()&&!identity.hasRole("COORDINADOR_COMPANIA"))throw new ForbiddenException("Sin permiso para reportería operacional");}
    public boolean allows(UUID company){return national()||company!=null&&companies().contains(company);}
}
