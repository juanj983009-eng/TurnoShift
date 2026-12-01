package com.turnoshift.schedule.infrastructure.web.breaktype;

import com.turnoshift.schedule.domain.breaktype.OrganizationBreakType;

import java.time.Instant;
import java.util.UUID;

public record OrganizationBreakTypeResponse(
        UUID id,
        UUID organizationId,
        String code,
        String name,
        boolean isComputable,
        boolean reducesCoverageDefault,
        boolean isActive,
        long lockVersion,
        Instant createdAt,
        Instant updatedAt
) {
    public static OrganizationBreakTypeResponse from(OrganizationBreakType b) {
        return new OrganizationBreakTypeResponse(
                b.id(),
                b.organizationId(),
                b.code(),
                b.name(),
                b.isComputable(),
                b.reducesCoverageDefault(),
                b.isActive(),
                b.lockVersion(),
                b.createdAt(),
                b.updatedAt()
        );
    }
}
