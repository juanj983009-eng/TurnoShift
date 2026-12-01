package com.turnoshift.swap.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.notification.application.SchedulePublicationNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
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
import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.schedule.domain.validation.ValidationWarning;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapExpiredException;
import com.turnoshift.swap.domain.SwapInvalidatedException;
import com.turnoshift.swap.domain.SwapNotFoundException;
import com.turnoshift.swap.domain.SwapParticipantIneligibleException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapSelfApprovalException;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class ApproveSwapRequestUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final SchedulePublicationNotificationService notificationService;

    @org.springframework.beans.factory.annotation.Autowired
    public ApproveSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            SchedulePublicationNotificationService notificationService
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
    }

    public ApproveSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(swapRequestRepository, scheduleRepository, publicationRepository, snapshotPort, organizationConfigurationRepository, operationalLockPort, clock, null);
    }

    @Transactional
    public SwapApprovalResult execute(ApproveSwapCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");

        operationalLockPort.acquirePlanningLock(command.organizationId());

        SwapRequest swap = swapRequestRepository.findById(command.organizationId(), command.swapId())
                .orElseThrow(() -> new SwapNotFoundException(command.swapId()));

        if (swap.lockVersion() != command.expectedVersion()) {
            throw new SwapConflictException("La versión esperada de la solicitud (" + command.expectedVersion() +
                    ") no coincide con la versión actual (" + swap.lockVersion() + ")");
        }

        if (swap.status() != SwapStatus.PENDIENTE_SUPERVISOR) {
            throw new InvalidSwapActionException("Solo se pueden aprobar solicitudes en estado PENDIENTE_SUPERVISOR (estado actual: " + swap.status() + ")");
        }

        if (swap.isParticipant(command.approverUserId())) {
            throw new SwapSelfApprovalException("El aprobador no puede ser ninguno de los participantes del intercambio (RN-039)");
        }

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(command.approverRole()) || "ADMINISTRADOR".equalsIgnoreCase(command.approverRole());
        if (!isSupervisorOrAdmin) {
            throw new InvalidSwapActionException("Se requiere rol de SUPERVISOR o ADMINISTRADOR para aprobar el intercambio");
        }

        Instant now = Instant.now(clock);
        if (swap.isExpired(now)) {
            throw new SwapExpiredException("La solicitud de intercambio ha vencido porque uno de los turnos ya ha comenzado");
        }

        // Obtener horario de origen y su publicación vigente
        Schedule schedA = scheduleRepository.findById(command.organizationId(), swap.sourceScheduleId())
                .orElseThrow(() -> new IllegalStateException("Schedule de origen no encontrado"));
        if (schedA.currentPublicationId() == null) {
            throw new SwapInvalidatedException("El horario de origen no cuenta con publicación vigente");
        }

        List<PublishedShiftRecord> sourceShifts = publicationRepository.findPublishedShiftsByPublicationId(
                command.organizationId(), schedA.currentPublicationId()
        );

        Schedule schedB;
        List<PublishedShiftRecord> targetShifts;
        if (swap.sourceScheduleId().equals(swap.targetScheduleId())) {
            schedB = schedA;
            targetShifts = sourceShifts;
        } else {
            schedB = scheduleRepository.findById(command.organizationId(), swap.targetScheduleId())
                    .orElseThrow(() -> new IllegalStateException("Schedule de destino no encontrado"));
            if (schedB.currentPublicationId() == null) {
                throw new SwapInvalidatedException("El horario de destino no cuenta con publicación vigente");
            }
            targetShifts = publicationRepository.findPublishedShiftsByPublicationId(
                    command.organizationId(), schedB.currentPublicationId()
            );
        }

        if (!schedA.siteId().equals(schedB.siteId())) {
            throw new SwapParticipantIneligibleException("Los intercambios de turno están restringidos a la misma sede operativa");
        }

        PublishedShiftRecord sourceShift = sourceShifts.stream()
                .filter(s -> s.assignmentId().equals(swap.sourceAssignmentId()) && s.assignmentRevisionId().equals(swap.sourceRevisionId()))
                .findFirst()
                .orElseThrow(() -> new SwapInvalidatedException("El turno de origen no corresponde a la revisión referenciada"));

        PublishedShiftRecord targetShift = targetShifts.stream()
                .filter(s -> s.assignmentId().equals(swap.targetAssignmentId()) && s.assignmentRevisionId().equals(swap.targetRevisionId()))
                .findFirst()
                .orElseThrow(() -> new SwapInvalidatedException("El turno de destino no corresponde a la revisión referenciada"));

        UUID empSourceId = sourceShift.employeeId();
        UUID empTargetId = targetShift.employeeId();

        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(command.organizationId())
                .orElseThrow(() -> new IllegalStateException("No se ha configurado política activa"));

        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(command.organizationId())
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        // Re-evaluar simulación en caliente
        List<ValidationBlockingError> combinedBlockers = new ArrayList<>();
        List<ValidationWarning> combinedWarnings = new ArrayList<>();
        StringBuilder fingerprintBuilder = new StringBuilder();

        List<DraftAssignment> simulatedA = buildSimulatedAssignments(
                command.organizationId(), swap.sourceScheduleId(),
                sourceShifts, swap.sourceAssignmentId(), empTargetId,
                swap.sourceScheduleId().equals(swap.targetScheduleId()) ? swap.targetAssignmentId() : null, empSourceId,
                now
        );

        ValidationContext contextA = buildValidationContext(command.organizationId(), schedA, policy, simulatedA, schedA.currentPublicationId(), now, orgZone);
        ScheduleValidationResult resultA = ScheduleValidationEngine.validate(contextA, simulatedA);
        combinedBlockers.addAll(resultA.blockingErrors());
        combinedWarnings.addAll(resultA.warnings());
        fingerprintBuilder.append(resultA.validationFingerprintHex());

        List<DraftAssignment> simulatedB = null;
        ScheduleValidationResult resultB = null;
        if (!swap.sourceScheduleId().equals(swap.targetScheduleId())) {
            simulatedB = buildSimulatedAssignments(
                    command.organizationId(), swap.targetScheduleId(),
                    targetShifts, swap.targetAssignmentId(), empSourceId, null, null,
                    now
            );

            ValidationContext contextB = buildValidationContext(command.organizationId(), schedB, policy, simulatedB, schedB.currentPublicationId(), now, orgZone);
            resultB = ScheduleValidationEngine.validate(contextB, simulatedB);
            combinedBlockers.addAll(resultB.blockingErrors());
            combinedWarnings.addAll(resultB.warnings());
            fingerprintBuilder.append(":").append(resultB.validationFingerprintHex());
        }

        String calculatedFingerprint = hashSha256Hex(fingerprintBuilder.toString());
        if (!calculatedFingerprint.equalsIgnoreCase(command.validationFingerprint())) {
            throw new ValidationFingerprintMismatchException(
                    "La huella de validación recalculada difiere de la esperada por el supervisor",
                    command.validationFingerprint(),
                    calculatedFingerprint
            );
        }

        if (!combinedBlockers.isEmpty()) {
            throw new PublicationBlockedByErrorsException(
                    "El intercambio no puede ser aprobado debido a errores bloqueantes de validación",
                    combinedBlockers
            );
        }

        if (!combinedWarnings.isEmpty()) {
            Set<String> acks = command.acknowledgedWarningFingerprints();
            List<ValidationWarning> unacknowledged = combinedWarnings.stream()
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
                        combinedWarnings
                );
            }
        }

        // Obtener snapshots de los colaboradores para sus nombres en los snapshots inmutables
        Map<UUID, EmployeeSnapshot> empSnapshots = snapshotPort.findEmployeeSnapshots(
                command.organizationId(), Set.of(empSourceId, empTargetId)
        );
        String empSourceName = empSnapshots.containsKey(empSourceId) ? empSnapshots.get(empSourceId).displayName() : "Colaborador A";
        String empTargetName = empSnapshots.containsKey(empTargetId) ? empSnapshots.get(empTargetId).displayName() : "Colaborador B";

        List<SwapApprovalResult.PublicationSummary> pubSummaries = new ArrayList<>();

        // Persistir publicación para Schedule A
        int nextPubNumA = publicationRepository.findNextPublicationNumber(command.organizationId(), schedA.id());
        UUID changeSetIdA = UUID.randomUUID();
        UUID pubIdA = UUID.randomUUID();

        PlanningChangeSet changeSetA = new PlanningChangeSet(
                changeSetIdA,
                command.organizationId(),
                schedA.id(),
                PlanningChangeType.APROBACION_INTERCAMBIO,
                command.approverUserId(),
                policy.policyVersionId(),
                null,
                command.reason(),
                false,
                resultA.validationFingerprint(),
                1,
                command.correlationId() != null ? command.correlationId() : UUID.randomUUID(),
                now
        );

        List<PlanningWarningAcknowledgement> acksA = new ArrayList<>();
        for (ValidationWarning w : resultA.warnings()) {
            acksA.add(new PlanningWarningAcknowledgement(
                    UUID.randomUUID(),
                    command.organizationId(),
                    changeSetIdA,
                    w.employeeId(),
                    w.code().name(),
                    schedA.weekStart(),
                    schedA.weekStart().plusDays(7),
                    orgZone,
                    w.plannedMinutes(),
                    w.thresholdMinutes(),
                    w.warningFingerprint(),
                    1,
                    null,
                    now
            ));
        }

        List<AssignmentRevision> newRevisionsA = new ArrayList<>();
        List<PublishedAssignmentRef> pubRefsA = new ArrayList<>();

        int nextRevNumSource = publicationRepository.findNextAssignmentRevisionNumber(command.organizationId(), schedA.id(), sourceShift.assignmentId());
        UUID newRevIdSource = UUID.randomUUID();
        newRevisionsA.add(new AssignmentRevision(
                newRevIdSource,
                command.organizationId(),
                schedA.id(),
                sourceShift.assignmentId(),
                nextRevNumSource,
                empTargetId, // Colaborador destinatario recibe el turno origen
                sourceShift.positionId(),
                sourceShift.interval(),
                empTargetName,
                sourceShift.positionNameSnapshot(),
                command.approverUserId(),
                now
        ));
        pubRefsA.add(new PublishedAssignmentRef(sourceShift.assignmentId(), newRevIdSource));

        boolean sameSchedule = swap.sourceScheduleId().equals(swap.targetScheduleId());
        if (sameSchedule) {
            int nextRevNumTarget = publicationRepository.findNextAssignmentRevisionNumber(command.organizationId(), schedA.id(), targetShift.assignmentId());
            UUID newRevIdTarget = UUID.randomUUID();
            newRevisionsA.add(new AssignmentRevision(
                    newRevIdTarget,
                    command.organizationId(),
                    schedA.id(),
                    targetShift.assignmentId(),
                    nextRevNumTarget,
                    empSourceId, // Colaborador solicitante recibe el turno destino
                    targetShift.positionId(),
                    targetShift.interval(),
                    empSourceName,
                    targetShift.positionNameSnapshot(),
                    command.approverUserId(),
                    now
            ));
            pubRefsA.add(new PublishedAssignmentRef(targetShift.assignmentId(), newRevIdTarget));
        }

        // Agregar las demás asignaciones inalteradas de la publicación anterior
        for (PublishedShiftRecord r : sourceShifts) {
            if (!r.assignmentId().equals(sourceShift.assignmentId()) && (!sameSchedule || !r.assignmentId().equals(targetShift.assignmentId()))) {
                pubRefsA.add(new PublishedAssignmentRef(r.assignmentId(), r.assignmentRevisionId()));
            }
        }

        SchedulePublication pubA = new SchedulePublication(
                pubIdA,
                command.organizationId(),
                schedA.id(),
                nextPubNumA,
                schedA.currentPublicationId(),
                policy.policyVersionId(),
                orgZone,
                PublicationOrigin.INTERCAMBIO,
                changeSetIdA,
                now,
                pubRefsA
        );

        SchedulePublication createdPubA = publicationRepository.createPublicationAtomic(
                pubA, changeSetA, acksA, List.of(), newRevisionsA, pubRefsA, 0L, schedA.lockVersion()
        );
        pubSummaries.add(new SwapApprovalResult.PublicationSummary(createdPubA.id(), schedA.id(), createdPubA.publicationNumber()));

        if (notificationService != null) {
            Set<UUID> recipientsA = new HashSet<>();
            if (empSourceId != null) recipientsA.add(empSourceId);
            if (empTargetId != null) recipientsA.add(empTargetId);
            notificationService.notifyPublication(
                    command.organizationId(),
                    schedA.id(),
                    schedA.weekStart(),
                    createdPubA.id(),
                    createdPubA.publicationNumber(),
                    NotificationType.INTERCAMBIO_APROBADO,
                    "Intercambio de turno aprobado",
                    "Se ha aprobado un intercambio de turno que afecta tu horario de la semana del " + schedA.weekStart() + ".",
                    recipientsA,
                    now
            );
        }

        // Si es entre semanas distintas, persistir publicación para Schedule B
        if (!sameSchedule && schedB != null) {
            int nextPubNumB = publicationRepository.findNextPublicationNumber(command.organizationId(), schedB.id());
            UUID changeSetIdB = UUID.randomUUID();
            UUID pubIdB = UUID.randomUUID();

            PlanningChangeSet changeSetB = new PlanningChangeSet(
                    changeSetIdB,
                    command.organizationId(),
                    schedB.id(),
                    PlanningChangeType.APROBACION_INTERCAMBIO,
                    command.approverUserId(),
                    policy.policyVersionId(),
                    null,
                    command.reason(),
                    false,
                    resultB.validationFingerprint(),
                    1,
                    command.correlationId() != null ? command.correlationId() : UUID.randomUUID(),
                    now
            );

            List<PlanningWarningAcknowledgement> acksB = new ArrayList<>();
            for (ValidationWarning w : resultB.warnings()) {
                acksB.add(new PlanningWarningAcknowledgement(
                        UUID.randomUUID(),
                        command.organizationId(),
                        changeSetIdB,
                        w.employeeId(),
                        w.code().name(),
                        schedB.weekStart(),
                        schedB.weekStart().plusDays(7),
                        orgZone,
                        w.plannedMinutes(),
                        w.thresholdMinutes(),
                        w.warningFingerprint(),
                        1,
                        null,
                        now
                ));
            }

            List<AssignmentRevision> newRevisionsB = new ArrayList<>();
            List<PublishedAssignmentRef> pubRefsB = new ArrayList<>();

            int nextRevNumTarget = publicationRepository.findNextAssignmentRevisionNumber(command.organizationId(), schedB.id(), targetShift.assignmentId());
            UUID newRevIdTarget = UUID.randomUUID();
            newRevisionsB.add(new AssignmentRevision(
                    newRevIdTarget,
                    command.organizationId(),
                    schedB.id(),
                    targetShift.assignmentId(),
                    nextRevNumTarget,
                    empSourceId,
                    targetShift.positionId(),
                    targetShift.interval(),
                    empSourceName,
                    targetShift.positionNameSnapshot(),
                    command.approverUserId(),
                    now
            ));
            pubRefsB.add(new PublishedAssignmentRef(targetShift.assignmentId(), newRevIdTarget));

            for (PublishedShiftRecord r : targetShifts) {
                if (!r.assignmentId().equals(targetShift.assignmentId())) {
                    pubRefsB.add(new PublishedAssignmentRef(r.assignmentId(), r.assignmentRevisionId()));
                }
            }

            SchedulePublication pubB = new SchedulePublication(
                    pubIdB,
                    command.organizationId(),
                    schedB.id(),
                    nextPubNumB,
                    schedB.currentPublicationId(),
                    policy.policyVersionId(),
                    orgZone,
                    PublicationOrigin.INTERCAMBIO,
                    changeSetIdB,
                    now,
                    pubRefsB
            );

            SchedulePublication createdPubB = publicationRepository.createPublicationAtomic(
                    pubB, changeSetB, acksB, List.of(), newRevisionsB, pubRefsB, 0L, schedB.lockVersion()
            );
            pubSummaries.add(new SwapApprovalResult.PublicationSummary(createdPubB.id(), schedB.id(), createdPubB.publicationNumber()));

            if (notificationService != null) {
                Set<UUID> recipientsB = new HashSet<>();
                if (empSourceId != null) recipientsB.add(empSourceId);
                if (empTargetId != null) recipientsB.add(empTargetId);
                notificationService.notifyPublication(
                        command.organizationId(),
                        schedB.id(),
                        schedB.weekStart(),
                        createdPubB.id(),
                        createdPubB.publicationNumber(),
                        NotificationType.INTERCAMBIO_APROBADO,
                        "Intercambio de turno aprobado",
                        "Se ha aprobado un intercambio de turno que afecta tu horario de la semana del " + schedB.weekStart() + ".",
                        recipientsB,
                        now
                );
            }
        }

        // Actualizar swap_requests a APROBADA y liberar reservas
        SwapRequest approved = swap.approve(command.approverUserId(), changeSetIdA, now);
        List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(command.organizationId(), swap.id());
        SwapEvent approveEvent = new SwapEvent(
                UUID.randomUUID(), command.organizationId(), swap.id(), events.size() + 1,
                swap.status(), SwapStatus.APROBADA, "USER", command.approverUserId(), null,
                "APPROVED_BY_SUPERVISOR", command.reason(), command.correlationId() != null ? command.correlationId() : UUID.randomUUID(), now
        );

        swapRequestRepository.updateStatusAtomic(approved, true, approveEvent);

        return new SwapApprovalResult(
                swap.id(),
                SwapStatus.APROBADA,
                approved.lockVersion(),
                true,
                changeSetIdA,
                pubSummaries
        );
    }

    private List<DraftAssignment> buildSimulatedAssignments(
            UUID organizationId,
            UUID scheduleId,
            List<PublishedShiftRecord> published,
            UUID assign1ToSwap, UUID newEmp1,
            UUID assign2ToSwap, UUID newEmp2,
            Instant now
    ) {
        List<DraftAssignment> list = new ArrayList<>();
        UUID simulatedDraftId = UUID.randomUUID();
        for (PublishedShiftRecord r : published) {
            UUID emp = r.employeeId();
            if (r.assignmentId().equals(assign1ToSwap)) {
                emp = newEmp1;
            } else if (assign2ToSwap != null && r.assignmentId().equals(assign2ToSwap)) {
                emp = newEmp2;
            }
            list.add(new DraftAssignment(
                    UUID.randomUUID(),
                    organizationId,
                    scheduleId,
                    simulatedDraftId,
                    r.assignmentId(),
                    r.assignmentRevisionId(),
                    emp,
                    r.positionId(),
                    r.interval(),
                    now,
                    now
            ));
        }
        return list;
    }

    private ValidationContext buildValidationContext(
            UUID organizationId,
            Schedule schedule,
            PolicyVersionSnapshot policy,
            List<DraftAssignment> assignments,
            UUID basePubId,
            Instant now,
            ZoneId zoneId
    ) {
        Set<UUID> empIds = new HashSet<>();
        Set<UUID> posIds = new HashSet<>();
        for (DraftAssignment da : assignments) {
            empIds.add(da.employeeId());
            posIds.add(da.positionId());
        }

        Map<UUID, EmployeeSnapshot> empSnapshots = snapshotPort.findEmployeeSnapshots(organizationId, empIds);
        Map<UUID, PositionSnapshot> posSnapshots = snapshotPort.findPositionSnapshots(organizationId, posIds);

        Instant windowStart = schedule.weekStart().atStartOfDay(zoneId).toInstant();
        Instant windowEnd = schedule.weekStart().plusDays(7).atStartOfDay(zoneId).toInstant();
        List<UnavailabilitySnapshot> unavailabilities = snapshotPort.findActiveUnavailabilities(
                organizationId, empIds, windowStart, windowEnd
        );

        FrontierShiftsSnapshot frontierShifts = snapshotPort.findFrontierShifts(
                organizationId, schedule.siteId(), schedule.weekStart(), zoneId, policy.minimumRestMinutes()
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

        BasePublicationSnapshot basePub = snapshotPort.findBasePublicationSnapshot(organizationId, basePubId).orElse(null);

        Map<UUID, Set<UUID>> positionRequiredCertifications = snapshotPort.findPositionRequiredCertifications(organizationId, posIds);
        Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications = snapshotPort.findEmployeeCertificationSnapshots(organizationId, empIds, zoneId);
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toSet());
        Map<UUID, String> certificationCodes = snapshotPort.findCertificationCodes(organizationId, allCertIds);

        return new ValidationContext(
                organizationId,
                schedule.siteId(),
                schedule.id(),
                schedule.weekStart(),
                zoneId,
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
                true,
                positionRequiredCertifications,
                employeeCertifications,
                certificationCodes
        );
    }

    private static String hashSha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo SHA-256 no disponible", e);
        }
    }
}
