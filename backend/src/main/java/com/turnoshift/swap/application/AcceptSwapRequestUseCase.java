package com.turnoshift.swap.application;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.notification.application.SupervisorReviewNotificationService;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapExpiredException;
import com.turnoshift.swap.domain.SwapInvalidatedException;
import com.turnoshift.swap.domain.SwapNotFoundException;
import com.turnoshift.swap.domain.SwapParticipantIneligibleException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class AcceptSwapRequestUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final SupervisorReviewNotificationService notificationService;
    private final PlanningContextSnapshotPort snapshotPort;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;

    @Autowired
    public AcceptSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            SupervisorReviewNotificationService notificationService,
            PlanningContextSnapshotPort snapshotPort,
            OrganizationConfigurationRepository organizationConfigurationRepository
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationService = notificationService;
        this.snapshotPort = snapshotPort;
        this.organizationConfigurationRepository = organizationConfigurationRepository;
    }

    public AcceptSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            SupervisorReviewNotificationService notificationService
    ) {
        this(swapRequestRepository, publicationRepository, operationalLockPort, clock, notificationService, null, null);
    }

    public AcceptSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(swapRequestRepository, publicationRepository, operationalLockPort, clock, null, null, null);
    }

    @Transactional
    public SwapRequest execute(
            UUID organizationId,
            UUID recipientUserId,
            UUID swapId,
            long expectedVersion,
            UUID correlationId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(recipientUserId, "recipientUserId no puede ser nulo");
        Objects.requireNonNull(swapId, "swapId no puede ser nulo");

        operationalLockPort.acquirePlanningLock(organizationId);

        SwapRequest swap = swapRequestRepository.findById(organizationId, swapId)
                .orElseThrow(() -> new SwapNotFoundException(swapId));

        if (swap.lockVersion() != expectedVersion) {
            throw new SwapConflictException("La versión esperada de la solicitud (" + expectedVersion +
                    ") no coincide con la versión actual (" + swap.lockVersion() + ")");
        }

        if (swap.status() != SwapStatus.PENDIENTE_COMPANERO) {
            throw new InvalidSwapActionException("Solo se pueden aceptar solicitudes en estado PENDIENTE_COMPANERO (estado actual: " + swap.status() + ")");
        }

        if (!swap.recipientUserId().equals(recipientUserId)) {
            throw new InvalidSwapActionException("Solo el colaborador destinatario puede aceptar la propuesta de intercambio");
        }

        Instant now = Instant.now(clock);

        // Comprobar vencimiento
        if (swap.isExpired(now)) {
            SwapRequest expired = swap.expire(now);
            List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(organizationId, swapId);
            SwapEvent expEvent = new SwapEvent(
                    UUID.randomUUID(), organizationId, swapId, events.size() + 1,
                    swap.status(), SwapStatus.VENCIDA, "SYSTEM", null, "EXPIRATION_CHECK",
                    "EXPIRED", "Solicitud vencida porque uno de los turnos ha comenzado",
                    correlationId != null ? correlationId : UUID.randomUUID(), now
            );
            swapRequestRepository.updateStatusAtomic(expired, true, expEvent);
            throw new SwapExpiredException("La solicitud de intercambio ha vencido porque uno de los turnos ya ha comenzado");
        }

        // Comprobar que las revisiones referenciadas sigan activas en las publicaciones actuales
        List<PublishedShiftRecord> sourceShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, swap.sourcePublicationId()
        );
        List<PublishedShiftRecord> targetShifts = publicationRepository.findPublishedShiftsByPublicationId(
                organizationId, swap.targetPublicationId()
        );

        boolean sourceMatches = sourceShifts.stream()
                .anyMatch(s -> s.assignmentId().equals(swap.sourceAssignmentId()) && s.assignmentRevisionId().equals(swap.sourceRevisionId()));
        boolean targetMatches = targetShifts.stream()
                .anyMatch(s -> s.assignmentId().equals(swap.targetAssignmentId()) && s.assignmentRevisionId().equals(swap.targetRevisionId()));

        if (!sourceMatches || !targetMatches) {
            SwapRequest invalidated = swap.invalidate("Uno de los turnos fue modificado o retirado en una publicación posterior", now);
            List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(organizationId, swapId);
            SwapEvent invEvent = new SwapEvent(
                    UUID.randomUUID(), organizationId, swapId, events.size() + 1,
                    swap.status(), SwapStatus.INVALIDADA, "SYSTEM", null, "INTEGRITY_CHECK",
                    "INVALIDATED", "El turno referenciado cambió en una publicación posterior",
                    correlationId != null ? correlationId : UUID.randomUUID(), now
            );
            swapRequestRepository.updateStatusAtomic(invalidated, true, invEvent);
            throw new SwapInvalidatedException("La solicitud fue invalidada porque uno de los turnos cambió en una publicación posterior");
        }

        PublishedShiftRecord sourceShift = sourceShifts.stream()
                .filter(s -> s.assignmentId().equals(swap.sourceAssignmentId()) && s.assignmentRevisionId().equals(swap.sourceRevisionId()))
                .findFirst()
                .orElse(null);
        PublishedShiftRecord targetShift = targetShifts.stream()
                .filter(s -> s.assignmentId().equals(swap.targetAssignmentId()) && s.assignmentRevisionId().equals(swap.targetRevisionId()))
                .findFirst()
                .orElse(null);

        if (sourceShift != null && targetShift != null) {
            verifyEmployeeCertifications(
                    organizationId, targetShift.employeeId(), sourceShift.positionId(),
                    sourceShift.startsAt(), sourceShift.endsAt(), "destinatario"
            );
            verifyEmployeeCertifications(
                    organizationId, sourceShift.employeeId(), targetShift.positionId(),
                    targetShift.startsAt(), targetShift.endsAt(), "solicitante"
            );
        }

        SwapRequest accepted = swap.accept(recipientUserId, now);
        List<SwapEvent> events = swapRequestRepository.findEventsBySwapId(organizationId, swapId);
        SwapEvent acceptEvent = new SwapEvent(
                UUID.randomUUID(), organizationId, swapId, events.size() + 1,
                swap.status(), SwapStatus.PENDIENTE_SUPERVISOR, "USER", recipientUserId, null,
                "ACCEPTED_BY_PEER", "El compañero ha aceptado la propuesta de intercambio",
                correlationId != null ? correlationId : UUID.randomUUID(), now
        );

        SwapRequest updated = swapRequestRepository.updateStatusAtomic(accepted, false, acceptEvent);

        if (notificationService != null) {
            notificationService.notifyReviewers(
                    organizationId,
                    NotificationType.INTERCAMBIO_ACEPTADO_COMPANERO,
                    swapId,
                    "Propuesta de intercambio aceptada",
                    "Un compañero ha aceptado una propuesta de intercambio de turno y requiere tu revisión y aprobación.",
                    Set.of(swap.requesterUserId(), swap.recipientUserId()),
                    swap.sourceScheduleId(),
                    null,
                    swap.sourcePublicationId(),
                    null,
                    now
            );
        }

        return updated;
    }

    private void verifyEmployeeCertifications(
            UUID organizationId,
            UUID employeeId,
            UUID positionId,
            Instant shiftStart,
            Instant shiftEnd,
            String participantDescription
    ) {
        if (snapshotPort == null || organizationConfigurationRepository == null) {
            return;
        }
        Map<UUID, Set<UUID>> reqMap = snapshotPort.findPositionRequiredCertifications(organizationId, Set.of(positionId));
        Set<UUID> requiredCertIds = reqMap.getOrDefault(positionId, Set.of());
        if (requiredCertIds.isEmpty()) {
            return;
        }
        OrganizationView org = organizationConfigurationRepository.findOrganizationById(organizationId)
                .orElseThrow(() -> new IllegalStateException("Organización no encontrada: " + organizationId));
        ZoneId zoneId = ZoneId.of(org.timezoneId());

        Map<UUID, List<EmployeeCertificationSnapshot>> certMap =
                snapshotPort.findEmployeeCertificationSnapshots(organizationId, Set.of(employeeId), zoneId);
        List<EmployeeCertificationSnapshot> empSnapshots = certMap.getOrDefault(employeeId, List.of());

        for (UUID reqCertId : requiredCertIds) {
            List<EmployeeCertificationSnapshot> matching = empSnapshots.stream()
                    .filter(s -> s.certificationId().equals(reqCertId) && s.isActive())
                    .toList();
            if (matching.isEmpty()) {
                throw new SwapParticipantIneligibleException(
                        "El colaborador " + participantDescription + " no cuenta con las certificaciones obligatorias vigentes para cubrir el puesto asignado.");
            }
            List<CertificationValidityCalculator.UtcInterval> intervals = matching.stream()
                    .map(s -> new CertificationValidityCalculator.UtcInterval(s.validFromUtc(), s.validUntilUtcExclusive()))
                    .sorted(Comparator.comparing(CertificationValidityCalculator.UtcInterval::start))
                    .toList();
            List<CertificationValidityCalculator.UtcInterval> merged = CertificationValidityCalculator.mergeIntervals(intervals);
            boolean covered = false;
            for (CertificationValidityCalculator.UtcInterval interval : merged) {
                if (interval.containsInterval(shiftStart, shiftEnd)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                throw new SwapParticipantIneligibleException(
                        "El colaborador " + participantDescription + " no cuenta con las certificaciones obligatorias vigentes para cubrir el puesto asignado.");
            }
        }
    }
}
