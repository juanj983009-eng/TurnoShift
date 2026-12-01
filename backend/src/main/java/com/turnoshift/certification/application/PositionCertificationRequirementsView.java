package com.turnoshift.certification.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Vista inmutable completa de los requisitos de certificación de un puesto de trabajo.
 */
public record PositionCertificationRequirementsView(
        UUID positionId,
        String positionCode,
        String positionName,
        long positionLockVersion,
        List<PositionRequirementItemView> requirements
) {
    public PositionCertificationRequirementsView {
        Objects.requireNonNull(positionId, "positionId no puede ser nulo");
        Objects.requireNonNull(positionCode, "positionCode no puede ser nulo");
        Objects.requireNonNull(positionName, "positionName no puede ser nulo");
        requirements = requirements != null ? List.copyOf(requirements) : List.of();
    }
}
