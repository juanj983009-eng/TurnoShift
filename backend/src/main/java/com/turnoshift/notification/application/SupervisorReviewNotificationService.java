package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository.ReviewerRecipient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Servicio de aplicación para notificar a administradores y supervisores sobre solicitudes
 * que requieren revisión (intercambios aceptados por compañero, solicitudes de ausencia,
 * postulaciones a turnos abiertos).
 *
 * <p><b>Política Transaccional:</b> Se ejecuta dentro del límite transaccional de negocio
 * del caso de uso. Cualquier fallo de persistencia propaga la excepción provocando el
 * rollback completo de la transacción para mantener consistencia estricta.
 */
@Service
public class SupervisorReviewNotificationService {

    private static final Logger log = LoggerFactory.getLogger(SupervisorReviewNotificationService.class);

    private final InternalNotificationRepository repository;

    public SupervisorReviewNotificationService(InternalNotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    /**
     * Notifica a los administradores y supervisores activos de la misma organización,
     * excluyendo a aquellos identificados en excludedUserIds (ej. autoaprobación de intercambios).
     */
    public void notifyReviewers(
            UUID organizationId,
            NotificationType type,
            UUID referenceId,
            String title,
            String message,
            Set<UUID> excludedUserIds,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            Integer publicationNumber,
            Instant now
    ) {
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        Objects.requireNonNull(type, "type no puede ser nulo");
        Objects.requireNonNull(referenceId, "referenceId no puede ser nulo");
        Objects.requireNonNull(title, "title no puede ser nulo");
        Objects.requireNonNull(message, "message no puede ser nulo");

        List<ReviewerRecipient> allReviewers = repository.findActiveReviewers(organizationId);
        if (allReviewers.isEmpty()) {
            return;
        }

        Instant effectiveNow = now != null ? now : Instant.now();
        List<InternalNotification> notificationsToSave = new ArrayList<>();

        for (ReviewerRecipient reviewer : allReviewers) {
            // Restricción RN-039 / permisos: no autoaprobar ni notificar participantes excluidos
            if (excludedUserIds != null && excludedUserIds.contains(reviewer.userId())) {
                continue;
            }

            notificationsToSave.add(InternalNotification.createForSupervisorRequest(
                    organizationId,
                    reviewer.userId(),
                    reviewer.employeeId(),
                    title,
                    message,
                    type,
                    referenceId,
                    scheduleId,
                    weekStart,
                    publicationId,
                    publicationNumber,
                    effectiveNow
            ));
        }

        if (!notificationsToSave.isEmpty()) {
            repository.saveAllIdempotent(notificationsToSave);
            log.info("Generadas {} notificaciones de revisión ({}) para referencia {}",
                    notificationsToSave.size(), type, referenceId);
        }
    }
}
