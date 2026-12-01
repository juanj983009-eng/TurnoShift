package com.turnoshift.schedule.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.DraftNotFoundException;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PolicyNotConfiguredException;
import com.turnoshift.schedule.domain.ports.ScheduleDraftRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.BasePublicationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.ScheduleValidationEngine;
import com.turnoshift.schedule.domain.validation.ScheduleValidationResult;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.turnoshift.schedule.domain.PublishedShiftRecord;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Caso de uso para evaluar interactivamente las reglas de validación sobre un borrador semanal.
 */
@Service
public class ValidateScheduleDraftUseCase {

    private final ScheduleDraftRepository draftRepository;
    private final ScheduleRepository scheduleRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public ValidateScheduleDraftUseCase(
            ScheduleDraftRepository draftRepository,
            ScheduleRepository scheduleRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.draftRepository = Objects.requireNonNull(draftRepository, "draftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public ScheduleValidationResult execute(UUID organizationId, UUID draftId) {
        return execute(organizationId, draftId, Set.of(), true);
    }

    @Transactional(readOnly = true)
    public ScheduleValidationResult execute(
            UUID organizationId,
            UUID draftId,
            Set<UUID> actorAuthorizedSiteIds,
            boolean actorHasGlobalAccess
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draftId, "draftId no puede ser nulo");

        ScheduleDraft draft = draftRepository.findById(organizationId, draftId)
                .orElseThrow(() -> new DraftNotFoundException("Borrador no encontrado: " + draftId));

        Schedule schedule = scheduleRepository.findById(organizationId, draft.scheduleId())
                .orElseThrow(() -> new ScheduleDomainException("Horario asociado no encontrado: " + draft.scheduleId()));

        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId)
                .orElseThrow(() -> new PolicyNotConfiguredException("No hay una política operativa activa configurada para la organización"));

        Set<UUID> employeeIds = draft.assignments().stream()
                .map(DraftAssignment::employeeId)
                .collect(Collectors.toSet());
        Set<UUID> positionIds = draft.assignments().stream()
                .map(DraftAssignment::positionId)
                .collect(Collectors.toSet());

        Map<UUID, EmployeeSnapshot> employees = snapshotPort.findEmployeeSnapshots(organizationId, employeeIds);
        Map<UUID, PositionSnapshot> positions = snapshotPort.findPositionSnapshots(organizationId, positionIds);

        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());

        Instant windowStart = schedule.weekStart().atStartOfDay(zoneId).toInstant();
        Instant windowEnd = schedule.weekStart().plusDays(7).atStartOfDay(zoneId).toInstant();
        List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(organizationId, employeeIds, windowStart, windowEnd);

        FrontierShiftsSnapshot frontiers = snapshotPort.findFrontierShifts(
                organizationId,
                schedule.siteId(),
                schedule.weekStart(),
                zoneId,
                policy.minimumRestMinutes()
        );

        int restMinutes = policy.minimumRestMinutes();
        Instant crossSiteWindowStart = windowStart.minus(Duration.ofMinutes(restMinutes + 1440L));
        Instant crossSiteWindowEnd = windowEnd.plus(Duration.ofMinutes(restMinutes + 1440L));

        List<PublishedShiftRecord> externalCommitments = snapshotPort.findCrossSiteCommitments(
                organizationId,
                schedule.siteId(),
                schedule.id(),
                employeeIds,
                crossSiteWindowStart,
                crossSiteWindowEnd
        );

        BasePublicationSnapshot basePublication = draft.basePublicationId() != null
                ? snapshotPort.findBasePublicationSnapshot(organizationId, draft.basePublicationId()).orElse(null)
                : null;

        Map<UUID, Set<UUID>> positionRequiredCertifications = snapshotPort.findPositionRequiredCertifications(organizationId, positionIds);
        Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications = snapshotPort.findEmployeeCertificationSnapshots(organizationId, employeeIds, zoneId);
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Map<UUID, String> certificationCodes = snapshotPort.findCertificationCodes(organizationId, allCertIds);

        ValidationContext ctx = new ValidationContext(
                organizationId,
                schedule.siteId(),
                schedule.id(),
                schedule.weekStart(),
                zoneId,
                policy,
                basePublication,
                employees,
                positions,
                unavailabilities,
                frontiers,
                clock.instant(),
                draft.lockVersion(),
                externalCommitments,
                actorAuthorizedSiteIds,
                actorHasGlobalAccess,
                positionRequiredCertifications,
                employeeCertifications,
                certificationCodes
        );

        return ScheduleValidationEngine.validate(ctx, draft.assignments());
    }
}
