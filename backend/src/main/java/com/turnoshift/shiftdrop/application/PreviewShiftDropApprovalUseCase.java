package com.turnoshift.shiftdrop.application;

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
import com.turnoshift.schedule.domain.validation.ValidationContext;
import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaim;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropClaimStatus;
import com.turnoshift.shiftdrop.domain.ShiftDropConflictException;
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
 * Caso de uso: Previsualización de la aprobación de una postulación de cesión (Barrera 2 previa).
 * Ejecuta la simulación completa en caliente mediante ScheduleValidationEngine y retorna
 * la huella criptográfica SHA-256 junto con errores bloqueantes y advertencias operativas.
 */
@Service
public class PreviewShiftDropApprovalUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final ShiftDropClaimRepository shiftDropClaimRepository;
    private final ScheduleRepository scheduleRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    @Autowired
    public PreviewShiftDropApprovalUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            ShiftDropClaimRepository shiftDropClaimRepository,
            ScheduleRepository scheduleRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.shiftDropClaimRepository = Objects.requireNonNull(shiftDropClaimRepository, "shiftDropClaimRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.snapshotPort = Objects.requireNonNull(snapshotPort, "snapshotPort no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    @Transactional(readOnly = true)
    public ShiftDropApprovalPreviewResult execute(
            UUID organizationId,
            UUID approverUserId,
            String approverRole,
            UUID approverEmployeeId,
            UUID dropId,
            UUID claimId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(approverUserId, "approverUserId no puede ser nulo");
        Objects.requireNonNull(approverRole, "approverRole no puede ser nulo");
        Objects.requireNonNull(dropId, "dropId no puede ser nulo");
        Objects.requireNonNull(claimId, "claimId no puede ser nulo");

        if (!"SUPERVISOR".equalsIgnoreCase(approverRole) && !"ADMINISTRADOR".equalsIgnoreCase(approverRole)) {
            throw new AccessDeniedException("Solo supervisores o administradores pueden previsualizar la aprobación de una cesión.");
        }

        ShiftDropRequest drop = shiftDropRequestRepository.findById(organizationId, dropId)
                .orElseThrow(() -> new ShiftDropNotFoundException(dropId));

        if (drop.status() != ShiftDropStatus.DISPONIBLE_EN_BOLSA) {
            throw new ShiftDropConflictException("La solicitud de cesión no está en estado DISPONIBLE_EN_BOLSA (estado actual: " + drop.status() + ")");
        }

        Instant now = Instant.now(clock);
        if (drop.isExpired(now)) {
            throw new ShiftDropExpiredException("La solicitud de cesión ha vencido");
        }

        ShiftDropClaim claim = shiftDropClaimRepository.findById(organizationId, claimId)
                .orElseThrow(() -> new ShiftDropClaimNotFoundException(claimId));

        if (!claim.shiftDropId().equals(dropId)) {
            throw new InvalidShiftDropActionException("La postulación no corresponde a la solicitud de cesión indicada");
        }

        if (claim.status() != ShiftDropClaimStatus.PENDIENTE) {
            throw new ShiftDropConflictException("Solo se pueden previsualizar postulaciones en estado PENDIENTE (estado actual: " + claim.status() + ")");
        }

        if (approverEmployeeId != null && (drop.isTitular(approverEmployeeId) || claim.candidateEmployeeId().equals(approverEmployeeId))) {
            throw new ShiftDropSelfApprovalException("El aprobador no puede ser ni el titular ni el candidato de la cesión (RN-039)");
        }

        Schedule schedule = scheduleRepository.findById(organizationId, drop.scheduleId())
                .orElseThrow(() -> new IllegalStateException("Cuadrante de la cesión no encontrado"));

        if (schedule.currentPublicationId() == null) {
            throw new ShiftDropInvalidatedException("El cuadrante asociado no cuenta con una publicación oficial vigente");
        }

        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, schedule.currentPublicationId()
        );

        PublishedShiftRecord sourceShift = publishedShifts.stream()
                .filter(s -> s.assignmentId().equals(drop.assignmentId()) && s.assignmentRevisionId().equals(drop.sourceRevisionId()))
                .findFirst()
                .orElseThrow(() -> new ShiftDropInvalidatedException("El turno de la cesión no se encuentra publicado en la revisión referenciada"));

        if (!sourceShift.employeeId().equals(drop.titularEmployeeId())) {
            throw new ShiftDropInvalidatedException("El turno ya no pertenece al colaborador titular original en la publicación vigente");
        }

        PolicyVersionSnapshot policy = snapshotPort.findActivePolicySnapshot(organizationId)
                .orElseThrow(() -> new IllegalStateException("No se ha configurado política activa"));

        ZoneId orgZone = ZoneId.of(organizationConfigurationRepository.findOrganizationById(organizationId)
                .map(OrganizationView::timezoneId)
                .orElse("UTC"));

        // Construir simulación de cuadrante: reasignando drop.assignmentId() al candidateEmployeeId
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
                    organizationId,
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
        Set<UUID> allCertIds = positionRequiredCertifications.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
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

        return new ShiftDropApprovalPreviewResult(
                drop.id(),
                claim.id(),
                claim.candidateEmployeeId(),
                drop.lockVersion(),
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
