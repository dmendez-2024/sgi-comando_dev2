package com.cajamarca.sgi.comando.security;

import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.SecurityIdentityAugmentor;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/** Al rol de consulta se le agrega PRESIDENTE para que vea lo mismo que el Presidente (cualquier forma de ingreso). */
@ApplicationScoped
public class ReadOnlyAugmentor implements SecurityIdentityAugmentor {
    @Override
    public Uni<SecurityIdentity> augment(SecurityIdentity identity, AuthenticationRequestContext context) {
        if (!ReadOnlyRole.isReadOnly(identity) || identity.hasRole(ReadOnlyRole.VIEWS_AS)) return Uni.createFrom().item(identity);
        return Uni.createFrom().item(QuarkusSecurityIdentity.builder(identity).addRole(ReadOnlyRole.VIEWS_AS).build());
    }
}
