package com.turnoshift.openshift.application;

import com.turnoshift.notification.application.SchedulePublicationNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.openshift.domain.OpenShift;
import com.turnoshift.openshift.domain.OpenShiftClaim;
import com.turnoshift.openshift.domain.OpenShiftClaimConflictException;
import com.turnoshift.openshift.domain.OpenShiftClaimNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftClaimStatus;
import com.turnoshift.openshift.domain.OpenShiftNotFoundException;
import com.turnoshift.openshift.domain.OpenShiftStatus;
import com.turnoshift.openshift.domain.OpenShiftValidationException;
import com.turnoshift.openshift.domain.ports.OpenShiftClaimRepository;
import com.turnoshift.openshift.domain.ports.OpenShiftRepository;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.Assignment;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlanningChangeSet;
import com.turnoshift.schedule.domain.PlanningChangeType;
import com.turnoshift.schedule.domain.PlanningWarningAcknowledgement;
import com.turnoshift.schedule.domain.PublicationOrigin;
import com.turnoshift.schedule.domain.PublishedAssignmentRef;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.SchedulePublication;
import com.turnoshift.schedule.domain.ShiftInterval;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.PublicationBlockedByErrorsException;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.ports.UnacknowledgedWarningsException;
import com.turnoshift.schedule.domain.ports.ValidationFingerprintMismatchException;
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
import com.turnoshift.schedule.domain.validation.ValidationWarning;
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
public class ApproveOpenShiftClaimUseCase {

    private final OpenShiftClaimRepository openShiftClaimRepository;
    private final OpenShiftRepository openShiftRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final Clock clock;
    private final SchedulePublicationNotificationService notificationService;

    @org.springframework.beans.factory.annotation.Autowired
    public ApproveOpenShiftClaimUseCase(
            OpenShiftClaimRepository openShiftClaimRepository,
            OpenShiftRepository openShiftRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            Clock clock,
            SchedulePublicationNotificationService notificationService
    ) {
        this.openShiftClaimRepository = Objects.requireNonNull(openShiftClaimRepository, "openShiftClaimRepository no puede ser nulo");
        this.openShiftRepository = Objects.requireNonNull(openShiftRepository, "openShiftRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
    }

    public ApproveOpenShiftClaimUseCase(
            OpenShiftClaimRepository openShiftClaimRepository,
            OpenShiftRepository openShiftRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            Clock clock
    ) {
        this(openShiftClaimRepository, openShiftRepository, scheduleRepository, publicationRepository, snapshotPort, organizationConfigurationRepository, operationalLockPort, employeeRepository, positionRepository, clock, null);
    }

    @Transactional
    public OpenShiftAdjudicationResult execute(ApproveOpenShiftClaimCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");

        // 1. Autorización de rol
        if (!"SUPERVISOR".equalsIgnoreCase(command.approverRole()) && !"ADMINISTRADOR".equalsIgnoreCase(command.approverRole())) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden adjudicar turnos abiertos.");
        }

        // 2. Adquirir candado operativo de planificación por organización
        operationalLockPort.acquirePlanningLock(command.organizationId());

        // 3. Consultar y validar postulación
        OpenShiftClaim claim = openShiftClaimRepository.findById(command.organizationId(), command.claimId())
                .orElseThrow(() -> new OpenShiftClaimNotFoundException(command.claimId()));

        if (claim.lockVersion() != command.expectedVersion()) {
            throw new OpenShiftClaimConflictException(
                    "La versión esperada de la postulación (" + command.expectedVersion() +
                    ") no coincide con la versión actual (" + claim.lockVersion() + ")"
            );
        }

        if (!claim.isPending()) {
            throw new OpenShiftClaimConflictException(
                    "Solo se pueden adjudicar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ")"
            );
        }

        // 4. Consultar y validar turno abierto
        OpenShift shift = openShiftRepository.findById(command.organizationId(), claim.openShiftId())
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

        // 5. Validar colaborador y puesto activo
        Employee employee = employeeRepository.findById(command.organizationId(), claim.employeeId())
                .orElseThrow(() -> new OpenShiftValidationException("Colaborador no encontrado"));
        if (!employee.isActive()) {
            throw new OpenShiftValidationException("El colaborador postulante se encuentra inactivo");
        }

        Position position = positionRepository.findById(command.organizationId(), shift.positionId())
                .orElseThrow(() -> new OpenShiftValidationException("Puesto del turno no encontrado"));
        if (!position.isActive()) {
            throw new OpenShiftValidationException("El puesto requerido para este turno se encuentra inactivo");
        }

        // 6. Consultar horario semanal y su publicación vigente
        Schedule schedule = scheduleRepository.findById(command.organizationId(), shift.scheduleId())
                .orElseThrow(() -> new OpenShiftValidationException("Horario de la oferta no encontrado"));

