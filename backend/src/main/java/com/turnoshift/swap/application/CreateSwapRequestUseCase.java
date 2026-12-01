package com.turnoshift.swap.application;

import com.turnoshift.certification.domain.CertificationValidityCalculator;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.organization.domain.OrganizationView;
import com.turnoshift.schedule.domain.PublishedShiftRecord;
import com.turnoshift.schedule.domain.Schedule;
import com.turnoshift.schedule.domain.ports.PlanningContextSnapshotPort;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.schedule.domain.ports.SchedulePublicationRepository;
import com.turnoshift.schedule.domain.ports.ScheduleRepository;
import com.turnoshift.schedule.domain.validation.EmployeeCertificationSnapshot;
import com.turnoshift.team.domain.EmployeeUserAccount;
import com.turnoshift.team.domain.EmployeeUserAccountRepository;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import com.turnoshift.swap.domain.InvalidSwapActionException;
import com.turnoshift.swap.domain.SwapAssignmentReservation;
import com.turnoshift.swap.domain.SwapAssignmentReservedException;
import com.turnoshift.swap.domain.SwapConflictException;
import com.turnoshift.swap.domain.SwapEvent;
import com.turnoshift.swap.domain.SwapParticipantIneligibleException;
import com.turnoshift.swap.domain.SwapRequest;
import com.turnoshift.swap.domain.SwapStatus;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class CreateSwapRequestUseCase {

    private final SwapRequestRepository swapRequestRepository;
    private final SchedulePublicationRepository publicationRepository;
    private final ScheduleRepository scheduleRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final EmployeeUserAccountRepository employeeUserAccountRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final InternalNotificationRepository notificationRepository;
    private final PlanningContextSnapshotPort snapshotPort;
    private final ShiftDropRequestRepository shiftDropRequestRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public CreateSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            ScheduleRepository scheduleRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            EmployeeUserAccountRepository employeeUserAccountRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            InternalNotificationRepository notificationRepository,
            PlanningContextSnapshotPort snapshotPort,
            @org.springframework.beans.factory.annotation.Autowired(required = false) ShiftDropRequestRepository shiftDropRequestRepository
    ) {
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.publicationRepository = Objects.requireNonNull(publicationRepository, "publicationRepository no puede ser nulo");
        this.scheduleRepository = Objects.requireNonNull(scheduleRepository, "scheduleRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.employeeUserAccountRepository = Objects.requireNonNull(employeeUserAccountRepository, "employeeUserAccountRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationRepository = notificationRepository;
        this.snapshotPort = snapshotPort;
        this.shiftDropRequestRepository = shiftDropRequestRepository;
    }

    public CreateSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            ScheduleRepository scheduleRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            EmployeeUserAccountRepository employeeUserAccountRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            InternalNotificationRepository notificationRepository,
            PlanningContextSnapshotPort snapshotPort
    ) {
        this(swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock, notificationRepository, snapshotPort, null);
    }

    public CreateSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            ScheduleRepository scheduleRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            EmployeeUserAccountRepository employeeUserAccountRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            InternalNotificationRepository notificationRepository
    ) {
        this(swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock, notificationRepository, null);
    }

    public CreateSwapRequestUseCase(
            SwapRequestRepository swapRequestRepository,
            SchedulePublicationRepository publicationRepository,
            ScheduleRepository scheduleRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            EmployeeUserAccountRepository employeeUserAccountRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(swapRequestRepository, publicationRepository, scheduleRepository,
                organizationConfigurationRepository, employeeUserAccountRepository,
                operationalLockPort, clock, null, null);
    }

    @Transactional
    public SwapRequest execute(
            UUID organizationId,
            UUID requesterUserId,
            UUID requesterEmployeeId,
            UUID sourceAssignmentId,
            UUID sourceRevisionId,
            UUID targetAssignmentId,
            UUID targetRevisionId,
            UUID correlationId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requesterUserId, "requesterUserId no puede ser nulo");
        Objects.requireNonNull(requesterEmployeeId, "requesterEmployeeId no puede ser nulo");
        Objects.requireNonNull(sourceAssignmentId, "sourceAssignmentId no puede ser nulo");
        Objects.requireNonNull(targetAssignmentId, "targetAssignmentId no puede ser nulo");

        if (sourceAssignmentId.equals(targetAssignmentId)) {
            throw new SwapConflictException("No se puede proponer un intercambio sobre la misma asignación (RN-036)");
        }

        // 1. Candado operativo exclusivo
        operationalLockPort.acquirePlanningLock(organizationId);

        Instant now = Instant.now(clock);

        // 2. Comprobar que ninguna de las dos asignaciones esté reservada (ni en swaps ni en cesiones)
        if (swapRequestRepository.isAssignmentReserved(organizationId, sourceAssignmentId)
                || (shiftDropRequestRepository != null && shiftDropRequestRepository.isAssignmentReserved(organizationId, sourceAssignmentId))) {
            throw new SwapAssignmentReservedException(sourceAssignmentId);
        }
        if (swapRequestRepository.isAssignmentReserved(organizationId, targetAssignmentId)
                || (shiftDropRequestRepository != null && shiftDropRequestRepository.isAssignmentReserved(organizationId, targetAssignmentId))) {
            throw new SwapAssignmentReservedException(targetAssignmentId);
        }

        ActiveSiteView activeSite = organizationConfigurationRepository.findActiveSiteByOrganizationId(organizationId)
                .orElseThrow(() -> new IllegalStateException("Organización no tiene sede activa"));

        // 3. Buscar turnos publicados en ventana de tiempo relevante
        Instant searchStart = now.minus(Duration.ofDays(1));
        Instant searchEnd = now.plus(Duration.ofDays(92));
        List<PublishedShiftRecord> publishedShifts = publicationRepository.findPublishedShiftsInInterval(
                organizationId, activeSite.id(), searchStart, searchEnd
        );

        PublishedShiftRecord sourceShift = publishedShifts.stream()
                .filter(s -> s.assignmentId().equals(sourceAssignmentId) && (sourceRevisionId == null || s.assignmentRevisionId().equals(sourceRevisionId)))
                .findFirst()
                .orElseThrow(() -> new InvalidSwapActionException("El turno de origen no se encuentra publicado en la revisión especificada"));

        PublishedShiftRecord targetShift = publishedShifts.stream()
                .filter(s -> s.assignmentId().equals(targetAssignmentId) && (targetRevisionId == null || s.assignmentRevisionId().equals(targetRevisionId)))
                .findFirst()
                .orElseThrow(() -> new InvalidSwapActionException("El turno de destino no se encuentra publicado en la revisión especificada"));

        // 4. Validar pertenencia de los turnos a los colaboradores correspondientes
        if (!sourceShift.employeeId().equals(requesterEmployeeId)) {
            throw new InvalidSwapActionException("El turno de origen no pertenece al colaborador solicitante");
        }
        if (targetShift.employeeId().equals(requesterEmployeeId)) {
            throw new SwapConflictException("El turno de destino no puede pertenecer al mismo solicitante (RN-034)");
        }

        // 5. Validar que ambos puestos coincidan (RN-035)
        if (!sourceShift.positionId().equals(targetShift.positionId())) {
            throw new SwapConflictException("Para el MVP los turnos a intercambiar deben pertenecer al mismo puesto operativo (RN-035)");
        }

        // 6. Validar que ambos turnos sean futuros
        if (!sourceShift.startsAt().isAfter(now)) {
            throw new InvalidSwapActionException("El turno de origen ya ha comenzado o finalizado");
        }
        if (!targetShift.startsAt().isAfter(now)) {
            throw new InvalidSwapActionException("El turno de destino ya ha comenzado o finalizado");
        }

        // 7. Resolver la cuenta de usuario del destinatario (RN-034)
        EmployeeUserAccount recipientAccount = employeeUserAccountRepository.findByEmployeeId(organizationId, targetShift.employeeId())
                .orElseThrow(() -> new SwapParticipantIneligibleException("El colaborador destinatario no tiene una cuenta vinculada en el sistema"));

        if (!recipientAccount.isActive()) {
            throw new SwapParticipantIneligibleException("La cuenta del colaborador destinatario se encuentra inactiva");
        }
        if (recipientAccount.userId().equals(requesterUserId)) {
            throw new SwapConflictException("El solicitante y el destinatario deben ser usuarios distintos (RN-034)");
        }

        // 7.1. Verificación bilateral de certificaciones obligatorias por puesto (Bloque 2 - Entrega 2.4)
        verifyEmployeeCertifications(
                organizationId, requesterEmployeeId, targetShift.positionId(),
                targetShift.startsAt(), targetShift.endsAt(), "solicitante"
        );
        verifyEmployeeCertifications(
                organizationId, targetShift.employeeId(), sourceShift.positionId(),
                sourceShift.startsAt(), sourceShift.endsAt(), "destinatario"
        );

        // 8. Calcular fecha de vencimiento efectivo (el inicio más temprano de los dos turnos)
        Instant expiresAt = sourceShift.startsAt().isBefore(targetShift.startsAt())
                ? sourceShift.startsAt()
                : targetShift.startsAt();

        // 9. Resolver publicaciones actuales de los schedules involucrados
        Schedule sourceSched = scheduleRepository.findById(organizationId, sourceShift.scheduleId())
                .orElseThrow(() -> new IllegalStateException("Schedule de origen no encontrado"));
        Schedule targetSched = sourceShift.scheduleId().equals(targetShift.scheduleId())
                ? sourceSched
                : scheduleRepository.findById(organizationId, targetShift.scheduleId())
                        .orElseThrow(() -> new IllegalStateException("Schedule de destino no encontrado"));

        // 10. Construir agregados y registrar atómicamente
        UUID swapId = UUID.randomUUID();
        SwapRequest swapRequest = new SwapRequest(
                swapId,
                organizationId,
                requesterUserId,
                recipientAccount.userId(),
                sourceShift.scheduleId(),
                sourceSched.currentPublicationId(),
                sourceShift.assignmentId(),
                sourceShift.assignmentRevisionId(),
                targetShift.scheduleId(),
                targetSched.currentPublicationId(),
                targetShift.assignmentId(),
                targetShift.assignmentRevisionId(),
                SwapStatus.PENDIENTE_COMPANERO,
                expiresAt,
                null,
                null,
                null,
                null,
                0L,
                now,
                now
        );

        List<SwapAssignmentReservation> reservations = List.of(
                new SwapAssignmentReservation(organizationId, sourceAssignmentId, swapId, "SOURCE", now),
                new SwapAssignmentReservation(organizationId, targetAssignmentId, swapId, "TARGET", now)
        );

        SwapEvent initialEvent = new SwapEvent(
                UUID.randomUUID(),
                organizationId,
                swapId,
                1,
                null,
                SwapStatus.PENDIENTE_COMPANERO,
                "USER",
                requesterUserId,
                null,
                "CREATED",
                "Solicitud de intercambio creada por el solicitante",
                correlationId != null ? correlationId : UUID.randomUUID(),
                now
        );

        SwapRequest created = swapRequestRepository.createSwapAtomic(swapRequest, reservations, initialEvent);

        if (notificationRepository != null) {
            int pubNumber = publicationRepository.findById(organizationId, targetSched.currentPublicationId())
                    .map(com.turnoshift.schedule.domain.SchedulePublication::publicationNumber)
                    .orElse(1);

            InternalNotification swapNotif = InternalNotification.createForRequest(
                    organizationId,
                    targetShift.employeeId(),
                    "Propuesta de intercambio de turno",
                    "Has recibido una propuesta de intercambio para tu turno. Consulta 'Mis intercambios' para responder.",
                    NotificationType.INTERCAMBIO_SOLICITADO,
                    targetShift.scheduleId(),
                    targetSched.weekStart(),
                    targetSched.currentPublicationId(),
                    pubNumber,
                    swapId,
                    now
            );
            // Confirmación atómica todo-en-uno: cualquier fallo de persistencia
            // propaga la excepción para forzar rollback de la transacción en curso.
            notificationRepository.saveAllIdempotent(List.of(swapNotif));
        }

        return created;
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
