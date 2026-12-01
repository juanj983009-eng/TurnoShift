package com.turnoshift.notification.infrastructure.web.dto;

import com.turnoshift.notification.domain.InternalNotification;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record NotificationItemResponse(
        UUID id,
        String title,
        String message,
        String type,
        UUID scheduleId,
        LocalDate weekStart,
        UUID publicationId,
        Integer publicationNumber,
        UUID referenceId,
        boolean isRead,
        Instant readAt,
        Instant createdAt
) {
    public static NotificationItemResponse fromDomain(InternalNotification n) {
        return new NotificationItemResponse(
                n.id(),
                n.title(),
                n.message(),
                n.type().name(),
                n.scheduleId(),
                n.weekStart(),
                n.publicationId(),
                n.publicationNumber(),
                n.referenceId(),
                n.isRead(),
                n.readAt(),
                n.createdAt()
        );
    }
}
