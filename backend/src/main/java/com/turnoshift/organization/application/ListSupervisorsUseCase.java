package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SupervisorUserSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Lista los usuarios activos con rol SUPERVISOR de una organización.
 */
@Service
public class ListSupervisorsUseCase {

    private final SiteManagementRepository repository;

    public ListSupervisorsUseCase(SiteManagementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<SupervisorUserSummary> execute(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        return repository.listActiveSupervisors(organizationId);
    }
}
