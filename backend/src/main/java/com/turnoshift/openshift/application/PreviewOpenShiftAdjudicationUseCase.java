package com.turnoshift.openshift.application;

import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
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
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class PreviewOpenShiftAdjudicationUseCase {

    private final OpenShiftClaimRepository openShiftClaimRepository;
    private final OpenShiftRepository openShiftRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final Clock clock;

    public PreviewOpenShiftAdjudicationUseCase(
            OpenShiftClaimRepository openShiftClaimRepository,
            OpenShiftRepository openShiftRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            Clock clock
    ) {
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public OpenShiftAdjudicationPreviewResult execute(
            UUID organizationId,
            UUID approverUserId,
            String approverRole,
            UUID claimId,
            Long expectedVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(approverUserId, "approverUserId no puede ser nulo");
        Objects.requireNonNull(approverRole, "approverRole no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(approverRole) && !"ADMINISTRADOR".equalsIgnoreCase(approverRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden previsualizar la adjudicación.");
        }

        OpenShiftClaim claim = openShiftClaimRepository.findById(organizationId, claimId)
                .orElseThrow(() -> new OpenShiftClaimNotFoundException(claimId));

        if (expectedVersion != null && claim.lockVersion() != expectedVersion) {
            throw new OpenShiftClaimConflictException(
                    "La versión esperada de la postulación (" + expectedVersion +
                    ") no coincide con la versión actual (" + claim.lockVersion() + ")"
            );
        }

        if (!claim.isPending()) {
            throw new OpenShiftClaimConflictException(
                    "Solo se pueden adjudicar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ")"
            );
        }

        OpenShift shift = openShiftRepository.findById(organizationId, claim.openShiftId())
                .orElseThrow(() -> new OpenShiftNotFoundException(claim.openShiftId()));

        if (shift.status() != OpenShiftStatus.DISPONIBLE) {
            throw new OpenShiftClaimConflictException(
                    "La oferta de turno abierto ya no está disponible (estado actual: " + shift.status() + ")"
            );
        }

        Instant now = Instant.now(clock);
        if (shift.isExpired(now)) {
            throw new OpenShiftValidationException("No es posible adjudicar turnos desde el inicio del turno inclusive.");
        }

        // Validar empleado activo
        Employee employee = employeeRepository.findById(organizationId, claim.employeeId())
                .orElseThrow(() -> new OpenShiftValidationException("Colaborador no encontrado"));
        if (!employee.isActive()) {
            throw new OpenShiftValidationException("El colaborador postulante se encuentra inactivo");
        }

        // Validar puesto activo y compatibilidad
        Position position = positionRepository.findById(organizationId, shift.positionId())
                .orElseThrow(() -> new OpenShiftValidationException("Puesto del turno no encontrado"));
        if (!position.isActive()) {
            throw new OpenShiftValidationException("El puesto requerido para este turno se encuentra inactivo");
        }

        Schedule schedule = scheduleRepository.findById(organizationId, shift.scheduleId())
                .orElseThrow(() -> new OpenShiftValidationException("Horario de la oferta no encontrado"));

        if (schedule.currentPublicationId() == null) {
            throw new OpenShiftValidationException("El horario de la oferta no cuenta con una publicación vigente");
        }

        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId)
                .orElseThrow(() -> new IllegalStateException("No se ha configurado política activa"));

        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(organizationId)
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        // Reconstruir asignaciones simuladas: turnos publicados vigentes + turno adjudicado nuevo
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, schedule.currentPublicationId()
        );

        List<DraftAssignment> simulated = new ArrayList<>();
        UUID simulatedDraftId = UUID.randomUUID();

        for (PublishedShiftRecord r : publishedShifts) {
            simulated.add(new DraftAssignment(
                    UUID.randomUUID(),
                    organizationId,
                    schedule.id(),
                    simulatedDraftId,
                    r.assignmentId(),
                    r.assignmentRevisionId(),
                    r.employeeId(),
                    r.positionId(),
                    r.interval(),
                    now,
                    now
            ));
        }

        // Agregar el turno a adjudicar como nueva asignación en la simulación
        simulated.add(new DraftAssignment(
                UUID.randomUUID(),
                organizationId,
                schedule.id(),
                simulatedDraftId,
                null,
                null,
                claim.employeeId(),
                shift.positionId(),
                new ShiftInterval(shift.startsAt(), shift.endsAt()),
                now,
                now
        ));

        // Construir contexto de validación
        Set<UUID> empIds = new HashSet<>();
        Set<UUID> posIds = new HashSet<>();
        for (DraftAssignment da : simulated) {
            empIds.add(da.employeeId());
            posIds.add(da.positionId());
        }

        Map<UUID, EmployeeSnapshot> empSnapshots = snapshotPort.findEmployeeSnapshots(organizationId, empIds);
        Map<UUID, PositionSnapshot> posSnapshots = snapshotPort.findPositionSnapshots(organizationId, posIds);

        Instant windowStart = schedule.weekStart().atStartOfDay(orgZone).toInstant();
        Instant windowEnd = schedule.weekStart().plusDays(7).atStartOfDay(orgZone).toInstant();
        List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(
                organizationId, empIds, windowStart, windowEnd
        );

        FrontierShiftsSnapshot frontierShifts = snapshotPort.findFrontierShifts(
                organizationId, schedule.siteId(), schedule.weekStart(), orgZone, policy.minimumRestMinutes()
        );

        int restMinutes = policy.minimumRestMinutes();
        Instant crossSiteWindowStart = windowStart.minus(Duration.ofMinutes(restMinutes + 1440L));
        Instant crossSiteWindowEnd = windowEnd.plus(Duration.ofMinutes(restMinutes + 1440L));

        List<PublishedShiftRecord> externalCommitments = snapshotPort.findCrossSiteCommitments(
                organizationId,
                schedule.siteId(),
                schedule.id(),
                empIds,
                crossSiteWindowStart,
                crossSiteWindowEnd
        );

        BasePublicationSnapshot basePub = snapshotPort.findBasePublicationSnapshot(
                organizationId, schedule.currentPublicationId()
        ).orElse(null);

        Map<UUID, Set<UUID>> positionRequiredCertifications = snapshotPort.findPositionRequiredCertifications(organizationId, posIds);
        Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications = snapshotPort.findEmployeeCertificationSnapshots(organizationId, empIds, orgZone);
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toSet());
        Map<UUID, String> certificationCodes = snapshotPort.findCertificationCodes(organizationId, allCertIds);

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(approverRole);
        ValidationContext context = new ValidationContext(
                organizationId,
                schedule.siteId(),
                schedule.id(),
                schedule.weekStart(),
                orgZone,
                policy,
                basePub,
                empSnapshots,
                posSnapshots,
                unavailabilities,
                frontierShifts,
                now,
                0L,
                externalCommitments,
                Set.of(schedule.siteId()),
                isGlobal,
                positionRequiredCertifications,
                employeeCertifications,
                certificationCodes
        );

        ScheduleValidationResult valResult = ScheduleValidationEngine.validate(context, simulated);

        return new OpenShiftAdjudicationPreviewResult(
                claim.id(),
                shift.id(),
                claim.employeeId(),
                claim.lockVersion(),
                policy.policyVersionId(),
                valResult.blockingErrors().isEmpty(),
                valResult.blockingErrors(),
                valResult.warnings(),
                valResult.validationFingerprintHex(),
                !valResult.warnings().isEmpty()
        );
    }
}
