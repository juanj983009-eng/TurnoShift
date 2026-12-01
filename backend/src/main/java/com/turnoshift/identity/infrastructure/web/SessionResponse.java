package com.turnoshift.identity.infrastructure.web;

import java.util.List;
import java.util.UUID;

/**
 * Respuesta de sesión exitosa conforme al contrato openapi.yaml (SessionResponse).
 */
public record SessionResponse(
        SessionUserDto user,
        SessionOrganizationDto organization,
        String landingPage
) {
    public record SessionUserDto(
            UUID id,
            String displayName,
            String email,
            String role,
            UUID employeeId,
            String primarySiteName,
            List<String> authorizedSiteNames
    ) {}

    public record SessionOrganizationDto(
            UUID id,
            String code,
            String displayName,
            String timeZone
    ) {}

    public static SessionResponse from(com.turnoshift.identity.domain.AuthenticatedIdentity identity) {
        return from(identity, null, null, List.of());
    }

    public static SessionResponse from(
            com.turnoshift.identity.domain.AuthenticatedIdentity identity,
            String organizationCode,
            String primarySiteName,
            List<String> authorizedSiteNames
    ) {
        String landingPage = "COLABORADOR".equals(identity.role()) ? "/app/mi-horario" : "/app/inicio";
        List<String> safeSites = authorizedSiteNames == null ? List.of() : List.copyOf(authorizedSiteNames);
        return new SessionResponse(
                new SessionUserDto(
                        identity.userId(),
                        identity.displayName(),
                        identity.normalizedEmail(),
                        identity.role(),
                        identity.employeeId(),
                        primarySiteName,
                        safeSites
                ),
                new SessionOrganizationDto(
                        identity.organizationId(),
                        organizationCode,
                        identity.organizationDisplayName(),
                        identity.organizationTimeZone()
                ),
                landingPage
        );
    }
}
