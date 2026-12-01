package com.turnoshift.swap.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.DraftAssignment;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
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
import com.turnoshift.schedule.domain.validation.ValidationBlockingError;
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.schedule.domain.validation.ValidationWarning;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapConflictException;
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
public class PreviewSwapApprovalUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public PreviewSwapApprovalUseCase(
            SwapRequestRepository swapRequestRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public SwapApprovalPreviewResult execute(
            UUID organizationId,
            UUID approverUserId,
            String approverRole,
            UUID swapId,
            long expectedVersion
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(approverUserId, "approverUserId no puede ser nulo");
        Objects.requireNonNull(approverRole, "approverRole no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        SwapRequest swap = swapRequestRepository.findById(organizationId, swapId)
                .orElseThrow(() -> new SwapNotFoundException(swapId));

        if (swap.lockVersion() != expectedVersion) {
            throw new SwapConflictException("La versión esperada de la solicitud (" + expectedVersion +
                    ") no coincide con la versión actual (" + swap.lockVersion() + ")");
        }

        if (swap.status() != SwapStatus.PENDIENTE_SUPERVISOR) {
            throw new InvalidSwapActionException("Solo se pueden revisar solicitudes en estado PENDIENTE_SUPERVISOR (estado actual: " + swap.status() + ")");
        }

        if (swap.isParticipant(approverUserId)) {
            throw new SwapSelfApprovalException("Un participante no puede revisar como supervisor su propia propuesta de intercambio (RN-039)");
        }

        boolean isSupervisorOrAdmin = "SUPERVISOR".equalsIgnoreCase(approverRole) || "ADMINISTRADOR".equalsIgnoreCase(approverRole);
        if (!isSupervisorOrAdmin) {
            throw new InvalidSwapActionException("Se requiere rol de SUPERVISOR o ADMINISTRADOR para revisar la aprobación");
        }

        Instant now = Instant.now(clock);
        if (swap.isExpired(now)) {
            throw new SwapExpiredException("La solicitud de intercambio ha vencido porque uno de los turnos ya ha comenzado");
        }

        // Obtener el horario de origen y su publicación vigente
        Schedule schedA = scheduleRepository.findById(organizationId, swap.sourceScheduleId())
                .orElseThrow(() -> new IllegalStateException("Schedule de origen no encontrado"));
        if (schedA.currentPublicationId() == null) {
            throw new SwapInvalidatedException("El horario de origen no cuenta con publicación vigente");
        }

        List<PublishedShiftRecord> sourceShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, schedA.currentPublicationId()
        );

        Schedule schedB;
        List<PublishedShiftRecord> targetShifts;
        if (swap.sourceScheduleId().equals(swap.targetScheduleId())) {
            schedB = schedA;
            targetShifts = sourceShifts;
        } else {
            schedB = scheduleRepository.findById(organizationId, swap.targetScheduleId())
                    .orElseThrow(() -> new IllegalStateException("Schedule de destino no encontrado"));
            if (schedB.currentPublicationId() == null) {
                throw new SwapInvalidatedException("El horario de destino no cuenta con publicación vigente");
            }
            targetShifts = publicationRepository.findPublishedShiftsByPublicationId(
                    organizationId, schedB.currentPublicationId()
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

        // Simulación:
        UUID empSourceId = sourceShift.employeeId();
        UUID empTargetId = targetShift.employeeId();

        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId)
                .orElseThrow(() -> new IllegalStateException("No se ha configurado política activa"));

        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(organizationId)
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        List<ValidationBlockingError> combinedBlockers = new ArrayList<>();
        List<ValidationWarning> combinedWarnings = new ArrayList<>();
        StringBuilder fingerprintBuilder = new StringBuilder();

        // 1. Validar Schedule A (semana de sourceShift)
        List<DraftAssignment> simulatedA = buildSimulatedAssignments(
                organizationId, swap.sourceScheduleId(),
                sourceShifts, swap.sourceAssignmentId(), empTargetId,
                swap.sourceScheduleId().equals(swap.targetScheduleId()) ? swap.targetAssignmentId() : null, empSourceId,
                now
        );

        ValidationContext contextA = buildValidationContext(organizationId, schedA, policy, simulatedA, schedA.currentPublicationId(), now, orgZone);
        ScheduleValidationResult resultA = ScheduleValidationEngine.validate(contextA, simulatedA);
        combinedBlockers.addAll(resultA.blockingErrors());
        combinedWarnings.addAll(resultA.warnings());
        fingerprintBuilder.append(resultA.validationFingerprintHex());

        // 2. Si Schedule B es diferente (intercambio entre semanas), validar Schedule B
        if (!swap.sourceScheduleId().equals(swap.targetScheduleId())) {
            List<DraftAssignment> simulatedB = buildSimulatedAssignments(
                    organizationId, swap.targetScheduleId(),
                    targetShifts, swap.targetAssignmentId(), empSourceId, null, null,
                    now
            );

            ValidationContext contextB = buildValidationContext(organizationId, schedB, policy, simulatedB, schedB.currentPublicationId(), now, orgZone);
            ScheduleValidationResult resultB = ScheduleValidationEngine.validate(contextB, simulatedB);
            combinedBlockers.addAll(resultB.blockingErrors());
            combinedWarnings.addAll(resultB.warnings());
            fingerprintBuilder.append(":").append(resultB.validationFingerprintHex());
        }

        String combinedFingerprintHex = hashSha256Hex(fingerprintBuilder.toString());
        boolean canProceed = combinedBlockers.isEmpty();
        boolean reasonRequired = !combinedWarnings.isEmpty();

        return new SwapApprovalPreviewResult(
                swapId,
                swap.lockVersion(),
                policy.policyVersionId(),
                canProceed,
                combinedBlockers,
                combinedWarnings,
                combinedFingerprintHex,
                reasonRequired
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
