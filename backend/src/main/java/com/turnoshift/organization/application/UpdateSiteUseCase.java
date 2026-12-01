package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.InvalidSiteDataException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteOptimisticLockException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
public class UpdateSiteUseCase {

    private final SiteManagementRepository repository;

    public UpdateSiteUseCase(SiteManagementRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    @Transactional
    public Site execute(UUID organizationId, UUID siteId, String rawName, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");

        if (rawName == null || rawName.isBlank()) {
            throw new InvalidSiteDataException("El nombre de la sede es obligatorio.");
        }
        String normalizedName = rawName.trim();
        if (normalizedName.length() > 150) {
            throw new InvalidSiteDataException("El nombre de la sede no puede superar los 150 caracteres.");
        }

        Site current = repository.findSiteById(organizationId, siteId)
                .orElseThrow(() -> new SiteNotFoundException(siteId));

        return repository.updateSiteName(organizationId, siteId, normalizedName, expectedLockVersion)
                .orElseThrow(() -> new SiteOptimisticLockException(siteId, expectedLockVersion));
    }
}
