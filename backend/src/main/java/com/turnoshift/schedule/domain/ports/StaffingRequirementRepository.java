package com.turnoshift.schedule.domain.ports;

import com.turnoshift.schedule.domain.coverage.StaffingRequirement;
import com.turnoshift.schedule.domain.coverage.StaffingRequirementWithPosition;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de persistencia para requisitos de dotación operativa de personal.
 */
public interface StaffingRequirementRepository {

    StaffingRequirement save(StaffingRequirement requirement);

    StaffingRequirement update(StaffingRequirement requirement, long expectedLockVersion);

    void delete(UUID organizationId, UUID id, long expectedLockVersion);

    Optional<StaffingRequirement> findById(UUID organizationId, UUID id);

    List<StaffingRequirementWithPosition> findByWeekAndSite(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            LocalDate requirementDate,
            UUID positionId
    );
}
