package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.InvalidSupervisorRoleException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SupervisorSiteScopeItem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class GetSupervisorSiteScopesUseCase {

    private final SiteManagementRepository repository;

    public GetSupervisorSiteScopesUseCase(SiteManagementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<SupervisorSiteScopeItem> execute(UUID organizationId, UUID userId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");

        if (!repository.isSupervisorUser(organizationId, userId)) {
            throw new InvalidSupervisorRoleException(userId);
        }

        return repository.getSupervisorScopes(organizationId, userId);
    }
}
