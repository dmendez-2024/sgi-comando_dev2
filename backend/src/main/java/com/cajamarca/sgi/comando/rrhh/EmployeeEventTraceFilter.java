package com.cajamarca.sgi.comando.rrhh;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.ext.Provider;

/** Captures the actual HTTP outcome, including failures before resource invocation (e.g. invalid JSON). */
@Provider
@PreMatching
public class EmployeeEventTraceFilter implements ContainerRequestFilter, ContainerResponseFilter {
    @Override public void filter(ContainerRequestContext request) {
        String path = request.getUriInfo().getPath();
        if (path.startsWith("/")) path = path.substring(1);
        if (!"POST".equals(request.getMethod())
            || !"api/v1/inbound/sic-rrhh/employee-events".equals(path)) return;
        EmployeeEventTrace trace = new EmployeeEventTrace(request.getHeaderString("X-Correlation-Id"),
            request.getHeaderString("Idempotency-Key"));
        request.setProperty(EmployeeEventTrace.PROPERTY, trace);
        trace.log("HTTP_RECEIVED");
    }

    @Override public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        Object value = request.getProperty(EmployeeEventTrace.PROPERTY);
        if (value instanceof EmployeeEventTrace trace) trace.response(response.getStatus(), response.getEntity());
    }
}
