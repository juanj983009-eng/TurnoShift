package com.turnoshift.attendance.application;

import com.turnoshift.attendance.domain.AttendanceCorrectionRequest;
import com.turnoshift.attendance.domain.AttendanceCorrectionRequestStatus;
import com.turnoshift.attendance.domain.AttendanceCorrectionTargetField;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestConflictException;
import com.turnoshift.attendance.domain.exceptions.AttendanceCorrectionRequestNotFoundException;
import com.turnoshift.attendance.domain.ports.AttendanceCorrectionRequestRepository;
import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Caso de uso: Marcar como revisada o rechazada una solicitud de corrección de asistencia.
 *
 * <p>Regla fundamental (RN): Una solicitud revisada o rechazada NO modifica automáticamente
 * la jornada de asistencia. La corrección efectiva y su auditoría se diseñarán en un bloque posterior.
 */
@Service
public class ReviewAttendanceCorrectionRequestUseCase {

    private final AttendanceCorrectionRequestRepository repository;
    private final InternalNotificationRepository notificationRepository;
    private final Clock clock;

    public ReviewAttendanceCorrectionRequestUseCase(AttendanceCorrectionRequestRepository repository) {
        this(repository, null, Clock.systemUTC());
    }

    public ReviewAttendanceCorrectionRequestUseCase(
            AttendanceCorrectionRequestRepository repository,
            Clock clock
    ) {
        this(repository, null, clock);
    }

    @Autowired
    public ReviewAttendanceCorrectionRequestUseCase(
            AttendanceCorrectionRequestRepository repository,
            InternalNotificationRepository notificationRepository,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
        this.notificationRepository = notificationRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public AttendanceCorrectionRequest execute(
            UUID organizationId,
            UUID requestId,
            UUID reviewerUserId,
            boolean isApprovalAsReviewed,
            String reviewComment
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(requestId, "requestId no puede ser nulo");
        Objects.requireNonNull(reviewerUserId, "reviewerUserId no puede ser nulo");

        AttendanceCorrectionRequest request = repository.findByIdWithLock(organizationId, requestId)
                .orElseThrow(() -> new AttendanceCorrectionRequestNotFoundException("Solicitud de corrección no encontrada."));

        if (request.status() != AttendanceCorrectionRequestStatus.PENDIENTE) {
            throw new AttendanceCorrectionRequestConflictException(
                    "La solicitud ya fue procesada anteriormente y se encuentra en estado " + request.status() + "."
            );
        }

        AttendanceCorrectionRequest updated;
        if (isApprovalAsReviewed) {
            updated = request.markReviewed(reviewerUserId, clock.instant(), reviewComment);
        } else {
            updated = request.markRejected(reviewerUserId, clock.instant(), reviewComment);
        }

        AttendanceCorrectionRequest saved = repository.save(updated);

        if (notificationRepository != null) {
            String fieldLabel = saved.targetField() == AttendanceCorrectionTargetField.ENTRADA ? "entrada" : "salida";
            NotificationType type = isApprovalAsReviewed
                    ? NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_REVISADA
                    : NotificationType.SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA;
            String title = isApprovalAsReviewed
                    ? "Solicitud de revisión revisada"
                    : "Solicitud de revisión rechazada";
            String message = isApprovalAsReviewed
                    ? "Tu solicitud de revisión de marcación de " + fieldLabel + " ha sido revisada por un responsable. Consulta los detalles en tus solicitudes de asistencia."
                    : "Tu solicitud de revisión de marcación de " + fieldLabel + " ha sido rechazada. Consulta el estado en tus solicitudes de asistencia.";

            InternalNotification notification = InternalNotification.createForEmployeeRequest(
                    organizationId,
                    saved.employeeId(),
                    title,
                    message,
                    type,
                    saved.id(),
                    clock.instant()
            );
            notificationRepository.saveAllIdempotent(List.of(notification));
        }

        return saved;
    }
}
