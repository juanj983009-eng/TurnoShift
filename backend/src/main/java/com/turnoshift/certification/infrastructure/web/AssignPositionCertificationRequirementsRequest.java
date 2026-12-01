package com.turnoshift.certification.infrastructure.web;

import java.util.Set;
import java.util.UUID;

public record AssignPositionCertificationRequirementsRequest(
        Set<UUID> certificationIds,
        Long expectedPositionLockVersion
) {
}
