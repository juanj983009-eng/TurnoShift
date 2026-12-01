package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteManagementRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ListSitesUseCase {

    private final SiteManagementRepository repository;

    public ListSitesUseCase(SiteManagementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public List<Site> execute(UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        return repository.listSitesByOrganizationId(organizationId);
    }
}
