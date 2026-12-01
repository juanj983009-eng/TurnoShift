package com.turnoshift.rotation.application;

import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.rotation.domain.EmployeeRotationSubscription;
import com.turnoshift.rotation.domain.EmployeeRotationSubscriptionRepository;
import com.turnoshift.rotation.domain.RotationPattern;
import com.turnoshift.rotation.domain.RotationPatternDay;
import com.turnoshift.rotation.domain.RotationPatternRepository;
import com.turnoshift.rotation.domain.RotationProjectionEngine;
import com.turnoshift.rotation.domain.RotationProposal;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ScheduleDomainException;
import com.turnoshift.schedule.domain.ScheduleDraft;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PolicyNotConfiguredException;
import com.turnoshift.schedule.domain.validation.BasePublicationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.schedule.domain.validation.EmployeeSnapshot;
import com.turnoshift.schedule.domain.validation.FrontierShiftsSnapshot;
import com.turnoshift.schedule.domain.validation.PolicyVersionSnapshot;
import com.turnoshift.schedule.domain.validation.PositionSnapshot;
import com.turnoshift.schedule.domain.validation.UnavailabilitySnapshot;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Servicio auxiliar para la proyección y re-cálculo determinista de propuestas rotativas.
 * Centraliza la construcción de ValidationContext y la ejecución de RotationProjectionEngine
 * garantizando simetría matemática exacta entre la previsualización y la aplicación.
 */
@Service
public class RotationPlanningSupportService {

    private final EmployeeRotationSubscriptionRepository subscriptionRepository;
    private final RotationPatternRepository patternRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public RotationPlanningSupportService(
            EmployeeRotationSubscriptionRepository subscriptionRepository,
            RotationPatternRepository patternRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.subscriptionRepository = Objects.requireNonNull(subscriptionRepository, "subscriptionRepository no puede ser nulo");
        this.patternRepository = Objects.requireNonNull(patternRepository, "patternRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public RotationProposal computeProposal(
            UUID organizationId,
            ScheduleDraft draft,
            Schedule schedule,
            Set<UUID> actorAuthorizedSiteIds,
            boolean actorHasGlobalAccess
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(draft, "draft no puede ser nulo");
        Objects.requireNonNull(schedule, "schedule no puede ser nulo");

        // 1. Obtener zona horaria de la organización
        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new ScheduleDomainException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());

        // 2. Consultar suscripciones activas para la semana
        List<EmployeeRotationSubscription> subscriptions = subscriptionRepository.findActiveBySiteAndDateRange(
                organizationId,
                schedule.siteId(),
                schedule.weekStart(),
                schedule.weekStart().plusDays(6)
        );

        // 3. Consultar patrones de las suscripciones
        Map<UUID, RotationPattern> patternsById = new HashMap<>();
        for (EmployeeRotationSubscription sub : subscriptions) {
            patternRepository.findById(organizationId, sub.patternId())
                    .ifPresent(p -> patternsById.put(p.id(), p));
        }

        // 4. Recolectar empleados y puestos involucrados en borrador y proyecciones
        Set<UUID> employeeIds = new HashSet<>();
        Set<UUID> positionIds = new HashSet<>();

        for (DraftAssignment a : draft.assignments()) {
            employeeIds.add(a.employeeId());
            positionIds.add(a.positionId());
        }

        for (EmployeeRotationSubscription sub : subscriptions) {
            employeeIds.add(sub.employeeId());
            if (sub.customPositionId() != null) {
                positionIds.add(sub.customPositionId());
            }
            RotationPattern pattern = patternsById.get(sub.patternId());
            if (pattern != null) {
                for (RotationPatternDay d : pattern.days()) {
                    if (d.positionId() != null) {
                        positionIds.add(d.positionId());
                    }
                }
            }
        }

        // 5. Cargar instantáneas operativas
        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId)
                .orElseThrow(() -> new PolicyNotConfiguredException("No hay una política operativa activa configurada"));

        Map<UUID, EmployeeSnapshot> employees = snapshotPort.findEmployeeSnapshots(organizationId, employeeIds);
        Map<UUID, PositionSnapshot> positions = snapshotPort.findPositionSnapshots(organizationId, positionIds);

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

        ValidationContext validationContext = new ValidationContext(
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
                actorAuthorizedSiteIds != null ? actorAuthorizedSiteIds : Set.of(),
                actorHasGlobalAccess,
                positionRequiredCertifications,
                employeeCertifications,
                certificationCodes
        );

        // 6. Generar propuesta determinista con PRESERVE_EXISTING
        return RotationProjectionEngine.generateProposal(
                schedule.siteId(),
                schedule.id(),
                draft.id(),
                schedule.weekStart(),
                zoneId,
                subscriptions,
                patternsById,
                draft.assignments(),
                validationContext,
                clock.instant()
        );
    }
}
