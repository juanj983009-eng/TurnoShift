package com.turnoshift.shiftdrop.application;

import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.schedule.domain.ports.PlanningOperationalLockPort;
import com.turnoshift.shiftdrop.domain.InvalidShiftDropActionException;
import com.turnoshift.shiftdrop.domain.ShiftDropEvent;
import com.turnoshift.shiftdrop.domain.ShiftDropNotFoundException;
import com.turnoshift.shiftdrop.domain.ShiftDropPublishedAssignmentView;
import com.turnoshift.shiftdrop.domain.ShiftDropRequest;
import com.turnoshift.shiftdrop.domain.ShiftDropReservation;
import com.turnoshift.shiftdrop.domain.ShiftDropReservationConflictException;
import com.turnoshift.shiftdrop.domain.ShiftDropStatus;
import com.turnoshift.shiftdrop.domain.ports.ShiftDropRequestRepository;
import com.turnoshift.swap.domain.ports.SwapRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Solicitar la cesión unilateral de un turno publicado propio a la bolsa de cobertura.
 * Conforme a Documento 41 (§1, §2.3, §5.3).
 */
@Service
public class CreateShiftDropRequestUseCase {

    private final ShiftDropRequestRepository shiftDropRequestRepository;
    private final SwapRequestRepository swapRequestRepository;
    private final PlanningOperationalLockPort operationalLockPort;
    private final Clock clock;
    private final InternalNotificationRepository notificationRepository;

    @Autowired
    public CreateShiftDropRequestUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            SwapRequestRepository swapRequestRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock,
            InternalNotificationRepository notificationRepository
    ) {
        this.shiftDropRequestRepository = Objects.requireNonNull(shiftDropRequestRepository, "shiftDropRequestRepository no puede ser nulo");
        this.swapRequestRepository = Objects.requireNonNull(swapRequestRepository, "swapRequestRepository no puede ser nulo");
        this.operationalLockPort = Objects.requireNonNull(operationalLockPort, "operationalLockPort no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.notificationRepository = notificationRepository;
    }

    public CreateShiftDropRequestUseCase(
            ShiftDropRequestRepository shiftDropRequestRepository,
            SwapRequestRepository swapRequestRepository,
            PlanningOperationalLockPort operationalLockPort,
            Clock clock
    ) {
        this(shiftDropRequestRepository, swapRequestRepository, operationalLockPort, clock, null);
    }

    @Transactional
    public ShiftDropRequest execute(
            UUID organizationId,
            UUID userId,
            UUID employeeId,
            UUID assignmentId,
            String reasonNote,
            UUID correlationId
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(userId, "userId no puede ser nulo");
        Objects.requireNonNull(employeeId, "employeeId no puede ser nulo");
        Objects.requireNonNull(assignmentId, "assignmentId no puede ser nulo");

        // 1. Candado operativo exclusivo por organización (serialización estricta)
        operationalLockPort.acquirePlanningLock(organizationId);

        Instant now = Instant.now(clock);

        // 2. Gobierno de Exclusividad Bidireccional bajo candado:
        // No puede estar reservado en cesiones ni en intercambios
        if (shiftDropRequestRepository.isAssignmentReserved(organizationId, assignmentId)) {
            throw new ShiftDropReservationConflictException(assignmentId);
        }
        if (swapRequestRepository.isAssignmentReserved(organizationId, assignmentId)) {
            throw new ShiftDropReservationConflictException(
                    "La asignación " + assignmentId + " ya está reservada en una solicitud de intercambio activa (RN-037)"
            );
        }

        // 3. Obtener el turno publicado vigente
        ShiftDropPublishedAssignmentView published = shiftDropRequestRepository
                .findCurrentPublishedAssignment(organizationId, assignmentId)
                .orElseThrow(() -> new ShiftDropNotFoundException("El turno no se encuentra en una publicación oficial vigente"));

        // 4. Validar pertenencia del turno al colaborador titular
        if (!published.titularEmployeeId().equals(employeeId)) {
            throw new InvalidShiftDropActionException("El turno no pertenece al colaborador solicitante");
        }

        // 5. Validar que el turno sea futuro
        if (!published.startsAt().isAfter(now)) {
            throw new InvalidShiftDropActionException("No se puede solicitar cesión para un turno que ya ha comenzado o finalizado");
        }

        // 6. Construir solicitud de cesión, reserva y evento inicial
        UUID dropId = UUID.randomUUID();
        Instant expiresAt = published.startsAt(); // Por defecto vence al inicio del turno

        ShiftDropRequest request = ShiftDropRequest.create(
                dropId,
                organizationId,
                published.scheduleId(),
                published.siteId(),
                published.assignmentId(),
                published.publicationId(),
                published.revisionId(),
                published.titularEmployeeId(),
                published.positionId(),
                published.startsAt(),
                published.endsAt(),
                reasonNote,
                expiresAt,
                now
        );

        ShiftDropReservation reservation = new ShiftDropReservation(
                organizationId,
                published.assignmentId(),
                dropId,
                now
        );

        ShiftDropEvent event = new ShiftDropEvent(
                UUID.randomUUID(),
                organizationId,
                dropId,
                1,
                null,
                ShiftDropStatus.DISPONIBLE_EN_BOLSA,
                "USER",
                userId,
                null,
                "CREATE",
                reasonNote != null && !reasonNote.isBlank() ? reasonNote : "Solicitud de cesión publicada en bolsa",
                correlationId != null ? correlationId : UUID.randomUUID(),
                now
        );

        return shiftDropRequestRepository.createShiftDropAtomic(request, reservation, event);
    }
}