        if (schedule.currentPublicationId() == null) {
            throw new OpenShiftValidationException("El horario de la oferta no cuenta con una publicación vigente");
        }

        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(command.organizationId())
                .orElseThrow(() -> new IllegalStateException("No se ha configurado política activa"));

        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(command.organizationId())
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        // 7. Re-evaluar simulación en caliente con motor de planificación oficial
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(
                command.organizationId(), schedule.currentPublicationId()
        );

        List<DraftAssignment> simulated = new ArrayList<>();
        UUID simulatedDraftId = UUID.randomUUID();

        for (PublishedShiftRecord r : publishedShifts) {
            simulated.add(new DraftAssignment(
                    UUID.randomUUID(),
                    command.organizationId(),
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

        simulated.add(new DraftAssignment(
                UUID.randomUUID(),
                command.organizationId(),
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

        Set<UUID> empIds = new HashSet<>();
        Set<UUID> posIds = new HashSet<>();
        for (DraftAssignment da : simulated) {
            empIds.add(da.employeeId());
            posIds.add(da.positionId());
        }

        Map<UUID, EmployeeSnapshot> empSnapshots = snapshotPort.findEmployeeSnapshots(command.organizationId(), empIds);
        Map<UUID, PositionSnapshot> posSnapshots = snapshotPort.findPositionSnapshots(command.organizationId(), posIds);

        Instant windowStart = schedule.weekStart().atStartOfDay(orgZone).toInstant();
        Instant windowEnd = schedule.weekStart().plusDays(7).atStartOfDay(orgZone).toInstant();
        List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(
                command.organizationId(), empIds, windowStart, windowEnd
        );

        FrontierShiftsSnapshot frontierShifts = snapshotPort.findFrontierShifts(
                command.organizationId(), schedule.siteId(), schedule.weekStart(), orgZone, policy.minimumRestMinutes()
        );

        int restMinutes = policy.minimumRestMinutes();
        Instant crossSiteWindowStart = windowStart.minus(Duration.ofMinutes(restMinutes + 1440L));
        Instant crossSiteWindowEnd = windowEnd.plus(Duration.ofMinutes(restMinutes + 1440L));

        List<PublishedShiftRecord> externalCommitments = snapshotPort.findCrossSiteCommitments(
                command.organizationId(),
                schedule.siteId(),
                schedule.id(),
                empIds,
                crossSiteWindowStart,
                crossSiteWindowEnd
        );

        BasePublicationSnapshot basePub = snapshotPort.findBasePublicationSnapshot(
                command.organizationId(), schedule.currentPublicationId()
        ).orElse(null);

        Map<UUID, Set<UUID>> positionRequiredCertifications = snapshotPort.findPositionRequiredCertifications(command.organizationId(), posIds);
        Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications = snapshotPort.findEmployeeCertificationSnapshots(command.organizationId(), empIds, orgZone);
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toSet());
        Map<UUID, String> certificationCodes = snapshotPort.findCertificationCodes(command.organizationId(), allCertIds);

        boolean isGlobal = "ADMINISTRADOR".equalsIgnoreCase(command.approverRole());
        ValidationContext context = new ValidationContext(
                command.organizationId(),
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

        if (command.validationFingerprint() == null || command.validationFingerprint().isBlank()) {
            throw new ValidationFingerprintMismatchException(
                    "La huella de validación de la previsualización previa es obligatoria para aprobar la adjudicación",
                    null,
                    valResult.validationFingerprintHex()
            );
        }

        if (!valResult.validationFingerprintHex().equalsIgnoreCase(command.validationFingerprint().trim())) {
            throw new ValidationFingerprintMismatchException(
                    "La huella de validación recalculada difiere de la esperada por el supervisor",
                    command.validationFingerprint(),
                    valResult.validationFingerprintHex()
            );
        }

        if (!valResult.blockingErrors().isEmpty()) {
            throw new PublicationBlockedByErrorsException(
                    "La adjudicación no puede ser aprobada debido a errores bloqueantes de validación",
                    valResult.blockingErrors()
            );
        }

        if (!valResult.warnings().isEmpty()) {
            Set<String> acks = command.acknowledgedWarningFingerprints();
            List<ValidationWarning> unacknowledged = valResult.warnings().stream()
                    .filter(w -> !acks.contains(w.warningFingerprintHex().toLowerCase())
                            && !acks.contains(w.warningFingerprintHex().toUpperCase()))
                    .toList();
            if (!unacknowledged.isEmpty()) {
                throw new UnacknowledgedWarningsException(
                        "Existen advertencias operativas que requieren confirmación explícita (DEC-04)",
                        unacknowledged
                );
            }
            if (command.reason() == null || command.reason().isBlank()) {
                throw new UnacknowledgedWarningsException(
                        "Se requiere un motivo obligatorio al aprobar con advertencias (DEC-04)",
                        valResult.warnings()
                );
            }
        }

        // 8. Crear nueva publicación oficial inmutable
        String empName = empSnapshots.containsKey(claim.employeeId()) ? empSnapshots.get(claim.employeeId()).displayName() : "Colaborador";
        String posName = posSnapshots.containsKey(shift.positionId()) ? posSnapshots.get(shift.positionId()).name() : "Puesto";

        int nextPubNum = publicationRepository.findNextPublicationNumber(command.organizationId(), schedule.id());
        UUID changeSetId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID newAssignmentId = UUID.randomUUID();
        UUID newRevisionId = UUID.randomUUID();

        PlanningChangeSet changeSet = new PlanningChangeSet(
                changeSetId,
                command.organizationId(),
                schedule.id(),
                PlanningChangeType.ADJUDICACION_TURNO_ABIERTO,
                command.approverUserId(),
                policy.policyVersionId(),
                null,
                command.reason(),
                false,
                valResult.validationFingerprint(),
                1,
                command.correlationId() != null ? command.correlationId() : UUID.randomUUID(),
                now
        );

        List<PlanningWarningAcknowledgement> acksList = new ArrayList<>();
        for (ValidationWarning w : valResult.warnings()) {
            acksList.add(new PlanningWarningAcknowledgement(
                    UUID.randomUUID(),
                    command.organizationId(),
                    changeSetId,
                    w.employeeId(),
                    w.code().name(),
                    schedule.weekStart(),
                    schedule.weekStart().plusDays(7),
                    orgZone,
                    w.plannedMinutes(),
                    w.thresholdMinutes(),
                    w.warningFingerprint(),
                    1,
                    null,
                    now
            ));
        }

        Assignment newAssignment = new Assignment(newAssignmentId, command.organizationId(), schedule.id(), now);
        AssignmentRevision newRevision = new AssignmentRevision(
                newRevisionId,
                command.organizationId(),
                schedule.id(),
                newAssignmentId,
                1,
                claim.employeeId(),
                shift.positionId(),
                new ShiftInterval(shift.startsAt(), shift.endsAt()),
                empName,
                posName,
                command.approverUserId(),
                now
        );

        List<PublishedAssignmentRef> pubRefs = new ArrayList<>();
        for (PublishedShiftRecord r : publishedShifts) {
            pubRefs.add(new PublishedAssignmentRef(r.assignmentId(), r.assignmentRevisionId()));
        }
        pubRefs.add(new PublishedAssignmentRef(newAssignmentId, newRevisionId));

        SchedulePublication pub = new SchedulePublication(
                pubId,
                command.organizationId(),
                schedule.id(),
                nextPubNum,
                schedule.currentPublicationId(),
                policy.policyVersionId(),
                orgZone,
                PublicationOrigin.TURNO_ABIERTO,
                changeSetId,
                now,
                pubRefs
        );

        SchedulePublication createdPub = publicationRepository.createPublicationAtomic(
                pub,
                changeSet,
                acksList,
                List.of(newAssignment),
                List.of(newRevision),
                pubRefs,
                0L,
                schedule.lockVersion()
        );

        // 9. Actualización atómica de turno abierto y postulaciones
        boolean claimUpdated = openShiftClaimRepository.updateStatusWithOptimisticLock(
                command.organizationId(),
                claim.id(),
                OpenShiftClaimStatus.PENDIENTE,
                OpenShiftClaimStatus.APROBADA,
                null,
                null,
                changeSetId,
                command.expectedVersion(),
                now
        );

        if (!claimUpdated) {
            throw new OpenShiftClaimConflictException("La postulación ya no se encuentra en estado PENDIENTE o fue modificada concurrentemente.");
        }

        boolean shiftUpdated = openShiftRepository.updateStatusWithOptimisticLock(
                command.organizationId(),
                shift.id(),
                OpenShiftStatus.DISPONIBLE,
                OpenShiftStatus.ADJUDICADO,
                shift.lockVersion(),
                now
        );

        if (!shiftUpdated) {
            throw new OpenShiftClaimConflictException("La oferta de turno abierto ya fue adjudicada o modificada concurrentemente.");
        }

        // Descartar automáticamente las postulaciones restantes para esta misma oferta
        openShiftClaimRepository.discardOtherPendingClaims(command.organizationId(), shift.id(), claim.id(), now);

        if (notificationService != null && claim.employeeId() != null) {
            notificationService.notifyPublication(
                    command.organizationId(),
                    schedule.id(),
                    schedule.weekStart(),
                    createdPub.id(),
                    createdPub.publicationNumber(),
                    NotificationType.TURNO_ABIERTO_ADJUDICADO,
                    "Turno abierto adjudicado",
                    "Tu postulación de turno para la semana del " + schedule.weekStart() + " ha sido aprobada e integrada a tu horario.",
                    List.of(claim.employeeId()),
                    now
            );
        }

        return new OpenShiftAdjudicationResult(
                claim.id(),
                shift.id(),
                claim.employeeId(),
                OpenShiftClaimStatus.APROBADA,
                OpenShiftStatus.ADJUDICADO,
                claim.lockVersion() + 1,
                shift.lockVersion() + 1,
                changeSetId,
                createdPub.id(),
                createdPub.publicationNumber()
        );
    }
}
