package com.turnoshift.certification.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Puerto de repositorio para gestionar los requisitos de certificación asociados a los puestos de trabajo.
 */
public interface PositionCertificationRequirementRepository {

    List<PositionCertificationRequirement> findByPositionId(UUID organizationId, UUID positionId);

    Map<UUID, Set<UUID>> findRequirementsByPositionIds(UUID organizationId, Set<UUID> positionIds);

    List<UUID> findPositionIdsByCertificationId(UUID organizationId, UUID certificationId);

    void addRequirement(PositionCertificationRequirement requirement);

    void removeRequirement(UUID organizationId, UUID positionId, UUID certificationId);

    void replaceRequirements(UUID organizationId, UUID positionId, Set<UUID> certificationIds, UUID userId, Instant now);
}
