package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.InvalidSiteDataException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteCodeAlreadyExistsException;
import com.turnoshift.organization.domain.SiteLicenseLimitExceededException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class CreateSiteUseCase {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9-]+$");
    private final SiteManagementRepository repository;
    private final PlanningOperationalLockPort planningOperationalLockPort;

    @Autowired
    public CreateSiteUseCase(
            SiteManagementRepository repository,
            PlanningOperationalLockPort planningOperationalLockPort
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
    }

    @Transactional
    public Site execute(UUID organizationId, String rawCode, String rawName) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");

        if (rawCode == null || rawCode.isBlank()) {
            throw new InvalidSiteDataException("El código de la sede es obligatorio.");
        }
        String normalizedCode = rawCode.trim().toUpperCase();
        if (normalizedCode.length() < 2 || normalizedCode.length() > 32 || !CODE_PATTERN.matcher(normalizedCode).matches()) {
            throw new InvalidSiteDataException("El código de la sede debe tener entre 2 y 32 caracteres alfanuméricos y guiones.");
        }

        if (rawName == null || rawName.isBlank()) {
            throw new InvalidSiteDataException("El nombre de la sede es obligatorio.");
        }
        String normalizedName = rawName.trim();
        if (normalizedName.length() > 150) {
            throw new InvalidSiteDataException("El nombre de la sede no puede superar los 150 caracteres.");
        }

        // Orden global de candados: L2 (planificación) -> L3 (módulo sedes / licencia)
        planningOperationalLockPort.acquirePlanningLock(organizationId);
        repository.acquireSiteLicenseLock(organizationId);

        int maxSites = repository.getMaxActiveSites(organizationId);
        int currentActive = repository.countActiveSites(organizationId);
        if (currentActive >= maxSites) {
            throw new SiteLicenseLimitExceededException(currentActive, maxSites);
        }

        if (repository.existsSiteCode(organizationId, normalizedCode)) {
            throw new SiteCodeAlreadyExistsException(normalizedCode);
        }

        Site newSite = new Site(
                UUID.randomUUID(),
                organizationId,
                normalizedCode,
                normalizedName,
                true,
                false,
                0L,
                Instant.now(),
                Instant.now()
        );

        return repository.insertSite(newSite);
    }
}
