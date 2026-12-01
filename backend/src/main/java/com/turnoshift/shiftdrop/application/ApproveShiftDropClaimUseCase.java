package com.turnoshift.shiftdrop.application;

import com.turnoshift.notification.application.SchedulePublicationNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.AssignmentRevision;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PlannedBreak;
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
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.schedule.domain.validation.ValidationWarning;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;
import com.turnoshift.shiftdrop.domain.ShiftDropConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropExpiredException;
import com.turnoshift.shiftdrop.domain.ShiftDropInvalidatedException;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropSelfApprovalException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropClaimRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.stream.Collectors;

/**
 * Caso de uso: Aprobación atómica de una postulación de cesión y consolidación oficial del cuadrante.
 * Conforme a Documento 41 (§1, §3.2, §4.1).
 *
 * <p>Ejecuta:
 * <ol>
 *   <li>Adquisición de candado exclusivo de planificación (sp_getapplock).</li>
 *   <li>Verificación de estado vigente del turno y titularidad original.</li>
 *   <li>Re-validación determinista en caliente (Barrera 2 con ScheduleValidationEngine).</li>
 *   <li>Comprobación criptográfica de huella SHA-256 y advertencias confirmadas.</li>
 *   <li>Emisión de nueva publicación oficial preservando asignación original, historial y pausas planificadas.</li>
 *   <li>Resolución de cesión y postulaciones, liberación de reserva, auditoría inmutable y despacho de notificaciones.</li>
 * </ol>
 */
