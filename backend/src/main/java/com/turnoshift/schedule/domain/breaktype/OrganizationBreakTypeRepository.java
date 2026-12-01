package com.turnoshift.schedule.domain.breaktype;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationBreakTypeRepository {

    List<OrganizationBreakType> findAll(UUID organizationId, Boolean activeOnly);

    Optional<OrganizationBreakType> findById(UUID organizationId, UUID id);

    Optional<OrganizationBreakType> findByCode(UUID organizationId, String code);

    OrganizationBreakType create(OrganizationBreakType breakType);

    OrganizationBreakType update(OrganizationBreakType breakType, long expectedLockVersion);

    OrganizationBreakType changeStatus(UUID organizationId, UUID id, boolean isActive, long expectedLockVersion);
}
