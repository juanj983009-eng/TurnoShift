package com.turnoshift.organization.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Puerto de repositorio para la gestión de sedes, scopes de supervisores y autorizaciones de colaboradores.
 */
public interface SiteManagementRepository {

    void acquireSiteLicenseLock(UUID organizationId);

    int getMaxActiveSites(UUID organizationId);

    int countActiveSites(UUID organizationId);

    List<Site> listSitesByOrganizationId(UUID organizationId);

    Optional<Site> findSiteById(UUID organizationId, UUID siteId);

    Site insertSite(Site site);

    Optional<Site> updateSiteName(UUID organizationId, UUID siteId, String name, long expectedLockVersion);

    Optional<Site> updateSiteStatus(UUID organizationId, UUID siteId, boolean isActive, long expectedLockVersion);

    boolean existsSiteCode(UUID organizationId, String code);

    boolean hasOpenDrafts(UUID organizationId, UUID siteId);

    boolean hasActiveOrFuturePublishedAssignments(UUID organizationId, UUID siteId, Instant now);

    // Supervisor scopes
    List<SupervisorUserSummary> listActiveSupervisors(UUID organizationId);

    boolean isSupervisorUser(UUID organizationId, UUID userId);

    List<SupervisorSiteScopeItem> getSupervisorScopes(UUID organizationId, UUID userId);

    void setSupervisorScopes(UUID organizationId, UUID userId, Set<UUID> siteIds, UUID assignerUserId);

    // Employee authorizations
    Optional<UUID> getEmployeeHomeSiteId(UUID organizationId, UUID employeeId);

    List<EmployeeSiteAuthorizationItem> getEmployeeAuthorizations(UUID organizationId, UUID employeeId);

    void setEmployeeAuthorizations(UUID organizationId, UUID employeeId, Set<UUID> siteIds, UUID authorizerUserId);

    boolean employeeHasOpenDraftShifts(UUID organizationId, UUID employeeId, UUID siteId);

    boolean employeeHasActiveOrFuturePublishedShifts(UUID organizationId, UUID employeeId, UUID siteId, Instant now);

    boolean allSitesBelongToOrganization(UUID organizationId, Set<UUID> siteIds);
}
