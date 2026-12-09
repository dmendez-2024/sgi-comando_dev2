package com.cajamarca.sgi.comando.territory;

import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;
import java.util.*;
import java.util.stream.Collectors;

@ApplicationScoped
public class OperationalScopeService {
    private static final Set<String> COUNTRY_ROLES = Set.of("PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL");
    private static final Set<String> COMPANY_ROLES = Set.of("COORDINADOR_COMPANIA","ASISTENTE_COORDINACION");
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject MonitorShiftScope monitorShift;

    public boolean countryWide(){ return identity.getRoles().stream().anyMatch(COUNTRY_ROLES::contains); }
    /**
     * El Monitor de turno ve todas las Compañías, Zonas y Regiones del país (consola nacional). De turno = asignado al
     * turno en curso de un puesto de Monitoreo con el plan publicado (MonitorShiftScope); fuera de turno no ve nada.
     */
    public boolean monitorWide(){
        Set<String> roles=identity.getRoles();
        return roles!=null&&roles.contains(MonitorShiftScope.MONITOR_ROLE)&&seesWholeCountry(roles,!monitorShift.companiesNow().isEmpty());
    }
    static boolean seesWholeCountry(Set<String> roles,boolean onShift){ return onShift&&roles!=null&&roles.contains(MonitorShiftScope.MONITOR_ROLE); }
    private boolean allVisible(){ return countryWide()||monitorWide(); }
    public String username(){ return identity.getPrincipal().getName(); }
    public List<UserOperationalScope> scopes(){ return UserOperationalScope.of(identity,tenant.instanceCountryId()); }

    public Set<UUID> visibleZoneIds(){
        if(allVisible()){List<TerritoryZone> zones=TerritoryZone.list("instanceCountryId=?1",tenant.instanceCountryId());return zones.stream().map(z->z.id).collect(Collectors.toSet());}
        Set<UUID> zones=new HashSet<>();
        for(UserOperationalScope s:scopes()){
            if("ZONE".equals(s.scopeType)&&s.scopeId!=null) zones.add(s.scopeId);
            if("REGION".equals(s.scopeType)&&s.scopeId!=null){TerritoryRegion r=TerritoryRegion.find("id=?1 and instanceCountryId=?2",s.scopeId,tenant.instanceCountryId()).firstResult();if(r!=null)zones.add(r.zoneId);}
            if("COMPANY".equals(s.scopeType)&&s.scopeId!=null){Company c=Company.find("id=?1 and instanceCountryId=?2",s.scopeId,tenant.instanceCountryId()).firstResult();if(c!=null&&c.regionId!=null){TerritoryRegion r=TerritoryRegion.find("id=?1 and instanceCountryId=?2",c.regionId,tenant.instanceCountryId()).firstResult();if(r!=null)zones.add(r.zoneId);}}
        }
        return zones;
    }

    public Set<UUID> visibleRegionIds(){
        if(allVisible()){List<TerritoryRegion> regions=TerritoryRegion.list("instanceCountryId=?1",tenant.instanceCountryId());return regions.stream().map(r->r.id).collect(Collectors.toSet());}
        Set<UUID> regions=new HashSet<>();
        for(UserOperationalScope s:scopes()){
            if("ZONE".equals(s.scopeType)&&s.scopeId!=null){List<TerritoryRegion> list=TerritoryRegion.list("instanceCountryId=?1 and zoneId=?2",tenant.instanceCountryId(),s.scopeId);list.forEach(r->regions.add(r.id));}
            if("REGION".equals(s.scopeType)&&s.scopeId!=null) regions.add(s.scopeId);
            if("COMPANY".equals(s.scopeType)&&s.scopeId!=null){Company c=Company.find("id=?1 and instanceCountryId=?2",s.scopeId,tenant.instanceCountryId()).firstResult();if(c!=null&&c.regionId!=null)regions.add(c.regionId);}
        }
        return regions;
    }

    public Set<UUID> allowedCompanyIds(){
        if(allVisible()){List<Company> companies=Company.list("instanceCountryId=?1",tenant.instanceCountryId());return companies.stream().map(c->c.id).collect(Collectors.toSet());}
        Set<UUID> out=new HashSet<>(); Set<UUID> regions=visibleRegionIds();
        if(!regions.isEmpty()){List<Company> companies=Company.list("instanceCountryId=?1 and regionId in ?2",tenant.instanceCountryId(),regions);companies.forEach(c->out.add(c.id));}
        for(UserOperationalScope s:scopes()) if("COMPANY".equals(s.scopeType)&&s.scopeId!=null) out.add(s.scopeId);
        out.addAll(monitorShift.companiesNow());  // MONITOR: Compañías de su turno en curso (Asignaciones)
        return out;
    }

    /** In operational inboxes, company roles see only companies explicitly assigned to their identity. */
    public Set<UUID> allowedCompanyIdsForCompanyRoles(){
        if(monitorWide()||!identity.getRoles().stream().anyMatch(COMPANY_ROLES::contains)) return allowedCompanyIds();
        Set<UUID> out=new HashSet<>(directCompanyIds(scopes()));
        out.addAll(monitorShift.companiesNow());  // MONITOR: Compañías de su turno en curso (Asignaciones)
        return out;
    }

    static Set<UUID> directCompanyIds(List<UserOperationalScope> scopes){
        return scopes.stream().filter(s->"COMPANY".equals(s.scopeType)&&s.scopeId!=null)
            .map(s->s.scopeId).collect(Collectors.toSet());
    }

    public boolean canAccessCompanyForCompanyRoles(UUID companyId){
        return companyId!=null&&allowedCompanyIdsForCompanyRoles().contains(companyId);
    }

    public void requireCompanyForCompanyRoles(UUID companyId){
        if(!canAccessCompanyForCompanyRoles(companyId))
            throw new ForbiddenException(denial(companyId,"asignada a su usuario"));
    }

    public boolean canAccessCompany(UUID companyId){ return companyId!=null&&allowedCompanyIds().contains(companyId); }
    public void requireCompany(UUID companyId){ if(!canAccessCompany(companyId)) throw new ForbiddenException(denial(companyId,"en su alcance")); }

    /** Dice cuál fue el motivo del rechazo: sin Compañía, Monitor fuera de turno o Compañía fuera de su alcance. */
    private String denial(UUID companyId,String relation){
        if(companyId==null) return "El Punto no tiene Compañía asignada.";
        Set<String> roles=identity.getRoles();
        if(roles!=null&&roles.contains(MonitorShiftScope.MONITOR_ROLE)&&monitorShift.companiesNow().isEmpty())
            return "Como Monitor solo puede actuar en otras Compañías durante su turno de Monitoreo, y no tiene uno en curso.";
        Company company=Company.find("id=?1 and instanceCountryId=?2",companyId,tenant.instanceCountryId()).firstResult();
        String name=company==null||company.name==null?"del Punto":"«"+company.name+"»";
        return "La Compañía "+name+" no está "+relation+".";
    }
}
