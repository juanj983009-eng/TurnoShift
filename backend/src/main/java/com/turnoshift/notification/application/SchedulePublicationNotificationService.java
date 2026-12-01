package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.NotificationType;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Servicio de aplicación para emitir notificaciones internas cuando ocurren
 * publicaciones o modificaciones de horarios.
 *
 * <p><b>Política Transaccional Explícita (Confirmación Atómica Todo-en-Uno):</b>
 * Este método se ejecuta dentro del límite transaccional ({@code @Transactional})
 * del caso de uso de publicación (publicación de borrador, turno abierto o intercambio).
 * La publicación y la persistencia de las notificaciones se confirman juntas atómicamente.
 * Si ocurre un fallo de persistencia en la base de datos, la excepción <b>no se captura silenciosamente</b>;
 * se propaga para que la transacción activa realice rollback completo, impidiendo estados inconsistentes
 * donde un horario quede publicado sin sus avisos o se simule éxito ante un error real.
 *
 * <p><b>Deduplicación e Idempotencia:</b>
 * Deduplica en memoria por {@code recipientEmployeeId} y delega en el repositorio con
 * restricción de unicidad {@code (organization_id, publication_id, recipient_employee_id)}
 * para evitar avisos duplicados ante reintentos idempotentes.
 */
@Service
public class SchedulePublicationNotificationService {

    private static final Logger log = LoggerFactory.getLogger(SchedulePublicationNotificationService.class);

    private final InternalNotificationRepository repository;

    public SchedulePublicationNotificationService(InternalNotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    public void notifyPublication(
            UUID organizationId,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            int publicationNumber,
            NotificationType type,
            String title,
            String message,
            Collection<UUID> recipientEmployeeIds,
            Instant now
    ) {
        if (recipientEmployeeIds == null || recipientEmployeeIds.isEmpty()) {
            return;
        }

        // Deduplicación en memoria de destinatarios preservando orden de inserción
        Set<UUID> distinctRecipients = new LinkedHashSet<>();
        for (UUID empId : recipientEmployeeIds) {
            if (empId != null) {
                distinctRecipients.add(empId);
            }
        }

        if (distinctRecipients.isEmpty()) {
            return;
        }

        List<InternalNotification> list = new ArrayList<>(distinctRecipients.size());
        Instant effectiveNow = now != null ? now : Instant.now();

        for (UUID empId : distinctRecipients) {
            list.add(InternalNotification.createNew(
                    organizationId,
                    empId,
                    title,
                    message,
                    type,
                    scheduleId,
                    weekStart,
                    publicationId,
                    publicationNumber,
                    effectiveNow
            ));
        }

        // Persistencia atómica e idempotente sin captura silenciosa de errores.
        // Cualquier fallo de persistencia propaga la excepción para forzar rollback
        // de la transacción en curso, garantizando consistencia total.
        repository.saveAllIdempotent(list);

        log.info("Generadas {} notificaciones de horario ({}) para la publicación {} en la semana {}",
                list.size(), type, publicationId, weekStart);
    }
}
