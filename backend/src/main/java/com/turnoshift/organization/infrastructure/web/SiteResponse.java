package com.turnoshift.organization.infrastructure.web;

import com.turnoshift.organization.domain.Site;

import java.time.Instant;
import java.util.UUID;

public record SiteResponse(
        UUID id,
        UUID organizationId,
        String code,
        String name,
        boolean isActive,
        boolean isPrimary,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public static SiteResponse from(Site site) {
        return new SiteResponse(
                site.id(),
                site.organizationId(),
                site.code(),
                site.name(),
                site.isActive(),
                site.isPrimary(),
                site.lockVersion(),
                site.createdAt(),
                site.updatedAt()
        );
    }
}