@Service
public class ApproveShiftDropClaimUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final SchedulePublicationNotificationService notificationService;

    @Autowired
    public ApproveShiftDropClaimUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            SchedulePublicationNotificationService notificationService
    ) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
    }

    public ApproveShiftDropClaimUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(shiftDropRequestRepository, shiftDropClaimRepository, scheduleRepository, publicationRepository,
                snapshotPort, organizationConfigurationRepository, operationalLockPort, clock, null);
    }

    @Transactional
    public ShiftDropApprovalResult execute(ApproveShiftDropClaimCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");

        // 1. Candado operativo exclusivo por organización (sp_getapplock)
        operationalLockPort.acquirePlanningLock(command.organizationId());

        Instant now = Instant.now(clock);

        // 2. Control de acceso RBAC
        if (!"SUPERVISOR".equalsIgnoreCase(command.approverRole()) && !"ADMINISTRADOR".equalsIgnoreCase(command.approverRole())) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden aprobar cesiones de turnos.");
        }

        // 3. Consulta y verificación de versión de la cesión
        ShiftDropRequest drop = shiftDropRequestRepository.findById(command.organizationId(), command.dropId())
                .orElseThrow(() -> new ShiftDropNotFoundException(command.dropId()));

        if (drop.lockVersion() != command.expectedDropVersion()) {
            throw new ShiftDropConflictException(
                    "La versión esperada de la solicitud de cesión (" + command.expectedDropVersion() +
                    ") no coincide con la versión actual (" + drop.lockVersion() + ")"
            );
        }

        if (drop.status() != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new ShiftDropConflictException(
                    "La solicitud de cesión no está en estado DISPONIBLE_EN_BOLSA (estado actual: " + drop.status() + ")"
            );
        }

        if (drop.isExpired(now)) {
            throw new ShiftDropExpiredException("La solicitud de cesión ha vencido");
        }

        // 4. Consulta y verificación de versión de la postulación
        ShiftDropClaim claim = shiftDropClaimRepository.findById(command.organizationId(), command.claimId())
                .orElseThrow(() -> new ShiftDropClaimNotFoundException(command.claimId()));

        if (claim.lockVersion() != command.expectedClaimVersion()) {
            throw new ShiftDropConflictException(
                    "La versión esperada de la postulación (" + command.expectedClaimVersion() +
                    ") no coincide con la versión actual (" + claim.lockVersion() + ")"
            );
        }

        if (!claim.shiftDropId().equals(command.dropId())) {
            throw new ShiftDropConflictException("La postulación no corresponde a la solicitud de cesión indicada");
        }

        if (claim.status() != ShiftDropClaimStatus.PENDIENTE) {
            throw new ShiftDropConflictException(
                    "La postulación no se encuentra en estado PENDIENTE (estado actual: " + claim.status() + ")"
            );
        }

        // 5. Invariante RN-039: Independencia del aprobador
        if (command.approverEmployeeId() != null &&
                (drop.isTitular(command.approverEmployeeId()) || claim.candidateEmployeeId().equals(command.approverEmployeeId()))) {
            throw new ShiftDropSelfApprovalException("El aprobador no puede ser ni el titular ni el candidato de la cesión (RN-039)");
        }

        // 6. Verificar publicación vigente del cuadrante y titularidad de la asignación
        Schedule schedule = scheduleRepository.findById(command.organizationId(), drop.scheduleId())
                .orElseThrow(() -> new IllegalStateException("Cuadrante de la cesión no encontrado"));

        if (schedule.currentPublicationId() == null) {
            throw new ShiftDropInvalidatedException("El cuadrante no cuenta con una publicación oficial vigente");
        }

        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(
                command.organizationId(), schedule.currentPublicationId()
        );

        PublishedShiftRecord sourceShift = publishedShifts.stream()
                .filter(s -> s.assignmentId().equals(drop.assignmentId()) && s.assignmentRevisionId().equals(drop.sourceRevisionId()))
                .findFirst()
                .orElseThrow(() -> new ShiftDropInvalidatedException("El turno de la cesión no se encuentra publicado en la revisión referenciada"));

        if (!sourceShift.employeeId().equals(drop.titularEmployeeId())) {
            throw new ShiftDropInvalidatedException("El turno ya no pertenece al colaborador titular original en la publicación vigente");
        }

        // 7. Barrera 2: Re-comprobación en caliente mediante ScheduleValidationEngine
        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(command.organizationId())
                .orElseThrow(() -> new IllegalStateException("No se ha configurado política activa"));

        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(command.organizationId())
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        UUID simulatedDraftId = UUID.randomUUID();
        List<DraftAssignment> simulated = new ArrayList<>();
        Set<UUID> empIds = new HashSet<>();
        Set<UUID> posIds = new HashSet<>();

        for (PublishedShiftRecord r : publishedShifts) {
            UUID assignedEmpId = r.assignmentId().equals(drop.assignmentId())
                    ? claim.candidateEmployeeId()
                    : r.employeeId();

            simulated.add(new DraftAssignment(
                    UUID.randomUUID(),
                    command.organizationId(),
                    schedule.id(),
                    simulatedDraftId,
                    r.assignmentId(),
                    r.assignmentRevisionId(),
                    assignedEmpId,
                    r.positionId(),
                    r.interval(),
                    now,
                    now
            ));
            empIds.add(assignedEmpId);
            posIds.add(r.positionId());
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
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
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

        // 8. Verificación de Huella Criptográfica SHA-256
        if (command.validationFingerprint() == null || command.validationFingerprint().isBlank()) {
            throw new ValidationFingerprintMismatchException(
                    "La huella de validación de la previsualización previa es obligatoria para aprobar la cesión",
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

        // 9. Verificación de Errores Bloqueantes
        if (!valResult.blockingErrors().isEmpty()) {
            throw new PublicationBlockedByErrorsException(
                    "La cesión no puede ser aprobada debido a errores bloqueantes de validación",
                    valResult.blockingErrors()
            );
        }

        // 10. Verificación de Confirmación Explícita de Advertencias (RN-023 / DEC-04)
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

        // 11. Construir nueva publicación oficial inmutable
        String candidateName = empSnapshots.containsKey(claim.candidateEmployeeId())
                ? empSnapshots.get(claim.candidateEmployeeId()).displayName()
                : "Colaborador Candidato";

        int nextPubNum = publicationRepository.findNextPublicationNumber(command.organizationId(), schedule.id());
        int nextRevNum = publicationRepository.findNextAssignmentRevisionNumber(command.organizationId(), schedule.id(), drop.assignmentId());
        UUID changeSetId = UUID.randomUUID();
        UUID pubId = UUID.randomUUID();
        UUID newRevisionId = UUID.randomUUID();

        PlanningChangeSet changeSet = new PlanningChangeSet(
                changeSetId,
                command.organizationId(),
                schedule.id(),
                PlanningChangeType.APROBACION_CESION,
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

        // Crear la nueva revisión manteniendo assignmentId y CONSERVANDO LAS PAUSAS PLANIFICADAS
        List<PlannedBreak> clonedBreaks = new ArrayList<>();
        if (sourceShift.plannedBreaks() != null) {
            for (PlannedBreak b : sourceShift.plannedBreaks()) {
                clonedBreaks.add(new PlannedBreak(
                        UUID.randomUUID(),
                        b.breakType(),
                        b.breakStart(),
                        b.breakEnd(),
                        b.isComputable(),
                        b.reducesCoverage()
                ));
            }
        }

        AssignmentRevision newRevision = new AssignmentRevision(
                newRevisionId,
                command.organizationId(),
                schedule.id(),
                drop.assignmentId(),
                nextRevNum,
                claim.candidateEmployeeId(),
                sourceShift.positionId(),
                sourceShift.interval(),
                candidateName,
                sourceShift.positionNameSnapshot(),
                command.approverUserId(),
                now,
                clonedBreaks // CONSERVA PAUSAS INTACTAS CON NUEVOS IDS
        );

        // Armar referencias de publicación: mantener las revisiones previas para los otros turnos
        List<PublishedAssignmentRef> pubRefs = new ArrayList<>();
        for (PublishedShiftRecord r : publishedShifts) {
            if (r.assignmentId().equals(drop.assignmentId())) {
                pubRefs.add(new PublishedAssignmentRef(drop.assignmentId(), newRevisionId));
            } else {
                pubRefs.add(new PublishedAssignmentRef(r.assignmentId(), r.assignmentRevisionId()));
            }
        }

        SchedulePublication pub = new SchedulePublication(
                pubId,
                command.organizationId(),
                schedule.id(),
                nextPubNum,
                schedule.currentPublicationId(),
                policy.policyVersionId(),
                orgZone,
                PublicationOrigin.CESION,
                changeSetId,
                now,
                pubRefs
        );

        SchedulePublication createdPub = publicationRepository.createPublicationAtomic(
                pub,
                changeSet,
                acksList,
                List.of(),
                List.of(newRevision),
                pubRefs,
                0L,
                schedule.lockVersion()
        );

        // 12. Actualizar postulación ganadora a APROBADA
        ShiftDropClaim approvedClaim = claim.approve(now);
        ShiftDropClaim updatedClaim = shiftDropClaimRepository.updateStatusWithOptimisticLock(approvedClaim);

        // 13. Descartar en lote las demás postulaciones pendientes
        shiftDropClaimRepository.discardOtherPendingClaims(
                command.organizationId(),
                drop.id(),
                claim.id(),
                "Adjudicado a otro colaborador",
                now
        );

        // 14. Actualizar solicitud de cesión a APROBADA, liberar reserva e insertar evento de auditoría
        ShiftDropRequest approvedDrop = drop.approve(
                claim.id(),
                changeSetId,
                command.reason() != null ? command.reason() : "Cesión aprobada por supervisor",
                now
        );

        int nextSeq = shiftDropRequestRepository.getNextEventSequenceNumber(command.organizationId(), drop.id());
        ShiftDropEvent approveEvent = new ShiftDropEvent(
                UUID.randomUUID(),
                command.organizationId(),
                drop.id(),
                nextSeq,
                drop.status(),
                ShiftDropStatus.APROBADA,
                "USER",
                command.approverUserId(),
                null,
                "APPROVED_BY_SUPERVISOR",
                command.reason(),
                command.correlationId() != null ? command.correlationId() : UUID.randomUUID(),
                now
        );

        ShiftDropRequest updatedDrop = shiftDropRequestRepository.updateStatusWithOptimisticLock(
                approvedDrop, true, approveEvent
        );

        // 15. Despacho de notificaciones a los involucrados
        if (notificationService != null) {
            Set<UUID> recipients = new HashSet<>();
            recipients.add(drop.titularEmployeeId());
            recipients.add(claim.candidateEmployeeId());

            notificationService.notifyPublication(
                    command.organizationId(),
                    schedule.id(),
                    schedule.weekStart(),
                    createdPub.id(),
                    createdPub.publicationNumber(),
                    NotificationType.CESION_TURNO_APROBADA,
                    "Cesión de turno aprobada",
                    "Se ha aprobado la cesión del turno que afecta tu horario de la semana del " + schedule.weekStart() + ".",
                    recipients,
                    now
            );
        }

        return new ShiftDropApprovalResult(
                updatedDrop.id(),
                updatedClaim.id(),
                updatedClaim.candidateEmployeeId(),
                updatedDrop.status(),
                createdPub.id(),
                createdPub.publicationNumber(),
                changeSetId,
                newRevisionId,
                updatedDrop.lockVersion(),
                updatedClaim.lockVersion()
        );
    }
}
