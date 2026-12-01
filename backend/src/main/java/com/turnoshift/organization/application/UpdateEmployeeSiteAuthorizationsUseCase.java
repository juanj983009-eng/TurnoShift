package com.turnoshift.organization.application;

import com.turnoshift.organization.domain.EmployeeHasPendingCommitmentsException;
import com.turnoshift.organization.domain.EmployeeHomeSiteRequiredException;
import com.turnoshift.organization.domain.EmployeeSiteAuthorizationItem;
import com.turnoshift.organization.domain.InvalidSiteDataException;
import com.turnoshift.organization.domain.SiteManagementRepository;
import com.turnoshift.organization.domain.SiteNotFoundException;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class UpdateEmployeeSiteAuthorizationsUseCase {

    private final SiteManagementRepository repository;
    private final PlanningOperationalLockPort planningOperationalLockPort;
    private final Clock clock;

    @Autowired
    public UpdateEmployeeSiteAuthorizationsUseCase(
            SiteManagementRepository repository,
            PlanningOperationalLockPort planningOperationalLockPort,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.planningOperationalLockPort = Objects.requireNonNull(planningOperationalLockPort, "planningOperationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    public UpdateEmployeeSiteAuthorizationsUseCase(
            SiteManagementRepository repository,
            PlanningOperationalLockPort planningOperationalLockPort
    ) {
        this(repository, planningOperationalLockPort, Clock.systemUTC());
    }

    @Transactional
    public List<EmployeeSiteAuthorizationItem> execute(UUID organizationId, UUID employeeId, Set<UUID> siteIds, UUID authorizerUserId) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(siteIds, "siteIds no puede ser nulo");

        // Orden global de candados: L2 (planificación)
        planningOperationalLockPort.acquirePlanningLock(organizationId);

        UUID homeSiteId = repository.getEmployeeHomeSiteId(organizationId, employeeId)
                .orElseThrow(() -> new SiteNotFoundException(employeeId));

        if (siteIds.isEmpty()) {
            throw new InvalidSiteDataException("Debe asignar al menos una sede autorizada.");
        }

        if (!siteIds.contains(homeSiteId)) {
            throw new EmployeeHomeSiteRequiredException(homeSiteId);
        }

        if (!repository.allSitesBelongToOrganization(organizationId, siteIds)) {
            throw new InvalidSiteDataException("Una o más sedes no pertenecen a la organización.");
        }

        List<EmployeeSiteAuthorizationItem> currentAuths = repository.getEmployeeAuthorizations(organizationId, employeeId);
        Set<UUID> currentSiteIds = currentAuths.stream()
                .map(EmployeeSiteAuthorizationItem::siteId)
                .collect(Collectors.toSet());

        Set<UUID> removedSiteIds = new HashSet<>(currentSiteIds);
        removedSiteIds.removeAll(siteIds);

        Instant now = clock.instant();
        for (UUID removedSiteId : removedSiteIds) {
            if (repository.employeeHasOpenDraftShifts(organizationId, employeeId, removedSiteId)) {
                throw new EmployeeHasPendingCommitmentsException(
                        "No se puede retirar la autorización de la sede porque el colaborador tiene turnos asignados en borradores abiertos."
                );
            }
            if (repository.employeeHasActiveOrFuturePublishedShifts(organizationId, employeeId, removedSiteId, now)) {
                throw new EmployeeHasPendingCommitmentsException(
                        "No se puede retirar la autorización de la sede porque el colaborador tiene turnos publicados vigentes o futuros en ella."
                );
            }
        }

        repository.setEmployeeAuthorizations(organizationId, employeeId, siteIds, authorizerUserId);
        return repository.getEmployeeAuthorizations(organizationId, employeeId);
    }
}
