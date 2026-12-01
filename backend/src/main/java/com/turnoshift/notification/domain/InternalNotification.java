package com.turnoshift.notification.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad inmutable que representa una notificación interna dirigida a un colaborador,
 * supervisor o administrador de la organización.
 */
public record InternalNotification(
        UUID id,
        UUID organizationId,
        UUID recipientEmployeeId,
        UUID recipientUserId,
        String title,
        String message,
        NotificationType type,
        UUID scheduleId,
        LocalDate weekStart,
        UUID publicationId,
        Integer publicationNumber,
        UUID referenceId,
        boolean isRead,
        Instant readAt,
        Instant createdAt
) {
    public InternalNotification {
        Objects.requireNonNull(id, "id no puede ser nulo");
        Objects.requireNonNull(organizationId, "organizationId no puede ser nulo");
        if (recipientEmployeeId == null && recipientUserId == null) {
            throw new IllegalArgumentException("Debe especificarse al menos recipientEmployeeId o recipientUserId");
        }
        Objects.requireNonNull(title, "title no puede ser nulo");
        Objects.requireNonNull(message, "message no puede ser nulo");
        Objects.requireNonNull(type, "type no puede ser nulo");
        Objects.requireNonNull(createdAt, "createdAt no puede ser nulo");
    }

    /**
     * Constructor de compatibilidad para notificaciones de publicación sin referenceId ni recipientUserId.
     */
    public InternalNotification(
            UUID id,
            UUID organizationId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            int publicationNumber,
            boolean isRead,
            Instant readAt,
            Instant createdAt
    ) {
        this(id, organizationId, recipientEmployeeId, null, title, message, type, scheduleId, weekStart, publicationId, publicationNumber, null, isRead, readAt, createdAt);
    }

    /**
     * Constructor de compatibilidad para notificaciones de solicitud para colaboradores (V28).
     */
    public InternalNotification(
            UUID id,
            UUID organizationId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            int publicationNumber,
            UUID referenceId,
            boolean isRead,
            Instant readAt,
            Instant createdAt
    ) {
        this(id, organizationId, recipientEmployeeId, null, title, message, type, scheduleId, weekStart, publicationId, publicationNumber, referenceId, isRead, readAt, createdAt);
    }

    public static InternalNotification createNew(
            UUID organizationId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            int publicationNumber,
            Instant createdAt
    ) {
        return createForPublication(organizationId, recipientEmployeeId, title, message, type, scheduleId, weekStart, publicationId, publicationNumber, createdAt);
    }

    public static InternalNotification createForPublication(
            UUID organizationId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            int publicationNumber,
            Instant createdAt
    ) {
        return new InternalNotification(
                UUID.randomUUID(),
                organizationId,
                Objects.requireNonNull(recipientEmployeeId, "recipientEmployeeId no puede ser nulo para publicaciones"),
                null,
                title,
                message,
                type,
                Objects.requireNonNull(scheduleId, "scheduleId no puede ser nulo para publicaciones"),
                Objects.requireNonNull(weekStart, "weekStart no puede ser nulo para publicaciones"),
                Objects.requireNonNull(publicationId, "publicationId no puede ser nulo para publicaciones"),
                publicationNumber,
                null,
                false,
                null,
                createdAt
        );
    }

    public static InternalNotification createForRequest(
            UUID organizationId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            int publicationNumber,
            UUID referenceId,
            Instant createdAt
    ) {
        return new InternalNotification(
                UUID.randomUUID(),
                organizationId,
                Objects.requireNonNull(recipientEmployeeId, "recipientEmployeeId no puede ser nulo para solicitudes de colaborador"),
                null,
                title,
                message,
                type,
                scheduleId,
                weekStart,
                publicationId,
                publicationNumber,
                Objects.requireNonNull(referenceId, "referenceId no puede ser nulo para notificaciones de solicitud"),
                false,
                null,
                createdAt
        );
    }

    public static InternalNotification createForEmployeeRequest(
            UUID organizationId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID referenceId,
            Instant createdAt
    ) {
        return new InternalNotification(
                UUID.randomUUID(),
                organizationId,
                Objects.requireNonNull(recipientEmployeeId, "recipientEmployeeId no puede ser nulo para solicitudes de colaborador"),
                null,
                title,
                message,
                type,
                null,
                null,
                null,
                null,
                Objects.requireNonNull(referenceId, "referenceId no puede ser nulo para notificaciones de solicitud"),
                false,
                null,
                createdAt != null ? createdAt : Instant.now()
        );
    }

    public static InternalNotification createForSupervisorRequest(
            UUID organizationId,
            UUID recipientUserId,
            UUID recipientEmployeeId,
            String title,
            String message,
            NotificationType type,
            UUID referenceId,
            UUID scheduleId,
            LocalDate weekStart,
            UUID publicationId,
            Integer publicationNumber,
            Instant createdAt
    ) {
        return new InternalNotification(
                UUID.randomUUID(),
                organizationId,
                recipientEmployeeId,
                Objects.requireNonNull(recipientUserId, "recipientUserId no puede ser nulo para avisos a supervisores"),
                title,
                message,
                type,
                scheduleId,
                weekStart,
                publicationId,
                publicationNumber,
                Objects.requireNonNull(referenceId, "referenceId no puede ser nulo para avisos de supervisor"),
                false,
                null,
                createdAt
        );
    }
}
