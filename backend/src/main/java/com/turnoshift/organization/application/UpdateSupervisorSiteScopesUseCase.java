package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.InvalidSiteDataException;
import com.turnoshift.organization.domain.InvalidSupervisorRoleException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SupervisorSiteScopeItem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class UpdateSupervisorSiteScopesUseCase {

    private final SiteManagementRepository repository;

    public UpdateSupervisorSiteScopesUseCase(SiteManagementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional
    public List<SupervisorSiteScopeItem> execute(UUID organizationId, UUID userId, Set<UUID> siteIds, UUID assignerUserId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(siteIds, "siteIds no puede ser nulo");

        if (!repository.isSupervisorUser(organizationId, userId)) {
            throw new InvalidSupervisorRoleException(userId);
        }

        if (siteIds.isEmpty()) {
            throw new InvalidSiteDataException("Debe asignar al menos una sede al supervisor.");
        }

        if (!repository.allSitesBelongToOrganization(organizationId, siteIds)) {
            throw new InvalidSiteDataException("Una o más sedes no pertenecen a la organización.");
        }

        repository.setSupervisorScopes(organizationId, userId, siteIds, assignerUserId);
        return repository.getSupervisorScopes(organizationId, userId);
    }
}
