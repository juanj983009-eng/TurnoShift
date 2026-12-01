package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.PrimarySiteProtectedException;
import com.turnoshift.organization.domain.Site;
import com.turnoshift.organization.domain.SiteHasPendingCommitmentsException;
import com.turnoshift.organization.domain.SiteLicenseLimitExceededException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.organization.domain.SiteOptimisticLockException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

@Service
public class ChangeSiteStatusUseCase {

    private final SiteManagementRepository repository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    @Autowired
    public ChangeSiteStatusUseCase(
            SiteManagementRepository repository,
            PlanningOperationalLockPort planningOperationalLockPort,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public ChangeSiteStatusUseCase(
            SiteManagementRepository repository,
            PlanningOperationalLockPort planningOperationalLockPort
    ) {
        this(repository, planningOperationalLockPort, Clock.systemUTC());
    }

    @Transactional
    public Site execute(UUID organizationId, UUID siteId, boolean newActiveStatus, long expectedLockVersion) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(siteId, "siteId no puede ser nulo");

        // Orden global de candados: L2 (planificación) -> L3 (módulo sedes / licencia)
        planningOperationalLockPort.acquirePlanningLock(organizationId);
        repository.acquireSiteLicenseLock(organizationId);

        Site site = repository.findSiteById(organizationId, siteId)
                .orElseThrow(() -> new SiteNotFoundException(siteId));

        if (site.isActive() == newActiveStatus) {
            return site;
        }

        if (!newActiveStatus) {
            // Desactivación
            if (site.isPrimary()) {
                throw new PrimarySiteProtectedException(siteId);
            }

            if (repository.hasOpenDrafts(organizationId, siteId)) {
                throw new SiteHasPendingCommitmentsException(
                        "No se puede desactivar la sede porque contiene borradores de planificación abiertos."
                );
            }

            if (repository.hasActiveOrFuturePublishedAssignments(organizationId, siteId, clock.instant())) {
                throw new SiteHasPendingCommitmentsException(
                        "No se puede desactivar la sede porque contiene publicaciones de horarios con turnos vigentes o futuros."
                );
            }
        } else {
            // Activación
            int maxSites = repository.getMaxActiveSites(organizationId);
            int currentActive = repository.countActiveSites(organizationId);
            if (currentActive >= maxSites) {
                throw new SiteLicenseLimitExceededException(currentActive, maxSites);
            }
        }

        return repository.updateSiteStatus(organizationId, siteId, newActiveStatus, expectedLockVersion)
                .orElseThrow(() -> new SiteOptimisticLockException(siteId, expectedLockVersion));
    }
}
