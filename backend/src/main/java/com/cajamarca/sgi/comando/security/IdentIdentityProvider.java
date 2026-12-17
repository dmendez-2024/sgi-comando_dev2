package com.cajamarca.sgi.comando.security;

import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.IdentityProvider;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.request.TokenAuthenticationRequest;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.HashSet;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.text.Normalizer;
import java.util.Locale;

/**
 * Convierte el token de IDENT en la identidad de SGI: el Rol (groups) sale del Cargo configurado en IDENT y el nombre
 * de la persona es su correo (lo que SGI guarda como "quien lo hizo"). La validacion consulta IDENT, por eso va fuera
 * del hilo de eventos.
 * <p>Token de SGI Operador (aud=SGI_OPR): sus Roles de IDENT (AGENTE, SUPERVISOR, RESPONSABLE_DE_PUNTO, ESCOLTA_LIDER) se traducen a los Roles de SGI: Comando
 * y el nombre es el identificador de IDENT (sub), que no cambia aunque cambie el correo: es el que se guarda como dueno
 * de relevos, bitacoras, patrullas y evidencias.
 */
@ApplicationScoped
public class IdentIdentityProvider implements IdentityProvider<TokenAuthenticationRequest> {
    /** Roles de IDENT para SGI_OPR -> Roles de SGI: Comando. IDENT puede enviar el nombre corto (AGENTE) o el de SGI
     *  (AGENTE_SEGURIDAD). Un Rol que no este aqui no da acceso. */
    static final Map<String, String> OPERATOR_ROLES = Map.ofEntries(
            Map.entry("AGENTE", "AGENTE_SEGURIDAD"), Map.entry("SUPERVISOR", "SUPERVISOR_SEGURIDAD"),
            Map.entry("AGENTE_SEGURIDAD", "AGENTE_SEGURIDAD"), Map.entry("SUPERVISOR_SEGURIDAD", "SUPERVISOR_SEGURIDAD"),
            Map.entry("RESPONSABLE_DE_PUNTO", "AGENTE_SEGURIDAD"), Map.entry("RESPONSABLE_PUNTO", "AGENTE_SEGURIDAD"),
            Map.entry("ESCOLTA_LIDER", "AGENTE_SEGURIDAD"), Map.entry("ESCOLTA_LIDER_JT", "AGENTE_SEGURIDAD"),
            Map.entry("ESCOLTA_SEGURIDAD", "AGENTE_SEGURIDAD"));

    @Inject IdentTokenVerifier verifier;
    @Inject InstanceCountrySource instances;

    @Override public Class<TokenAuthenticationRequest> getRequestType() { return TokenAuthenticationRequest.class; }

    @Override
    public Uni<SecurityIdentity> authenticate(TokenAuthenticationRequest request, AuthenticationRequestContext context) {
        return context.runBlocking(() -> {
            IdentTokenVerifier.Identity id;
            try { id = verifier.verify(request.getToken().getToken()); }
            catch (IdentTokenVerifier.InvalidTokenException e) { throw new AuthenticationFailedException(e.getMessage()); }
            boolean operatorApp = IdentTokenVerifier.PROGRAM_OPERATOR.equals(id.program());
            if (operatorApp && (id.subject() == null || id.subject().isBlank())) throw new AuthenticationFailedException("El token de IDENT no trae sub");
            Set<String> roles = operatorApp ? operatorRoles(id.groups()) : comandoRoles(id.groups());
            Set<String> smcRoles = new HashSet<>(roles);
            smcRoles.retainAll(Set.of("SMC_SGI_COM_0001", "SMC_SGI_COM_0002"));
            boolean smcService = !operatorApp && !smcRoles.isEmpty();
            if (smcService) {
                if (id.subject() == null || id.subject().isBlank()) throw new AuthenticationFailedException("El token de servicio no trae sub");
                roles = Set.copyOf(smcRoles);
            }
            String name = operatorApp ? id.subject() : id.email() != null ? id.email() : id.subject();
            QuarkusSecurityIdentity.Builder b = QuarkusSecurityIdentity.builder()
                    .setPrincipal(new QuarkusPrincipal(name))
                    .addRoles(roles)
                    .addAttribute(IdentIdentity.SOURCE, Boolean.TRUE)
                    .addAttribute(IdentIdentity.PROGRAM, id.program())
                    .addAttribute(IdentIdentity.IDENTITY_ID, id.subject());
            if (operatorApp) b.addAttribute(IdentIdentity.ORIGINAL_OPERATOR_GROUPS, normalizedGroups(id.groups()));
            if (id.personaId() != null) b.addAttribute(IdentIdentity.PERSONA_ID, id.personaId());
            // El PE de SGI sale del token: debe ser una Instancia PE donde esta SGI: Comando segun CORE.
            if (id.instanceCountryId() == null && !smcService) throw new AuthenticationFailedException("El token de IDENT no trae la Instancia PE");
            if (id.instanceCountryId() != null) {
                if (!instances.belongs(id.instanceCountryId())) throw new AuthenticationFailedException("SGI: Comando no esta habilitado en la Instancia PE del token");
                b.addAttribute(IdentIdentity.INSTANCE_COUNTRY_ID, id.instanceCountryId());
            }
            return b.build();
        });
    }

    static Set<String> comandoRoles(Collection<String> groups) {
        return new HashSet<>(groups);
    }

    static Set<String> operatorRoles(Collection<String> groups) {
        Set<String> roles = new HashSet<>();
        for (String key : normalizedGroups(groups)) {
            if (OPERATOR_ROLES.containsKey(key)) roles.add(OPERATOR_ROLES.get(key));
        }
        return roles;
    }

    static Set<String> normalizedGroups(Collection<String> groups) {
        Set<String> normalized = new HashSet<>();
        for (String group : groups) {
            if (group == null) continue;
            normalized.add(Normalizer.normalize(group.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toUpperCase(Locale.ROOT).replaceAll("[\\s-]+", "_"));
        }
        return Set.copyOf(normalized);
    }
}
